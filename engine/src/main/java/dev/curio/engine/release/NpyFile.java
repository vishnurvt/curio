package dev.curio.engine.release;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads the plain NumPy arrays inside a release. Supports exactly the types a release uses. */
final class NpyFile {

    private static final byte[] MAGIC = {(byte) 0x93, 'N', 'U', 'M', 'P', 'Y'};
    private static final Pattern HEADER = Pattern.compile(
            "'descr':\\s*'([^']+)'.*'fortran_order':\\s*(True|False).*'shape':\\s*\\(([^)]*)\\)", Pattern.DOTALL);

    private final Path path;
    private final String type;
    private final int[] shape;
    private final ByteBuffer body;

    private NpyFile(Path path, String type, int[] shape, ByteBuffer body) {
        this.path = path;
        this.type = type;
        this.shape = shape;
        this.body = body;
    }

    static NpyFile open(Path path) throws IOException {
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.READ)) {
            ByteBuffer all = channel.map(FileChannel.MapMode.READ_ONLY, 0, channel.size());
            all.order(ByteOrder.LITTLE_ENDIAN);
            byte[] magic = new byte[MAGIC.length];
            if (all.remaining() < 12) {
                throw new InvalidReleaseException(path.getFileName() + " is too short");
            }
            all.get(magic);
            if (!Arrays.equals(magic, MAGIC)) {
                throw new InvalidReleaseException(path.getFileName() + " is not a NumPy array");
            }
            int major = all.get();
            all.get();
            int headerLength = major == 1 ? Short.toUnsignedInt(all.getShort()) : all.getInt();
            if (headerLength < 0 || headerLength > all.remaining()) {
                throw new InvalidReleaseException(path.getFileName() + " has a broken header");
            }
            byte[] header = new byte[headerLength];
            all.get(header);
            Matcher found = HEADER.matcher(new String(header, StandardCharsets.ISO_8859_1));
            if (!found.find() || found.group(2).equals("True")) {
                throw new InvalidReleaseException(path.getFileName() + " has an unsupported layout");
            }
            int[] shape = Arrays.stream(found.group(3).split(","))
                    .map(String::trim)
                    .filter(part -> !part.isEmpty())
                    .mapToInt(Integer::parseInt)
                    .toArray();
            return new NpyFile(path, found.group(1), shape, all.slice().order(ByteOrder.LITTLE_ENDIAN));
        }
    }

    int[] shape() {
        return shape.clone();
    }

    float[] floats() {
        float[] out = new float[expect("<f4", Float.BYTES)];
        body.asFloatBuffer().get(out);
        return out;
    }

    int[] ints() {
        int[] out = new int[expect("<i4", Integer.BYTES)];
        body.asIntBuffer().get(out);
        return out;
    }

    long[] longs() {
        long[] out = new long[expect("<i8", Long.BYTES)];
        body.asLongBuffer().get(out);
        return out;
    }

    private int expect(String wanted, int width) {
        if (!type.equals(wanted)) {
            throw new InvalidReleaseException(path.getFileName() + " holds " + type + ", expected " + wanted);
        }
        long count = 1;
        for (int side : shape) {
            count = Math.multiplyExact(count, side);
        }
        if (count * width != body.remaining()) {
            throw new InvalidReleaseException(path.getFileName() + " does not match its stated size");
        }
        return Math.toIntExact(count);
    }
}
