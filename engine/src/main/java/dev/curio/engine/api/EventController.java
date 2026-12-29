package dev.curio.engine.api;

import dev.curio.engine.catalog.ListingDirectory;
import dev.curio.engine.events.Action;
import dev.curio.engine.events.Visitors;
import dev.curio.engine.recommend.History;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Tells the engine what visitors do. */
@RestController
@RequestMapping("/v1")
class EventController {

    static final String VISITOR = "X-Visitor-Id";

    /** @param eventId chosen by the caller, so that sending the same event again is harmless */
    record EventRequest(
            @NotNull UUID eventId,
            @NotNull Long itemId,
            @NotNull Action action) {}

    record EventResponse(UUID eventId, boolean duplicate) {}

    /** @param complete false when saved activity could not be read */
    record VisitorResponse(boolean complete, List<Long> liked, List<Long> inCart) {}

    private final Visitors visitors;
    private final ListingDirectory listings;
    private final MeterRegistry meters;

    EventController(Visitors visitors, ListingDirectory listings, MeterRegistry meters) {
        this.visitors = visitors;
        this.listings = listings;
        this.meters = meters;
    }

    /** Once this returns, the visitor's next recommendations take the event into account. */
    @PostMapping("/events")
    ResponseEntity<EventResponse> record(
            @RequestHeader(VISITOR) UUID visitorId, @Valid @RequestBody EventRequest event) {
        if (listings.find(event.itemId()) == null) {
            throw new Problems.NotFoundException("There is no item " + event.itemId() + ".");
        }
        boolean isNew = visitors.record(event.eventId(), visitorId, event.itemId(), event.action());
        meters.counter("curio.events", "action", event.action().label(), "duplicate", String.valueOf(!isNew))
                .increment();
        return ResponseEntity.status(isNew ? HttpStatus.CREATED : HttpStatus.OK)
                .body(new EventResponse(event.eventId(), !isNew));
    }

    /** Which listings a visitor has liked or put in their cart, newest first. */
    @GetMapping("/visitor")
    ResponseEntity<VisitorResponse> visitor(@RequestHeader(VISITOR) UUID visitorId) {
        Visitors.Known known = visitors.history(visitorId);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(new VisitorResponse(
                        known.complete(),
                        withInterest(known.history(), History.Interest.LIKED),
                        withInterest(known.history(), History.Interest.IN_CART)));
    }

    private static List<Long> withInterest(History history, History.Interest interest) {
        return history.entries().stream()
                .filter(entry -> entry.interest() == interest)
                .map(History.Entry::itemId)
                .toList();
    }

    /** Forgets everything about a visitor. */
    @DeleteMapping("/visitor")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void forget(@RequestHeader(VISITOR) UUID visitorId) {
        visitors.forget(visitorId);
    }
}
