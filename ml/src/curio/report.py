"""Describe the data slice in plain numbers, so we know what the models can and can't learn."""

from __future__ import annotations

import json
from pathlib import Path

import duckdb

from curio.config import CATEGORIES, DATASET, DATASET_REVISION

ACTION_NAMES = {
    1: "View", 2: "Like", 3: "Add to cart", 4: "Offer", 5: "Purchase started", 6: "Purchase",
}  # fmt: skip


def table(headers: list[str], rows: list[list[object]], align: str = "") -> str:
    align = align or "l" + "r" * (len(headers) - 1)
    marks = {"l": "---", "r": "---:"}
    lines = [
        "| " + " | ".join(headers) + " |",
        "|" + "|".join(marks[a] for a in align) + "|",
        *("| " + " | ".join(str(c) for c in row) + " |" for row in rows),
    ]
    return "\n".join(lines)


def _share(part: float, whole: float) -> str:
    return f"{100 * part / whole:.1f}%" if whole else "n/a"


def fetch_summary(raw: Path) -> dict | None:
    notes = [json.loads(p.read_text("utf-8")) for p in sorted(raw.glob("*.json"))]
    notes = [n for n in notes if "events_by_category" in n]
    if not notes:
        return None
    return {
        "files": len(notes),
        "rows": sum(n["rows"] for n in notes),
        "shoppers": sum(n["shoppers"] for n in notes),
        "ours": sum(
            count for n in notes for cat, _, count in n["events_by_category"] if cat in CATEGORIES
        ),
    }


def data_report(con: duckdb.DuckDBPyConnection, raw: Path) -> str:
    def one(query: str) -> tuple:
        row = con.execute(query).fetchone()
        assert row is not None
        return row

    events, shoppers, first, last = one(
        "SELECT count(*), count(DISTINCT user_id), min(happened_at)::DATE, "
        "max(happened_at - INTERVAL 1 SECOND)::DATE FROM events"
    )
    listings = one("SELECT count(*) FROM listings")[0]
    actions = con.execute("SELECT strength, count(*) FROM events GROUP BY 1 ORDER BY 1").fetchall()
    reach = con.execute(
        """
        SELECT CASE WHEN n >= 10 THEN '10 or more' WHEN n >= 5 THEN '5 to 9'
                    WHEN n >= 3 THEN '3 to 4' ELSE n::VARCHAR END AS label,
               min(n), count(*), sum(n)
        FROM (SELECT count(*) AS n FROM touches GROUP BY item_row) GROUP BY 1 ORDER BY 2
        """
    ).fetchall()
    history = one(
        """
        SELECT quantile_disc(n, [0.25, 0.5, 0.75, 0.9]), count(*) FILTER (n = 1),
               count(*) FILTER (n >= 5), count(*)
        FROM (SELECT count(*) AS n FROM touches GROUP BY shopper_row)
        """
    )
    group_reach = one(
        """
        SELECT count(*), median(n), count(*) FILTER (n >= 5) FROM (
            SELECT count(DISTINCT t.shopper_row) AS n
            FROM touches t JOIN listings l USING (item_row) WHERE l.group_key > 0
            GROUP BY l.group_key)
        """
    )
    # How much behaviour sits in groups that enough shoppers share.
    group_cover = one(
        """
        WITH g AS (SELECT l.group_key, count(*) AS touches, count(DISTINCT t.shopper_row) AS n
                   FROM touches t JOIN listings l USING (item_row) GROUP BY 1)
        SELECT sum(touches) FILTER (n >= 5 AND group_key > 0), sum(touches) FROM g
        """
    )
    missing = one(
        """
        SELECT count(*) FILTER (brand_key = 0), count(*) FILTER (subcategory_key = 0),
               count(*) FILTER (condition_key = 0), count(*) FROM listings
        """
    )
    price = one("SELECT quantile_cont(price, [0.1, 0.5, 0.9, 0.99]) FROM listings")[0]
    departments = con.execute(
        """
        SELECT l.department, count(*), count(DISTINCT e.item_row)
        FROM events_keyed e JOIN listings l USING (item_row) GROUP BY 1 ORDER BY 2 DESC
        """
    ).fetchall()

    parts = ["# Data report", ""]
    summary = fetch_summary(raw)
    if summary:
        parts += [
            f"Source: [{DATASET}](https://huggingface.co/datasets/{DATASET}), revision "
            f"`{DATASET_REVISION[:12]}`, May 2023.",
            "",
            f"{summary['files']} of the month's 312 files were read, spread evenly over shopper "
            f"ids. They hold {summary['rows']:,} actions by {summary['shoppers']:,} shoppers. "
            f"{_share(summary['ours'], summary['rows'])} of those actions are in our two "
            "categories, and only those are kept.",
            "",
        ]
    parts += [
        "## Size",
        "",
        table(
            ["What", "Count"],
            [
                ["Actions", f"{events:,}"],
                ["Shoppers", f"{shoppers:,}"],
                ["Listings", f"{listings:,}"],
                ["Dates", f"{first} to {last}"],
            ],
        ),
        "",
        table(
            ["Department", "Actions", "Listings"],
            [[d, f"{n:,}", f"{i:,}"] for d, n, i in departments],
        ),
        "",
        "## Actions",
        "",
        table(
            ["Action", "Count", "Share"],
            [[ACTION_NAMES[s], f"{n:,}", f"{100 * n / events:.2f}%"] for s, n in actions],
        ),
        "",
        "Purchases are far too rare to learn from alone, so likes, carts and offers count as "
        "interest too.",
        "",
        "## How many shoppers meet each listing",
        "",
        table(
            ["Shoppers", "Listings", "Share of listings", "Share of shopper-listing pairs"],
            [
                [label, f"{n:,}", _share(n, listings), _share(t, sum(r[3] for r in reach))]
                for label, _, n, t in reach
            ],
        ),
        "",
        "Most listings are met by very few shoppers. A model that only counts who clicked what "
        "has little to work with, so listing text and attributes have to carry a lot of weight.",
        "",
        "## Product groups (brand plus category)",
        "",
        f"There are {group_reach[0]:,} groups. {group_reach[2]:,} of them were met by at least 5 "
        f"shoppers, and those cover {_share(group_cover[0], group_cover[1])} of all "
        "shopper-listing pairs. That is why collaborative filtering works on groups.",
        "",
        "## Shopper histories",
        "",
        table(
            ["Different listings per shopper", "Value"],
            [
                ["Lower quarter", history[0][0]],
                ["Middle", history[0][1]],
                ["Upper quarter", history[0][2]],
                ["Top tenth starts at", history[0][3]],
                ["Shoppers with only one", _share(history[1], history[3])],
                ["Shoppers with five or more", _share(history[2], history[3])],
            ],
        ),
        "",
        "## Missing values",
        "",
        table(
            ["Field", "Listings without it"],
            [
                ["Brand", _share(missing[0], missing[3])],
                ["Narrow category", _share(missing[1], missing[3])],
                ["Condition", _share(missing[2], missing[3])],
            ],
        ),
        "",
        "## Prices",
        "",
        f"Middle price ${price[1]:,.0f}. One in ten listings is under ${price[0]:,.0f}, one in "
        f"ten is over ${price[2]:,.0f}, and one in a hundred is over ${price[3]:,.0f}.",
        "",
    ]
    return "\n".join(parts)
