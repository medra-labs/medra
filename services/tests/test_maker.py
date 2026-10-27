"""The app maker: a sub-agent with its own tools, scoped to one app, that delivers only what passed its checks and was
looked at, and hands the finished app back to the agent that called it."""

import json
from datetime import date
from pathlib import Path

import pytest

from medra.apps.book import AppBook
from medra.check import library_reader
from medra.harness.loop import question_for, run_turn
from medra.maker.agent import delegate_tools, run_job
from medra.maker.render import Render
from medra.providers.base import ToolCall
from medra.server import load_agents
from medra.settings import Settings
from medra.tools.catalogue import build_tools

from tests.test_loop import Scripted

pytestmark = pytest.mark.skipif(library_reader(Settings()) is None, reason="the library's reader needs Node and its bundle")


def call(tool, **args) -> ToolCall:
    return ToolCall(tool, tool, json.dumps(args))


def settings(tmp_path: Path, **kw) -> Settings:
    return Settings(apps_dir=tmp_path / "apps", notes_dir=tmp_path / "notes", agents_dir=tmp_path / "agents", app_maker_dir=tmp_path / "maker", conversations_dir=tmp_path / "conversations", **kw)


class StubRenderer:
    """Stands in for the browser: every render is clean, and a part's run taps a cup that logs 250 through the bridge."""

    available = True

    def __init__(self):
        self.folder = None
        self.screens = 0

    async def screen(self, tree, state, context, tools, name):
        self.screens += 1
        return [Render("screen", t, None, {"measure": {"width": 360, "height": 700}}) for t in ("light", "dark")], {"full_screen_part": False, "approximated": ["Stat"], "boxed": [], "parts": 0}

    async def widget(self, tree, state, name, lang, context=None, tools=None):
        return [Render(f"widget-{s}", "light", None, {"widget": {"cut": [], "empty": False}}) for s in ("small", "medium", "large")]

    async def run_part(self, props, context, tools, taps):
        return {"faults": [], "calls": [{"op": "hello", "args": {}}, {"op": "tool", "args": {"name": "app_data", "args": {"action": "add", "values": {"value": 250}}}}]}


WATER = {"kind": "hydration", "feel": "Fresca.", "interaction": "Tocar un vaso para servirlo.", "life": "El agua sube y se asienta.", "structure": "Un vaso grande y los vasos de la persona."}

FEED = "<style>.f{height:100vh;height:100dvh;overflow-y:auto;scroll-snap-type:y mandatory}</style><div class=f id=f></div><script>medra.ready.then(c=>{document.getElementById('f').textContent=c.app.name})</script>"


def existing(cfg: Settings, template: str, params: dict, widget: bool = False) -> tuple[AppBook, str]:
    book = AppBook(cfg, today=date(2026, 10, 19))
    return book, book.create(template, params, widget, "es")["id"]


# (kind, the person's apps before, the app the job changes, the maker's tool calls, what the person's app must show after)
KINDS = [
    (
        "new app from a template",
        None,
        [call("app_new", template="hydration", params={"what": "Agua", "cups": "250, 750"}, language="es"), call("app_check"), call("app_look"), call("app_deliver")],
        lambda app: app["template"] == "hydration" and app["params"]["cups"] == "250, 750",
    ),
    (
        "new app from scratch with a full-screen part",
        None,
        [
            call("app_new", template="tracker", params={"what": "Filosofía"}, language="es"),
            call("app_write", target="part", name="feed", content=FEED),
            call("app_write", target="screen", content='root = Reply([feed])\nfeed = Sandbox({{part.feed}}, "Frases para leer deslizando", 0, "full")'),
            call("app_check"),
            call("app_try", calls=[{"action": "add", "values": {"value": 1}}], taps=["#f"]),
            call("app_look"),
            call("app_deliver"),
        ],
        lambda app: "Sandbox(" in app["program"] and "scroll-snap-type" in app["program"] and '"full"' in app["program"],
    ),
    (
        "change of an existing app's screen",
        ("counter", {"what": "Correr"}),
        [call("app_read", what="app"), call("app_write", target="screen", content='root = Reply([hi])\nhi = Text({{app.name}})'), call("app_check"), call("app_look"), call("app_deliver")],
        lambda app: app["program"].startswith("root = Reply([hi])") and '"Correr"' in app["program"],
    ),
    (
        "change of a live app",
        ("live", {"what": "Bitcoin", "instruction": "el precio del bitcoin"}),
        [call("app_params", params={"instruction": "el precio del bitcoin en euros"}), call("app_check"), call("app_look"), call("app_deliver")],
        lambda app: app["params"]["instruction"] == "el precio del bitcoin en euros",
    ),
    (
        "a widget",
        ("hydration", {"what": "Agua"}),
        [call("app_write", target="widget", content='root = Reply([s, t])\ns = Stat("Hoy", "1,2 l")\nt = Text("Faltan 800 ml")'), call("app_check"), call("app_look"), call("app_deliver")],
        lambda app: app["widget"] and app["widget_program"].startswith("root = Reply([s, t])"),
    ),
    (
        "a free widget from a base template, its part written as a file",
        ("tracker", {"what": "Naruto"}),
        [
            call("app_write", target="part", name="widget", content=(Path(__file__).parents[1] / "skills/app-maker/references/widgets/large.html").read_text()),
            call("app_write", target="widget", content="root = Reply([widget])\nwidget = Sandbox({{part.widget}}, {{app.name}}, null, \"full\")"),
            call("app_check"),
            call("app_look"),
            call("app_deliver"),
        ],
        lambda app: app["widget_written"] and "Sandbox(" in app["widget_program"] and "data-find" in app["widget_program"] and '"Naruto"' in app["widget_program"],
    ),
]


@pytest.mark.anyio
@pytest.mark.parametrize("kind, before, calls, shows", KINDS, ids=[k[0] for k in KINDS])
async def test_each_kind_of_job_is_written_checked_looked_at_and_delivered(tmp_path, kind, before, calls, shows):
    cfg = settings(tmp_path)
    book, app_id = existing(cfg, *before) if before else (AppBook(cfg, today=date(2026, 10, 19)), None)
    provider = Scripted(*calls, "Hecha y comprobada.")
    renderer = StubRenderer()
    job = await run_job(cfg, book, lambda s, n: provider, library_reader(cfg), {"app_data", "net_fetch"}, "brief", "es", app_id, renderer=renderer)
    assert job.app is not None, job.report
    assert job.calls == [c.name for c in calls]
    assert job.calls.index("app_deliver") > job.calls.index("app_check") and job.calls.index("app_deliver") > job.calls.index("app_look")
    assert job.report == "Hecha y comprobada."
    assert shows(book.get(job.app["id"])), book.get(job.app["id"])["program"][:300]
    # The delivery is one version of the person's app, by the maker, whatever it changed; a change is summed up by what was asked.
    rows = book.versions_of(job.app["id"])
    assert len(rows) == (2 if before else 1) and rows[0]["by"] == {"kind": "maker"} and rows[0]["current"]
    assert rows[0]["summary"] == ("brief" if before else "Creada")
    # Every result told the model something; no tool call failed.
    told = [m["content"] for m in provider.calls[-1] if m["role"] == "tool"]
    assert all("not delivered" not in t and "faults; fix" not in t and "refused" not in t for t in told), told
    # The maker was given the guide and the sector guide before it started.
    first = provider.calls[0][1]["content"]
    assert "Making apps and widgets" in first and "One guide per sector" in first


@pytest.mark.anyio
async def test_a_failing_check_blocks_delivery_until_it_is_fixed(tmp_path):
    cfg = settings(tmp_path)
    book = AppBook(cfg, today=date(2026, 10, 19))
    provider = Scripted(
        call("app_new", template="tracker", params={"what": "Pasos"}, language="es"),
        call("app_write", target="screen", content='root = Reply([x])\nx = Nope("a")'),
        call("app_check"),
        call("app_deliver"),
        call("app_patch", target="screen", find='Nope("a")', replace='Text("a")'),
        call("app_deliver"),
        call("app_check"),
        call("app_look"),
        call("app_deliver"),
        "Arreglada.",
    )
    job = await run_job(cfg, book, lambda s, n: provider, library_reader(cfg), set(), "brief", "es", renderer=StubRenderer())
    told = [m["content"] for m in provider.calls[-1] if m["role"] == "tool"]
    assert "faults" in told[2] and "Nope" in told[2]
    assert told[3].startswith("not delivered: the current version has not passed app_check")
    assert told[5].startswith("not delivered")  # patched, but not checked again yet
    assert told[8].startswith("Delivered")
    assert job.app is not None and 'x = Text("a")' in book.get(job.app["id"])["program"]


@pytest.mark.anyio
async def test_a_job_that_never_passes_ends_within_its_steps_and_saves_nothing(tmp_path):
    cfg = settings(tmp_path, app_maker_max_steps=3)
    book = AppBook(cfg, today=date(2026, 10, 19))
    provider = Scripted(
        call("app_new", template="tracker", params={"what": "Pasos"}, language="es"),
        call("app_write", target="screen", content='root = Reply([x])\nx = Nope("a")'),
        call("app_deliver"),
        "No pude dejarla bien: el lector no acepta la pieza.",
    )
    job = await run_job(cfg, book, lambda s, n: provider, library_reader(cfg), set(), "brief", "es", renderer=StubRenderer())
    assert job.app is None and book.listing() == []
    assert provider.offered[-1] is None  # past its steps it is given no tools and has to answer
    assert "No pude" in job.report


@pytest.mark.anyio
async def test_its_tools_cannot_touch_another_app_or_the_persons_data_while_testing(tmp_path):
    cfg = settings(tmp_path)
    book, agua = existing(cfg, "hydration", {"what": "Agua"})
    book.append(agua, {"value": 500})
    other = book.create("counter", {"what": "Leer"}, False, "es")["id"]
    files = {p: p.read_bytes() for p in [*cfg.apps_dir.glob("*.json"), *cfg.apps_dir.glob("data/*.json")]}
    provider = Scripted(
        call("app_try", calls=[{"action": "add", "values": {"value": 750}}, {"action": "undo"}, {"action": "add", "values": {"value": 250}, "app": other}]),
        call("app_params", params={"goal": 3000}),
        "Probada.",
    )
    from medra.maker import tools as maker_tools

    job = await run_job(cfg, book, lambda s, n: provider, library_reader(cfg), set(), "brief", "es", agua, renderer=StubRenderer())
    assert job.app is None  # never delivered
    assert {p: p.read_bytes() for p in files} == files  # the person's apps and their data are as they were
    assert book.get(agua)["data"]["summary"] == AppBook(cfg, today=date(2026, 10, 19)).get(agua)["data"]["summary"]
    # The scratch copy took the sample entries, the part's tap through the bridge, and the new goal.
    told = [m["content"] for m in provider.calls[-1] if m["role"] == "tool"]
    assert "through the bridge: add: done" in told[0]
    assert any(job.folder.glob("apps/data/*.json"))
    # No tool of the maker takes an app to work on: they reach only the job's own app.
    assert maker_tools  # imported for the schema check below
    for entry in build_maker_tools(cfg, book, tmp_path).values():
        assert "app" not in entry.tool.input_schema["properties"]


def build_maker_tools(cfg, book, tmp_path):
    from medra.maker.tools import maker_tools
    from medra.maker.workspace import Workspace

    ws = Workspace(cfg, book, tmp_path / "ws", None, set())
    return maker_tools(ws, StubRenderer(), cfg, False, None, "")


@pytest.mark.anyio
async def test_the_calling_agent_gets_the_app_and_the_conversation_shows_its_card(tmp_path):
    cfg = settings(tmp_path)
    book = AppBook(cfg, today=date(2026, 10, 19))
    provider = Scripted(
        call("make_app", request="una app para el agua, vasos de 250 y 750", language="es"),
        call("plan_write", name="Agua", subject="Vasos de agua", plan="Cuenta los vasos de agua del día con vasos de 250 y 750.", assumed=[], design=WATER, language="es"),
        "Plan listo.",
        call("app_new", template="hydration", params={"what": "Agua"}, language="es"),
        call("app_check"),
        call("app_look"),
        call("app_deliver"),
        "Hecha: un vaso que se llena.",
        "Ya tienes tu app del agua.",
    )
    from medra.maker import agent as maker_agent

    real = maker_agent.Renderer
    maker_agent.Renderer = lambda s, f: StubRenderer()  # type: ignore[assignment]
    try:
        tools = {e.tool.name: e for e in delegate_tools(cfg, book, lambda s, n: provider, library_reader(cfg), set())}
        general = load_agents()["general"]
        events = [e async for e in run_turn(general, cfg, provider, [], "hazme una app para el agua", tools=tools)]
    finally:
        maker_agent.Renderer = real
    card = json.loads(next(e.text for e in events if e.type == "app"))
    assert card["action"] == "made" and card["id"] == "agua"
    assert events[-1].type == "done" and events[-1].text == "Ya tienes tu app del agua."
    told = next(m["content"] for m in provider.calls[-1] if m["role"] == "tool")
    assert "Made the app Agua" in told and "Hecha: un vaso que se llena." in told


def test_the_general_agent_hands_apps_to_the_maker_and_the_registry_has_it():
    general = load_agents()["general"]
    assert {"make_app", "change_app"} <= set(general.tools) and "app_make" not in general.tools
    tools = build_tools(Settings(), provider_of=lambda s, n: None)
    assert {"make_app", "change_app"} <= set(tools)
    assert "make_app" not in build_tools(Settings())  # without a model for it there is no maker


@pytest.mark.anyio
async def test_a_failed_job_is_told_plainly_and_nothing_exists(tmp_path):
    cfg = settings(tmp_path, app_maker_max_steps=1)
    book = AppBook(cfg, today=date(2026, 10, 19))
    provider = Scripted(call("plan_write", name="X", subject="Prueba", plan="Una app de prueba que no llega a entregarse.", assumed=[], design=WATER, language="es"), "Plan listo.", call("app_deliver"), "No pude.")
    from medra.maker import agent as maker_agent

    real = maker_agent.Renderer
    maker_agent.Renderer = lambda s, f: StubRenderer()  # type: ignore[assignment]
    try:
        make = {e.tool.name: e for e in delegate_tools(cfg, book, lambda s, n: provider, library_reader(cfg), set())}["make_app"]
        told = await make.run({"request": "x", "language": "es"})
    finally:
        maker_agent.Renderer = real
    assert "Nothing was saved" in told and "No pude." in told and getattr(told, "facts", None) is None
    assert book.listing() == []


def test_the_question_says_what_will_be_made_in_the_persons_words(tmp_path):
    cfg = settings(tmp_path)
    book, _ = existing(cfg, "hydration", {"what": "Agua"})
    tools = {e.tool.name: e for e in delegate_tools(cfg, book, lambda s, n: None, None, set())}
    assert question_for(tools["make_app"], json.dumps({"request": "Una app de filosofía", "language": "es"}), cfg, "es") == ("Medra quiere hacer una app", "Una app de filosofía")
    assert question_for(tools["change_app"], json.dumps({"app": "agua", "request": "vasos de 750"}), cfg, "es") == ("Medra quiere cambiar Agua", "vasos de 750")


@pytest.mark.anyio
async def test_the_renderer_draws_a_screen_and_runs_its_part_when_a_browser_is_there(tmp_path):
    from medra.maker.render import Renderer

    cfg = settings(tmp_path)
    renderer = Renderer(cfg, tmp_path)
    if not renderer.available:
        pytest.skip("no headless browser on this machine")
    read = library_reader(cfg)
    verdict = read('root = Reply([h, p])\nh = Heading("Hola")\np = Sandbox("<div id=x>parte</div><script>medra.ready.then(c=>{document.getElementById(\'x\').textContent=c.app.name; medra.add({value: 1})})</script>", "Parte", 120)')
    context = {"app": {"id": "a", "name": "Nombre"}, "lang": "es", "data": {}, "vars": {}}
    renders, about = await renderer.screen(verdict["tree"], verdict["state"], context, [], "Nombre")
    assert [r.theme for r in renders] == ["light", "dark"] and all(r.path and r.path.stat().st_size > 1000 for r in renders)
    part = renders[0].report["parts"][0]
    assert part["faults"] == [] and any(c["op"] == "tool" and c["args"]["name"] == "app_data" for c in part["calls"])
    assert "Heading" in about["approximated"]
    ran = await renderer.run_part(verdict["sandboxes"][0] | {"height": 120}, context, [], [])
    assert ran["faults"] == []
    broken = await renderer.run_part({"html": "<script>nope()</script>"}, context, [], [])
    assert any("nope" in f for f in broken["faults"])


def test_on_the_server_the_job_is_a_nested_run_in_the_conversation(tmp_path, monkeypatch):
    from fastapi.testclient import TestClient

    from medra.maker import agent as maker_agent
    from medra.server import create_app
    from tests.test_runs import until

    monkeypatch.setattr(maker_agent, "Renderer", lambda s, f: StubRenderer())
    provider = Scripted(
        call("make_app", request="una app para el agua", language="es"),
        call("plan_write", name="Agua", subject="Vasos de agua", plan="Cuenta los vasos de agua del día con vasos de 250 y 750.", assumed=[], design=WATER, language="es"),
        "Plan listo.",
        call("app_new", template="hydration", params={"what": "Agua"}, language="es"),
        call("app_check"),
        call("app_look"),
        call("app_deliver"),
        "Hecha.",
        "Ya la tienes.",
    )
    cfg = settings(tmp_path, run_ping_seconds=0.2)
    with TestClient(create_app(cfg, provider_of=lambda s, n: provider)) as client:
        started = client.post("/runs", json={"message": "hazme una app para el agua", "locale": "es-ES"}).json()
        conversation, run = started["conversation"], started["run"]
        events = until(client, conversation, "done")
    nested = [e for e in events if e.get("parent") == run]
    # The planner's run and the builder's, each its own, both under the call; a clear request asks nothing.
    planner, builder = sorted({e["run"] for e in nested}, key=lambda r: next(e["seq"] for e in nested if e["run"] == r))
    assert [e["text"] for e in nested if e["type"] == "status" and e["run"] == planner] == ["Escribiendo el plan"]
    assert [e["text"] for e in nested if e["type"] == "status" and e["run"] == builder] == ["Empezando la app", "Comprobando que funciona", "Comprobándola y mirando cómo se ve", "Guardándola en tus apps"]
    assert run not in (planner, builder) and not any(e["type"] == "ask" for e in events)
    ends = [json.loads(e["text"]) for e in nested if e["type"] == "work_end"]
    assert ends[0]["role"] == "planner" and ends[0]["ok"] and not ends[0]["shown"]
    assert ends[1] == {"ok": True, "role": "builder", "app": "agua", "steps": False, "why": None}
    own = [e["type"] for e in events if not e.get("parent")]
    assert own[-1] == "done" and "app" in own
    assert events[-1]["text"] == "Ya la tienes."


# (a part, whether what its renders show stops delivery, and the words that say why)
PARTS = [
    ('<p style="color: var(--fg)">Una frase que se lee</p>', None),
    ('<div style="background:#111;color:#eee;height:200px"><p>Siempre oscuro</p></div>', "ignores the theme"),
    ('<p style="color: var(--fg); opacity: 0.25">Casi invisible</p>', "too faint"),
    ("<p>Hola</p><script>nope()</script>", "nope"),
    ('<div style="height:190px"></div><p style="color: var(--fg); margin:0">Lunes</p>', "text cut"),
    ('<div style="height:60px;overflow:hidden"><div style="height:50px"></div><p style="color: var(--fg); margin:0">Cortado</p></div>', "text cut"),
    ('<div style="position:relative;color: var(--fg)"><p style="margin:0">Uno encima</p><p style="margin:0;position:absolute;top:2px;left:4px">Otro debajo</p></div>', "drawn over other text"),
    ('<div style="height:40px;overflow:auto;color: var(--fg)"><p>Una</p><p>lista</p><p>que</p><p>se desliza</p></div>', None),
    # A full-screen part that scrolls inside: what is below the fold is reached by scrolling, not cut by the part's
    # height (the food diary's builder spent its steps squeezing "Picoteo" above a fold it did not have to).
    ('<div style="height:200px;overflow-y:auto;color: var(--fg)"><div style="height:400px"></div><p style="margin:0">Picoteo</p></div>', None),
    # A part's own dark colours win over Medra's (the food diary's builder raised its dark --muted four times and the
    # look kept measuring Medra's).
    ('<style>:root{--muted:#3a3f45} html[data-theme="dark"]{--muted:#d5d9de}</style><p style="color: var(--muted); font-size: 12px">Gris que se lee</p>', None),
]


@pytest.mark.anyio
@pytest.mark.parametrize(
    "html, stops",
    PARTS,
    ids=["follows the theme", "always dark", "faint", "script error", "cut by its height", "cut by a box", "overlapping", "scrolls", "scrolls inside a full part", "its own dark colours"],
)
async def test_what_the_renders_show_can_stop_delivery(tmp_path, html, stops):
    from medra.maker.render import Renderer
    from medra.maker.tools import blocking

    cfg = settings(tmp_path)
    renderer = Renderer(cfg, tmp_path)
    if not renderer.available:
        pytest.skip("no headless browser on this machine")
    verdict = library_reader(cfg)(f"root = Reply([p])\np = Sandbox({json.dumps(html)}, \"Parte\", 200)")
    renders, _ = await renderer.screen(verdict["tree"], verdict["state"], {"app": {"id": "a", "name": "A"}, "lang": "es", "data": {}, "vars": {}}, [], "A")
    found = blocking(renders)
    if stops is None:
        assert found == []
    else:
        assert any(stops in f for f in found), found


@pytest.mark.anyio
async def test_agua_s_week_chart_with_its_day_letters_cut_stops_delivery_until_the_part_is_tall_enough(tmp_path):
    """The case that slipped through (2026-10-20): after a change, Agua's week chart kept a part height of 124 dp, too
    short for its bars and day letters, so the letters lost their bottom. The renders showed it and nothing measured it."""
    from medra.maker.render import Renderer
    from medra.maker.tools import blocking, said

    cfg = settings(tmp_path)
    renderer = Renderer(cfg, tmp_path)
    if not renderer.available:
        pytest.skip("no headless browser on this machine")
    part = (Path(__file__).parent / "fixtures" / "agua_week_part.html").read_text()
    context = {"app": {"id": "agua", "name": "Agua"}, "lang": "es", "params": {"goal": 2000, "unit": "ml"}, "data": {"summary": {"week": [0, 0, 0, 0, 0, 2160, 1000], "goal": 2000, "week_labels": ["X", "J", "V", "S", "D", "L", "M"]}}, "vars": {}}

    async def look(height: int):
        verdict = library_reader(cfg)(f"root = Reply([p])\np = Sandbox({json.dumps(part)}, \"Semana\", {height})")
        renders, _ = await renderer.screen(verdict["tree"], verdict["state"], context, [], "Agua")
        return renders

    cut = await look(124)
    found = blocking(cut)
    assert found and all("text cut" in f and "the part's height" in f for f in found), found
    assert any('"X"' in line and "6 more like it" in line for line in said(cut[0]))
    assert blocking(await look(170)) == []
    class Same(StubRenderer):
        """A part that paints the same colours in both themes, until the maker uses the theme's variables."""

        async def screen(self, tree, state, context, tools, name):
            fixed = "var(--fg)" not in json.dumps(tree)
            palettes = {t: (["rgb(238, 238, 238) on rgb(17, 17, 17)"] if fixed else [f"color in {t}"]) for t in ("light", "dark")}
            part = lambda t: {"title": "Parte", "faults": [], "calls": [], "measure": {"palette": palettes[t], "faint": []}}  # noqa: E731
            return [Render("screen", t, None, {"measure": {}, "parts": [part(t)]}) for t in ("light", "dark")], {"full_screen_part": False, "parts": 1}

    cfg = settings(tmp_path).model_copy(update={"app_maker_theme_ignored": "block"})
    book = AppBook(cfg, today=date(2026, 10, 19))
    provider = Scripted(
        call("app_new", template="tracker", params={"what": "Frases"}, language="es"),
        call("app_write", target="screen", content='root = Reply([p])\np = Sandbox("<p style=\\"color:#eee;background:#111\\">x</p>", "Parte", 120)'),
        call("app_check"),
        call("app_look"),
        call("app_deliver"),
        call("app_patch", target="part", name="p", find="color:#eee;background:#111", replace="color: var(--fg)"),
        call("app_check"),
        call("app_look"),
        call("app_deliver"),
        "Hecha.",
    )
    job = await run_job(cfg, book, lambda s, n: provider, library_reader(cfg), set(), "brief", "es", renderer=Same())
    told = [m["content"] for m in provider.calls[-1] if m["role"] == "tool"]
    assert "ignores the theme" in told[3] and told[4].startswith("not delivered: the last look found")
    assert told[8].startswith("Delivered") and job.app is not None


@pytest.mark.anyio
async def test_an_app_dark_on_purpose_is_only_pointed_out_by_default(tmp_path):
    class Dark(StubRenderer):
        async def screen(self, tree, state, context, tools, name):
            part = lambda t: {"title": "Parte", "faults": [], "calls": [], "measure": {"palette": ["rgb(238, 238, 238) on rgb(17, 17, 17)"], "faint": []}}  # noqa: E731
            return [Render("screen", t, None, {"measure": {}, "parts": [part(t)]}) for t in ("light", "dark")], {"full_screen_part": False, "parts": 1}

    cfg = settings(tmp_path)
    book = AppBook(cfg, today=date(2026, 10, 19))
    provider = Scripted(
        call("app_new", template="tracker", params={"what": "Frases"}, language="es"),
        call("app_write", target="screen", content='root = Reply([p])\np = Sandbox("<p style=\\"color:#eee;background:#111\\">x</p>", "Parte", 120)'),
        call("app_check"),
        call("app_look"),
        call("app_deliver"),
        "Hecha.",
    )
    job = await run_job(cfg, book, lambda s, n: provider, library_reader(cfg), set(), "brief", "es", renderer=Dark())
    told = [m["content"] for m in provider.calls[-1] if m["role"] == "tool"]
    assert "does not stop delivery" in told[3] and told[4].startswith("Delivered") and job.app is not None
