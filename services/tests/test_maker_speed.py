"""Where an app maker job's time goes, and the waste it no longer has: a look that checks first and renders nothing when
the checks fail, pictures looked for side by side and never twice, renders drawn side by side, the line that says what
the model is writing before the call runs, and the job's own account of its time."""

import asyncio
import json
from datetime import date

import pytest

from medra.apps.book import AppBook
from medra.check import library_reader
from medra.harness.loop import run_turn
from medra.maker.agent import Clock, run_job, timed
from medra.maker.pictures import Pictures
from medra.maker.render import Renderer
from medra.maker.tools import maker_tools
from medra.maker.workspace import Workspace
from medra.providers.base import Preparing, ToolCall
from medra.settings import Settings
from medra.tools.registry import define
from medra.harness.manifest import Effect

from tests.test_loop import Scripted, agent
from tests.test_maker import StubRenderer, call, settings

needs_reader = pytest.mark.skipif(library_reader(Settings()) is None, reason="the library's reader needs Node and its bundle")


@needs_reader
@pytest.mark.anyio
async def test_a_look_checks_first_and_renders_nothing_when_the_checks_fail(tmp_path):
    cfg = settings(tmp_path)
    book = AppBook(cfg, today=date(2026, 10, 19))
    app = book.create("counter", {"what": "Correr"}, False, "es")["id"]
    (tmp_path / "job").mkdir()
    ws = Workspace(cfg, book, tmp_path / "job", library_reader(cfg), set(), app)
    renderer = StubRenderer()
    tools = maker_tools(ws, renderer, cfg, False, None, "")
    await tools["app_write"].run({"target": "screen", "content": "root = Reply([x])\nx = Nope("})
    told = await tools["app_look"].run({})
    assert "nothing was rendered" in told and renderer.screens == 0 and ws.looked != ws.version
    await tools["app_write"].run({"target": "screen", "content": 'root = Reply([hi])\nhi = Text("Hola")'})
    told = await tools["app_look"].run({})
    # One step did both: the version passed the checks and was looked at, so it can be delivered.
    assert "passed every check first" in told and renderer.screens == 1
    assert ws.checked == ws.version == ws.looked and ws.ready() is None


@needs_reader
@pytest.mark.anyio
async def test_a_job_can_deliver_with_a_look_and_no_separate_check(tmp_path):
    cfg = settings(tmp_path)
    book = AppBook(cfg, today=date(2026, 10, 19))
    provider = Scripted(call("app_new", template="hydration", params={"what": "Agua"}, language="es"), call("app_look"), call("app_deliver"), "Hecha.")
    job = await run_job(cfg, book, lambda s, n: provider, library_reader(cfg), set(), "brief", "es", renderer=StubRenderer())
    assert job.app is not None and job.why is None
    # The job says where its time went, by tool, and keeps it with its folder.
    assert set(job.timings["tools"]) == {"app_new", "app_look", "app_deliver"} and job.timings["seconds"] >= job.timings["tool_seconds"]
    assert json.loads((job.folder / "timings.json").read_text())["tools"]["app_look"]["calls"] == 1


class SlowFinder:
    """An image search that takes a while and counts how many searches run at once."""

    def __init__(self):
        self.running = self.most = self.calls = 0

    async def find(self, query, ratio=None):
        self.calls += 1
        self.running += 1
        self.most = max(self.most, self.running)
        await asyncio.sleep(0.05)
        self.running -= 1
        return {"thumbnail_url": f"https://img.test/{query}.jpg", "image_url": None, "source_url": None}


async def fetched(url):
    return b"\x89PNG", "image/png"


@pytest.mark.anyio
async def test_pictures_are_looked_for_side_by_side_and_never_twice(tmp_path):
    cfg = settings(tmp_path, app_picture_parallel=3)
    finder = SlowFinder()
    pictures = Pictures(cfg, finder, fetched)
    queries = [f"poster {n}" for n in range(6)]
    # Two renders (light and dark) ask for the same posters at once.
    light, dark = await asyncio.gather(pictures.many(queries), pictures.many(queries + ["poster 0"]))
    assert finder.calls == 6 and finder.most == 3
    assert light == {q: dark[q] for q in queries} and all(v and v.startswith("data:image/png;base64,") for v in light.values())


@pytest.mark.anyio
async def test_renders_run_side_by_side_up_to_the_setting(tmp_path):
    cfg = settings(tmp_path, app_maker_render_parallel=2)
    renderer = Renderer(cfg, tmp_path, browser="stand-in")
    running = most = 0

    async def browser(file, width, height, out, dark=False):
        nonlocal running, most
        running += 1
        most = max(most, running)
        await asyncio.sleep(0.05)
        running -= 1
        if out is not None:
            out.write_bytes(b"png")
        return "<html></html>"

    renderer._browser_now = browser  # type: ignore[method-assign]
    renders = await renderer.widget(None, {}, "Agua", "es")
    # Three sizes in two themes, in the order they are listed, never more than two browsers at once.
    assert [(r.name, r.theme) for r in renders] == [(f"widget-{s}", t) for s in ("small", "medium", "large") for t in ("light", "dark")]
    assert most == 2


@needs_reader
@pytest.mark.anyio
async def test_both_themes_get_their_pictures_whichever_render_finds_them_first(tmp_path):
    """Drawn side by side, the dark render may find the pictures before the light one reads its page: the light one is
    still drawn again with them, never left with empty slots."""
    from tests.test_app_design import FakePictures

    cfg = settings(tmp_path)
    renderer = Renderer(cfg, tmp_path, pictures=FakePictures())
    if not renderer.available:
        pytest.skip("no headless browser on this machine")
    real = renderer._browser_now
    first = {"light": True}

    async def light_late(file, width, height, out, dark=False):
        if "light" in file.name and out is None and first["light"]:
            first["light"] = False
            await asyncio.sleep(1.5)  # the dark render reads its page and finds the picture meanwhile
        return await real(file, width, height, out, dark)

    renderer._browser_now = light_late  # type: ignore[method-assign]
    html = '<style>img{width:80px;height:80px;display:block}</style><img data-find="Naruto Uzumaki" alt="Naruto">'
    verdict = library_reader(cfg)(f'root = Reply([p])\np = Sandbox({json.dumps(html)}, "Galería", 200)')
    renders, _ = await renderer.screen(verdict["tree"], verdict["state"], {"app": {"id": "a", "name": "A"}, "lang": "es", "data": {}, "vars": {}}, [], "A")
    for render in renders:
        assert render.report["parts"][0]["measure"]["empty_pictures"] == [], render.theme


@pytest.mark.anyio
async def test_the_line_says_what_the_model_writes_before_the_call_runs():
    class Writing(Scripted):
        async def stream(self, messages, *, model, temperature=None, tools=None):
            self.calls.append(list(messages))
            answer = self.answers.pop(0)
            if isinstance(answer, ToolCall):
                yield Preparing(answer.name)
                yield answer
                return
            yield answer

    async def run(_):
        return "done"

    tools = {"long": define("long", {"en": "Writing a long part", "es": "Escribiendo una parte larga"}, "A long call.", {}, Effect.READ, run)}
    manifest = agent().model_copy(update={"tools": ["long"], "autonomy": agent().autonomy.model_copy(update={"read": "allow"})})
    early = [e async for e in run_turn(manifest, Settings(), Writing(ToolCall("c1", "long", "{}"), "Listo."), [], "hi", None, "es", tools, early_status=True)]
    late = [e async for e in run_turn(manifest, Settings(), Writing(ToolCall("c1", "long", "{}"), "Listo."), [], "hi", None, "es", tools)]
    # Said once either way: early, as the model starts writing the call, or late, as it runs. Never both (the app eval
    # counted every builder step twice when the line was said again as the call ran).
    assert [e.text for e in early if e.type == "status"] == ["Escribiendo una parte larga"]
    assert [e.text for e in late if e.type == "status"] == ["Escribiendo una parte larga"]


@pytest.mark.anyio
async def test_each_call_of_a_round_says_its_line_once_with_early_status():
    class Writing(Scripted):
        async def stream(self, messages, *, model, temperature=None, tools=None):
            self.calls.append(list(messages))
            answer = self.answers.pop(0)
            if isinstance(answer, list):
                for call in answer:
                    yield Preparing(call.name)
                    yield call
                return
            yield answer

    async def run(_):
        return "done"

    tools = {
        "long": define("long", {"en": "Writing a long part", "es": "Escribiendo una parte larga"}, "A long call.", {}, Effect.READ, run),
        "look": define("look", {"en": "Looking", "es": "Mirando"}, "A look.", {}, Effect.READ, run),
    }
    manifest = agent().model_copy(update={"tools": ["long", "look"], "autonomy": agent().autonomy.model_copy(update={"read": "allow"})})
    round_ = [ToolCall("c1", "long", "{}"), ToolCall("c2", "long", "{}"), ToolCall("c3", "look", "{}")]
    events = [e async for e in run_turn(manifest, Settings(), Writing(round_, "Listo."), [], "hi", None, "es", tools, early_status=True)]
    said = [e.text for e in events if e.type == "status"]
    assert sorted(said) == sorted(["Escribiendo una parte larga", "Escribiendo una parte larga", "Mirando"])


@pytest.mark.anyio
async def test_the_clock_counts_each_tool_and_leaves_the_rest_to_the_model():
    clock = Clock()

    async def run(_):
        await asyncio.sleep(0.02)
        return "ok"

    entry = timed(define("app_look", "Looking", "Look.", {}, Effect.READ, run), clock)
    await entry.run({})
    await entry.run({})
    spent = clock.report()
    assert spent["tools"]["app_look"]["calls"] == 2 and spent["tool_seconds"] >= 0.04
    assert "app_look 2x" in spent["line"]


@needs_reader
@pytest.mark.anyio
async def test_a_dark_render_answers_prefers_color_scheme_as_dark(tmp_path):
    """A part written with the media query is drawn in the dark render as the phone draws it in Medra's dark."""
    cfg = settings(tmp_path)
    renderer = Renderer(cfg, tmp_path)
    if not renderer.available:
        pytest.skip("no headless browser on this machine")
    html = "<style>p{color:#123456}@media (prefers-color-scheme: dark){p{color:#abcdef}}</style><p>Hola</p>"
    verdict = library_reader(cfg)(f'root = Reply([p])\np = Sandbox({json.dumps(html)}, "Tema", 120)')
    renders, _ = await renderer.screen(verdict["tree"], verdict["state"], {"app": {"id": "a", "name": "A"}, "lang": "es", "data": {}, "vars": {}}, [], "A")
    palette = {r.theme: " ".join(r.report["parts"][0]["measure"]["palette"]) for r in renders}
    assert "rgb(18, 52, 86)" in palette["light"] and "rgb(171, 205, 239)" in palette["dark"]
