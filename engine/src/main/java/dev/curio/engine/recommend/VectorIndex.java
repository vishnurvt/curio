package dev.curio.engine.recommend;

import java.util.BitSet;

/**
 * Exact nearest-neighbour search over every listing vector. Checking all of them takes a couple of
 * milliseconds at this size, so there is no approximate index to build, tune or get wrong.
 */
public final class VectorIndex {

    /** How many listings to check between looks at the cancel flag. */
    private static final int BLOCK = 8192;

    private final float[] vectors;
    private final int dim;
    private final int size;
    private final VectorMath math;

    public VectorIndex(float[] vectors, int dim, VectorMath math) {
        if (dim < 1 || vectors.length % dim != 0) {
            throw new IllegalArgumentException("vectors do not divide into rows of " + dim);
        }
        this.vectors = vectors;
        this.dim = dim;
        this.size = vectors.length / dim;
        this.math = math;
    }

    /** The k best places for a query, best first, leaving out the hidden ones. */
    public int[] search(float[] query, int k, BitSet hidden, Cancellation cancellation) {
        return search(query, k, hidden, null, cancellation);
    }

    /** @param scores gets every listing's score when it isn't null, with hidden ones below all others */
    int[] search(float[] query, int k, BitSet hidden, float[] scores, Cancellation cancellation) {
        TopK top = new TopK(Math.min(k, size));
        for (int start = 0; start < size; start += BLOCK) {
            cancellation.check();
            int end = Math.min(start + BLOCK, size);
            for (int place = start; place < end; place++) {
                float score = math.dot(query, 0, vectors, place * dim, dim);
                if (scores != null) {
                    scores[place] = hidden.get(place) ? Float.NEGATIVE_INFINITY : score;
                }
                if (score >= top.bar() && !hidden.get(place)) {
                    top.offer(place, score);
                }
            }
        }
        return top.drain();
    }

    public float dot(float[] query, int place) {
        return math.dot(query, 0, vectors, place * dim, dim);
    }

    /** Similarity between two listings. */
    public float similarity(int placeA, int placeB) {
        return math.dot(vectors, placeA * dim, vectors, placeB * dim, dim);
    }

    public void copyVector(int place, float[] target, int at) {
        System.arraycopy(vectors, place * dim, target, at, dim);
    }

    public int dim() {
        return dim;
    }

    public int size() {
        return size;
    }
}
