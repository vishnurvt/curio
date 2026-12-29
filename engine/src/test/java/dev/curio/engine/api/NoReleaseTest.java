package dev.curio.engine.api;

import static org.assertj.core.api.Assertions.assertThat;

import dev.curio.engine.support.EngineTest;
import dev.curio.engine.support.Fixtures;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;

/** Listings but no usable release: the engine still starts and still has something to show. */
class NoReleaseTest extends EngineTest {

    @DynamicPropertySource
    static void onlyTheCatalogue(DynamicPropertyRegistry registry) {
        registry.add("curio.releases.folder", () -> {
            try {
                Path folder = Files.createTempDirectory("curio-no-release");
                Fixtures.copy(Fixtures.RELEASES.resolve("catalogue"), folder.resolve("catalogue"));
                return folder.toString();
            } catch (IOException problem) {
                throw new UncheckedIOException(problem);
            }
        });
    }

    @Test
    void showsPopularListingsTheVisitorHasNotSeen() {
        UUID visitor = UUID.randomUUID();
        Reply first = recommend(visitor);
        assertThat(first.status()).isEqualTo(200);
        assertThat(first.body().get("level").asString()).isEqualTo("popular");
        assertThat(first.body().get("fallback").asString()).isEqualTo("no_release");
        List<Long> shown = ids(first.body().get("items"));
        assertThat(shown).hasSize(12);

        act(visitor, shown.get(0), "view");
        act(visitor, shown.get(1), "dismiss");
        assertThat(ids(recommend(visitor).body().get("items"))).hasSize(12).doesNotContain(shown.get(0), shown.get(1));
    }

    @Test
    void listingsCanStillBeFoundButNotDrawn() {
        UUID visitor = UUID.randomUUID();
        JsonNode starters = get(visitor, "/v1/starters").body();
        assertThat(starters.get("items")).hasSize(12);
        assertThat(starters.get("items").get(0).has("pattern")).isFalse();
        assertThat(get(visitor, "/v1/search?q=camera").body().get("total").asInt())
                .isPositive();
        JsonNode explained = get(visitor, "/v1/recommendations?explain=true").body();
        assertThat(explained.has("explanation")).isFalse();
    }
}
