package dev.curio.engine.events;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.stereotype.Repository;

/** The permanent record of what visitors did. */
@Repository
public class EventStore {

    /** A history normally takes about a millisecond to read. */
    private static final int QUICK_LIMIT_MILLIS = 300;

    private final JdbcTemplate template;
    private final JdbcClient jdbc;

    public EventStore(JdbcTemplate template) {
        this.template = template;
        this.jdbc = JdbcClient.create(template);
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

    /**
     * The same as {@link #load}, but gives up after a fraction of a second when the database doesn't
     * answer. For requests that can do without it.
     */
    VisitorMemory loadQuickly(UUID visitorId, int limit) {
        return template.execute((ConnectionCallback<VisitorMemory>) connection -> {
            int usual = connection.getNetworkTimeout();
            connection.setNetworkTimeout(Runnable::run, QUICK_LIMIT_MILLIS);
            VisitorMemory memory =
                    load(JdbcClient.create(new SingleConnectionDataSource(connection, true)), visitorId, limit);
            // After a failure the pool throws the connection away, so there is nothing to put back.
            connection.setNetworkTimeout(Runnable::run, usual);
            return memory;
        });
    }

    /** Rebuilds a visitor from saved events, keeping their newest listings. */
    VisitorMemory load(UUID visitorId, int limit) {
        return load(jdbc, visitorId, limit);
    }

    private static VisitorMemory load(JdbcClient jdbc, UUID visitorId, int limit) {
        VisitorMemory memory = new VisitorMemory(limit);
        jdbc.sql("""
                        -- Dismissing or forgetting a listing (14, 15) wipes what came before it.
                        WITH mine AS (
                            SELECT listing_id, action, seq, happened_at,
                                   coalesce(max(seq) FILTER (WHERE action IN (14, 15))
                                       OVER (PARTITION BY listing_id), 0) AS wiped
                            FROM visitor_event
                            WHERE visitor_id = :visitor
                        ), newest AS (
                            SELECT listing_id,
                                   coalesce(max(seq) FILTER (WHERE action = 2), 0)
                                       > coalesce(max(seq) FILTER (WHERE action = 12), 0) AS liked,
                                   coalesce(max(seq) FILTER (WHERE action = 3), 0)
                                       > coalesce(max(seq) FILTER (WHERE action = 13), 0) AS in_cart,
                                   count(*) FILTER (WHERE action < 10) = 0 AS dismissed,
                                   max(happened_at) FILTER (WHERE action < 10 OR action = 14) AS last_at,
                                   max(seq) FILTER (WHERE action < 10 OR action = 14) AS last_seq
                            FROM mine
                            WHERE seq > wiped OR action = 14 AND seq = wiped
                            GROUP BY listing_id
                            HAVING count(*) FILTER (WHERE action < 10 OR action = 14) > 0
                            ORDER BY last_seq DESC
                            LIMIT :limit
                        )
                        SELECT listing_id, liked, in_cart, dismissed, last_at FROM newest ORDER BY last_seq
                        """)
                .param("visitor", visitorId)
                .param("limit", limit)
                .query((row, n) -> {
                    memory.restore(
                            row.getLong("listing_id"),
                            new VisitorMemory.Interest(
                                    row.getBoolean("liked"),
                                    row.getBoolean("in_cart"),
                                    row.getBoolean("dismissed"),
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
