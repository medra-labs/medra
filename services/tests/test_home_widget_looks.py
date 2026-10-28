"""The home's default widgets drawn as the phone draws them (apps/home.py, apps/parts/home-*.html, filled-widget.html), at
every size the home places them at, light and dark, with data shaped like Jose's: nothing cut in half, nothing drawn over
anything else, and something shown beyond a label. His "Conversaciones recientes" at one row showed its first row cut
through the middle, with "Ver todo" under it."""

import pytest

from medra.apps.book import AppBook
from medra.check import library_reader
from medra.maker.render import Renderer
from medra.settings import Settings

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
