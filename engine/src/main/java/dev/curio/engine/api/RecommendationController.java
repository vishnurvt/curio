package dev.curio.engine.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import dev.curio.engine.catalog.Listing;
import dev.curio.engine.catalog.ListingDirectory;
import dev.curio.engine.events.Visitors;
import dev.curio.engine.recommend.History;
import dev.curio.engine.recommend.Level;
import dev.curio.engine.recommend.Pick;
import dev.curio.engine.recommend.RecommendationService;
import dev.curio.engine.recommend.RecommendationService.Answer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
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
    /** Extra picks to ask for, in case some have been sold since the release was built. */
    private static final int SPARE = 24;

    private static final int TRAIL = 6;

    /** @param itemId the listing in the visitor's history behind this pick, when there is one */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Reason(String type, Long itemId, String itemName) {}

    record RecommendedItem(@JsonUnwrapped Listing listing, Reason reason) {}

    record TrailItem(@JsonUnwrapped Listing listing, String interest) {}

    /**
     * @param level which part of the engine produced the list
     * @param fallback why a simpler level was used than normal, or "none"
     * @param trail the newest listings in the history the list is based on
     * @param historyComplete false when saved activity could not be read
     */
    record Response(
            String modelVersion,
            String level,
            String fallback,
            boolean historyComplete,
            List<TrailItem> trail,
            List<RecommendedItem> items) {}

    private final RecommendationService service;
    private final Visitors visitors;
    private final ListingDirectory listings;

    RecommendationController(RecommendationService service, Visitors visitors, ListingDirectory listings) {
        this.service = service;
        this.visitors = visitors;
        this.listings = listings;
    }

    /** @param similarTo recommend for this one listing instead of the visitor's whole history */
    @GetMapping("/recommendations")
    ResponseEntity<Response> recommend(
            @RequestHeader(EventController.VISITOR) UUID visitorId,
            @RequestParam(defaultValue = "12") int limit,
            @RequestParam(required = false) Long similarTo) {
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
        Answer answer = service.recommend(known.history(), limit + SPARE);
        List<RecommendedItem> items = items(answer, limit);
        Level level = answer.level();
        if (items.isEmpty()) {
            level = Level.POPULAR;
            items = popular(known.history(), limit);
        }
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new Response(
                        answer.version(),
                        lower(level),
                        lower(answer.fallback()),
                        known.complete(),
                        trail(known.history()),
                        items));
    }

    private List<RecommendedItem> items(Answer answer, int limit) {
        List<RecommendedItem> items = new ArrayList<>(limit);
        for (Pick pick : answer.picks()) {
            Listing listing = listings.findAvailable(pick.itemId());
            if (listing != null && items.size() < limit) {
                items.add(new RecommendedItem(listing, reason(pick.reason())));
            }
        }
        return items;
    }

    /** For when there is no release, or everything it suggested has been sold. */
    private List<RecommendedItem> popular(History history, int limit) {
        Set<Long> seen = history.entries().stream().map(History.Entry::itemId).collect(Collectors.toSet());
        return listings.popular(limit, seen).stream()
                .map(listing -> new RecommendedItem(listing, new Reason("popular", null, null)))
                .toList();
    }

    private Reason reason(Pick.Reason reason) {
        Listing source = reason.itemId() == null ? null : listings.find(reason.itemId());
        return new Reason(
                lower(reason.type()), source == null ? null : source.id(), source == null ? null : source.name());
    }

    private List<TrailItem> trail(History history) {
        return history.entries().stream()
                .map(entry -> {
                    Listing listing = listings.find(entry.itemId());
                    return listing == null ? null : new TrailItem(listing, lower(entry.interest()));
                })
                .filter(Objects::nonNull)
                .limit(TRAIL)
                .toList();
    }

    private static String lower(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }
}
