package dev.curio.engine.recommend;

import java.util.Arrays;

/** Keeps places on the first page for each of a visitor's newest interests. */
final class SharedPage {

    private SharedPage() {}

    /**
     * The best remaining listing always goes next, until the places left on the page are only just
     * enough to keep the promises. A visitor with a single interest gets the list as it was.
     *
     * @param ordered a list that is already in order
     * @param interests the interest of each listing in it, 0 for the newest
     * @param page how many listings the first page has
     * @param sharing how many of the newest interests are promised places
     * @param promised how many places each of them is promised, if it has that many listings
     */
    static int[] apply(int[] ordered, int[] interests, int page, int sharing, int promised) {
        int[] waiting = new int[sharing];
        for (int interest : interests) {
            if (interest < sharing && waiting[interest] < promised) {
                waiting[interest]++;
            }
        }
        int owed = Arrays.stream(waiting).sum();
        boolean[] placed = new boolean[ordered.length];
        int[] out = new int[ordered.length];
        int count = 0;
        while (count < ordered.length && count < page) {
            int next = next(placed, interests, waiting, owed >= page - count && owed > 0);
            placed[next] = true;
            out[count++] = ordered[next];
            if (interests[next] < sharing && waiting[interests[next]] > 0) {
                waiting[interests[next]]--;
                owed--;
            }
        }
        for (int i = 0; i < ordered.length; i++) {
            if (!placed[i]) {
                out[count++] = ordered[i];
            }
        }
        return out;
    }

    private static int next(boolean[] placed, int[] interests, int[] waiting, boolean onlyPromised) {
        for (int i = 0; i < placed.length; i++) {
            if (!placed[i] && (!onlyPromised || (interests[i] < waiting.length && waiting[interests[i]] > 0))) {
                return i;
            }
        }
        throw new IllegalStateException("a promise was made for a listing that isn't there");
    }
}
