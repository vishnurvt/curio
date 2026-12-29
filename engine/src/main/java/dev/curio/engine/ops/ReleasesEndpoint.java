package dev.curio.engine.ops;

import dev.curio.engine.release.InvalidReleaseException;
import dev.curio.engine.release.Manifest;
import dev.curio.engine.release.ReleaseManager;
import java.util.List;
import java.util.Map;
import org.springframework.boot.actuate.endpoint.annotation.Endpoint;
import org.springframework.boot.actuate.endpoint.annotation.ReadOperation;
import org.springframework.boot.actuate.endpoint.annotation.WriteOperation;
import org.springframework.boot.actuate.endpoint.web.WebEndpointResponse;
import org.springframework.stereotype.Component;

/** Switches model versions. Only reachable on the management port, which is never public. */
@Component
@Endpoint(id = "releases")
class ReleasesEndpoint {

    /** Asks for the version that was live before the current one. */
    static final String PREVIOUS = "previous";

    record Overview(
            String active,
            String previous,
            String since,
            String title,
            Map<String, Object> scores,
            List<String> available) {}

    private final ReleaseManager releases;

    ReleasesEndpoint(ReleaseManager releases) {
        this.releases = releases;
    }

    @ReadOperation
    Overview overview() {
        ReleaseManager.State state = releases.state();
        Manifest live = releases.liveManifest();
        return new Overview(
                state.active(),
                state.previous(),
                state.since(),
                live == null ? null : live.title(),
                live == null ? null : live.scores(),
                releases.available());
    }

    /** @param version a version name, or "previous" to roll back */
    @WriteOperation
    WebEndpointResponse<Object> activate(String version) {
        try {
            ReleaseManager.State state = PREVIOUS.equals(version) ? releases.rollBack() : releases.activate(version);
            return new WebEndpointResponse<>(state);
        } catch (InvalidReleaseException refused) {
            return new WebEndpointResponse<>(
                    Map.of(
                            "error",
                            refused.getMessage(),
                            "active",
                            String.valueOf(releases.state().active())),
                    409);
        }
    }
}
