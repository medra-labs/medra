"""Tiempo, the weather app of its own (apps/tiempo.py, apps/weather.json, parts weather-app.html and weather-widget.html;
docs/DECISIONS.md "Tiempo is an app of its own, apart from Tu día"): what to wear and a card's steps over the whole table
of cases, every place's page, where the person is first and the saved places after it, Medra's line only when the
weather meets the calendar, and the widget at every size in both styles."""

from datetime import datetime, timedelta
from zoneinfo import ZoneInfo

import pytest

from medra.apps.book import AppBook
from medra.apps.live import LiveApps
from medra.apps.tiempo import level_of, meets, tidy_line, wear_of
from medra.check import library_reader
from medra.maker.render import Renderer
from medra.settings import Settings, Wear
from medra.weather_place import saved_places

from tests.test_app_design import FakePictures
from tests.test_home_widget_looks import WALLPAPERS
from tests.test_maker_widgets import THEMES

MADRID = ZoneInfo("Europe/Madrid")
DAY = datetime(2026, 10, 31, 10, 42, tzinfo=MADRID)
NIGHT = datetime(2026, 10, 31, 22, 10, tzinfo=MADRID)


def forecast(place: str, now: datetime, rain_from: int | None = 18, days: int = 10) -> dict:
    """A forecast as tools/weather.fetch_forecast gives it: [days] days of hours from today, a mild day, rain from the
    hour [rain_from] of today until 03:00 (none with None), and `current` at [now]."""
    first = now.date()
    stamps, temps, feels, chance, mm, codes, is_day, wind, gusts, uv, hum, dew = ([] for _ in range(12))
    for d in range(days):
        for h in range(24):
            at = datetime(first.year, first.month, first.day) + timedelta(days=d, hours=h)
            stamps.append(at.strftime("%Y-%m-%dT%H:00"))
            t = 10 + 9 * max(0.0, 1 - abs(h - 15) / 9)
            temps.append(round(t, 1))
            feels.append(round(t - 1, 1))
            wet = rain_from is not None and ((d == 0 and h >= rain_from) or (d == 1 and h < 3))
            chance.append(70 if wet else 5)
            mm.append(0.8 if wet else 0.0)
            codes.append(61 if wet else 2 if 8 <= h < 19 else 1)
            is_day.append(1 if 8 <= h < 19 else 0)
            wind.append(18 if wet else 9)
            gusts.append(35 if wet else 15)
            uv.append(4 if 11 <= h < 16 else 0)
            hum.append(88 if wet else 64)
            dew.append(10)
    i = stamps.index(now.strftime("%Y-%m-%dT%H:00"))
    daily_time = [(first + timedelta(days=d)).isoformat() for d in range(days)]
    return {
        "place": place, "country": "ES", "units": "celsius",
        "current": {"time": now.strftime("%Y-%m-%dT%H:%M"), "temperature_2m": temps[i], "apparent_temperature": feels[i], "weather_code": codes[i], "is_day": is_day[i],
                    "relative_humidity_2m": hum[i], "dew_point_2m": 10, "wind_speed_10m": wind[i], "wind_gusts_10m": gusts[i], "uv_index": uv[i], "precipitation": mm[i]},
        "daily": {"time": daily_time, "weather_code": [61 if d < 2 and rain_from is not None else 2 for d in range(days)], "temperature_2m_max": [19 - d % 3 for d in range(days)],
                  "temperature_2m_min": [10 - d % 2 for d in range(days)], "precipitation_sum": [4.0 if d < 2 else 0 for d in range(days)],
                  "precipitation_probability_max": [70 if d < 2 else 10 for d in range(days)], "uv_index_max": [4, 3] + [5] * (days - 2)},
        "hourly": {"time": stamps, "temperature_2m": temps, "apparent_temperature": feels, "precipitation_probability": chance, "precipitation": mm, "weather_code": codes,
                   "is_day": is_day, "wind_speed_10m": wind, "wind_gusts_10m": gusts, "uv_index": uv, "relative_humidity_2m": hum, "dew_point_2m": dew},
    }


class Places:
    """The forecast of each place by name; an unknown one is not found, one in [fail] raises."""

    def __init__(self, now: datetime, fail: tuple[str, ...] = ()):
        self.now, self.fail, self.calls = now, fail, []

    async def __call__(self, place: str, units: str):
        self.calls.append(place)
        if place in self.fail:
            raise OSError("down")
        names = {"geo:42.30,-8.60": "Redondela", "Redondela": "Redondela", "Vigo": "Vigo"}
        return forecast(names[place], self.now) if place in names else None


def tiempo(tmp_path, now: datetime = DAY, places: str = "Redondela, Vigo", here: str | None = "geo:42.30,-8.60", fail: tuple[str, ...] = (), **settings):
    s = Settings(apps_dir=tmp_path / "apps", agents_dir=tmp_path / "agents", **settings)
    book = AppBook(s, clock=lambda: now)
    app = book.create("weather", {"place": places}, widget=True, lang="es")["id"]
    live = LiveApps(s, book, Places(now, fail), lambda: None, lambda agent: None, {}, None)
    live.here = lambda: here
    return book, live, app


# --- the rules, over their whole tables ------------------------------------------------------------------------------

WEAR = Wear()


@pytest.mark.parametrize(
    ("feels", "chance", "mm", "wind", "items", "why"),
    [
        (24, 0, 0, 5, ["tee"], None),
        (19, 0, 0, 5, ["tee"], None),  # from tee_from on, a t-shirt
        (18.9, 0, 0, 5, ["hoodie"], None),
        (12, 0, 0, 5, ["hoodie"], None),  # jacket_below is not reached
        (11.9, 0, 0, 5, ["hoodie", "jacket"], "cold"),
        (22, 50, 0, 5, ["tee", "jacket"], "rain"),  # rain_percent
        (22, 49, 0.3, 5, ["tee", "jacket"], "rain"),  # rain_mm in an hour
        (22, 49, 0.29, 5, ["tee"], None),
        (15, 0, 0, 30, ["hoodie", "jacket"], "wind"),  # wind_kmh
        (8, 80, 2, 40, ["hoodie", "jacket"], "rain"),  # rain says it before wind and cold
        (8, 0, 0, 40, ["hoodie", "jacket"], "wind"),
        (None, 90, 5, 50, [], None),  # nothing known, nothing said
    ],
)
def test_what_to_wear_is_one_rule_over_feels_like_rain_and_wind(feels, chance, mm, wind, items, why):
    worn = wear_of(feels, chance, mm, wind, WEAR)
    assert (worn["items"], worn["why"], worn["jacket"]) == (items, why, why is not None)


@pytest.mark.parametrize(
    ("card", "value", "steps"),
    [
        ("rain_levels_mm", 0, 0), ("rain_levels_mm", 1, 1), ("rain_levels_mm", 4, 2), ("rain_levels_mm", 40, 5),
        ("wind_levels_kmh", 9, 1), ("wind_levels_kmh", 18, 2), ("wind_levels_kmh", 25, 3), ("wind_levels_kmh", 35, 4), ("wind_levels_kmh", 60, 5),
        ("uv_levels", 0, 1), ("uv_levels", 3, 2), ("uv_levels", 4, 2), ("uv_levels", 7, 3), ("uv_levels", 9, 4), ("uv_levels", 11, 5),
        ("humidity_levels", 10, 0), ("humidity_levels", 64, 3), ("humidity_levels", 88, 4), ("humidity_levels", 100, 5),
        ("uv_levels", None, 0),
    ],
)
def test_every_card_lights_its_steps_by_its_own_levels(card, value, steps):
    assert level_of(value, getattr(Settings().weather_app, card)) == steps


def test_saved_places_are_read_as_the_person_wrote_them():
    assert saved_places("Redondela, Vigo") == ["Redondela", "Vigo"]
    assert saved_places("Vigo; vigo\nSantiago de Compostela, ") == ["Vigo", "Santiago de Compostela"]
    assert saved_places("") == [] and saved_places(None) == []
    assert saved_places("a, b, c", 2) == ["a", "b"]


def test_the_line_is_tidied_to_one_line_of_whole_words():
    assert tidy_line('"Llueve desde las 18:00.\n"', 160) == "Llueve desde las 18:00."
    assert tidy_line("una dos tres cuatro", 12) == "una dos…"


# --- the pages ------------------------------------------------------------------------------------------------------


@pytest.mark.anyio
async def test_where_the_person_is_comes_first_and_a_saved_place_of_the_same_name_is_left_out(tmp_path):
    book, live, app = tiempo(tmp_path)
    summary = (await live.get(app))["data"]["summary"]
    assert [(p["place"], p["here"]) for p in summary["places"]] == [("Redondela", True), ("Vigo", False)]
    assert live.forecast.calls == ["geo:42.30,-8.60", "Redondela", "Vigo"]
    # The old keys still speak of the first place, for every reader of the weather app.
    assert summary["place"] == "Redondela" and summary["now_text"]


@pytest.mark.anyio
async def test_a_page_has_every_piece_in_order_by_day(tmp_path):
    book, live, app = tiempo(tmp_path)
    page = (await live.get(app))["data"]["summary"]["places"][0]
    assert page["updated_text"] == "Actualizado 10:42" and not page["night"] and page["sky"] == "partly-day"
    assert (page["now_text"], page["high_text"], page["low_text"]) == ("14°", "19°", "10°") and page["feels_text"] == "Sensación de 13°"
    assert page["condition_text"] == "Algo nuboso"
    # What to wear: the rest of this morning, the afternoon (rain from 18:00) and the evening.
    assert [(w["period_text"], w["label"], w["why"]) for w in page["wear"]] == [("mañana", "Sudadera", "13°"), ("tarde", "+ chaqueta", "lluvia"), ("noche", "+ chaqueta", "lluvia")]
    # The next 24 hours from the current one: a temperature every three, an hour named every six, rain bars from 18:00.
    hours = page["hours"]
    assert len(hours) == 24 and hours[0]["label"] == "ahora" and [h["label"] for h in hours if h["axis"]] == ["ahora", "16", "22", "04"]
    assert [h["label"] for h in hours if h["bar"]][:2] == ["18", "19"] and sum(h["show_temp"] for h in hours) == 8
    cards = page["cards"]
    assert (cards["rain"]["value"], cards["rain"]["level"], cards["rain"]["note"]) == ("7,2 mm", 3, "desde las 18:00")
    assert (cards["wind"]["value"], cards["wind"]["level"], cards["wind"]["note"]) == ("9 km/h", 1, "muy flojo")
    assert (cards["uv"]["title"], cards["uv"]["value"], cards["uv"]["note"]) == ("UV", "0", "bajo")
    assert (cards["humidity"]["value"], cards["humidity"]["level"], cards["humidity"]["note"]) == ("64 %", 3, "rocío 10°")
    days = page["days"]
    assert len(days) == 10 and days[0]["label"] == "Hoy" and days[1]["label"] == "dom" and days[0]["rain"] == "70 %" and days[3]["rain"] == ""


@pytest.mark.anyio
async def test_the_same_pieces_at_night_speak_of_the_night_and_tomorrow(tmp_path):
    book, live, app = tiempo(tmp_path, NIGHT)
    page = (await live.get(app))["data"]["summary"]["places"][0]
    assert page["night"] and page["sky"] == "rain-night" and page["condition_text"] == "Lluvia"
    assert [w["period_text"] for w in page["wear"]] == ["noche", "mañana", "tarde"]
    assert page["cards"]["rain"]["note"] == "hasta las 03:00"
    assert page["cards"]["wind"]["note"] == "flojo · rachas 35"
    assert (page["cards"]["uv"]["title"], page["cards"]["uv"]["value"]) == ("UV mañana", "3")
    assert set(page) == set((await live.get(app))["data"]["summary"]["places"][1])


@pytest.mark.anyio
async def test_a_place_that_fails_keeps_its_last_forecast_and_one_not_found_is_left_out(tmp_path):
    book, live, app = tiempo(tmp_path, places="Vigo, Atlantis")
    first = (await live.get(app))["data"]["summary"]["places"]
    assert [p["place"] for p in first] == ["Redondela", "Vigo"]
    live.forecast.fail = ("Vigo",)
    await live.refresh(app, force=True)
    again = book.get(app)["data"]["summary"]["places"]
    assert [(p["place"], p["failed"]) for p in again] == [("Redondela", False), ("Vigo", True)]


@pytest.mark.anyio
async def test_a_new_place_is_read_at_once_and_with_none_the_app_asks_for_one(tmp_path):
    book, live, app = tiempo(tmp_path, places="", here=None)
    shown = await live.get(app)
    assert shown["data"]["summary"]["places"] == [] and shown["data"]["summary"]["status_text"].startswith("Añade un sitio")
    assert "Sandbox" in shown["program"]
    book.update(app, {"place": "Vigo"})
    assert [p["place"] for p in (await live.get(app))["data"]["summary"]["places"]] == ["Vigo"]


@pytest.mark.anyio
async def test_where_the_person_is_can_be_turned_off(tmp_path):
    book, live, app = tiempo(tmp_path, weather_app={"here_sources": []})
    assert [p["here"] for p in (await live.get(app))["data"]["summary"]["places"]] == [False, False]


# --- Medra's line ---------------------------------------------------------------------------------------------------


def event(title: str, start: datetime, hours: float = 1, all_day: bool = False) -> dict:
    return {"id": title, "title": title, "start": start.isoformat(), "end": (start + timedelta(hours=hours)).isoformat(), "all_day": all_day}


@pytest.mark.parametrize(
    ("events", "found"),
    [
        ([event("Gimnasio", DAY.replace(hour=20, minute=30))], "rain from"),  # it rains from 18:00
        ([event("Clase", DAY.replace(hour=12))], None),  # dry, mild and calm
        ([event("Viaje", DAY.replace(hour=20), all_day=True)], None),  # a whole day says nothing of an hour
        ([event("Luego", DAY + timedelta(hours=30))], None),  # past line_hours
        ([], None),
    ],
)
def test_the_line_speaks_only_when_the_weather_meets_an_event(events, found):
    facts = meets(events, forecast("Redondela", DAY), DAY, Settings().weather_app)
    assert (facts is None) if found is None else (found in facts and "Gimnasio" in facts)


@pytest.mark.anyio
async def test_the_line_is_written_once_for_what_it_meets_and_can_be_turned_off(tmp_path):
    book, live, app = tiempo(tmp_path)
    asked = []

    async def writer(prompt):
        asked.append(prompt)
        return "Esta tarde llueve desde las 18:00; vuelves del gimnasio a las 21:30."

    live.calendar = lambda first, last: [event("Gimnasio", DAY.replace(hour=20, minute=30))]
    live.line_writer = writer
    page = (await live.get(app))["data"]["summary"]["places"]
    assert page[0]["line"].startswith("Esta tarde llueve") and page[1]["line"] == ""
    assert "language with the code es" in asked[0] and "Gimnasio" in asked[0]
    await live.refresh(app, force=True)
    assert len(asked) == 1  # the same event and weather: the line is kept, no new call
    live.calendar = lambda first, last: []
    await live.refresh(app, force=True)
    assert book.get(app)["data"]["summary"]["places"][0]["line"] == ""
    off, live_off, app_off = tiempo(tmp_path / "off", weather_app={"line": False})
    live_off.calendar, live_off.line_writer = live.calendar, writer
    assert (await live_off.get(app_off))["data"]["summary"]["places"][0]["line"] == ""


# --- the widget, at every size and in both styles -------------------------------------------------------------------

SIZES = {"4x2": [350, 170], "4x1": [350, 80], "2x2": [170, 170], "2x1": [170, 80], "4x4": [350, 350]}
needs_reader = pytest.mark.skipif(library_reader(Settings()) is None, reason="the library's reader needs Node and its bundle")


@pytest.mark.anyio
async def test_each_widget_has_its_own_style_written_into_its_part(tmp_path):
    book, live, app = tiempo(tmp_path)
    shown = await live.get(app)
    assert shown["widgets"][0]["background"] is False and shown["widget_written"]
    assert shown["widgets"][0]["program"].startswith('$style = "bare"')
    sky = book.change_widget(app, "main", {"background": True})
    assert sky["widgets"][0]["program"].startswith('$style = "sky"') and sky["widget_program"].startswith('$style = "sky"')
    # The part is the same for both: a new style never makes the part again on the home.
    assert sky["widgets"][0]["program"].split("\n", 1)[1] == shown["widgets"][0]["program"].split("\n", 1)[1]


@pytest.mark.parametrize("background", [False, True])
def test_every_kind_of_widget_gets_its_style_through_one_rule(tmp_path, background):
    """A Tiempo widget, a filled app's (Tu día) and one with no app of its own: each row goes through widgets.styled."""
    s = Settings(apps_dir=tmp_path / "apps", agents_dir=tmp_path / "agents")
    book = AppBook(s)
    ids = [
        book.create("weather", {}, widget=True, lang="es")["id"],
        book.create("filled", {"what": "Tu día"}, widget=True, lang="es")["id"],
        book.make_widget("greeting", "Saludo", "es")["id"],
    ]
    for app in ids:
        book.change_widget(app, "main", {"background": background})
        extra = book.add_widget(app, '$style = "{widget_style}"\nroot = Reply([t])\nt = Text("x")')
        for row in book.get(app)["widgets"]:
            assert "{widget_style}" not in (row["program"] or "")
        assert any(r["program"].startswith(f'$style = "{"sky" if r["background"] else "bare"}"') for r in extra["widgets"][1:])


@needs_reader
@pytest.mark.anyio
@pytest.mark.parametrize("style", ["bare", "sky"])
@pytest.mark.parametrize("now", [DAY, NIGHT], ids=["day", "night"])
async def test_the_widget_fits_every_size_in_both_styles(tmp_path, style, now):
    book, live, app = tiempo(tmp_path / "book", now)
    await live.get(app)
    shown = book.change_widget(app, "main", {"background": style == "sky"})
    program = shown["widgets"][0]["program"]
    context = {"app": {"id": app, "name": shown["name"]}, "data": shown["data"], "words": shown["words"], "vars": {}}
    settings = Settings(app_maker_widget_sizes=SIZES)
    folder = tmp_path / "shots"
    folder.mkdir(parents=True, exist_ok=True)
    renderer = Renderer(settings, folder, pictures=FakePictures())
    if not renderer.available:
        pytest.skip("no headless browser on this machine")
    verdict = library_reader(settings)(program)
    renders = await renderer.widget(verdict.get("tree"), verdict.get("state") or {}, shown["name"], "es", context, [], WALLPAPERS if style == "bare" else None)
    assert sorted((r.name, r.theme) for r in renders) == sorted((f"widget-{s}", t) for s in SIZES for t in THEMES)
    for r in renders:
        w = r.report.get("widget") or {}
        parts = r.report.get("parts") or []
        measures = [part.get("measure") or {} for part in parts]
        where = (r.name, r.theme)
        assert r.error is None and r.path is not None, (where, r.error)
        assert not w.get("empty") and w.get("cut") == [], (where, w)
        assert [c for m in measures for c in m.get("cut") or []] == [], (where, measures)
        assert [o for m in measures for o in m.get("overlap") or []] == [], (where, measures)
        assert [f for part in parts for f in part.get("faults") or []] == [], where


@needs_reader
@pytest.mark.anyio
async def test_the_app_draws_its_screen_with_no_fault(tmp_path):
    book, live, app = tiempo(tmp_path / "book", NIGHT)
    shown = await live.get(app)
    settings = Settings()
    folder = tmp_path / "shots"
    folder.mkdir(parents=True, exist_ok=True)
    renderer = Renderer(settings, folder, pictures=FakePictures())
    if not renderer.available:
        pytest.skip("no headless browser on this machine")
    verdict = library_reader(settings)(shown["program"])
    context = {"app": {"id": app, "name": shown["name"]}, "data": shown["data"], "words": shown["words"], "params": shown["params"], "vars": {}}
    renders, info = await renderer.screen(verdict.get("tree"), verdict.get("state") or {}, context, [], shown["name"])
    assert info["full_screen_part"]
    for r in renders:
        assert r.error is None and [f for part in r.report.get("parts") or [] for f in part.get("faults") or []] == [], (r.theme, r.report)
