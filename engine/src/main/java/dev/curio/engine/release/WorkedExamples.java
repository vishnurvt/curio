package dev.curio.engine.release;

import java.util.List;
import java.util.Map;

/** Questions with known answers, written when the release was built. */
public record WorkedExamples(List<Case> cases) {

    /**
     * @param visitor the visitor vector, when the release has a two-tower model
     * @param lists the expected listing ids for each level, best first
     */
    public record Case(List<Seen> history, float[] visitor, Map<String, List<Long>> lists) {}

    public record Seen(long itemId, int strength, int ageSeconds) {}
}
