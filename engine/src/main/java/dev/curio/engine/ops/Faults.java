package dev.curio.engine.ops;

import dev.curio.engine.CurioProperties;
import dev.curio.engine.recommend.Cancellation;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/** Breaks model steps on purpose, so failure handling can be shown and tested. Off unless enabled. */
@Component
public class Faults {

    public enum Step {
        MATCH,
        RANK
    }

    public enum Mode {
        NONE,
        /** Throws an error. */
        FAIL,
        /** Takes far longer than any time limit. */
        SLOW
    }

    private static final long SLOW_MILLIS = 2_000;

    private final boolean enabled;
    private final Map<Step, Mode> modes = new ConcurrentHashMap<>();

    public Faults(CurioProperties properties) {
        this.enabled = properties.serving().faultsEnabled();
    }

    public boolean enabled() {
        return enabled;
    }

    public void set(Step step, Mode mode) {
        if (!enabled) {
            throw new IllegalStateException("faults are switched off (curio.serving.faults-enabled)");
        }
        modes.put(step, mode);
    }

    public Map<Step, Mode> current() {
        Map<Step, Mode> all = new EnumMap<>(Step.class);
        for (Step step : Step.values()) {
            all.put(step, modes.getOrDefault(step, Mode.NONE));
        }
        return all;
    }

    /** Called at the start of each model step. */
    public void apply(Step step, Cancellation cancellation) throws InterruptedException {
        if (!enabled) {
            return;
        }
        Mode mode = modes.getOrDefault(step, Mode.NONE);
        if (mode == Mode.FAIL) {
            throw new IllegalStateException("the " + step + " step was broken on purpose");
        }
        if (mode == Mode.SLOW) {
            long end = System.nanoTime() + SLOW_MILLIS * 1_000_000;
            while (System.nanoTime() < end) {
                cancellation.check();
                Thread.sleep(2);
            }
        }
    }
}
