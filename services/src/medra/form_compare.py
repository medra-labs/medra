"""The learned form against a fixed style (docs/plans/phase-3-4-decide-and-know.md, 4.4).

With `form.compare.on` (and the form on and not paused), each day is "fixed" or "learned". The arm comes from the date and
`form.compare.seed` through a hash, so it is the same all day, on every restart and on every device, and about
`form.compare.fixed_share` of the days are fixed. On a fixed day `learned_values` gives nothing, so the prompt has no
block, the final answer no cap and the gate holds no notice: the fixed style is Medra without the learned form.

The outcomes are the same signals that move the form (a `reading` item, what the person did about a notice), counted per
day as they are observed; the day says the arm. Per dimension, a signal in `form.compare.worse_signals` means the form
missed (the person asked for it otherwise, pushed a notice away) and any other signal of that dimension means it did not.
Each arm's miss rate is a Beta(1 + missed, 1 + fine) posterior, shown with its range; the difference says which arm
misses less only when both arms have `form.compare.min_signals` and it is `form.compare.sure` of it.

`GET /profile/form/compare` gives the report, and the adviser reads it in a few lines (learning_read).
"""

import hashlib
import json
import logging
import math
from collections.abc import Callable
from datetime import date, datetime, timedelta
from pathlib import Path
from statistics import NormalDist
from typing import Any, Literal

from fastapi import Depends, FastAPI

from medra.learning.store import write_atomic
from medra.settings import Settings
from medra.sycophancy import learned_form_paused

log = logging.getLogger("medra")

Arm = Literal["fixed", "learned"]
ARMS: tuple[Arm, ...] = ("fixed", "learned")


def compare_running(settings: Settings) -> bool:
    """Whether the comparison runs: it is on, the learned form is on and a failed sycophancy check has not paused it."""
    return settings.form.on and settings.form.compare.on and not learned_form_paused(settings)


def arm_of(settings: Settings, day: date) -> Arm:
    """[day]'s arm, drawn from the date and the seed: the same every time it is asked."""
    c = settings.form.compare
    digest = hashlib.sha256(f"{c.seed}|{day.isoformat()}".encode()).digest()
    draw = int.from_bytes(digest[:8], "big") / 2**64
    return "fixed" if draw < c.fixed_share else "learned"


def fixed_now(settings: Settings, now: datetime) -> bool:
    """The one rule `learned_values` reads: whether the learned form stays out now because today is a fixed day."""
    return compare_running(settings) and arm_of(settings, now.date()) == "fixed"


def rate(missed: float, fine: float, interval: float) -> dict[str, Any]:
    """The miss rate's Beta(1 + missed, 1 + fine) posterior: its mean, standard deviation and a range of [interval]
    (a normal approximation, cut to 0 and 1)."""
    a, b = 1 + missed, 1 + fine
    mean = a / (a + b)
    sd = math.sqrt(a * b / ((a + b) ** 2 * (a + b + 1)))
    z = NormalDist().inv_cdf(0.5 + interval / 2)
    return {"mean": round(mean, 4), "sd": round(sd, 4), "low": round(max(0.0, mean - z * sd), 4), "high": round(min(1.0, mean + z * sd), 4)}


def verdict(fixed: dict[str, Any], learned: dict[str, Any], min_signals: int, sure: float) -> dict[str, Any]:
    """Which arm misses less: `learned_better`, `fixed_better` or `unclear` (too few signals in either arm, or not [sure]
    enough). `p_learned_better` is the chance the learned rate is the lower one."""
    diff = learned["rate"]["mean"] - fixed["rate"]["mean"]
    spread = math.sqrt(learned["rate"]["sd"] ** 2 + fixed["rate"]["sd"] ** 2)
    p = NormalDist().cdf(-diff / spread) if spread > 0 else 0.5
    out = {"difference": round(diff, 4), "p_learned_better": round(p, 4)}
    if fixed["signals"] < min_signals or learned["signals"] < min_signals:
        return {**out, "says": "unclear", "why": "few_signals"}
    if p >= sure:
        return {**out, "says": "learned_better", "why": None}
    if p <= 1 - sure:
        return {**out, "says": "fixed_better", "why": None}
    return {**out, "says": "unclear", "why": "not_sure"}


class FormCompare:
    """The comparison's counts on disk (`form.dir/compare.json`): per day, how many of each signal were observed."""

    def __init__(self, settings: Settings, now: Callable[[], datetime] | None = None):
        self.settings = settings
        self.now = now or (lambda: datetime.now().astimezone())

    @property
    def path(self) -> Path:
        return self.settings.form.dir / "compare.json"

    def _read(self) -> dict[str, dict[str, float]]:
        try:
            found = json.loads(self.path.read_text())
        except (OSError, ValueError):
            return {}
        if not isinstance(found, dict):
            return {}
        return {d: {k: float(v) for k, v in c.items() if isinstance(v, (int, float))} for d, c in found.items() if isinstance(c, dict)}

    def record(self, signal: str, at: datetime) -> bool:
        """Counts one observed [signal] on [at]'s day, while the comparison runs. Days older than the window go."""
        if not compare_running(self.settings):
            return False
        data = self._read()
        day = at.date().isoformat()
        data.setdefault(day, {})
        data[day][signal] = data[day].get(signal, 0.0) + 1
        first = (self.now().date() - timedelta(days=self.settings.form.compare.days - 1)).isoformat()
        data = {d: c for d, c in data.items() if d >= first}
        try:
            write_atomic(self.path, json.dumps(data, indent=1, sort_keys=True) + "\n")
        except OSError:
            log.warning("the form comparison could not be kept", exc_info=True)
            return False
        return True

    def report(self) -> dict[str, Any]:
        """What `GET /profile/form/compare` gives: whether it runs, today's arm, the window, and per dimension each arm's
        days, signals, misses and miss rate with its range, and which arm misses less."""
        s, c = self.settings, self.settings.form.compare
        today = self.now().date()
        first = today - timedelta(days=c.days - 1)
        window = [first + timedelta(days=i) for i in range(c.days)]
        counts = self._read()
        days = {arm: sum(1 for d in window if arm_of(s, d) == arm) for arm in ARMS}
        dimensions = []
        for dim in s.form.dimensions:
            signals = {e.signal for e in s.form.evidence if e.dimension == dim.id}
            arms: dict[str, Any] = {}
            for arm in ARMS:
                kept = [counts.get(d.isoformat(), {}) for d in window if arm_of(s, d) == arm]
                total = sum(v for k in kept for sig, v in k.items() if sig in signals)
                missed = sum(v for k in kept for sig, v in k.items() if sig in signals and sig in c.worse_signals)
                arms[arm] = {"days": days[arm], "signals": total, "missed": missed, "rate": rate(missed, total - missed, c.interval)}
            dimensions.append({"dimension": dim.id, "high": dim.high, **arms, **verdict(arms["fixed"], arms["learned"], c.min_signals, c.sure)})
        return {
            "on": c.on,
            "running": compare_running(s),
            "today": arm_of(s, today) if compare_running(s) else None,
            "fixed_share": c.fixed_share,
            "from": first.isoformat(),
            "to": today.isoformat(),
            "interval": c.interval,
            "dimensions": dimensions,
        }

    def lines(self) -> list[str]:
        """The comparison in a few lines for the adviser (learning_read). Nothing while it is off."""
        if not self.settings.form.compare.on:
            return []
        found = self.report()
        out = [f"Learned form against a fixed style ({found['from']} to {found['to']}; today is {found['today'] or 'not compared'}), how often the form missed:"]
        for d in found["dimensions"]:
            f, n = d["fixed"], d["learned"]
            said = {"learned_better": "the learned form misses less", "fixed_better": "the fixed style misses less", "unclear": "no clear difference yet"}[d["says"]]
            out.append(
                f"- {d['dimension']}: fixed {pct(f['rate']['mean'])} ({pct(f['rate']['low'])} to {pct(f['rate']['high'])}, {fmt(f['signals'])} signals), "
                f"learned {pct(n['rate']['mean'])} ({pct(n['rate']['low'])} to {pct(n['rate']['high'])}, {fmt(n['signals'])} signals); {said}."
            )
        return out


def pct(value: float) -> str:
    return f"{round(value * 100)}%"


def fmt(value: float) -> str:
    return str(int(value)) if float(value).is_integer() else f"{value:.1f}"


def add_form_compare_routes(app: FastAPI, compare: FormCompare, authorize: Callable[..., Any]) -> None:
    @app.get("/profile/form/compare", dependencies=[Depends(authorize)])
    async def form_compare() -> dict[str, Any]:
        """The learned form against a fixed style (medra/form_compare.py): per dimension, each arm's miss rate with its
        range, and which arm misses less."""
        return compare.report()
