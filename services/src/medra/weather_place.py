"""Where the weather is looked up, for every use of it: the routines' weather read (wake/reads.py) and the weather Tu
día draws first (apps/day_weather.py). One function, `resolve`, goes through the sources in `weather_place.sources`, and
the first that knows a place gives it:

- `setting`: `morning.place`, a town the person wrote.
- `home`: the home Medra learned from their places (learning/naming.py names it, learning/visits.py finds it), when the
  person confirmed it or its place is at least `weather_place.home_confidence` sure.
- `last_location`: the phone's last reported position (the `points` signal, or a `location` visit that kept its
  coordinates), no older than `weather_place.last_hours`.
- `weather_app`: the place of the person's weather app.

A place from coordinates is rounded to `weather_place.round_degrees` and written as a geo URI (RFC 5870, `geo:42.25,-8.7`),
which the forecast reads without asking a town by name (tools/weather.py). A town is a plain name. The exact position
never leaves the server.
"""

import logging
import re
from collections.abc import Callable, Iterable
from datetime import datetime, timedelta
from typing import Any

log = logging.getLogger("medra")

GEO = re.compile(r"^geo:(-?\d{1,2}(?:\.\d+)?),(-?\d{1,3}(?:\.\d+)?)$")

# A source gives a place (a town, or a geo URI) or None.
Source = Callable[[], str | None]


def geo(lat: float, lon: float, step: float) -> str:
    """[lat], [lon] rounded to [step] degrees, as a geo URI."""
    decimals = len(f"{step:g}".partition(".")[2])

    def snap(value: float) -> str:
        return f"{round(round(value / step) * step, decimals):.{decimals}f}"

    return f"geo:{snap(lat)},{snap(lon)}"


def coordinates(place: str) -> tuple[float, float] | None:
    """The coordinates of a geo URI, or None for a town's name."""
    found = GEO.match(place.strip())
    if not found:
        return None
    lat, lon = float(found.group(1)), float(found.group(2))
    return (lat, lon) if -90 <= lat <= 90 and -180 <= lon <= 180 else None


def resolve(order: Iterable[str], sources: dict[str, Source]) -> tuple[str, str] | None:
    """The first place a source in [order] gives, with the source's name; None when none knows one. A source that fails
    is passed over."""
    for name in order:
        source = sources.get(name)
        if source is None:
            continue
        try:
            found = source()
        except Exception:
            log.warning("the weather's place from %s could not be read", name, exc_info=True)
            continue
        if isinstance(found, str) and found.strip():
            return found.strip(), name
    return None


def learned_home(name_rows: Iterable[dict[str, Any]], place_rows: Iterable[dict[str, Any]], confidence: float, step: float) -> str | None:
    """The learned home as a rounded geo URI: a place named as home (the person confirmed it, or Medra asks about it as a
    home because they spend the night there), whose place row is at least [confidence] sure unless it was confirmed. With
    more than one, the most visited."""
    homes: dict[str, bool] = {}
    for r in name_rows:
        value = r.get("value") or {}
        if r.get("state", "inferred") != "inferred" or not value.get("place"):
            continue
        confirmed = value.get("status") == "confirmed" and value.get("category") == "home"
        asked = value.get("why") == "home" and value.get("status") != "confirmed"
        if confirmed or asked:
            homes[str(value["place"])] = homes.get(str(value["place"]), False) or confirmed
    best: tuple[int, float, float] | None = None
    for r in place_rows:
        value = r.get("value") or {}
        place = str(value.get("place") or "")
        if r.get("state", "inferred") != "inferred" or place not in homes:
            continue
        lat, lon = value.get("lat"), value.get("lon")
        if not isinstance(lat, int | float) or not isinstance(lon, int | float):
            continue
        if not homes[place] and float(r.get("confidence") or 0) < confidence:
            continue
        visits = int(value.get("visits") or 0)
        if best is None or visits > best[0]:
            best = (visits, float(lat), float(lon))
    return geo(best[1], best[2], step) if best else None


def saved_places(value: Any, limit: int | None = None) -> list[str]:
    """The places a person saved in a weather app's `place`, as they wrote them ("Redondela, Vigo"): one per comma, semicolon
    or line, each once whatever its case, at most [limit]."""
    out: list[str] = []
    for name in re.split(r"[,;\n]", str(value or "")):
        name = name.strip()
        if name and name.casefold() not in {o.casefold() for o in out}:
            out.append(name)
    return out[:limit] if limit else out


def last_location(rows: Iterable[dict[str, Any]], now: datetime, hours: float, step: float) -> str | None:
    """The newest position among [rows] (points with `at`, or location visits with `end` that kept their coordinates),
    no older than [hours], as a rounded geo URI."""
    newest: tuple[datetime, float, float] | None = None
    for r in rows:
        lat, lon = r.get("lat"), r.get("lon")
        if not isinstance(lat, int | float) or not isinstance(lon, int | float):
            continue
        try:
            at = datetime.fromisoformat(str(r.get("at") or r.get("end")))
        except ValueError:
            continue
        if at.tzinfo is None and now.tzinfo is not None:
            at = at.replace(tzinfo=now.tzinfo)
        if now - at > timedelta(hours=hours) or at > now + timedelta(minutes=5):
            continue
        if newest is None or at > newest[0]:
            newest = (at, float(lat), float(lon))
    return geo(newest[1], newest[2], step) if newest else None
