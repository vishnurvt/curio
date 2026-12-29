package dev.curio.engine.recommend;

import java.util.BitSet;
import java.util.Random;
import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;

/**
 * Time to compare one visitor with every listing in a catalogue the size of the real one, on one core. Run it with
 * {@code ./mvnw -Pbenchmark verify -DskipTests}.
 */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.SampleTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@Fork(
        value = 2,
        jvmArgsAppend = {"--add-modules", "jdk.incubator.vector"})
@Warmup(iterations = 3, time = 2)
@Measurement(iterations = 5, time = 2)
public class VectorSearchBenchmark {

    private static final int LISTINGS = 177_000;
    private static final int WANTED = 200;

    @Param({"plain", "simd"})
    String math;

    @Param({"64", "128"})
    int dim;

    private VectorIndex index;
    private float[] visitor;
    private BitSet hidden;

    @Setup
    public void setup() {
        Random random = new Random(1);
        float[] vectors = new float[LISTINGS * dim];
        for (int i = 0; i < vectors.length; i++) {
            vectors[i] = (float) random.nextGaussian();
        }
        visitor = new float[dim];
        for (int i = 0; i < dim; i++) {
            visitor[i] = (float) random.nextGaussian();
        }
        hidden = new BitSet();
        random.ints(20, 0, LISTINGS).forEach(hidden::set);
        index = new VectorIndex(
                vectors, dim, math.equals("simd") ? new SimdVectorMath() : new VectorMath.PlainVectorMath());
    }

    @Benchmark
    public int[] search() {
        return index.search(visitor, WANTED, hidden, new Cancellation());
    }
}
