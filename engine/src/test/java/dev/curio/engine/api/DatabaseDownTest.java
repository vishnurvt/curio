package dev.curio.engine.api;

import static org.assertj.core.api.Assertions.assertThat;

import dev.curio.engine.support.EngineTest;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The database stops answering while the engine runs. Freezing it is harsher than stopping it:
 * connections stay open and simply never reply.
 */
class DatabaseDownTest extends EngineTest {

    @Test
    void recommendationsKeepWorkingAndEventsFailHonestly() {
        UUID known = UUID.randomUUID();
        long item = get(known, "/v1/items?limit=1")
                .body()
                .get("items")
                .get(0)
                .get("id")
                .asLong();
        act(known, item, "view");
        assertThat(recommend(known).body().get("level").asString()).isEqualTo("ranked");

        DATABASE.getDockerClient().pauseContainerCmd(DATABASE.getContainerId()).exec();
        try {
            Instant started = Instant.now();
            for (int i = 0; i < 20; i++) {
                assertThat(recommend(known).body().get("level").asString()).isEqualTo("ranked");
            }
            assertThat(Duration.between(started, Instant.now()))
                    .as("known visitors don't wait for the database")
                    .isLessThan(Duration.ofSeconds(3));

            Reply stranger = recommend(UUID.randomUUID());
            assertThat(stranger.status()).isEqualTo(200);
            assertThat(stranger.body().get("historyComplete").asBoolean()).isFalse();
            assertThat(stranger.body().get("items")).hasSize(12);

            assertThat(get(known, "/v1/search?q=camera").body().get("total").asInt())
                    .as("search is answered from memory")
                    .isPositive();
            assertThat(get(known, "/v1/starters").body().get("items")).hasSize(12);

            Instant tried = Instant.now();
            Reply lost = act(known, item, "like");
            assertThat(lost.status()).isEqualTo(503);
            assertThat(Duration.between(tried, Instant.now())).isLessThan(Duration.ofSeconds(5));
            assertThat(recommend(known)
                            .body()
                            .get("trail")
                            .get(0)
                            .get("interest")
                            .asString())
                    .as("an event that wasn't saved doesn't count")
                    .isEqualTo("viewed");
        } finally {
            DATABASE.getDockerClient()
                    .unpauseContainerCmd(DATABASE.getContainerId())
                    .exec();
        }

        Instant end = Instant.now().plus(Duration.ofSeconds(20));
        while (act(known, item, "like").status() != 201) {
            assertThat(Instant.now()).as("recovers by itself").isBefore(end);
        }
        assertThat(recommend(known).body().get("trail").get(0).get("interest").asString())
                .isEqualTo("liked");
    }

    /** Loading histories is paused for a while after an outage. A confirmed event must count anyway. */
    @Test
    void aNewVisitorsEventCountsRightAfterAnOutage() {
        long item = ids(get(UUID.randomUUID(), "/v1/items?limit=1").body().get("items"))
                .get(0);
        DATABASE.getDockerClient().pauseContainerCmd(DATABASE.getContainerId()).exec();
        try {
            for (int i = 0; i < 12; i++) {
                recommend(UUID.randomUUID());
            }
        } finally {
            DATABASE.getDockerClient()
                    .unpauseContainerCmd(DATABASE.getContainerId())
                    .exec();
        }
        for (int i = 0; i < 20; i++) {
            UUID stranger = UUID.randomUUID();
            if (act(stranger, item, "view").status() == 201) {
                Reply next = recommend(stranger);
                assertThat(next.body().get("historyComplete").asBoolean()).isTrue();
                assertThat(ids(next.body().get("trail"))).containsExactly(item);
            }
        }
    }
}
