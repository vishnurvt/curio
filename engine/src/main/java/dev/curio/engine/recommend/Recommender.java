package dev.curio.engine.recommend;

import ai.onnxruntime.OrtException;
import dev.curio.engine.release.ItemTable;
import dev.curio.engine.release.Manifest;
import dev.curio.engine.release.RelatedGroups;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

/**
 * Turns a history into a ranked list, using one release. It holds no request state and knows
 * nothing about time limits: {@link RecommendationService} decides which steps to run and what to
 * do when one fails.
 *
 * <p>The steps mirror ml/src/curio/recommend.py, which is what the offline scores are measured on.
 */
public final class Recommender {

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

    /** What the two-tower step found. */
    public record Matches(float[] visitor, int[] places) {}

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
            float[] visitor = tower.vector(history, index, cancellation);
            int[] places = index.search(visitor, manifest.serving().matchCandidates(), history.seen(), cancellation);
            return new Matches(visitor, places);
        }

        /** Step 2, needs the ranker: every candidate, best first. */
        public int[] rank(Matches matches, Cancellation cancellation) throws OrtException {
            int[] candidates = IntStream.concat(
                            Arrays.stream(matches.places()), IntStream.concat(byGroup(), byCategory()))
                    .sorted()
                    .distinct()
                    .toArray();
            if (candidates.length == 0) {
                return candidates;
            }
            float[] features = Features.of(candidates, matches.visitor(), history, groups, items, index);
            float[] scores = ranker.scores(features, candidates.length, cancellation);
            TopK top = new TopK(candidates.length);
            for (int i = 0; i < candidates.length; i++) {
                top.offer(candidates[i], scores[i]);
            }
            return top.drain();
        }

        /** Without any model: related product groups, then popular listings in the same categories. */
        public int[] related() {
            return IntStream.concat(byGroup(), byCategory()).distinct().toArray();
        }

        private IntStream byGroup() {
            return manifest.models().collaborative()
                    ? Arrays.stream(groups.best(manifest.serving().groupCandidates(), history.seen()))
                    : IntStream.empty();
        }

        private IntStream byCategory() {
            return Arrays.stream(
                    popularity.inCategoriesOf(history, manifest.serving().popularCandidates()));
        }

        /** The final list: variety rule applied, cut to length, each listing with its reason. */
        public List<Pick> present(int[] ranked, int limit) {
            Manifest.Serving serving = manifest.serving();
            int[] places = Variety.apply(
                    ranked,
                    items.group(),
                    items.brand(),
                    serving.listLength(),
                    serving.maxPerGroup(),
                    serving.maxPerBrand());
            List<Pick> picks = new ArrayList<>(Math.min(limit, places.length));
            for (int i = 0; i < places.length && i < limit; i++) {
                picks.add(new Pick(items.ids()[places[i]], reason(places[i])));
            }
            return picks;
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
    public List<Pick> popular(History history, int limit) {
        Manifest.Serving serving = manifest.serving();
        int[] ranked = popularity.overall(
                serving.listLength() * 8, new KnownHistory(history, items, manifest.historyLength()).seen());
        int[] places = Variety.apply(
                ranked,
                items.group(),
                items.brand(),
                serving.listLength(),
                serving.maxPerGroup(),
                serving.maxPerBrand());
        return Arrays.stream(places)
                .limit(limit)
                .mapToObj(place -> new Pick(items.ids()[place], Pick.Reason.POPULAR))
                .toList();
    }
}
