"""Keep a graphics card just below the heat where it slows itself down.

A thin laptop reaches its limit within a minute of training and then drops to a fraction of its
speed. A short pause after every step, long enough to hold the temperature steady, is much faster
than running flat out. On the laptop this was built on, training went from about 4.5 steps a second
to between 8 and 9, and the target made little difference anywhere from 85 to 87 degrees.

This changes only when steps run, never what they compute.
"""

from __future__ import annotations

import subprocess
import time
from collections.abc import Callable

import torch


def gpu_temperature() -> int | None:
    """Degrees Celsius, or None when it can't be read."""
    try:
        done = subprocess.run(
            ["nvidia-smi", "--query-gpu=temperature.gpu", "--format=csv,noheader,nounits"],
            capture_output=True, text=True, timeout=10, check=True,
        )  # fmt: skip
        return int(done.stdout.split()[0])
    except (OSError, subprocess.SubprocessError, ValueError, IndexError):
        return None


def _finish_queued_work() -> None:
    if torch.cuda.is_available():
        torch.cuda.synchronize()


class Cooler:
    """Call it between steps. It pauses each time, and adjusts the pause to hold `target`."""

    def __init__(
        self,
        target: int = 86,
        pause: float = 0.05,
        longest: float = 1.0,
        check_every: float = 3.0,
        read: Callable[[], int | None] = gpu_temperature,
        sleep: Callable[[float], None] = time.sleep,
        clock: Callable[[], float] = time.monotonic,
        finish: Callable[[], None] = _finish_queued_work,
    ) -> None:
        self.target, self.pause, self.longest = target, pause, longest
        self.check_every, self.read, self.sleep = check_every, read, sleep
        self.clock, self.finish = clock, finish
        self.checked = clock()

    def __call__(self) -> None:
        now = self.clock()
        if now - self.checked >= self.check_every:
            self.checked = now
            self._adjust(self.read())
        if self.pause > 0:
            # The card works through a queue, so it only rests once that is empty.
            self.finish()
            self.sleep(self.pause)

    def _adjust(self, heat: int | None) -> None:
        if heat is None:
            self.pause = 0.0  # no card to look after
        elif self.pause > 0 or heat > self.target:
            # Small corrections: the temperature lags behind, so big ones overshoot.
            change = 1 + 0.06 * max(-5, min(5, heat - self.target))
            wanted = max(self.pause, 0.01) * change
            self.pause = min(self.longest, wanted) if wanted >= 0.01 else 0.0
