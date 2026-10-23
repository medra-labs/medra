"""A render shows where the page ends up, not a frame on the way there. In run D (2026-10-23) the water glass was drawn
full at 0 ml in the builder's dark render, because its fill was still going down when the picture was taken. Before a
render is measured and drawn, every animation and transition is brought to its end and an endless one is stopped.

These run the real headless browser, one at a time, and skip when there is none."""

from pathlib import Path

import pytest

from medra.maker.render import BAR_DP, Renderer, app_bar, page, shell
from medra.settings import Settings

Image = pytest.importorskip("PIL.Image")

BLUE = (0, 0, 255)
WHITE = (255, 255, 255)
CONTEXT = {"app": {"id": "agua", "name": "Agua"}, "lang": "es", "data": {}, "vars": {}, "theme": "dark"}


def glass(start: str) -> str:
    """A white glass whose blue fill goes from full to empty over 20 s, far longer than a render waits. [start] is the
    script that sets it going, given `go`."""
    return (
        '<div style="position:fixed;inset:0;background:#ffffff"><div id="fill" style="position:absolute;left:0;right:0;bottom:0;'
        'height:100%;background:#0000ff;transition:height 20s linear"></div></div>'
        f"<script>function go() {{ document.getElementById('fill').style.height = '0%'; }} {start}</script>"
    )


@pytest.fixture
def renderer(tmp_path: Path) -> Renderer:
    cfg = Settings(app_maker_dir=tmp_path, app_maker_render_parallel=1, app_maker_themes=["dark"])
    found = Renderer(cfg, tmp_path)
    if not found.available:
        pytest.skip("no headless browser on this machine")
    return found


def middle(path: Path, scale: float, top: int = 0) -> tuple[int, int, int]:
    picture = Image.open(path).convert("RGB")
    width, height = picture.size
    return picture.getpixel((width // 2, int(top * scale) + (height - int(top * scale)) // 2))


@pytest.mark.anyio
@pytest.mark.parametrize(
    "start",
    ["medra.ready.then(go);", f"setTimeout(go, {Settings().app_maker_render_wait_ms - 60});"],
    ids=["when its data arrives", "at the very end of the wait"],
)
async def test_a_part_whose_value_animates_from_full_to_empty_is_drawn_empty(renderer, start):
    s = renderer.settings
    frame = renderer.part_frame({"html": glass(start), "title": "Vaso", "layout": "box"}, CONTEXT, "dark", [], s.app_maker_render_wait_ms, s.app_maker_height_dp - BAR_DP)
    document = page(app_bar("Agua") + frame, "dark", "Agua", CONTEXT, s.app_maker_render_wait_ms, s.app_maker_measure, renderer.css)
    render = await renderer.shot("screen", "dark", document, s.app_maker_width_dp, s.app_maker_height_dp, False)
    assert render.path is not None, render.error
    assert middle(render.path, s.app_maker_scale, BAR_DP) == WHITE


@pytest.mark.anyio
async def test_a_part_run_on_its_own_is_brought_to_rest_too(renderer):
    s = renderer.settings
    document = shell(glass("medra.ready.then(go);"), CONTEXT, "dark", [], [], s.app_maker_render_wait_ms, False, True, None, s.app_maker_measure, renderer.css)
    render = await renderer.shot("part", "dark", document, s.app_maker_width_dp, 300, False)
    assert render.path is not None, render.error
    assert middle(render.path, s.app_maker_scale) == WHITE
    assert render.report["settled"]["finished"] == 1


@pytest.mark.anyio
async def test_an_endless_animation_is_stopped_and_the_rest_still_ends(renderer):
    s = renderer.settings
    spinner = (
        "<style>@keyframes spin { to { transform: rotate(360deg); } }</style>"
        '<div style="width:20px;height:20px;background:#ff0000;animation:spin 1s linear infinite"></div>'
    )
    document = shell(spinner + glass("medra.ready.then(go);"), CONTEXT, "dark", [], [], s.app_maker_render_wait_ms, False, True, None, s.app_maker_measure, renderer.css)
    render = await renderer.shot("part", "dark", document, s.app_maker_width_dp, 300, False)
    assert render.path is not None, render.error
    assert render.report["faults"] == []
    assert render.report["settled"]["endless"] == 1
    assert middle(render.path, s.app_maker_scale) == WHITE


@pytest.mark.anyio
async def test_without_bringing_it_to_rest_the_glass_would_still_be_full(renderer):
    """The other side of the test above: the fill really is mid-way when nothing ends it, so the check means something."""
    s = renderer.settings
    still_going = glass("medra.ready.then(go);").replace("transition:height 20s", "transition:height 2000s")
    document = shell(still_going, CONTEXT, "dark", [], [], s.app_maker_render_wait_ms, False, True, None, s.app_maker_measure, renderer.css)
    # A page without the host's rest: the shell's host is replaced by one that never settles.
    document = document.replace("settle(report)", "report()")
    render = await renderer.shot("part", "dark", document, s.app_maker_width_dp, 300, False)
    assert render.path is not None, render.error
    assert middle(render.path, s.app_maker_scale) == BLUE
