"""A widget is free, like a screen: the app maker's base templates per size, and the checks that refuse a widget that
shows nothing or whose text does not fit, at every size, in light and dark."""

import json
from pathlib import Path

import pytest

from medra.check import library_reader
from medra.maker.render import Render, Renderer
from medra.maker.tools import measured, said
from medra.maker.widget_templates import TEMPLATES as FILLED_FROM, widget_fills, widget_template
from medra.maker.workspace import widget_faults
from medra.settings import ROOT, Settings

from tests.test_app_design import FakePictures

needs_reader = pytest.mark.skipif(library_reader(Settings()) is None, reason="the library's reader needs Node and its bundle")

TEMPLATES = Path(__file__).parents[1] / "skills" / "app-maker" / "references" / "widgets"
# Like Jose's Naruto widget: a poster with the character's picture edge to edge, a quote and the name.
POSTER = (ROOT / "packages" / "contract" / "fixtures" / "widget-poster.openui").read_text()
SIZES = Settings().app_maker_widget_sizes
THEMES = Settings().app_maker_themes


BASES = ("strip", "small", "medium", "large")


def based_on(size: str, name: str = "Naruto Uzumaki", settings: Settings | None = None) -> str:
    """The widget program the guide gives for a base template, as the builder reads it (its breakpoints filled from the
    settings), filled as the app's page fills it."""
    html = widget_template(size, settings or Settings())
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
        *[(based_on(size), None) for size in BASES],
    ],
    ids=["label alone", "empty figure", "quote in a figure", "figure and line", "a picture", "poster fixture", *BASES],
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


async def render(tmp_path: Path, program: str, settings: Settings | None = None) -> list[Render]:
    renderer = Renderer(settings or Settings(), tmp_path, pictures=FakePictures())
    if not renderer.available:
        pytest.skip("no headless browser on this machine")
    verdict = read(program)
    # The pictures a piece finds are looked for before the render, as app_look does; a part finds its own.
    return await renderer.widget(verdict.get("tree"), verdict.get("state") or {}, "Naruto", "es", CONTEXT, [])


def fits(renders: list[Render], sizes: dict[str, list[int]] | None = None) -> None:
    """Every size in both themes is drawn, shows something and has nothing cut."""
    assert sorted((r.name, r.theme) for r in renders) == sorted((f"widget-{s}", t) for s in (sizes or SIZES) for t in THEMES)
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
@pytest.mark.parametrize("size", BASES)
async def test_each_base_template_fits_every_size_in_light_and_dark(tmp_path, size):
    fits(await render(tmp_path, based_on(size)))


# Sizes the home allows by resizing freely, between the ones the maker checks: 3 by 2, 2 by 3 and 3 by 1 cells.
BETWEEN = {"three-by-two": [260, 170], "two-by-three": [170, 260], "three-by-one": [260, 80]}


@needs_reader
@pytest.mark.anyio
@pytest.mark.parametrize("size", BASES)
async def test_each_base_template_does_not_break_between_the_sizes_it_is_checked_at(tmp_path, size):
    between = Settings(app_maker_widget_sizes=BETWEEN)
    fits(await render(tmp_path, based_on(size, settings=between), between), BETWEEN)


# --- the sizes and breakpoints are settings ------------------------------------------------------------------------

def test_the_default_sizes_are_the_five_the_home_offers():
    assert {k: tuple(v) for k, v in SIZES.items()} == {"chip": (170, 80), "strip": (350, 80), "small": (170, 170), "medium": (350, 170), "large": (350, 350)}


@pytest.mark.anyio
async def test_app_look_draws_the_sizes_the_settings_list(tmp_path):
    """Changing the list changes what app_look draws: one picture per size and theme, at that size."""
    drawn: list[tuple[str, str, int, int]] = []

    class Counting(Renderer):
        async def shot(self, name, theme, build, width, height, full):  # noqa: D401 - a stand-in for the browser
            drawn.append((name, theme, width, height))
            return Render(name, theme, None, {})

    sizes = {"tiny": [100, 60], "tall": [170, 400]}
    renderer = Counting(Settings(app_maker_widget_sizes=sizes), tmp_path, browser="none")
    await renderer.widget(None, {}, "Agua", "es")
    margin = 2 * 12
    names = {(n, t) for n, t, _, _ in drawn}
    assert names == {(f"widget-{s}", t) for s in sizes for t in THEMES}
    assert {(n, w - margin, h - margin) for n, _, w, h in drawn} == {("widget-tiny", 100, 60), ("widget-tall", 170, 400)}


def test_the_templates_name_their_breakpoints_and_the_builder_reads_them_filled():
    custom = Settings(app_maker_widget_breakpoints={"narrow_dp": 250, "short_dp": 110, "tall_dp": 320})
    for name in BASES:
        raw = (FILLED_FROM / f"{name}.html").read_text()
        filled = widget_template(name, custom)
        assert "{widget_" not in filled
        # Each has its one-row layout; the strip is one row and has its taller one.
        if name == "strip":
            assert "{widget_taller}" in raw and "min-height: 111px" in filled
        else:
            assert "{widget_short}" in raw and "max-height: 110px" in filled, f"{name} has no one-row layout"
    assert "max-width: 250px" in widget_template("medium", custom)
    assert widget_fills(custom)["{widget_tall}"] == "320"


@pytest.mark.anyio
async def test_skill_read_gives_the_guide_and_templates_with_the_settings_filled_in():
    from medra.harness.skills import skills_of
    from medra.tools.skills import skill_tools

    custom = Settings(app_maker_widget_sizes={"strip": [350, 80]}, app_maker_widget_breakpoints={"narrow_dp": 250, "short_dp": 110, "tall_dp": 320})
    tool = skill_tools(lambda: skills_of(Settings()), fills=lambda: widget_fills(custom))[0]
    guide = await tool.run({"name": "app-maker", "file": "references/widgets.md"})
    assert "strip (350 by 80 dp)" in guide and "110px" in guide and "{widget_" not in guide
    # What the person says a size shows is part of the guide.
    assert "en pequeño solo la frase" in guide
    strip = await tool.run({"name": "app-maker", "file": "references/widgets/strip.html"})
    assert "max-width: 250px" in strip


@needs_reader
@pytest.mark.anyio
async def test_text_past_the_widget_edge_and_a_label_alone_are_measured(tmp_path):
    long = "No me rindo nunca y nunca vuelvo atrás en mi palabra: ese es mi camino ninja. " * 4
    cut = await render(tmp_path, f"root = Reply([h, t])\nh = Heading(\"Naruto\")\nt = Text({json.dumps(long)})")
    assert any((r.report.get("widget") or {}).get("cut") for r in cut if r.name == "widget-small")
    (tmp_path / "label").mkdir()
    label = await render(tmp_path / "label", 'root = Reply([h])\nh = Heading("Naruto")')
    assert all((r.report.get("widget") or {}).get("empty") for r in label)
