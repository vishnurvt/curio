package dev.curio.engine.api;

import static org.assertj.core.api.Assertions.assertThat;

import dev.curio.engine.support.EngineTest;
import dev.curio.engine.support.Fixtures;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.JsonNode;

/** Broken models, switches and rollbacks. Visitors must always get a list. */
class FailureTest extends EngineTest {

    private final UUID visitor = UUID.randomUUID();

    @BeforeEach
    void start() {
        repair();
        activate(Fixtures.TWO_TOWER);
        activate(Fixtures.RANKER);
        long item = get(visitor, "/v1/items?limit=1")
                .body()
                .get("items")
                .get(0)
                .get("id")
                .asLong();
        act(visitor, item, "view");
    }

    @AfterEach
    void repair() {
        fault("MATCH", "NONE");
        fault("RANK", "NONE");
    }

    @ParameterizedTest
    @CsvSource({
        "RANK, FAIL, matched, ranker_unavailable",
        "RANK, SLOW, matched, ranker_unavailable",
        "MATCH, FAIL, related, models_unavailable",
        "MATCH, SLOW, related, models_unavailable"
    })
    void aBrokenStepFallsBackOneLevelAndRecovers(String step, String mode, String level, String fallback) {
        assertThat(level(recommend(visitor))).isEqualTo("ranked");
        fault(step, mode);
        for (int i = 0; i < 30; i++) {
            Reply reply = recommend(visitor);
            assertThat(reply.status()).isEqualTo(200);
            assertThat(level(reply)).isEqualTo(level);
            assertThat(reply.body().get("fallback").asString()).isEqualTo(fallback);
            assertThat(reply.body().get("items")).hasSize(12);
        }
        assertThat(manage("/prometheus").text())
                .as("the engine stopped trying the broken step")
                .contains("curio_breaker_open{step=\"" + step.toLowerCase(java.util.Locale.ROOT) + "\"} 1.0");

        fault(step, "NONE");
        Instant end = Instant.now().plus(Duration.ofSeconds(20));
        while (!level(recommend(visitor)).equals("ranked")) {
            assertThat(Instant.now()).as("recovers by itself").isBefore(end);
            pause(100);
        }
    }

    /** An explanation says what really happened, so it leaves out steps that didn't work. */
    @Test
    void explanationsFollowTheFallback() {
        fault("RANK", "FAIL");
        JsonNode matched = explained();
        assertThat(matched.get("millis").get("rank").isNull()).isTrue();
        assertThat(matched.get("sources").get("group").isNull()).isTrue();
        assertThat(matched.get("signals")).isEmpty();
        assertThat(matched.get("taste")).isNotEmpty();
        fault("MATCH", "FAIL");
        JsonNode related = explained();
        assertThat(related.has("taste")).isFalse();
        assertThat(related.get("sources").get("match").isNull()).isTrue();
        assertThat(related.get("interests")).isEmpty();
    }

    private JsonNode explained() {
        return get(visitor, "/v1/recommendations?limit=9&explain=true").body().get("explanation");
    }

    @Test
    void rollingBackGoesToTheReleaseThatWasLiveBefore() {
        Reply back = activate("previous");
        assertThat(back.status()).isEqualTo(200);
        assertThat(back.body().get("active").asString()).isEqualTo(Fixtures.TWO_TOWER);
        assertThat(level(recommend(visitor))).isEqualTo("matched");
        assertThat(activate("previous").body().get("active").asString()).isEqualTo(Fixtures.RANKER);
    }

    @Test
    void aReleaseThatCannotBeUsedChangesNothing() {
        for (String version : List.of("9-missing", "../4-ranker", "catalogue", "")) {
            assertThat(activate(version).status()).as(version).isEqualTo(409);
        }
        assertThat(manage("/releases").body().get("active").asString()).isEqualTo(Fixtures.RANKER);
        assertThat(level(recommend(visitor))).isEqualTo("ranked");
    }

    @Test
    void everyReleaseServesTheSameVisitor() {
        List<String> levels = new ArrayList<>();
        for (String version : manage("/releases")
                .body()
                .get("available")
                .valueStream()
                .map(JsonNode::asString)
                .toList()) {
            activate(version);
            Reply reply = recommend(visitor);
            assertThat(reply.body().get("modelVersion").asString()).isEqualTo(version);
            assertThat(reply.body().get("fallback").asString()).isEqualTo("none");
            assertThat(reply.body().get("items")).hasSize(12);
            levels.add(level(reply));
        }
        assertThat(levels).containsExactly("related", "related", "matched", "ranked");
    }

    @Test
    void switchingUnderLoadLosesNoRequest() throws Exception {
        String errorsBefore = errors();
        AtomicBoolean stop = new AtomicBoolean();
        AtomicInteger answered = new AtomicInteger();
        ExecutorService shoppers = Executors.newFixedThreadPool(8);
        List<Future<List<String>>> results = new ArrayList<>();
        try {
            for (int i = 0; i < 8; i++) {
                results.add(shoppers.submit(() -> {
                    List<String> problems = new ArrayList<>();
                    while (!stop.get()) {
                        Reply reply = recommend(visitor);
                        if (reply.status() != 200 || reply.body().get("items").size() != 12) {
                            problems.add(reply.status() + " " + reply.text());
                        }
                        answered.incrementAndGet();
                    }
                    return problems;
                }));
            }
            List<String> versions = List.of(
                    Fixtures.TWO_TOWER, Fixtures.RANKER, Fixtures.POPULAR, Fixtures.COLLABORATIVE, Fixtures.RANKER);
            for (int round = 0; round < 4; round++) {
                for (String version : versions) {
                    assertThat(activate(version).status()).isEqualTo(200);
                }
            }
        } finally {
            stop.set(true);
            shoppers.shutdown();
        }
        for (Future<List<String>> result : results) {
            assertThat(result.get()).isEmpty();
        }
        assertThat(answered.get()).isGreaterThan(100);
        assertThat(errors()).as("no model was used after it was freed").isEqualTo(errorsBefore);
    }

    /** Far more requests than there is room for, while every model call hangs. */
    @Test
    void tooManyRequestsAtOnceGetSimplerAnswersStraightAway() throws Exception {
        fault("MATCH", "SLOW");
        ExecutorService crowd = Executors.newFixedThreadPool(100);
        try {
            List<Future<Reply>> replies = new ArrayList<>();
            for (int i = 0; i < 100; i++) {
                replies.add(crowd.submit(() -> recommend(visitor)));
            }
            int overloaded = 0;
            for (Future<Reply> future : replies) {
                Reply reply = future.get();
                assertThat(reply.status()).isEqualTo(200);
                assertThat(reply.body().get("items")).hasSize(12);
                overloaded += reply.body().get("fallback").asString().equals("overloaded") ? 1 : 0;
            }
            assertThat(overloaded).isPositive();
        } finally {
            crowd.shutdownNow();
        }
    }

    private String errors() {
        return manage("/prometheus")
                .text()
                .lines()
                .filter(line -> line.startsWith("curio_step_failures_total") && line.contains("reason=\"error\""))
                .sorted()
                .toList()
                .toString();
    }

    private Reply activate(String version) {
        return manage("/releases", "{\"version\":\"" + version + "\"}");
    }

    private void fault(String step, String mode) {
        assertThat(manage("/faults", "{\"step\":\"" + step + "\",\"mode\":\"" + mode + "\"}")
                        .status())
                .isEqualTo(200);
    }

    private static String level(Reply reply) {
        return reply.body().get("level").asString();
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        }
    }
}
