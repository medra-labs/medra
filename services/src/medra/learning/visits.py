"""Visits and places from the location points (docs/DECISIONS.md, 2026-10-24: "Naming the person's places" and "Visits
are a signal").

Each night the consolidation reads the last `learning.visits.window_days` of points again and finds the stays in them:
points that stay within `radius_m` of their centre for at least `min_minutes`, one-off stops included. A stretch of
`gap_minutes` with no points is a gap, a `no_data` row, and no stay runs across it: a phone that sent nothing is never
read as the person staying put. Then the centres of every visit kept (older ones from the inferred store too) are
clustered with HDBSCAN on the haversine distance into the person's places. A visit HDBSCAN leaves alone is a one-off place,
grouped with other lone visits close to it. A place visited on `places.habitual_days` days or more is a usual place.

A place keeps its id from night to night: a place found within `places.match_m` of one found before takes that one's id.
A cluster can hold two real places side by side, a café below a classroom, so a place's visits are split into a short and
a long group when their durations fall clearly apart (`places.split_ratio`), before anything names them (batch 2.4).

Visits and places are rows of the inferred store (inferred.py), each with its model, version and confidence. The points
stay as they came. Only the consolidation runs this, never a request: scikit-learn is imported here, when it runs.
"""

import itertools
import math
import statistics
from dataclasses import dataclass, field
from datetime import datetime, time, timedelta
from typing import Any

from medra.learning.coverage import Span, merge, overlap
from medra.settings import PlaceSettings, VisitSettings

EARTH_M = 6_371_008.8  # the mean radius of the Earth, in metres
VISIT_MODEL = "visits.stays"
VISIT_VERSION = "1"  # raised when the rule changes, so rows of an older rule can be told apart
PLACE_MODEL = "places.hdbscan"
PLACE_VERSION = "1"

Point = tuple[datetime, float, float]  # when, latitude, longitude


def haversine_m(a: tuple[float, float], b: tuple[float, float]) -> float:
    """The distance in metres between two (latitude, longitude) pairs, over the Earth's surface."""
    lat1, lon1, lat2, lon2 = map(math.radians, (a[0], a[1], b[0], b[1]))
    h = math.sin((lat2 - lat1) / 2) ** 2 + math.cos(lat1) * math.cos(lat2) * math.sin((lon2 - lon1) / 2) ** 2
    return 2 * EARTH_M * math.asin(min(1.0, math.sqrt(h)))


def middle(coords: list[tuple[float, float]]) -> tuple[float, float]:
    """The median latitude and longitude: one stray fix does not drag the centre."""
    return statistics.median(c[0] for c in coords), statistics.median(c[1] for c in coords)


@dataclass
class Stay:
    start: datetime
    end: datetime
    lat: float
    lon: float
    points: int
    spread_m: float
    row: dict[str, Any] | None = None  # the row it came from, for a visit older than the points read again

    @property
    def minutes(self) -> float:
        return (self.end - self.start).total_seconds() / 60


def usable(points: list[dict[str, Any]], s: VisitSettings) -> list[Point]:
    """The points as (when, lat, lon), oldest first, once each, without those less accurate than `max_accuracy_m`."""
    seen: dict[datetime, Point] = {}
    for p in points:
        try:
            moment = datetime.fromisoformat(p["at"])
            accuracy = p.get("accuracy_m")
            if accuracy is not None and float(accuracy) > s.max_accuracy_m:
                continue
            seen[moment] = (moment, float(p["lat"]), float(p["lon"]))
        except (KeyError, TypeError, ValueError):
            continue
    return [seen[k] for k in sorted(seen)]


def _stay(members: list[Point]) -> Stay:
    centre = middle([(lat, lon) for _, lat, lon in members])
    spread = statistics.median(haversine_m(centre, (lat, lon)) for _, lat, lon in members)
    return Stay(members[0][0], members[-1][0], round(centre[0], 6), round(centre[1], 6), len(members), round(spread, 1))


def stays(points: list[Point], s: VisitSettings) -> list[Stay]:
    """The stays in [points] (oldest first): from each point, the run of points after it that keep within `radius_m` of
    the run's centre with no silence longer than `gap_minutes`; a run of `min_minutes` or more is a stay and the search
    goes on after it, a shorter one moves on by one point."""
    gap = timedelta(minutes=s.gap_minutes)
    out: list[Stay] = []
    i = 0
    while i < len(points):
        members = [points[i]]
        lat_sum, lon_sum = points[i][1], points[i][2]
        j = i + 1
        while j < len(points):
            moment, lat, lon = points[j]
            if moment - members[-1][0] > gap:
                break
            if haversine_m((lat_sum / len(members), lon_sum / len(members)), (lat, lon)) > s.radius_m:
                break
            members.append(points[j])
            lat_sum, lon_sum = lat_sum + lat, lon_sum + lon
            j += 1
        if (members[-1][0] - members[0][0]) >= timedelta(minutes=s.min_minutes):
            out.append(_stay(members))
            i = j
        else:
            i += 1
    return out


def silences(points: list[Point], window: Span, s: VisitSettings) -> list[Span]:
    """The stretches of [window] longer than `gap_minutes` with no point, its two ends included."""
    gap = timedelta(minutes=s.gap_minutes)
    marks = [window[0]] + [p[0] for p in points if window[0] <= p[0] <= window[1]] + [window[1]]
    return [(a, b) for a, b in itertools.pairwise(marks) if b - a > gap]


def gap_rows(points: list[Point], window: Span, allowed: list[Span], not_collected: list[Span], s: VisitSettings) -> list[dict[str, Any]]:
    """A `no_data` visit row for each silence while the person had points on ([allowed]): `not_collected` when the phone
    says it was not collecting them then, `no_points` when it says it was and none came. Off is no row at all."""
    rows = []
    for start, end in overlap(merge(silences(points, window, s)), allowed):
        if end - start <= timedelta(minutes=s.gap_minutes):
            continue
        reason = "not_collected" if overlap([(start, end)], not_collected) else "no_points"
        rows.append({"id": f"visit.gap.{start.isoformat(timespec='minutes')}", "kind": "visit", "model": VISIT_MODEL, "version": VISIT_VERSION, "state": "no_data",
                     "start": start.isoformat(), "end": end.isoformat(), "reason": reason, "read": {"points": {"start": start.isoformat(), "end": end.isoformat()}}})
    return rows


# --- places ----------------------------------------------------------------------------------------------------------

@dataclass
class Place:
    members: list[int]  # indices into the stays
    probabilities: list[float]
    lat: float = 0.0
    lon: float = 0.0
    id: str = ""
    habitual: bool = False
    groups: list[dict[str, Any]] = field(default_factory=list)
    group_of: dict[int, int] = field(default_factory=dict)


def cluster(found: list[Stay], p: PlaceSettings) -> tuple[list[int], list[float]]:
    """HDBSCAN over the stays' centres on the haversine distance: a label per stay (-1 for one left alone) and how
    strongly it belongs to its cluster, with clusters closer than `merge_m` joined."""
    if len(found) < p.min_visits:
        return [-1] * len(found), [0.0] * len(found)
    import numpy as np
    from sklearn.cluster import HDBSCAN

    coords = np.radians(np.array([[x.lat, x.lon] for x in found]))
    model = HDBSCAN(min_cluster_size=p.min_visits, metric="haversine", copy=True).fit(coords)
    labels = [int(v) for v in model.labels_]
    # Clusters whose centres are within merge_m are one place. HDBSCAN's own cluster_selection_epsilon would do it, but
    # in scikit-learn 1.9 its search fails on some trees, so the merge is done here on the centres.
    centres = {c: middle([(found[k].lat, found[k].lon) for k, v in enumerate(labels) if v == c]) for c in set(labels) - {-1}}
    into = {c: c for c in centres}

    def root(c: int) -> int:
        while into[c] != c:
            c = into[c]
        return c

    for a in sorted(centres):
        for b in sorted(centres):
            if a < b and haversine_m(centres[a], centres[b]) <= p.merge_m:
                into[root(b)] = root(a)
    return [root(v) if v != -1 else -1 for v in labels], [float(v) for v in model.probabilities_]


def split_by_duration(minutes: list[float], p: PlaceSettings) -> list[int]:
    """A group per visit: all 0, or 0 for the short ones and 1 for the long ones when the widest jump between durations,
    in sorted order, is at least `split_ratio` and each side has `split_min_visits` visits."""
    order = sorted(range(len(minutes)), key=lambda k: minutes[k])
    best, cut = 0.0, None
    for n in range(p.split_min_visits, len(order) - p.split_min_visits + 1):
        low, high = minutes[order[n - 1]], minutes[order[n]]
        ratio = high / low if low > 0 else math.inf
        if ratio > best:
            best, cut = ratio, n
    groups = [0] * len(minutes)
    if cut is not None and best >= p.split_ratio:
        for k in order[cut:]:
            groups[k] = 1
    return groups


def places(found: list[Stay], p: PlaceSettings) -> list[Place]:
    """The person's places from the stays: HDBSCAN's clusters, without the members farther than `radius_m` from their
    centre. A stay left alone joins the nearest cluster within `radius_m`, or else is grouped greedily with the other
    lone stays within `radius_m` of it. How strongly a visit belongs is HDBSCAN's probability, or for a stay placed by
    distance, 1 less its distance to the centre over `radius_m`. Oldest first visit first."""
    labels, probs = cluster(found, p)
    out: list[Place] = []
    alone: list[int] = []
    for label in sorted(set(labels) - {-1}):
        members = [k for k, v in enumerate(labels) if v == label]
        centre = middle([(found[k].lat, found[k].lon) for k in members])
        kept = [k for k in members if haversine_m(centre, (found[k].lat, found[k].lon)) <= p.radius_m]
        alone += [k for k in members if k not in kept]
        if kept:
            out.append(Place(kept, [probs[k] for k in kept]))
    alone += [k for k, v in enumerate(labels) if v == -1]
    clustered = [(pl, middle([(found[k].lat, found[k].lon) for k in pl.members])) for pl in out]
    lone: list[Place] = []
    for k in sorted(alone, key=lambda k: found[k].start):
        here = (found[k].lat, found[k].lon)
        near = sorted((haversine_m(centre, here), n) for n, (_, centre) in enumerate(clustered))
        if near and near[0][0] <= p.radius_m:
            pl = clustered[near[0][1]][0]
            pl.members.append(k)
            pl.probabilities.append(1 - near[0][0] / p.radius_m)
            continue
        home = next((g for g in lone if haversine_m(middle([(found[m].lat, found[m].lon) for m in g.members]), here) <= p.radius_m), None)
        if home is None:
            lone.append(Place([k], [1.0]))
        else:
            home.probabilities.append(max(0.0, 1 - haversine_m(middle([(found[m].lat, found[m].lon) for m in home.members]), here) / p.radius_m))
            home.members.append(k)
    out += lone
    for place in out:
        place.lat, place.lon = (round(v, 6) for v in middle([(found[k].lat, found[k].lon) for k in place.members]))
        place.habitual = len({found[k].start.date() for k in place.members}) >= p.habitual_days
        groups = split_by_duration([found[k].minutes for k in place.members], p)
        place.group_of = dict(zip(place.members, groups))
        place.groups = [{"group": g, "visits": groups.count(g), "minutes": round(statistics.median(found[k].minutes for k, x in zip(place.members, groups) if x == g))}
                        for g in sorted(set(groups))]
    return sorted(out, key=lambda pl: min(found[k].start for k in pl.members))


def match_ids(found: list[Place], before: list[dict[str, Any]], p: PlaceSettings) -> None:
    """Gives each place an id: the id of the place found before closest to it within `match_m`, each old id used once,
    nearest pairs first; a place with none gets the next free number."""
    old = []
    for row in before:
        value = row.get("value") or {}
        try:
            old.append((str(value["place"]), float(value["lat"]), float(value["lon"])))
        except (KeyError, TypeError, ValueError):
            continue
    pairs = sorted((haversine_m((pl.lat, pl.lon), (lat, lon)), n, pid) for n, pl in enumerate(found) for pid, lat, lon in old)
    taken: set[str] = set()
    for distance, n, pid in pairs:
        if distance > p.match_m:
            break
        if not found[n].id and pid not in taken:
            found[n].id = pid
            taken.add(pid)
    numbers = [int(pid[1:]) for pid, _, _ in old if pid[1:].isdigit()] + [int(pl.id[1:]) for pl in found if pl.id[1:].isdigit()]
    following = max(numbers, default=0) + 1
    for pl in found:
        if not pl.id:
            pl.id = f"p{following}"
            following += 1


# --- the rows ----------------------------------------------------------------------------------------------------------

def visit_row(stay: Stay, s: VisitSettings, now: datetime) -> dict[str, Any]:
    c = s.confidence
    value: dict[str, Any] = {"label": "stay", "lat": stay.lat, "lon": stay.lon, "minutes": round(stay.minutes), "points": stay.points, "spread_m": stay.spread_m}
    if now - stay.end <= timedelta(minutes=s.gap_minutes):
        value["open"] = True  # the person may still be there
    return {"id": f"visit.{stay.start.isoformat(timespec='minutes')}", "kind": "visit", "model": VISIT_MODEL, "version": VISIT_VERSION,
            "start": stay.start.isoformat(), "end": stay.end.isoformat(), "value": value, "confidence": c,
            "alternatives": [{"value": {"label": "stay"}, "p": c}, {"value": {"label": "passing"}, "p": round(1 - c, 6)}],
            "read": {"points": {"start": stay.start.isoformat(), "end": stay.end.isoformat()}}}


def place_row(place: Place, found: list[Stay], p: PlaceSettings, s: VisitSettings) -> dict[str, Any]:
    visits = [found[k] for k in place.members]
    first, last = min(v.start for v in visits), max(v.end for v in visits)
    lone = len(place.members) == 1
    confidence = s.confidence if lone else round(statistics.fmean(place.probabilities), 3)
    radius = max(haversine_m((place.lat, place.lon), (v.lat, v.lon)) for v in visits)
    value = {"place": place.id, "lat": place.lat, "lon": place.lon, "radius_m": round(radius, 1), "visits": len(visits),
             "days": len({v.start.date() for v in visits}), "habitual": place.habitual, "groups": place.groups}
    return {"id": f"place.{place.id}", "kind": "place", "model": PLACE_MODEL, "version": PLACE_VERSION, "start": first.isoformat(), "end": last.isoformat(),
            "value": value, "confidence": confidence, "read": {"points": {"start": first.isoformat(), "end": last.isoformat()}}}


def find(settings: Any, store: Any, coverage: Any, inferred: Any, now: datetime) -> dict[str, int]:
    """One night's run: the stays in the points read again, the older visits as they were kept, the places over all of
    them, and the visit and place rows written in place of the old ones. Returns how many rows of each kind were written."""
    lr = settings.learning
    s, p = lr.visits, lr.places
    since = datetime.combine(now.date() - timedelta(days=s.window_days), time(), now.tzinfo)
    oldest = datetime.combine(now.date() - timedelta(days=lr.inferred.retention_days), time(), now.tzinfo)
    window = (since, now)
    points = [x for x in usable(store.read("points", since.date(), now.date()), s) if since <= x[0] <= now]
    fresh = stays(points, s)
    gaps = gap_rows(points, window, coverage.allowed("points", window), coverage.gaps("points", window), s)

    kept: list[dict[str, Any]] = inferred.read("visit", oldest.date(), since.date(), VISIT_MODEL)
    kept = [r for r in kept if oldest <= datetime.fromisoformat(r["start"]) < since]
    older: list[Stay] = []
    for r in kept:
        value = r.get("value") or {}
        if r.get("state") == "no_data" or "lat" not in value:
            continue
        older.append(Stay(datetime.fromisoformat(r["start"]), datetime.fromisoformat(r["end"]), float(value["lat"]), float(value["lon"]),
                          int(value.get("points", 0)), float(value.get("spread_m", 0)), r))
    if older:  # a visit kept from before that runs into the window is not found twice
        fresh = [x for x in fresh if x.start > max(o.end for o in older)]

    every = older + fresh
    found = places(every, p)
    match_ids(found, inferred.read("place", oldest.date(), now.date(), PLACE_MODEL), p)
    where: dict[int, tuple[Place, int, float]] = {}
    for pl in found:
        for k, prob in zip(pl.members, pl.probabilities):
            where[k] = (pl, pl.group_of[k], prob)

    rows: list[dict[str, Any]] = [r for r in kept if r.get("state") == "no_data"]
    for k, stay in enumerate(every):
        row = dict(stay.row) if stay.row is not None else visit_row(stay, s, now)
        pl, group, prob = where[k]
        row["value"] = {**row["value"], "place": pl.id, "group": group, "place_p": round(prob, 3)}
        rows.append(row)
    rows += gaps
    written = {"visit": inferred.replace("visit", VISIT_MODEL, oldest, now + timedelta(seconds=1), rows)}
    written["place"] = inferred.replace("place", PLACE_MODEL, oldest, now + timedelta(seconds=1), [place_row(pl, every, p, s) for pl in found])
    return written


def visits_for_routines(rows: list[dict[str, Any]]) -> list[dict[str, Any]]:
    """The visit rows as the routines learner reads the phone's visits: a place id, a start and an end."""
    return [{"place": r["value"]["place"], "start": r["start"], "end": r["end"]} for r in rows if r.get("state", "inferred") == "inferred" and (r.get("value") or {}).get("place")]
