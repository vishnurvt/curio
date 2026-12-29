package dev.curio.engine.recommend;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class VarietyTest {

    private static final int[] RANKED = {0, 1, 2, 3, 4, 5};

    @Test
    void limitsGroupsAndFillsUpWithWhatWasSkipped() {
        int[] group = {7, 7, 7, 8, 9, 7};
        int[] brand = {1, 1, 1, 1, 1, 1};
        assertThat(Variety.apply(RANKED, group, brand, 5, 2, 9)).containsExactly(0, 1, 3, 4, 2);
    }

    @Test
    void limitsBrands() {
        int[] group = {1, 2, 3, 4, 5, 6};
        int[] brand = {3, 3, 3, 4, 4, 5};
        assertThat(Variety.apply(RANKED, group, brand, 4, 9, 1)).containsExactly(0, 3, 5, 1);
    }

    @Test
    void listingsWithoutABrandAreNeverLimited() {
        int[] group = {7, 7, 7, 7, 7, 7};
        assertThat(Variety.apply(RANKED, group, new int[6], 6, 1, 1)).containsExactly(0, 1, 2, 3, 4, 5);
    }

    @Test
    void anEmptyListStaysEmpty() {
        assertThat(Variety.apply(new int[0], new int[0], new int[0], 5, 1, 1)).isEmpty();
    }
}
