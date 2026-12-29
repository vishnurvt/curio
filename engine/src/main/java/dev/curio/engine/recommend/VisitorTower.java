package dev.curio.engine.recommend;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtException;
import java.nio.file.Path;
import java.util.Map;

/** Turns a visitor's recent listings into one vector. */
public final class VisitorTower implements AutoCloseable {

    private final OnnxModel model;
    private final int historyLength;

    public VisitorTower(Path path, int historyLength) throws OrtException {
        this.model = new OnnxModel(path);
        this.historyLength = historyLength;
    }

    float[] vector(KnownHistory history, VectorIndex index, Cancellation cancellation) throws OrtException {
        int dim = index.dim();
        float[] vectors = new float[historyLength * dim];
        long[] strengths = new long[historyLength];
        float[] logAges = new float[historyLength];
        for (int i = 0; i < history.size(); i++) {
            index.copyVector(history.place(i), vectors, i * dim);
            strengths[i] = history.strength(i);
            logAges[i] = (float) Math.log1p(Math.max(0, history.ageSeconds(i)));
        }
        try (OnnxTensor v = model.tensor(vectors, 1, historyLength, dim);
                OnnxTensor s = model.tensor(strengths, 1, historyLength);
                OnnxTensor a = model.tensor(logAges, 1, historyLength)) {
            float[] out = model.run(Map.of("vectors", v, "strengths", s, "log_ages", a), cancellation);
            if (out.length != dim) {
                throw new IllegalStateException("the visitor tower returned " + out.length + " numbers, not " + dim);
            }
            return out;
        }
    }

    @Override
    public void close() throws OrtException {
        model.close();
    }
}
