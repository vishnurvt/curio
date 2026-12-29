package dev.curio.engine.recommend;

import dev.curio.engine.release.ItemTable;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.PriorityQueue;
import java.util.stream.IntStream;

/** Popular listings, overall and by category, sorted once when a release loads. */
final class Popularity {

    private final ItemTable items;
    private final int[] overall;
    private final int[][] byCategory;

    Popularity(ItemTable items) {
        this.items = items;
        float[] popularity = items.popularity();
        overall = IntStream.range(0, items.size())
                .boxed()
                .sorted(Comparator.<Integer>comparingDouble(p -> -popularity[p]).thenComparingInt(p -> p))
                .mapToInt(Integer::intValue)
                .toArray();
        int categories = Arrays.stream(items.category()).max().orElse(0) + 1;
        int[] sizes = new int[categories];
        for (int category : items.category()) {
            sizes[category]++;
        }
        byCategory = new int[categories][];
        for (int c = 0; c < categories; c++) {
            byCategory[c] = new int[sizes[c]];
        }
        int[] next = new int[categories];
        for (int place : overall) {
            int category = items.category()[place];
            byCategory[category][next[category]++] = place;
        }
    }

    /** The most popular listings, best first. */
    int[] overall(int k, BitSet hidden) {
        return Arrays.stream(overall)
                .filter(place -> !hidden.get(place))
                .limit(k)
                .toArray();
    }

    /** Popular listings in the visitor's categories, weighted by how much of the history each one holds. */
    int[] inCategoriesOf(KnownHistory history, int k) {
        int[] counts = new int[byCategory.length];
        for (int i = 0; i < history.size(); i++) {
            counts[items.category()[history.place(i)]]++;
        }
        PriorityQueue<Cursor> queue = new PriorityQueue<>();
        for (int c = 0; c < counts.length; c++) {
            if (counts[c] > 0) {
                Cursor cursor = new Cursor(byCategory[c], (float) counts[c] / history.size(), history.seen());
                if (cursor.advance()) {
                    queue.add(cursor);
                }
            }
        }
        int[] out = new int[k];
        int count = 0;
        while (count < k && !queue.isEmpty()) {
            Cursor best = queue.poll();
            out[count++] = best.place;
            if (best.advance()) {
                queue.add(best);
            }
        }
        return Arrays.copyOf(out, count);
    }

    /** Walks down one category, best first. */
    private final class Cursor implements Comparable<Cursor> {

        private final int[] sorted;
        private final float share;
        private final BitSet hidden;
        private int at;
        private int place;
        private float score;

        Cursor(int[] sorted, float share, BitSet hidden) {
            this.sorted = sorted;
            this.share = share;
            this.hidden = hidden;
        }

        boolean advance() {
            while (at < sorted.length) {
                int candidate = sorted[at++];
                float value = share * items.popularity()[candidate];
                if (!hidden.get(candidate) && value > 0) {
                    place = candidate;
                    score = value;
                    return true;
                }
            }
            return false;
        }

        @Override
        public int compareTo(Cursor other) {
            int byScore = Float.compare(other.score, score);
            return byScore != 0 ? byScore : Integer.compare(place, other.place);
        }
    }
}
