package dev.curio.engine.recommend;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import java.nio.FloatBuffer;
import java.nio.LongBuffer;
import java.nio.file.Path;
import java.util.Map;

/** One exported model. Safe to use from many threads; must not be closed while in use. */
final class OnnxModel implements AutoCloseable {

    private final OrtEnvironment environment;
    private final OrtSession session;

    OnnxModel(Path path) throws OrtException {
        WindowsLibraries.check();
        environment = OrtEnvironment.getEnvironment();
        // Nothing about this engine is reported to anyone. The Dockerfile also sets the matching
        // environment variable, which takes effect before the library starts.
        environment.setTelemetry(false);
        try (OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
            // Requests already run side by side, so each one stays on a single thread.
            options.setIntraOpNumThreads(1);
            options.setInterOpNumThreads(1);
            options.setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL);
            options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
            session = environment.createSession(path.toString(), options);
        }
    }

    OnnxTensor tensor(float[] values, long... shape) throws OrtException {
        return OnnxTensor.createTensor(environment, FloatBuffer.wrap(values), shape);
    }

    OnnxTensor tensor(long[] values, long... shape) throws OrtException {
        return OnnxTensor.createTensor(environment, LongBuffer.wrap(values), shape);
    }

    /** Runs the model and returns its single output as a flat array. */
    float[] run(Map<String, OnnxTensor> inputs, Cancellation cancellation) throws OrtException {
        cancellation.check();
        try (OrtSession.RunOptions options = new OrtSession.RunOptions()) {
            cancellation.onCancel(() -> {
                try {
                    options.setTerminate(true);
                } catch (OrtException problem) {
                    throw new IllegalStateException("could not stop a model run", problem);
                }
            });
            try (OrtSession.Result result = session.run(inputs, options)) {
                FloatBuffer buffer = ((OnnxTensor) result.get(0)).getFloatBuffer();
                float[] out = new float[buffer.remaining()];
                buffer.get(out);
                return out;
            } finally {
                // The run options are freed next, so a late cancel must not touch them.
                cancellation.clearHook();
            }
        }
    }

    @Override
    public void close() throws OrtException {
        session.close();
    }
}
