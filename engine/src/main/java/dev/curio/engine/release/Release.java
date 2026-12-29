package dev.curio.engine.release;

import dev.curio.engine.recommend.RankerModel;
import dev.curio.engine.recommend.Recommender;
import dev.curio.engine.recommend.VisitorTower;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One loaded model version. The models hold native memory, so they may only be freed once nobody is
 * using them. Every user holds a lease, and closing the last one frees them.
 */
public final class Release {

    private static final Logger log = LoggerFactory.getLogger(Release.class);

    private final Manifest manifest;
    private final String fingerprint;
    private final Recommender recommender;
    private final VisitorTower tower;
    private final RankerModel ranker;

    /** Starts at one for the engine itself, dropped by {@link #retire()}. Zero means freed. */
    private final AtomicInteger holders = new AtomicInteger(1);

    Release(Manifest manifest, String fingerprint, Recommender recommender, VisitorTower tower, RankerModel ranker) {
        this.manifest = manifest;
        this.fingerprint = fingerprint;
        this.recommender = recommender;
        this.tower = tower;
        this.ranker = ranker;
    }

    public Manifest manifest() {
        return manifest;
    }

    public String version() {
        return manifest.version();
    }

    /** Changes whenever any file of the release does, because the manifest lists all their checksums. */
    String fingerprint() {
        return fingerprint;
    }

    /** Null when this release has already been freed. */
    public Lease tryLease() {
        while (true) {
            int current = holders.get();
            if (current == 0) {
                return null;
            }
            if (holders.compareAndSet(current, current + 1)) {
                return new Lease();
            }
        }
    }

    /** The engine is done with this release. It is freed when the last lease closes. */
    void retire() {
        letGo();
    }

    boolean isFreed() {
        return holders.get() == 0;
    }

    private void letGo() {
        if (holders.decrementAndGet() == 0) {
            free(tower);
            free(ranker);
            log.info("Release {} freed", version());
        }
    }

    private void free(AutoCloseable model) {
        if (model != null) {
            try {
                model.close();
            } catch (Exception problem) {
                log.warn("Release {} was not freed cleanly", version(), problem);
            }
        }
    }

    /** The right to use a release until closed. */
    public final class Lease implements AutoCloseable {

        private boolean open = true;

        private Lease() {}

        public Recommender recommender() {
            return recommender;
        }

        public Release release() {
            return Release.this;
        }

        @Override
        public void close() {
            if (open) {
                open = false;
                letGo();
            }
        }
    }
}
