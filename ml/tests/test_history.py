import numpy as np

from curio.history import HISTORY_LENGTH, REMEMBERED, ShopperHistory, build_examples


def test_keeps_one_entry_per_listing_with_strongest_action_and_latest_time():
    history = ShopperHistory()
    history.add(1, strength=3, at=10)
    history.add(2, strength=1, at=20)
    history.add(1, strength=1, at=30)
    assert history.recent() == [(1, 3, 30), (2, 1, 20)]


def test_gives_only_the_newest_entries():
    history = ShopperHistory()
    for i in range(HISTORY_LENGTH + 5):
        history.add(i, 1, i)
    recent = history.recent()
    assert len(recent) == HISTORY_LENGTH
    assert recent[0][0] == HISTORY_LENGTH + 4
    assert len(history) == HISTORY_LENGTH + 5


def _events():
    # shopper, item, time, strength
    rows = [
        (0, 5, 100, 1),
        (0, 6, 110, 1),
        (0, 7, 200, 1),
        (0, 7, 205, 2),  # item 7 becomes a like after the first view
        (0, 5, 210, 2),  # item 5 was first met earlier
        (0, 8, 300, 1),
        (1, 7, 150, 1),
        (1, 9, 260, 4),
    ]
    return [np.array(c) for c in zip(*rows, strict=True)]


def test_history_holds_only_what_came_before_the_first_meeting():
    ex = build_examples(*_events(), start=200, end=1000)
    first = np.flatnonzero((ex.shopper == 0) & (ex.target == 7))[0]
    assert ex.items[first, :3].tolist() == [6, 5, -1]
    assert ex.ages[first, :2].tolist() == [90, 100]
    assert bool(ex.strong[first])
    assert 7 not in ex.items[first]


def test_listings_met_before_the_window_are_not_targets():
    ex = build_examples(*_events(), start=200, end=1000)
    assert sorted(zip(ex.shopper.tolist(), ex.target.tolist(), strict=True)) == [
        (0, 7),
        (0, 8),
        (1, 9),
    ]


def test_events_after_the_window_never_change_an_example():
    shopper, item, at, strength = _events()
    ex = build_examples(shopper, item, at, strength, start=200, end=205)
    # The like at 205 is in the future, so the target is only a view here.
    assert ex.target.tolist() == [7]
    assert not ex.strong[0]


def test_strong_only_and_allowed_filters():
    allowed = np.zeros(10, bool)
    allowed[9] = True
    assert build_examples(*_events(), 200, 1000, strong_only=True).target.tolist() == [7, 9]
    assert build_examples(*_events(), 200, 1000, allowed=allowed).target.tolist() == [9]


def test_later_example_sees_updated_strength():
    ex = build_examples(*_events(), start=300, end=1000)
    assert ex.target.tolist() == [8]
    assert ex.items[0, :3].tolist() == [5, 7, 6]
    assert ex.strengths[0, :3].tolist() == [2, 2, 1]
    assert ex.seen[0] == 3


def test_no_events_gives_no_examples():
    empty = [np.zeros(0, np.int64)] * 4
    assert len(build_examples(*empty, start=0, end=10)) == 0


def test_everything_met_before_is_kept_for_hiding():
    ex = build_examples(*_events(), start=200, end=1000)
    met = {
        (int(s), int(t)): {i for i in row.tolist() if i >= 0}
        for s, t, row in zip(ex.shopper, ex.target, ex.already_met(), strict=True)
    }
    assert met == {(0, 7): {5, 6}, (0, 8): {5, 6, 7}, (1, 9): {7}}
    assert ex.take(np.array([2])).already_met().tolist() == [[7]]


def test_only_so_many_are_remembered():
    n = REMEMBERED + 30
    ex = build_examples(
        np.zeros(n, np.int32), np.arange(n), np.arange(n), np.ones(n, np.int8), n - 1, n
    )
    assert ex.seen.tolist() == [n - 1]
    assert ex.already_met()[0].tolist() == list(range(n - 1 - REMEMBERED, n - 1))
