package dev.curio.engine.events;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import dev.curio.engine.CurioProperties;
import dev.curio.engine.recommend.CircuitBreaker;
import dev.curio.engine.recommend.History;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

/**
 * Recent activity for every current visitor. Events are saved first and are then in memory before
 * the call returns, so the very next recommendation already knows about them.
 */
@Service
public class Visitors {

    private static final Logger log = LoggerFactory.getLogger(Visitors.class);

    private static final long LOCK_LIMIT_MILLIS = 1_000;
    private static final int MOST_WAITING = 32;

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
    private final Semaphore waiting = new Semaphore(MOST_WAITING);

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
     * Records an event. Returns false for a repeat of an event that was already saved. Either way,
     * once this returns the event is in memory too.
     *
     * @throws DataAccessException when that can't be promised. The event may have been saved, so the
     *     caller should send it again with the same id
     */
    public boolean record(UUID eventId, UUID visitorId, long itemId, Action action) {
        Instant now = clock.instant();
        Slot slot = slot(visitorId);
        boolean isNew;
        lock(slot);
        try {
            isNew = store.save(eventId, visitorId, itemId, action, now);
            VisitorMemory memory = slot.memory;
            if (isNew && memory != null && memory.canApply(itemId, action)) {
                synchronized (memory) {
                    memory.apply(itemId, action, now.toEpochMilli());
                }
            } else {
                // A repeat means an earlier reply was lost, perhaps before the event got into memory.
                slot.memory = store.load(visitorId, remember);
            }
        } finally {
            slot.database.unlock();
        }
        // This visitor may have been dropped from memory and loaded again in the meantime, just
        // before our save.
        Slot current = slots.getIfPresent(visitorId);
        if (current != null && current != slot) {
            lock(current);
            try {
                current.memory = store.load(visitorId, remember);
            } finally {
                current.database.unlock();
            }
        }
        return isNew;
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
        lock(slot);
        try {
            store.forget(visitorId);
            slot.memory = new VisitorMemory(remember);
        } finally {
            slot.database.unlock();
        }
        slots.asMap().computeIfPresent(visitorId, (id, current) -> current == slot ? current : null);
    }

    public long inMemory() {
        return slots.estimatedSize();
    }

    /**
     * Null when the database can't be read. After repeated failures it stops waiting for it, and only
     * so many requests may wait at once, so a slow database can't take every web thread.
     */
    private VisitorMemory load(UUID visitorId, Slot slot) {
        if (!waiting.tryAcquire()) {
            return null;
        }
        try {
            return tryLock(slot) ? loadLocked(visitorId, slot) : null;
        } finally {
            waiting.release();
        }
    }

    private VisitorMemory loadLocked(UUID visitorId, Slot slot) {
        try {
            if (slot.memory != null) {
                return slot.memory;
            }
            long pass = loads.allow();
            if (pass == CircuitBreaker.REFUSED) {
                return null;
            }
            try {
                VisitorMemory loaded = store.loadQuickly(visitorId, remember);
                loads.succeeded(pass);
                slot.memory = loaded;
                return loaded;
            } catch (DataAccessException problem) {
                loads.failed(pass);
                log.warn("Could not load a visitor's history: {}", problem.getMessage());
                return null;
            } catch (RuntimeException unexpected) {
                loads.failed(pass);
                throw unexpected;
            }
        } finally {
            slot.database.unlock();
        }
    }

    private static void lock(Slot slot) {
        if (!tryLock(slot)) {
            throw new CannotAcquireLockException("too many events for one visitor are waiting for the database");
        }
    }

    private static boolean tryLock(Slot slot) {
        try {
            return slot.database.tryLock(LOCK_LIMIT_MILLIS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private Slot slot(UUID visitorId) {
        return slots.get(visitorId, id -> new Slot());
    }
}
