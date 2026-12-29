import pytest

from curio.cooling import Cooler


class Card:
    """Heats up while it works and cools down while it rests."""

    def __init__(self, working: float = 1.0, resting: float = 1.2) -> None:
        self.now, self.heat, self.rested = 0.0, 70.0, 0.0
        self.working, self.resting = working, resting

    def work(self, seconds: float) -> None:
        self.now += seconds
        self.heat += self.working * seconds

    def rest(self, seconds: float) -> None:
        self.now += seconds
        self.rested += seconds
        self.heat = max(60.0, self.heat - self.resting * seconds)

    def cooler(self, **settings) -> Cooler:
        return Cooler(
            read=lambda: round(self.heat),
            sleep=self.rest,
            clock=lambda: self.now,
            finish=lambda: None,
            **settings,
        )


def test_holds_the_temperature_near_the_target():
    card = Card()
    cool = card.cooler(target=86)
    seen = []
    for _ in range(6000):
        card.work(0.04)
        cool()
        seen.append(card.heat)
    settled = seen[3000:]
    assert max(settled) < 94
    assert 82 < sum(settled) / len(settled) < 89


def test_stops_pausing_when_the_card_stays_cool():
    card = Card(working=0.02)
    cool = card.cooler()
    for _ in range(6000):
        card.work(0.04)
        cool()
    assert cool.pause == 0


def test_never_pauses_longer_than_the_limit():
    card = Card(working=50, resting=0)
    cool = card.cooler(longest=0.2)
    for _ in range(500):
        card.work(0.5)
        cool()
    assert cool.pause == pytest.approx(0.2)


def test_gives_up_when_the_heat_is_unknown():
    slept = []
    times = iter(range(100))
    cool = Cooler(
        read=lambda: None,
        sleep=slept.append,
        clock=lambda: float(next(times)),
        finish=lambda: None,
        check_every=0,
    )
    for _ in range(5):
        cool()
    assert slept == []
