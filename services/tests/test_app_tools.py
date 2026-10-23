import asyncio
import json
from datetime import date

import pytest
from fastapi.testclient import TestClient

from medra.apps.book import AppBook
from medra.harness.approvals import Approvals
from medra.harness.cards import card_of
from medra.harness.loop import run_turn
from medra.harness.manifest import AgentManifest, Permission, decide
from medra.providers.base import ToolCall
from medra.server import create_app, load_agents
from medra.settings import Settings
from medra.tools.apps import apps_tools

from tests.test_loop import Scripted


def settings(tmp_path, **kw) -> Settings:
    return Settings(apps_dir=tmp_path / "apps", notes_dir=tmp_path / "notes", agents_dir=tmp_path / "agents", **kw)


def tools_for(tmp_path, **kw):
    cfg = settings(tmp_path, **kw)
    book = AppBook(cfg, today=date(2026, 10, 18))
    return cfg, book, {e.tool.name: e for e in apps_tools(book)}


# The template tools an agent can still be given; the shipped agents hand app work to the app maker (test_maker.py).
APP_TOOLS = ["app_make", "app_update", "app_starter"]


def general() -> AgentManifest:
    agent = load_agents()["general"]
    return agent.model_copy(update={"tools": [*agent.tools, *APP_TOOLS]})


def call(name, **args) -> ToolCall:
    return ToolCall("1", name, json.dumps(args))


def lines(response) -> list[dict]:
    return [json.loads(line[6:]) for line in response.text.splitlines() if line.startswith("data: ")]


def test_an_agent_with_both_tools_asks_only_to_make(tmp_path):
    _, _, tools = tools_for(tmp_path)
    agent = general()
    assert decide(agent, tools["app_offer"].tool) is Permission.ALLOW  # it reads and creates nothing
    assert decide(agent, tools["app_make"].tool) is Permission.ASK  # it writes, so it asks like other writes
    assert "app_offer" in agent.instructions


def test_the_tools_tell_the_model_which_templates_there_are(tmp_path):
    _, _, tools = tools_for(tmp_path)
    for tool in (tools["app_offer"], tools["app_make"]):
        for name in ("tracker", "checklist", "counter", "countdown"):
            assert name in tool.tool.description
        assert "unit_one" in tool.tool.description and "latest = the day's last value counts" in tool.tool.description  # every param, with its options
        assert "goal only if they said one" in tool.tool.description


@pytest.mark.anyio
async def test_an_offer_creates_nothing_and_comes_as_one_event_just_before_done(tmp_path):
    cfg, book, tools = tools_for(tmp_path)
    provider = Scripted(call("app_offer", template="tracker", params={"what": "agua", "unit": "L", "goal": 2}, why="Te he oído contar el agua tres veces.", language="es"), "Si quieres, te llevo la cuenta.")
    events = [e async for e in run_turn(general(), cfg, provider, [], "hoy he bebido 1 litro", tools=tools)]
    assert [e.type for e in events if e.type != "delta"] == ["step", "status", "offer", "done"]
    card = json.loads(next(e for e in events if e.type == "offer").text)
    assert card == {
        "type": "offer",
        "id": "offer-tracker-agua",
        "kind": "app",
        "title": "Seguimiento: Agua",
        "name": "Agua",
        "reads": ["Sus propios datos"],
        "keeps": ["Se queda aquí"],
        "unlocks": ["Cuánto llevas hoy, y tu meta si la pones", "Tus últimos días en barras", "Tu media", "Tus registros, con deshacer"],
        "template": "tracker",
        "params": {"what": "Agua", "unit": "L", "unit_one": "L", "goal": 2, "mode": "total"},
        "why": "Te he oído contar el agua tres veces.",
        "language": "es",
    }
    assert book.listing() == [] and not (tmp_path / "notes").exists()
    told = provider.calls[1][-1]["content"]
    assert "Do not mention it at all" in told and "do not offer it again" in told
    assert events[-1].text == "Si quieres, te llevo la cuenta."


@pytest.mark.anyio
async def test_the_same_offer_twice_in_a_turn_is_shown_once(tmp_path):
    cfg, _, tools = tools_for(tmp_path)
    again = call("app_offer", template="tracker", params={"what": "Agua"}, why="x", language="es")
    provider = Scripted(again, again, "ok")
    events = [e async for e in run_turn(general(), cfg, provider, [], "hi", tools=tools)]
    assert [e.type for e in events].count("offer") == 1


@pytest.mark.anyio
async def test_a_declined_offer_and_an_app_that_exists_are_not_offered_again(tmp_path):
    cfg, book, tools = tools_for(tmp_path)
    book.decline("tracker", {"what": "Agua"})
    book.create("counter", {"what": "Leer"})
    for args, saying in (
        (dict(template="tracker", params={"what": "agua"}, why="x", language="es"), "already said no"),
        (dict(template="counter", params={"what": "leer"}, why="x", language="es"), "already has an app"),
    ):
        provider = Scripted(call("app_offer", **args), "ok")
        events = [e async for e in run_turn(general(), cfg, provider, [], "hi", tools=tools)]
        assert "offer" not in [e.type for e in events]
        assert saying in provider.calls[1][-1]["content"]


@pytest.mark.anyio
async def test_an_offer_for_a_template_that_does_not_exist_or_bad_params_says_so_to_the_model(tmp_path):
    cfg, _, tools = tools_for(tmp_path)
    for args, saying in (
        (dict(template="game", why="x", language="es"), "no template called game"),
        (dict(template="tracker", params={"goal": "lots"}, why="x", language="es"), "must be a number"),
        (dict(template="tracker", params={"mode": "daily"}, why="x", language="es"), "mode cannot be 'daily': it is one of total"),
        (dict(template="tracker", params={"daily": True}, why="x", language="es"), "no param called daily; its params are what, unit, unit_one, goal, mode"),
    ):
        provider = Scripted(call("app_offer", **args), "ok")
        events = [e async for e in run_turn(general(), cfg, provider, [], "hi", tools=tools)]
        assert "offer" not in [e.type for e in events]
        assert saying in provider.calls[1][-1]["content"] and "Nothing was offered" in provider.calls[1][-1]["content"]


async def make_with_answer(tmp_path, allow: bool, **args):
    cfg, book, tools = tools_for(tmp_path)
    approvals = Approvals()
    provider = Scripted(call("app_make", **args), "Hecho.")
    seen: list[dict] = []

    async def person():
        while not seen:
            await asyncio.sleep(0.01)
        approvals.answer(seen[0]["id"], allow)

    task = asyncio.create_task(person())
    events = []
    async for e in run_turn(general(), cfg, provider, [], "hazme una app para el agua", tools=tools, approvals=approvals):
        events.append(e)
        if e.type == "ask":
            seen.append(json.loads(e.text))
    await task
    return book, events, provider, seen[0]


@pytest.mark.anyio
async def test_making_an_app_asks_first_and_makes_it_when_allowed(tmp_path):
    book, events, provider, ask = await make_with_answer(tmp_path, True, template="tracker", params={"what": "Agua", "unit": "L", "goal": 2}, language="es")
    assert ask["title"] == "Medra quiere crear la app Agua" and ask["detail"] == "Plantilla: Seguimiento\nQué: Agua\nUnidad: L\nMeta al día: 2 L"
    assert [r["id"] for r in book.listing()] == ["agua"]
    assert book.get("agua")["params"]["goal"] == 2 and book.listing()[0]["store"].startswith("agua-")
    assert "Made the app Agua (id agua)" in provider.calls[1][-1]["content"]
    assert "offer" not in [e.type for e in events]


@pytest.mark.anyio
async def test_an_app_made_in_the_turn_is_an_app_event_right_after_its_status(tmp_path):
    _, events, _, _ = await make_with_answer(tmp_path, True, template="tracker", params={"what": "Agua"}, language="es")
    kinds = [e.type for e in events]
    assert kinds.count("app") == 1 and kinds.index("app") == kinds.index("status") + 1 and kinds[-1] == "done"
    card = json.loads(next(e.text for e in events if e.type == "app"))
    assert card["action"] == "made" and card["id"] == "agua" and card["name"] == "Agua"
    assert card["icon"] and card["template"] == "tracker" and card["template_name"] == "Seguimiento"


@pytest.mark.anyio
async def test_a_refused_app_or_an_offer_is_no_app_event(tmp_path):
    _, events, _, _ = await make_with_answer(tmp_path, False, template="tracker", params={"what": "Agua"}, language="es")
    assert "app" not in [e.type for e in events]
    cfg, _, tools = tools_for(tmp_path / "offer")
    provider = Scripted(call("app_offer", template="tracker", params={"what": "Agua"}, why="x", language="es"), "ok")
    assert "app" not in [e.type async for e in run_turn(general(), cfg, provider, [], "hi", tools=tools)]


@pytest.mark.anyio
async def test_changing_an_app_says_which_one_with_an_app_event(tmp_path):
    _, book, tools = tools_for(tmp_path)
    book.create("tracker", {"what": "Agua"}, lang="es")
    args = {"app": "Agua", "params": {"goal": 10}}
    told = await tools["app_update"].run(args)
    card = card_of("app_update", args, told)
    assert "(id agua)" in told and card["type"] == "app" and card["action"] == "changed" and card["id"] == "agua"


@pytest.mark.anyio
async def test_a_no_means_no_app(tmp_path):
    book, _, provider, _ = await make_with_answer(tmp_path, False, template="tracker", params={"what": "Agua"}, language="es")
    assert book.listing() == [] and "did not run" in provider.calls[1][-1]["content"]
    assert book.is_declined("tracker", {"what": "agua"})  # a No to making it is a No to offering it


@pytest.mark.anyio
async def test_making_an_app_that_exists_or_with_bad_params_makes_nothing_and_says_why(tmp_path):
    cfg, book, tools = tools_for(tmp_path)
    book.create("tracker", {"what": "Agua"})
    make = tools["app_make"]
    assert "already has an app" in await make.run({"template": "tracker", "params": {"what": "agua"}, "language": "es"})
    assert "no template called x" in await make.run({"template": "x", "language": "es"})
    assert "Nothing was made" in await make.run({"template": "tracker", "params": {"mode": "never"}, "language": "es"})
    assert len(book.listing()) == 1


@pytest.mark.anyio
async def test_a_widget_is_made_only_when_asked(tmp_path):
    _, book, tools = tools_for(tmp_path)
    await tools["app_make"].run({"template": "counter", "params": {"what": "Leer"}, "language": "es"})
    await tools["app_make"].run({"template": "counter", "params": {"what": "Correr"}, "widget": True, "language": "es"})
    assert {r["id"]: r["widget"] for r in book.listing()} == {"leer": False, "correr": True}


@pytest.mark.anyio
async def test_asking_for_a_widget_of_an_app_they_have_turns_its_widget_on_and_makes_nothing_new(tmp_path):
    _, book, tools = tools_for(tmp_path)
    book.create("counter", {"what": "Leer"})
    told = await tools["app_make"].run({"template": "counter", "params": {"what": "leer"}, "widget": True, "language": "es"})
    assert "widget is on now" in told and "Add widget to home" in told
    assert [(r["id"], r["widget"]) for r in book.listing()] == [("leer", True)]
    assert book.get("leer")["widget_program"]  # the phone can draw it now
    # Made with its widget, the answer tells the model where the person adds it.
    assert "Add widget to home" in await tools["app_make"].run({"template": "counter", "params": {"what": "Correr"}, "widget": True, "language": "es"})


def test_the_offer_event_travels_in_the_stream_in_the_same_shape_as_a_question(tmp_path):
    cfg = settings(tmp_path)
    provider = Scripted(call("app_offer", template="checklist", params={"what": "Compra", "items": "leche, pan"}, why="Apuntas la compra a menudo.", language="es"), "Mira esto.")
    with TestClient(create_app(cfg, provider_of=lambda s, name: provider)) as client:
        response = client.post("/chat", json={"message": "apunta leche y pan"})
    events = lines(response)
    assert [e["type"] for e in events][-2:] == ["offer", "done"]
    offer = events[-2]
    assert set(offer) == {"type", "text"} and json.loads(offer["text"])["template"] == "checklist"
    assert json.loads(offer["text"])["params"] == {"what": "Compra", "items": "leche, pan"}
    assert events[-1] == {"type": "done", "text": "Mira esto."}


@pytest.mark.anyio
async def test_the_model_is_told_what_day_it_is(tmp_path):
    provider = Scripted("ok")
    [e async for e in run_turn(general(), settings(tmp_path), provider, [], "hi")]
    assert f"Today is {date.today().strftime('%A')}, {date.today().isoformat()}." in provider.calls[0][0]["content"]
