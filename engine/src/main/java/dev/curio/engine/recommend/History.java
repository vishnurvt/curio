package dev.curio.engine.recommend;

import java.util.List;

/**
 * What a visitor did recently, newest first, one entry per listing.
 *
 * @param entries at most as many as the engine remembers; a model reads only the newest few
 */
public record History(List<Entry> entries) {

    public static final History EMPTY = new History(List.of());

    /**
     * @param strength how much interest was shown: 1 view, 2 like, 3 add to cart (4 to 6 exist in the training data)
     * @param ageSeconds time since the latest action
     */
    public record Entry(long itemId, int strength, int ageSeconds) {

        public Interest interest() {
            return strength >= 3 ? Interest.IN_CART : strength == 2 ? Interest.LIKED : Interest.VIEWED;
        }
    }

    /** The strongest thing a visitor did with a listing that they haven't taken back. */
    public enum Interest {
        VIEWED,
        LIKED,
        IN_CART
    }

    public History {
        entries = List.copyOf(entries);
    }

    public boolean isEmpty() {
        return entries.isEmpty();
    }
}
