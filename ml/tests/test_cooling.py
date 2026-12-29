import pytest

from curio.cooling import Cooler


def cooler(readings, **kwargs):
    slept = []
    values = iter(readings)
    return Cooler(every=1, read=lambda: next(values), sleep=slept.append, **kwargs), slept


def test_does_not_wait_while_cool():
    step, slept = cooler([60, 84])
    step(), step()
    assert slept == []


def test_rests_until_cool_enough():
    step, slept = cooler([90, 86, 80, 74])
    step()
    assert len(slept) == 3
    assert step.rested == 6.0


def test_never_waits_forever():
    step, slept = cooler([95] * 100, longest_rest=10)
    step()
    assert len(slept) == 5


def test_carries_on_when_the_heat_is_unknown():
    step, slept = cooler([None])
    step()
    assert slept == []


def test_only_checks_every_few_steps():
    checks = []
    step = Cooler(every=5, read=lambda: checks.append(1) or 50)
    for _ in range(11):
        step()
    assert len(checks) == 2


def test_rejects_settings_that_can_never_resume():
    with pytest.raises(ValueError, match="below"):
        Cooler(rest_above=70, resume_at=70)
