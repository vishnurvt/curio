package dev.curio.engine.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

/** The made-up releases every test runs against. */
public final class Fixtures {

    public static final Path RELEASES =
            Path.of("..", "fixtures", "releases").toAbsolutePath().normalize();
    public static final String POPULAR = "1-popular";
    public static final String COLLABORATIVE = "2-collaborative";
    public static final String TWO_TOWER = "3-two-tower";
    public static final String RANKER = "4-ranker";

    private Fixtures() {}

    /** Copies a folder so a test can damage it. */
    public static Path copy(Path from, Path to) {
        try (Stream<Path> files = Files.walk(from)) {
            for (Path file : files.toList()) {
                Path target = to.resolve(from.relativize(file).toString());
                if (Files.isDirectory(file)) {
                    Files.createDirectories(target);
                } else {
                    Files.createDirectories(target.getParent());
                    Files.copy(file, target);
                }
            }
            return to;
        } catch (IOException problem) {
            throw new UncheckedIOException(problem);
        }
    }
}
