package dev.curio.engine.recommend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.util.Arrays;
import java.util.Random;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** The first two tests use the same lists as test_models.py, and expect the same answers. */
class SharedPageTest {

    private static final int[] EVERYTHING_FIRST = {0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 2, 3};

    @Test
    void everyNewInterestGetsItsPlaces() {
        assertThat(firstSix(EVERYTHING_FIRST, 2)).containsExactly(0, 1, 2, 8, 9, 11);
        assertThat(firstSix(EVERYTHING_FIRST, 1)).containsExactly(0, 1, 2, 3, 8, 11);
    }

    @Test
    void aPageThatIsAlreadyFairStaysAsItWas() {
        int[] fair = {0, 1, 2, 0, 1, 2, 0};
        assertThat(share(fair, 2)).isEqualTo(IntStream.range(0, 7).toArray());
        assertThat(share(new int[9], 2)).isEqualTo(IntStream.range(0, 9).toArray());
        assertThat(share(new int[0], 2)).isEmpty();
    }

    @Test
    void nothingIsLostOrRepeatedWhateverTheList() {
        Random random = new Random(12);
        for (int round = 0; round < 2_000; round++) {
            int[] interests = random.ints(random.nextInt(40), 0, 6).toArray();
            int promised = random.nextInt(4);
            assertThatCode(() -> assertThat(
                                    Arrays.stream(share(interests, promised)).sorted())
                            .containsExactly(
                                    IntStream.range(0, interests.length).boxed().toArray(Integer[]::new)))
                    .doesNotThrowAnyException();
            int[] page = Arrays.copyOf(share(interests, promised), Math.min(6, interests.length));
            for (int interest = 0; interest < 3 && 3 * promised <= 6; interest++) {
                int wanted = interest;
                long possible =
                        Arrays.stream(interests).filter(one -> one == wanted).count();
                assertThat(Arrays.stream(page)
                                .filter(at -> interests[at] == wanted)
                                .count())
                        .isGreaterThanOrEqualTo(Math.min(promised, possible));
            }
        }
    }

    private static int[] firstSix(int[] interests, int promised) {
        return Arrays.copyOf(share(interests, promised), 6);
    }

    private static int[] share(int[] interests, int promised) {
        return SharedPage.apply(IntStream.range(0, interests.length).toArray(), interests, 6, 3, promised);
    }
}
