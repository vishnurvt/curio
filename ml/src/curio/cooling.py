"""Let a hot graphics card rest between training steps.

Small machines heat up within a minute or two of training and then slow themselves down to a
fraction of their speed. Working in bursts with short rests finishes much sooner. This changes only
when steps run, never what they compute.
"""

from __future__ import annotations

import subprocess
import time
from collections.abc import Callable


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


class Cooler:
    """Call it between steps. Every few steps it checks the heat and waits if needed."""

    def __init__(
        self,
        rest_above: int = 85,
        resume_at: int = 74,
        every: int = 25,
        longest_rest: float = 120.0,
        read: Callable[[], int | None] = gpu_temperature,
        sleep: Callable[[float], None] = time.sleep,
    ) -> None:
        if resume_at >= rest_above:
            raise ValueError("resume_at must be below rest_above")
        self.rest_above, self.resume_at, self.every = rest_above, resume_at, every
        self.longest_rest, self.read, self.sleep = longest_rest, read, sleep
        self.steps = 0
        self.rested = 0.0

    def __call__(self) -> None:
        self.steps += 1
        if self.steps % self.every:
            return
        heat = self.read()
        if heat is None or heat < self.rest_above:
            return
        waited = 0.0
        while heat is not None and heat > self.resume_at and waited < self.longest_rest:
            self.sleep(2.0)
            waited += 2.0
            heat = self.read()
        self.rested += waited
