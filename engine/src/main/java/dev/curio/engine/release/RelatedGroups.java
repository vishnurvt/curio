package dev.curio.engine.release;

/** For each product group, the groups the same shoppers care about. Row g spans pointer[g] to pointer[g + 1]. */
public record RelatedGroups(long[] pointer, int[] index, float[] score) {

    public RelatedGroups {
        if (pointer.length == 0 || pointer[0] != 0 || pointer[pointer.length - 1] != index.length) {
            throw new InvalidReleaseException("related groups do not line up");
        }
        if (index.length != score.length) {
            throw new InvalidReleaseException("related groups and scores have different lengths");
        }
        for (int i = 1; i < pointer.length; i++) {
            if (pointer[i] < pointer[i - 1]) {
                throw new InvalidReleaseException("related groups are out of order");
            }
        }
        for (int group : index) {
            if (group < 0 || group >= pointer.length - 1) {
                throw new InvalidReleaseException("related groups point outside the table");
            }
        }
        ItemTable.requireFinite("related group score", score);
    }

    public int groups() {
        return pointer.length - 1;
    }

    /** No relations at all, for releases without collaborative filtering. */
    static RelatedGroups none(int groups) {
        return new RelatedGroups(new long[groups + 1], new int[0], new float[0]);
    }
}
