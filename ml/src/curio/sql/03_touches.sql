-- One row per shopper and listing: when they first met, and what it led to.
-- Input:  events, listings
-- Output: events_keyed (events with item_row), touches
CREATE OR REPLACE TABLE events_keyed AS
SELECT (dense_rank() OVER (ORDER BY e.user_id) - 1)::INTEGER AS shopper_row,
       l.item_row, epoch(e.happened_at)::BIGINT AS happened_s, e.strength,
       e.happened_at, e.source_row
FROM events e JOIN listings l USING (item_id)
ORDER BY shopper_row, e.happened_at, e.source_row;

CREATE OR REPLACE TABLE touches AS
SELECT shopper_row, item_row,
       min(happened_at) AS first_at,
       max(happened_at) AS last_at,
       max(strength) AS strongest,
       min(happened_at) FILTER (strength >= 2) AS first_strong_at
FROM events_keyed
GROUP BY shopper_row, item_row;
