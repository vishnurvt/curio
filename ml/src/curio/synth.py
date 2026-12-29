"""Made-up marketplace data with the same columns as the real slice.

Tests, automated checks and the out-of-the-box demo all use this, so nobody needs the Mercari data
to run Curio and none of it ends up in the repository. Every brand, listing and shopper is invented.
Shoppers have tastes, so a model that works should beat plain popularity here.
"""

from __future__ import annotations

from dataclasses import dataclass
from datetime import datetime, timedelta
from pathlib import Path

import numpy as np
import pyarrow as pa
import pyarrow.parquet as pq

TOYS, VINTAGE = "Toys & Collectibles", "Vintage & collectibles"


@dataclass(frozen=True)
class Theme:
    department: str
    category: str
    subcategory: str
    brands: tuple[str, ...]
    nouns: tuple[str, ...]
    details: tuple[str, ...]
    price: float


THEMES = (
    Theme(VINTAGE, "Electronics", "Cameras",
          ("Halden", "Ostrava Optik", "Meridian"),
          ("35mm film camera", "rangefinder camera", "folding camera", "twin lens camera"),
          ("with leather case", "tested and working", "with 50mm lens", "for parts", "with strap"),
          85),
    Theme(VINTAGE, "Electronics", "Radio",
          ("Corvane", "Halden", "Tessel"),
          ("transistor radio", "tabletop radio", "shortwave radio"),
          ("bakelite case", "walnut cabinet", "working", "needs new dial"), 60),
    Theme(VINTAGE, "Home decor", "Clocks",
          ("Aldermoor", "Tessel"),
          ("mantel clock", "travel alarm clock", "wall clock"),
          ("brass", "keeps good time", "wind up", "original key"), 48),
    Theme(VINTAGE, "Serving", "Mug",
          ("Fernlea Pottery", "Aldermoor"),
          ("stoneware mug", "enamel mug", "diner mug"),
          ("set of two", "speckled glaze", "hand thrown", "small chip"), 18),
    Theme(VINTAGE, "Paper ephemera", "Postcards",
          ("Unbranded",),
          ("railway postcards", "seaside postcards", "travel brochure"),
          ("lot of 12", "1960s", "unposted", "with album"), 12),
    Theme(VINTAGE, "Jewelry", "Brooch",
          ("Lisette Vane", "Unbranded"),
          ("enamel brooch", "cameo brooch", "leaf brooch"),
          ("signed", "gold tone", "art deco style", "with box"), 26),
    Theme(TOYS, "Remote Control Toys & Vehicles", "Trains",
          ("Northline", "Brackwater Models"),
          ("HO scale locomotive", "freight car", "passenger coach", "train track bundle"),
          ("boxed", "runs well", "weathered finish", "lot of 4"), 42),
    Theme(TOYS, "Building Toys", "Building Sets",
          ("Klikbrix", "Stackwell"),
          ("space station building set", "castle building set", "harbor building set"),
          ("sealed", "complete with manual", "missing two pieces", "retired"), 55),
    Theme(TOYS, "Action Figures & Accessories", "Action Figures",
          ("Vantor", "Galaxor"),
          ("tin robot", "space ranger figure", "kaiju figure"),
          ("wind up", "on card", "with accessories", "loose"), 32),
    Theme(TOYS, "Stuffed Animals & Plush", "Stuffed Animals",
          ("Mossling", "Pudgeworth"),
          ("mushroom plush", "bear plush", "frog plush", "whale plush"),
          ("16 inch", "with tag", "super soft", "limited run"), 20),
    Theme(TOYS, "Trading Cards", "Card Games",
          ("Runeward", "Sky Leagues"),
          ("holo dragon card", "starter deck", "booster pack", "rare foil card"),
          ("near mint", "first edition", "sleeved", "lot of 20"), 15),
    Theme(TOYS, "Games & Puzzles", "Puzzles",
          ("Quillfeather", "Stackwell"),
          ("wooden jigsaw puzzle", "1000 piece puzzle", "brain teaser box"),
          ("complete", "sealed", "map design", "botanical art"), 22),
    Theme(TOYS, "Dolls & Accessories", "Dolls",
          ("Lisette Vane", "Marigold & Co"),
          ("porcelain doll", "fashion doll", "dollhouse furniture"),
          ("original outfit", "with stand", "hand painted", "miniature"), 35),
    Theme(TOYS, "Collectibles & Hobbies", "Pins",
          ("Tinpenny", "Mossling"),
          ("enamel pin", "badge set", "keychain"),
          ("glow in the dark", "limited run", "set of 5", "new on card"), 9),
)  # fmt: skip

CONDITIONS = ((1, "New"), (2, "Like new"), (3, "Good"), (4, "Fair"), (5, "Poor"))
START = datetime(2023, 5, 1)


def make_raw(target: Path, seed: int = 7, listings: int = 2400, shoppers: int = 1500) -> Path:
    """Write one parquet file of invented shopping activity and return its path."""
    rng = np.random.default_rng(seed)
    theme_of = rng.integers(0, len(THEMES), listings)
    records = [_listing(rng, i, THEMES[t]) for i, t in enumerate(theme_of)]
    appeal = rng.lognormal(0, 0.8, listings)
    listed_at = np.sort(rng.uniform(-12, 27, listings))  # days; many are up before the data starts
    rng.shuffle(listed_at)
    by_theme = [np.flatnonzero(theme_of == t) for t in range(len(THEMES))]

    rows: list[tuple] = []
    for shopper in range(shoppers):
        tastes = rng.choice(len(THEMES), size=rng.integers(1, 4), replace=False)
        # A favourite brand gives the ranker something finer than the theme to learn.
        favourite = {int(t): rng.choice(THEMES[t].brands) for t in tastes}
        for _ in range(1 + rng.poisson(2.2)):
            clock = float(rng.uniform(0, 29.8))
            theme = int(rng.choice(tastes))
            for _ in range(1 + rng.geometric(0.16)):
                if rng.random() < 0.12:
                    pool = by_theme[int(rng.integers(len(THEMES)))]
                else:
                    pool = by_theme[theme]
                live = pool[(listed_at[pool] <= clock) & (listed_at[pool] > clock - 21)]
                if len(live) == 0:
                    continue
                liked_brand = np.array(
                    [records[i]["brand_name"] == favourite.get(theme) for i in live]
                )
                weight = appeal[live] * np.where(liked_brand, 4.0, 1.0)
                item = int(rng.choice(live, p=weight / weight.sum()))
                keen = 0.34 if records[item]["brand_name"] == favourite.get(theme) else 0.12
                for event in _actions(rng, keen):
                    if clock < 29.99:
                        rows.append((shopper, clock, event, item))
                    clock += float(rng.exponential(35)) / 86400
    rows.sort(key=lambda r: (r[0], r[1]))

    columns: dict[str, list] = {
        "user_id": [900_000 + r[0] for r in rows],
        "stime": [(START + timedelta(days=r[1])).replace(microsecond=0) for r in rows],
        "event_id": [r[2] for r in rows],
    }
    for key in records[0]:
        columns[key] = [records[r[3]][key] for r in rows]
    columns["row_in_file"] = list(range(len(rows)))
    target.mkdir(parents=True, exist_ok=True)
    path = target / "made-up.parquet"
    schema = pa.schema(
        [
            ("user_id", pa.int64()), ("stime", pa.timestamp("us")), ("event_id", pa.string()),
            ("item_id", pa.int64()), ("product_id", pa.string()), ("name", pa.string()),
            ("price", pa.float64()), ("c0_name", pa.string()), ("c1_id", pa.int64()),
            ("c1_name", pa.string()), ("c2_id", pa.int64()), ("c2_name", pa.string()),
            ("brand_id", pa.int64()), ("brand_name", pa.string()),
            ("item_condition_id", pa.int64()), ("item_condition_name", pa.string()),
            ("row_in_file", pa.int64()),
        ]
    )  # fmt: skip
    pq.write_table(pa.table(columns, schema=schema), path, compression="zstd")
    return path


def _listing(rng: np.random.Generator, index: int, theme: Theme) -> dict:
    brand = str(rng.choice(theme.brands))
    known = brand != "Unbranded"
    noun, detail = str(rng.choice(theme.nouns)), str(rng.choice(theme.details))
    year = (
        f"{rng.integers(1955, 1990)} " if theme.department == VINTAGE and rng.random() < 0.4 else ""
    )
    title = f"{year}{brand + ' ' if known else ''}{noun}, {detail}"
    title = title[0].upper() + title[1:]
    condition = CONDITIONS[int(rng.choice(5, p=[0.3, 0.25, 0.32, 0.1, 0.03]))]
    brands = sorted({b for t in THEMES for b in t.brands if b != "Unbranded"})
    categories = sorted({t.category for t in THEMES})
    narrow = sorted({t.subcategory for t in THEMES})
    brand_id = 100 + brands.index(brand) if known else 0
    c2 = 3000 + narrow.index(theme.subcategory)
    return {
        "item_id": 10_000 + index,
        "product_id": f"{brand_id}_{c2}",
        "name": title,
        "price": float(max(3, round(theme.price * rng.lognormal(0, 0.45)))),
        "c0_name": theme.department,
        "c1_id": 500 + categories.index(theme.category),
        "c1_name": theme.category,
        "c2_id": c2,
        "c2_name": theme.subcategory,
        "brand_id": brand_id,
        "brand_name": brand if known else None,
        "item_condition_id": condition[0],
        "item_condition_name": condition[1],
    }


def _actions(rng: np.random.Generator, keen: float) -> list[str]:
    actions = ["item_view"]
    if rng.random() < keen:
        actions.append("item_like")
        if rng.random() < 0.3:
            actions.append("item_add_to_cart_tap")
            if rng.random() < 0.3:
                actions.append("offer_make")
    if len(actions) > 2 and rng.random() < 0.1:
        actions += ["buy_start", "buy_comp"]
    return actions
