"""Scores for ranked lists, averaged per shopper so heavy users don't dominate."""

from __future__ import annotations

from dataclasses import dataclass

import numpy as np

NOT_FOUND = np.iinfo(np.int32).max


def recall_at(rank: np.ndarray, k: int) -> np.ndarray:
    """1 when the listing is in the first k places. Ranks start at 1."""
    return (rank <= k).astype(np.float64)


def ndcg_at(rank: np.ndarray, k: int) -> np.ndarray:
    """1 for first place, falling off gently further down, 0 below place k."""
    rank = rank.astype(np.float64)
    return np.where(rank <= k, 1.0 / np.log2(rank + 1.0), 0.0)


def per_shopper(values: np.ndarray, shopper: np.ndarray) -> tuple[np.ndarray, np.ndarray]:
    """Average within each shopper. Returns (shopper ids, averages)."""
    ids, where = np.unique(shopper, return_inverse=True)
    return ids, np.bincount(where, weights=values) / np.bincount(where)


@dataclass(frozen=True)
class Estimate:
    value: float
    low: float
    high: float

    def __str__(self) -> str:
        return f"{self.value:.4f} ({self.low:.4f} to {self.high:.4f})"


def bootstrap_mean(values: np.ndarray, rounds: int = 2000, seed: int = 13) -> Estimate:
    """Mean with a 95% range, found by resampling shoppers."""
    if len(values) == 0:
        return Estimate(float("nan"), float("nan"), float("nan"))
    rng = np.random.default_rng(seed)
    n = len(values)
    means = np.empty(rounds)
    for i in range(rounds):
        means[i] = values[rng.integers(0, n, n)].mean()
    low, high = np.quantile(means, [0.025, 0.975])
    return Estimate(float(values.mean()), float(low), float(high))


def compare(
    better: np.ndarray, base: np.ndarray, shopper: np.ndarray, rounds: int = 2000
) -> Estimate:
    """Average improvement for the same shoppers, with a 95% range.

    The gain is real, as far as this data can tell, only when the whole range is above zero.
    """
    _, difference = per_shopper(better - base, shopper)
    return bootstrap_mean(difference, rounds)


def coverage(lists: np.ndarray, catalogue_size: int) -> float:
    """Share of the catalogue shown to at least one shopper."""
    shown = np.unique(lists[lists >= 0])
    return len(shown) / catalogue_size if catalogue_size else 0.0
