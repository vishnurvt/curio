"""Run the SQL pipeline: raw events in, clean tables out. Safe to re-run; the result is the same."""

from __future__ import annotations

from importlib import resources
from pathlib import Path

import duckdb

STEPS = ("01_events.sql", "02_listings.sql", "03_touches.sql")


def sql(name: str) -> str:
    return resources.files("curio").joinpath("sql", name).read_text("utf-8")


def open_warehouse(path: Path, read_only: bool = False) -> duckdb.DuckDBPyConnection:
    path.parent.mkdir(parents=True, exist_ok=True)
    con = duckdb.connect(str(path), read_only=read_only)
    con.execute("SET enable_progress_bar = false; SET TimeZone = 'UTC'")
    return con


def prepare(raw: Path, warehouse: Path) -> dict[str, int]:
    """Build every table from the raw parquet files and check the result."""
    files = sorted(raw.glob("*.parquet"))
    if not files:
        raise FileNotFoundError(f"no raw data in {raw}; run `curio fetch` or `curio sample` first")
    con = open_warehouse(warehouse)
    try:
        listing = ", ".join(f"'{f.as_posix()}'" for f in files)
        con.execute(f"CREATE OR REPLACE TEMP VIEW raw AS SELECT * FROM read_parquet([{listing}])")
        for step in STEPS:
            con.execute(sql(step))
        check(con)
        counts = {}
        for table in ("events", "listings", "touches", "product_groups", "brands", "categories"):
            row = con.execute(f"SELECT count(*) FROM {table}").fetchone()
            counts[table] = row[0] if row else 0
        return counts
    finally:
        con.close()


# Each query counts broken rows, so every answer must be zero.
CHECKS = {
    "events have a known action": "SELECT count(*) FROM events WHERE strength NOT BETWEEN 1 AND 6",
    "events are unique": """
        SELECT count(*) FROM (SELECT 1 FROM events
        GROUP BY user_id, item_id, happened_at, strength HAVING count(*) > 1)""",
    "listings are unique": "SELECT count(*) - count(DISTINCT item_id) FROM listings",
    "listing rows run from zero without gaps": "SELECT (max(item_row) + 1 - count(*)) + min(item_row) FROM listings",
    "every event has a listing": "SELECT count(*) FROM events ANTI JOIN listings USING (item_id)",
    "no event was lost": "SELECT abs((SELECT count(*) FROM events) - (SELECT count(*) FROM events_keyed))",
    "listings have a name": "SELECT count(*) FROM listings WHERE coalesce(name, '') = ''",
    "listings have a price": "SELECT count(*) FROM listings WHERE price IS NULL OR price < 0",
    "touches start before they end": "SELECT count(*) FROM touches WHERE first_at > last_at",
}


class DataCheckFailed(RuntimeError):
    pass


def check(con: duckdb.DuckDBPyConnection) -> None:
    problems = []
    for name, query in CHECKS.items():
        row = con.execute(query).fetchone()
        if row is None or row[0] != 0:
            problems.append(f"{name}: {row[0] if row else 'no answer'}")
    if problems:
        raise DataCheckFailed("; ".join(problems))


def build_snapshot(
    con: duckdb.DuckDBPyConnection,
    cutoff: str,
    active_days: int,
    min_shoppers: int,
    popularity_days: int,
) -> int:
    """Create snapshot_items as of the cutoff and return the catalogue size."""
    con.execute("SET VARIABLE cutoff = ?", [cutoff])
    con.execute("SET VARIABLE active_days = ?", [active_days])
    con.execute("SET VARIABLE min_shoppers = ?", [min_shoppers])
    con.execute("SET VARIABLE popularity_days = ?", [popularity_days])
    con.execute(sql("04_snapshot.sql"))
    row = con.execute("SELECT count(*) FROM snapshot_items").fetchone()
    assert row is not None
    return row[0]
