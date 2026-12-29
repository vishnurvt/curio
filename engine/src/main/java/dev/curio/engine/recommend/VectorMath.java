package dev.curio.engine.recommend;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Dot products. Uses the processor's vector instructions when Java was started with that module. */
public interface VectorMath {

    /** Dot product of a[aFrom..] and b[bFrom..] over `length` numbers. */
    float dot(float[] a, int aFrom, float[] b, int bFrom, int length);

    String name();

    static VectorMath best() {
        if (ModuleLayer.boot().findModule("jdk.incubator.vector").isPresent()) {
            try {
                return new SimdVectorMath();
            } catch (LinkageError | RuntimeException problem) {
                Logger log = LoggerFactory.getLogger(VectorMath.class);
                log.warn("Vector instructions are not usable, continuing with plain Java", problem);
            }
        }
        return new PlainVectorMath();
    }

    /** Works everywhere. Four running sums let the processor overlap the additions. */
    final class PlainVectorMath implements VectorMath {

        @Override
        public float dot(float[] a, int aFrom, float[] b, int bFrom, int length) {
            float s0 = 0;
            float s1 = 0;
            float s2 = 0;
            float s3 = 0;
            int i = 0;
            for (; i <= length - 4; i += 4) {
                s0 += a[aFrom + i] * b[bFrom + i];
                s1 += a[aFrom + i + 1] * b[bFrom + i + 1];
                s2 += a[aFrom + i + 2] * b[bFrom + i + 2];
                s3 += a[aFrom + i + 3] * b[bFrom + i + 3];
            }
            for (; i < length; i++) {
                s0 += a[aFrom + i] * b[bFrom + i];
            }
            return s0 + s1 + s2 + s3;
        }

        @Override
        public String name() {
            return "plain";
        }
    }
}
