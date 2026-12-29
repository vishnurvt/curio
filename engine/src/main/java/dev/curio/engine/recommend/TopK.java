package dev.curio.engine.recommend;

import java.util.Arrays;

/**
 * Keeps the best k of many scored places without sorting them all. Equal scores go to the lower
 * place, which is the same rule the offline tests use.
 */
final class TopK {

    private final int[] places;
    private final float[] scores;
    private int size;

    TopK(int k) {
        if (k < 1) {
            throw new IllegalArgumentException("k must be at least 1");
        }
        places = new int[k];
        scores = new float[k];
    }

    /** The score a newcomer has to reach to have any chance. */
    float bar() {
        return size < places.length ? Float.NEGATIVE_INFINITY : scores[0];
    }

    void offer(int place, float score) {
        if (size < places.length) {
            int at = size++;
            while (at > 0) {
                int parent = (at - 1) >>> 1;
                if (!worse(place, score, places[parent], scores[parent])) {
                    break;
                }
                places[at] = places[parent];
                scores[at] = scores[parent];
                at = parent;
            }
            places[at] = place;
            scores[at] = score;
        } else if (worse(places[0], scores[0], place, score)) {
            sink(place, score);
        }
    }

    /** Best first. The collector is empty afterwards. */
    int[] drain() {
        int[] out = new int[size];
        while (size > 0) {
            out[size - 1] = places[0];
            size--;
            if (size > 0) {
                sink(places[size], scores[size]);
            }
        }
        return out;
    }

    private void sink(int place, float score) {
        int at = 0;
        while (true) {
            int child = 2 * at + 1;
            if (child >= size) {
                break;
            }
            if (child + 1 < size && worse(places[child + 1], scores[child + 1], places[child], scores[child])) {
                child++;
            }
            if (!worse(places[child], scores[child], place, score)) {
                break;
            }
            places[at] = places[child];
            scores[at] = scores[child];
            at = child;
        }
        places[at] = place;
        scores[at] = score;
    }

    private static boolean worse(int placeA, float scoreA, int placeB, float scoreB) {
        return scoreA < scoreB || (scoreA == scoreB && placeA > placeB);
    }

    @Override
    public String toString() {
        return Arrays.toString(Arrays.copyOf(places, size));
    }
}
