package dev.curio.engine.recommend;

import dev.curio.engine.release.ItemTable;
import java.util.BitSet;

/**
 * A visitor's history as one release sees it: positions in its listing table. Listings the release
 * doesn't know are left out. Models read the newest entries, but everything seen or dismissed is
 * hidden.
 */
final class KnownHistory {

    private final int[] places;
    private final int[] strengths;
    private final int[] ages;
    private final int size;
    private final int met;
    private final BitSet seen;

    KnownHistory(History history, ItemTable items, int historyLength) {
        places = new int[historyLength];
        strengths = new int[historyLength];
        ages = new int[historyLength];
        seen = new BitSet(items.size());
        int used = 0;
        int known = 0;
        for (History.Entry entry : history.entries()) {
            int place = items.placeOf(entry.itemId());
            if (place == ItemTable.UNKNOWN) {
                continue;
            }
            seen.set(place);
            known++;
            if (used < historyLength) {
                places[used] = place;
                strengths[used] = entry.strength();
                ages[used] = entry.ageSeconds();
                used++;
            }
        }
        size = used;
        met = known;
        for (long id : history.dismissed()) {
            int place = items.placeOf(id);
            if (place != ItemTable.UNKNOWN) {
                seen.set(place);
            }
        }
    }

    int size() {
        return size;
    }

    /** Every listing the visitor showed interest in, including those too old for the models to read. */
    int met() {
        return met;
    }

    boolean isEmpty() {
        return size == 0;
    }

    int place(int i) {
        return places[i];
    }

    int strength(int i) {
        return strengths[i];
    }

    int ageSeconds(int i) {
        return ages[i];
    }

    BitSet seen() {
        return seen;
    }
}
