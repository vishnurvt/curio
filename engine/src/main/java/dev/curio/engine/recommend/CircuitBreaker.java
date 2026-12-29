package dev.curio.engine.recommend;

import java.time.Duration;
import java.util.function.LongSupplier;

/**
 * Stops calling something that keeps failing, so requests don't waste their time on it. After a
 * short pause it lets a single call through, and goes back to normal if that one works.
 */
public final class CircuitBreaker {

    public enum State {
        CLOSED,
        OPEN,
        HALF_OPEN
    }

    /** The answer of {@link #allow} when no call should be made. */
    public static final long REFUSED = 0;

    private final int window;
    private final int minimumCalls;
    private final double failureShare;
    private final long pauseNanos;
    private final LongSupplier clock;

    private final boolean[] failures;
    private int calls;
    private int next;
    private int failed;
    private State state = State.CLOSED;
    private long openedAt;
    private boolean trialRunning;
    /** Goes up with every change of state, so late results can be told apart. */
    private long period = 1;

    public CircuitBreaker(int window, int minimumCalls, double failureShare, Duration pause, LongSupplier clock) {
        this.window = window;
        this.minimumCalls = minimumCalls;
        this.failureShare = failureShare;
        this.pauseNanos = pause.toNanos();
        this.clock = clock;
        this.failures = new boolean[window];
    }

    /** Ten failures out of the last twenty calls stop it for two seconds. */
    public static CircuitBreaker standard() {
        return new CircuitBreaker(20, 10, 0.5, Duration.ofSeconds(2), System::nanoTime);
    }

    /**
     * Asks to make a call. Returns {@link #REFUSED}, or a pass to hand back to {@link #succeeded},
     * {@link #failed} or {@link #skipped}. A result that arrives after things have moved on is ignored.
     */
    public synchronized long allow() {
        if (state == State.OPEN && clock.getAsLong() - openedAt >= pauseNanos) {
            state = State.HALF_OPEN;
            trialRunning = false;
            period++;
        }
        if (state == State.HALF_OPEN) {
            if (trialRunning) {
                return REFUSED;
            }
            trialRunning = true;
            return period;
        }
        return state == State.CLOSED ? period : REFUSED;
    }

    public synchronized void succeeded(long pass) {
        if (pass != period) {
            return;
        }
        if (state == State.HALF_OPEN) {
            reset();
        } else if (state == State.CLOSED) {
            record(false);
        }
    }

    public synchronized void failed(long pass) {
        if (pass != period) {
            return;
        }
        if (state == State.HALF_OPEN) {
            open();
        } else if (state == State.CLOSED) {
            record(true);
            if (calls >= minimumCalls && failed >= failureShare * calls) {
                open();
            }
        }
    }

    /** The call never ran, so it says nothing about health. */
    public synchronized void skipped(long pass) {
        if (pass == period) {
            trialRunning = false;
        }
    }

    public synchronized State state() {
        return state;
    }

    /** Forgets past failures, for when the thing being called has been replaced. */
    public synchronized void reset() {
        state = State.CLOSED;
        calls = 0;
        next = 0;
        failed = 0;
        trialRunning = false;
        period++;
    }

    private void open() {
        reset();
        state = State.OPEN;
        openedAt = clock.getAsLong();
    }

    private void record(boolean failure) {
        if (calls == window) {
            if (failures[next]) {
                failed--;
            }
        } else {
            calls++;
        }
        failures[next] = failure;
        if (failure) {
            failed++;
        }
        next = (next + 1) % window;
    }
}
