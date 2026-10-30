"""The home's default widgets drawn as the phone draws them (apps/home.py, apps/parts/home-*.html, filled-widget.html), at
every size the home places them at, light and dark, with data shaped like Jose's: nothing cut in half, nothing drawn over
anything else, and something shown beyond a label. His "Conversaciones recientes" at one row showed its first row cut
through the middle, with "Ver todo" under it."""

import base64
import struct
import zlib
from datetime import datetime, timedelta
from zoneinfo import ZoneInfo

import pytest

from medra.apps.book import AppBook
from medra.apps.home import HomeDefaults
from medra.check import library_reader
from medra.maker.render import Renderer
from medra.settings import Home, Settings
from medra.wake.routines import RoutineBook

from tests.test_app_design import FakePictures
from tests.test_maker_widgets import THEMES

# The sizes the home places its default widgets at: the whole width, one to four rows. Jose's Tu día and recent
# conversations are one row, from the old blocks.
HOME_SIZES = {"one-row": [350, 80], "two-rows": [350, 170], "three-rows": [350, 260], "four-rows": [350, 350]}
SETTINGS = Settings(app_maker_widget_sizes=HOME_SIZES)

needs_reader = pytest.mark.skipif(library_reader(Settings()) is None, reason="the library's reader needs Node and its bundle")

AGENTS = [{"id": "general", "name": "Medra", "icon": "sparkles", "state": "active", "state_text": "Agente general"}, {"id": "gym", "name": "Entreno", "icon": "dumbbell", "state": "idle", "state_text": "Esperando"}]
RECENT = [{"id": "c1", "title": "Dato curioso del día"}, {"id": "c2", "title": "El tiempo en Vigo"}, {"id": "c3", "title": "Plan de entreno"}]

# Tu día as Jose's server gave it on 2026-10-28 at night: the morning's line, old now.
DAY_STALE = {
    "state": "stale", "status_text": "De esta mañana", "line": "Buenos días, Jose. Día tranquilo y fresquito por Vigo.",
    "sections": [{"key": "summary", "title": "", "kind": "line", "text": "Buenos días, Jose. Día tranquilo y fresquito por Vigo."}],
}


def book(tmp_path, agents=AGENTS, recent=RECENT) -> AppBook:
    b = AppBook(Settings(apps_dir=tmp_path / "apps", agents_dir=tmp_path / "agents"))
    b.sources = {"agents": lambda: agents, "recent": lambda: recent}
    return b


def drawn(b: AppBook, app_id: str, summary: dict | None = None) -> tuple[str, dict]:
    """The widget's program as the phone gets it, and what its part reads (the app, its data)."""
    got = b.get(app_id)
    data = dict(got["data"])
    if summary is not None:
        data["summary"] = summary
    return got["widgets"][0]["program"], {"app": {"id": app_id, "name": got["name"]}, "data": data, "vars": {}}


def kinds(b: AppBook) -> dict[str, tuple[str, dict]]:
    """Every default widget of the home, each kind with the data it can have."""
    out = {}
    names = {"greeting": "Saludo", "ask": "Pregunta", "agents": "Tus agentes", "recent": "Conversaciones recientes"}
    for source, name in names.items():
        out[source] = drawn(b, b.make_widget(source, name, "es")["id"])
    day = b.create("filled", {"what": "Tu día"}, widget=True, lang="es", strict=True)["id"]
    out["day-waiting"] = drawn(b, day)
    out["day-stale"] = drawn(b, day, DAY_STALE)
    return out


async def render(folder, program: str, context: dict) -> list:
    folder.mkdir(parents=True, exist_ok=True)
    renderer = Renderer(SETTINGS, folder, pictures=FakePictures())
    if not renderer.available:
        pytest.skip("no headless browser on this machine")
    verdict = library_reader(SETTINGS)(program)
    assert verdict is not None and verdict.get("tree")
    return await renderer.widget(verdict.get("tree"), verdict.get("state") or {}, context["app"]["name"], "es", context, [])


def fits(renders: list, words_alone: bool = False) -> None:
    """Every size in both themes is drawn with nothing cut and nothing over anything else, and shows something beyond a
    label ([words_alone]: the greeting is only its words)."""
    assert sorted((r.name, r.theme) for r in renders) == sorted((f"widget-{s}", t) for s in HOME_SIZES for t in THEMES)
    for r in renders:
        w = r.report.get("widget") or {}
        parts = r.report.get("parts") or []
        measures = [part.get("measure") or {} for part in parts]
        where = (r.name, r.theme)
        assert r.error is None and r.path is not None, (where, r.error)
        assert words_alone or not w.get("empty"), (where, w)
        assert w.get("cut") == [], (where, w)
        assert [c for m in measures for c in m.get("cut") or []] == [], where
        assert [o for m in measures for o in m.get("overlap") or []] == [], where
        assert [f for part in parts for f in part.get("faults") or []] == [], where


@needs_reader
@pytest.mark.anyio
@pytest.mark.parametrize("kind", ["greeting", "ask", "agents", "recent", "day-waiting", "day-stale"])
async def test_every_default_widget_fits_every_size_the_home_places_it_at(tmp_path, kind):
    program, context = kinds(book(tmp_path / "book"))[kind]
    fits(await render(tmp_path / "shots", program, context), words_alone=kind == "greeting")


@needs_reader
@pytest.mark.anyio
@pytest.mark.parametrize("source", ["agents", "recent"])
async def test_a_list_with_nothing_in_it_says_so_at_every_size(tmp_path, source):
    b = book(tmp_path / "book", agents=[], recent=[])
    program, context = drawn(b, b.make_widget(source, "Lista", "es")["id"])
    fits(await render(tmp_path / "shots", program, context))


# Many agents and conversations, more than any home size holds.
MANY_AGENTS = [{"id": f"a{i}", "name": f"Agente {i}", "icon": "bot", "state": "idle", "state_text": "Esperando"} for i in range(20)]
MANY_RECENT = [{"id": f"c{i}", "title": f"Conversación número {i}"} for i in range(20)]
# The home's sizes, and a row as the phone draws one (a 6-row page on a 480 dpi phone with Medra's bar: about 96 dp).
LIST_SIZES = {**HOME_SIZES, "phone-one-row": [350, 96], "phone-two-rows": [350, 192]}
LIST_SETTINGS = Settings(app_maker_widget_sizes=LIST_SIZES)
# The most a list may leave empty under its last row: its padding and part of a row, never a row it could have shown.
LIST_FOOT_DP = 24


@needs_reader
@pytest.mark.anyio
@pytest.mark.parametrize("source", ["agents", "recent"])
async def test_a_long_list_fills_its_widget_at_every_size(tmp_path, source):
    """Polish 2026-10-29: "Tus agentes" and "Conversaciones recientes" showed one row in two cells with an empty strip
    under it. At every size the rows that fit share the list's height: nothing cut, and no room for a row left unused."""
    s = Settings(apps_dir=tmp_path / "book" / "apps", agents_dir=tmp_path / "book" / "agents", home=Home(recent_max=len(MANY_RECENT)))
    b = AppBook(s)
    b.sources = {"agents": lambda: MANY_AGENTS, "recent": lambda: MANY_RECENT}
    program, context = drawn(b, b.make_widget(source, "Lista", "es")["id"])
    folder = tmp_path / "shots"
    folder.mkdir(parents=True, exist_ok=True)
    renderer = Renderer(LIST_SETTINGS, folder, pictures=FakePictures())
    if not renderer.available:
        pytest.skip("no headless browser on this machine")
    verdict = library_reader(LIST_SETTINGS)(program)
    renders = await renderer.widget(verdict.get("tree"), verdict.get("state") or {}, context["app"]["name"], "es", context, [])
    assert sorted(r.name for r in renders) == sorted(f"widget-{s}" for s in LIST_SIZES for _ in THEMES)
    for r in renders:
        measures = [part.get("measure") or {} for part in r.report.get("parts") or []]
        where = (r.name, r.theme)
        assert (r.report.get("widget") or {}).get("cut") == [], where
        assert [c for m in measures for c in m.get("cut") or []] == [], where
        feet = [m["foot"] for m in measures if m.get("foot") is not None]
        assert feet and max(feet) <= LIST_FOOT_DP, (where, feet)


# --- Tu día with the weather first, over the wallpaper (apps/parts/filled-weather.html) -------------------------------

# Tu día is placed at any size: the home's full width at one to four rows, and two cells across at one and two rows.
DAY_SIZES = {**HOME_SIZES, "two-by-one": [170, 80], "two-by-two": [170, 170]}
DAY_SETTINGS = Settings(app_maker_widget_sizes=DAY_SIZES)
MADRID = ZoneInfo("Europe/Madrid")
# Like the prototype (docs/mockups/interactions/tu-dia.html, E and F): Vigo at 23:30, clear, rain early tomorrow.
NIGHT = datetime(2026, 10, 29, 23, 30, tzinfo=MADRID)
LINE = "Mañana a las 19:00 toca pierna, y te queda medio litro de agua."


def vigo(day: datetime = NIGHT) -> dict:
    """A forecast as tools/weather.fetch_forecast gives it, for today and tomorrow in Vigo."""
    first, second = day.date(), day.date() + timedelta(days=1)
    stamps = [f"{d.isoformat()}T{h:02d}:00" for d in (first, second) for h in range(24)]
    temps = [13 - abs(h - 15) / 3 for h in range(24)] + [12 - abs(h - 15) / 3 for h in range(24)]
    chance = [5] * 24 + [70 if h < 8 else 60 if h < 11 else 10 for h in range(24)]
    codes = [0] * 24 + [3, 3, 3, 61, 61, 61, 61, 61, 80, 80, 80, 2] + [2] * 12
    is_day = [1 if 8 <= h < 19 else 0 for h in range(24)] * 2
    return {
        "place": "Vigo", "country": "ES", "units": "celsius",
        "current": {"temperature_2m": 12.2, "weather_code": 0, "is_day": 0},
        "daily": {"time": [first.isoformat(), second.isoformat()], "weather_code": [0, 61], "temperature_2m_max": [16.1, 14.4], "temperature_2m_min": [9.2, 8.7], "precipitation_sum": [0.0, 3.1], "precipitation_probability_max": [5, 70]},
        "hourly": {"time": stamps, "temperature_2m": temps, "precipitation_probability": chance, "weather_code": codes, "is_day": is_day},
    }


def wallpaper(top: tuple[int, int, int], bottom: tuple[int, int, int], glow: tuple[int, int, int], size: int = 120) -> str:
    """A wallpaper as a data: URL: a vertical gradient with a soft glow, drawn here so the test needs no picture."""
    rows = []
    for y in range(size):
        row = bytearray([0])
        for x in range(size):
            t = y / (size - 1)
            g = max(0.0, 1 - ((x - size * 0.75) ** 2 + (y - size * 0.2) ** 2) ** 0.5 / (size * 0.6))
            row += bytes(min(255, int(top[i] * (1 - t) + bottom[i] * t + glow[i] * g * 0.5)) for i in range(3))
        rows.append(bytes(row))

    def chunk(kind: bytes, data: bytes) -> bytes:
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xFFFFFFFF)

    png = b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", size, size, 8, 2, 0, 0, 0)) + chunk(b"IDAT", zlib.compress(b"".join(rows))) + chunk(b"IEND", b"")
    return "data:image/png;base64," + base64.b64encode(png).decode()


# A light wallpaper under the light theme and a dark one under the dark, as Medra's own wallpapers follow the theme.
WALLPAPERS = {"light": wallpaper((214, 228, 240), (236, 226, 212), (255, 244, 220)), "dark": wallpaper((22, 30, 48), (8, 9, 12), (40, 56, 90))}


def day_book(tmp_path, now: datetime = NIGHT) -> tuple[AppBook, str]:
    """A home's Tu día made as a new home makes it (weather first, no background), with the clock at [now]."""
    s = Settings(apps_dir=tmp_path / "apps", agents_dir=tmp_path / "agents", wake_dir=tmp_path / "wakes")
    b = AppBook(s, clock=lambda: now)
    home = HomeDefaults(s, b, RoutineBook(s))
    return b, home.ensure("es")["day"]


def day_summary(b: AppBook, app_id: str, line: str | None = LINE, state: str = "current", forecast: dict | None = None) -> dict:
    """What Tu día's widget reads: the forecast kept for it, and the routine's line as a fill gives it."""
    if forecast is not None:
        b.save_snapshot(app_id, {"made_at": NIGHT.replace(minute=25).isoformat(timespec="seconds"), "asked": "Vigo", "forecast": forecast})
    summary = b.filled_summary(b.instance(app_id))
    if line is not None:
        summary.update({"state": state, "line": line, "status_text": "De esta mañana" if state == "stale" else "Actualizado a las 07:30"})
    return summary


async def render_day(folder, program: str, context: dict) -> list:
    folder.mkdir(parents=True, exist_ok=True)
    renderer = Renderer(DAY_SETTINGS, folder, pictures=FakePictures())
    if not renderer.available:
        pytest.skip("no headless browser on this machine")
    verdict = library_reader(DAY_SETTINGS)(program)
    assert verdict is not None and verdict.get("tree")
    return await renderer.widget(verdict.get("tree"), verdict.get("state") or {}, context["app"]["name"], "es", context, [], WALLPAPERS)


# The most Tu día may leave empty under what it shows at two rows: its padding and a little.
DAY_FOOT_DP = 40


def day_fits(renders: list) -> None:
    """Every size in both themes over its wallpaper: nothing cut, nothing over anything else, nothing past an edge."""
    assert sorted((r.name, r.theme) for r in renders) == sorted((f"widget-{s}", t) for s in DAY_SIZES for t in THEMES)
    for r in renders:
        w = r.report.get("widget") or {}
        parts = r.report.get("parts") or []
        measures = [part.get("measure") or {} for part in parts]
        where = (r.name, r.theme)
        assert r.error is None and r.path is not None, (where, r.error)
        assert not w.get("empty"), (where, w)
        assert w.get("cut") == [], (where, w)
        assert [c for m in measures for c in m.get("cut") or []] == [], (where, measures)
        assert [o for m in measures for o in m.get("overlap") or []] == [], (where, measures)
        assert [c for m in measures for c in m.get("wide") or []] == [], (where, measures)
        assert [f for part in parts for f in part.get("faults") or []] == [], where


@needs_reader
@pytest.mark.anyio
@pytest.mark.parametrize("case", ["weather-and-line", "weather-alone", "stale-line", "line-alone"])
async def test_tu_dia_with_the_weather_first_fits_every_size_over_the_wallpaper(tmp_path, case):
    b, day = day_book(tmp_path / "book")
    forecast = None if case == "line-alone" else vigo()
    line = None if case == "weather-alone" else LINE
    summary = day_summary(b, day, line, "stale" if case == "stale-line" else "current", forecast)
    program, context = drawn(b, day, summary)
    assert "Sandbox" in program and b.get(day)["widgets"][0]["background"] is False
    day_fits(await render_day(tmp_path / "shots", program, context))


@needs_reader
@pytest.mark.anyio
async def test_tu_dia_before_its_first_fill_says_when_it_is_written_under_the_weather(tmp_path):
    """Polish 2026-10-29: before its first fill Tu día showed the weather over an empty band. The line's place says when
    the routine writes it, so at two rows the widget is full: the weather, the next hours and that line."""
    b, day = day_book(tmp_path / "book")
    summary = day_summary(b, day, None, forecast=vigo())
    assert summary["state"] == "waiting" and summary["status_text"]
    program, context = drawn(b, day, summary)
    sizes = {"two-rows": DAY_SIZES["two-rows"], "phone-two-rows": [350, 192]}
    folder = tmp_path / "shots"
    folder.mkdir(parents=True, exist_ok=True)
    renderer = Renderer(Settings(app_maker_widget_sizes=sizes), folder, pictures=FakePictures())
    if not renderer.available:
        pytest.skip("no headless browser on this machine")
    verdict = library_reader(DAY_SETTINGS)(program)
    renders = await renderer.widget(verdict.get("tree"), verdict.get("state") or {}, context["app"]["name"], "es", context, [], WALLPAPERS)
    assert len(renders) == len(sizes) * len(THEMES)
    for r in renders:
        measures = [part.get("measure") or {} for part in r.report.get("parts") or []]
        assert [c for m in measures for c in m.get("cut") or []] == [], r.name
        feet = [m["foot"] for m in measures if m.get("foot") is not None]
        assert feet and max(feet) <= DAY_FOOT_DP, (r.name, r.theme, feet)

