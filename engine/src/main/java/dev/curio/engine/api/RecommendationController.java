package dev.curio.engine.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import dev.curio.engine.catalog.Listing;
import dev.curio.engine.catalog.ListingDirectory;
import dev.curio.engine.events.Visitors;
import dev.curio.engine.recommend.Explanation;
import dev.curio.engine.recommend.History;
import dev.curio.engine.recommend.Level;
import dev.curio.engine.recommend.Pick;
import dev.curio.engine.recommend.RecommendationService;
import dev.curio.engine.recommend.RecommendationService.Answer;
import dev.curio.engine.recommend.RecommendationService.Question;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Answers "what should this visitor see next?". */
@RestController
@RequestMapping("/v1")
class RecommendationController {

    private static final int MOST = 24;

    /** As much of the history as the models read. */
    private static final int TRAIL = 20;

    /** @param itemId the listing in the visitor's history behind this pick, when there is one */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Reason(String type, Long itemId, String itemName) {}

    /** The places and likenesses are only there when an explanation was asked for. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record RecommendedItem(
            @JsonUnwrapped Listing listing,
            int[] pattern,
            Reason reason,
            Integer tastePlace,
            Integer rankedPlace,
            List<Explanation.Likeness> alike) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record TrailItem(@JsonUnwrapped Listing listing, int[] pattern, String interest) {}

    /**
     * How the whole list came about. Steps that didn't run are left out.
     *
     * @param testScores for each level, how often its first ten held the right listing in tests
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Explained(
            int[] taste,
            int listings,
            Explanation.Sources sources,
            Explanation.Millis millis,
            List<Explanation.Interest> interests,
            List<String> signals,
            Map<String, Float> testScores) {}

    /**
     * @param level which part of the engine produced the list
     * @param fallback why a simpler level was used than asked for, or "none"
     * @param trail the newest listings in the history the list is based on
     * @param historyComplete false when saved activity could not be read
     * @param explanation only when asked for, and when there is a history to explain the list with
     */
    record Response(
            String modelVersion,
            String level,
            String fallback,
            boolean historyComplete,
            List<TrailItem> trail,
            List<RecommendedItem> items,
            @JsonInclude(JsonInclude.Include.NON_NULL) Explained explanation) {}

    private final RecommendationService service;
    private final Visitors visitors;
    private final ListingDirectory listings;
    private final Patterns patterns;

    RecommendationController(
            RecommendationService service, Visitors visitors, ListingDirectory listings, Patterns patterns) {
        this.service = service;
        this.visitors = visitors;
        this.listings = listings;
        this.patterns = patterns;
    }

    /**
     * @param similarTo recommend for this one listing instead of the visitor's whole history
     * @param method the best level to use, to see what a simpler method would have picked
     * @param explain also tell how the list came about
     */
    @GetMapping("/recommendations")
    ResponseEntity<Response> recommend(
            @RequestHeader(EventController.VISITOR) UUID visitorId,
            @RequestParam(defaultValue = "12") int limit,
            @RequestParam(required = false) Long similarTo,
            @RequestParam(defaultValue = "ranked") String method,
            @RequestParam(defaultValue = "false") boolean explain) {
        if (limit < 1 || limit > MOST) {
            throw new Problems.BadRequestException("limit must be between 1 and " + MOST + ".");
        }
        Visitors.Known known;
        if (similarTo == null) {
            known = visitors.history(visitorId);
        } else {
            if (listings.find(similarTo) == null) {
                throw new Problems.NotFoundException("There is no item " + similarTo + ".");
            }
            known = new Visitors.Known(new History(List.of(new History.Entry(similarTo, 1, 0))), true);
        }
        Answer answer = service.recommend(
                new Question(known.history(), limit, level(method), id -> listings.findAvailable(id) != null, explain));
        boolean found = !answer.picks().isEmpty();
        List<Pick> picks = found ? answer.picks() : popular(known.history(), limit);
        List<Listing> trail = trail(known.history());
        Map<Long, int[]> drawn = patterns.of(
                Stream.concat(picks.stream().map(Pick::itemId), trail.stream().map(Listing::id))
                        .toList());
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new Response(
                        answer.version(),
                        lower(found ? answer.level() : Level.POPULAR),
                        lower(answer.fallback()),
                        known.complete(),
                        interests(known.history(), trail, drawn),
                        items(picks, found ? answer.explanation() : null, drawn),
                        found ? explained(answer) : null));
    }

    private List<RecommendedItem> items(List<Pick> picks, Explanation explanation, Map<Long, int[]> drawn) {
        List<RecommendedItem> items = new ArrayList<>(picks.size());
        for (int i = 0; i < picks.size(); i++) {
            long id = picks.get(i).itemId();
            Explanation.Detail detail =
                    explanation == null ? null : explanation.details().get(i);
            items.add(new RecommendedItem(
                    listings.find(id),
                    drawn.get(id),
                    reason(picks.get(i).reason()),
                    detail == null ? null : detail.tastePlace(),
                    detail == null ? null : detail.rankedPlace(),
                    detail == null ? null : detail.alike()));
        }
        return items;
    }

    private static Explained explained(Answer answer) {
        Explanation explanation = answer.explanation();
        if (explanation == null) {
            return null;
        }
        Map<String, Float> scores = new LinkedHashMap<>();
        answer.release().levelScores().forEach((level, score) -> scores.put(level.toLowerCase(Locale.ROOT), score));
        return new Explained(
                explanation.taste(),
                explanation.listings(),
                explanation.sources(),
                explanation.millis(),
                explanation.interests(),
                explanation.signals(),
                scores);
    }

    private static Level level(String method) {
        for (Level level : Level.values()) {
            if (lower(level).equals(method)) {
                return level;
            }
        }
        throw new Problems.BadRequestException("method must be ranked, matched, related or popular.");
    }

    /** For when there is no release, or everything it suggested has been sold. */
    private List<Pick> popular(History history, int limit) {
        return listings.popular(limit, history::knows).stream()
                .map(listing -> new Pick(listing.id(), Pick.Reason.POPULAR))
                .toList();
    }

    private Reason reason(Pick.Reason reason) {
        Listing source = reason.itemId() == null ? null : listings.find(reason.itemId());
        return new Reason(
                lower(reason.type()), source == null ? null : source.id(), source == null ? null : source.name());
    }

    private List<Listing> trail(History history) {
        return history.entries().stream()
                .map(entry -> listings.find(entry.itemId()))
                .filter(Objects::nonNull)
                .limit(TRAIL)
                .toList();
    }

    private static List<TrailItem> interests(History history, List<Listing> trail, Map<Long, int[]> drawn) {
        Map<Long, History.Interest> interests =
                history.entries().stream().collect(Collectors.toMap(History.Entry::itemId, History.Entry::interest));
        return trail.stream()
                .map(listing -> new TrailItem(listing, drawn.get(listing.id()), lower(interests.get(listing.id()))))
                .toList();
    }

    private static String lower(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }
}
