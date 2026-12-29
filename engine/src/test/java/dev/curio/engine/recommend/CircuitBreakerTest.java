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
            long pass = allowed();
            if (i % 5 == 0) {
                breaker.failed(pass);
            } else {
                breaker.succeeded(pass);
            }
        }
        assertThat(breaker.state()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void doesNotJudgeOnTooFewCalls() {
        for (int i = 0; i < 3; i++) {
            breaker.failed(allowed());
        }
        assertThat(breaker.state()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void opensThenLetsOneCallThroughAndRecovers() {
        open();
        refused();
        now.addAndGet(100);
        long trial = allowed();
        refused(); // only one trial at a time
        breaker.succeeded(trial);
        assertThat(breaker.state()).isEqualTo(CircuitBreaker.State.CLOSED);
        allowed();
    }

    @Test
    void aFailedTrialStartsThePauseAgain() {
        open();
        now.addAndGet(100);
        breaker.failed(allowed());
        refused();
        now.addAndGet(99);
        refused();
        now.addAndGet(1);
        allowed();
    }

    @Test
    void aTrialThatNeverRanFreesItsPlace() {
        open();
        now.addAndGet(100);
        breaker.skipped(allowed());
        allowed();
    }

    @Test
    void lateResultsFromBeforeThePauseAreIgnored() {
        long late = allowed();
        open();
        now.addAndGet(100);
        long trial = allowed();
        breaker.succeeded(late);
        breaker.failed(late);
        breaker.skipped(late);
        assertThat(breaker.state()).isEqualTo(CircuitBreaker.State.HALF_OPEN);
        refused(); // the trial still holds its place
        breaker.succeeded(trial);
        assertThat(breaker.state()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    private void open() {
        for (int i = 0; i < 4; i++) {
            breaker.failed(allowed());
        }
        assertThat(breaker.state()).isEqualTo(CircuitBreaker.State.OPEN);
    }

    private long allowed() {
        long pass = breaker.allow();
        assertThat(pass).isNotEqualTo(CircuitBreaker.REFUSED);
        return pass;
    }

    private void refused() {
        assertThat(breaker.allow()).isEqualTo(CircuitBreaker.REFUSED);
    }
}
