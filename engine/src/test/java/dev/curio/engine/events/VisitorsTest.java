package dev.curio.engine.events;

import static org.assertj.core.api.Assertions.assertThat;

import dev.curio.engine.support.EngineTest;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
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

    /** Both are read at the same moment, so the ages can be compared too. */
    private void assertSame(UUID visitor) {
        long now = System.currentTimeMillis() + 5_000_000;
        VisitorMemory saved = store.load(visitor, 500);
        assertThat(visitors.history(visitor).history().entries())
                .extracting(entry -> entry.itemId() + ":" + entry.strength())
                .isEqualTo(saved.snapshot(now).entries().stream()
                        .map(entry -> entry.itemId() + ":" + entry.strength())
                        .toList());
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
