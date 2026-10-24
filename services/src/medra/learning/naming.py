"""Naming the person's places through a places provider (docs/DECISIONS.md, 2026-10-24: "Naming the person's places").

Only a new place goes out, once: its centre rounded to a grid of `learning.places.round_m`, to Google Places (Nearby
Search) when its key is on the server, or else to an Overpass server of OpenStreetMap. What comes back is kept per place
(`learning.dir/places/lookups.json`), so a place already looked up never makes a call again, and a request never makes
one: only the nightly consolidation calls a provider, at most `max_lookups` times a night.

The candidates are ranked into a distribution (`rank`): how near each is to the place's true centre over its spread, how
well the hours and lengths of the visits fit its kind (`categories`), and how often the person goes to places of that
kind. Each group of a place's visits (visits.py splits a place by duration) gets a row of kind `place_name`: named when
the best candidate's probability reaches `name_threshold`, otherwise a question with the best `options`. A place where
the person spends the night is taken as a home: by default it is not sent anywhere, and Medra asks about it.

Google's terms allow keeping a place id for ever and the rest for 30 days (`google.keep_days`). After that the names,
types and coordinates are dropped from the cache, keeping the ids and the name the person accepted, and the place is read
again by id (Place Details), so its coordinate never goes out a second time. The key is read from the environment, sent
only in a header, and never logged, kept or returned.
"""

import json
import logging
import math
import time
from collections import Counter
from collections.abc import Callable
from dataclasses import asdict, dataclass, field
from datetime import datetime, timedelta
from datetime import time as clock_time
from pathlib import Path
from typing import Any, Protocol

import httpx

from medra.learning.store import write_atomic
from medra.learning.visits import PLACE_MODEL, VISIT_MODEL, haversine_m
from medra.settings import (
    GooglePlaces,
    OsmPlaces,
    PlaceCategory,
    PlaceRanking,
    PlaceSettings,
    secret,
)

log = logging.getLogger("medra")

NAME_MODEL = "places.naming"
# The person's answers about a group of a place's visits: a name (theirs or one of the options), not a place, forgotten.
CONFIRMED, NOT_PLACE, FORGOTTEN = "confirmed", "not_place", "forgotten"
ANSWERS = (CONFIRMED, NOT_PLACE, FORGOTTEN)
AS_IT_COMES, WEEKLY, NEVER = "as_it_comes", "weekly", "never"
NAME_VERSION = "1"
GOOGLE, OSM, OFF = "google", "osm", "off"
METRES_PER_DEGREE = 111_320.0  # along a meridian, and along the equator


class PlacesError(Exception):
    """A provider call that failed. Its message is made here and never holds the key or a response's body."""


@dataclass
class Candidate:
    """A business or feature near a place, as one provider describes it. `types` are Google's types, the primary first,
    or OpenStreetMap's tags as `key=value`."""

    provider: str
    ref: str
    name: str
    lat: float | None
    lon: float | None
    types: list[str] = field(default_factory=list)

    @staticmethod
    def of(raw: dict[str, Any]) -> "Candidate":
        return Candidate(str(raw["provider"]), str(raw["ref"]), str(raw.get("name") or ""), raw.get("lat"), raw.get("lon"), [str(t) for t in raw.get("types") or []])


class Provider(Protocol):
    name: str
    keep_days: int | None  # how long its content may be kept; None is for ever

    def nearby(self, lat: float, lon: float, radius_m: float, language: str) -> list[Candidate]: ...

    def details(self, refs: list[str], language: str) -> list[Candidate]: ...


# --- choosing the provider ----------------------------------------------------------------------------------------

def provider_name(choice: str, has_key: bool) -> str:
    """The one rule for which provider names places: `auto` is Google with a key and OpenStreetMap without; Google asked
    for with no key is off, so a coordinate never goes to a provider the person did not choose."""
    if choice == "auto":
        return GOOGLE if has_key else OSM
    if choice == GOOGLE and not has_key:
        return OFF
    return choice


def build_provider(name: str, p: PlaceSettings, client: httpx.Client | None = None) -> "Provider | None":
    if name == GOOGLE:
        key = secret(p.google.key_env)
        return Google(p.google, key, client) if key else None
    if name == OSM:
        return Overpass(p.osm, client)
    return None


class Google:
    """Google Places API (New). The key goes in the X-Goog-Api-Key header only; nothing prints it."""

    name = GOOGLE
    FIELDS = "id,displayName,types,primaryType,location"

    def __init__(self, g: GooglePlaces, key: str, client: httpx.Client | None = None):
        self.g = g
        self.keep_days: int | None = g.keep_days
        self.__key = key
        self.client = client or httpx.Client(timeout=g.timeout_seconds)

    def __repr__(self) -> str:
        return "Google()"

    def _headers(self, mask: str) -> dict[str, str]:
        return {"X-Goog-Api-Key": self.__key, "X-Goog-FieldMask": mask, "Content-Type": "application/json"}

    @staticmethod
    def candidate(raw: dict[str, Any]) -> Candidate:
        where = raw.get("location") or {}
        types = list(raw.get("types") or [])
        primary = raw.get("primaryType")
        if primary:
            types = [primary] + [t for t in types if t != primary]
        return Candidate(GOOGLE, str(raw["id"]), str((raw.get("displayName") or {}).get("text") or ""), where.get("latitude"), where.get("longitude"), types)

    def nearby(self, lat: float, lon: float, radius_m: float, language: str) -> list[Candidate]:
        body = {"maxResultCount": self.g.max_results, "rankPreference": "DISTANCE", "languageCode": language,
                "locationRestriction": {"circle": {"center": {"latitude": lat, "longitude": lon}, "radius": radius_m}}}
        found = _call(self.client, "POST", self.g.search_url, GOOGLE, headers=self._headers(",".join(f"places.{f}" for f in self.FIELDS.split(","))), json=body)
        return [self.candidate(r) for r in found.get("places") or [] if r.get("id")]

    def details(self, refs: list[str], language: str) -> list[Candidate]:
        out = []
        for ref in refs:
            found = _call(self.client, "GET", self.g.details_url.replace("{id}", ref), GOOGLE, headers=self._headers(self.FIELDS), params={"languageCode": language})
            if found.get("id"):
                out.append(self.candidate(found))
        return out


class Overpass:
    """OpenStreetMap through Overpass: an identifying user agent, one call per `min_interval_seconds` at most."""

    name = OSM
    keep_days: int | None = None  # ODbL lets the data be kept, with attribution

    def __init__(self, o: OsmPlaces, client: httpx.Client | None = None, clock: Callable[[], float] = time.monotonic, sleep: Callable[[float], None] = time.sleep):
        self.o = o
        self.client = client or httpx.Client(timeout=o.timeout_seconds)
        self.clock, self.sleep = clock, sleep
        self.last: float | None = None

    def query(self, lat: float, lon: float, radius_m: float) -> str:
        around = f"(around:{round(radius_m)},{lat},{lon})"
        parts = "".join(f'nwr{around}["name"]["{k}"];' for k in self.o.keys)
        return f"[out:json][timeout:{round(self.o.timeout_seconds)}];({parts});out center tags;"

    def nearby(self, lat: float, lon: float, radius_m: float, language: str) -> list[Candidate]:
        if self.last is not None:
            wait = self.o.min_interval_seconds - (self.clock() - self.last)
            if wait > 0:
                self.sleep(wait)
        try:
            found = _call(self.client, "POST", self.o.overpass_url, OSM, headers={"User-Agent": self.o.user_agent}, data={"data": self.query(lat, lon, radius_m)})
        finally:
            self.last = self.clock()
        out = []
        for e in found.get("elements") or []:
            tags = e.get("tags") or {}
            centre = e.get("center") or e
            name = tags.get(f"name:{language}") or tags.get("name")
            if not name or "id" not in e:
                continue
            types = [f"{k}={tags[k]}" for k in self.o.keys if k in tags]
            out.append(Candidate(OSM, f"{e.get('type', 'node')}/{e['id']}", str(name), centre.get("lat"), centre.get("lon"), types))
        return out

    def details(self, refs: list[str], language: str) -> list[Candidate]:
        return []  # nothing of OpenStreetMap expires


def _call(client: httpx.Client, method: str, url: str, who: str, **kw: Any) -> dict[str, Any]:
    try:
        response = client.request(method, url, **kw)
    except httpx.HTTPError as error:
        raise PlacesError(f"{who}: {type(error).__name__}") from None
    if response.status_code != 200:
        raise PlacesError(f"{who} answered {response.status_code}")
    try:
        found = response.json()
    except ValueError:
        raise PlacesError(f"{who} answered something that is not JSON") from None
    if not isinstance(found, dict):
        raise PlacesError(f"{who} answered something unexpected")
    return found


# --- what is sent ------------------------------------------------------------------------------------------------

def rounded(lat: float, lon: float, step_m: float) -> tuple[float, float]:
    """[lat], [lon] moved to the nearest corner of a grid of [step_m] metres: the spot the provider sees."""
    if step_m <= 0:
        return lat, lon
    dlat = step_m / METRES_PER_DEGREE
    dlon = step_m / (METRES_PER_DEGREE * max(math.cos(math.radians(lat)), 1e-6))
    return round(round(lat / dlat) * dlat, 6), round(round(lon / dlon) * dlon, 6)


# --- kinds of place, and ranking ------------------------------------------------------------------------------------

def category_of(c: Candidate, categories: dict[str, PlaceCategory]) -> str | None:
    """The one rule that gives a candidate of any provider its kind: its types in order (Google's primary first), each
    matched exactly against the table in order, and only then OpenStreetMap's `key` rows that take any value."""
    for kind in c.types:
        for name, cat in categories.items():
            if kind in (cat.google if c.provider == GOOGLE else cat.osm):
                return name
    if c.provider == OSM:
        for kind in c.types:
            for name, cat in categories.items():
                if kind.split("=", 1)[0] in cat.osm:
                    return name
    return None


def _minutes(text: str) -> int:
    hh, mm = text.split(":")
    return int(hh) * 60 + int(mm)


def within(moment: datetime, stretches: list[str]) -> bool:
    """Whether [moment]'s time of day falls in one of the HH:MM-HH:MM [stretches] (one may cross midnight)."""
    if not stretches:
        return True
    m = moment.hour * 60 + moment.minute
    for s in stretches:
        a, b = (_minutes(x) for x in s.split("-"))
        if (a <= m <= b) if a <= b else (m >= a or m <= b):
            return True
    return False


Visit = tuple[datetime, datetime]


def fit(visits: list[Visit], cat: PlaceCategory | None, r: PlaceRanking) -> float:
    """How well [visits] fit a kind of place: per visit, its middle at a usual hour and its length a usual one (each 1, or
    `outside`), averaged. A kind Medra does not know is `unknown_category`."""
    if cat is None or not visits:
        return r.unknown_category
    scores = []
    for start, end in visits:
        length = (end - start).total_seconds() / 60
        hour = 1.0 if within(start + (end - start) / 2, cat.hours) else r.outside
        long = 1.0 if cat.min_minutes <= length <= cat.max_minutes else r.outside
        scores.append(hour * long)
    return sum(scores) / len(scores)


@dataclass
class Ranked:
    candidate: Candidate
    category: str | None
    distance_m: float
    p: float


def rank(candidates: list[Candidate], centre: tuple[float, float], spread_m: float, visits: list[Visit], history: Counter[str], p: PlaceSettings) -> list[Ranked]:
    """The candidates as a distribution, best first: each score multiplies the distance's Gaussian (sigma the place's
    spread or `sigma_m`), the fit of the visits to its kind and 1 plus the share of the person's named places of that
    kind, each raised to its weight; the probabilities are the scores over their sum plus `unknown_weight`."""
    r = p.ranking
    sigma = max(r.sigma_m, spread_m)
    total_history = sum(history.values())
    scored = []
    for c in candidates:
        if c.lat is None or c.lon is None:
            continue
        d = haversine_m(centre, (float(c.lat), float(c.lon)))
        kind = category_of(c, p.categories)
        near = math.exp(-0.5 * (d / sigma) ** 2)
        prior = fit(visits, p.categories.get(kind) if kind else None, r)
        known = 1 + (history[kind] / total_history if kind and total_history else 0)
        scored.append((c, kind, d, near ** r.distance_weight * prior ** r.prior_weight * known ** r.history_weight))
    whole = sum(s for *_, s in scored) + r.unknown_weight
    out = [Ranked(c, kind, round(d, 1), s / whole if whole > 0 else 0.0) for c, kind, d, s in scored]
    return sorted(out, key=lambda x: (-x.p, x.distance_m, x.candidate.ref))


def nights_at(visits: list[Visit], stretch: str) -> int:
    """On how many nights the visits cover the whole [stretch] (HH:MM-HH:MM, crossing midnight or not)."""
    a, b = (_minutes(x) for x in stretch.split("-"))
    nights = set()
    for start, end in visits:
        day = start.date() - timedelta(days=1 if b < a else 0)  # a stretch across midnight may start the evening before
        while day <= end.date():
            first = datetime.combine(day, clock_time(a // 60, a % 60), start.tzinfo)
            last = datetime.combine(day + timedelta(days=1 if b < a else 0), clock_time(b // 60, b % 60), start.tzinfo)
            if start <= first and last <= end:
                nights.add(day)
            day += timedelta(days=1)
    return len(nights)


# --- the cache ---------------------------------------------------------------------------------------------------

class Lookups:
    """What each provider said about each place, by place id: the centre looked up, when, by whom and the candidates;
    `accepted` holds the person's answer for each group of its visits (`answer_place`), kept when the rest expires."""

    def __init__(self, root: Path):
        self.path = root / "places" / "lookups.json"

    def load(self) -> dict[str, dict[str, Any]]:
        try:
            found = json.loads(self.path.read_text(encoding="utf-8"))
        except (OSError, ValueError):
            return {}
        return found if isinstance(found, dict) else {}

    def save(self, entries: dict[str, dict[str, Any]]) -> None:
        write_atomic(self.path, json.dumps(entries, ensure_ascii=False, indent=1, sort_keys=True))


def expire(entry: dict[str, Any], now: datetime, keep_days: int | None) -> bool:
    """Drops what may not be kept past [keep_days]: each candidate keeps only its provider and id. True when it did."""
    if keep_days is None or entry.get("expired"):
        return False
    try:
        at = datetime.fromisoformat(entry["at"])
    except (KeyError, TypeError, ValueError):
        at = now - timedelta(days=keep_days + 1)
    if now - at <= timedelta(days=keep_days):
        return False
    entry["candidates"] = [{"provider": c.get("provider"), "ref": c.get("ref")} for c in entry.get("candidates") or []]
    entry["expired"] = True
    return True


# --- one night's run -------------------------------------------------------------------------------------------------

@dataclass
class PlaceToName:
    id: str
    lat: float
    lon: float
    spread_m: float
    groups: dict[int, list[Visit]]
    start: datetime
    end: datetime


def places_to_name(inferred: Any, since: Any, until: Any) -> list[PlaceToName]:
    """The places found last (visits.py) with their visits by group."""
    visits: dict[str, dict[int, list[Visit]]] = {}
    for r in inferred.read("visit", since, until, VISIT_MODEL):
        value = r.get("value") or {}
        if r.get("state", "inferred") != "inferred" or not value.get("place"):
            continue
        visits.setdefault(value["place"], {}).setdefault(int(value.get("group", 0)), []).append((datetime.fromisoformat(r["start"]), datetime.fromisoformat(r["end"])))
    out = []
    for r in inferred.read("place", since, until, PLACE_MODEL):
        value = r.get("value") or {}
        try:
            pid = str(value["place"])
            out.append(PlaceToName(pid, float(value["lat"]), float(value["lon"]), float(value.get("radius_m") or 0), visits.get(pid, {0: []}),
                                   datetime.fromisoformat(r["start"]), datetime.fromisoformat(r["end"])))
        except (KeyError, TypeError, ValueError):
            continue
    return out


def row_base(place: PlaceToName, group: int) -> dict[str, Any]:
    """What every `place_name` row of [place]'s [group] has: its id, model and the span of its visits."""
    visits = place.groups.get(group) or []
    start = min((v[0] for v in visits), default=place.start)
    end = max((v[1] for v in visits), default=place.end)
    return {"id": f"place_name.{place.id}.{group}", "kind": "place_name", "model": NAME_MODEL, "version": NAME_VERSION,
            "start": start.isoformat(), "end": end.isoformat(), "read": {"points": {"start": start.isoformat(), "end": end.isoformat()}}}


def answer_of(entry: dict[str, Any] | None, group: int) -> dict[str, Any] | None:
    """The person's answer about [group] of a place, when they gave one."""
    accepted = (entry or {}).get("accepted")
    found = accepted.get(str(group)) if isinstance(accepted, dict) else None
    return found if isinstance(found, dict) and found.get("status") in ANSWERS else None


def answered_row(place: PlaceToName, group: int, answer: dict[str, Any]) -> dict[str, Any]:
    """The `place_name` row of a group the person answered: what they said, sure, and never asked again."""
    return {**row_base(place, group), "value": {"place": place.id, "group": group, **answer}, "confidence": 1.0}


def kind_of(entry: dict[str, Any]) -> str | None:
    """A place's kind for the ranking history: the person's answer first, then what Medra named it."""
    accepted = entry.get("accepted")
    for answer in (accepted.values() if isinstance(accepted, dict) else []):
        if isinstance(answer, dict) and answer.get("status") == CONFIRMED and answer.get("category"):
            return str(answer["category"])
    return entry.get("named")


def name_rows(place: PlaceToName, entry: dict[str, Any] | None, history: Counter[str], p: PlaceSettings, home: bool, now: datetime) -> list[dict[str, Any]]:
    """One `place_name` row per group of [place]'s visits, from the person's answer or what its lookup said."""
    rows = []
    for group, visits in sorted(place.groups.items()):
        base = row_base(place, group)
        value: dict[str, Any] = {"place": place.id, "group": group}
        answer = answer_of(entry, group)
        if answer is not None:
            rows.append(answered_row(place, group, answer))
            continue
        if home and not (entry or {}).get("candidates"):
            share = round(nights_at(visits, p.home_hours) / max(1, len({v[0].date() for v in visits})), 3)
            rows.append({**base, "value": {**value, "status": "ask", "why": "home", "category": "home"}, "confidence": min(1.0, share),
                         "alternatives": [{"value": {"category": "home"}, "p": min(1.0, share)}]})
            continue
        if entry is None or entry.get("expired") or "provider" not in entry:
            continue  # not looked up yet, or its content expired and could not be read again: no row until it is
        ranked = rank([Candidate.of(c) for c in entry.get("candidates") or []], (place.lat, place.lon), place.spread_m, visits, history, p)
        if not ranked:
            rows.append({**base, "value": {**value, "status": "ask", "why": "nothing_near", "provider": entry.get("provider")}, "confidence": 0.0})
            continue
        best = ranked[0]
        options = [{"value": {"name": x.candidate.name, "category": x.category, "ref": x.candidate.ref, "distance_m": x.distance_m}, "p": round(x.p, 4)} for x in ranked[: p.options]]
        named = best.p >= p.name_threshold and not home
        value |= {"status": "named" if named else "ask", "name": best.candidate.name, "category": best.category, "ref": best.candidate.ref,
                  "provider": best.candidate.provider, "distance_m": best.distance_m}
        if not named:
            value["why"] = "home" if home else "unsure"
        rows.append({**base, "value": value, "confidence": round(best.p, 4), "alternatives": options})
    return rows


def name_places(settings: Any, inferred: Any, providers: Callable[[str], "Provider | None"], language: str, now: datetime) -> int:
    """One night's naming: the places found last are looked up when new (or read again by id when their content
    expired), within `max_lookups`, and every place's `place_name` rows are written again from the cache. Returns how
    many rows were written."""
    lr = settings.learning
    p = lr.places
    oldest = datetime.combine(now.date() - timedelta(days=lr.inferred.retention_days), clock_time(), now.tzinfo)
    found = places_to_name(inferred, oldest.date(), now.date())
    cache = Lookups(lr.dir)
    kept = cache.load()
    before = json.dumps(kept, sort_keys=True)
    entries = {pid: e for pid, e in kept.items() if any(pl.id == pid for pl in found)}  # a place gone takes its lookup with it
    chosen = provider_name(p.provider, bool(secret(p.google.key_env)))
    provider = providers(chosen) if chosen != OFF else None
    for entry in entries.values():
        expire(entry, now, p.google.keep_days if entry.get("provider") == GOOGLE else None)
    calls = 0
    for pl in found:
        entry = entries.get(pl.id)
        if entry is not None and haversine_m((pl.lat, pl.lon), (entry.get("lat", 0.0), entry.get("lon", 0.0))) > p.match_m:
            entry = None  # the id is the same but the place moved: it is another place
            entries.pop(pl.id)
        home = nights_at([v for g in pl.groups.values() for v in g], p.home_hours) >= p.home_nights
        answered = entry is not None and all(answer_of(entry, g) is not None for g in pl.groups)
        if provider is None or calls >= p.max_lookups or (home and not p.lookup_home) or answered:
            continue  # a place the person answered about is never sent anywhere
        try:
            if entry is None or "provider" not in entry:
                lat, lon = rounded(pl.lat, pl.lon, p.round_m)
                radius = max(p.search_radius_m, pl.spread_m) + p.round_m * math.sqrt(2) / 2
                calls += 1
                got = provider.nearby(lat, lon, radius, language)
                entries[pl.id] = {**(entry or {}), "lat": pl.lat, "lon": pl.lon, "provider": provider.name, "at": now.isoformat(timespec="seconds"), "candidates": [asdict(c) for c in got]}
                log.info("places: looked up %s with %s, %d candidates", pl.id, provider.name, len(got))
            elif entry.get("expired") and entry.get("provider") == provider.name:
                refs = [str(c["ref"]) for c in entry.get("candidates") or [] if c.get("ref")][: p.options]
                calls += 1
                got = provider.details(refs, language) if refs else []
                entry.update({"at": now.isoformat(timespec="seconds"), "candidates": [asdict(c) for c in got], "expired": False})
                log.info("places: read %s again by id with %s", pl.id, provider.name)
        except PlacesError as error:
            log.warning("places: naming %s failed, it waits for the next night (%s)", pl.id, error)
    # The kinds of the person's places as they answered or as last named, read before tonight's naming changes them.
    kinds = {pid: kind_of(e) for pid, e in entries.items()}
    rows: list[dict[str, Any]] = []
    for pl in found:
        visits = [v for g in pl.groups.values() for v in g]
        home = nights_at(visits, p.home_hours) >= p.home_nights
        history = Counter(k for pid, k in kinds.items() if pid != pl.id and k)
        made = name_rows(pl, entries.get(pl.id), history, p, home, now)
        rows += made
        named = next((r["value"].get("category") for r in made if r["value"].get("status") == "named"), None)
        if pl.id in entries:
            entries[pl.id]["named"] = named
    if json.dumps(entries, sort_keys=True) != before:
        cache.save(entries)  # only a change is written: with nothing to name or look up, nothing is
    return inferred.replace("place_name", NAME_MODEL, oldest, now + timedelta(seconds=1), [r for r in rows if datetime.fromisoformat(r["start"]) >= oldest])


# --- the person's answers ---------------------------------------------------------------------------------------------

def asks_now(p: PlaceSettings, now: datetime) -> bool:
    """The one rule for whether Medra brings its questions about places to the person now (`learning.places.ask`): as
    they come, on the weekly review's day, or never. It never interrupts: a question waits where the person looks."""
    if p.ask == NEVER:
        return False
    if p.ask == WEEKLY:
        return now.isoweekday() == p.review_weekday
    return True


def answer_place(settings: Any, inferred: Any, place_id: str, group: int, answer: dict[str, Any], now: datetime) -> dict[str, Any]:
    """Keeps the person's [answer] about [group] of a place (status `confirmed` with a name, `not_place` or `forgotten`) and
    writes that group's `place_name` row at once, so what Medra knows shows it now. The answer wins over any naming, is kept
    when a provider's content expires, is never sent anywhere, and its kind counts in the ranking of the person's other
    places. A forgotten group leaves the view; once every group is forgotten, what the provider said about the place goes.
    Returns the row written."""
    if answer.get("status") not in ANSWERS:
        raise PlacesError(f"an answer is one of: {', '.join(ANSWERS)}")
    lr = settings.learning
    oldest = datetime.combine(now.date() - timedelta(days=lr.inferred.retention_days), clock_time(), now.tzinfo)
    place = next((pl for pl in places_to_name(inferred, oldest.date(), now.date()) if pl.id == place_id), None)
    if place is None or group not in place.groups:
        raise PlacesError("there is no such place")
    cache = Lookups(lr.dir)
    entries = cache.load()
    entry = entries.setdefault(place_id, {"lat": place.lat, "lon": place.lon})
    accepted = entry.get("accepted") if isinstance(entry.get("accepted"), dict) else {}
    accepted[str(group)] = {**answer, "source": "person", "at": now.isoformat(timespec="seconds")}
    entry["accepted"] = accepted
    if all((accepted.get(str(g)) or {}).get("status") == FORGOTTEN for g in place.groups):
        entry.pop("candidates", None)
        entry.pop("named", None)
    cache.save(entries)
    row = answered_row(place, group, accepted[str(group)])
    kept = [r for r in inferred.read("place_name", oldest.date(), now.date(), NAME_MODEL) if r.get("id") != row["id"] and datetime.fromisoformat(r["start"]) >= oldest]
    inferred.replace("place_name", NAME_MODEL, oldest, now + timedelta(seconds=1), [*kept, row])
    return row
