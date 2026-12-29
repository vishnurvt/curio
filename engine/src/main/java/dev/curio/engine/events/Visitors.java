package dev.curio.engine.events;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import dev.curio.engine.CurioProperties;
import dev.curio.engine.recommend.CircuitBreaker;
import dev.curio.engine.recommend.History;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

/**
 * Recent activity for every current visitor. Events are saved first and then applied in memory
 * before the call returns, so the very next recommendation already knows about them.
 */
@Service
public class Visitors {

    private static final Logger log = LoggerFactory.getLogger(Visitors.class);

    /**
     * One visitor. `database` keeps their saves and loads in order. Reading `memory` never waits for
     * the database: it only locks the memory object for as long as a copy takes.
     */
    private static final class Slot {
        private final ReentrantLock database = new ReentrantLock();
        private volatile VisitorMemory memory;
    }

    /** @param complete false when saved activity could not be read, so the history may be missing things */
    public record Known(History history, boolean complete) {}

    private final EventStore store;
    private final Clock clock;
    private final int remember;
    private final Cache<UUID, Slot> slots;
    private final CircuitBreaker loads = CircuitBreaker.standard();

    public Visitors(EventStore store, Clock clock, CurioProperties properties) {
        this.store = store;
        this.clock = clock;
        this.remember = properties.visitors().remember();
        this.slots = Caffeine.newBuilder()
                .maximumSize(properties.visitors().keep())
                .expireAfterAccess(properties.visitors().idle())
                .build();
    }

    /**
     * Records an event. Returns false for a repeat of an event that was already saved.
     *
     * @throws DataAccessException when it could not be saved; nothing is remembered in that case
     */
    public boolean record(UUID eventId, UUID visitorId, long itemId, Action action) {
        Instant now = clock.instant();
        Slot slot = slot(visitorId);
        slot.database.lock();
        try {
            if (!store.save(eventId, visitorId, itemId, action, now)) {
                return false;
            }
            applyTo(slot, itemId, action, now);
        } finally {
            slot.database.unlock();
        }
        // If this visitor was dropped from memory and loaded again in the meantime, the fresh copy
        // may have been read just before our save. Applying an event twice does no harm.
        Slot current = slots.getIfPresent(visitorId);
        if (current != null && current != slot) {
            current.database.lock();
            try {
                applyTo(current, itemId, action, now);
            } finally {
                current.database.unlock();
            }
        }
        return true;
    }

    /** What a visitor did recently. Never fails: without a database it returns what is in memory. */
    public Known history(UUID visitorId) {
        Slot slot = slot(visitorId);
        VisitorMemory memory = slot.memory;
        if (memory == null) {
            memory = load(visitorId, slot);
            if (memory == null) {
                return new Known(History.EMPTY, false);
            }
        }
        synchronized (memory) {
            return new Known(memory.snapshot(clock.millis()), true);
        }
    }

    /** Deletes a visitor's activity from the database and from memory. */
    public void forget(UUID visitorId) {
        Slot slot = slot(visitorId);
        slot.database.lock();
        try {
            store.forget(visitorId);
            slot.memory = new VisitorMemory(remember);
        } finally {
            slot.database.unlock();
        }
    }

    public long inMemory() {
        return slots.estimatedSize();
    }

    /** Null when the database can't be read. After repeated failures it stops waiting for it. */
    private VisitorMemory load(UUID visitorId, Slot slot) {
        slot.database.lock();
        try {
            if (slot.memory != null) {
                return slot.memory;
            }
            if (!loads.allow()) {
                return null;
            }
            try {
                VisitorMemory loaded = store.load(visitorId, remember);
                loads.succeeded();
                slot.memory = loaded;
                return loaded;
            } catch (DataAccessException problem) {
                loads.failed();
                log.warn("Could not load a visitor's history: {}", problem.getMessage());
                return null;
            } catch (RuntimeException unexpected) {
                loads.failed();
                throw unexpected;
            }
        } finally {
            slot.database.unlock();
        }
    }

    private static void applyTo(Slot slot, long itemId, Action action, Instant at) {
        VisitorMemory memory = slot.memory;
        if (memory != null) {
            synchronized (memory) {
                memory.apply(itemId, action, at.toEpochMilli());
            }
        }
    }

    private Slot slot(UUID visitorId) {
        return slots.get(visitorId, id -> new Slot());
    }
}
