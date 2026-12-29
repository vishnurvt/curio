package dev.curio.engine.recommend;

import dev.curio.engine.release.ItemTable;
import java.util.List;

/**
 * The ranker's inputs. This mirrors `features` in ml/src/curio/recommend.py number for number, and
 * the worked examples inside every release fail to load if the two ever drift apart.
 */
public final class Features {

    public static final List<String> NAMES = List.of(
            "visitor_match",
            "group_match",
            "popularity",
            "closest_recent",
            "newest_recent",
            "keen_recent",
            "price_gap",
            "price_above",
            "same_brand",
            "same_group",
            "same_category",
            "same_subcategory",
            "history_size",
            "condition",
            "freshness");

    public static final int COUNT = NAMES.size();

    private Features() {}

    /** One row of {@link #COUNT} numbers per candidate. */
    static float[] of(
            int[] candidates,
            float[] visitor,
            KnownHistory history,
            GroupScores.Match groups,
            ItemTable items,
            VectorIndex index) {
        int seen = history.size();
        float usualPrice = 0;
        int keen = 0;
        for (int i = 0; i < seen; i++) {
            usualPrice += items.logPrice()[history.place(i)];
            if (history.strength(i) >= 2) {
                keen++;
            }
        }
        usualPrice /= seen;
        float historySize = (float) Math.log1p(seen);

        float[] out = new float[candidates.length * COUNT];
        for (int c = 0; c < candidates.length; c++) {
            int place = candidates[c];
            float closest = -1;
            float newest = 0;
            float keenSum = 0;
            int sameBrand = 0;
            int sameGroup = 0;
            int sameCategory = 0;
            int sameSubcategory = 0;
            for (int i = 0; i < seen; i++) {
                int past = history.place(i);
                float alike = index.similarity(place, past);
                closest = Math.max(closest, alike);
                if (i == 0) {
                    newest = alike;
                }
                if (history.strength(i) >= 2) {
                    keenSum += alike;
                }
                sameBrand += same(items.brand(), place, past);
                sameGroup += same(items.group(), place, past);
                sameCategory += same(items.category(), place, past);
                sameSubcategory += same(items.subcategory(), place, past);
            }
            float priceDifference = items.logPrice()[place] - usualPrice;
            int at = c * COUNT;
            out[at++] = index.dot(visitor, place);
            out[at++] = (float) Math.log1p(groups.of(place));
            out[at++] = items.popularity()[place];
            out[at++] = closest;
            out[at++] = newest;
            out[at++] = keenSum / Math.max(1, keen);
            out[at++] = Math.abs(priceDifference);
            out[at++] = Math.max(0, priceDifference);
            out[at++] = (float) sameBrand / seen;
            out[at++] = (float) sameGroup / seen;
            out[at++] = (float) sameCategory / seen;
            out[at++] = (float) sameSubcategory / seen;
            out[at++] = historySize;
            out[at++] = items.condition()[place];
            out[at] = items.freshness()[place];
        }
        return out;
    }

    /** Key 0 means unknown, and two unknowns are not the same thing. */
    private static int same(int[] keys, int a, int b) {
        return keys[a] != 0 && keys[a] == keys[b] ? 1 : 0;
    }
}
