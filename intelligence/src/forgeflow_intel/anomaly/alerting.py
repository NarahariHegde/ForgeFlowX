"""Alert persistence policy shared by offline evaluation and the online scorer."""
from __future__ import annotations

from collections import deque

NORMAL, SUSPECT, ALARM = "normal", "suspect", "alarm"


class AlertPolicy:
    """m-of-n debouncing: one noisy window is a suspicion, a persistent pattern is an alarm."""

    def __init__(self, m: int = 2, n: int = 3) -> None:
        if not 0 < m <= n:
            raise ValueError("require 0 < m <= n")
        self._m = m
        self._recent: deque[bool] = deque(maxlen=n)

    def update(self, exceeds_threshold: bool) -> str:
        self._recent.append(bool(exceeds_threshold))
        if sum(self._recent) >= self._m:
            return ALARM
        return SUSPECT if exceeds_threshold else NORMAL
