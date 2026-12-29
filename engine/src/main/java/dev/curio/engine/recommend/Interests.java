package dev.curio.engine.recommend;

import java.util.Arrays;

/**
 * A history sorted into interests, such as film cameras and dolls. Going from newest to oldest, a
 * listing joins the first interest whose newest listing it is similar to, or else starts one. So
 * interest 0 is always the one the visitor touched last.
 */
final class Interests {

    private final KnownHistory history;
    private final VectorIndex index;
    private final int[] ofSlot;
    private final int[] firsts;

    Interests(KnownHistory history, VectorIndex index, float threshold) {
        this.history = history;
        this.index = index;
        ofSlot = new int[history.size()];
        int[] found = new int[history.size()];
        int count = 0;
        for (int slot = 0; slot < ofSlot.length; slot++) {
            int interest = 0;
            while (interest < count
                    && index.similarity(history.place(slot), history.place(found[interest])) < threshold) {
                interest++;
            }
            if (interest == count) {
                found[count++] = slot;
            }
            ofSlot[slot] = interest;
        }
        firsts = Arrays.copyOf(found, count);
    }

    int count() {
        return firsts.length;
    }

    /** The newest history slot of an interest. */
    int first(int interest) {
        return firsts[interest];
    }

    /** How many history slots an interest has. */
    int size(int interest) {
        return (int) Arrays.stream(ofSlot).filter(one -> one == interest).count();
    }

    /** The interest of the history listing that this one is most like. */
    int of(int place) {
        int closest = 0;
        float best = Float.NEGATIVE_INFINITY;
        for (int slot = 0; slot < ofSlot.length; slot++) {
            float alike = index.similarity(place, history.place(slot));
            if (alike > best) {
                best = alike;
                closest = slot;
            }
        }
        return ofSlot[closest];
    }
}
