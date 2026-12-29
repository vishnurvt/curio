package dev.curio.engine.recommend;

import ai.onnxruntime.OrtException;
import dev.curio.engine.release.ItemTable;
import dev.curio.engine.release.Manifest;
import dev.curio.engine.release.RelatedGroups;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.OptionalInt;
import java.util.function.LongPredicate;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * Turns a history into a ranked list, using one release. It holds no request state and knows
 * nothing about time limits: {@link RecommendationService} decides which steps to run and what to
 * do when one fails.
 *
 * <p>The steps mirror ml/src/curio/recommend.py, which is what the offline scores are measured on.
 */
public final class Recommender {

    /** A signal has to be worth at least this much of the ranker's score to be named. */
    private static final float WORTH_NAMING = 0.05f;

    private static final int SIGNALS_NAMED = 3;
    private static final int LIKENESSES = 4;

    private final Manifest manifest;
    private final ItemTable items;
    private final VectorIndex index;
    private final GroupScores groupScores;
    private final Popularity popularity;
    private final VisitorTower tower;
    private final RankerModel ranker;

    /** `index`, `tower` and `ranker` are null when the release doesn't have them. */
    public Recommender(
            Manifest manifest,
            ItemTable items,
            RelatedGroups related,
            VectorIndex index,
            VisitorTower tower,
            RankerModel ranker) {
        this.manifest = manifest;
        this.items = items;
        this.index = index;
        this.groupScores = new GroupScores(related, items, manifest.serving());
        this.popularity = new Popularity(items);
        this.tower = tower;
        this.ranker = ranker;
    }

    /** The best level this release can reach. */
    public Level bestLevel() {
        return ranker != null ? Level.RANKED : tower != null ? Level.MATCHED : Level.RELATED;
    }

    /** One visitor's request, worked through step by step. */
    public Session open(History history) {
        return new Session(new KnownHistory(history, items, manifest.historyLength()));
    }

    /** A listing's vector as dot sizes from 0 to 100, or null when there is nothing to draw. */
    public int[] pattern(long itemId) {
        int place = index == null ? ItemTable.UNKNOWN : items.placeOf(itemId);
        if (place == ItemTable.UNKNOWN) {
            return null;
        }
        float[] vector = new float[index.dim()];
        index.copyVector(place, vector, 0);
        return draw(vector);
    }

    private int[] draw(float[] vector) {
        Manifest.Pattern pattern = manifest.pattern();
        return Arrays.stream(pattern.order())
                .map(number -> Math.round(100 * Math.max(0, Math.min(1, vector[number] / pattern.fullAt()))))
                .toArray();
    }

    /**
     * What the two-tower step found.
     *
     * @param places the nearest listings, best first
     */
    public record Matches(float[] visitor, int[] places, long towerNanos, long searchNanos) {

        Explanation.Sources sources() {
            return new Explanation.Sources(places.length, null, null, places.length);
        }
    }

    /** What there is without any model, best first. */
    public record Related(int[] places, Explanation.Sources sources) {}

    /**
     * What the ranker made of the candidates.
     *
     * @param places all candidates, best first
     * @param features the ranker's input, one row for each of `candidates`
     * @param sources where the candidates came from
     */
    public record Ranking(int[] places, int[] candidates, float[] features, Explanation.Sources sources, long nanos) {}

    public final class Session {

        private final KnownHistory history;
        private final GroupScores.Match groups;

        private Session(KnownHistory history) {
            this.history = history;
            this.groups = groupScores.match(history);
        }

        /** True when this release has nothing to go on, so only popular listings make sense. */
        public boolean isBlank() {
            return history.isEmpty();
        }

        /** Step 1, needs the visitor model: the nearest listings to this visitor. */
        public Matches match(Cancellation cancellation) throws OrtException {
            long started = System.nanoTime();
            float[] visitor = tower.vector(history, index, cancellation);
            long found = System.nanoTime();
            int[] places = index.search(visitor, manifest.serving().matchCandidates(), history.seen(), cancellation);
            return new Matches(visitor, places, found - started, System.nanoTime() - found);
        }

        /** Step 2, needs the ranker: every candidate, best first. */
        public Ranking rank(Matches matches, Cancellation cancellation) throws OrtException {
            long started = System.nanoTime();
            int[] groups = byGroup();
            int[] popular = byCategory();
            int[] candidates = Stream.of(matches.places(), groups, popular)
                    .flatMapToInt(Arrays::stream)
                    .sorted()
                    .distinct()
                    .toArray();
            Explanation.Sources sources =
                    new Explanation.Sources(matches.places().length, groups.length, popular.length, candidates.length);
            if (candidates.length == 0) {
                return new Ranking(candidates, candidates, new float[0], sources, System.nanoTime() - started);
            }
            float[] features = Features.of(candidates, matches.visitor(), history, this.groups, items, index);
            float[] scores = ranker.scores(features, candidates.length, cancellation);
            TopK top = new TopK(candidates.length);
            for (int i = 0; i < candidates.length; i++) {
                top.offer(candidates[i], scores[i]);
            }
            return new Ranking(top.drain(), candidates, features, sources, System.nanoTime() - started);
        }

        /**
         * Which inputs did most for the best candidate that is still available, needs the ranker. It is
         * also the first pick, because neither the variety rule nor the shared page moves it. Each
         * input in turn is replaced by the average over all candidates. The more the score drops, the
         * more that input was worth.
         */
        public List<String> signals(Ranking ranking, LongPredicate available, Cancellation cancellation)
                throws OrtException {
            OptionalInt best = Arrays.stream(ranking.places())
                    .filter(place -> available.test(items.ids()[place]))
                    .findFirst();
            if (best.isEmpty()) {
                return List.of();
            }
            int row = Arrays.binarySearch(ranking.candidates(), best.getAsInt());
            int count = Features.COUNT;
            float[] average = new float[count];
            for (int i = 0; i < ranking.features().length; i++) {
                average[i % count] += ranking.features()[i] / ranking.candidates().length;
            }
            float[] trials = new float[(count + 1) * count];
            for (int trial = 0; trial <= count; trial++) {
                System.arraycopy(ranking.features(), row * count, trials, trial * count, count);
                if (trial < count) {
                    trials[trial * count + trial] = average[trial];
                }
            }
            float[] scores = ranker.scores(trials, count + 1, cancellation);
            return IntStream.range(0, count)
                    .filter(input -> scores[count] - scores[input] > WORTH_NAMING)
                    .boxed()
                    .sorted(Comparator.comparingDouble(input -> scores[input]))
                    .limit(SIGNALS_NAMED)
                    .map(Features.NAMES::get)
                    .toList();
        }

        /** Without any model: related product groups, then popular listings in the same categories. */
        public Related related() {
            int[] groups = byGroup();
            int[] popular = byCategory();
            int[] places = IntStream.concat(Arrays.stream(groups), Arrays.stream(popular))
                    .distinct()
                    .toArray();
            return new Related(places, new Explanation.Sources(null, groups.length, popular.length, places.length));
        }

        private int[] byGroup() {
            return manifest.models().collaborative()
                    ? groups.best(manifest.serving().groupCandidates(), history.seen())
                    : new int[0];
        }

        private int[] byCategory() {
            return popularity.inCategoriesOf(history, manifest.serving().popularCandidates());
        }

        /**
         * The final list: only what can still be bought, with the variety rule applied, the first page
         * shared between interests, and each listing with its reason.
         *
         * @param level what produced `ranked`; related listings have no interests to share between
         */
        public List<Pick> present(Level level, int[] ranked, int limit, LongPredicate available) {
            Manifest.Serving serving = manifest.serving();
            int[] places = varied(ranked, available);
            if (level == Level.RANKED || level == Level.MATCHED) {
                Interests interests = interests();
                if (interests.count() > 1) {
                    places = SharedPage.apply(
                            places,
                            Arrays.stream(places).map(interests::of).toArray(),
                            serving.pageLength(),
                            serving.sharedInterests(),
                            history.met() < serving.newVisitorBelow() ? serving.placesEachNew() : serving.placesEach());
                }
            }
            return Arrays.stream(places)
                    .limit(Math.min(limit, serving.listLength()))
                    .mapToObj(place -> new Pick(items.ids()[place], reason(place)))
                    .toList();
        }

        private Interests interests() {
            return new Interests(history, index, manifest.serving().similarThreshold());
        }

        /**
         * How a list came about.
         *
         * @param sources where its listings came from, null for popular ones
         * @param matches null when that step didn't run
         * @param ranking null when that step didn't run
         * @param signals from {@link #signals}
         */
        public Explanation explain(
                Level level,
                List<Pick> picks,
                Explanation.Sources sources,
                Matches matches,
                Ranking ranking,
                List<String> signals) {
            int[] places = picks.stream()
                    .mapToInt(pick -> items.placeOf(pick.itemId()))
                    .toArray();
            int[] ranked = ranking == null ? new int[0] : ranking.places();
            List<Explanation.Detail> details = new ArrayList<>(places.length);
            for (int place : places) {
                details.add(new Explanation.Detail(
                        matches == null ? null : placeIn(matches.places(), place),
                        ranking == null ? null : placeIn(ranked, place),
                        alike(place)));
            }
            return new Explanation(
                    matches == null ? null : draw(matches.visitor()),
                    items.size(),
                    sources,
                    new Explanation.Millis(
                            matches == null ? null : matches.towerNanos() / 1e6,
                            matches == null ? null : matches.searchNanos() / 1e6,
                            ranking == null ? null : ranking.nanos() / 1e6),
                    level == Level.RANKED || level == Level.MATCHED ? shares(places) : List.of(),
                    signals,
                    details);
        }

        private List<Explanation.Interest> shares(int[] places) {
            Interests interests = interests();
            int[] shown = new int[interests.count()];
            for (int place : places) {
                shown[interests.of(place)]++;
            }
            return IntStream.range(0, interests.count())
                    .mapToObj(i -> new Explanation.Interest(
                            items.ids()[history.place(interests.first(i))], interests.size(i), shown[i]))
                    .toList();
        }

        private List<Explanation.Likeness> alike(int place) {
            if (index == null) {
                return List.of();
            }
            return IntStream.range(0, history.size())
                    .mapToObj(i -> new Explanation.Likeness(
                            items.ids()[history.place(i)], index.similarity(place, history.place(i))))
                    .sorted(Comparator.comparingDouble(Explanation.Likeness::score)
                            .reversed())
                    .limit(LIKENESSES)
                    .toList();
        }

        private Pick.Reason reason(int place) {
            int source = -1;
            if (index != null) {
                float closest = manifest.serving().similarThreshold();
                for (int i = 0; i < history.size(); i++) {
                    float alike = index.similarity(place, history.place(i));
                    if (alike > closest) {
                        closest = alike;
                        source = i;
                    }
                }
            }
            if (source >= 0) {
                return new Pick.Reason(Pick.Type.SIMILAR, items.ids()[history.place(source)]);
            }
            if (manifest.models().collaborative()) {
                float strongest = 0;
                for (int i = 0; i < history.size(); i++) {
                    float share = groupScores.contribution(history, i, place);
                    if (share > strongest) {
                        strongest = share;
                        source = i;
                    }
                }
                if (source >= 0) {
                    return new Pick.Reason(Pick.Type.RELATED, items.ids()[history.place(source)]);
                }
            }
            for (int i = 0; i < history.size(); i++) {
                if (index == null && items.category()[place] == items.category()[history.place(i)]) {
                    return Pick.Reason.POPULAR_IN_CATEGORY;
                }
            }
            return Pick.Reason.TASTE;
        }
    }

    /** Popular listings the visitor hasn't seen yet. */
    public List<Pick> popular(History history, int limit, LongPredicate available) {
        Manifest.Serving serving = manifest.serving();
        int[] ranked = popularity.overall(
                serving.listLength() * 8, new KnownHistory(history, items, manifest.historyLength()).seen());
        return Arrays.stream(varied(ranked, available))
                .limit(Math.min(limit, serving.listLength()))
                .mapToObj(place -> new Pick(items.ids()[place], Pick.Reason.POPULAR))
                .toList();
    }

    private int[] varied(int[] ranked, LongPredicate available) {
        int[] left = Arrays.stream(ranked)
                .filter(place -> available.test(items.ids()[place]))
                .toArray();
        return Variety.apply(
                left,
                items.group(),
                items.brand(),
                left.length,
                manifest.serving().maxPerGroup(),
                manifest.serving().maxPerBrand());
    }

    /** Counting from 1, or null when it isn't in the list. */
    private static Integer placeIn(int[] ranked, int place) {
        for (int i = 0; i < ranked.length; i++) {
            if (ranked[i] == place) {
                return i + 1;
            }
        }
        return null;
    }
}
