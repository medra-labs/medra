"""The wake model in shadow (docs/plans/phase-3-4-decide-and-know.md, 3.4): whether a wake is worth it, learned from the
gate's decision log.

Each night at `gate.model.fit_at` a logistic regression is fitted on the settled decisions that went, of the kinds in
`gate.model.kinds`: a label in `positive` is worth it, one in `negative` is not, the rest are left out. It is fitted only
once the log has `min_labels` of them, `min_per_class` of each, over `min_days`. Before the final fit on everything, a fit
without the last `holdout_days` is measured on them against always waking.

The model is kept as plain numbers in `gate.dir/model.json` (the scaler's means and scales, the weights, the intercept),
with the report beside it, so it is read without pickle and scored by hand. In shadow the gate adds its probability as
`shadow_p` to each decision of those kinds; nothing reads it to decide.
"""

import json
import math
from datetime import date, datetime, timedelta
from pathlib import Path
from typing import Any

from medra.settings import GateModel, Settings

# The features of a decision the model reads, from the log's features version 1. `kind.<kind>` ones are added per kind in
# `gate.model.kinds`.
BASE = (
    "hour_sin",
    "hour_cos",
    "weekend",
    "first_wake",
    "log_minutes_since_wake",
    "wakes_today",
    "no_notice_yet",
    "log_minutes_since_notice",
    "notices_today",
    "screen_on",
    "screen_off",
    "log_screen_minutes",
    "history_good",
    "history_bad",
)


def names(m: GateModel) -> list[str]:
    return [*BASE, *(f"kind.{k}" for k in m.kinds)]


def number(value: Any) -> float | None:
    return float(value) if isinstance(value, int | float) and not isinstance(value, bool) else None


def vector(kind: str, features: dict[str, Any], m: GateModel) -> dict[str, float]:
    """The numbers the model reads for one decision of [kind] with [features] (the log's `features`). Missing is 0, with a
    flag where missing says something (no wake yet, no notice yet)."""
    out: dict[str, float] = {}
    hour = number(features.get("hour"))
    if hour is not None:
        out["hour_sin"] = math.sin(2 * math.pi * hour / 24)
        out["hour_cos"] = math.cos(2 * math.pi * hour / 24)
    weekday = number(features.get("weekday"))
    out["weekend"] = 1.0 if weekday is not None and weekday >= 5 else 0.0
    since = number(features.get("minutes_since_wake"))
    out["first_wake"] = 1.0 if since is None else 0.0
    out["log_minutes_since_wake"] = math.log1p(max(since, 0)) if since is not None else 0.0
    out["wakes_today"] = number(features.get("wakes_today")) or 0.0
    notice = number(features.get("minutes_since_notice"))
    out["no_notice_yet"] = 1.0 if notice is None else 0.0
    out["log_minutes_since_notice"] = math.log1p(max(notice, 0)) if notice is not None else 0.0
    out["notices_today"] = number(features.get("notices_today")) or 0.0
    out["screen_on"] = 1.0 if features.get("screen") == "on" else 0.0
    out["screen_off"] = 1.0 if features.get("screen") == "off" else 0.0
    screen = number(features.get("screen_minutes"))
    out["log_screen_minutes"] = math.log1p(max(screen, 0)) if screen is not None else 0.0
    history = [h for h in features.get("history") or [] if isinstance(h, str)]
    out["history_good"] = float(sum(1 for h in history if h in m.positive))
    out["history_bad"] = float(sum(1 for h in history if h in m.negative))
    for k in m.kinds:
        out[f"kind.{k}"] = 1.0 if kind == k else 0.0
    return out


def label(row: dict[str, Any], m: GateModel) -> int | None:
    """1 worth it, 0 not, None when [row] is not one the model learns from: another features version, a kind it leaves
    out, a decision that did not go, an outcome not settled or a label in neither list."""
    if row.get("v") != 1 or row.get("kind") not in m.kinds or row.get("decision") != "go":
        return None
    outcome = row.get("outcome") or {}
    if not outcome.get("settled"):
        return None
    found = outcome.get("label")
    return 1 if found in m.positive else 0 if found in m.negative else None


def examples(rows: list[dict[str, Any]], m: GateModel) -> list[tuple[str, dict[str, float], int]]:
    """(day, numbers, label) for every row of [rows] the model learns from, oldest first."""
    out = []
    for row in rows:
        y = label(row, m)
        if y is not None:
            out.append((str(row.get("at", ""))[:10], vector(str(row["kind"]), row.get("features") or {}, m), y))
    return sorted(out, key=lambda e: e[0])


def readiness(found: list[tuple[str, dict[str, float], int]], m: GateModel) -> dict[str, Any]:
    """How much data there is against what the fit needs."""
    good = sum(y for _, _, y in found)
    days = (date.fromisoformat(found[-1][0]) - date.fromisoformat(found[0][0])).days + 1 if found else 0
    have = {"labels": len(found), "positive": good, "negative": len(found) - good, "days": days}
    need = {"labels": m.min_labels, "positive": m.min_per_class, "negative": m.min_per_class, "days": m.min_days}
    return {"ready": all(have[k] >= need[k] for k in need), "have": have, "need": need}


def _fit(x: list[list[float]], y: list[int], m: GateModel) -> dict[str, Any]:
    """A standardized logistic regression, as plain numbers."""
    from sklearn.linear_model import LogisticRegression
    from sklearn.preprocessing import StandardScaler

    scaler = StandardScaler().fit(x)
    regression = LogisticRegression(C=m.strength, max_iter=1000).fit(scaler.transform(x), y)
    return {
        "mean": [float(v) for v in scaler.mean_],
        "scale": [float(v) for v in scaler.scale_],
        "weights": [float(v) for v in regression.coef_[0]],
        "intercept": float(regression.intercept_[0]),
    }


def probability(fitted: dict[str, Any], numbers: dict[str, float]) -> float:
    z = fitted["intercept"]
    for name, mean, scale, weight in zip(fitted["features"], fitted["mean"], fitted["scale"], fitted["weights"], strict=True):
        z += weight * (numbers.get(name, 0.0) - mean) / (scale or 1.0)
    return 1 / (1 + math.exp(-z)) if z >= 0 else math.exp(z) / (1 + math.exp(z))


def auc(p: list[float], y: list[int]) -> float | None:
    """The chance a worth-it decision scores above one that was not (ties count half). None without both."""
    good = [a for a, b in zip(p, y, strict=True) if b == 1]
    bad = [a for a, b in zip(p, y, strict=True) if b == 0]
    if not good or not bad:
        return None
    wins = sum(1.0 if g > b else 0.5 if g == b else 0.0 for g in good for b in bad)
    return wins / (len(good) * len(bad))


def scores(p: list[float], y: list[int], threshold: float) -> dict[str, Any]:
    """AUC, Brier, precision and recall of [p] for [y], waking from [threshold]."""
    woken = [b for a, b in zip(p, y, strict=True) if a >= threshold]
    good = sum(y)
    return {
        "auc": rounded(auc(p, y)),
        "brier": rounded(sum((a - b) ** 2 for a, b in zip(p, y, strict=True)) / len(y)),
        "precision": rounded(sum(woken) / len(woken)) if woken else None,
        "recall": rounded(sum(woken) / good) if good else None,
        "woken": len(woken),
    }


def rounded(value: float | None) -> float | None:
    return None if value is None else round(value, 4)


def fit(found: list[tuple[str, dict[str, float], int]], m: GateModel, now: datetime) -> tuple[dict[str, Any], dict[str, Any]]:
    """The model fitted on all of [found], and its report: the weights by feature, largest first, and how a fit without
    the last `holdout_days` does on them against always waking."""
    features = names(m)
    held: dict[str, Any] | None = None
    last = date.fromisoformat(found[-1][0])
    cut = (last - timedelta(days=m.holdout_days - 1)).isoformat()
    train = [e for e in found if e[0] < cut]
    test = [e for e in found if e[0] >= cut]
    if test and len({y for _, _, y in train}) == 2:
        early = {"features": features, **_fit([[n.get(f, 0.0) for f in features] for _, n, _ in train], [y for _, _, y in train], m)}
        p = [probability(early, n) for _, n, _ in test]
        y = [y for _, _, y in test]
        held = {
            "from": cut,
            "to": last.isoformat(),
            "count": len(test),
            "positive": sum(y),
            "model": scores(p, y, m.threshold),
            "always_wake": scores([1.0] * len(y), y, m.threshold),
        }
    fitted = {"features": features, **_fit([[n.get(f, 0.0) for f in features] for _, n, _ in found], [y for _, _, y in found], m)}
    weights = sorted(zip(features, fitted["weights"], strict=True), key=lambda w: -abs(w[1]))
    report = {
        "status": "fitted",
        "fitted_at": now.isoformat(timespec="seconds"),
        "trained_on": {
            "count": len(found),
            "positive": sum(y for _, _, y in found),
            "from": found[0][0],
            "to": found[-1][0],
        },
        "held_out": held,
        "coefficients": [{"feature": f, "weight": round(w, 4)} for f, w in weights],
        "intercept": round(fitted["intercept"], 4),
    }
    return fitted, report


class WakeModel:
    """The model's file, its nightly fit and its shadow score, for the gate."""

    def __init__(self, settings: Settings, rows: Any):
        self.settings = settings
        self.rows = rows  # every decision of the log, oldest first (a callable)
        self._loaded: tuple[float, dict[str, Any]] | None = None

    @property
    def m(self) -> GateModel:
        return self.settings.gate.model

    @property
    def path(self) -> Path:
        return self.settings.gate.dir / "model.json"

    def saved(self) -> dict[str, Any]:
        """What the last fit wrote: `{model, report}`, both None before the first one."""
        try:
            stamp = self.path.stat().st_mtime
        except OSError:
            return {"model": None, "report": None}
        if self._loaded and self._loaded[0] == stamp:
            return self._loaded[1]
        try:
            found = json.loads(self.path.read_text())
        except (OSError, json.JSONDecodeError):
            found = {}
        found = found if isinstance(found, dict) else {}
        found = {"model": found.get("model"), "report": found.get("report")}
        self._loaded = (stamp, found)
        return found

    def shadow(self, kind: str, features: dict[str, Any]) -> float | None:
        """The model's probability that a decision of [kind] with [features] is worth it, while it runs in shadow and has
        been fitted. It only goes in the log."""
        if self.m.mode != "shadow" or kind not in self.m.kinds:
            return None
        fitted = self.saved()["model"]
        if not fitted:
            return None
        try:
            return round(probability(fitted, vector(kind, features, self.m)), 4)
        except (KeyError, TypeError, ValueError):
            return None

    def due(self, now: datetime, last: str | None) -> bool:
        if self.m.mode == "off":
            return False
        hour, minute = (int(p) for p in self.m.fit_at.split(":"))
        return now.hour * 60 + now.minute >= hour * 60 + minute and last != now.date().isoformat()

    def fit(self, now: datetime) -> dict[str, Any]:
        """Fits the model on the log when there is enough data, and writes it with its report. Without enough data, the
        report says what is missing and no model is kept."""
        found = examples(self.rows(), self.m)
        ready = readiness(found, self.m)
        if ready["ready"]:
            fitted, report = fit(found, self.m, now)
            report["data"] = ready
        else:
            fitted, report = None, {"status": "waiting", "checked_at": now.isoformat(timespec="seconds"), "data": ready}
        folder = self.path.parent
        folder.mkdir(parents=True, exist_ok=True)
        temporary = folder / "model.json.tmp"
        temporary.write_text(json.dumps({"model": fitted, "report": report}, indent=2))
        temporary.replace(self.path)
        return report

    def report(self) -> dict[str, Any]:
        """What `GET /decisions/model` gives: the mode, the data there is against what the fit needs, and the last fit's
        report."""
        return {
            "mode": self.m.mode,
            "data": readiness(examples(self.rows(), self.m), self.m),
            "last": self.saved()["report"],
        }

    def lines(self) -> list[str]:
        """The report in a few lines for the adviser (learning_read). Nothing while the model is off."""
        if self.m.mode == "off":
            return []
        report = self.saved()["report"]
        head = "Wake model (in shadow: it only scores, the rules decide):"
        if not report or report.get("status") != "fitted":
            data = (report or {}).get("data") or readiness(examples(self.rows(), self.m), self.m)
            have, need = data["have"], data["need"]
            missing = ", ".join(f"{have[k]} of {need[k]} {k}" for k in need if have[k] < need[k])
            return [f"{head} not fitted yet; waiting for data ({missing or 'until tonight'})."]
        trained = report["trained_on"]
        out = [f"{head} fitted {report['fitted_at'][:10]} on {trained['count']} decisions ({trained['positive']} worth it), {trained['from']} to {trained['to']}."]
        held = report.get("held_out")
        if held:
            mine, always = held["model"], held["always_wake"]
            out.append(
                f"- On the held-out days {held['from']} to {held['to']} ({held['count']} decisions): AUC {mine['auc']} against "
                f"{always['auc']} for always waking, Brier {mine['brier']} against {always['brier']}, "
                f"precision {mine['precision']} against {always['precision']}, recall {mine['recall']} against {always['recall']}."
            )
        weights = ", ".join(f"{c['feature']} {c['weight']:+}" for c in report["coefficients"][:5])
        out.append(f"- Largest weights (per standard deviation, + means worth it): {weights}.")
        return out
