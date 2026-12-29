package dev.curio.engine.recommend;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtException;
import java.nio.file.Path;
import java.util.Map;

/** Scores candidates from their features. */
public final class RankerModel implements AutoCloseable {

    private final OnnxModel model;

    public RankerModel(Path path) throws OrtException {
        this.model = new OnnxModel(path);
    }

    float[] scores(float[] features, int candidates, Cancellation cancellation) throws OrtException {
        try (OnnxTensor input = model.tensor(features, candidates, Features.COUNT)) {
            float[] out = model.run(Map.of("features", input), cancellation);
            if (out.length != candidates) {
                throw new IllegalStateException("the ranker returned " + out.length + " scores, not " + candidates);
            }
            for (float score : out) {
                if (!Float.isFinite(score)) {
                    throw new IllegalStateException("the ranker returned a score that is not a number");
                }
            }
            return out;
        }
    }

    @Override
    public void close() throws OrtException {
        model.close();
    }
}
