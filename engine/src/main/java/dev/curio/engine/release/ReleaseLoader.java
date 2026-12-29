package dev.curio.engine.release;

import ai.onnxruntime.OrtException;
import dev.curio.engine.recommend.Cancellation;
import dev.curio.engine.recommend.Features;
import dev.curio.engine.recommend.History;
import dev.curio.engine.recommend.Level;
import dev.curio.engine.recommend.Pick;
import dev.curio.engine.recommend.RankerModel;
import dev.curio.engine.recommend.Recommender;
import dev.curio.engine.recommend.VectorIndex;
import dev.curio.engine.recommend.VectorMath;
import dev.curio.engine.recommend.VisitorTower;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads a release from disk and refuses it unless everything adds up: file checksums, sizes, values,
 * and the worked examples, which must give the same answers here as they did when it was built.
 * Running the examples also warms the models up before real visitors arrive.
 */
@Component
public class ReleaseLoader {

    private static final Logger log = LoggerFactory.getLogger(ReleaseLoader.class);

    /**
     * Rounds of worked examples. Code that has just started is slow until it has run many times, and
     * the first real request shouldn't be the one to find out. After that one round is the check
     * itself, and a second one settles the new models.
     */
    private static final int WARM_UP_ROUNDS = 20;

    private static final int ROUNDS = 2;

    private static final float VECTOR_TOLERANCE = 1e-3f;

    /**
     * Share of each list that must be in the expected place, give or take {@link #WIGGLE}. Rounding
     * can swap listings with nearly equal scores, or push one across the end of the list.
     */
    private static final double LIST_AGREEMENT = 0.9;

    private static final int WIGGLE = 2;

    private final JsonMapper json;
    private final VectorMath math = VectorMath.best();
    private volatile boolean warm;

    public ReleaseLoader(JsonMapper json) {
        this.json = json;
        log.info("Vector maths: {}", math.name());
    }

    public Release load(Path folder) {
        VisitorTower tower = null;
        RankerModel ranker = null;
        boolean finished = false;
        try {
            Manifest manifest = readManifest(folder);
            checkFiles(folder, manifest);
            ItemTable items = readItems(folder);
            if (items.size() != manifest.items()) {
                throw new InvalidReleaseException("the manifest states a different number of listings");
            }
            Manifest.Models models = manifest.models();
            RelatedGroups related;
            if (models.collaborative()) {
                related = new RelatedGroups(
                        array(folder, "related_pointer").longs(),
                        array(folder, "related_index").ints(),
                        array(folder, "related_score").floats());
            } else {
                related = RelatedGroups.none(max(items.group()) + 1);
            }
            if (max(items.group()) >= related.groups()) {
                throw new InvalidReleaseException("a listing has a product group outside the table");
            }
            VectorIndex index = null;
            if (models.twoTower()) {
                index = readVectors(folder, manifest);
                tower = new VisitorTower(folder.resolve("visitor_tower.onnx"), manifest.historyLength());
            }
            if (models.ranker()) {
                if (!Features.NAMES.equals(manifest.features())) {
                    throw new InvalidReleaseException("the ranker expects different features than this engine has");
                }
                ranker = new RankerModel(folder.resolve("ranker.onnx"));
            }
            Recommender recommender = new Recommender(manifest, items, related, index, tower, ranker);
            checkExamples(folder, recommender);
            warm |= models.ranker(); // only the ranker's examples touch everything
            Release release = new Release(manifest, fingerprint(folder), recommender, tower, ranker);
            finished = true;
            return release;
        } catch (IOException | UncheckedIOException | JacksonException problem) {
            throw new InvalidReleaseException("could not read the release: " + problem.getMessage(), problem);
        } catch (OrtException | ArithmeticException problem) {
            throw new InvalidReleaseException("a model could not be loaded: " + problem.getMessage(), problem);
        } catch (InvalidReleaseException refused) {
            throw refused;
        } catch (RuntimeException | LinkageError problem) {
            // Whatever is wrong with it, a bad release must never take the engine down.
            throw new InvalidReleaseException("the release can't be used: " + problem, problem);
        } finally {
            if (!finished) {
                closeQuietly(tower);
                closeQuietly(ranker);
            }
        }
    }

    /** Identifies the exact files a release is made of. */
    static String fingerprint(Path folder) throws IOException {
        return sha256(folder.resolve("manifest.json"));
    }

    Manifest readManifest(Path folder) throws IOException {
        Path file = folder.resolve("manifest.json");
        if (!Files.isRegularFile(file)) {
            throw new InvalidReleaseException("there is no manifest.json");
        }
        Manifest manifest = json.readValue(Files.readAllBytes(file), Manifest.class);
        if (manifest.format() != Manifest.FORMAT) {
            throw new InvalidReleaseException("format " + manifest.format() + " is not supported");
        }
        if (manifest.models() == null || manifest.serving() == null || manifest.files() == null) {
            throw new InvalidReleaseException("the manifest is incomplete");
        }
        if (manifest.models().twoTower() && !drawsEveryNumberOnce(manifest)) {
            throw new InvalidReleaseException("the dot pattern doesn't draw every number once");
        }
        if (manifest.models().ranker() && !manifest.models().twoTower()) {
            throw new InvalidReleaseException("a ranker needs the two-tower model");
        }
        if (!folder.getFileName().toString().equals(manifest.version())) {
            throw new InvalidReleaseException("the folder name and the version don't match");
        }
        return manifest;
    }

    private static boolean drawsEveryNumberOnce(Manifest manifest) {
        Manifest.Pattern pattern = manifest.pattern();
        return pattern != null
                && pattern.fullAt() > 0
                && Arrays.equals(
                        IntStream.of(pattern.order()).sorted().toArray(),
                        IntStream.range(0, manifest.dim()).toArray());
    }

    private void checkFiles(Path folder, Manifest manifest) throws IOException {
        for (Map.Entry<String, Manifest.FileEntry> entry : manifest.files().entrySet()) {
            Path file = folder.resolve(entry.getKey()).normalize();
            if (!file.startsWith(folder.normalize())) {
                throw new InvalidReleaseException("the manifest points outside the release folder");
            }
            if (!Files.isRegularFile(file)) {
                throw new InvalidReleaseException(entry.getKey() + " is missing");
            }
            if (Files.size(file) != entry.getValue().bytes()
                    || !sha256(file).equals(entry.getValue().sha256())) {
                throw new InvalidReleaseException(entry.getKey() + " is damaged: its checksum doesn't match");
            }
        }
        Set<String> needed = new HashSet<>(Set.of("examples.json"));
        for (String name : List.of(
                "ids",
                "group",
                "brand",
                "category",
                "subcategory",
                "condition",
                "log_price",
                "popularity",
                "freshness")) {
            needed.add(name + ".npy");
        }
        if (manifest.models().collaborative()) {
            needed.addAll(Set.of("related_pointer.npy", "related_index.npy", "related_score.npy"));
        }
        if (manifest.models().twoTower()) {
            needed.addAll(Set.of("vectors.npy", "visitor_tower.onnx"));
        }
        if (manifest.models().ranker()) {
            needed.add("ranker.onnx");
        }
        needed.removeAll(manifest.files().keySet());
        if (!needed.isEmpty()) {
            throw new InvalidReleaseException("the manifest doesn't list " + String.join(", ", needed));
        }
    }

    private static ItemTable readItems(Path folder) throws IOException {
        return new ItemTable(
                array(folder, "ids").longs(),
                array(folder, "group").ints(),
                array(folder, "brand").ints(),
                array(folder, "category").ints(),
                array(folder, "subcategory").ints(),
                array(folder, "condition").ints(),
                array(folder, "log_price").floats(),
                array(folder, "popularity").floats(),
                array(folder, "freshness").floats());
    }

    private VectorIndex readVectors(Path folder, Manifest manifest) throws IOException {
        NpyFile file = array(folder, "vectors");
        int[] shape = file.shape();
        if (shape.length != 2 || shape[0] != manifest.items() || shape[1] != manifest.dim()) {
            throw new InvalidReleaseException("the listing vectors have the wrong shape");
        }
        float[] vectors = file.floats();
        ItemTable.requireFinite("vectors", vectors);
        return new VectorIndex(vectors, manifest.dim(), math);
    }

    private void checkExamples(Path folder, Recommender recommender) throws IOException, OrtException {
        WorkedExamples examples =
                json.readValue(Files.readAllBytes(folder.resolve("examples.json")), WorkedExamples.class);
        if (examples.cases() == null || examples.cases().isEmpty()) {
            throw new InvalidReleaseException("the release has no worked examples");
        }
        Cancellation never = new Cancellation();
        int rounds = warm ? ROUNDS : WARM_UP_ROUNDS;
        for (int round = 0; round < rounds; round++) {
            for (int i = 0; i < examples.cases().size(); i++) {
                WorkedExamples.Case example = examples.cases().get(i);
                History history = new History(example.history().stream()
                        .map(seen -> new History.Entry(seen.itemId(), seen.strength(), seen.ageSeconds()))
                        .toList());
                Recommender.Session session = recommender.open(history);
                int length = Integer.MAX_VALUE;
                compare(
                        i,
                        Level.RELATED,
                        example,
                        session.present(Level.RELATED, session.related().places(), length, id -> true));
                if (recommender.bestLevel() == Level.RELATED) {
                    continue;
                }
                Recommender.Matches matches = session.match(never);
                compareVectors(i, example.visitor(), matches.visitor());
                compare(
                        i,
                        Level.MATCHED,
                        example,
                        session.present(Level.MATCHED, matches.places(), length, id -> true));
                if (recommender.bestLevel() == Level.RANKED) {
                    int[] ranked = session.rank(matches, never).places();
                    compare(i, Level.RANKED, example, session.present(Level.RANKED, ranked, length, id -> true));
                }
            }
        }
    }

    private static void compareVectors(int example, float[] expected, float[] actual) {
        if (expected == null || expected.length != actual.length) {
            throw new InvalidReleaseException("worked example " + example + " has no usable visitor vector");
        }
        for (int i = 0; i < expected.length; i++) {
            if (!(Math.abs(expected[i] - actual[i]) <= VECTOR_TOLERANCE)) {
                throw new InvalidReleaseException("worked example " + example + " gives a different visitor vector");
            }
        }
    }

    private static void compare(int example, Level level, WorkedExamples.Case known, List<Pick> actual) {
        List<Long> expected = known.lists().get(level.name());
        if (expected == null) {
            throw new InvalidReleaseException("worked example " + example + " has no list for " + level);
        }
        Map<Long, Integer> places = new HashMap<>();
        for (int place = 0; place < actual.size(); place++) {
            places.put(actual.get(place).itemId(), place);
        }
        int same = 0;
        for (int place = 0; place < expected.size(); place++) {
            Integer got = places.get(expected.get(place));
            if (got != null && Math.abs(got - place) <= WIGGLE) {
                same++;
            }
        }
        if (actual.size() != expected.size() || same < LIST_AGREEMENT * expected.size()) {
            throw new InvalidReleaseException("worked example " + example + " gives a different " + level + " list: "
                    + same + " of " + expected.size() + " listings agree");
        }
    }

    private static NpyFile array(Path folder, String name) throws IOException {
        return NpyFile.open(folder.resolve(name + ".npy"));
    }

    private static int max(int[] values) {
        int max = 0;
        for (int value : values) {
            max = Math.max(max, value);
        }
        return max;
    }

    private static String sha256(Path file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream in = new DigestInputStream(Files.newInputStream(file), digest)) {
                in.transferTo(java.io.OutputStream.nullOutputStream());
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static void closeQuietly(AutoCloseable model) {
        if (model != null) {
            try {
                model.close();
            } catch (Exception problem) {
                log.warn("A rejected model was not freed cleanly", problem);
            }
        }
    }
}
