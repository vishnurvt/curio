"""Collaborative filtering on product groups.

Two groups are related when the same shoppers show interest in both. Groups are used because most
single listings are met by only one or two shoppers, which is too little to compare.
"""

from __future__ import annotations

from dataclasses import dataclass

import numpy as np
from scipy import sparse

from curio.dataset import Events, Listings

# How much each action says about interest: view, like, cart, offer, purchase started, purchase.
ACTION_WEIGHT = np.array([0.0, 1.0, 3.0, 4.0, 5.0, 5.0, 5.0], np.float32)


@dataclass(frozen=True)
class CollaborativeSettings:
    neighbours: int = 50
    shrink: float = 10.0  # damps groups that only a few shoppers share
    max_groups_per_shopper: int = 100
    recency_decay: float = 0.5  # each older history entry counts half as much as the one after it
    popularity_weight: float = 0.02  # orders listings inside a group


@dataclass
class RelatedGroups:
    """For each group, its related groups and how related they are. Stored row by row."""

    pointer: np.ndarray  # int64 [groups + 1]
    index: np.ndarray  # int32 [entries]
    score: np.ndarray  # float32 [entries]

    def matrix(self) -> sparse.csr_matrix:
        n = len(self.pointer) - 1
        return sparse.csr_matrix((self.score, self.index, self.pointer), shape=(n, n))


def fit_related_groups(
    events: Events, listings: Listings, before: int, settings: CollaborativeSettings
) -> RelatedGroups:
    known = events.at < before
    group = listings.group[events.item]
    known &= group > 0
    shopper, group = events.shopper[known], group[known]
    weight, at = ACTION_WEIGHT[events.strength[known]], events.at[known]
    groups = listings.sizes["group"]

    # One row per shopper and group, keeping the strongest action and the latest time.
    key = shopper.astype(np.int64) * groups + group
    order = np.argsort(key, kind="stable")
    key = key[order]
    starts = np.flatnonzero(np.r_[True, key[1:] != key[:-1]]) if len(key) else np.zeros(0, int)
    if len(starts) == 0:
        return RelatedGroups(
            np.zeros(groups + 1, np.int64), np.zeros(0, np.int32), np.zeros(0, np.float32)
        )
    pair_weight = np.maximum.reduceat(weight[order], starts)
    pair_last = np.maximum.reduceat(at[order], starts)
    pair_shopper = (key[starts] // groups).astype(np.int64)
    pair_group = (key[starts] % groups).astype(np.int64)

    # Very busy shoppers relate everything to everything, so keep only their newest groups.
    newest = np.lexsort((-pair_last, pair_shopper))
    position = np.arange(len(newest)) - np.searchsorted(
        pair_shopper[newest], pair_shopper[newest], side="left"
    )
    kept = newest[position < settings.max_groups_per_shopper]
    pair_shopper, pair_group, pair_weight = (
        pair_shopper[kept],
        pair_group[kept],
        pair_weight[kept],
    )
    shoppers = int(pair_shopper.max()) + 1
    breadth = np.bincount(pair_shopper, minlength=shoppers)
    value = np.log1p(pair_weight) / np.sqrt(np.log2(1.0 + breadth[pair_shopper]))
    matrix = sparse.csr_matrix(
        (value.astype(np.float32), (pair_shopper, pair_group)), shape=(shoppers, groups)
    )
    norms = np.sqrt(np.asarray(matrix.multiply(matrix).sum(axis=0)).ravel())
    present = matrix.copy()
    present.data[:] = 1.0

    pointer = np.zeros(groups + 1, np.int64)
    index_parts: list[np.ndarray] = []
    score_parts: list[np.ndarray] = []
    by_group, present_by_group = matrix.T.tocsr(), present.T.tocsr()
    block = 2048
    for first in range(0, groups, block):
        last = min(first + block, groups)
        together = (by_group[first:last] @ matrix).tocsr()
        shared = (present_by_group[first:last] @ present).tocsr()
        together.sort_indices()
        shared.sort_indices()
        for row in range(last - first):
            a, b = together.indptr[row], together.indptr[row + 1]
            source = first + row
            columns, dots = together.indices[a:b], together.data[a:b]
            count = shared.data[shared.indptr[row] : shared.indptr[row + 1]]
            real = columns != source
            columns, dots, count = columns[real], dots[real], count[real]
            if len(columns):
                similarity = dots / (norms[source] * norms[columns] + 1e-9)
                similarity *= count / (count + settings.shrink)
                best = np.lexsort((columns, -similarity))[: settings.neighbours]
                index_parts.append(columns[best].astype(np.int32))
                score_parts.append(similarity[best].astype(np.float32))
                pointer[source + 1] = len(best)
    np.cumsum(pointer, out=pointer)
    return RelatedGroups(
        pointer,
        np.concatenate(index_parts) if index_parts else np.zeros(0, np.int32),
        np.concatenate(score_parts) if score_parts else np.zeros(0, np.float32),
    )


def history_weights(strengths: np.ndarray, decay: float) -> np.ndarray:
    """Weight of each history slot: stronger and newer actions count more. Empty slots are 0."""
    places = np.arange(strengths.shape[-1], dtype=np.float32)
    return np.log1p(ACTION_WEIGHT[strengths]) * np.power(np.float32(decay), places)
