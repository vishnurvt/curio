-- One clean row per action.
-- Input:  raw (view over the fetched parquet files)
-- Output: events, ordered by shopper and time
--
-- strength ranks how much interest an action shows. It is an order, not a measured weight.
CREATE OR REPLACE TABLE events AS
WITH ranked AS (
    SELECT
        user_id,
        item_id,
        stime AS happened_at,
        CASE event_id
            WHEN 'item_view' THEN 1
            WHEN 'item_like' THEN 2
            WHEN 'item_add_to_cart_tap' THEN 3
            WHEN 'offer_make' THEN 4
            WHEN 'buy_start' THEN 5
            WHEN 'buy_comp' THEN 6
        END::TINYINT AS strength,
        min(row_in_file) AS source_row
    FROM raw
    WHERE user_id IS NOT NULL AND item_id IS NOT NULL AND stime IS NOT NULL
    GROUP BY ALL  -- removes exact repeats of the same action in the same second
)
SELECT user_id, item_id, happened_at, strength, source_row
FROM ranked
WHERE strength IS NOT NULL
ORDER BY user_id, happened_at, source_row;
