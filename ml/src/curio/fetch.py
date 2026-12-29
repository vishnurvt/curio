"""Fetch a small, honest slice of MerRec without downloading a full month.

How the files are laid out (checked against all 312 files of May 2023): a month is split into
ranges of shoppers, and each range sits in exactly one file. The files themselves are shuffled,
but a shopper's month is never scattered. So one file gives complete histories for everybody in
it, except possibly the first and last shopper, who can be shared with a neighbouring file. Those
two are dropped.

Only the columns we need are read, using HTTP range requests. The planned size comes from the file
footers, so the budget is enforced before any data is transferred.
"""

from __future__ import annotations

import json
import time
import urllib.request
from dataclasses import asdict, dataclass
from pathlib import Path

import duckdb

from curio.config import CATEGORIES, DATASET, DATASET_REVISION, MONTH

COLUMNS = (
    "user_id",
    "stime",
    "event_id",
    "item_id",
    "product_id",
    "name",
    "price",
    "c0_name",
    "c1_id",
    "c1_name",
    "c2_id",
    "c2_name",
    "brand_id",
    "brand_name",
    "item_condition_id",
    "item_condition_name",
)


# Measured: a real fetch transferred 4.8% more than the footers list (footers, retries, headers).
TRANSFER_OVERHEAD = 1.06


class BudgetExceeded(RuntimeError):
    """Raised before downloading when the plan is larger than the allowed size."""


@dataclass(frozen=True)
class SourceFile:
    name: str
    url: str
    planned_bytes: int
    first_user: int
    last_user: int


def list_files(month: str = MONTH, revision: str = DATASET_REVISION) -> list[str]:
    api = f"https://huggingface.co/api/datasets/{DATASET}/tree/{revision}/{month}?limit=1000"
    with urllib.request.urlopen(api, timeout=60) as response:
        entries = json.load(response)
    names = sorted(e["path"] for e in entries if e["path"].endswith(".parquet"))
    if not names:
        raise RuntimeError(f"no parquet files found for {month}")
    return names


def _connect() -> duckdb.DuckDBPyConnection:
    con = duckdb.connect()
    con.execute("INSTALL httpfs; LOAD httpfs")
    con.execute("SET enable_progress_bar = false; SET http_retries = 6; SET http_timeout = 120")
    return con


def read_footers(names: list[str], revision: str = DATASET_REVISION) -> list[SourceFile]:
    """Read only the parquet footers: column sizes and the range of shoppers in each file."""
    base = f"https://huggingface.co/datasets/{DATASET}/resolve/{revision}/"
    con = _connect()
    rows = con.execute(
        """
        SELECT file_name,
               sum(total_compressed_size) FILTER (list_contains(?, path_in_schema)),
               min(try_cast(coalesce(stats_min_value, stats_min) AS BIGINT))
                   FILTER (path_in_schema = 'user_id'),
               max(try_cast(coalesce(stats_max_value, stats_max) AS BIGINT))
                   FILTER (path_in_schema = 'user_id')
        FROM parquet_metadata(?)
        GROUP BY file_name
        """,
        [list(COLUMNS), [base + n for n in names]],
    ).fetchall()
    return [
        SourceFile(url.removeprefix(base), url, int(size), int(first), int(last))
        for url, size, first, last in rows
    ]


def expected_transfer(files: list[SourceFile]) -> int:
    return round(sum(f.planned_bytes for f in files) * TRANSFER_OVERHEAD)


def choose_files(files: list[SourceFile], count: int, budget_bytes: int) -> list[SourceFile]:
    """Pick files spread evenly over the shopper ids, so no sign-up period dominates."""
    if count < 1 or count > len(files):
        raise ValueError(f"count must be between 1 and {len(files)}")
    ordered = sorted(files, key=lambda f: f.first_user)
    step = len(ordered) / count
    chosen = [ordered[int((i + 0.5) * step)] for i in range(count)]
    planned = expected_transfer(chosen)
    if planned > budget_bytes:
        raise BudgetExceeded(
            f"{count} files need {planned / 1e9:.2f} GB, over the {budget_bytes / 1e9:.2f} GB limit"
        )
    return chosen


def _fetch_one(source: SourceFile, target: Path) -> dict:
    """Store our categories from one file, and count every event for the data report."""
    con = _connect()
    columns = ", ".join(COLUMNS)
    con.execute(
        f"""
        CREATE TEMP TABLE block AS
        SELECT {columns}, file_row_number AS row_in_file
        FROM read_parquet(?, file_row_number = true)
        """,
        [source.url],
    )
    # The first and last shopper may continue in a file we did not fetch.
    con.execute("DELETE FROM block WHERE user_id IN (?, ?)", [source.first_user, source.last_user])
    partial = target.with_suffix(".partial")
    con.execute(
        f"""
        COPY (SELECT * FROM block WHERE c0_name IN ({", ".join("?" for _ in CATEGORIES)})
              ORDER BY row_in_file)
        TO '{partial.as_posix()}' (FORMAT parquet, COMPRESSION zstd)
        """,
        list(CATEGORIES),
    )
    mix = con.execute(
        "SELECT c0_name, event_id, count(*) FROM block GROUP BY ALL ORDER BY ALL"
    ).fetchall()
    totals = con.execute("SELECT count(*), count(DISTINCT user_id) FROM block").fetchone()
    assert totals is not None
    partial.replace(target)
    return {
        **asdict(source),
        "rows": totals[0],
        "shoppers": totals[1],
        "events_by_category": [list(m) for m in mix],
    }


def fetch(raw: Path, count: int, budget_bytes: int, month: str = MONTH) -> dict:
    """Download the slice. Safe to stop and run again: finished files are kept."""
    raw.mkdir(parents=True, exist_ok=True)
    plan_path = raw / "plan.json"
    request = {"revision": DATASET_REVISION, "month": month, "count": count}
    plan = json.loads(plan_path.read_text("utf-8")) if plan_path.exists() else None
    if plan is None or plan["request"] != request:
        if any(raw.glob("*.parquet")):
            raise RuntimeError(f"{raw} holds a different slice; move it away first")
        chosen = choose_files(read_footers(list_files(month)), count, budget_bytes)
        plan = {"request": request, "files": [asdict(f) for f in chosen]}
        plan_path.write_text(json.dumps(plan, indent=2), "utf-8")
    sources = [SourceFile(**f) for f in plan["files"]]
    planned = expected_transfer(sources)
    if planned > budget_bytes:
        raise BudgetExceeded(f"plan needs {planned / 1e9:.2f} GB, over the limit")
    print(f"{len(sources)} files, {planned / 1e9:.2f} GB planned", flush=True)

    summaries = []
    for i, source in enumerate(sources, 1):
        stem = Path(source.name).stem
        target, note = raw / f"{stem}.parquet", raw / f"{stem}.json"
        if not (target.exists() and note.exists()):
            for attempt in range(1, 5):
                try:
                    note.write_text(json.dumps(_fetch_one(source, target)), "utf-8")
                    break
                except duckdb.Error as error:
                    if attempt == 4:
                        raise
                    print(f"  {stem}: {error}; trying again", flush=True)
                    time.sleep(5 * 2**attempt)
        summaries.append(json.loads(note.read_text("utf-8")))
        if i % 8 == 0 or i == len(sources):
            print(f"  {i}/{len(sources)} files", flush=True)
    return {"planned_bytes": planned, "files": summaries}
