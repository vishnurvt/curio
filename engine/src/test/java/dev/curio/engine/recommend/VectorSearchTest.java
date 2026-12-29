package dev.curio.engine.recommend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import java.util.BitSet;
import java.util.Random;
import java.util.concurrent.CancellationException;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class VectorSearchTest {

    static Stream<VectorMath> maths() {
        return Stream.of(new VectorMath.PlainVectorMath(), new SimdVectorMath());
    }

    @ParameterizedTest
    @MethodSource("maths")
    void dotProductsAreRightForEveryLengthAndOffset(VectorMath math) {
        Random random = new Random(3);
        float[] a = floats(random, 200);
        float[] b = floats(random, 200);
        for (int length = 0; length <= 130; length++) {
            int from = random.nextInt(60);
            double expected = 0;
            for (int i = 0; i < length; i++) {
                expected += (double) a[from + i] * b[i];
            }
            assertThat((double) math.dot(a, from, b, 0, length)).isCloseTo(expected, within(1e-4));
        }
    }

    @Test
    void theTestRunUsesVectorInstructions() {
        assertThat(VectorMath.best().name()).startsWith("simd-");
    }

    @Test
    void findsTheNearestAndSkipsHidden() {
        float[] vectors = {1, 0, 0, 1, 0.9f, 0.1f, -1, 0};
        VectorIndex index = new VectorIndex(vectors, 2, VectorMath.best());
        assertThat(index.search(new float[] {1, 0}, 2, new BitSet(), new Cancellation()))
                .containsExactly(0, 2);
        BitSet hidden = new BitSet();
        hidden.set(0);
        assertThat(index.search(new float[] {1, 0}, 2, hidden, new Cancellation()))
                .containsExactly(2, 1);
    }

    @Test
    void asksForMoreThanThereIs() {
        VectorIndex index = new VectorIndex(new float[] {1, 0, 0, 1}, 2, VectorMath.best());
        assertThat(index.search(new float[] {1, 0}, 50, new BitSet(), new Cancellation()))
                .containsExactly(0, 1);
    }

    @Test
    void stopsWhenCancelled() {
        VectorIndex index = new VectorIndex(new float[4], 2, VectorMath.best());
        Cancellation cancelled = new Cancellation();
        cancelled.cancel();
        assertThatThrownBy(() -> index.search(new float[2], 1, new BitSet(), cancelled))
                .isInstanceOf(CancellationException.class);
    }

    private static float[] floats(Random random, int n) {
        float[] out = new float[n];
        for (int i = 0; i < n; i++) {
            out[i] = random.nextFloat() * 2 - 1;
        }
        return out;
    }
}
