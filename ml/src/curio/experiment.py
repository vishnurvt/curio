"""Train the models in order and measure what each one adds.

There are two runs of one recipe. Every choice is made on the tuning run. The final run shifts all
dates three days later and is scored once, at the end.

    tuning:  towers learn from May 1-18, ranker from May 19-23, scored on May 24-26
    final:   towers learn from May 1-21, ranker from May 22-26, scored on May 27-30

The question asked is always the same: given what a shopper did before they first met a listing,
would we have suggested it? The right answer is a listing they went on to like, cart, offer on or
buy. Listings, popularity and related groups are frozen at the start of the scored days, but the
shopper's own history is up to the second, as it is when serving.
"""

from __future__ import annotations

import time
from collections.abc import Callable
from dataclasses import dataclass, field, replace

import numpy as np
import torch
from torch import Tensor

from curio.cooling import Cooler
from curio.dataset import Events, Listings, Snapshot, SnapshotSettings, Warehouse, seconds
from curio.history import Examples, build_examples, first_meetings
from curio.metrics import (
    NOT_FOUND,
    Estimate,
    bootstrap_mean,
    compare,
    coverage,
    ndcg_at,
    per_shopper,
    recall_at,
)
from curio.models.collaborative import CollaborativeSettings, RelatedGroups, fit_related_groups
from curio.models.ranker import Ranker, RankerSettings, train_ranker
from curio.models.two_tower import TwoTower, TwoTowerSettings, encode_listings, train_two_tower
from curio.models.yardsticks import ItemToItem, TitleMatch, YardstickSettings
from curio.recommend import (
    Batch,
    Candidates,
    Catalogue,
    HistoryLookup,
    ServingSettings,
    features,
    full_rank,
    gather,
    interest_of,
    lay_out,
    rank_candidates,
    similar_threshold,
    spread_out,
    visitor_vectors,
)  # fmt: skip

YARDSTICKS = ("item_to_item", "title")  # only scored, never served
METHODS = {
    "popular": "Most popular",
    "popular_in_category": "Most popular in the shopper's categories",
    "group": "Collaborative filtering",
    "item_to_item": "Item-to-item collaborative filtering",
    "title": "Title matching, no training",
    "match": "Two-tower",
    "ranked": "Two-tower + ranker",
    "varied": "Two-tower + ranker + variety rule",
    "served": "Two-tower + ranker + variety rule + shared page",
}


@dataclass(frozen=True)
class Dates:
    name: str
    start: str
    towers_end: str
    ranker_end: str
    scored_end: str


TUNING = Dates("tuning", "2023-05-01", "2023-05-19", "2023-05-24", "2023-05-27")
FINAL = Dates("final", "2023-05-01", "2023-05-22", "2023-05-27", "2023-05-31")


@dataclass(frozen=True)
class Settings:
    snapshot: SnapshotSettings = field(default_factory=SnapshotSettings)
    collaborative: CollaborativeSettings = field(default_factory=CollaborativeSettings)
    two_tower: TwoTowerSettings = field(default_factory=TwoTowerSettings)
    ranker: RankerSettings = field(default_factory=RankerSettings)
    serving: ServingSettings = field(default_factory=ServingSettings)
    yardsticks: YardstickSettings = field(default_factory=YardstickSettings)
    max_per_shopper: int = 10  # questions per shopper when training the ranker and scoring
    ranker_examples: int = 60_000


# The made-up shop is tiny: fewer listings, only a few dozen product groups, seconds to train.
SAMPLE_SETTINGS = Settings(
    snapshot=SnapshotSettings(active_days=7, min_shoppers=2),
    two_tower=TwoTowerSettings(
        dim=64, title_dim=32, hidden=64, batch_size=256, extra_negatives=512, epochs=6
    ),
    ranker=RankerSettings(hidden=32, batch_size=64),
    serving=ServingSettings(max_per_group=6, max_per_brand=12),
)


@dataclass
class World:
    """The data shared by every run."""

    warehouse: Warehouse
    events: Events
    listings: Listings

    @classmethod
    def load(cls, warehouse: Warehouse) -> World:
        return cls(warehouse, warehouse.events(), warehouse.listings())

    def known_items(self, before: int) -> np.ndarray:
        return np.unique(self.events.item[self.events.at < before])


def limit_per_shopper(ex: Examples, limit: int, seed: int = 11) -> Examples:
    """Keep a random few questions per shopper, so heavy users don't take over."""
    rng = np.random.default_rng(seed)
    order = np.lexsort((rng.random(len(ex)), ex.shopper))
    shopper = ex.shopper[order]
    place = np.arange(len(order)) - np.searchsorted(shopper, shopper, side="left")
    return ex.take(np.sort(order[place < limit]))


def strong_questions(
    world: World, start: int, end: int, items: np.ndarray, settings: Settings
) -> Examples:
    allowed = np.zeros(len(world.listings), bool)
    allowed[items] = True
    e = world.events
    found = build_examples(
        e.shopper, e.item, e.at, e.strength, start, end, allowed=allowed, strong_only=True
    )
    return limit_per_shopper(found, settings.max_per_shopper)


def reach(world: World, start: int, end: int, items: np.ndarray) -> dict[str, float]:
    """How much of what shoppers liked in these days a frozen catalogue could have suggested."""
    e = world.events
    keep = e.at < end
    is_first, best = first_meetings(e.shopper[keep], e.item[keep], e.strength[keep])
    liked = e.item[keep][is_first & (best >= 2) & (e.at[keep] >= start)]
    return {
        "liked": len(liked),
        "liked_in_catalogue": float(np.isin(liked, items).mean()) if len(liked) else 0.0,
        "liked_unknown_before": (
            float((world.listings.first_seen[liked] >= start).mean()) if len(liked) else 0.0
        ),
    }


def make_yardsticks(
    world: World, snapshot: Snapshot, settings: Settings, device: torch.device
) -> dict[str, TitleMatch | ItemToItem]:
    s = settings.yardsticks
    return {
        "item_to_item": ItemToItem(
            world.events,
            world.listings,
            snapshot.items,
            snapshot.cutoff,
            s.item_to_item_decay,
            device,
        ),
        "title": TitleMatch(world.listings, snapshot.items, s.title_decay, device),
    }


def make_catalogue(
    world: World, snapshot: Snapshot, tower: TwoTower, related: RelatedGroups,
    settings: Settings, device: torch.device,
) -> Catalogue:  # fmt: skip
    vectors = encode_listings(tower, world.listings, snapshot.items, device)
    return Catalogue(snapshot, world.listings, vectors, related, settings.collaborative, device)


def make_lookup(
    world: World, catalogue: Catalogue, tower: TwoTower, ex: Examples, device: torch.device
) -> HistoryLookup:
    rows = np.unique(ex.items[ex.items >= 0])
    return HistoryLookup(
        world.listings, catalogue, rows, encode_listings(tower, world.listings, rows, device)
    )


def _cooler(device: torch.device) -> Callable[[], None]:
    return Cooler() if device.type == "cuda" else lambda: None


def _chunks(n: int, size: int) -> list[np.ndarray]:
    return [np.arange(i, min(i + size, n)) for i in range(0, n, size)]


def ranker_batches(
    catalogue: Catalogue, lookup: HistoryLookup, tower: TwoTower, ex: Examples, settings: Settings
) -> tuple[list[tuple[Tensor, Tensor, Tensor, Tensor]], float]:
    """Feature batches for the questions whose right answer was among the candidates."""
    batches, found_total = [], 0
    target_place = lookup.place[ex.target]
    cool = _cooler(catalogue.device)
    for index in _chunks(len(ex), settings.ranker.batch_size):
        cool()
        batch = lookup.batch(ex.take(index))
        candidates, _ = gather(
            catalogue, batch, visitor_vectors(tower.visitor, batch), settings.serving
        )
        goal = torch.from_numpy(target_place[index]).to(catalogue.device)
        is_goal = candidates.place == goal[:, None]
        found = is_goal.any(1)
        found_total += int(found.sum())
        if found.any():
            kept = Candidates(
                candidates.place[found], candidates.match[found], candidates.group[found]
            )
            part = _pick(batch, found)
            batches.append(
                (
                    features(catalogue, part, kept).cpu(),
                    kept.mask.cpu(),
                    is_goal[found].float().argmax(1).cpu(),
                    torch.ones(int(found.sum())),
                )
            )
    return batches, found_total / max(len(ex), 1)


def _pick(batch: Batch, rows: Tensor) -> Batch:
    return Batch(**{name: value[rows] for name, value in vars(batch).items()})


@dataclass
class Scores:
    """Where each method placed the right answer, one entry per question."""

    shopper: np.ndarray
    seen: np.ndarray
    since: np.ndarray  # seconds since the newest thing in the history
    ranks: dict[str, np.ndarray]
    lists: dict[str, np.ndarray]
    candidate_rank: np.ndarray
    catalogue_size: int
    # How many of the newest interests got a place on the first page, for each rule. Not a number
    # where the shopper had only one.
    interests_shown: dict[str, np.ndarray]

    def metric(self, method: str, name: str, rows: np.ndarray | None = None) -> np.ndarray:
        kind, k = name.split("@")
        rank = self.ranks[method] if rows is None else self.ranks[method][rows]
        return {"recall": recall_at, "ndcg": ndcg_at}[kind](rank, int(k))

    def estimate(self, method: str, name: str, rows: np.ndarray | None = None) -> Estimate:
        shopper = self.shopper if rows is None else self.shopper[rows]
        return bootstrap_mean(per_shopper(self.metric(method, name, rows), shopper)[1])

    def gain(self, method: str, base: str, name: str) -> Estimate:
        return compare(self.metric(method, name), self.metric(base, name), self.shopper)

    def coverage(self, method: str) -> float:
        return coverage(self.lists[method], self.catalogue_size)


def swap_histories(ex: Examples, seed: int = 4) -> Examples:
    """The same questions, each with the history from a different question."""
    other = np.random.default_rng(seed).permutation(len(ex))
    return replace(
        ex, seen=ex.seen[other], items=ex.items[other], strengths=ex.strengths[other],
        ages=ex.ages[other], met_from=ex.met_from[other], met_to=ex.met_to[other],
    )  # fmt: skip


@torch.no_grad()
def score(
    catalogue: Catalogue, lookup: HistoryLookup, tower: TwoTower, ranker: Ranker | None,
    ex: Examples, settings: Settings, yardsticks: dict[str, TitleMatch | ItemToItem],
    batch_size: int = 256,
) -> Scores:  # fmt: skip
    ranks: dict[str, list[np.ndarray]] = {m: [] for m in METHODS}
    lists: dict[str, list[np.ndarray]] = {m: [] for m in METHODS}
    candidate_rank = []
    group, brand = catalogue.group.cpu().numpy(), catalogue.brand.cpu().numpy()
    threshold = similar_threshold(catalogue.vectors.cpu().numpy())
    interests_shown: dict[str, list[float]] = {"varied": [], "served": []}
    length = settings.serving.list_length
    target_place = lookup.place[ex.target]
    cool = _cooler(catalogue.device)
    for index in _chunks(len(ex), batch_size):
        cool()
        part = ex.take(index)
        batch = lookup.batch(part)
        goal = torch.from_numpy(target_place[index]).to(catalogue.device)
        candidates, by_source = gather(
            catalogue, batch, visitor_vectors(tower.visitor, batch), settings.serving
        )
        by_source["popular"] = catalogue.popular_scores(len(index))
        by_source |= {name: method.scores(part) for name, method in yardsticks.items()}
        floors = {
            "popular": None, "popular_in_category": 0.0, "group": 0.0, "match": None,
            **dict.fromkeys(yardsticks, 0.0),
        }  # fmt: skip
        for method, floor in floors.items():
            hidden = catalogue.hide_seen(by_source[method], batch)
            ranks[method].append(full_rank(hidden, goal, floor))
            top = torch.topk(hidden, min(length, hidden.shape[1]), dim=1)
            shown = torch.where(top.values > (-1e30 if floor is None else floor), top.indices, -1)
            lists[method].append(shown.cpu().numpy())

        order, _ = rank_candidates(ranker, catalogue, batch, candidates)
        order_np, goal_np = order.cpu().numpy(), target_place[index]
        ranks["ranked"].append(_place_in(order_np, goal_np))
        lists["ranked"].append(order_np[:, :length])
        interest = interest_of(catalogue, batch, order, threshold)
        found = {m: np.full((len(index), length), -1, np.int64) for m in ("varied", "served")}
        for row in range(len(index)):
            real = order_np[row] >= 0
            places, of = order_np[row][real], interest[row][real]
            varied = spread_out(places, group, brand, settings.serving)
            served = lay_out(places, of, int(part.seen[row]), group, brand, settings.serving)
            by_place = dict(zip(places.tolist(), of.tolist(), strict=True))
            for method, listed in (("varied", varied), ("served", served)):
                found[method][row, : len(listed)] = listed
                interests_shown[method].append(
                    _interests_on_page([by_place[p] for p in listed], of, settings.serving)
                )
        for method, filled in found.items():
            ranks[method].append(_place_in(filled, goal_np))
            lists[method].append(filled)
        candidate_rank.append(_place_in(candidates.place.cpu().numpy(), goal_np))
    return Scores(
        shopper=ex.shopper,
        seen=ex.seen,
        since=ex.ages[:, 0],
        ranks={m: np.concatenate(r) for m, r in ranks.items()},
        lists={m: np.concatenate(r) for m, r in lists.items()},
        candidate_rank=np.concatenate(candidate_rank),
        catalogue_size=len(catalogue),
        interests_shown={m: np.array(shares) for m, shares in interests_shown.items()},
    )


def _interests_on_page(shown: list[int], among: np.ndarray, serving: ServingSettings) -> float:
    """Share of the newest interests with a listing on the first page, out of those that could."""
    possible = {int(i) for i in np.unique(among) if i < serving.shared_interests}
    if len(possible) < 2:
        return float("nan")
    return len(possible & set(shown[: serving.page_length])) / len(possible)


@dataclass
class NewScores:
    """Places of the right answers among listings that were all new."""

    shopper: np.ndarray
    ranks: dict[str, np.ndarray]
    catalogue_size: int

    def recall(self, method: str, k: int = 10) -> Estimate:
        return bootstrap_mean(per_shopper(recall_at(self.ranks[method], k), self.shopper)[1])

    def chance(self, k: int = 10) -> float:
        """What guessing would score."""
        return min(1.0, k / self.catalogue_size)


def _place_in(lists: np.ndarray, target: np.ndarray) -> np.ndarray:
    hit = lists == target[:, None]
    return np.where(hit.any(1), hit.argmax(1) + 1, NOT_FOUND)


@dataclass
class RunResult:
    dates: Dates
    settings: Settings
    tower: TwoTower
    ranker: Ranker
    catalogue: Catalogue
    related: RelatedGroups
    snapshot: Snapshot
    lookup: HistoryLookup
    questions: Examples
    scores: Scores
    new_scores: NewScores | None
    facts: dict[str, float]


def train_tower(
    world: World, dates: Dates, settings: Settings, device: torch.device, log=print
) -> TwoTower:
    e, end = world.events, seconds(dates.towers_end)
    examples = build_examples(e.shopper, e.item, e.at, e.strength, seconds(dates.start), end)
    log(f"  {len(examples):,} first meetings to learn from")

    def on_epoch(epoch: int, _model: TwoTower, facts: dict[str, float]) -> None:
        log(f"  towers, pass {epoch + 1}: loss {facts['loss']:.4f}, {facts['seconds']:.0f}s")

    return train_two_tower(
        examples, world.listings, world.known_items(end), settings.two_tower, device, on_epoch,
        between_steps=Cooler() if device.type == "cuda" else None,
    )  # fmt: skip


def run(
    world: World,
    dates: Dates,
    settings: Settings,
    device: torch.device,
    tower: TwoTower | None = None,
    log=print,
    checks: bool = True,
) -> RunResult:
    started = time.time()
    log(f"{dates.name} run")
    tower = tower or train_tower(world, dates, settings, device, log)
    towers_end, ranker_end = seconds(dates.towers_end), seconds(dates.ranker_end)

    # The ranker learns from days the towers have not seen, as it will when serving.
    snapshot = world.warehouse.snapshot(dates.towers_end, settings.snapshot)
    related = fit_related_groups(world.events, world.listings, towers_end, settings.collaborative)
    catalogue = make_catalogue(world, snapshot, tower, related, settings, device)
    questions = strong_questions(world, towers_end, ranker_end, snapshot.items, settings)
    questions = questions.take(np.flatnonzero(questions.seen > 0))
    if len(questions) > settings.ranker_examples:
        pick = np.random.default_rng(3).choice(len(questions), settings.ranker_examples, False)
        questions = questions.take(np.sort(pick))
    lookup = make_lookup(world, catalogue, tower, questions, device)
    batches, found = ranker_batches(catalogue, lookup, tower, questions, settings)
    log(f"  ranker: {len(questions):,} questions, {found:.1%} have the answer among candidates")
    ranker = train_ranker(batches, settings.ranker, device)
    del batches, catalogue, lookup

    snapshot = world.warehouse.snapshot(dates.ranker_end, settings.snapshot)
    related = fit_related_groups(world.events, world.listings, ranker_end, settings.collaborative)
    catalogue = make_catalogue(world, snapshot, tower, related, settings, device)
    scored_end = seconds(dates.scored_end)
    questions = strong_questions(world, ranker_end, scored_end, snapshot.items, settings)
    with_history = questions.take(np.flatnonzero(questions.seen > 0))
    lookup = make_lookup(world, catalogue, tower, with_history, device)
    yardsticks = make_yardsticks(world, snapshot, settings, device)
    scores = score(catalogue, lookup, tower, ranker, with_history, settings, yardsticks)
    found = (scores.candidate_rank != NOT_FOUND).astype(np.float64)
    facts = {
        "catalogue": len(snapshot.items),
        "questions": len(with_history),
        "shoppers": len(np.unique(with_history.shopper)),
        "without_history": float((questions.seen == 0).mean()),
        "candidates_found": float(per_shopper(found, with_history.shopper)[1].mean()),
        "chance": 10 / len(snapshot.items),
        **{
            f"interests_shown_{rule}": float(np.nanmean(shares))
            for rule, shares in scores.interests_shown.items()
        },
        **reach(world, ranker_end, scored_end, snapshot.items),
    }
    new_scores = None
    if checks:
        # With somebody else's history, a method can only do as well as what is true for everybody,
        # such as popularity. More than that would mean the catalogue itself gives the answer away.
        # Leaks through the history can't show up here: test_history.py checks those.
        swapped = swap_histories(with_history)
        swapped_lookup = make_lookup(world, catalogue, tower, swapped, device)
        control = score(catalogue, swapped_lookup, tower, ranker, swapped, settings, yardsticks)
        for method in ("popular", "match", "ranked", "served"):
            facts[f"swapped_{method}"] = control.estimate(method, "recall@10").value
        new_scores = score_new_listings(world, dates, settings, tower, related, device)
    facts["minutes"] = (time.time() - started) / 60
    log(f"  scored {len(with_history):,} questions, {facts['minutes']:.1f} min in all")
    return RunResult(
        dates, settings, tower, ranker, catalogue, related, snapshot, lookup, with_history, scores,
        new_scores, facts,
    )  # fmt: skip


def score_new_listings(
    world: World, dates: Dates, settings: Settings, tower: TwoTower, related: RelatedGroups,
    device: torch.device, limit: int = 200_000, question_limit: int = 20_000,
) -> NewScores | None:  # fmt: skip
    """The same question for listings with no activity in our data before the scored days.

    Some are truly new, others just had no visitors in our slice of the data. No candidate here has
    any activity. Mixing them with known listings would be unfair in our
    favour: a listing with no past activity can only be in the data because it gets some later.
    """
    start, end = seconds(dates.ranker_end), seconds(dates.scored_end)
    ls = world.listings
    rows = np.flatnonzero((ls.first_seen >= start) & (ls.first_seen < end)).astype(np.int32)
    if len(rows) > limit:
        rows = np.sort(np.random.default_rng(5).choice(rows, limit, replace=False))
    if len(rows) == 0:
        return None
    snapshot = Snapshot(start, rows, np.zeros(len(rows), np.float32))
    questions = strong_questions(world, start, end, rows, settings)
    questions = questions.take(np.flatnonzero(questions.seen > 0))
    if len(questions) == 0:
        return None
    if len(questions) > question_limit:
        pick = np.random.default_rng(6).choice(len(questions), question_limit, replace=False)
        questions = questions.take(np.sort(pick))
    catalogue = make_catalogue(world, snapshot, tower, related, settings, device)
    lookup = make_lookup(world, catalogue, tower, questions, device)
    titles = TitleMatch(ls, rows, settings.yardsticks.title_decay, device)
    ranks: dict[str, list[np.ndarray]] = {"group": [], "title": [], "match": []}
    cool = _cooler(device)
    for index in _chunks(len(questions), 256):
        cool()
        part = questions.take(index)
        batch = lookup.batch(part)
        goal = torch.from_numpy(lookup.place[questions.target[index]]).to(device)
        by_group = catalogue.hide_seen(catalogue.group_match_scores(batch)[1], batch)
        ranks["group"].append(full_rank(by_group, goal, 0.0))
        by_title = catalogue.hide_seen(titles.scores(part), batch)
        ranks["title"].append(full_rank(by_title, goal, 0.0))
        by_match = catalogue.match_scores(visitor_vectors(tower.visitor, batch))
        ranks["match"].append(full_rank(catalogue.hide_seen(by_match, batch), goal))
    return NewScores(
        questions.shopper, {m: np.concatenate(r) for m, r in ranks.items()}, len(catalogue)
    )
