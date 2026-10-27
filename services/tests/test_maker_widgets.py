"""A widget is free, like a screen: the app maker's base templates per size, and the checks that refuse a widget that
shows nothing or whose text does not fit, at every size, in light and dark."""

import json
from pathlib import Path

import pytest

from medra.check import library_reader
from medra.maker.render import Render, Renderer
from medra.maker.tools import measured, said
from medra.maker.workspace import widget_faults
from medra.settings import ROOT, Settings

from tests.test_app_design import FakePictures

needs_reader = pytest.mark.skipif(library_reader(Settings()) is None, reason="the library's reader needs Node and its bundle")

TEMPLATES = Path(__file__).parents[1] / "skills" / "app-maker" / "references" / "widgets"
# Like Jose's Naruto widget: a poster with the character's picture edge to edge, a quote and the name.
POSTER = (ROOT / "packages" / "contract" / "fixtures" / "widget-poster.openui").read_text()
SIZES = Settings().app_maker_widget_sizes
THEMES = Settings().app_maker_themes


def based_on(size: str, name: str = "Naruto Uzumaki") -> str:
    """The widget program the guide gives for a base template, filled as the app's page fills it."""
    html = (TEMPLATES / f"{size}.html").read_text()
    return f'root = Reply([widget])\nwidget = Sandbox({json.dumps(html)}, {json.dumps(name)}, null, "full")'


def read(program: str) -> dict:
    verdict = library_reader(Settings())(program)
    assert verdict is not None
    return verdict


CONTEXT = {"app": {"id": "naruto", "name": "Naruto Uzumaki"}, "lang": "es", "data": {"summary": {"today": 3}, "entries": []}, "vars": {}}


# --- what a program alone tells (app_check) -----------------------------------------------------------------------

@needs_reader
@pytest.mark.parametrize(
    "program, fault",
    [
        ('root = Reply([h])\nh = Heading("Naruto")', "shows nothing beyond a label"),
        ('root = Reply([s])\ns = Stat("Naruto", "")', "shows nothing beyond a label"),
        # The Naruto widget as it first came out: a quote put where a figure goes.
        ('root = Reply([s])\ns = Stat("Naruto", "No me rindo nunca y nunca vuelvo atrás en mi palabra: ese es mi camino ninja.")', "does not fit the small size"),
        ('root = Reply([s, t])\ns = Stat("Hoy", "1,2 l")\nt = Text("Faltan 800 ml")', None),
        ('root = Reply([p])\np = Photo("Naruto Uzumaki")', None),
        (POSTER, None),
        *[(based_on(size), None) for size in ("small", "medium", "large")],
    ],
    ids=["label alone", "empty figure", "quote in a figure", "figure and line", "a picture", "poster fixture", "small", "medium", "large"],
)
def test_the_check_refuses_an_empty_widget_and_a_sentence_in_a_figure(program, fault):
    verdict = read(program)
    faults = widget_faults(verdict.get("tree"), verdict.get("state") or {}, SIZES)
    if fault is None:
        assert faults == []
    else:
        assert any(fault in f for f in faults), faults


# --- what a render measures (app_look) ----------------------------------------------------------------------------

def test_a_widget_render_that_is_cut_or_empty_stops_delivery_and_says_so():
    renders = [
        Render("widget-small", "light", None, {"widget": {"cut": ['div "No me rindo nunca" reaches past the widget\'s edge'], "empty": False}}),
        Render("widget-medium", "dark", None, {"widget": {"cut": [], "empty": True}}),
        Render("widget-large", "light", None, {"widget": {"cut": [], "empty": False}}),
    ]
    found = measured(renders)
    assert [check for check, _ in found] == ["widget_fit", "widget_fit"]
    assert "widget-small (light)" in found[0][1] and "reaches past" in found[0][1]
    assert "widget-medium (dark)" in found[1][1] and "nothing beyond a label" in found[1][1]
    assert said(renders[1]) == ["shows nothing beyond a label"]
    # Off, the check neither stops delivery nor is told.
    assert said(renders[1], {"widget_fit": "off"}) == []


async def render(tmp_path: Path, program: str) -> list[Render]:
    renderer = Renderer(Settings(), tmp_path, pictures=FakePictures())
    if not renderer.available:
        pytest.skip("no headless browser on this machine")
    verdict = read(program)
    # The pictures a piece finds are looked for before the render, as app_look does; a part finds its own.
    return await renderer.widget(verdict.get("tree"), verdict.get("state") or {}, "Naruto", "es", CONTEXT, [])


def fits(renders: list[Render]) -> None:
    """Every size in both themes is drawn, shows something and has nothing cut."""
    assert sorted((r.name, r.theme) for r in renders) == sorted((f"widget-{s}", t) for s in SIZES for t in THEMES)
    for r in renders:
        w = r.report.get("widget") or {}
        assert r.error is None and r.path is not None, (r.name, r.theme, r.error)
        assert not w.get("empty"), (r.name, r.theme, w)
        assert w.get("cut") == [], (r.name, r.theme, w)
        assert [] == [c for part in r.report.get("parts") or [] for c in (part.get("measure") or {}).get("cut") or []], (r.name, r.theme)
        assert [] == [f for part in r.report.get("parts") or [] for f in part.get("faults") or []], (r.name, r.theme)
    assert [f for f in measured(renders) if f[0] == "widget_fit"] == []


@needs_reader
@pytest.mark.anyio
async def test_the_naruto_poster_draws_its_picture_and_words_at_every_size(tmp_path):
    renders = await render(tmp_path, POSTER)
    fits(renders)
    for r in renders:
        part = (r.report.get("parts") or [{}])[0].get("measure") or {}
        assert part.get("drawn", 0) >= 1, (r.name, r.theme, part)  # the picture
        assert part.get("empty_pictures") == [], (r.name, r.theme)


@needs_reader
@pytest.mark.anyio
@pytest.mark.parametrize("size", ["small", "medium", "large"])
async def test_each_base_template_fits_every_size_in_light_and_dark(tmp_path, size):
    fits(await render(tmp_path, based_on(size)))


@needs_reader
@pytest.mark.anyio
async def test_text_past_the_widget_edge_and_a_label_alone_are_measured(tmp_path):
    long = "No me rindo nunca y nunca vuelvo atrás en mi palabra: ese es mi camino ninja. " * 4
    cut = await render(tmp_path, f"root = Reply([h, t])\nh = Heading(\"Naruto\")\nt = Text({json.dumps(long)})")
    assert any((r.report.get("widget") or {}).get("cut") for r in cut if r.name == "widget-small")
    (tmp_path / "label").mkdir()
    label = await render(tmp_path / "label", 'root = Reply([h])\nh = Heading("Naruto")')
    assert all((r.report.get("widget") or {}).get("empty") for r in label)
