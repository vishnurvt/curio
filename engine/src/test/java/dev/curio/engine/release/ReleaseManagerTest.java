package dev.curio.engine.release;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.curio.engine.CurioProperties;
import dev.curio.engine.support.Fixtures;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Which release ends up live, above all when something is wrong with the files on disk. */
class ReleaseManagerTest {

    private final JsonMapper json = JsonMapper.builder().build();

    @TempDir
    Path temp;

    private Path folder;

    @BeforeEach
    void twoReleases() {
        folder = temp.resolve("releases");
        Fixtures.copy(Fixtures.RELEASES.resolve(Fixtures.POPULAR), folder.resolve(Fixtures.POPULAR));
        Fixtures.copy(Fixtures.RELEASES.resolve(Fixtures.COLLABORATIVE), folder.resolve(Fixtures.COLLABORATIVE));
    }

    @Test
    void startsWithTheNewestAndRemembersTheChoice() {
        ReleaseManager first = start();
        assertThat(first.state().active()).isEqualTo(Fixtures.COLLABORATIVE);
        first.activate(Fixtures.POPULAR);
        first.stop();
        ReleaseManager again = start();
        assertThat(again.state().active()).isEqualTo(Fixtures.POPULAR);
        assertThat(again.rollBack().active()).isEqualTo(Fixtures.COLLABORATIVE);
    }

    @Test
    void aRebuiltReleaseIsLoadedAgain() throws IOException {
        ReleaseManager releases = start();
        String since = releases.state().since();
        assertThat(releases.activate(Fixtures.COLLABORATIVE).since())
                .as("the same files: nothing to do")
                .isEqualTo(since);

        edit(Fixtures.COLLABORATIVE, manifest -> manifest.put("title", "Rebuilt"));
        releases.activate(Fixtures.COLLABORATIVE);
        assertThat(releases.liveManifest().title()).isEqualTo("Rebuilt");
    }

    @Test
    void aDamagedReleaseIsRefusedWhileTheOldOneKeepsServing() throws IOException {
        ReleaseManager releases = start();
        edit(Fixtures.POPULAR, manifest -> ((ObjectNode) manifest.get("serving")).put("listLength", -1));
        assertThatThrownBy(() -> releases.activate(Fixtures.POPULAR)).isInstanceOf(InvalidReleaseException.class);
        assertThat(releases.state().active()).isEqualTo(Fixtures.COLLABORATIVE);
        try (Release.Lease lease = releases.lease()) {
            assertThat(lease.release().isFreed()).isFalse();
        }
    }

    @Test
    void startsWithAnOlderReleaseWhenTheNewestIsBroken() throws IOException {
        edit(Fixtures.COLLABORATIVE, manifest -> ((ObjectNode) manifest.get("files")).putNull("ids.npy"));
        assertThat(start().state().active()).isEqualTo(Fixtures.POPULAR);
    }

    @Test
    void servesEvenWhenItCannotWriteDownWhatIsLive() throws IOException {
        Files.writeString(temp.resolve("state"), "a file where a folder should be");
        ReleaseManager releases = start(temp.resolve("state").resolve("live.json"));
        assertThat(releases.state().active()).isEqualTo(Fixtures.COLLABORATIVE);
        assertThatThrownBy(() -> releases.activate(Fixtures.POPULAR))
                .as("but a deliberate switch must be remembered")
                .hasMessageContaining("nothing was changed");
        assertThat(releases.state().active()).isEqualTo(Fixtures.COLLABORATIVE);
    }

    @Test
    void startsWithoutAnyRelease() {
        folder = temp.resolve("nothing-here");
        ReleaseManager releases = start();
        assertThat(releases.lease()).isNull();
        assertThat(releases.available()).isEmpty();
    }

    private ReleaseManager start() {
        return start(temp.resolve("live.json"));
    }

    private ReleaseManager start(Path stateFile) {
        CurioProperties properties = new CurioProperties(
                new CurioProperties.Releases(folder.toString(), stateFile.toString()),
                new CurioProperties.Serving(Duration.ofSeconds(1), Duration.ofSeconds(1), 1, 1, false),
                new CurioProperties.Visitors(1, Duration.ofMinutes(1), 1),
                new CurioProperties.Shop(List.of()));
        return new ReleaseManager(properties, new ReleaseLoader(json), json);
    }

    private void edit(String version, Consumer<ObjectNode> change) throws IOException {
        Path file = folder.resolve(version).resolve("manifest.json");
        ObjectNode manifest = (ObjectNode) json.readTree(Files.readAllBytes(file));
        change.accept(manifest);
        Files.write(file, json.writeValueAsBytes(manifest));
    }
}
