-- What the engine would know at one moment. Uses nothing at or after the cutoff.
-- Input:  events_keyed, listings; variables cutoff, active_days, min_shoppers, popularity_days
-- Output: snapshot_items (the catalogue at the cutoff, with popularity)
CREATE OR REPLACE TABLE snapshot_items AS
WITH known AS (
    SELECT
        item_row,
        max(happened_at) AS last_seen,
        count(DISTINCT shopper_row) AS shoppers,
        count(DISTINCT shopper_row) FILTER (strength >= 2) AS keen_shoppers,
        count(DISTINCT shopper_row) FILTER (
            happened_at >= getvariable('cutoff')::TIMESTAMP - to_days(getvariable('popularity_days')::INTEGER)
        ) AS recent_shoppers,
        count(DISTINCT shopper_row) FILTER (
            strength >= 2 AND
            happened_at >= getvariable('cutoff')::TIMESTAMP - to_days(getvariable('popularity_days')::INTEGER)
        ) AS recent_keen_shoppers
    FROM events_keyed
    WHERE happened_at < getvariable('cutoff')::TIMESTAMP
    GROUP BY item_row
)
SELECT
    k.item_row,
    k.shoppers,
    -- A like or stronger counts three times as much as a view.
    (k.recent_shoppers + 2 * k.recent_keen_shoppers)::FLOAT AS popularity
FROM known k JOIN listings l USING (item_row)
WHERE k.last_seen >= getvariable('cutoff')::TIMESTAMP - to_days(getvariable('active_days')::INTEGER)
  AND k.shoppers >= getvariable('min_shoppers')::INTEGER
  AND (l.sold_at IS NULL OR l.sold_at >= getvariable('cutoff')::TIMESTAMP)
  AND l.price > 0
  -- Listings held for one named person, adult or racist items don't belong in recommendations.
  AND NOT regexp_matches(lower(l.name),
      '\b(on hold|hold for|holding for|hold|reserved?( for)?|custom (order |listing )?for|private listing|do not buy|don.?t buy|not for sale)\b')
  AND NOT regexp_matches(replace(lower(l.name), 'bikini bottom', ''),
      '\b(nudes?|nudity|naked|sexy|sex|erotic\w*|porn\w*|hentai|nsfw|ecchi|r18|18\+|adults? only|lewd|uncensored|playboy|lingerie|panty|panties|boobs?|breasts?|bondage|fetish|topless|xxx|bikini|swimsuit|waifus?|bunny (girl|ver)|body pillows?|dakimakura|cast ?-?off|oppai|succubus|nazi|sambo|mammy|blackamoor)\b')
ORDER BY k.item_row;
