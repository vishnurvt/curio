package dev.curio.engine.recommend;

import static org.assertj.core.api.Assertions.assertThat;

import dev.curio.engine.support.Fixtures;
import java.util.Arrays;
import java.util.Random;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;

/** Stops real model runs at random moments. The library frees native memory, so mistakes crash the JVM. */
class ModelCancelTest {

    private static final int CANDIDATES = 4_000;

    @Test
    void stoppingAModelPartWayDoesNotHarmTheNextRun() throws Exception {
        float[] features = new float[CANDIDATES * Features.NAMES.size()];
        Random random = new Random(5);
        for (int i = 0; i < features.length; i++) {
            features[i] = random.nextFloat();
        }
        ExecutorService worker = Executors.newSingleThreadExecutor();
        try (RankerModel ranker =
                new RankerModel(Fixtures.RELEASES.resolve(Fixtures.RANKER).resolve("ranker.onnx"))) {
            float[] expected = ranker.scores(features, CANDIDATES, new Cancellation());
            int stopped = 0;
            for (int round = 0; round < 400; round++) {
                Cancellation cancellation = new Cancellation();
                Future<float[]> run = worker.submit(() -> ranker.scores(features, CANDIDATES, cancellation));
                long until = System.nanoTime() + random.nextInt(1_500_000);
                while (System.nanoTime() < until) {
                    Thread.onSpinWait();
                }
                cancellation.cancel();
                try {
                    assertThat(Arrays.equals(run.get(), expected)).isTrue();
                } catch (ExecutionException interrupted) {
                    stopped++;
                }
            }
            assertThat(stopped).as("some runs were stopped").isPositive();
            assertThat(ranker.scores(features, CANDIDATES, new Cancellation())).containsExactly(expected);
        } finally {
            worker.shutdownNow();
        }
    }
}
