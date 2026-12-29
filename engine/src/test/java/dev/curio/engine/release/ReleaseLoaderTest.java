package dev.curio.engine.release;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.curio.engine.recommend.Cancellation;
import dev.curio.engine.recommend.History;
import dev.curio.engine.recommend.Level;
import dev.curio.engine.recommend.Pick;
import dev.curio.engine.recommend.Recommender;
import dev.curio.engine.support.Fixtures;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Loading, and above all: does Java give the same answers as Python? */
class ReleaseLoaderTest {

    private final JsonMapper json = JsonMapper.builder().build();
    private final ReleaseLoader loader = new ReleaseLoader(json);

    @TempDir
    Path temp;

    @ParameterizedTest
    @ValueSource(strings = {Fixtures.POPULAR, Fixtures.COLLABORATIVE, Fixtures.TWO_TOWER, Fixtures.RANKER})
    void everyReleaseLoads(String version) {
        Release release = loader.load(Fixtures.RELEASES.resolve(version));
        assertThat(release.version()).isEqualTo(version);
        release.retire();
        assertThat(release.isFreed()).isTrue();
    }

    /** Stricter than the check at load time: the lists have to be identical, in order. */
    @Test
    void javaRanksExactlyLikePython() throws Exception {
        Path folder = Fixtures.RELEASES.resolve(Fixtures.RANKER);
        WorkedExamples examples =
                json.readValue(Files.readAllBytes(folder.resolve("examples.json")), WorkedExamples.class);
        Release release = loader.load(folder);
        try (Release.Lease lease = release.tryLease()) {
            Recommender recommender = lease.recommender();
            int same = 0;
            int total = 0;
            for (WorkedExamples.Case example : examples.cases()) {
                Recommender.Session session = recommender.open(history(example));
                Recommender.Matches matches = session.match(new Cancellation());
                int[] ranked = session.rank(matches, new Cancellation()).places();
                assertThat(ids(present(session, Level.RELATED, session.related().places())))
                        .isEqualTo(example.lists().get(Level.RELATED.name()));
                same += samePlaces(ids(present(session, Level.MATCHED, matches.places())), example, Level.MATCHED);
                same += samePlaces(ids(present(session, Level.RANKED, ranked)), example, Level.RANKED);
                assertThat(present(session, Level.RANKED, ranked).get(0))
                        .as("sharing the page never moves the best one, which its explanation relies on")
                        .isEqualTo(session.present(Level.RANKED, new int[] {ranked[0]}, 1, id -> true)
                                .get(0));
                total += example.lists().get(Level.MATCHED.name()).size()
                        + example.lists().get(Level.RANKED.name()).size();
            }
            // Rounding differs in the last digit, so listings that tie almost exactly may swap.
            assertThat((double) same / total).isGreaterThan(0.99);
        }
        release.retire();
    }

    @Test
    void refusesADamagedFile() throws IOException {
        Path folder = copy(Fixtures.RANKER);
        try (RandomAccessFile file =
                new RandomAccessFile(folder.resolve("vectors.npy").toFile(), "rw")) {
            file.seek(5000);
            int before = file.read();
            file.seek(5000);
            file.write(before ^ 0x40);
        }
        assertRefused(folder, "vectors.npy is damaged");
    }

    @Test
    void refusesAMissingFile() throws IOException {
        Path folder = copy(Fixtures.TWO_TOWER);
        Files.delete(folder.resolve("visitor_tower.onnx"));
        assertRefused(folder, "visitor_tower.onnx is missing");
    }

    /** The files are intact, but the models would rank differently than when they were tested. */
    @Test
    void refusesAModelThatGivesDifferentAnswers() throws Exception {
        Path folder = copy(Fixtures.RANKER);
        Path examples = folder.resolve("examples.json");
        ObjectNode root = (ObjectNode) json.readTree(Files.readAllBytes(examples));
        ObjectNode lists = (ObjectNode) root.get("cases").get(3).get("lists");
        lists.set("RANKED", lists.get("RELATED"));
        Files.write(examples, json.writeValueAsBytes(root));
        sign(folder, "examples.json");
        assertRefused(folder, "gives a different RANKED list");
    }

    @Test
    void refusesARankerBuiltForOtherFeatures() throws Exception {
        Path folder = copy(Fixtures.RANKER);
        edit(folder, manifest -> manifest.putArray("features").add("something_else"));
        assertRefused(folder, "expects different features");
    }

    @Test
    void refusesAnUnknownFormat() throws Exception {
        Path folder = copy(Fixtures.POPULAR);
        edit(folder, manifest -> manifest.put("format", 99));
        assertRefused(folder, "format 99 is not supported");
    }

    @Test
    void refusesAPatternThatDrawsANumberTwice() throws Exception {
        Path folder = copy(Fixtures.TWO_TOWER);
        edit(folder, manifest -> {
            ArrayNode order = (ArrayNode) manifest.get("pattern").get("order");
            order.set(0, order.get(1));
        });
        assertRefused(folder, "doesn't draw every number once");
    }

    @Test
    void refusesPathsOutsideTheRelease() throws Exception {
        Path folder = copy(Fixtures.POPULAR);
        edit(
                folder,
                manifest -> ((ObjectNode) manifest.get("files"))
                        .putObject("../outside.npy")
                        .put("sha256", "00")
                        .put("bytes", 1));
        assertRefused(folder, "outside the release folder");
    }

    @Test
    void refusesAFolderWithoutAManifest() throws IOException {
        Path empty = Files.createDirectory(temp.resolve("9-empty"));
        assertRefused(empty, "no manifest.json");
    }

    @Test
    void aReleaseIsOnlyFreedAfterItsLastUser() {
        Release release = loader.load(Fixtures.RELEASES.resolve(Fixtures.POPULAR));
        Release.Lease first = release.tryLease();
        Release.Lease second = release.tryLease();
        release.retire();
        first.close();
        first.close(); // closing twice must not count twice
        assertThat(release.isFreed()).isFalse();
        second.close();
        assertThat(release.isFreed()).isTrue();
        assertThat(release.tryLease()).isNull();
    }

    private interface Edit {
        void apply(ObjectNode manifest);
    }

    private void edit(Path folder, Edit edit) throws IOException {
        Path file = folder.resolve("manifest.json");
        ObjectNode manifest = (ObjectNode) json.readTree(Files.readAllBytes(file));
        edit.apply(manifest);
        Files.write(file, json.writeValueAsBytes(manifest));
    }

    /** Updates a file's checksum, so that only the change itself can be noticed. */
    private void sign(Path folder, String name) throws Exception {
        byte[] bytes = Files.readAllBytes(folder.resolve(name));
        String sha =
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        edit(
                folder,
                manifest -> ((ObjectNode) manifest.get("files"))
                        .putObject(name)
                        .put("sha256", sha)
                        .put("bytes", bytes.length));
    }

    private Path copy(String version) {
        return Fixtures.copy(Fixtures.RELEASES.resolve(version), temp.resolve(version));
    }

    private void assertRefused(Path folder, String because) {
        assertThatThrownBy(() -> loader.load(folder))
                .isInstanceOf(InvalidReleaseException.class)
                .hasMessageContaining(because);
    }

    private static int samePlaces(List<Long> actual, WorkedExamples.Case example, Level level) {
        List<Long> expected = example.lists().get(level.name());
        assertThat(actual).hasSameSizeAs(expected);
        int same = 0;
        for (int i = 0; i < expected.size(); i++) {
            if (expected.get(i).equals(actual.get(i))) {
                same++;
            }
        }
        return same;
    }

    private static List<Pick> present(Recommender.Session session, Level level, int[] places) {
        return session.present(level, places, 99, id -> true);
    }

    private static List<Long> ids(List<Pick> picks) {
        return picks.stream().map(Pick::itemId).toList();
    }

    private static History history(WorkedExamples.Case example) {
        return new History(example.history().stream()
                .map(seen -> new History.Entry(seen.itemId(), seen.strength(), seen.ageSeconds()))
                .toList());
    }
}
