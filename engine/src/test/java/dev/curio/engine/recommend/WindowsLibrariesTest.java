package dev.curio.engine.recommend;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WindowsLibrariesTest {

    @TempDir
    Path folder;

    @Test
    void refusesAnOldLibraryAndNamesIt() throws IOException {
        assertThatThrownBy(() -> WindowsLibraries.check(library(14, 29)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("version 14.29")
                .hasMessageContaining("msvcp140.dll");
    }

    @Test
    void acceptsNewUnknownAndMissingLibraries() throws IOException {
        Path recent = library(14, 40);
        Path odd = Files.write(folder.resolve("odd.dll"), new byte[] {1, 2, 3});
        assertThatCode(() -> {
                    WindowsLibraries.check(recent);
                    WindowsLibraries.check(odd);
                    WindowsLibraries.check(folder.resolve("missing.dll"));
                })
                .doesNotThrowAnyException();
    }

    private Path library(int major, int minor) throws IOException {
        ByteBuffer bytes = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN);
        bytes.putInt(16, 0xFEEF04BD).putInt(24, major << 16 | minor);
        return Files.write(folder.resolve("msvcp140.dll"), bytes.array());
    }
}
