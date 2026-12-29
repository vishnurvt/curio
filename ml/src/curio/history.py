"""A shopper's recent activity, in the exact form the models and the Java engine both use.

The rules are simple on purpose, because they exist twice (here and in VisitorHistory.java):

* one entry per listing, holding the strongest action so far and the time of the latest action
* most recently touched first
* only the newest HISTORY_LENGTH entries are given to a model
"""

from __future__ import annotations

from collections import OrderedDict
from dataclasses import dataclass

import numpy as np

HISTORY_LENGTH = 20


class ShopperHistory:
    def __init__(self) -> None:
        self._entries: OrderedDict[int, tuple[int, int]] = OrderedDict()

    def add(self, item: int, strength: int, at: int) -> None:
        previous = self._entries.pop(item, None)
        if previous is not None:
            strength = max(strength, previous[0])
            at = max(at, previous[1])
        self._entries[item] = (strength, at)

    def __contains__(self, item: int) -> bool:
        return item in self._entries

    def __len__(self) -> int:
        return len(self._entries)

    def recent(self, limit: int = HISTORY_LENGTH) -> list[tuple[int, int, int]]:
        """(item, strength, time) for the newest entries, newest first."""
        newest = []
        for item in reversed(self._entries):
            newest.append((item, *self._entries[item]))
            if len(newest) == limit:
                break
        return newest


@dataclass
class Examples:
    """One row per question: "given this history, would we suggest this listing?"

    Unused history slots hold item -1 and strength 0.
    """

    shopper: np.ndarray  # int32 [n]
    target: np.ndarray  # int32 [n]
    strong: np.ndarray  # bool  [n], the target led to a like or more
    at: np.ndarray  # int64 [n], when the shopper first met the target
    seen: np.ndarray  # int32 [n], different listings met before that moment
    items: np.ndarray  # int32 [n, HISTORY_LENGTH], newest first
    strengths: np.ndarray  # int8  [n, HISTORY_LENGTH]
    ages: np.ndarray  # int32 [n, HISTORY_LENGTH], seconds before `at`

    def __len__(self) -> int:
        return len(self.target)

    def take(self, index: np.ndarray) -> Examples:
        return Examples(**{k: v[index] for k, v in vars(self).items()})


def build_examples(
    shopper: np.ndarray,
    item: np.ndarray,
    at: np.ndarray,
    strength: np.ndarray,
    start: int,
    end: int,
    allowed: np.ndarray | None = None,
    strong_only: bool = False,
) -> Examples:
    """Create one example for each listing a shopper meets for the first time in [start, end).

    Events must be ordered by shopper, then time. The history holds only what came before the
    first meeting, so nothing the shopper did with the target itself can leak in. Whether the
    target was "strong" is judged only on events before `end`.
    """
    keep = at < end
    shopper, item, at, strength = shopper[keep], item[keep], at[keep], strength[keep]
    if len(shopper) == 0:
        return _empty()

    # Strongest action per shopper-listing pair, looked up when the pair first appears.
    order = np.lexsort((np.arange(len(item)), item, shopper))
    s_sorted, i_sorted = shopper[order], item[order]
    starts = np.flatnonzero(
        np.r_[True, (s_sorted[1:] != s_sorted[:-1]) | (i_sorted[1:] != i_sorted[:-1])]
    )
    strongest = np.maximum.reduceat(strength[order], starts)
    first_positions = order[starts]
    is_first = np.zeros(len(item), dtype=bool)
    is_first[first_positions] = True
    best = np.zeros(len(item), dtype=np.int8)
    best[first_positions] = strongest

    wanted = is_first & (at >= start)
    if strong_only:
        wanted &= best >= 2
    if allowed is not None:
        wanted &= allowed[item]
    rows = np.flatnonzero(wanted)
    n = len(rows)
    out = Examples(
        shopper=shopper[rows].astype(np.int32),
        target=item[rows].astype(np.int32),
        strong=best[rows] >= 2,
        at=at[rows].astype(np.int64),
        seen=np.zeros(n, np.int32),
        items=np.full((n, HISTORY_LENGTH), -1, np.int32),
        strengths=np.zeros((n, HISTORY_LENGTH), np.int8),
        ages=np.zeros((n, HISTORY_LENGTH), np.int32),
    )

    shopper_list, item_list = shopper.tolist(), item.tolist()
    at_list, strength_list, wanted_list = at.tolist(), strength.tolist(), wanted.tolist()
    needed = np.isin(shopper, np.unique(out.shopper)).tolist()  # skip shoppers with no examples
    current, history, row = None, ShopperHistory(), 0
    for i, who in enumerate(shopper_list):
        if not needed[i]:
            continue
        if who != current:
            current, history = who, ShopperHistory()
        if wanted_list[i]:
            recent = history.recent()
            out.seen[row] = len(history)
            if recent:
                items, strengths, times = zip(*recent, strict=True)
                k = len(recent)
                out.items[row, :k] = items
                out.strengths[row, :k] = strengths
                now = at_list[i]
                out.ages[row, :k] = [now - t for t in times]
            row += 1
        history.add(item_list[i], strength_list[i], at_list[i])
    assert row == n
    return out


def _empty() -> Examples:
    return Examples(
        shopper=np.zeros(0, np.int32), target=np.zeros(0, np.int32), strong=np.zeros(0, bool),
        at=np.zeros(0, np.int64), seen=np.zeros(0, np.int32),
        items=np.zeros((0, HISTORY_LENGTH), np.int32),
        strengths=np.zeros((0, HISTORY_LENGTH), np.int8),
        ages=np.zeros((0, HISTORY_LENGTH), np.int32),
    )  # fmt: skip
