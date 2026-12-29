package dev.curio.engine.events;

import static org.assertj.core.api.Assertions.assertThat;

import dev.curio.engine.CurioProperties;
import dev.curio.engine.recommend.History;
import dev.curio.engine.support.EngineTest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** What is in memory must always equal what the database would give after a restart. */
class VisitorsTest extends EngineTest {

    @Autowired
    private Visitors visitors;

    @Autowired
    private EventStore store;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private CurioProperties properties;

    @Test
    void memoryAndDatabaseAgreeAfterAnySequence() {
        List<Long> items = items(8);
        Random random = new Random(4);
        for (int round = 0; round < 25; round++) {
            UUID visitor = UUID.randomUUID();
            for (int step = 0; step < 30; step++) {
                visitors.record(
                        UUID.randomUUID(), visitor, pick(items, random), pick(List.of(Action.values()), random));
                if (step == 10) {
                    visitors.history(visitor); // from here on it is kept in memory
                }
            }
            assertSame(visitor);
        }
    }

    @Test
    void memoryAndDatabaseAgreeWhenOneVisitorIsInManyTabs() throws Exception {
        List<Long> items = items(6);
        UUID visitor = UUID.randomUUID();
        ExecutorService tabs = Executors.newFixedThreadPool(8);
        try {
            List<Future<?>> running = IntStream.range(0, 8)
                    .<Future<?>>mapToObj(tab -> tabs.submit(() -> {
                        Random random = new Random(tab);
                        for (int i = 0; i < 40; i++) {
                            visitors.record(
                                    UUID.randomUUID(),
                                    visitor,
                                    pick(items, random),
                                    pick(List.of(Action.values()), random));
                            visitors.history(visitor);
                        }
                    }))
                    .toList();
            for (Future<?> tab : running) {
                tab.get();
            }
        } finally {
            tabs.shutdownNow();
        }
        assertSame(visitor);
    }

    /** The first reply was lost after the save, so the caller sends the same event again. */
    @Test
    void aRepeatedEventIsInMemoryOnceItIsConfirmed() {
        long item = items(1).get(0);
        UUID visitor = UUID.randomUUID();
        assertThat(visitors.history(visitor).history().entries()).isEmpty();
        UUID event = UUID.randomUUID();
        store.save(event, visitor, item, Action.LIKE, Instant.now());

        assertThat(visitors.record(event, visitor, item, Action.LIKE)).isFalse();
        assertThat(visitors.history(visitor).history().entries())
                .extracting(entry -> entry.itemId() + ":" + entry.strength())
                .containsExactly(item + ":2");
    }

    /** Engines remember 500 listings each. Here it is 5, so that old ones drop out all the time. */
    @Test
    void memoryAndDatabaseAgreeWhenOldListingsDropOut() {
        CurioProperties.Visitors small = new CurioProperties.Visitors(100, Duration.ofMinutes(5), 5);
        Visitors forgetful = new Visitors(
                store,
                Clock.systemUTC(),
                new CurioProperties(properties.releases(), properties.serving(), small, properties.shop()));
        List<Long> items = items(9);
        Random random = new Random(8);
        for (int round = 0; round < 10; round++) {
            UUID visitor = UUID.randomUUID();
            forgetful.history(visitor);
            for (int step = 0; step < 60; step++) {
                forgetful.record(
                        UUID.randomUUID(), visitor, pick(items, random), pick(List.of(Action.values()), random));
                assertThat(shown(forgetful.history(visitor).history()))
                        .isEqualTo(shown(store.load(visitor, 5).snapshot(System.currentTimeMillis())));
            }
        }
    }

    @Test
    void forgettingLeavesNothingBehind() {
        UUID visitor = UUID.randomUUID();
        visitors.record(UUID.randomUUID(), visitor, items(1).get(0), Action.VIEW);
        visitors.forget(visitor);
        assertThat(visitors.history(visitor).history().entries()).isEmpty();
        assertSame(visitor);
    }

    @Test
    void onlyTheNewestListingsAreRemembered() {
        VisitorMemory memory = new VisitorMemory(3);
        for (long item = 1; item <= 5; item++) {
            memory.apply(item, Action.VIEW, item * 1000);
        }
        memory.apply(3, Action.LIKE, 6000);
        assertThat(memory.snapshot(10_000).entries())
                .extracting(entry -> entry.itemId() + ":" + entry.strength() + ":" + entry.ageSeconds())
                .containsExactly("3:2:4", "5:1:5", "4:1:6");
    }

    @Test
    void takingBackAnActionIsNotFreshInterest() {
        VisitorMemory memory = new VisitorMemory(5);
        memory.apply(1, Action.LIKE, 1000);
        memory.apply(2, Action.VIEW, 2000);
        memory.apply(1, Action.UNLIKE, 3000);
        memory.apply(9, Action.UNLIKE, 3000);
        assertThat(memory.snapshot(3000).entries())
                .extracting(entry -> entry.itemId() + ":" + entry.strength())
                .containsExactly("2:1", "1:1");
    }

    @Test
    void dismissingWipesTheInterestUntilThereIsNewInterest() {
        VisitorMemory memory = new VisitorMemory(5);
        memory.apply(1, Action.LIKE, 1000);
        memory.apply(2, Action.VIEW, 2000);
        memory.apply(1, Action.DISMISS, 3000);
        assertThat(shown(memory.snapshot(3000))).containsExactly("2:1", "1 dismissed");
        memory.apply(1, Action.UNLIKE, 4000);
        assertThat(shown(memory.snapshot(4000))).containsExactly("2:1", "1 dismissed");
        memory.apply(1, Action.VIEW, 5000);
        assertThat(shown(memory.snapshot(5000))).as("the old like stays gone").containsExactly("1:1", "2:1");
    }

    @Test
    void forgettingAListingIsAsIfItWasNeverSeen() {
        VisitorMemory memory = new VisitorMemory(5);
        memory.apply(1, Action.LIKE, 1000);
        memory.apply(1, Action.FORGET, 2000);
        memory.apply(2, Action.DISMISS, 3000);
        memory.apply(2, Action.FORGET, 4000);
        memory.apply(3, Action.FORGET, 5000);
        assertThat(shown(memory.snapshot(5000))).isEmpty();
    }

    private void assertSame(UUID visitor) {
        assertThat(shown(visitors.history(visitor).history()))
                .isEqualTo(shown(store.load(visitor, 500).snapshot(System.currentTimeMillis())));
    }

    private static List<String> shown(History history) {
        return Stream.concat(
                        history.entries().stream().map(entry -> entry.itemId() + ":" + entry.strength()),
                        history.dismissed().stream().sorted().map(id -> id + " dismissed"))
                .toList();
    }

    private List<Long> items(int count) {
        return jdbc.sql("SELECT id FROM listing ORDER BY id LIMIT :count")
                .param("count", count)
                .query(Long.class)
                .list();
    }

    private static <T> T pick(List<T> from, Random random) {
        return from.get(random.nextInt(from.size()));
    }
}
