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

    /** Whether a call may go ahead. Every allowed call must report back with {@link #succeeded()}, {@link #failed()} or {@link #skipped()}. */
    public synchronized boolean allow() {
        if (state == State.OPEN && clock.getAsLong() - openedAt >= pauseNanos) {
            state = State.HALF_OPEN;
            trialRunning = false;
        }
        if (state == State.HALF_OPEN) {
            if (trialRunning) {
                return false;
            }
            trialRunning = true;
            return true;
        }
        return state == State.CLOSED;
    }

    public synchronized void succeeded() {
        if (state == State.HALF_OPEN) {
            reset();
        } else if (state == State.CLOSED) {
            record(false);
        }
    }

    public synchronized void failed() {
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
    public synchronized void skipped() {
        trialRunning = false;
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
