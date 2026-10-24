"""The learners: small rules that turn signals into facts. Each takes the items as they are kept (store.py), the time now
and its settings, and gives candidates for "Lo que sé de ti" (facts.py) with a stable id, a value, a confidence and the
signals it came from. No model runs here: the adviser agent is where a model reads the facts (docs/DECISIONS.md).

Times are the phone's local times, in the offset each item was sent with, so a night that crosses midnight is one night
and a time zone change does not move a routine. Clock times around midnight are averaged on a circle (`circular_median`),
so 23:50 and 00:10 make 00:00 and not noon.
"""

import re
import statistics
from collections.abc import Callable
from dataclasses import dataclass
from datetime import date, datetime, timedelta
from typing import Any

from medra.settings import AppLearner, DayLearner, RoutineLearner, SleepLearner

DAY = 1440


def at(text: str) -> datetime:
    return datetime.fromisoformat(text)


def minutes(moment: datetime) -> int:
    return moment.hour * 60 + moment.minute


def clock(m: float) -> str:
    m = int(round(m)) % DAY
    return f"{m // 60:02d}:{m % 60:02d}"


def rounded(m: float, step: int = 5) -> int:
    return int(round(m / step) * step) % DAY


def parse_clock(text: str) -> int:
    h, m = text.split(":")
    return int(h) * 60 + int(m)


def circular_distance(a: float, b: float) -> float:
    d = abs(a - b) % DAY
    return min(d, DAY - d)


def circular_median(values: list[float]) -> float:
    """The median of clock times in minutes, on a circle: the values are turned so they sit around noon, the median is
    taken there and turned back. Times that straddle midnight come out near midnight."""
    import math

    angles = [v / DAY * 2 * math.pi for v in values]
    mean = math.atan2(sum(math.sin(a) for a in angles), sum(math.cos(a) for a in angles)) / (2 * math.pi) * DAY
    turned = [(v - mean + DAY / 2) % DAY for v in values]
    return (statistics.median(turned) + mean - DAY / 2) % DAY


def spread(values: list[float], centre: float) -> float:
    return statistics.median(circular_distance(v, centre) for v in values) if values else 0.0


def place_id(text: str) -> str:
    return re.sub(r"[^a-z0-9_-]+", "-", text.lower()).strip("-")[:40] or "place"


@dataclass(frozen=True)
class Night:
    start: datetime
    end: datetime
    morning: date  # the night is named by the morning it ends in

    @property
    def hours(self) -> float:
        return (self.end - self.start).total_seconds() / 3600


def off_blocks(screen: list[dict[str, Any]], interrupt_minutes: int) -> list[tuple[datetime, datetime]]:
    """The times the screen stayed off: from an "off" to the next "on". A glance shorter than [interrupt_minutes] does not
    end a block. An "off" with no "on" after it (the data ends) gives no block."""
    events = sorted(((at(i["at"]), i["state"]) for i in screen), key=lambda e: e[0])
    blocks: list[tuple[datetime, datetime]] = []
    off: datetime | None = None
    for moment, state in events:
        if state == "off" and off is None:
            off = moment
        elif state == "on" and off is not None:
            if blocks and (off - blocks[-1][1]) < timedelta(minutes=interrupt_minutes):
                blocks[-1] = (blocks[-1][0], moment)
            else:
                blocks.append((off, moment))
            off = None
    return blocks


def nights(screen: list[dict[str, Any]], s: SleepLearner) -> list[Night]:
    """One night per morning: the longest block with the screen off between [min_hours] and [max_hours]. A longer block is a
    hole in the data (the phone off or nothing sent), so that night is left out rather than counted as a long sleep."""
    shift = timedelta(minutes=parse_clock(s.night_from))
    best: dict[date, Night] = {}
    for start, end in off_blocks(screen, s.interrupt_minutes):
        hours = (end - start).total_seconds() / 3600
        if hours < s.min_hours or hours > s.max_hours:
            continue
        morning = (start - shift).date() + timedelta(days=1)
        night = Night(start, end, morning)
        if morning not in best or night.hours > best[morning].hours:
            best[morning] = night
    return [best[k] for k in sorted(best)]


def last_night(screen: list[dict[str, Any]], today: date, s: SleepLearner) -> Night | None:
    """The night that ended this morning, if the screen says one."""
    return next((n for n in nights(screen, s) if n.morning == today), None)


def candidate(fact_id: str, kind: str, value: dict[str, Any], confidence: float, sources: dict[str, int], evidence: int, first: datetime, last: datetime) -> dict[str, Any]:
    return {
        "id": fact_id,
        "kind": kind,
        "value": value,
        "confidence": round(max(0.0, min(1.0, confidence)), 2),
        "sources": sources,
        "evidence": evidence,
        "span": [first.isoformat(timespec="minutes"), last.isoformat(timespec="minutes")],
    }


def sleep_window(screen: list[dict[str, Any]], now: datetime, s: SleepLearner) -> dict[str, Any] | None:
    """When the person usually sleeps, from the last [window_days] of nights, once there are [min_nights]."""
    oldest = now.date() - timedelta(days=s.window_days)
    found = [n for n in nights(screen, s) if n.morning > oldest]
    if len(found) < s.min_nights:
        return None
    starts = [minutes(n.start) for n in found]
    ends = [minutes(n.end) for n in found]
    start, end = circular_median(starts), circular_median(ends)
    hours = statistics.median(n.hours for n in found)
    scatter = (spread(starts, start) + spread(ends, end)) / 2
    confidence = min(1.0, len(found) / (2 * s.min_nights)) * max(0.3, 1 - scatter / 180)
    value = {"start": clock(rounded(start)), "end": clock(rounded(end)), "hours": round(hours, 1)}
    return candidate("sleep.window", "sleep", value, confidence, {"screen": len(found)}, len(found), found[0].start, found[-1].end)


def routines(visits: list[dict[str, Any]], now: datetime, s: RoutineLearner) -> list[dict[str, Any]]:
    """Places the person goes to on the same weekday at a similar time in [min_weeks] different weeks. The place where they
    sleep (there at [home_hour] on two nights or more) is left out: being home is not a routine."""
    oldest = now - timedelta(days=s.window_days)
    home_minute = parse_clock(s.home_hour)
    by_place: dict[str, list[tuple[datetime, datetime, dict[str, Any]]]] = {}
    nights_at: dict[str, set[date]] = {}
    for v in visits:
        start, end = at(v["start"]), at(v["end"])
        if end < oldest:
            continue
        by_place.setdefault(v["place"], []).append((start, end, v))
        day = start.date()
        while day <= end.date():
            moment = datetime(day.year, day.month, day.day, home_minute // 60, home_minute % 60, tzinfo=start.tzinfo)
            if start <= moment <= end:
                nights_at.setdefault(v["place"], set()).add(day)
            day += timedelta(days=1)
    out = []
    for place, seen in by_place.items():
        if len(nights_at.get(place, ())) >= 2:
            continue
        slots: list[tuple[int, float, int]] = []  # weekday, usual arrival, visits that count
        weeks_all: set[tuple[int, int]] = set()
        for weekday in range(7):
            arrivals = [(minutes(a), a) for a, _, _ in seen if a.weekday() == weekday]
            if not arrivals:
                continue
            centre = circular_median([m for m, _ in arrivals])
            near = [(m, a) for m, a in arrivals if circular_distance(m, centre) <= s.spread_minutes]
            weeks = {a.isocalendar()[:2] for _, a in near}
            if len(weeks) >= s.min_weeks:
                slots.append((weekday, circular_median([m for m, _ in near]), len(near)))
                weeks_all |= weeks
        if not slots:
            continue
        groups: list[list[tuple[int, float, int]]] = []
        for slot in sorted(slots, key=lambda x: x[1]):
            if groups and circular_distance(groups[-1][0][1], slot[1]) <= s.spread_minutes / 2:
                groups[-1].append(slot)
            else:
                groups.append([slot])
        label = next((v.get("label") for _, _, v in sorted(seen, key=lambda x: x[0], reverse=True) if v.get("label")), None)
        value = {
            "place": label or place,
            "place_id": place,
            "slots": [{"days": sorted(w for w, _, _ in g), "time": clock(rounded(circular_median([m for _, m, _ in g])))} for g in sorted(groups, key=lambda g: min(w for w, _, _ in g))],
        }
        count = sum(n for _, _, n in slots)
        first = min(a for a, _, _ in seen)
        last = max(e for _, e, _ in seen)
        out.append(candidate(f"routine.{place_id(place)}", "routine", value, min(1.0, len(weeks_all) / (s.min_weeks + 2)), {"location": count}, count, first, last))
    return out


def busy_hours(weights: dict[int, float]) -> list[int] | None:
    """The busiest stretch of hours, each with at least half the weight of the busiest hour, as [first hour, hour after
    the last]. Of several stretches, the one with the most in all: an evening of four busy hours beats one busier hour."""
    if not weights or max(weights.values()) <= 0:
        return None
    peak = max(weights.values())
    best: tuple[float, int, int] | None = None
    for top in sorted(h for h, w in weights.items() if w >= peak / 2):
        first = last = top
        while weights.get((first - 1) % 24, 0) >= peak / 2 and (first - 1) % 24 != last:
            first = (first - 1) % 24
        while weights.get((last + 1) % 24, 0) >= peak / 2 and (last + 1) % 24 != first:
            last = (last + 1) % 24
        total = sum(weights.get((first + i) % 24, 0) for i in range((last - first) % 24 + 1))
        if best is None or total > best[0]:
            best = (total, first, last)
    assert best is not None
    return [best[1], (best[2] + 1) % 24]


def app_habits(app_use: list[dict[str, Any]], now: datetime, s: AppLearner) -> list[dict[str, Any]]:
    """The apps used most, on average over the days the phone sent any use, with the hours they are used most."""
    oldest = (now - timedelta(days=s.window_days)).date()
    rows = [(at(i["start"]), at(i["end"]), i) for i in app_use if at(i["start"]).date() > oldest]
    observed = {a.date() for a, _, _ in rows}
    if not observed:
        return []
    per_app: dict[str, dict[str, Any]] = {}
    for start, end, item in rows:
        entry = per_app.setdefault(item["app"], {"seconds": 0, "days": set(), "hours": {}, "label": None, "first": start, "last": end, "count": 0})
        entry["seconds"] += item["seconds"]
        entry["count"] += 1
        if item["seconds"] > 0:
            entry["days"].add(start.date())
        middle = start + (end - start) / 2
        entry["hours"][middle.hour] = entry["hours"].get(middle.hour, 0) + item["seconds"]
        entry["label"] = item.get("label") or entry["label"]
        entry["first"], entry["last"] = min(entry["first"], start), max(entry["last"], end)
    habits = []
    for app, e in per_app.items():
        average = e["seconds"] / 60 / len(observed)
        if len(e["days"]) < s.min_days or average < s.min_minutes:
            continue
        hours = busy_hours(e["hours"])
        value = {"app": app, "label": e["label"] or app, "minutes": int(round(average)), "hours": hours}
        habits.append(candidate(f"app.{app}", "app", value, min(1.0, len(e["days"]) / (2 * s.min_days)), {"app_use": e["count"]}, len(e["days"]), e["first"], e["last"]))
    return sorted(habits, key=lambda h: h["value"]["minutes"], reverse=True)[: s.top]


def day_shape(screen: list[dict[str, Any]], now: datetime, s: DayLearner, sleep: SleepLearner) -> dict[str, Any] | None:
    """When the day with the phone starts (the end of each night, weekdays and weekends apart) and the hours it is used
    most (the screen on, hour by hour). Needs [min_days] mornings."""
    oldest = now.date() - timedelta(days=s.window_days)
    mornings = [n for n in nights(screen, sleep) if n.morning > oldest]
    if len(mornings) < s.min_days:
        return None
    weekday = [minutes(n.end) for n in mornings if n.end.weekday() < 5]
    weekend = [minutes(n.end) for n in mornings if n.end.weekday() >= 5]
    weights: dict[int, float] = {}
    events = sorted(((at(i["at"]), i["state"]) for i in screen if at(i["at"]).date() > oldest), key=lambda e: e[0])
    on: datetime | None = None
    for moment, state in events:
        if state == "on" and on is None:
            on = moment
        elif state == "off" and on is not None:
            if moment - on <= timedelta(hours=sleep.max_hours):
                cursor = on
                while cursor < moment:
                    step = min(moment, cursor.replace(minute=0, second=0, microsecond=0) + timedelta(hours=1))
                    weights[cursor.hour] = weights.get(cursor.hour, 0) + (step - cursor).total_seconds()
                    cursor = step
            on = None
    if busy_hours(weights) is None:
        return None
    value = {
        "weekday_start": clock(rounded(circular_median(weekday))) if weekday else None,
        "weekend_start": clock(rounded(circular_median(weekend))) if weekend else None,
        "busy": busy_hours(weights),
    }
    return candidate("day.shape", "day", value, min(1.0, len(mornings) / (2 * s.min_days)), {"screen": len(mornings)}, len(mornings), mornings[0].start, mornings[-1].end)


# --- what the sleep rule infers, night by night (inferred.py) ----------------------------------------------------------

SLEEP_MODEL = "sleep.rules"
SLEEP_VERSION = "1"  # raised when the rule changes, so rows of an older rule can be told apart


def night_window(morning: date, s: SleepLearner, zone: Any) -> tuple[datetime, datetime]:
    """Where the night that ends on [morning] is looked for: from `night_from` the day before to `night_from`."""
    m = parse_clock(s.night_from)
    day = morning - timedelta(days=1)
    start = datetime(day.year, day.month, day.day, m // 60, m % 60, tzinfo=zone)
    return start, start + timedelta(days=1)


def night_rows(screen: list[dict[str, Any]], mornings: list[date], s: SleepLearner, zone: Any, state: Callable[[tuple[datetime, datetime]], str]) -> list[dict[str, Any]]:
    """One row per morning in [mornings] for the inferred store: the night the screen says, with the rule's confidence and
    the alternative that the phone was only set aside; or `no_data` when the block with the screen off was longer than
    `max_hours` (a hole, not a long sleep) or the phone was not collecting the screen that night ([state] answers that,
    coverage.py). A night the person had the screen off gives no row, and neither does a night with data and no sleep
    found: nothing is claimed either way."""
    shift = timedelta(minutes=parse_clock(s.night_from))
    found = {n.morning: n for n in nights(screen, s)}
    holes: dict[date, tuple[datetime, datetime]] = {}
    for start, end in off_blocks(screen, s.interrupt_minutes):
        if (end - start).total_seconds() / 3600 > s.max_hours:
            holes.setdefault((start - shift).date() + timedelta(days=1), (start, end))
    c = s.night_confidence
    rows: list[dict[str, Any]] = []
    for morning in mornings:
        window = night_window(morning, s, zone)
        read = {"screen": {"start": window[0].isoformat(), "end": window[1].isoformat()}}
        base = {"id": f"night.{morning.isoformat()}", "kind": "night", "model": SLEEP_MODEL, "version": SLEEP_VERSION, "read": read}
        night = found.get(morning)
        if night is not None:
            value = {"label": "sleep", "morning": morning.isoformat(), "hours": round(night.hours, 2)}
            rows.append({**base, "start": night.start.isoformat(), "end": night.end.isoformat(), "value": value, "confidence": c,
                         "alternatives": [{"value": {"label": "sleep"}, "p": c}, {"value": {"label": "phone_aside"}, "p": round(1 - c, 6)}]})
        elif morning in holes:
            start, end = holes[morning]
            rows.append({**base, "state": "no_data", "start": start.isoformat(), "end": end.isoformat(), "reason": "longer_than_max_hours"})
        elif state(window) == "no_data":
            rows.append({**base, "state": "no_data", "start": window[0].isoformat(), "end": window[1].isoformat(), "reason": "not_collected"})
    return rows
