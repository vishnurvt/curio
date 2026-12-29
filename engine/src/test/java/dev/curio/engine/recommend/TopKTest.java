package dev.curio.engine.recommend;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Comparator;
import java.util.Random;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class TopKTest {

    @Test
    void matchesAFullSortIncludingTies() {
        Random random = new Random(1);
        for (int round = 0; round < 200; round++) {
            int n = 1 + random.nextInt(300);
            int k = 1 + random.nextInt(50);
            float[] scores = new float[n];
            TopK top = new TopK(k);
            for (int place = 0; place < n; place++) {
                scores[place] = random.nextInt(12); // few distinct values, so many ties
                top.offer(place, scores[place]);
            }
            int[] expected = IntStream.range(0, n)
                    .boxed()
                    .sorted(Comparator.<Integer>comparingDouble(p -> -scores[p]).thenComparingInt(p -> p))
                    .limit(k)
                    .mapToInt(Integer::intValue)
                    .toArray();
            assertThat(top.drain()).isEqualTo(expected);
        }
    }

    @Test
    void theOrderOfArrivalDoesNotMatter() {
        TopK forwards = new TopK(3);
        TopK backwards = new TopK(3);
        for (int i = 0; i < 10; i++) {
            forwards.offer(i, 1);
            backwards.offer(9 - i, 1);
        }
        assertThat(forwards.drain()).containsExactly(0, 1, 2);
        assertThat(backwards.drain()).containsExactly(0, 1, 2);
    }
}
