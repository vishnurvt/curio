package dev.curio.engine.recommend;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class CircuitBreakerTest {

    private final AtomicLong now = new AtomicLong();
    private final CircuitBreaker breaker = new CircuitBreaker(10, 4, 0.5, Duration.ofNanos(100), now::get);

    @Test
    void staysClosedForTheOddFailure() {
        for (int i = 0; i < 50; i++) {
            assertThat(breaker.allow()).isTrue();
            if (i % 5 == 0) {
                breaker.failed();
            } else {
                breaker.succeeded();
            }
        }
        assertThat(breaker.state()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void doesNotJudgeOnTooFewCalls() {
        for (int i = 0; i < 3; i++) {
            breaker.allow();
            breaker.failed();
        }
        assertThat(breaker.state()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void opensThenLetsOneCallThroughAndRecovers() {
        open();
        assertThat(breaker.allow()).isFalse();
        now.addAndGet(100);
        assertThat(breaker.allow()).isTrue();
        assertThat(breaker.allow()).as("only one trial at a time").isFalse();
        breaker.succeeded();
        assertThat(breaker.state()).isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(breaker.allow()).isTrue();
    }

    @Test
    void aFailedTrialStartsThePauseAgain() {
        open();
        now.addAndGet(100);
        assertThat(breaker.allow()).isTrue();
        breaker.failed();
        assertThat(breaker.allow()).isFalse();
        now.addAndGet(99);
        assertThat(breaker.allow()).isFalse();
        now.addAndGet(1);
        assertThat(breaker.allow()).isTrue();
    }

    @Test
    void aTrialThatNeverRanFreesItsPlace() {
        open();
        now.addAndGet(100);
        assertThat(breaker.allow()).isTrue();
        breaker.skipped();
        assertThat(breaker.allow()).isTrue();
    }

    private void open() {
        for (int i = 0; i < 4; i++) {
            assertThat(breaker.allow()).isTrue();
            breaker.failed();
        }
        assertThat(breaker.state()).isEqualTo(CircuitBreaker.State.OPEN);
    }
}
