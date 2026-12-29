package dev.curio.engine.recommend;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/** Keeps one brand or product group from filling the whole list. */
final class Variety {

    private Variety() {}

    /**
     * Walks down a ranked list and skips listings whose group or brand is already well shown. Skipped
     * listings fill the end if there is not enough variety. Listings without a brand (0) are never
     * limited: "no brand" in one category is not a product group, just things nobody labelled.
     */
    static int[] apply(int[] ranked, int[] group, int[] brand, int length, int maxPerGroup, int maxPerBrand) {
        int[] chosen = new int[Math.min(length, ranked.length)];
        int[] skipped = new int[ranked.length];
        int chosenCount = 0;
        int skippedCount = 0;
        Map<Integer, Integer> groups = new HashMap<>();
        Map<Integer, Integer> brands = new HashMap<>();
        for (int place : ranked) {
            if (chosenCount == chosen.length) {
                break;
            }
            int g = group[place];
            int b = brand[place];
            if (b > 0 && (groups.getOrDefault(g, 0) >= maxPerGroup || brands.getOrDefault(b, 0) >= maxPerBrand)) {
                skipped[skippedCount++] = place;
                continue;
            }
            groups.merge(g, 1, Integer::sum);
            brands.merge(b, 1, Integer::sum);
            chosen[chosenCount++] = place;
        }
        for (int i = 0; i < skippedCount && chosenCount < chosen.length; i++) {
            chosen[chosenCount++] = skipped[i];
        }
        return Arrays.copyOf(chosen, chosenCount);
    }
}
