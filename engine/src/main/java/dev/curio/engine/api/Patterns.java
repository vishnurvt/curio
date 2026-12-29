package dev.curio.engine.api;

import dev.curio.engine.catalog.Listing;
import dev.curio.engine.release.Release;
import dev.curio.engine.release.ReleaseManager;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Looks up how to draw listings in the live release. */
@Component
class Patterns {

    private final ReleaseManager releases;

    Patterns(ReleaseManager releases) {
        this.releases = releases;
    }

    /** Listings that can't be drawn are left out. */
    Map<Long, int[]> of(Collection<Long> ids) {
        Map<Long, int[]> patterns = new HashMap<>();
        try (Release.Lease lease = releases.lease()) {
            if (lease != null) {
                for (long id : ids) {
                    int[] pattern = lease.recommender().pattern(id);
                    if (pattern != null) {
                        patterns.put(id, pattern);
                    }
                }
            }
        }
        return patterns;
    }

    List<Card> cards(List<Listing> listings) {
        Map<Long, int[]> patterns = of(listings.stream().map(Listing::id).toList());
        return listings.stream()
                .map(listing -> new Card(listing, patterns.get(listing.id())))
                .toList();
    }
}
