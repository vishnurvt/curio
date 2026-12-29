package dev.curio.engine.recommend;

import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/** Runs a model step on its own threads with a time limit, and stops trying while it keeps failing. */
public final class Guard {

    /** Why a step gave no answer. */
    public enum Failure {
        /** Took too long. */
        TIMEOUT,
        /** Threw an error. */
        ERROR,
        /** Not tried, because recent attempts failed. */
        PAUSED,
        /** Never started, because all model threads were busy. */
        BUSY
    }

    public static final class StepFailedException extends Exception {

        private final Failure failure;

        StepFailedException(Failure failure, Throwable cause) {
            super(failure.name(), cause);
            this.failure = failure;
        }

        public Failure failure() {
            return failure;
        }
    }

    @FunctionalInterface
    public interface Step<T> {
        T run(Cancellation cancellation) throws Exception;
    }

    private final ExecutorService threads;
    private final Duration limit;
    private final CircuitBreaker breaker;

    public Guard(ExecutorService threads, Duration limit, CircuitBreaker breaker) {
        this.threads = threads;
        this.limit = limit;
        this.breaker = breaker;
    }

    public <T> T call(Step<T> step) throws StepFailedException {
        long pass = breaker.allow();
        if (pass == CircuitBreaker.REFUSED) {
            throw new StepFailedException(Failure.PAUSED, null);
        }
        Cancellation cancellation = new Cancellation();
        AtomicBoolean started = new AtomicBoolean();
        Future<T> running;
        try {
            running = threads.submit(() -> {
                started.set(true);
                return step.run(cancellation);
            });
        } catch (RejectedExecutionException full) {
            breaker.skipped(pass);
            throw new StepFailedException(Failure.BUSY, full);
        }
        try {
            T answer = running.get(limit.toNanos(), TimeUnit.NANOSECONDS);
            breaker.succeeded(pass);
            return answer;
        } catch (TimeoutException slow) {
            cancellation.cancel();
            running.cancel(false);
            if (!started.get()) {
                // It spent its whole time in the queue, which says nothing about the model.
                breaker.skipped(pass);
                throw new StepFailedException(Failure.BUSY, slow);
            }
            breaker.failed(pass);
            throw new StepFailedException(Failure.TIMEOUT, slow);
        } catch (ExecutionException broken) {
            breaker.failed(pass);
            throw new StepFailedException(Failure.ERROR, broken.getCause());
        } catch (InterruptedException stopped) {
            cancellation.cancel();
            running.cancel(false);
            breaker.skipped(pass);
            Thread.currentThread().interrupt();
            throw new StepFailedException(Failure.ERROR, stopped);
        }
    }

    public CircuitBreaker breaker() {
        return breaker;
    }
}
