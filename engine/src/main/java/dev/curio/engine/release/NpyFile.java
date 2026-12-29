package dev.curio.engine.release;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the plain NumPy arrays inside a release. Supports exactly the types a release uses.
 *
 * <p>Files are read in small pieces. Copying a big one at once, or from mapped memory, can't be
 * interrupted, and the JVM would make every request wait for it at its next pause.
 */
final class NpyFile {

    private static final byte[] MAGIC = {(byte) 0x93, 'N', 'U', 'M', 'P', 'Y'};
    private static final Pattern HEADER = Pattern.compile(
            "'descr':\\s*'([^']+)'.*'fortran_order':\\s*(True|False).*'shape':\\s*\\(([^)]*)\\)", Pattern.DOTALL);

    private static final int LONGEST_HEADER = 1 << 14;
    private static final int PIECE = 1 << 18;

    private final Path path;
    private final String type;
    private final int[] shape;
    private final long start;
    private final long bodySize;

    private NpyFile(Path path, String type, int[] shape, long start, long bodySize) {
        this.path = path;
        this.type = type;
        this.shape = shape;
        this.start = start;
        this.bodySize = bodySize;
    }

    static NpyFile open(Path path) throws IOException {
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.READ)) {
            ByteBuffer all = ByteBuffer.allocate((int) Math.min(channel.size(), LONGEST_HEADER))
                    .order(ByteOrder.LITTLE_ENDIAN);
            while (all.hasRemaining() && channel.read(all) >= 0) {
                // keep reading
            }
            all.flip();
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
            return new NpyFile(path, found.group(1), shape, all.position(), channel.size() - all.position());
        }
    }

    int[] shape() {
        return shape.clone();
    }

    float[] floats() throws IOException {
        float[] out = new float[expect("<f4", Float.BYTES)];
        read((piece, at) -> {
            FloatBuffer values = piece.asFloatBuffer();
            int count = values.remaining();
            values.get(out, at, count);
            return at + count;
        });
        return out;
    }

    int[] ints() throws IOException {
        int[] out = new int[expect("<i4", Integer.BYTES)];
        read((piece, at) -> {
            IntBuffer values = piece.asIntBuffer();
            int count = values.remaining();
            values.get(out, at, count);
            return at + count;
        });
        return out;
    }

    long[] longs() throws IOException {
        long[] out = new long[expect("<i8", Long.BYTES)];
        read((piece, at) -> {
            LongBuffer values = piece.asLongBuffer();
            int count = values.remaining();
            values.get(out, at, count);
            return at + count;
        });
        return out;
    }

    private interface Copy {
        /** Copies one piece to position `at` and returns the position after it. */
        int apply(ByteBuffer piece, int at);
    }

    private void read(Copy copy) throws IOException {
        ByteBuffer piece = ByteBuffer.allocateDirect((int) Math.min(PIECE, Math.max(bodySize, 1)))
                .order(ByteOrder.LITTLE_ENDIAN);
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.READ)) {
            channel.position(start);
            int at = 0;
            for (long left = bodySize; left > 0; left -= piece.limit()) {
                piece.clear().limit((int) Math.min(left, piece.capacity()));
                while (piece.hasRemaining()) {
                    if (channel.read(piece) < 0) {
                        throw new InvalidReleaseException(path.getFileName() + " ended too early");
                    }
                }
                at = copy.apply(piece.flip(), at);
            }
        }
    }

    private int expect(String wanted, int width) {
        if (!type.equals(wanted)) {
            throw new InvalidReleaseException(path.getFileName() + " holds " + type + ", expected " + wanted);
        }
        long count = 1;
        for (int side : shape) {
            count = Math.multiplyExact(count, side);
        }
        if (count * width != bodySize) {
            throw new InvalidReleaseException(path.getFileName() + " does not match its stated size");
        }
        return Math.toIntExact(count);
    }
}
