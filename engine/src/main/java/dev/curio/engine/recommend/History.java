package dev.curio.engine.recommend;

import java.util.List;
import java.util.Set;

/**
 * What a visitor did recently, newest first, one entry per listing.
 *
 * @param entries at most as many as the engine remembers; a model reads only the newest few
 * @param dismissed listings the visitor said are not for them: never suggested, and no sign of taste
 */
public record History(List<Entry> entries, Set<Long> dismissed) {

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
        dismissed = Set.copyOf(dismissed);
    }

    public History(List<Entry> entries) {
        this(entries, Set.of());
    }

    /** Whether the visitor already knows this listing, so there is no point in suggesting it. */
    public boolean knows(long itemId) {
        return dismissed.contains(itemId) || entries.stream().anyMatch(entry -> entry.itemId() == itemId);
    }

    public boolean isEmpty() {
        return entries.isEmpty();
    }
}
