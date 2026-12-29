import numpy as np
import pytest

from curio.metrics import (
    NOT_FOUND,
    bootstrap_mean,
    compare,
    coverage,
    ndcg_at,
    per_shopper,
    recall_at,
)


def test_recall_by_hand():
    rank = np.array([1, 10, 11, NOT_FOUND])
    assert recall_at(rank, 10).tolist() == [1, 1, 0, 0]


def test_ndcg_by_hand():
    rank = np.array([1, 2, 3, 11, NOT_FOUND])
    expected = [1.0, 1 / np.log2(3), 0.5, 0.0, 0.0]
    assert ndcg_at(rank, 10) == pytest.approx(expected)


def test_every_shopper_counts_once():
    # Shopper 1 has three misses and shopper 2 has one hit: the average is a half, not a quarter.
    ids, averages = per_shopper(np.array([0.0, 0, 0, 1]), np.array([1, 1, 1, 2]))
    assert ids.tolist() == [1, 2]
    assert averages.mean() == 0.5


def test_range_contains_the_mean_and_shrinks_with_more_data():
    rng = np.random.default_rng(0)
    small = bootstrap_mean(rng.random(50))
    large = bootstrap_mean(rng.random(5000))
    assert small.low < small.value < small.high
    assert (large.high - large.low) < (small.high - small.low)


def test_compare_sees_no_gain_between_identical_results():
    values = np.random.default_rng(0).random(100)
    gain = compare(values, values, np.arange(100))
    assert (gain.value, gain.low, gain.high) == (0, 0, 0)


def test_coverage_ignores_empty_slots():
    assert coverage(np.array([[0, 1, -1], [1, 2, -1]]), 10) == 0.3


def test_empty_input_is_not_a_number():
    assert np.isnan(bootstrap_mean(np.zeros(0)).value)
