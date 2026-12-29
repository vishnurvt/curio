"""Package trained models into releases the Java engine can serve.

A release is one folder holding everything a version needs: listing vectors, related groups,
popularity, both models, and worked examples with known answers. The engine re-runs the examples
before switching, so a release that would behave differently there than it did here is refused.

Four releases come out of one training run, one for each step up from "most popular", so the gain
from each model can be seen live and rolled back.
"""

from __future__ import annotations

import copy
import csv
import hashlib
import json
import re
import shutil
import subprocess
from dataclasses import dataclass
from datetime import UTC, datetime
from pathlib import Path

import numpy as np
import torch

from curio.config import REPO_ROOT
from curio.dataset import Listings, Snapshot, Warehouse
from curio.experiment import RunResult, World
from curio.history import HISTORY_LENGTH, Examples
from curio.models.collaborative import ACTION_WEIGHT, RelatedGroups
from curio.models.ranker import FEATURES, Ranker
from curio.models.two_tower import TwoTower, VisitorTower, log_ages
from curio.recommend import (
    Catalogue,
    HistoryLookup,
    ServingSettings,
    ask_sources,
    gather,
    interest_of,
    lay_out,
    rank_candidates,
    similar_threshold,
    spread_out,
    visitor_vectors,
)  # fmt: skip

FORMAT = 2
EXAMPLES = 24


@dataclass(frozen=True)
class Stage:
    version: str
    title: str
    method: str  # the matching row in the results, measured before the variety rule
    collaborative: bool = False
    two_tower: bool = False
    ranker: bool = False


STAGES = (
    Stage("1-popular", "Most popular", "popular_in_category"),
    Stage("2-collaborative", "Collaborative filtering", "group", collaborative=True),
    Stage("3-two-tower", "Two-tower", "match", collaborative=True, two_tower=True),
    Stage(
        "4-ranker", "Two-tower + ranker", "ranked", collaborative=True, two_tower=True, ranker=True
    ),
)


# The row in the results that scores each level the engine can answer from. All are measured before
# the page rules, so that they can be compared.
LEVELS = {"POPULAR": "popular", "RELATED": "group", "MATCHED": "match", "RANKED": "ranked"}


@dataclass
class Parts:
    """Everything a release is built from."""

    listings: Listings
    snapshot: Snapshot
    snapshot_day: str
    vectors: np.ndarray
    related: RelatedGroups
    tower: TwoTower
    ranker: Ranker
    serving: ServingSettings
    catalogue: Catalogue


def parts_of(world: World, result: RunResult) -> Parts:
    return Parts(
        listings=world.listings,
        snapshot=result.snapshot,
        snapshot_day=result.dates.ranker_end,
        vectors=result.catalogue.vectors.cpu().numpy(),
        related=result.related,
        tower=result.tower,
        ranker=result.ranker,
        serving=result.settings.serving,
        catalogue=result.catalogue,
    )


def build_releases(
    parts: Parts,
    folder: Path,
    scores: dict[str, dict],
    source: dict,
    stages: tuple[Stage, ...] = STAGES,
) -> list[Path]:
    folder.mkdir(parents=True, exist_ok=True)
    threshold = similar_threshold(parts.vectors)
    histories = example_histories(parts)
    pattern = draw_pattern(parts.vectors)
    built = []
    for stage in stages:
        target = folder / stage.version
        draft = folder / f".{stage.version}.draft"
        shutil.rmtree(draft, ignore_errors=True)
        draft.mkdir()
        _write_arrays(draft, parts, stage)
        if stage.two_tower:
            export_visitor_tower(parts.tower.visitor, draft / "visitor_tower.onnx")
        if stage.ranker:
            export_ranker(parts.ranker, draft / "ranker.onnx")
        cases = worked_examples(parts, stage, histories, threshold)
        (draft / "examples.json").write_text(json.dumps({"cases": cases}), "utf-8", newline="\n")
        manifest = _manifest(draft, parts, stage, threshold, scores, source)
        if stage.two_tower:
            manifest["pattern"] = pattern
        (draft / "manifest.json").write_text(json.dumps(manifest, indent=2), "utf-8", newline="\n")
        shutil.rmtree(target, ignore_errors=True)
        draft.rename(target)
        built.append(target)
    return built


def _write_arrays(target: Path, parts: Parts, stage: Stage) -> None:
    rows, ls = parts.snapshot.items, parts.listings

    def save(name: str, values: np.ndarray, kind: type) -> None:
        np.save(target / f"{name}.npy", np.ascontiguousarray(values.astype(kind)))

    save("ids", ls.item_id[rows], np.int64)
    save("group", ls.group[rows], np.int32)
    save("brand", ls.brand[rows], np.int32)
    save("category", ls.category[rows], np.int32)
    save("subcategory", ls.subcategory[rows], np.int32)
    save("condition", ls.condition[rows], np.int32)
    save("log_price", ls.log_price[rows], np.float32)
    save("popularity", parts.catalogue.popularity.cpu().numpy(), np.float32)
    save("freshness", parts.catalogue.freshness.cpu().numpy(), np.float32)
    if stage.collaborative:
        save("related_pointer", parts.related.pointer, np.int64)
        save("related_index", parts.related.index, np.int32)
        save("related_score", parts.related.score, np.float32)
    if stage.two_tower:
        save("vectors", parts.vectors, np.float32)


def _manifest(
    draft: Path, parts: Parts, stage: Stage, threshold: float, scores: dict, source: dict
) -> dict:
    serving = parts.serving
    reached = {
        "POPULAR": True,
        "RELATED": stage.collaborative,
        "MATCHED": stage.two_tower,
        "RANKED": stage.ranker,
    }
    files = {
        p.name: {"sha256": hashlib.sha256(p.read_bytes()).hexdigest(), "bytes": p.stat().st_size}
        for p in sorted(draft.iterdir())
    }
    return {
        "format": FORMAT,
        "version": stage.version,
        "title": stage.title,
        "createdAt": datetime.now(UTC).isoformat(timespec="seconds"),
        "snapshot": parts.snapshot_day,
        "items": len(parts.snapshot.items),
        "dim": int(parts.vectors.shape[1]),
        "historyLength": HISTORY_LENGTH,
        "models": {
            "collaborative": stage.collaborative,
            "twoTower": stage.two_tower,
            "ranker": stage.ranker,
        },
        "serving": {
            "matchCandidates": serving.match_candidates,
            "groupCandidates": serving.group_candidates,
            "popularCandidates": serving.popular_candidates,
            "listLength": serving.list_length,
            "maxPerGroup": serving.max_per_group,
            "maxPerBrand": serving.max_per_brand,
            "recencyDecay": parts.catalogue.collaborative.recency_decay,
            "popularityWeight": parts.catalogue.collaborative.popularity_weight,
            "actionWeights": ACTION_WEIGHT.tolist(),
            "similarThreshold": threshold,
            "pageLength": serving.page_length,
            "sharedInterests": serving.shared_interests,
            "placesEach": serving.places_each,
            "placesEachNew": serving.places_each_new,
            "newVisitorBelow": serving.new_visitor_below,
        },
        "features": list(FEATURES) if stage.ranker else [],
        "files": files,
        "scores": scores.get(stage.method, {}),
        "levelScores": {
            level: scores[method]["recall@10"]["value"]
            for level, method in LEVELS.items()
            if reached[level] and method in scores
        },
        "source": source,
    }


def draw_pattern(vectors: np.ndarray, seed: int = 3, tries: int = 60_000) -> dict:
    """How the shop draws a listing: one dot per number, on a square grid.

    Numbers that rise and fall together are placed next to each other, so that alike listings get
    alike shapes instead of scattered dots. Any order would be just as true. A dot has its full size
    from `fullAt` up, which only the strongest few numbers of a typical listing reach.
    """
    rng = np.random.default_rng(seed)
    dim = vectors.shape[1]
    together = np.corrcoef(vectors[rng.integers(0, len(vectors), 20_000)].T)
    side = int(np.ceil(np.sqrt(dim)))
    spots = np.stack([np.arange(dim) % side, np.arange(dim) // side], axis=1)
    distance = np.linalg.norm(spots[:, None] - spots[None], axis=2)
    near = np.exp(-(distance**2) / 2) * (distance > 0)
    order = rng.permutation(dim)

    def neighbourly(at: int, order: np.ndarray) -> float:
        return float((near[at] * together[order[at]][order]).sum())

    for a, b in rng.integers(0, dim, (tries, 2)).tolist():
        swapped = order.copy()
        swapped[[a, b]] = order[[b, a]]
        gain = neighbourly(a, swapped) + neighbourly(b, swapped)
        if gain > neighbourly(a, order) + neighbourly(b, order):
            order = swapped
    return {"order": order.tolist(), "fullAt": round(float(np.quantile(np.abs(vectors), 0.95)), 4)}


def example_histories(parts: Parts, count: int = EXAMPLES, seed: int = 21) -> Examples:
    """Invented histories: a few neighbouring listings plus some random ones, of every length.

    The longest go past what the models read, to check that older listings are still left out.
    """
    rng = np.random.default_rng(seed)
    n = len(parts.snapshot.items)
    items = np.full((count, HISTORY_LENGTH), -1, np.int32)
    strengths = np.zeros((count, HISTORY_LENGTH), np.int8)
    ages = np.zeros((count, HISTORY_LENGTH), np.int32)
    met: list[np.ndarray] = []
    longest = HISTORY_LENGTH + 10
    for row in range(count):
        length = min(1 + row * longest // (count - 1), longest)
        start = parts.vectors[rng.integers(n)]
        near = np.argsort(-(parts.vectors @ start), kind="stable")[: length * 3]
        pool = np.unique(np.r_[near, rng.integers(0, n, length)])
        chosen = parts.snapshot.items[rng.choice(pool, min(length, len(pool)), replace=False)]
        met.append(chosen)
        k = min(len(chosen), HISTORY_LENGTH)
        items[row, :k] = chosen[:k]
        strengths[row, :k] = rng.integers(1, 4, k)
        ages[row, :k] = np.sort(rng.integers(0, 200_000, k))
    sizes = np.array([len(chosen) for chosen in met])
    return Examples(
        shopper=np.arange(count, dtype=np.int32),
        target=np.zeros(count, np.int32),
        strong=np.ones(count, bool),
        at=np.zeros(count, np.int64),
        seen=sizes.astype(np.int32),
        items=items,
        strengths=strengths,
        ages=ages,
        met_from=np.cumsum(sizes) - sizes,
        met_to=np.cumsum(sizes),
        met=np.concatenate(met),
    )


@torch.no_grad()
def worked_examples(
    parts: Parts, stage: Stage, histories: Examples, threshold: float
) -> list[dict]:
    """Known answers for one stage, worked out on the processor, as the engine will."""
    cpu = torch.device("cpu")
    catalogue = Catalogue(
        parts.snapshot,
        parts.listings,
        parts.vectors,
        parts.related,
        parts.catalogue.collaborative,
        cpu,
    )
    lookup = HistoryLookup(parts.listings, catalogue, parts.snapshot.items, parts.vectors)
    batch = lookup.batch(histories)
    tower = _copy_to_cpu(parts.tower.visitor)
    visitor = visitor_vectors(tower, batch)
    sources = ask_sources(catalogue, batch, visitor, parts.serving)
    group, brand = catalogue.group.numpy(), catalogue.brand.numpy()
    ids = parts.listings.item_id[parts.snapshot.items]

    def shown(order: np.ndarray) -> list[int]:
        real = order[order >= 0]
        real = real[np.sort(np.unique(real, return_index=True)[1])]
        return [int(ids[p]) for p in spread_out(real, group, brand, parts.serving)]

    def shared(order: torch.Tensor) -> list[list[int]]:
        interest = interest_of(catalogue, batch, order, threshold)
        lists = []
        for row, places in enumerate(order.numpy()):
            real = places >= 0
            seen = int(histories.seen[row])
            page = lay_out(places[real], interest[row][real], seen, group, brand, parts.serving)
            lists.append([int(ids[p]) for p in page])
        return lists

    matched = shared(sources.by_match) if stage.two_tower else None
    ranked = None
    if stage.ranker:
        candidates, _ = gather(catalogue, batch, visitor, parts.serving)
        order, _ = rank_candidates(_copy_to_cpu(parts.ranker), catalogue, batch, candidates)
        ranked = shared(order)
    by_group, by_popular = sources.by_group.numpy(), sources.by_popular.numpy()
    if not stage.collaborative:
        by_group = by_group[:, :0]
    cases = []
    for row in range(len(histories)):
        lists = {"RELATED": shown(np.r_[by_group[row], by_popular[row]])}
        if matched is not None:
            lists["MATCHED"] = matched[row]
        if ranked is not None:
            lists["RANKED"] = ranked[row]
        cases.append(
            {
                "history": _entries(parts, histories, row),
                "visitor": [round(float(v), 6) for v in visitor[row]] if stage.two_tower else None,
                "lists": lists,
            }
        )
    return cases


def _entries(parts: Parts, histories: Examples, row: int) -> list[dict]:
    """One history as the engine receives it, newest first, including what the models don't read."""
    met = histories.met[histories.met_from[row] : histories.met_to[row]]
    entries = []
    for place, item in enumerate(met):
        read = place < HISTORY_LENGTH
        entries.append(
            {
                "itemId": int(parts.listings.item_id[item]),
                "strength": int(histories.strengths[row, place]) if read else 1,
                "ageSeconds": int(histories.ages[row, place]) if read else 200_000 + place,
            }
        )
    return entries


def _copy_to_cpu[M: torch.nn.Module](model: M) -> M:
    return copy.deepcopy(model).cpu().eval()


def export_visitor_tower(tower: VisitorTower, path: Path) -> None:
    model = _copy_to_cpu(tower)
    dim = model.leave.out_features
    vectors = torch.zeros(1, HISTORY_LENGTH, dim)
    strengths = torch.ones(1, HISTORY_LENGTH, dtype=torch.long)
    ages = log_ages(torch.ones(1, HISTORY_LENGTH))
    torch.onnx.export(
        model,
        (vectors, strengths, ages),
        str(path),
        input_names=["vectors", "strengths", "log_ages"],
        output_names=["visitor"],
        dynamo=True,
        external_data=False,
        verbose=False,
    )


def export_ranker(ranker: Ranker, path: Path) -> None:
    torch.onnx.export(
        _copy_to_cpu(ranker),
        (torch.zeros(8, len(FEATURES)),),
        str(path),
        input_names=["features"],
        output_names=["scores"],
        dynamic_shapes=({0: torch.export.Dim("candidates", min=1, max=4096)},),
        dynamo=True,
        external_data=False,
        verbose=False,
    )


def slug(department: str, category: str) -> str:
    """A short, stable name for web addresses, such as toys-trading-cards."""
    words = re.findall(r"[a-z0-9]+", f"{department.split()[0]} {category}".lower())
    return "-".join(w for w in words if w != "and")


def write_catalogue(warehouse: Warehouse, snapshot: Snapshot, folder: Path) -> Path:
    """The listings the shop shows, for the engine to import into its database."""
    target = folder / "catalogue" / "listings.csv"
    target.parent.mkdir(parents=True, exist_ok=True)
    warehouse.con.register(
        "wanted_rows", {"item_row": snapshot.items, "popularity": snapshot.popularity}
    )
    rows = warehouse.con.execute(
        """
        SELECT l.item_id, l.name, l.price, l.department, l.category, l.subcategory, l.brand_name,
               l.condition_name, w.popularity
        FROM wanted_rows w JOIN listings l USING (item_row) ORDER BY l.item_id
        """
    ).fetchall()
    warehouse.con.unregister("wanted_rows")
    with target.open("w", encoding="utf-8", newline="") as out:
        writer = csv.writer(out, lineterminator="\n")
        writer.writerow(
            ["id", "name", "price", "department", "category", "category_slug", "subcategory",
             "brand", "condition", "popularity"]
        )  # fmt: skip
        for item, name, price, department, category, narrow, brand, condition, popularity in rows:
            writer.writerow(
                [item, " ".join(name.split()), f"{price:.2f}", department, category,
                 slug(department, category), narrow, brand, condition, round(popularity, 4)]
            )  # fmt: skip
    return target


def code_version() -> str:
    """The commit the release was built from, marked when there were unsaved changes."""

    def git(*args: str) -> str:
        done = subprocess.run(
            ["git", *args], cwd=REPO_ROOT, capture_output=True, text=True, check=False
        )
        return done.stdout.strip()

    commit = git("rev-parse", "--short=12", "HEAD")
    if not commit:
        return "unknown"
    return f"{commit}-modified" if git("status", "--porcelain", "ml") else commit
