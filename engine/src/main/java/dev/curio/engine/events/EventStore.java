package dev.curio.engine.events;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The permanent record of what visitors did. */
@Repository
public class EventStore {

    private final JdbcClient jdbc;

    public EventStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Saves an event. False means the same event id was already there, so nothing changed. */
    public boolean save(UUID eventId, UUID visitorId, long itemId, Action action, Instant at) {
        return jdbc.sql("""
                        INSERT INTO visitor_event (event_id, visitor_id, listing_id, action, happened_at)
                        VALUES (:event, :visitor, :listing, :action, :at)
                        ON CONFLICT (event_id) DO NOTHING
                        """)
                        .param("event", eventId)
                        .param("visitor", visitorId)
                        .param("listing", itemId)
                        .param("action", action.code())
                        .param("at", Timestamp.from(at))
                        .update()
                == 1;
    }

    /** Rebuilds a visitor from saved events, keeping their newest listings. */
    VisitorMemory load(UUID visitorId, int limit) {
        VisitorMemory memory = new VisitorMemory(limit);
        jdbc.sql("""
                        SELECT listing_id, liked, in_cart, last_at FROM (
                            SELECT listing_id,
                                   coalesce(max(seq) FILTER (WHERE action = 2), 0)
                                       > coalesce(max(seq) FILTER (WHERE action = 12), 0) AS liked,
                                   coalesce(max(seq) FILTER (WHERE action = 3), 0)
                                       > coalesce(max(seq) FILTER (WHERE action = 13), 0) AS in_cart,
                                   max(happened_at) FILTER (WHERE action < 10) AS last_at,
                                   max(seq) FILTER (WHERE action < 10) AS last_seq
                            FROM visitor_event
                            WHERE visitor_id = :visitor
                            GROUP BY listing_id
                            HAVING count(*) FILTER (WHERE action < 10) > 0
                            ORDER BY last_seq DESC
                            LIMIT :limit
                        ) newest
                        ORDER BY last_seq
                        """)
                .param("visitor", visitorId)
                .param("limit", limit)
                .query((row, n) -> {
                    memory.restore(
                            row.getLong("listing_id"),
                            new VisitorMemory.Interest(
                                    row.getBoolean("liked"),
                                    row.getBoolean("in_cart"),
                                    row.getTimestamp("last_at").getTime()));
                    return true;
                })
                .list();
        return memory;
    }

    /** Deletes everything about a visitor. */
    int forget(UUID visitorId) {
        return jdbc.sql("DELETE FROM visitor_event WHERE visitor_id = :visitor")
                .param("visitor", visitorId)
                .update();
    }
}
