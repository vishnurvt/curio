"""Load what the models need from the warehouse, as plain arrays."""

from __future__ import annotations

import itertools
import re
import unicodedata
import zlib
from dataclasses import dataclass
from datetime import UTC, datetime
from pathlib import Path

import numpy as np

from curio.prepare import build_snapshot, open_warehouse

TITLE_BUCKETS = 1 << 18
TITLE_TOKENS = 24
_WORD = re.compile(r"[a-z0-9]+|[^\W\d_a-z]+")


@dataclass(frozen=True)
class SnapshotSettings:
    """Which listings count as live, and how popularity is measured."""

    active_days: int = 3
    min_shoppers: int = 3
    popularity_days: int = 7


@dataclass
class Events:
    shopper: np.ndarray
    item: np.ndarray
    at: np.ndarray
    strength: np.ndarray


@dataclass
class Listings:
    """Attributes of every listing, indexed by item row."""

    item_id: np.ndarray
    group: np.ndarray
    brand: np.ndarray
    category: np.ndarray
    subcategory: np.ndarray
    condition: np.ndarray
    log_price: np.ndarray
    first_seen: np.ndarray
    title_tokens: np.ndarray  # int32 [n, TITLE_TOKENS], 0 where unused
    sizes: dict[str, int]

    def __len__(self) -> int:
        return len(self.item_id)


@dataclass
class Snapshot:
    """The catalogue at one cutoff."""

    cutoff: int
    items: np.ndarray  # item rows, ascending
    popularity: np.ndarray


def seconds(day: str) -> int:
    return int(datetime.fromisoformat(day).replace(tzinfo=UTC).timestamp())


def title_words(title: str) -> list[str]:
    plain = unicodedata.normalize("NFKD", title.lower())
    plain = "".join(c for c in plain if not unicodedata.combining(c))
    return _WORD.findall(plain)


def title_tokens(titles: list[str], buckets: int = TITLE_BUCKETS) -> np.ndarray:
    """Turn titles into hashed words and word pairs. Bucket 0 means "nothing here"."""
    cache: dict[str, int] = {}

    def bucket(text: str) -> int:
        found = cache.get(text)
        if found is None:
            found = cache[text] = 1 + zlib.crc32(text.encode("utf-8")) % (buckets - 1)
        return found

    out = np.zeros((len(titles), TITLE_TOKENS), np.int32)
    for row, title in enumerate(titles):
        words = title_words(title)
        tokens = [bucket(w) for w in words]
        tokens += [bucket(f"{a} {b}") for a, b in itertools.pairwise(words)]
        tokens = tokens[:TITLE_TOKENS]
        out[row, : len(tokens)] = tokens
    return out


class Warehouse:
    """Reads the prepared tables. Title tokens are cached because they are slow to build."""

    def __init__(self, path: Path) -> None:
        self.path = path
        self.con = open_warehouse(path)

    def close(self) -> None:
        self.con.close()

    def events(self) -> Events:
        columns = self.con.execute(
            "SELECT shopper_row, item_row, happened_s, strength FROM events_keyed "
            "ORDER BY shopper_row, happened_at, source_row"
        ).fetchnumpy()
        return Events(
            shopper=np.asarray(columns["shopper_row"], np.int32),
            item=np.asarray(columns["item_row"], np.int32),
            at=np.asarray(columns["happened_s"], np.int64),
            strength=np.asarray(columns["strength"], np.int8),
        )

    def listings(self) -> Listings:
        c = self.con.execute(
            "SELECT item_id, name, price, group_key, brand_key, category_key, subcategory_key, "
            "condition_key, epoch(first_seen)::BIGINT AS first_seen FROM listings ORDER BY item_row"
        ).fetchnumpy()
        cache = self.path.with_suffix(f".tokens-{TITLE_BUCKETS}-{TITLE_TOKENS}.npy")
        if cache.exists() and cache.stat().st_mtime > self.path.stat().st_mtime:
            tokens = np.load(cache)
        else:
            tokens = title_tokens(c["name"].tolist())
            np.save(cache, tokens)
        if len(tokens) != len(c["item_id"]):
            raise RuntimeError(f"{cache} does not match the warehouse; delete it and try again")
        return Listings(
            item_id=np.asarray(c["item_id"], np.int64),
            group=np.asarray(c["group_key"], np.int32),
            brand=np.asarray(c["brand_key"], np.int32),
            category=np.asarray(c["category_key"], np.int32),
            subcategory=np.asarray(c["subcategory_key"], np.int32),
            condition=np.asarray(c["condition_key"], np.int32),
            log_price=np.log1p(np.asarray(c["price"], np.float32)),
            first_seen=np.asarray(c["first_seen"], np.int64),
            title_tokens=tokens,
            sizes={
                "group": int(c["group_key"].max()) + 1,
                "brand": int(c["brand_key"].max()) + 1,
                "category": int(c["category_key"].max()) + 1,
                "subcategory": int(c["subcategory_key"].max()) + 1,
                "condition": 6,
            },
        )

    def snapshot(self, day: str, settings: SnapshotSettings) -> Snapshot:
        build_snapshot(
            self.con, day, settings.active_days, settings.min_shoppers, settings.popularity_days
        )
        columns = self.con.execute(
            "SELECT item_row, popularity FROM snapshot_items ORDER BY item_row"
        ).fetchnumpy()
        return Snapshot(
            cutoff=seconds(day),
            items=np.asarray(columns["item_row"], np.int32),
            popularity=np.asarray(columns["popularity"], np.float32),
        )
