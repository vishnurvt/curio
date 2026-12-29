"""Turn a visitor's history into a ranked list, for many visitors at once.

This is the reference for what the Java engine does online. The offline scores, the ranker's
training data and the worked examples the engine checks itself against all come from this code, so
what gets tested is what gets served.

One difference remains. Offline histories include listings that are no longer in the catalogue, while
the engine only reads the ones its release knows, which are the only ones the shop shows.

1. Gather candidates from three sources: two-tower matches, related product groups, and popular
   listings in the categories the visitor has been looking at.
2. Drop anything the visitor has already met.
3. Score what is left with the ranker.
4. Limit repeats of one brand or product group near the top.
"""

from __future__ import annotations

from dataclasses import dataclass

import numpy as np
import torch
from torch import Tensor

from curio.dataset import Listings, Snapshot
from curio.history import Examples
from curio.metrics import NOT_FOUND
from curio.models.collaborative import CollaborativeSettings, RelatedGroups, history_weights
from curio.models.ranker import FEATURES, Ranker
from curio.models.two_tower import VisitorTower, log_ages

DAY = 86400


@dataclass(frozen=True)
class ServingSettings:
    match_candidates: int = 200
    group_candidates: int = 100
    popular_candidates: int = 50
    list_length: int = 48
    max_per_group: int = 3
    max_per_brand: int = 6  # at most half of a page of 12


@dataclass
class Batch:
    """Histories on the device. `vectors` are the listing vectors of each history slot."""

    vectors: Tensor  # [n, history, dim]
    strengths: Tensor  # [n, history]
    ages: Tensor  # [n, history]
    group: Tensor
    brand: Tensor
    category: Tensor
    subcategory: Tensor
    log_price: Tensor
    met: Tensor  # [n, any] catalogue positions of everything already met, -1 for the rest

    @property
    def used(self) -> Tensor:
        return self.strengths > 0


class Catalogue:
    """Everything needed to recommend from one snapshot, held on one device."""

    def __init__(
        self,
        snapshot: Snapshot,
        listings: Listings,
        vectors: np.ndarray,
        related: RelatedGroups,
        collaborative: CollaborativeSettings,
        device: torch.device,
    ) -> None:
        rows = snapshot.items
        self.device = device
        self.item_rows = rows
        self.vectors = torch.from_numpy(vectors).to(device)
        self.popularity = torch.log1p(torch.from_numpy(snapshot.popularity)).to(device)
        self.group = self._put(listings.group[rows])
        self.brand = self._put(listings.brand[rows])
        self.category = self._put(listings.category[rows])
        self.subcategory = self._put(listings.subcategory[rows])
        self.condition = self._put(listings.condition[rows])
        self.log_price = torch.from_numpy(listings.log_price[rows]).to(device)
        days = np.maximum(0, snapshot.cutoff - listings.first_seen[rows]) / DAY
        self.freshness = torch.log1p(torch.from_numpy(days.astype(np.float32))).to(device)
        self.collaborative = collaborative
        self.groups = listings.sizes["group"]
        self.categories = listings.sizes["category"]
        matrix = related.matrix().T.tocsr().astype(np.float32)
        self.related = torch.sparse_csr_tensor(
            torch.from_numpy(matrix.indptr.astype(np.int64)),
            torch.from_numpy(matrix.indices.astype(np.int64)),
            torch.from_numpy(matrix.data),
            size=matrix.shape,
        ).to(device)
        # Popular order: most popular first, then catalogue order.
        self.popular_order = torch.sort(self.popularity, descending=True, stable=True).indices

    def _put(self, values: np.ndarray) -> Tensor:
        return torch.from_numpy(values.astype(np.int64)).to(self.device)

    def __len__(self) -> int:
        return len(self.item_rows)

    def popular_scores(self, n: int) -> Tensor:
        """Popularity on its own, the same for everybody."""
        return self.popularity.expand(n, -1)

    def popular_in_category_scores(self, batch: Batch) -> Tensor:
        """Popularity, weighted by how much of the history is in the listing's category."""
        used = batch.used.float()
        share = torch.zeros(len(used), self.categories, device=self.device)
        share.scatter_add_(1, batch.category, used)
        share /= used.sum(1, keepdim=True).clamp(min=1)
        return share[:, self.category] * self.popularity

    def group_scores(self, batch: Batch) -> Tensor:
        """Collaborative filtering score for every product group."""
        weights = torch.from_numpy(
            history_weights(batch.strengths.cpu().numpy(), self.collaborative.recency_decay)
        ).to(self.device)
        weights = weights * (batch.group > 0)
        own = torch.zeros(len(weights), self.groups, device=self.device)
        own.scatter_add_(1, batch.group, weights)
        return own + (self.related @ own.T).T

    def group_match_scores(self, batch: Batch) -> tuple[Tensor, Tensor]:
        """(ordering score, plain score) for every listing."""
        plain = self.group_scores(batch)[:, self.group] * (self.group > 0)
        order = plain + self.collaborative.popularity_weight * self.popularity
        return torch.where(plain > 0, order, torch.zeros_like(order)), plain

    def match_scores(self, visitor: Tensor) -> Tensor:
        return visitor @ self.vectors.T

    def hide_seen(self, scores: Tensor, batch: Batch) -> Tensor:
        scores = scores.clone()
        row, slot = torch.nonzero(batch.met >= 0, as_tuple=True)
        scores[row, batch.met[row, slot]] = -torch.inf
        return scores


@torch.no_grad()
def visitor_vectors(tower: VisitorTower, batch: Batch) -> Tensor:
    return tower(batch.vectors, batch.strengths, log_ages(batch.ages))


def _top(scores: Tensor, k: int, floor: float) -> tuple[Tensor, Tensor]:
    """Best k positions; entries at or below the floor are marked -1.

    Popularity has many ties, and earlier positions must win them. topk picks among ties at random,
    so it fetches some spare entries. If those reach past the ties at place k, sorting just them
    gives the exact answer. The few rows where they don't are sorted in full.
    """
    n = scores.shape[1]
    k = min(k, n)
    fetched = min(4 * k, n)
    values, index = torch.topk(scores, fetched, dim=1)
    unsure = values[:, k - 1] == values[:, -1] if fetched < n else None
    index = index.sort(dim=1).values
    values, order = torch.sort(scores.gather(1, index), dim=1, descending=True, stable=True)
    values, index = values[:, :k], index.gather(1, order)[:, :k]
    if unsure is not None and unsure.any():
        whole = torch.sort(scores[unsure], dim=1, descending=True, stable=True)
        values[unsure], index[unsure] = whole.values[:, :k], whole.indices[:, :k]
    index = torch.where(values > floor, index, torch.full_like(index, -1))
    return values, index


@dataclass
class Candidates:
    place: Tensor  # [n, c] catalogue positions, -1 where empty
    match: Tensor  # two-tower scores
    group: Tensor  # collaborative scores

    @property
    def mask(self) -> Tensor:
        return self.place >= 0


@dataclass
class Sources:
    """What each source suggests, best first, -1 where empty. Also every listing's full scores."""

    by_match: Tensor
    by_group: Tensor
    by_popular: Tensor
    scores: dict[str, Tensor]


@torch.no_grad()
def ask_sources(
    catalogue: Catalogue, batch: Batch, visitor: Tensor | None, settings: ServingSettings
) -> Sources:
    """Ask all three sources. Without a visitor vector, the two-tower source stays empty."""
    order, plain = catalogue.group_match_scores(batch)
    popular = catalogue.popular_in_category_scores(batch)
    scores = {"group": order, "group_plain": plain, "popular_in_category": popular}
    if visitor is None:
        by_match = torch.full((len(order), 0), -1, device=catalogue.device)
    else:
        scores["match"] = catalogue.match_scores(visitor)
        hidden = catalogue.hide_seen(scores["match"], batch)
        by_match = _top(hidden, settings.match_candidates, -torch.inf)[1]
    return Sources(
        by_match=by_match,
        by_group=_top(catalogue.hide_seen(order, batch), settings.group_candidates, 0.0)[1],
        by_popular=_top(catalogue.hide_seen(popular, batch), settings.popular_candidates, 0.0)[1],
        scores=scores,
    )


@torch.no_grad()
def gather(
    catalogue: Catalogue, batch: Batch, visitor: Tensor, settings: ServingSettings
) -> tuple[Candidates, dict[str, Tensor]]:
    """Candidates from all three sources with repeats removed, plus each source's full scores."""
    found = ask_sources(catalogue, batch, visitor, settings)
    place = torch.cat([found.by_match, found.by_group, found.by_popular], dim=1)

    # Keep the first copy of each listing.
    ordered, where = torch.sort(place, dim=1, stable=True)
    repeat = torch.zeros_like(ordered, dtype=torch.bool)
    repeat[:, 1:] = ordered[:, 1:] == ordered[:, :-1]
    repeated = torch.zeros_like(repeat).scatter_(1, where, repeat)
    place = place.masked_fill(repeated, -1)

    safe = place.clamp(min=0)
    match, plain = found.scores["match"], found.scores["group_plain"]
    return Candidates(place, match.gather(1, safe), plain.gather(1, safe)), found.scores


@torch.no_grad()
def features(catalogue: Catalogue, batch: Batch, candidates: Candidates) -> Tensor:
    """The ranker's inputs, in the order given by FEATURES."""
    place = candidates.place.clamp(min=0)
    used = batch.used.float()
    count = used.sum(1, keepdim=True).clamp(min=1)

    alike = catalogue.vectors[place] @ batch.vectors.transpose(1, 2)  # [n, c, history]
    alike_or_low = alike.masked_fill(~batch.used[:, None, :], -1.0)
    keen = (batch.strengths >= 2).float()
    keen_count = keen.sum(1, keepdim=True)
    keen_mean = (alike * keen[:, None, :]).sum(2) / keen_count.clamp(min=1)

    usual = (batch.log_price * used).sum(1, keepdim=True) / count
    difference = catalogue.log_price[place] - usual

    def share(own: Tensor, theirs: Tensor) -> Tensor:
        same = (own[place][:, :, None] == theirs[:, None, :]) & (own[place][:, :, None] > 0)
        return (same * used[:, None, :]).sum(2) / count

    columns = {
        "visitor_match": candidates.match,
        "group_match": torch.log1p(candidates.group),
        "popularity": catalogue.popularity[place],
        "closest_recent": alike_or_low.max(2).values,
        "newest_recent": alike[:, :, 0],
        "keen_recent": keen_mean,
        "price_gap": difference.abs(),
        "price_above": difference.clamp(min=0),
        "same_brand": share(catalogue.brand, batch.brand),
        "same_group": share(catalogue.group, batch.group),
        "same_category": share(catalogue.category, batch.category),
        "same_subcategory": share(catalogue.subcategory, batch.subcategory),
        "history_size": torch.log1p(used.sum(1, keepdim=True)).expand(-1, place.shape[1]),
        "condition": catalogue.condition[place].float(),
        "freshness": catalogue.freshness[place],
    }
    return torch.stack([columns[name] for name in FEATURES], dim=2)


def spread_out(
    order: np.ndarray, group: np.ndarray, brand: np.ndarray, settings: ServingSettings
) -> list[int]:
    """Walk down a ranked list, skipping listings whose brand or group is already well shown.

    Skipped listings fill the end if there is not enough variety. Listings without a brand (0) are
    never limited: "no brand" in one category is not a product group, just things nobody labelled.
    """
    chosen: list[int] = []
    skipped: list[int] = []
    groups: dict[int, int] = {}
    brands: dict[int, int] = {}
    for place in order.tolist():
        if len(chosen) == settings.list_length:
            break
        g, b = int(group[place]), int(brand[place])
        if b > 0 and (
            groups.get(g, 0) >= settings.max_per_group or brands.get(b, 0) >= settings.max_per_brand
        ):
            skipped.append(place)
            continue
        groups[g] = groups.get(g, 0) + 1
        brands[b] = brands.get(b, 0) + 1
        chosen.append(place)
    return chosen + skipped[: settings.list_length - len(chosen)]


class HistoryLookup:
    """Looks up vectors and attributes for history items, which may no longer be in the catalogue."""

    def __init__(
        self,
        listings: Listings,
        catalogue: Catalogue,
        history_rows: np.ndarray,
        history_vectors: np.ndarray,
    ) -> None:
        """`history_rows` are the item rows that can appear in a history, ascending."""
        self.listings = listings
        self.catalogue = catalogue
        self.rows = history_rows
        self.vectors = torch.from_numpy(history_vectors).to(catalogue.device)
        self.place = np.full(len(listings), -1, np.int64)
        self.place[catalogue.item_rows] = np.arange(len(catalogue))

    def batch(self, ex: Examples) -> Batch:
        device = self.catalogue.device
        used = ex.items >= 0
        safe = np.where(used, ex.items, 0)

        def attribute(values: np.ndarray) -> Tensor:
            return torch.from_numpy(np.where(used, values[safe], 0)).to(device)

        where = np.searchsorted(self.rows, safe)
        where = np.minimum(where, len(self.rows) - 1)
        known = used & (self.rows[where] == safe)
        if not np.array_equal(known, used):
            raise ValueError("a history item has no vector")
        vectors = self.vectors[torch.from_numpy(where).to(device)]
        vectors = vectors * torch.from_numpy(used).to(device).unsqueeze(-1)
        ls, met = self.listings, ex.already_met()
        return Batch(
            vectors=vectors,
            strengths=torch.from_numpy(ex.strengths.astype(np.int64)).to(device),
            ages=torch.from_numpy(ex.ages).to(device),
            group=attribute(ls.group).long(),
            brand=attribute(ls.brand).long(),
            category=attribute(ls.category).long(),
            subcategory=attribute(ls.subcategory).long(),
            log_price=attribute(ls.log_price).float(),
            met=torch.from_numpy(np.where(met >= 0, self.place[np.maximum(met, 0)], -1)).to(device),
        )


@torch.no_grad()
def full_rank(scores: Tensor, target: Tensor, floor: float | None = None) -> np.ndarray:
    """Place of the target when the whole catalogue is sorted by score. Ties go to the earlier
    catalogue position, exactly as when serving. A target at or below the floor is not found."""
    own = scores.gather(1, target[:, None])
    above = (scores > own).sum(1)
    tied_before = (
        (scores == own) & (torch.arange(scores.shape[1], device=scores.device) < target[:, None])
    ).sum(1)
    rank = (1 + above + tied_before).cpu().numpy().astype(np.int64)
    if floor is not None:
        rank[(own[:, 0] <= floor).cpu().numpy()] = NOT_FOUND
    return rank


@torch.no_grad()
def rank_candidates(
    ranker: Ranker | None, catalogue: Catalogue, batch: Batch, candidates: Candidates
) -> tuple[Tensor, Tensor]:
    """Candidate positions sorted best first, with their scores. Empty places sort last."""
    scores = candidates.match if ranker is None else ranker(features(catalogue, batch, candidates))
    scores = scores.masked_fill(~candidates.mask, -torch.inf)
    # Sort by catalogue position first, so that equal scores keep a fixed order.
    place = candidates.place
    by_place = torch.argsort(place, dim=1, stable=True)
    ordered = scores.gather(1, by_place)
    by_score = torch.argsort(ordered, dim=1, descending=True, stable=True)
    final = by_place.gather(1, by_score)
    return place.gather(1, final), scores.gather(1, final)
