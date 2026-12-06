#!/usr/bin/env python3
"""Reference UnlockStateMachine & validator for unlock_spec_vectors.json."""

from __future__ import annotations

import json
from dataclasses import dataclass
from enum import Enum
from pathlib import Path
from typing import Optional


class UnlockState(str, Enum):
    LOCKED = "LOCKED"
    COUNTDOWN = "COUNTDOWN"
    UNLOCK_WINDOW_OPEN = "UNLOCK_WINDOW_OPEN"


@dataclass
class ClockSample:
    wall_ms: int
    mono_ms: int
    net_ms: Optional[int] = None


class UnlockStateMachine:
    def __init__(
        self,
        delay_ms: int = 48 * 3600 * 1000,
        window_ms: int = 15 * 60 * 1000,
        pause_countdown_on_high_risk: bool = True,
    ) -> None:
        self.state = UnlockState.LOCKED
        self.delay_ms = delay_ms
        self.window_ms = window_ms
        self.pause_countdown_on_high_risk = pause_countdown_on_high_risk
        self.remaining_ms = 0
        self.last_sample: Optional[ClockSample] = None

    def _compute_trusted_delta(self, sample: ClockSample) -> int:
        if self.last_sample is None:
            return 0
        prev = self.last_sample
        if sample.mono_ms >= prev.mono_ms:
            return sample.mono_ms - prev.mono_ms
        # Reboot occurred: only trust verified network time across reboot
        if prev.net_ms is not None and sample.net_ms is not None and sample.net_ms > prev.net_ms:
            return sample.net_ms - prev.net_ms
        return 0

    def tick(self, sample: ClockSample, high_risk_active: bool = False) -> None:
        delta = self._compute_trusted_delta(sample)
        self.last_sample = sample
        if delta <= 0:
            return

        if self.state == UnlockState.COUNTDOWN:
            if high_risk_active and self.pause_countdown_on_high_risk:
                return
            if delta < self.remaining_ms:
                self.remaining_ms -= delta
            else:
                overflow = delta - self.remaining_ms
                if overflow >= self.window_ms:
                    self.state = UnlockState.LOCKED
                    self.remaining_ms = 0
                else:
                    self.state = UnlockState.UNLOCK_WINDOW_OPEN
                    self.remaining_ms = self.window_ms - overflow
        elif self.state == UnlockState.UNLOCK_WINDOW_OPEN:
            if delta >= self.remaining_ms:
                self.state = UnlockState.LOCKED
                self.remaining_ms = 0
            else:
                self.remaining_ms -= delta

    def request_unlock(self, sample: ClockSample, high_risk_active: bool = False) -> None:
        self.tick(sample, high_risk_active)
        if self.state == UnlockState.LOCKED:
            self.state = UnlockState.COUNTDOWN
            self.remaining_ms = self.delay_ms
            self.last_sample = sample

    def cancel_unlock(self, sample: ClockSample) -> None:
        self.last_sample = sample
        if self.state in (UnlockState.COUNTDOWN, UnlockState.UNLOCK_WINDOW_OPEN):
            self.state = UnlockState.LOCKED
            self.remaining_ms = 0

    def can_loosen(self, sample: ClockSample, high_risk_active: bool = False) -> bool:
        self.tick(sample, high_risk_active)
        return self.state == UnlockState.UNLOCK_WINDOW_OPEN

    def apply_strict_delay(self, new_delay_ms: int) -> bool:
        if new_delay_ms >= self.delay_ms:
            self.delay_ms = new_delay_ms
            if self.state == UnlockState.COUNTDOWN and self.remaining_ms < new_delay_ms:
                pass  # strictening never shortens active countdown
            return True
        return False

    def reduce_delay(self, sample: ClockSample, new_delay_ms: int, high_risk_active: bool = False) -> bool:
        if new_delay_ms >= self.delay_ms:
            self.delay_ms = new_delay_ms
            return True
        if not self.can_loosen(sample, high_risk_active):
            return False
        self.delay_ms = max(1000, new_delay_ms)
        return True


def run_vectors(vectors_path: Path) -> None:
    data = json.loads(vectors_path.read_text(encoding="utf-8"))
    for case in data["cases"]:
        cfg = case["initialConfig"]
        sm = UnlockStateMachine(
            delay_ms=cfg["delayMs"],
            window_ms=cfg["windowMs"],
            pause_countdown_on_high_risk=cfg["pauseCountdownOnHighRisk"],
        )
        for idx, step in enumerate(case["steps"]):
            sample = ClockSample(
                wall_ms=step["wallMs"],
                mono_ms=step["monoMs"],
                net_ms=step.get("netMs"),
            )
            high_risk = step.get("highRiskActive", False)
            action = step["action"]
            allowed: Optional[bool] = None

            if action == "CAN_LOOSEN":
                allowed = sm.can_loosen(sample, high_risk)
            elif action == "APPLY_STRICT":
                allowed = sm.apply_strict_delay(step["newDelayMs"])
            elif action == "REDUCE_DELAY":
                allowed = sm.reduce_delay(sample, step["newDelayMs"], high_risk)
            elif action == "REQUEST_UNLOCK":
                sm.request_unlock(sample, high_risk)
            elif action == "CANCEL_UNLOCK":
                sm.cancel_unlock(sample)
            elif action == "TICK":
                sm.tick(sample, high_risk)
            else:
                raise ValueError(f"Unknown action: {action}")

            if "expectAllowed" in step:
                assert allowed == step["expectAllowed"], f"{case['name']} step {idx}: expected allowed={step['expectAllowed']}, got {allowed}"
            if "expectState" in step:
                assert sm.state.value == step["expectState"], f"{case['name']} step {idx}: expected state={step['expectState']}, got {sm.state.value}"
            if "expectRemainingMs" in step:
                assert sm.remaining_ms == step["expectRemainingMs"], f"{case['name']} step {idx}: expected remaining={step['expectRemainingMs']}, got {sm.remaining_ms}"
            if "expectDelayMs" in step:
                assert sm.delay_ms == step["expectDelayMs"], f"{case['name']} step {idx}: expected delay={step['expectDelayMs']}, got {sm.delay_ms}"

    print(f"All {len(data['cases'])} unlock spec vectors passed!")


if __name__ == "__main__":
    here = Path(__file__).resolve().parent
    run_vectors(here / "unlock_spec_vectors.json")
