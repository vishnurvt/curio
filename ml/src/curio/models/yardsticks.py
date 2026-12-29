"""Simple methods to compare against. They are only scored, never served.

A trained model should beat the obvious alternatives, not only popularity:

* matching the words in titles, with no training at all
* classic item-to-item collaborative filtering: people who opened this also opened that
"""

from __future__ import annotations

from dataclasses import dataclass

import numpy as np
import torch
from scipy import sparse
from torch import Tensor

from curio.dataset import TITLE_BUCKETS, Events, Listings
from curio.history import Examples
from curio.models.collaborative import history_weights


@dataclass(frozen=True)
class YardstickSettings:
    """The best values found on the tuning days, so that the comparison is a fair one."""

    title_decay: float = 0.5
    item_to_item_decay: float = 0.85


def _unit_rows(matrix: sparse.csr_matrix) -> sparse.csr_matrix:
    norms = np.sqrt(np.asarray(matrix.multiply(matrix).sum(axis=1)).ravel())
    return (sparse.diags(1.0 / np.maximum(norms, 1e-9)) @ matrix).tocsr().astype(np.float32)


def _history_matrix(ex: Examples, decay: float, listings: int) -> sparse.csr_matrix:
    """One row per question: how much each listing in the history counts."""
    weights = history_weights(ex.strengths, decay)
    row, slot = np.nonzero(ex.items >= 0)
    return sparse.csr_matrix(
        (weights[row, slot].astype(np.float32), (row, ex.items[row, slot])),
        shape=(len(ex), listings),
    )


class TitleMatch:
    """Ranks listings by how well their title matches the titles in the history (TF-IDF, cosine).

    It reads the same words and word pairs as the two-tower model.
    """

    def __init__(
        self, listings: Listings, items: np.ndarray, decay: float, device: torch.device
    ) -> None:
        self.decay, self.listings, self.device = decay, listings, device
        counts = self._counts(items)
        found_in = np.asarray((counts > 0).sum(axis=0)).ravel()
        self.rarity = np.log((1 + len(items)) / (1 + found_in)).astype(np.float32)
        titles = _unit_rows(counts @ sparse.diags(self.rarity))
        self.titles = torch.sparse_csr_tensor(
            torch.from_numpy(titles.indptr.astype(np.int64)),
            torch.from_numpy(titles.indices.astype(np.int64)),
            torch.from_numpy(titles.data),
            size=titles.shape,
        ).to(device)

    def _counts(self, items: np.ndarray) -> sparse.csr_matrix:
        tokens = self.listings.title_tokens[items]
        row, column = np.nonzero(tokens)
        found = sparse.csr_matrix(
            (np.ones(len(row), np.float32), (row, tokens[row, column])),
            shape=(len(items), TITLE_BUCKETS),
        )
        found.sum_duplicates()
        found.data[:] = 1.0  # a word said twice is not twice as telling
        return found

    def scores(self, ex: Examples) -> Tensor:
        items = np.unique(ex.items[ex.items >= 0])
        words = _unit_rows(self._counts(items) @ sparse.diags(self.rarity))
        history = _history_matrix(ex, self.decay, len(self.listings))[:, items]
        wanted = (history @ words).tocsc()
        # Only words that some history contains can add anything.
        used = np.flatnonzero(np.diff(wanted.indptr))
        dense = torch.zeros(TITLE_BUCKETS, len(ex), device=self.device)
        dense[torch.from_numpy(used).to(self.device)] = torch.from_numpy(
            wanted[:, used].toarray().T.astype(np.float32)
        ).to(self.device)
        return (self.titles @ dense).T


class ItemToItem:
    """Two listings are related when the same shoppers met both before the cutoff."""

    def __init__(
        self, events: Events, listings: Listings, items: np.ndarray, before: int, decay: float,
        device: torch.device,
    ) -> None:  # fmt: skip
        self.decay, self.listings, self.device = decay, len(listings), device
        known = events.at < before
        met = sparse.csr_matrix(
            (np.ones(int(known.sum()), np.float32), (events.shopper[known], events.item[known])),
            shape=(int(events.shopper.max()) + 1, len(listings)),
        )
        met.sum_duplicates()
        met.data[:] = 1.0
        breadth = np.asarray(met.sum(axis=1)).ravel()
        # Somebody who opens everything says little about which listings belong together.
        damped = sparse.diags(1.0 / np.sqrt(np.log2(2.0 + breadth))) @ met
        self.by_listing = _unit_rows(damped.T.tocsr())
        self.by_shopper = self.by_listing[items].T.tocsr()

    def scores(self, ex: Examples) -> Tensor:
        shoppers = _history_matrix(ex, self.decay, self.listings) @ self.by_listing
        return torch.from_numpy((shoppers @ self.by_shopper).toarray()).to(self.device)
