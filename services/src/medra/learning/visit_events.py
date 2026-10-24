"""A visit that just ended, as an event (docs/DECISIONS.md, 2026-10-24: "Visits are a signal, and what happens with them
is up to the person's agents").

When a batch of points arrives, the last `learning.visits.events_look_back_hours` of points are read for stays with the
same rule the night uses (visits.py). A stay has ended when a point came after it, outside its radius, before a gap: the
person left. A stay cut by a gap has not ended as far as anyone knows, and makes no event. Each ended stay is matched to
the nearest place found before (within `places.radius_m`), named as that place is (segments.place_labels), and becomes
one `visit_ended` event, once (the ends already said are kept in `learning.dir/visit_events.json`).

The event goes to the server's events hub like any other (wake/signals.py). It wakes only the routines the person set to
listen to it, each decided by the gate (wake/gate.py); with no routine listening, a visit wakes nothing. What happens
after is up to the agent: nothing here reacts to a visit.
"""

import json
from dataclasses import dataclass
from datetime import datetime, timedelta
from pathlib import Path
from typing import Any

from medra.learning.segments import place_labels
from medra.learning.store import write_atomic
from medra.learning.visits import PLACE_MODEL, Point, Stay, haversine_m, stays, usable
from medra.settings import PlaceSettings, VisitSettings


@dataclass
class Ended:
    """A visit that ended: its stay, the place it was at (None for somewhere new) and what that place is called."""

    stay: Stay
    place: str | None
    labels: list[tuple[dict[str, Any], float]]

    def detail(self) -> dict[str, str]:
        """The event's detail, every value a string. `name` and `category` are there only when the place is named or the
        person said what it is; a guess goes as `guess` with its probability, so a routine narrowed by a name never wakes
        on a guess. `where` is what the routine is told."""
        out = {"minutes": str(round(self.stay.minutes)), "start": self.stay.start.isoformat(timespec="minutes"), "end": self.stay.end.isoformat(timespec="minutes")}
        if self.place:
            out["place"] = self.place
        best = self.labels[0] if self.labels else None
        if best and best[0].get("status") in ("named", "confirmed"):
            out["name"] = str(best[0]["label"])
            if best[0].get("category"):
                out["category"] = str(best[0]["category"])
        elif best:
            out["guess"] = str(best[0]["label"])
            out["guess_p"] = str(round(best[1], 2))
        out["where"] = out.get("name") or (f"{out['guess']}?" if "guess" in out else self.place or "somewhere new")
        return out


def ended(points: list[Point], s: VisitSettings) -> list[Stay]:
    """The stays in [points] (oldest first) that have ended: a point came after the stay within `gap_minutes`, so the
    person moved away rather than the phone going quiet."""
    gap = timedelta(minutes=s.gap_minutes)
    return [x for x in stays(points, s) if any(x.end < p[0] <= x.end + gap for p in points)]


def nearest(stay: Stay, places: list[dict[str, Any]], p: PlaceSettings) -> tuple[str, list[dict[str, Any]]] | None:
    """The place found before nearest to [stay], within `radius_m`, with its groups by duration; None for none."""
    best: tuple[float, str, list[dict[str, Any]]] | None = None
    for row in places:
        value = row.get("value") or {}
        try:
            d = haversine_m((stay.lat, stay.lon), (float(value["lat"]), float(value["lon"])))
        except (KeyError, TypeError, ValueError):
            continue
        if d <= p.radius_m and (best is None or d < best[0]):
            best = (d, str(value["place"]), list(value.get("groups") or []))
    return (best[1], best[2]) if best else None


def group_of(minutes: float, groups: list[dict[str, Any]]) -> int:
    """The group of a place's visits whose usual length is closest to [minutes]."""
    if not groups:
        return 0
    return int(min(groups, key=lambda g: abs(float(g.get("minutes") or 0) - minutes)).get("group", 0))


class VisitEvents:
    """The ends already said, so a visit is an event once."""

    def __init__(self, root: Path):
        self.file = root / "visit_events.json"

    def said(self) -> list[str]:
        try:
            data = json.loads(self.file.read_text())
        except (OSError, ValueError):
            return []
        return [x for x in data.get("ended", []) if isinstance(x, str)] if isinstance(data, dict) else []

    def keep(self, ends: list[str], oldest: datetime) -> None:
        kept = sorted({e for e in ends if datetime.fromisoformat(e) >= oldest})
        write_atomic(self.file, json.dumps({"ended": kept}, indent=1) + "\n")


def new_visits(settings: Any, store: Any, inferred: Any, now: datetime) -> list[Ended]:
    """The visits that ended since the last batch and were not said yet, no older than `events_max_age_minutes`, each
    with its place and names. They are marked said."""
    lr = settings.learning
    s, p = lr.visits, lr.places
    since = now - timedelta(hours=s.events_look_back_hours)
    points = [x for x in usable(store.read("points", since.date(), now.date()), s) if since <= x[0] <= now]
    book = VisitEvents(lr.dir)
    said = set(book.said())
    fresh = [x for x in ended(points, s) if x.end.isoformat() not in said and now - x.end <= timedelta(minutes=s.events_max_age_minutes)]
    if not fresh:
        return []
    oldest = now.date() - timedelta(days=lr.inferred.retention_days)
    places = inferred.read("place", oldest, now.date(), PLACE_MODEL)
    names = place_labels(inferred.read("place_name", oldest, now.date()))
    out = []
    for stay in fresh:
        found = nearest(stay, places, p)
        if found is None:
            out.append(Ended(stay, None, []))
            continue
        place, groups = found
        out.append(Ended(stay, place, names.get((place, group_of(stay.minutes, groups)), [])))
    book.keep([*said, *(x.end.isoformat() for x in fresh)], since)
    return out


def stays_as_rows(settings: Any, store: Any, inferred: Any, since: datetime, until: datetime) -> list[dict[str, Any]]:
    """The stays in the points from [since] to [until], found now, as visit rows the way the night writes them (with the
    place found before nearest to each, or `new` for somewhere not found before), for a day the night has not read yet."""
    lr = settings.learning
    s, p = lr.visits, lr.places
    points = [x for x in usable(store.read("points", since.date(), until.date()), s) if since <= x[0] <= until]
    oldest = until.date() - timedelta(days=lr.inferred.retention_days)
    places = inferred.read("place", oldest, until.date(), PLACE_MODEL)
    rows = []
    for stay in stays(points, s):
        found = nearest(stay, places, p)
        value = {"place": found[0], "group": group_of(stay.minutes, found[1]), "place_p": 1.0} if found else {"place": "new", "group": 0, "place_p": 1.0}
        rows.append({"start": stay.start.isoformat(), "end": stay.end.isoformat(), "confidence": s.confidence, "value": value})
    return rows
