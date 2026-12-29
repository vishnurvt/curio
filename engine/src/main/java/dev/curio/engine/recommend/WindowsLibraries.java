package dev.curio.engine.recommend;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Stops ONNX Runtime from taking the whole process down on Windows.
 *
 * <p>Java loads the Microsoft C++ library (msvcp140.dll) from its own folder when it starts, and
 * everything loaded later shares that copy. Older Java builds carry a version from before 14.40,
 * which ONNX Runtime can't work with: it crashes instead of reporting an error. So we look first.
 */
final class WindowsLibraries {

    /** File versions are stored as two 16-bit numbers in one integer. */
    static final int OLDEST_USABLE = 14 << 16 | 40;

    private static final int VERSION_BLOCK = 0xFEEF04BD;

    private WindowsLibraries() {}

    static void check() {
        if (System.getProperty("os.name", "").startsWith("Windows")) {
            check(Path.of(System.getProperty("java.home"), "bin", "msvcp140.dll"));
        }
    }

    static void check(Path library) {
        if (!Files.isRegularFile(library)) {
            return;
        }
        int version;
        try {
            version = version(Files.readAllBytes(library));
        } catch (IOException unreadable) {
            return;
        }
        if (version != 0 && version < OLDEST_USABLE) {
            throw new IllegalStateException(
                    "This Java build comes with version %d.%d of msvcp140.dll, and ONNX Runtime needs 14.40 or newer. Use a newer Java 17 build or run the engine in Docker. (%s)"
                            .formatted(version >>> 16, version & 0xFFFF, library));
        }
    }

    /** Major and minor version from the file's version block, or 0 when there is none. */
    static int version(byte[] file) {
        ByteBuffer bytes = ByteBuffer.wrap(file).order(ByteOrder.LITTLE_ENDIAN);
        for (int at = 0; at + 12 <= file.length; at += 4) {
            if (bytes.getInt(at) == VERSION_BLOCK) {
                return bytes.getInt(at + 8);
            }
        }
        return 0;
    }
}
