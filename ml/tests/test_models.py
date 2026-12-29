import numpy as np
import pytest
import torch

from curio.experiment import METHODS, make_yardsticks, swap_histories
from curio.history import HISTORY_LENGTH, build_examples
from curio.metrics import NOT_FOUND
from curio.models.collaborative import CollaborativeSettings, fit_related_groups
from curio.models.two_tower import TwoTower, TwoTowerSettings, log_ages, train_two_tower
from curio.recommend import (
    ServingSettings,
    _top,
    find_interests,
    gather,
    interest_of,
    lay_out,
    rank_candidates,
    share_page,
    spread_out,
    visitor_vectors,
)


def test_personal_methods_beat_popularity(trained):
    """The made-up shoppers stick to themes, so anything that learns must beat popularity."""
    _, result = trained
    scores = result.scores
    assert scores.gain("popular_in_category", "popular", "recall@10").low > 0
    assert scores.gain("group", "popular_in_category", "recall@10").low > 0
    assert scores.gain("ranked", "match", "recall@10").low > 0


def test_nothing_after_the_cutoff_is_used(trained):
    """Changing the future must change nothing that was learned from the past."""
    world, result = trained
    events, cutoff = world.events, result.snapshot.cutoff
    settings = result.settings.collaborative
    before = fit_related_groups(events, world.listings, cutoff, settings)
    scrambled = type(events)(**{name: value.copy() for name, value in vars(events).items()})
    future = np.flatnonzero(scrambled.at >= cutoff)
    scrambled.item[future] = np.random.default_rng(1).permutation(scrambled.item[future])
    after = fit_related_groups(scrambled, world.listings, cutoff, settings)
    np.testing.assert_array_equal(before.pointer, after.pointer)
    np.testing.assert_array_equal(before.index, after.index)
    np.testing.assert_array_equal(before.score, after.score)
    assert world.listings.first_seen[result.snapshot.items].max() < cutoff


def test_histories_hold_only_what_came_before(trained):
    world, result = trained
    questions = result.questions
    first = {}
    e = world.events
    for shopper, item, at in zip(e.shopper, e.item, e.at, strict=True):
        first.setdefault((int(shopper), int(item)), int(at))
    for row in range(0, len(questions), 7):
        shopper, target = int(questions.shopper[row]), int(questions.target[row])
        met = first[(shopper, target)]
        assert met >= result.snapshot.cutoff
        for item in questions.items[row][questions.items[row] >= 0]:
            assert first[(shopper, int(item))] <= met
            assert int(item) != target


def test_suggestions_are_never_things_already_seen(trained):
    world, result = trained
    questions = result.questions
    longest = np.argsort(-questions.seen, kind="stable")[:64]
    assert questions.seen[longest].min() > HISTORY_LENGTH, "also what the models no longer read"
    asked = questions.take(longest)
    batch = result.lookup.batch(asked)
    visitor = visitor_vectors(result.tower.visitor, batch)
    candidates, _ = gather(result.catalogue, batch, visitor, result.settings.serving)
    e, items = world.events, result.catalogue.item_rows
    for row, places in enumerate(candidates.place.tolist()):
        real = [place for place in places if place >= 0]
        assert len(real) == len(set(real)), "each candidate appears once"
        before = (e.shopper == asked.shopper[row]) & (e.at < asked.at[row])
        assert not set(items[real].tolist()) & set(e.item[before].tolist())


def test_ranking_only_reorders_the_candidates(trained):
    _, result = trained
    found = result.scores.candidate_rank != NOT_FOUND
    ranked = result.scores.ranks["ranked"] != NOT_FOUND
    np.testing.assert_array_equal(found, ranked)
    assert set(result.scores.ranks) == set(METHODS)


def test_variety_rule():
    group = np.array([7, 7, 7, 8, 5, 5, 5])
    brand = np.array([1, 1, 1, 1, 0, 0, 0])
    rule = ServingSettings(list_length=5, max_per_group=2, max_per_brand=9)
    assert list(spread_out(np.arange(7), group, brand, rule)) == [0, 1, 3, 4, 5]
    # Skipped listings come back when there is nothing else to fill the list with.
    rule = ServingSettings(list_length=4, max_per_group=1, max_per_brand=9)
    assert list(spread_out(np.array([0, 1, 2]), group, brand, rule)) == [0, 1, 2]


def test_a_history_is_sorted_into_interests():
    """Two dolls and a train, then a lens. The newest thing always starts interest 0."""
    alike = np.array(
        [[1.0, 0.1, 0.8, 0.2], [0.1, 1.0, 0.1, 0.1], [0.8, 0.1, 1.0, 0.6], [0.2, 0.1, 0.6, 1.0]]
    )
    # The last one is close to the third, but not to the listing that started the interest.
    assert find_interests(alike, 0.5) == [0, 1, 0, 2]
    assert find_interests(alike[:0, :0], 0.5) == []


def test_every_new_interest_gets_its_places():
    rule = ServingSettings(page_length=6, shared_interests=3, places_each=1, places_each_new=2)
    everything_first = [0] * 8 + [1, 1, 1, 2, 3]
    # Best first until the places left are only just enough: two for interest 1, one for interest 2,
    # which has nothing more to show. Interest 3 is not among the newest three.
    assert share_page(everything_first, 3, rule)[:6] == [0, 1, 2, 8, 9, 11]
    assert share_page(everything_first, 50, rule)[:6] == [0, 1, 2, 3, 8, 11]
    for seen in (3, 50):
        assert sorted(share_page(everything_first, seen, rule)) == list(range(13))
    # Nothing to share out: the order stays as the ranker had it.
    assert share_page([0] * 9, 3, rule) == list(range(9))
    assert share_page([], 3, rule) == []


def test_sharing_moves_nothing_when_the_page_is_already_fair():
    rule = ServingSettings(page_length=6)
    assert share_page([0, 1, 2, 0, 1, 2, 0], 3, rule) == list(range(7))


def test_the_page_keeps_the_variety_rule():
    group = np.array([7, 7, 7, 8, 9, 9])
    brand = np.array([1, 1, 1, 2, 3, 3])
    rule = ServingSettings(list_length=4, page_length=3, max_per_group=1, places_each=1)
    shown = lay_out(np.arange(6), np.array([0, 0, 0, 0, 1, 1]), 50, group, brand, rule)
    assert shown == [0, 3, 4, 1]


def test_no_interest_is_missing_from_the_first_page(trained):
    _, result = trained
    shown = result.scores.interests_shown
    several = ~np.isnan(shown["served"])
    assert several.any()
    assert (shown["served"][several] == 1).all()
    assert shown["varied"][several].mean() < 1


def test_a_listing_belongs_to_the_interest_it_is_most_like(trained):
    _, result = trained
    asked = result.questions.take(np.arange(16))
    batch = result.lookup.batch(asked)
    visitor = visitor_vectors(result.tower.visitor, batch)
    candidates, _ = gather(result.catalogue, batch, visitor, result.settings.serving)
    order, _ = rank_candidates(result.ranker, result.catalogue, batch, candidates)
    got = interest_of(result.catalogue, batch, order, 0.6)
    vectors, past = result.catalogue.vectors.numpy(), batch.vectors.numpy()
    for row in range(16):
        own = past[row][: int(batch.used[row].sum())]
        interests = find_interests(own @ own.T, 0.6)
        for slot in np.flatnonzero(order[row].numpy() >= 0)[::9]:
            alike = own @ vectors[order[row, slot]]
            assert got[row, slot] == interests[int(alike.argmax())]


def test_empty_slots_change_nothing():
    """A short history must give the same vector whatever is left in the unused slots."""
    torch.manual_seed(1)
    sizes = {"group": 5, "brand": 5, "category": 5, "subcategory": 5, "condition": 5}
    tower = TwoTower(sizes, TwoTowerSettings(dim=16, title_dim=8, hidden=16))
    tower.eval()
    vectors = torch.randn(1, HISTORY_LENGTH, 16)
    strengths = torch.zeros(1, HISTORY_LENGTH, dtype=torch.long)
    strengths[0, :3] = 1
    ages = log_ages(torch.arange(HISTORY_LENGTH).float()[None])
    first = tower.visitor(vectors, strengths, ages)
    vectors[0, 3:] = 99.0
    ages[0, 3:] = 5.0
    torch.testing.assert_close(first, tower.visitor(vectors, strengths, ages))
    assert torch.linalg.vector_norm(first).item() == pytest.approx(1, abs=1e-5)


def test_training_twice_gives_the_same_model(trained):
    world, result = trained
    e = world.events
    examples = build_examples(e.shopper, e.item, e.at, e.strength, int(e.at.min()), int(e.at.max()))
    settings = TwoTowerSettings(
        dim=16, title_dim=16, hidden=16, batch_size=128, extra_negatives=64,
        epochs=1, max_examples=1000,
    )  # fmt: skip
    known, cpu = result.snapshot.items, torch.device("cpu")
    one = train_two_tower(examples, world.listings, known, settings, cpu)
    two = train_two_tower(examples, world.listings, known, settings, cpu)
    for a, b in zip(one.parameters(), two.parameters(), strict=True):
        torch.testing.assert_close(a, b)


def test_related_groups_are_similar_and_never_themselves(trained):
    _, result = trained
    related = result.related
    for group in range(len(related.pointer) - 1):
        part = slice(related.pointer[group], related.pointer[group + 1])
        assert group not in related.index[part]
        assert (np.diff(related.score[part]) <= 1e-6).all(), "strongest first"
    assert related.score.max() <= 1.0
    assert CollaborativeSettings().neighbours >= np.diff(related.pointer).max()


def test_the_fast_top_list_equals_a_full_sort():
    rng = np.random.default_rng(9)
    for round_ in range(60):
        n, k = int(rng.integers(1, 400)), int(rng.integers(1, 40))
        # Few distinct values make long runs of ties, some of them right at place k.
        scores = torch.from_numpy(rng.integers(0, 2 + round_, (7, n)).astype(np.float32))
        scores[:, rng.random(n) < 0.2] = -torch.inf
        full = torch.sort(scores, dim=1, descending=True, stable=True)
        kept = min(k, n)
        expected = torch.where(full.values > 0, full.indices, -1)[:, :kept]
        torch.testing.assert_close(_top(scores, k, 0.0)[1], expected)


def test_simple_methods_rank_sensibly(trained):
    world, result = trained
    yardsticks = make_yardsticks(world, result.snapshot, result.settings, torch.device("cpu"))
    asked = result.questions.take(np.arange(40))
    wanted = {name: method.scores(asked).numpy() for name, method in yardsticks.items()}
    e, items = world.events, result.snapshot.items
    known = e.at < result.snapshot.cutoff
    for row in range(len(asked)):
        history = set(asked.items[row][asked.items[row] >= 0].tolist())
        words = {t for i in history for t in world.listings.title_tokens[i].tolist() if t}
        together = set()
        for shopper in np.unique(e.shopper[known & np.isin(e.item, list(history))]):
            together |= set(e.item[known & (e.shopper == shopper)].tolist())
        for place, item in enumerate(items.tolist()):
            shares_a_word = bool(words & set(world.listings.title_tokens[item].tolist()))
            assert shares_a_word or wanted["title"][row, place] == 0
            assert (wanted["item_to_item"][row, place] > 0) == (item in together)


def test_swapped_histories_bring_their_own_seen_listings(trained):
    _, result = trained
    swapped = swap_histories(result.questions)
    for items, met in zip(swapped.items, swapped.already_met(), strict=True):
        assert set(items[items >= 0].tolist()) <= set(met[met >= 0].tolist())
