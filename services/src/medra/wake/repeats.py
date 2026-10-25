"""Medra notices a repeat (docs/PLATFORM.md, "Routines for many people", "Setting up without a terminal").

A small classic detector over the signals Medra already keeps, no model: the same change near the same trigger on enough
of the last days. Every kind of repeat is one row of `PATTERNS`, each a function over the signals that gives `Found`
repeats with how many times it happened (`seen`) out of how many times the trigger did (`of`):

- `app_at_time`: an app opened near the same time of day (`app_use`). The time is the circular median of the opening
  nearest to the best centre on each day; an app most of whose openings fall elsewhere (`min_focus`) is not a repeat at
  any hour, so an app used all day long never is.
- `app_at_place`: an app opened soon after arriving at a named place (`app_use` and the visits).

One rule decides for every pattern whether it is a repeat (`repeated`): at least `routines.repeat.min_days` days, and at
least `min_share` of the times the trigger happened, within the last `window_days`.

The detector runs each night after the learners (learning/consolidate.py). In shadow (`routines.repeat.shadow`, on until
its log shows it finds the right repeats) it only writes what it would propose (`shadow.jsonl`). Then it proposes the same
way every time: it fills the template whose `repeat` names the pattern (wake/templates.py) and proposes it through the one
proposal path (wake/propose.py), which shows as one card in "Mientras no estabas" ("Lo has hecho 9 de las últimas 10
noches"). A repeat with no template is never proposed, and a repeat proposed once is never proposed again, whatever the
person answered (`offered.json`).
"""

import json
import logging
from collections.abc import Callable
from dataclasses import asdict, dataclass, field
from datetime import date, datetime, timedelta
from pathlib import Path
from typing import Any

from medra.atomic import append_line, write_atomic
from medra.learning.learners import at, circular_distance, circular_median, clock, minutes, parse_clock, rounded

log = logging.getLogger("medra")


@dataclass
class Found:
    """One repeat: its pattern, the key that makes it the same repeat from night to night, the values it fills a template
    with, how many times it happened of how many times its trigger did, and how the card counts them."""

    pattern: str
    key: str
    values: dict[str, Any]
    seen: int
    of: int
    period: str
    place: str | None = None


def repeated(seen: int, of: int, s: Any) -> bool:
    """The one rule for every pattern: enough days, and enough of the times the trigger happened."""
    return of > 0 and seen >= s.min_days and seen / of >= s.min_share


def _night(minute: float, s: Any) -> bool:
    start, end = parse_clock(s.night_start), parse_clock(s.night_end)
    return start <= minute or minute < end if start > end else start <= minute < end


def _uses(app_use: list[dict[str, Any]], since: date, s: Any) -> list[tuple[datetime, dict[str, Any]]]:
    ignored = set(s.ignore_apps)
    out = []
    for item in app_use:
        try:
            start = at(item["start"])
        except (KeyError, ValueError):
            continue
        if start.date() >= since and item.get("app") and item["app"] not in ignored:
            out.append((start, item))
    return out


def app_at_time(app_use: list[dict[str, Any]], visits: list[dict[str, Any]], today: date, s: Any) -> list[Found]:
    """Apps opened near the same time of day. `of` is the days the phone sent any app use in the window."""
    uses = _uses(app_use, today - timedelta(days=s.window_days), s)
    observed = {start.date() for start, _ in uses}
    by_app: dict[str, list[tuple[datetime, dict[str, Any]]]] = {}
    for start, item in uses:
        by_app.setdefault(item["app"], []).append((start, item))
    out = []
    for app, rows in sorted(by_app.items()):
        starts = [minutes(start) for start, _ in rows]
        best: tuple[int, float, float] | None = None  # days, -spread, centre
        for centre in sorted(set(starts)):
            days: dict[date, float] = {}
            for (start, _), m in zip(rows, starts):
                d = circular_distance(m, centre)
                if d <= s.near_minutes:
                    days[start.date()] = min(days.get(start.date(), d), d)
            score = (len(days), -sum(days.values()), centre)
            if best is None or score[:2] > best[:2]:
                best = score
        if best is None:
            continue
        centre = best[2]
        nearest: dict[date, float] = {}
        for (start, _), m in zip(rows, starts):
            if circular_distance(m, centre) <= s.near_minutes and (start.date() not in nearest or circular_distance(m, centre) < circular_distance(nearest[start.date()], centre)):
                nearest[start.date()] = m
        near = sum(1 for m in starts if circular_distance(m, centre) <= s.near_minutes)
        if near / len(starts) < s.min_focus or not repeated(len(nearest), len(observed), s):
            continue
        time = clock(rounded(circular_median(list(nearest.values()))) % 1440)
        label = next((i.get("label") for _, i in sorted(rows, key=lambda x: x[0], reverse=True) if i.get("label")), None) or app
        out.append(Found("app_at_time", f"app_at_time:{app}", {"app": app, "label": label, "time": time}, len(nearest), len(observed), "nights" if _night(parse_clock(time), s) else "days"))
    return out


def app_at_place(app_use: list[dict[str, Any]], visits: list[dict[str, Any]], today: date, s: Any) -> list[Found]:
    """Apps opened soon after arriving at a place the person named. `of` is the days they arrived there in the window."""
    since = today - timedelta(days=s.window_days)
    uses = _uses(app_use, since, s)
    arrivals: dict[str, dict[date, datetime]] = {}
    names: dict[str, str] = {}
    for visit in visits:
        label = str(visit.get("label") or "").strip()
        try:
            start = at(visit["start"])
        except (KeyError, ValueError):
            continue
        if not label or start.date() < since:
            continue
        place = str(visit.get("place") or label)
        names[place] = label
        day = start.date()
        arrivals.setdefault(place, {})
        arrivals[place][day] = min(arrivals[place].get(day, start), start)
    out = []
    window = timedelta(minutes=s.after_arrival_minutes)
    for place, days in sorted(arrivals.items()):
        by_app: dict[str, set[date]] = {}
        labels: dict[str, str] = {}
        for start, item in uses:
            arrived = days.get(start.date())
            if arrived is not None and arrived <= start <= arrived + window:
                by_app.setdefault(item["app"], set()).add(start.date())
                labels[item["app"]] = item.get("label") or labels.get(item["app"]) or item["app"]
        for app, hit in sorted(by_app.items()):
            if repeated(len(hit), len(days), s):
                out.append(Found("app_at_place", f"app_at_place:{place}:{app}", {"app": app, "label": labels[app], "place": names[place]}, len(hit), len(days), "visits", names[place]))
    return out


# Every kind of repeat, with the signals it reads. A pattern runs only when every one of them is allowed.
PATTERNS: dict[str, tuple[Callable[[list[dict[str, Any]], list[dict[str, Any]], date, Any], list[Found]], tuple[str, ...]]] = {
    "app_at_time": (app_at_time, ("app_use",)),
    "app_at_place": (app_at_place, ("app_use", "location")),
}


def detect(app_use: list[dict[str, Any]], visits: list[dict[str, Any]], today: date, s: Any, allowed: Callable[[str], bool] = lambda kind: True) -> list[Found]:
    """Every repeat in the signals, pattern by pattern, the most certain first."""
    out: list[Found] = []
    for fn, signals in PATTERNS.values():
        if all(allowed(k) for k in signals):
            out += fn(app_use, visits, today, s)
    return sorted(out, key=lambda f: (-f.seen / f.of, -f.seen, f.key))


@dataclass
class RepeatDetector:
    """Runs the detector each night and keeps what it found: in shadow only what it would propose, else the proposals."""

    settings: Any
    routines: Any  # wake/routines.RoutineBook
    templates: Any  # wake/templates.Templates
    app_use: Callable[[date], list[dict[str, Any]]] = lambda since: []
    visits: Callable[[int], list[dict[str, Any]]] = lambda days: []
    allowed: Callable[[str], bool] = lambda kind: True
    now: Callable[[], datetime] = field(default=lambda: datetime.now().astimezone())

    @property
    def folder(self) -> Path:
        return self.settings.routines.repeat.dir or self.settings.wake_dir / "repeats"

    def offered(self) -> dict[str, Any]:
        try:
            found = json.loads((self.folder / "offered.json").read_text())
        except (OSError, json.JSONDecodeError):
            return {}
        return found if isinstance(found, dict) else {}

    def shadow_rows(self, limit: int = 200) -> list[dict[str, Any]]:
        """What it found, newest first: each night's repeats with what it did or would do."""
        try:
            lines = (self.folder / "shadow.jsonl").read_text().splitlines()
        except OSError:
            return []
        rows = []
        for line in reversed(lines):
            try:
                rows.append(json.loads(line))
            except json.JSONDecodeError:
                continue
            if len(rows) >= limit:
                break
        return rows

    def night(self) -> list[dict[str, Any]]:
        """One pass: find the repeats, and for each say what happens. `offered_before`: proposed once already, never
        again. `no_template`: no template fills it, never proposed. `would_propose`: in shadow. `proposed`, or `refused`
        with why (the routine was not valid, or a value did not pass its slot's check)."""
        from medra.wake.propose import ProposeError, propose
        from medra.wake.routines import Origin
        from medra.wake.templates import TemplateError, fill

        s = self.settings.routines.repeat
        now = self.now()
        found = detect(self.app_use(now.date() - timedelta(days=s.window_days)), self.visits(s.window_days), now.date(), s, self.allowed)
        offered = self.offered()
        made = 0
        rows = []
        for f in found:
            row = {"at": now.isoformat(timespec="seconds"), **asdict(f), "shadow": s.shadow}
            template = self.templates.for_pattern(f.pattern)
            if f.key in offered:
                row["outcome"] = "offered_before"
            elif template is None:
                row["outcome"] = "no_template"
            else:
                row["template"] = template.id
                values = {slot: f.values[source] for slot, source in template.repeat.slots.items() if source in f.values}
                try:
                    body, ref = fill(template, values, self.settings, self.settings.language, None, self.templates.context())
                except TemplateError as error:
                    row["outcome"], row["why"] = "refused", str(error)
                else:
                    if s.shadow:
                        row["outcome"] = "would_propose"
                    elif made >= s.max_per_night:
                        row["outcome"] = "later"
                    else:
                        origin = Origin(pattern=f.pattern, key=f.key, seen=f.seen, of=f.of, period=f.period, place=f.place)
                        try:
                            kept = propose(self.routines, s.agent, body, ref, origin)
                        except ProposeError as error:
                            row["outcome"], row["why"] = "refused", str(error)
                        else:
                            made += 1
                            row["outcome"], row["routine"] = "proposed", kept.id
                            offered[f.key] = {"at": row["at"], "agent": s.agent, "routine": kept.id, "template": template.id}
                            self.folder.mkdir(parents=True, exist_ok=True)
                            write_atomic(self.folder / "offered.json", json.dumps(offered, indent=2, ensure_ascii=False) + "\n")
            rows.append(row)
        if rows:
            self.folder.mkdir(parents=True, exist_ok=True)
            for row in rows:
                append_line(self.folder / "shadow.jsonl", json.dumps(row, ensure_ascii=False))
        return rows
