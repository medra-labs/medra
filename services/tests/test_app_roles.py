"""Making an app as roles: a planner that works out what the person wants and asks only what is theirs to decide, and a
builder that builds the plan the person approved and never asks. The order lives in code (maker/agent.py), each role
runs on its own model, and a question waits in the run's log like a permission does, across a disconnect."""

import asyncio
import json
import os
import time
from datetime import date
from pathlib import Path

import pytest
from fastapi.testclient import TestClient

from medra.apps.book import AppBook
from medra.check import library_reader
from medra.harness.approvals import Approvals
from medra.harness.asking import PLANNING, Planning
from medra.harness.loop import run_tool, run_turn
from medra.harness.runs import CURRENT, Runs, Scope
from medra.maker import agent as maker_agent
from medra.providers.base import ToolCall
from medra.server import create_app, load_agents
from medra.settings import ModelRef, Provider, Settings
from medra.tools.ask import ask_tools
from tests.test_loop import Scripted
from tests.test_maker import StubRenderer
from tests.test_runs import read

needs_reader = pytest.mark.skipif(library_reader(Settings()) is None, reason="the builder's checks need Node and the library's bundle")


def call(tool, **args) -> ToolCall:
    return ToolCall(tool, tool, json.dumps(args, ensure_ascii=False))


def settings(tmp_path, **kw) -> Settings:
    """Each role on a model of its own, each model on a provider of its own, so a test sees which role called which."""
    providers = {name: Provider(base_url="http://localhost", api_key_env="NONE") for name in ("main", "plans", "builds")}
    models = {
        "default": ModelRef(provider="main", model="main"),
        "planner": ModelRef(provider="plans", model="small-planner"),
        "builder": ModelRef(provider="builds", model="builder"),
    }
    return Settings(
        providers=providers,
        models=models,
        app_planner_model="planner",
        app_maker_model="builder",
        apps_dir=tmp_path / "apps",
        notes_dir=tmp_path / "notes",
        agents_dir=tmp_path / "agents",
        app_maker_dir=tmp_path / "maker",
        conversations_dir=tmp_path / "conversations",
        run_ping_seconds=0.2,
        **kw,
    )


NARUTO = [
    {
        "header": "Tipo",
        "question": "¿Qué quieres que sea tu app de Naruto?",
        "options": [
            {"label": "Seguir episodios (Recomendado)", "description": "Marca los que has visto y te dice por cuál vas."},
            {"label": "Quiz", "description": "Preguntas sobre la serie."},
            {"label": "Personajes", "description": "Una galería con sus fichas."},
        ],
        "multiSelect": False,
    },
    {
        "header": "Serie",
        "question": "¿Qué series incluye?",
        "options": [
            {"label": "Naruto y Shippuden (Recomendado)", "description": "Las dos."},
            {"label": "Solo Naruto", "description": "La primera."},
            {"label": "Boruto", "description": "La continuación."},
        ],
        "multiSelect": True,
    },
]

PLAN_WATER = "Cuenta los vasos de agua del día.\nVasos de 250 ml.\nGuarda cada vaso con su hora."
PLAN_NARUTO = "Sigue los episodios de Naruto y Shippuden.\nMarca los vistos y muestra por cuál vas.\nGuarda cada episodio visto."


DESIGN = {
    "kind": "tracker",
    "feel": "Tranquila y clara, como un vaso de agua.",
    "interaction": "Tocar el vaso para servir uno; se llena a la vista.",
    "life": "El agua sube y se asienta; al llegar a la meta el vaso cambia de tono.",
    "structure": "El vaso grande arriba y lo de hoy debajo.",
}


def plan(text, assumed=(), design=None):
    return call("plan_write", name="App", subject="Una app de prueba", plan=text, assumed=list(assumed), design=design or DESIGN, language="es")


BUILD_NEW = [call("app_new", template="tracker", params={"what": "Episodios"}, language="es"), call("app_check"), call("app_look"), call("app_deliver"), "Hecha."]
BUILD_CHANGE = [call("app_params", params={"goal": 10}), call("app_check"), call("app_look"), call("app_deliver"), "Cambiada."]

# (kind, an app the person has, what Medra calls, the planner's script, the answers the person gives to each card in
# order, the cards the person sees, whether the plan reaches the builder)
KINDS = [
    (
        "a clear new app asks nothing and builds at once",
        None,
        call("make_app", request="una app para contar los vasos de agua, vasos de 250", language="es"),
        [plan(PLAN_WATER), "Listo."],
        [],
        [],
    ),
    (
        "an ambiguous app asks, then shows the plan",
        None,
        call("make_app", request="hazme una app de Naruto", language="es"),
        [call("ask_person", questions=NARUTO, language="es"), plan(PLAN_NARUTO), "Listo."],
        [{"answers": [{"header": "Tipo", "chosen": ["Seguir episodios"]}, {"header": "Serie", "chosen": ["Naruto y Shippuden", "Boruto"]}]}, {"choice": "build", "plan": PLAN_NARUTO}],
        ["questions", "plan"],
    ),
    (
        "make it your way asks nothing more",
        None,
        call("make_app", request="hazme una app de Naruto", language="es"),
        [call("ask_person", questions=NARUTO[:1], language="es"), call("ask_person", questions=NARUTO[1:], language="es"), plan(PLAN_NARUTO), "Listo."],
        [{"answers": [], "your_way": True}, {"choice": "build", "plan": PLAN_NARUTO}],
        ["questions", "plan"],
    ),
    (
        "a small change asks nothing",
        ("counter", {"what": "Correr"}),
        call("change_app", app="Correr", request="pon la meta en 10"),
        [plan("La meta pasa a 10."), "Listo."],
        [],
        [],
    ),
    (
        "a big change is planned like a new app",
        ("counter", {"what": "Correr"}),
        call("change_app", app="Correr", request="conviértela en un diario de entrenos"),
        [plan("Pasa a ser un diario de entrenos: cada día, qué hiciste y cuánto.", assumed=["Deja de contar carreras y guarda entrenos con su tipo y su duración."]), "Listo."],
        [{"choice": "build", "plan": "Pasa a ser un diario de entrenos: cada día, qué hiciste y cuánto."}],
        ["plan"],
    ),
]


def drive(client, conversation, answers: list[dict], seconds: float = 10, unanswered: bool = False) -> list[dict]:
    """Follows the conversation's log as the phone does and answers each card in turn, until the run is done."""
    answers = list(answers)
    answered: set[str] = set()
    end = time.monotonic() + seconds
    while time.monotonic() < end:
        events = read(client, conversation)
        answered |= {json.loads(e["text"])["id"] for e in events if e["type"] == "answered"}
        for event in events:
            if event["type"] == "ask":
                body = json.loads(event["text"])
                if body["id"] not in answered and body.get("kind") and not unanswered:
                    answered.add(body["id"])
                    assert answers, f"a card nobody expected: {body}"
                    assert client.post("/approve", json={"id": body["id"], "answer": answers.pop(0)}).json() == {"accepted": True}
        if any(e["type"] == "done" for e in events):
            return events
        time.sleep(0.02)
    raise AssertionError(f"the run did not end: {read(client, conversation)}")


def started_with(cfg, medra, planner, builder, renderer=None):
    providers = {"main": medra, "plans": planner, "builds": builder}
    return TestClient(create_app(cfg, provider_of=lambda s, name: providers[name]))


@needs_reader
@pytest.mark.parametrize("kind, before, medra_call, planner_script, answers, cards", KINDS, ids=[k[0] for k in KINDS])
def test_each_kind_of_request_asks_only_what_it_should(tmp_path, monkeypatch, kind, before, medra_call, planner_script, answers, cards):
    monkeypatch.setattr(maker_agent, "Renderer", lambda s, f: StubRenderer())
    cfg = settings(tmp_path)
    if before:
        AppBook(cfg, today=date(2026, 10, 19)).create(*before, False, "es")
    medra = Scripted(medra_call, "Ya la tienes.")
    planner = Scripted(*planner_script)
    builder = Scripted(*(BUILD_CHANGE if before else BUILD_NEW))
    with started_with(cfg, medra, planner, builder) as client:
        conversation = client.post("/runs", json={"message": "hazme una app", "locale": "es-ES"}).json()["conversation"]
        events = drive(client, conversation, answers)
    asks = [json.loads(e["text"]) for e in events if e["type"] == "ask"]
    # Medra asks no permission of its own: the planner's cards are where the person decides.
    assert [a.get("kind") for a in asks] == cards
    told = next(m["content"] for m in medra.calls[-1] if m["role"] == "tool") + str([m["content"][:300] for m in builder.calls[-1] if m["role"] == "tool"])
    assert events[-1]["text"] == "Ya la tienes." and any(e["type"] == "app" for e in events), told
    # The pipeline is code: the planner ran first and the builder built the plan it wrote, on their own models.
    assert planner.calls and builder.calls
    builder_brief = builder.calls[0][1]["content"]
    written = json.loads(next(c for c in planner_script if isinstance(c, ToolCall) and c.name == "plan_write").arguments)["plan"]
    assert "The plan the person approved" in builder_brief and written in builder_brief
    # The builder is never offered a way to ask the person.
    assert all("ask_person" not in json.dumps(offered or []) for offered in builder.offered)
    assert "ask_planner" in json.dumps(builder.offered[0])


@needs_reader
def test_make_it_your_way_refuses_the_next_question(tmp_path, monkeypatch):
    monkeypatch.setattr(maker_agent, "Renderer", lambda s, f: StubRenderer())
    cfg = settings(tmp_path)
    _, _, medra_call, script, answers, _ = KINDS[2]
    planner = Scripted(*script)
    with started_with(cfg, Scripted(medra_call, "Ya."), planner, Scripted(*BUILD_NEW)) as client:
        conversation = client.post("/runs", json={"message": "hazme una app de Naruto"}).json()["conversation"]
        drive(client, conversation, answers)
    told = [m["content"] for m in planner.calls[3] if m["role"] == "tool"]
    assert "make it your way" in told[0] and "Do not ask" in told[1]


@needs_reader
def test_the_planner_hears_the_answers_and_the_card_is_kept_in_the_log(tmp_path, monkeypatch):
    monkeypatch.setattr(maker_agent, "Renderer", lambda s, f: StubRenderer())
    cfg = settings(tmp_path)
    _, _, medra_call, script, answers, _ = KINDS[1]
    planner = Scripted(*script)
    with started_with(cfg, Scripted(medra_call, "Ya."), planner, Scripted(*BUILD_NEW)) as client:
        conversation = client.post("/runs", json={"message": "hazme una app de Naruto"}).json()["conversation"]
        drive(client, conversation, answers)
        reopened = read(client, conversation)
    told = next(m["content"] for m in planner.calls[1] if m["role"] == "tool")
    assert "Tipo: Seguir episodios" in told and "Serie: Naruto y Shippuden, Boruto" in told
    card = json.loads(next(e["text"] for e in reopened if e["type"] == "ask"))
    # The card says what it asks and marks the recommended option in the person's language, without the mark in the label.
    assert card["kind"] == "questions" and card["title"] == NARUTO[0]["question"] and card["recommended"] == "(Recomendado)"
    assert card["questions"][0]["options"][0] == {"label": "Seguir episodios", "description": NARUTO[0]["options"][0]["description"], "recommended": True}
    # Reopening shows the card answered: the answer is in the log, nested under the planner's run.
    answer = json.loads(next(e["text"] for e in reopened if e["type"] == "answered"))
    assert answer["id"] == card["id"] and answer["answer"]["answers"][0]["chosen"] == ["Seguir episodios"]
    assert all(e.get("parent") for e in reopened if e["type"] in ("ask", "answered"))


# ask_person's shape, checked before the person sees anything.

def valid(**changes):
    q = json.loads(json.dumps(NARUTO[0]))
    q.update(changes)
    return q


SHAPES = [
    ("five questions", [valid(header=f"Q{i}") for i in range(5)], "too long"),
    ("a header past 12 characters", [valid(header="Una cabecera larga")], "is too long"),
    ("one option", [valid(options=NARUTO[0]["options"][:1])], "is too short"),
    ("five options", [valid(options=NARUTO[0]["options"] + [{"label": f"O{i}", "description": "x"} for i in range(2)])], "is too long"),
    ("the recommended one not first", [valid(options=list(reversed(NARUTO[0]["options"])))], "put the recommended one first"),
    ("an option for their own words", [valid(options=NARUTO[0]["options"][:2] + [{"label": "Otro", "description": "x"}])], "the phone adds it"),
    ("two questions with one header", [valid(), valid()], "same header"),
    ("a preview while previews are off", [valid(options=[{**NARUTO[0]["options"][0], "preview": "[ ]"}, NARUTO[0]["options"][1]])], "not allowed"),
]


@pytest.mark.anyio
@pytest.mark.parametrize("name, questions, says", SHAPES, ids=[s[0] for s in SHAPES])
async def test_a_question_out_of_shape_goes_back_to_the_model(name, questions, says):
    entry = {e.tool.name: e for e in ask_tools(Settings())}["ask_person"]
    agent = load_agents()["general"].model_copy(update={"tools": ["ask_person"]})
    told = await run_tool(agent, entry, ToolCall("1", "ask_person", json.dumps({"questions": questions, "language": "es"})), Settings())
    assert "not valid" in told and says in told, told


@pytest.mark.anyio
async def test_an_invalid_question_is_asked_again_and_only_the_valid_one_reaches_the_person(tmp_path):
    approvals = Approvals()
    runs = Runs(tmp_path, approvals=approvals)
    await runs.append("c1", "message", "hola", "r1")
    provider = Scripted(call("ask_person", questions=[valid(header="Demasiado largo aquí")], language="es"), call("ask_person", questions=[valid()], language="es"), "Vale.")
    agent = load_agents()["general"].model_copy(update={"tools": ["ask_person"]})
    tools = {e.tool.name: e for e in ask_tools(Settings())}
    CURRENT.set(Scope(runs, "c1", "r1"))

    async def answer():
        while not any(e["type"] == "ask" for e in runs._log("c1").events):
            await asyncio.sleep(0.01)
        card = json.loads(next(e["text"] for e in runs._log("c1").events if e["type"] == "ask"))
        approvals.answer(card["id"], {"answers": [{"header": "Tipo", "chosen": ["Quiz"]}]})

    helper = asyncio.create_task(answer())
    events = [e async for e in run_turn(agent, Settings(check_enabled=False), provider, [], "hola", tools=tools)]
    await helper
    told = [m["content"] for m in provider.calls[-1] if m["role"] == "tool"]
    assert "not valid" in told[0] and "Tipo: Quiz" in told[1]
    assert [e["type"] for e in runs._log("c1").events].count("ask") == 1 and events[-1].text == "Vale."


@pytest.mark.anyio
async def test_with_nobody_to_ask_the_model_decides_with_the_recommended_options():
    entry = {e.tool.name: e for e in ask_tools(Settings())}["ask_person"]
    told = await entry.run({"questions": [valid()], "language": "es"})
    assert "recommended" in told


@pytest.mark.anyio
async def test_the_question_budget_and_the_builder_phase_are_kept():
    entry = {e.tool.name: e for e in ask_tools(Settings())}["ask_person"]
    planning = Planning("when_missing", limit=1)
    token = PLANNING.set(planning)
    try:
        assert "1 more question" in await entry.run({"questions": NARUTO, "language": "es"})
        planning.asked = 1
        assert "all the questions you may" in await entry.run({"questions": NARUTO[:1], "language": "es"})
        planning.asked, planning.phase = 0, "building"
        assert "the builder never asks" in await entry.run({"questions": NARUTO[:1], "language": "es"})
    finally:
        PLANNING.reset(token)


# A question waits on the server like a permission does.

@needs_reader
def test_a_question_waits_across_a_disconnect_and_the_answer_is_kept(tmp_path, monkeypatch):
    monkeypatch.setattr(maker_agent, "Renderer", lambda s, f: StubRenderer())
    cfg = settings(tmp_path)
    _, _, medra_call, script, answers, _ = KINDS[1]
    with started_with(cfg, Scripted(medra_call, "Ya."), Scripted(*script), Scripted(*BUILD_NEW)) as client:
        conversation = client.post("/runs", json={"message": "hazme una app de Naruto"}).json()["conversation"]
        end = time.monotonic() + 5
        while not any(e["type"] == "ask" for e in read(client, conversation)) and time.monotonic() < end:
            time.sleep(0.02)
        first = read(client, conversation)
        # The phone goes away; the run keeps waiting. Coming back, it reads on from the last number it saw.
        time.sleep(0.3)
        later = read(client, conversation, after=first[-1]["seq"])
        assert not any(e["type"] in ("answered", "done") for e in later)
        card = json.loads(next(e["text"] for e in first if e["type"] == "ask"))
        assert client.post("/approve", json={"id": card["id"], "answer": answers[0]}).json() == {"accepted": True}
        events = drive(client, conversation, answers[1:])
    assert [e["type"] for e in events].count("answered") == 2 and events[-1]["type"] == "done"
    # The log on disk has it too, for a server that restarts.
    again = Runs(cfg.conversations_dir)
    kept = [e for e in again._log(conversation).events if e["type"] in ("ask", "answered")]
    assert [json.loads(e["text"])["kind"] for e in kept] == ["questions", "questions", "plan", "plan"]


# The plan card's three answers, and its edits.

def plan_run(tmp_path, monkeypatch, planner_script, answers, **kw):
    monkeypatch.setattr(maker_agent, "Renderer", lambda s, f: StubRenderer())
    cfg = settings(tmp_path, app_plan="always", **kw)
    planner = Scripted(*planner_script)
    builder = Scripted(*BUILD_NEW)
    with started_with(cfg, Scripted(call("make_app", request="una app de agua", language="es"), "Ya."), planner, builder) as client:
        conversation = client.post("/runs", json={"message": "una app de agua"}).json()["conversation"]
        events = drive(client, conversation, answers)
    return events, planner, builder


@needs_reader
def test_build_builds_the_plan_as_the_person_edited_it(tmp_path, monkeypatch):
    edited = PLAN_WATER + "\nCon un widget pequeño."
    events, _, builder = plan_run(tmp_path, monkeypatch, [plan(PLAN_WATER), "Listo."], [{"choice": "build", "plan": edited}])
    assert edited in builder.calls[0][1]["content"]
    # The approved plan names the conversation's subject, for its title (harness/titles.py).
    approved = [json.loads(e["text"]) for e in events if e["type"] == "plan_approved"]
    assert approved == [{"subject": "Una app de prueba", "name": "App"}]
    ends = [json.loads(e["text"]) for e in events if e["type"] == "work_end"]
    assert ends[-1]["role"] == "builder" and ends[-1]["steps"] is False


@needs_reader
def test_build_and_show_each_step_says_so_to_the_phone(tmp_path, monkeypatch):
    events, _, _ = plan_run(tmp_path, monkeypatch, [plan(PLAN_WATER), "Listo."], [{"choice": "build_steps", "plan": PLAN_WATER}])
    answered = [json.loads(e["text"]) for e in events if e["type"] == "answered"]
    assert answered[0]["answer"]["choice"] == "build_steps"
    assert json.loads([e for e in events if e["type"] == "work_end"][-1]["text"])["steps"] is True


@needs_reader
def test_keep_planning_goes_back_to_the_planner_with_what_to_change(tmp_path, monkeypatch):
    second = PLAN_WATER.replace("250", "330")
    events, planner, builder = plan_run(
        tmp_path,
        monkeypatch,
        [plan(PLAN_WATER), plan(second), "Listo."],
        [{"choice": "replan", "plan": PLAN_WATER, "note": "mis vasos son de 330"}, {"choice": "build", "plan": second}],
    )
    told = [m["content"] for m in planner.calls[1] if m["role"] == "tool"]
    assert "mis vasos son de 330" in told[0]
    assert [json.loads(e["text"])["kind"] for e in events if e["type"] == "ask"] == ["plan", "plan"]
    assert second in builder.calls[0][1]["content"]


@needs_reader
def test_no_answer_to_the_plan_builds_nothing(tmp_path, monkeypatch):
    monkeypatch.setattr(maker_agent, "Renderer", lambda s, f: StubRenderer())
    cfg = settings(tmp_path, app_plan="always", run_approval_seconds=0.3)
    builder = Scripted(*BUILD_NEW)
    medra = Scripted(call("make_app", request="una app de agua", language="es"), "No se hizo.")
    with started_with(cfg, medra, Scripted(plan(PLAN_WATER), "Sin respuesta."), builder) as client:
        conversation = client.post("/runs", json={"message": "una app de agua"}).json()["conversation"]
        events = drive(client, conversation, [], unanswered=True)
    assert not builder.calls and not any(e["type"] == "app" for e in events)
    assert "Nothing was built" in next(m["content"] for m in medra.calls[-1] if m["role"] == "tool")


@needs_reader
def test_never_leaves_the_planner_out(tmp_path, monkeypatch):
    monkeypatch.setattr(maker_agent, "Renderer", lambda s, f: StubRenderer())
    cfg = settings(tmp_path, app_plan="never")
    planner = Scripted()
    builder = Scripted(*BUILD_NEW)
    with started_with(cfg, Scripted(call("make_app", request="una app de agua", language="es"), "Ya."), planner, builder) as client:
        conversation = client.post("/runs", json={"message": "una app de agua"}).json()["conversation"]
        drive(client, conversation, [])
    assert not planner.calls and builder.calls and "The plan the person approved" not in builder.calls[0][1]["content"]


@needs_reader
def test_a_doubt_of_the_builder_goes_to_the_planner_not_the_person(tmp_path, monkeypatch):
    monkeypatch.setattr(maker_agent, "Renderer", lambda s, f: StubRenderer())
    cfg = settings(tmp_path)
    planner = Scripted(plan(PLAN_WATER), "Listo.", "Usa vasos de 250: lo dijo al pedirla.")
    builder = Scripted(call("ask_planner", doubt="¿Los vasos son de 250 o de 330?"), *BUILD_NEW)
    with started_with(cfg, Scripted(call("make_app", request="una app de agua, vasos de 250", language="es"), "Ya."), planner, builder) as client:
        conversation = client.post("/runs", json={"message": "una app de agua"}).json()["conversation"]
        events = drive(client, conversation, [])
    assert "son de 250 o de 330" in planner.calls[2][-1]["content"]
    assert "Usa vasos de 250" in next(m["content"] for m in builder.calls[1] if m["role"] == "tool")
    assert not any(e["type"] == "ask" for e in events)


def test_each_role_has_its_own_manifest_and_the_builder_cannot_ask():
    from medra.maker.agent import load_maker
    from medra.maker.planner import load_planner

    cfg = Settings(app_planner_model="strong")
    planner, builder = load_planner(cfg), load_maker(cfg)
    assert planner.model == "strong" and builder.model == "default"
    assert "ask_person" in planner.tools and "plan_write" in planner.tools
    assert "ask_person" not in builder.tools and "ask_planner" in builder.tools
    assert not set(planner.tools) & {"app_write", "app_deliver", "app_new", "notes_add"}


# The recorded logs a phone replays (packages/contract/fixtures): one this pipeline writes, and one recorded on a server
# from before roles said where their work starts. apps/android's MakeAppReplayTest replays both.
FIXTURES = Path(__file__).parents[2] / "packages" / "contract" / "fixtures"
ROLES_LOG = FIXTURES / "make_app_roles.jsonl"
BEFORE_ROLES_LOG = FIXTURES / "make_app_before_roles.jsonl"


def shape(events: list[dict]) -> list[tuple[str, str]]:
    """A log as the nesting a client sees: each event as (type, whose run it is: `turn`, or the role that runs it), with
    repeats of the same pair folded. A run that never said its role (a log from before roles did) is `nested`."""
    top = next(e["run"] for e in events if e["type"] == "message")
    roles = {e["run"]: json.loads(e["text"])["role"] for e in events if e["type"] == "work_start" and "role" in json.loads(e["text"])}
    out: list[tuple[str, str]] = []
    for e in events:
        if e["type"] in ("delta", "title", "ping"):
            continue
        who = "turn" if e.get("run") in (top, None) and not e.get("parent") else roles.get(e["run"], "nested")
        if not out or out[-1] != (e["type"], who):
            out.append((e["type"], who))
    return out


def failed_build(tmp_path, monkeypatch) -> list[dict]:
    """A made app as Jose's went: the planner asks, the plan is approved, and the builder runs out of steps."""
    monkeypatch.setattr(maker_agent, "Renderer", lambda s, f: StubRenderer())
    cfg = settings(tmp_path, app_plan="always", app_maker_max_steps=3, app_maker_steps_warning=0)
    planner = Scripted(call("ask_person", questions=NARUTO[:1], language="es"), plan(PLAN_WATER), "Listo.")
    builder = Scripted(call("app_new", template="tracker", params={"what": "Comidas"}, language="es"), call("app_check"), call("app_look"), call("app_check"), "Sin terminar.")
    medra = Scripted(call("make_app", request="hazme una app para guardar lo que como", language="es"), "No he podido terminarla.")
    with started_with(cfg, medra, planner, builder) as client:
        conversation = client.post("/runs", json={"message": "hazme una app para guardar lo que como", "locale": "es-ES"}).json()["conversation"]
        return drive(client, conversation, [{"answers": [{"header": "Tipo", "chosen": ["Seguir episodios"]}]}, {"choice": "build", "plan": PLAN_WATER}])


@needs_reader
def test_each_role_says_where_its_work_starts_before_any_of_it(tmp_path, monkeypatch):
    events = failed_build(tmp_path, monkeypatch)
    top = events[0]["run"]
    starts = [e for e in events if e["type"] == "work_start"]
    assert [json.loads(e["text"]) for e in starts] == [{"role": "planner", "title": "Haciendo una app"}, {"role": "builder", "title": "Haciendo una app"}]
    assert all(e["parent"] == top for e in starts)
    # Every nested event comes after its run's start, so a client reading from any point knows where it hangs.
    for e in events:
        if e.get("parent"):
            assert next(x for x in events if x["run"] == e["run"])["type"] == "work_start", e
    end = json.loads([e for e in events if e["type"] == "work_end"][-1]["text"])
    assert end["role"] == "builder" and end["ok"] is False and end["why"] == "steps"
    if os.environ.get("MEDRA_WRITE_FIXTURES"):
        ROLES_LOG.write_text("".join(json.dumps(e, ensure_ascii=False) + "\n" for e in events))
    # The phone's replay test reads the recorded log: it has the shape this pipeline writes now.
    assert shape(events) == shape([json.loads(line) for line in ROLES_LOG.read_text().splitlines()])


@pytest.mark.parametrize("fixture", [ROLES_LOG, BEFORE_ROLES_LOG], ids=["roles", "before roles"])
def test_a_recorded_make_app_log_is_given_back_whole_from_any_point(tmp_path, fixture):
    """Reopening reads the log again: from its start it is given back whole, nested work and all, and from any later
    point exactly what came after it, so nothing of a role's work is missed or given twice."""
    recorded = [json.loads(line) for line in fixture.read_text().splitlines()]
    folder = tmp_path / "conversations" / "c1"
    folder.mkdir(parents=True)
    (folder / "events.jsonl").write_text(fixture.read_text())
    runs = Runs(tmp_path / "conversations")

    async def read_from(after: int) -> list[dict]:
        return [e async for e in runs.follow("c1", after, keep=False)]

    for after in range(len(recorded)):
        assert asyncio.run(read_from(after)) == recorded[after:]
    assert ("work_end", "builder" if fixture == ROLES_LOG else "nested") in shape(recorded)
