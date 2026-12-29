"""Settings shared by every pipeline step. Paths are resolved from the repository root."""

from __future__ import annotations

import os
from dataclasses import dataclass, field
from pathlib import Path

REPO_ROOT = Path(os.environ.get("CURIO_ROOT", Path(__file__).resolve().parents[3]))

DATASET = "mercari-us/merrec"
# Pinned so that every run reads exactly the same files.
DATASET_REVISION = "dd2b3c6f6f19d4814bb839ee6e8ab41926a14343"
MONTH = "20230501"

CATEGORIES = ("Toys & Collectibles", "Vintage & collectibles")

# Actions that show real interest, as opposed to a passing view.
STRONG_EVENTS = ("item_like", "item_add_to_cart_tap", "offer_make", "buy_start", "buy_comp")

DEFAULT_BUDGET_BYTES = 3_000_000_000
DEFAULT_FILES = 64


@dataclass(frozen=True)
class Paths:
    """Where a pipeline run reads and writes. Tests point this at a temporary folder."""

    root: Path = REPO_ROOT
    name: str = "mercari"
    data: Path = field(init=False)
    raw: Path = field(init=False)
    prepared: Path = field(init=False)
    models: Path = field(init=False)
    releases: Path = field(init=False)
    results: Path = field(init=False)
    warehouse: Path = field(init=False)
    tracking: Path = field(init=False)

    def __post_init__(self) -> None:
        base = self.root / "data" / self.name
        object.__setattr__(self, "data", base)
        object.__setattr__(self, "raw", base / "raw")
        object.__setattr__(self, "prepared", base / "prepared")
        object.__setattr__(self, "models", base / "models")
        # The made-up releases are small and free to share, so they live in git.
        made_up = self.name == "sample"
        releases = self.root / "fixtures" / "releases" if made_up else self.root / "releases"
        object.__setattr__(self, "releases", releases)
        object.__setattr__(self, "warehouse", base / "prepared" / "curio.duckdb")
        object.__setattr__(self, "tracking", base / "mlflow.db")
        results = base / "results" if made_up else self.root / "docs" / "results"
        object.__setattr__(self, "results", results)
