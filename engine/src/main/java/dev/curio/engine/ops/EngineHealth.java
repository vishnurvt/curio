package dev.curio.engine.ops;

import dev.curio.engine.catalog.ListingDirectory;
import dev.curio.engine.release.ReleaseManager;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

/** Up as long as the engine can answer with something, even if only popular listings. */
@Component("engine")
class EngineHealth implements HealthIndicator {

    private final ReleaseManager releases;
    private final ListingDirectory listings;

    EngineHealth(ReleaseManager releases, ListingDirectory listings) {
        this.releases = releases;
        this.listings = listings;
    }

    @Override
    public Health health() {
        Health.Builder health = listings.size() > 0 ? Health.up() : Health.outOfService();
        String active = releases.state().active();
        return health.withDetail("release", active == null ? "none" : active)
                .withDetail("listings", listings.size())
                .build();
    }
}
