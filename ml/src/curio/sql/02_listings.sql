-- One row per listing, with small whole-number keys for the models.
-- Input:  raw, events
-- Output: product_groups, brands, categories, listings
CREATE OR REPLACE TEMP TABLE listing_facts AS
SELECT
    item_id,
    arg_min(trim(name), stime) AS name,
    arg_min(price, stime) AS price,
    arg_min(product_id, stime) AS product_id,
    arg_min(coalesce(brand_id, 0), stime) AS brand_id,
    arg_min(brand_name, stime) AS brand_name,
    arg_min(c0_name, stime) AS department,
    arg_min(coalesce(c1_name, 'Other'), stime) AS category,
    arg_min(c2_name, stime) AS subcategory,
    arg_min(coalesce(item_condition_id, 0), stime) AS condition_id,
    arg_min(item_condition_name, stime) AS condition_name
FROM raw
WHERE item_id IS NOT NULL
GROUP BY item_id;

-- Key 0 always means "unknown", so real keys start at 1.
CREATE OR REPLACE TABLE product_groups AS
SELECT product_id, row_number() OVER (ORDER BY product_id)::INTEGER AS group_key
FROM (SELECT DISTINCT product_id FROM listing_facts WHERE product_id IS NOT NULL);

CREATE OR REPLACE TABLE brands AS
SELECT brand_id, any_value(brand_name ORDER BY brand_name) AS brand_name,
       row_number() OVER (ORDER BY brand_id)::INTEGER AS brand_key
FROM listing_facts WHERE brand_id <> 0
GROUP BY brand_id;

CREATE OR REPLACE TABLE categories AS
SELECT department, category, row_number() OVER (ORDER BY department, category)::INTEGER AS category_key
FROM (SELECT DISTINCT department, category FROM listing_facts);

CREATE OR REPLACE TABLE subcategories AS
SELECT department, category, subcategory,
       row_number() OVER (ORDER BY department, category, subcategory)::INTEGER AS subcategory_key
FROM (SELECT DISTINCT department, category, subcategory FROM listing_facts WHERE subcategory IS NOT NULL);

CREATE OR REPLACE TABLE listings AS
WITH activity AS (
    SELECT item_id, min(happened_at) AS first_seen,
           min(happened_at) FILTER (strength = 6) AS sold_at
    FROM events GROUP BY item_id
)
SELECT
    (row_number() OVER (ORDER BY f.item_id) - 1)::INTEGER AS item_row,
    f.item_id, f.name, f.price, f.department, f.category, f.subcategory,
    nullif(f.brand_name, '') AS brand_name, f.condition_name,
    coalesce(g.group_key, 0) AS group_key,
    coalesce(b.brand_key, 0) AS brand_key,
    c.category_key,
    coalesce(s.subcategory_key, 0) AS subcategory_key,
    f.condition_id::TINYINT AS condition_key,
    a.first_seen, a.sold_at
FROM listing_facts f
JOIN activity a USING (item_id)
LEFT JOIN product_groups g USING (product_id)
LEFT JOIN brands b USING (brand_id)
JOIN categories c USING (department, category)
LEFT JOIN subcategories s
    ON s.department = f.department AND s.category = f.category AND s.subcategory = f.subcategory
ORDER BY f.item_id;
