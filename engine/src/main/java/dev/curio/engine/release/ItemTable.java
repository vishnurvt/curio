package dev.curio.engine.release;

import java.util.Arrays;

/**
 * The listings a release knows about, as parallel arrays. A "place" is a position in these arrays.
 * Ids are ascending, so a listing is found with a binary search.
 *
 * @param popularity log(1 + recent popularity)
 * @param freshness log(1 + days since the listing was first seen)
 */
public record ItemTable(
        long[] ids,
        int[] group,
        int[] brand,
        int[] category,
        int[] subcategory,
        int[] condition,
        float[] logPrice,
        float[] popularity,
        float[] freshness) {

    public static final int UNKNOWN = -1;

    public ItemTable {
        int n = ids.length;
        if (n == 0) {
            throw new InvalidReleaseException("the release has no listings");
        }
        for (int length : new int[] {
            group.length,
            brand.length,
            category.length,
            subcategory.length,
            condition.length,
            logPrice.length,
            popularity.length,
            freshness.length
        }) {
            if (length != n) {
                throw new InvalidReleaseException("listing arrays have different lengths");
            }
        }
        for (int i = 1; i < n; i++) {
            if (ids[i] <= ids[i - 1]) {
                throw new InvalidReleaseException("listing ids are not in ascending order");
            }
        }
        requireNotNegative("group", group);
        requireNotNegative("brand", brand);
        requireNotNegative("category", category);
        requireNotNegative("subcategory", subcategory);
        requireFinite("logPrice", logPrice);
        requireFinite("popularity", popularity);
        requireFinite("freshness", freshness);
    }

    public int size() {
        return ids.length;
    }

    /** Position of a listing, or {@link #UNKNOWN}. */
    public int placeOf(long itemId) {
        int found = Arrays.binarySearch(ids, itemId);
        return found >= 0 ? found : UNKNOWN;
    }

    private static void requireNotNegative(String name, int[] values) {
        for (int value : values) {
            if (value < 0) {
                throw new InvalidReleaseException(name + " has a negative key");
            }
        }
    }

    static void requireFinite(String name, float[] values) {
        for (float value : values) {
            if (!Float.isFinite(value)) {
                throw new InvalidReleaseException(name + " has a value that is not a number");
            }
        }
    }
}
