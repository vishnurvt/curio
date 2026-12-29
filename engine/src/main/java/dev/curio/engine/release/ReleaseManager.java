package dev.curio.engine.release;

import dev.curio.engine.CurioProperties;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Knows which release is live and switches between them without dropping a request. A new release is
 * fully loaded and checked before anybody sees it, and the old one is freed only after its last
 * request finishes.
 */
@Component
public class ReleaseManager {

    private static final Logger log = LoggerFactory.getLogger(ReleaseManager.class);
    private static final Pattern VERSION = Pattern.compile("[0-9]+-[a-z0-9][a-z0-9-]{0,60}");

    /** What is live now, what was live before it, and since when. Written to disk on every switch. */
    public record State(String active, String previous, String since) {}

    private final Path folder;
    private final Path stateFile;
    private final ReleaseLoader loader;
    private final JsonMapper json;

    private volatile Release live;
    private volatile State state = new State(null, null, null);
    private final List<Runnable> beforeSwitch = new ArrayList<>();
    private final List<Runnable> listeners = new ArrayList<>();

    public ReleaseManager(CurioProperties properties, ReleaseLoader loader, JsonMapper json) {
        this.folder = properties.releases().folderPath();
        this.stateFile = properties.releases().stateFilePath();
        this.loader = loader;
        this.json = json;
        start();
    }

    /** Null while no release is usable. The caller must close the lease. */
    public Release.Lease lease() {
        while (true) {
            Release current = live;
            if (current == null) {
                return null;
            }
            Release.Lease lease = current.tryLease();
            if (lease != null) {
                return lease;
            }
            // It was swapped out between the two lines above, so look again.
            Thread.onSpinWait();
        }
    }

    /**
     * Makes a version live. The one that was live keeps serving until this succeeds. Asking for the
     * live version does nothing, unless its files have been replaced since it was loaded.
     */
    public synchronized State activate(String version) {
        return activate(version, true);
    }

    private State activate(String version, boolean mustRecord) {
        if (version == null || !VERSION.matcher(version).matches()) {
            throw new InvalidReleaseException("'" + version + "' is not a version name");
        }
        Path source = folder.resolve(version);
        if (!Files.isDirectory(source)) {
            throw new InvalidReleaseException("there is no release " + version);
        }
        boolean again = live != null && version.equals(state.active());
        if (again && unchanged(source)) {
            return state;
        }
        long started = System.nanoTime();
        Release next = loader.load(source);
        State nextState = new State(
                version,
                live == null || again ? state.previous() : state.active(),
                Instant.now().toString());
        try {
            save(nextState);
        } catch (IOException problem) {
            if (mustRecord) {
                next.retire();
                throw new IllegalStateException("could not record the switch, so nothing was changed", problem);
            }
            log.warn("Could not record which release is live: {}", problem.getMessage());
        }
        beforeSwitch.forEach(Runnable::run);
        Release old = live;
        live = next;
        state = nextState;
        listeners.forEach(Runnable::run);
        if (old != null) {
            old.retire();
        }
        log.info(
                "Release {} is live, previously {} (took {} ms)",
                version,
                nextState.previous(),
                (System.nanoTime() - started) / 1_000_000);
        return nextState;
    }

    private boolean unchanged(Path source) {
        try {
            return ReleaseLoader.fingerprint(source).equals(live.fingerprint());
        } catch (IOException unreadable) {
            return false; // loading it will say what is wrong
        }
    }

    /** Goes back to the version that was live before the current one. */
    public synchronized State rollBack() {
        if (state.previous() == null) {
            throw new InvalidReleaseException("there is no earlier release to go back to");
        }
        return activate(state.previous());
    }

    public State state() {
        return state;
    }

    /** The live release's description, or null. */
    public Manifest liveManifest() {
        Release current = live;
        return current == null ? null : current.manifest();
    }

    /** Every version on disk, oldest first. */
    public List<String> available() {
        if (!Files.isDirectory(folder)) {
            return List.of();
        }
        try (Stream<Path> found = Files.list(folder)) {
            return found.filter(path -> Files.isRegularFile(path.resolve("manifest.json")))
                    .map(path -> path.getFileName().toString())
                    .filter(name -> VERSION.matcher(name).matches())
                    .sorted(Comparator.comparingLong(ReleaseManager::number).thenComparing(name -> name))
                    .toList();
        } catch (IOException problem) {
            log.warn("Could not list releases in {}", folder, problem);
            return List.of();
        }
    }

    /** Runs once a new release is loaded and checked, just before it goes live. Must not throw. */
    public synchronized void beforeSwitch(Runnable listener) {
        beforeSwitch.add(listener);
    }

    /** Runs after every switch. */
    public synchronized void onSwitch(Runnable listener) {
        listeners.add(listener);
    }

    /** Tries the version that was live last, then every other one from newest to oldest. */
    private void start() {
        State saved = readState();
        List<String> order = new ArrayList<>();
        if (saved.active() != null) {
            order.add(saved.active());
        }
        if (saved.previous() != null) {
            order.add(saved.previous());
        }
        List<String> newestFirst = new ArrayList<>(available());
        java.util.Collections.reverse(newestFirst);
        order.addAll(newestFirst);
        state = new State(null, saved.previous(), null);
        for (String version : order.stream().distinct().toList()) {
            try {
                activate(version, false);
                if (version.equals(saved.previous())) {
                    // The saved version is unusable, so there is nothing sensible to go back to.
                    state = new State(version, null, state.since());
                    trySave();
                }
                return;
            } catch (InvalidReleaseException problem) {
                log.error("Release {} can't be used: {}", version, problem.getMessage());
            }
        }
        log.error("No usable release in {}. Serving popular listings only.", folder);
    }

    private State readState() {
        if (Files.isRegularFile(stateFile)) {
            try {
                return json.readValue(Files.readAllBytes(stateFile), State.class);
            } catch (IOException | JacksonException problem) {
                log.warn("Ignoring an unreadable state file: {}", problem.getMessage());
            }
        }
        return new State(null, null, null);
    }

    private void trySave() {
        try {
            save(state);
        } catch (IOException problem) {
            log.warn("Could not record which release is live: {}", problem.getMessage());
        }
    }

    private void save(State next) throws IOException {
        Files.createDirectories(stateFile.getParent());
        Path draft = stateFile.resolveSibling(stateFile.getFileName() + ".tmp");
        Files.write(draft, json.writeValueAsBytes(next));
        try {
            Files.move(draft, stateFile, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException unsupported) {
            Files.move(draft, stateFile, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static long number(String version) {
        return Long.parseLong(version.substring(0, Math.min(version.indexOf('-'), 18)));
    }

    @PreDestroy
    synchronized void stop() {
        Release current = live;
        live = null;
        if (current != null) {
            current.retire();
        }
    }
}
