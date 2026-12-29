package dev.curio.engine.events;

import dev.curio.engine.recommend.History;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One visitor's recent activity: one entry per listing, newest last. The rules match
 * ml/src/curio/history.py, which the models were trained on. Not thread safe; the owner locks.
 */
final class VisitorMemory {

    /**
     * What is known about one listing for this visitor.
     *
     * @param dismissed not for them; any later interest undoes this
     */
    record Interest(boolean liked, boolean inCart, boolean dismissed, long lastAtMillis) {

        int strength() {
            return inCart ? 3 : liked ? 2 : 1;
        }
    }

    private final int limit;
    private final LinkedHashMap<Long, Interest> byItem = new LinkedHashMap<>();

    VisitorMemory(int limit) {
        this.limit = limit;
    }

    /** Used when loading from the database, oldest first. */
    void restore(long itemId, Interest interest) {
        byItem.remove(itemId);
        byItem.put(itemId, interest);
        trim();
    }

    /**
     * False when only the database knows enough. The memory is full, and either it has no entry for
     * this listing, so an older like may have been trimmed away, or the action makes room for a
     * listing that was trimmed.
     */
    boolean canApply(long itemId, Action action) {
        return byItem.size() < limit || (byItem.containsKey(itemId) && action != Action.FORGET);
    }

    void apply(long itemId, Action action, long atMillis) {
        Interest known = byItem.get(itemId);
        if (action.takesBack()) {
            if (known != null) {
                // Keeps its position: changing your mind is not fresh interest.
                byItem.put(
                        itemId,
                        action == Action.UNLIKE
                                ? new Interest(false, known.inCart(), known.dismissed(), known.lastAtMillis())
                                : new Interest(known.liked(), false, known.dismissed(), known.lastAtMillis()));
            }
            return;
        }
        if (action == Action.FORGET) {
            byItem.remove(itemId);
            return;
        }
        boolean liked = action == Action.LIKE || (known != null && known.liked());
        boolean inCart = action == Action.ADD_TO_CART || (known != null && known.inCart());
        long at = known == null ? atMillis : Math.max(atMillis, known.lastAtMillis());
        restore(
                itemId,
                action == Action.DISMISS
                        ? new Interest(false, false, true, at)
                        : new Interest(liked, inCart, false, at));
    }

    History snapshot(long nowMillis) {
        List<History.Entry> entries = new ArrayList<>(byItem.size());
        Set<Long> dismissed = new HashSet<>();
        for (Map.Entry<Long, Interest> entry : byItem.entrySet()) {
            Interest interest = entry.getValue();
            if (interest.dismissed()) {
                dismissed.add(entry.getKey());
                continue;
            }
            long age = Math.max(0, (nowMillis - interest.lastAtMillis()) / 1000);
            entries.add(new History.Entry(entry.getKey(), interest.strength(), (int) Math.min(age, Integer.MAX_VALUE)));
        }
        Collections.reverse(entries);
        return new History(entries, dismissed);
    }

    private void trim() {
        Iterator<Long> oldest = byItem.keySet().iterator();
        while (byItem.size() > limit) {
            oldest.next();
            oldest.remove();
        }
    }
}
