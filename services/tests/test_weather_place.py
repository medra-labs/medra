"""Where the weather is looked up (medra/weather_place.py): one function over every source, in the order the settings
give, for the routines' weather read and Tu día alike."""

from datetime import datetime, timedelta
from zoneinfo import ZoneInfo

import httpx
import pytest

from medra.settings import Settings, WeatherPlace
from medra.tools.weather import forecaster
from medra.weather_place import coordinates, geo, last_location, learned_home, resolve

NOW = datetime(2026, 10, 29, 23, 30, tzinfo=ZoneInfo("Europe/Madrid"))
ORDER = Settings().weather_place.sources


def home_name(place="p1", **value) -> dict:
    return {"id": f"place_name.{place}.0", "value": {"place": place, "group": 0, "status": "ask", "why": "home", "category": "work", **value}, "confidence": 0.2}


def place_row(place="p1", lat=42.2363, lon=-8.7124, confidence=0.97, visits=4) -> dict:
    return {"id": f"place.{place}", "value": {"place": place, "lat": lat, "lon": lon, "visits": visits}, "confidence": confidence}


def point(minutes_ago: float, lat=42.2311, lon=-8.7302) -> dict:
    return {"at": (NOW - timedelta(minutes=minutes_ago)).isoformat(), "lat": lat, "lon": lon, "accuracy_m": 20}


# Every source, alone and with the ones before it empty or failing: the first that knows a place gives it.
def failing():
    raise OSError("unreadable")


TABLE = [
    ({"setting": "Vigo", "home": "geo:42.25,-8.7", "last_location": "geo:40.4,-3.7", "weather_app": "Lugo"}, ("Vigo", "setting")),
    ({"setting": None, "home": "geo:42.25,-8.7", "last_location": "geo:40.4,-3.7", "weather_app": "Lugo"}, ("geo:42.25,-8.7", "home")),
    ({"setting": "  ", "home": None, "last_location": "geo:40.4,-3.7", "weather_app": "Lugo"}, ("geo:40.4,-3.7", "last_location")),
    ({"setting": None, "home": failing, "last_location": None, "weather_app": "Lugo"}, ("Lugo", "weather_app")),
    ({"setting": None, "home": None, "last_location": None, "weather_app": None}, None),
]


@pytest.mark.parametrize(("given", "wanted"), TABLE)
def test_the_first_source_that_knows_a_place_gives_it(given, wanted):
    sources = {name: (value if callable(value) else (lambda v=value: v)) for name, value in given.items()}
    assert resolve(ORDER, sources) == wanted


def test_the_order_is_the_persons():
    sources = {"setting": lambda: None, "home": lambda: "geo:42.25,-8.7", "weather_app": lambda: "Lugo"}
    assert resolve(["weather_app", "home"], sources) == ("Lugo", "weather_app")
    assert ORDER == ["setting", "home", "last_location", "weather_app"]


def test_a_place_from_coordinates_is_rounded_and_read_back():
    assert geo(42.2363, -8.7124, 0.05) == "geo:42.25,-8.70"
    assert geo(42.2363, -8.7124, 0.1) == "geo:42.2,-8.7"
    assert coordinates("geo:42.25,-8.70") == (42.25, -8.7)
    assert coordinates("Vigo") is None and coordinates("geo:120,0") is None


def test_the_learned_home_is_a_home_its_place_is_sure_of():
    # Jose's shape on 2026-10-29: p1 asked about as a home (a café near it ranked first), its place 0.97 sure.
    assert learned_home([home_name()], [place_row(), place_row("p2", 42.3, -8.6)], 0.6, 0.05) == "geo:42.25,-8.70"
    # A home whose place is unsure is not used, unless the person confirmed it.
    assert learned_home([home_name()], [place_row(confidence=0.4)], 0.6, 0.05) is None
    confirmed = home_name(status="confirmed", category="home", why=None)
    assert learned_home([confirmed], [place_row(confidence=0.4)], 0.6, 0.05) == "geo:42.25,-8.70"
    # No place named as home, or a home with no coordinates: none.
    assert learned_home([home_name(why="unsure")], [place_row()], 0.6, 0.05) is None
    assert learned_home([home_name()], [{"value": {"place": "p1"}, "confidence": 1.0}], 0.6, 0.05) is None
    # Two homes: the most visited.
    two = [home_name(), home_name("p3")]
    assert learned_home(two, [place_row(visits=2), place_row("p3", 40.41, -3.70, visits=9)], 0.6, 0.05) == "geo:40.40,-3.70"


def test_the_last_location_is_the_newest_recent_one():
    rows = [point(600, 40.41, -3.70), point(30), {"start": "x", "end": NOW.isoformat(), "place": "p1"}]
    assert last_location(rows, NOW, 72, 0.05) == "geo:42.25,-8.75"
    # A location visit that kept its coordinates counts too.
    visit = {"place": "p1", "start": (NOW - timedelta(hours=1)).isoformat(), "end": (NOW - timedelta(minutes=5)).isoformat(), "lat": 40.41, "lon": -3.70}
    assert last_location([point(30), visit], NOW, 72, 0.05) == "geo:40.40,-3.70"
    assert last_location([point(73 * 60)], NOW, 72, 0.05) is None
    assert last_location([], NOW, 72, 0.05) is None


@pytest.mark.anyio
async def test_a_place_from_coordinates_is_not_geocoded_and_its_town_is_named_once():
    asked: list[str] = []

    def answer(request: httpx.Request) -> httpx.Response:
        asked.append(request.url.host)
        if "nominatim" in request.url.host:
            assert request.headers["user-agent"] == WeatherPlace().user_agent
            assert request.url.params["lat"] == "42.25" and request.url.params["zoom"] == "10"
            return httpx.Response(200, json={"name": "Vigo", "address": {"city": "Vigo", "country": "España"}})
        assert "geocoding" not in request.url.host
        return httpx.Response(200, json={"current": {"temperature_2m": 12}, "daily": {}, "hourly": {}})

    fetch = forecaster(transport=httpx.MockTransport(answer), language="es")
    first = await fetch("geo:42.25,-8.70", "celsius")
    second = await fetch("geo:42.25,-8.70", "celsius")
    assert first["place"] == second["place"] == "Vigo"
    assert asked.count("nominatim.openstreetmap.org") == 1 and asked.count("api.open-meteo.com") == 2


@pytest.mark.anyio
async def test_a_town_that_cannot_be_named_still_has_its_weather():
    def answer(request: httpx.Request) -> httpx.Response:
        if "nominatim" in request.url.host:
            return httpx.Response(503)
        return httpx.Response(200, json={"current": {"temperature_2m": 12}, "daily": {}, "hourly": {}})

    found = await forecaster(transport=httpx.MockTransport(answer))("geo:42.25,-8.70", "celsius")
    assert found["place"] == "" and found["current"]["temperature_2m"] == 12
    off = await forecaster(transport=httpx.MockTransport(answer), naming=WeatherPlace(reverse_url=""))("geo:42.25,-8.70", "celsius")
    assert off["place"] == ""
