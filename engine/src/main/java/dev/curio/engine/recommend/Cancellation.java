package dev.curio.engine.recommend;

import java.util.concurrent.CancellationException;

/** Lets a request that ran out of time stop work that is still running for it. */
public final class Cancellation {

    private boolean cancelled;
    private Runnable hook;

    public synchronized void cancel() {
        cancelled = true;
        if (hook != null) {
            hook.run();
        }
    }

    /** Registers what to do on cancel. Runs straight away if it already happened. */
    public synchronized void onCancel(Runnable action) {
        hook = action;
        if (cancelled) {
            action.run();
        }
    }

    /** Forgets the hook, so that a finished step can free what the hook uses. */
    public synchronized void clearHook() {
        hook = null;
    }

    public synchronized void check() {
        if (cancelled) {
            throw new CancellationException("the request ran out of time");
        }
    }
}
