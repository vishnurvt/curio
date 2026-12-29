package dev.curio.engine.recommend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import dev.curio.engine.recommend.Guard.Failure;
import dev.curio.engine.recommend.Guard.StepFailedException;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class GuardTest {

    private final ThreadPoolExecutor threads =
            new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new LinkedBlockingQueue<>());

    @AfterEach
    void stop() {
        threads.shutdownNow();
    }

    @Test
    void passesTheAnswerThrough() throws Exception {
        String answer = guard(1000).call(cancellation -> "ok");
        assertThat(answer).isEqualTo("ok");
    }

    @Test
    void stopsWorkThatTakesTooLong() throws Exception {
        CountDownLatch stopped = new CountDownLatch(1);
        Failure failure = failureOf(guard(20), cancellation -> {
            try {
                while (true) {
                    cancellation.check();
                    Thread.sleep(1);
                }
            } finally {
                stopped.countDown();
            }
        });
        assertThat(failure).isEqualTo(Failure.TIMEOUT);
        assertThat(stopped.await(2, TimeUnit.SECONDS))
                .as("the work itself also stopped")
                .isTrue();
    }

    @Test
    void reportsErrorsAndThenPauses() {
        Guard guard = guard(1000);
        for (int i = 0; i < 4; i++) {
            assertThat(failureOf(guard, cancellation -> {
                        throw new IllegalStateException("broken");
                    }))
                    .isEqualTo(Failure.ERROR);
        }
        assertThat(failureOf(guard, cancellation -> "never runs")).isEqualTo(Failure.PAUSED);
    }

    @Test
    void saysSoWhenAllThreadsAreBusyWithoutBlamingTheStep() throws Exception {
        ThreadPoolExecutor full = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new SynchronousQueue<>());
        CountDownLatch release = new CountDownLatch(1);
        try {
            full.submit(() -> {
                release.await();
                return null;
            });
            Guard guard = new Guard(full, Duration.ofSeconds(5), breaker());
            for (int i = 0; i < 20; i++) {
                assertThat(failureOf(guard, cancellation -> "x")).isEqualTo(Failure.BUSY);
            }
            assertThat(guard.breaker().state()).isEqualTo(CircuitBreaker.State.CLOSED);
        } finally {
            release.countDown();
            full.shutdownNow();
        }
    }

    @Test
    void doesNotBlameTheStepForTimeSpentInTheQueue() throws Exception {
        ThreadPoolExecutor queueing = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new LinkedBlockingQueue<>());
        CountDownLatch release = new CountDownLatch(1);
        try {
            queueing.submit(() -> {
                release.await();
                return null;
            });
            CircuitBreaker breaker = breaker();
            Guard guard = new Guard(queueing, Duration.ofMillis(5), breaker);
            for (int i = 0; i < 12; i++) {
                assertThat(failureOf(guard, cancellation -> "x")).isEqualTo(Failure.BUSY);
            }
            assertThat(breaker.state()).isEqualTo(CircuitBreaker.State.CLOSED);
        } finally {
            release.countDown();
            queueing.shutdownNow();
        }
    }

    private Guard guard(long limitMillis) {
        return new Guard(threads, Duration.ofMillis(limitMillis), breaker());
    }

    private static CircuitBreaker breaker() {
        return new CircuitBreaker(10, 4, 0.5, Duration.ofMinutes(1), System::nanoTime);
    }

    private static Failure failureOf(Guard guard, Guard.Step<Object> step) {
        return catchThrowableOfType(StepFailedException.class, () -> guard.call(step))
                .failure();
    }
}
