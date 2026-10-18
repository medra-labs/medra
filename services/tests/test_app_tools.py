import asyncio
import json
from datetime import date

import pytest
from fastapi.testclient import TestClient

from medra.apps.book import AppBook
from medra.harness.approvals import Approvals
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


def general() -> AgentManifest:
    return load_agents()["general"]


def call(name, **args) -> ToolCall:
    return ToolCall("1", name, json.dumps(args))


def lines(response) -> list[dict]:
    return [json.loads(line[6:]) for line in response.text.splitlines() if line.startswith("data: ")]


def test_the_general_agent_has_both_tools_and_only_the_make_asks(tmp_path):
    _, _, tools = tools_for(tmp_path)
    agent = general()
    assert {"app_offer", "app_make"} <= set(agent.tools)
    assert decide(agent, tools["app_offer"].tool) is Permission.ALLOW  # it reads and creates nothing
    assert decide(agent, tools["app_make"].tool) is Permission.ASK  # it writes, so it asks like other writes
    assert "app_make" in agent.instructions and "app_offer" in agent.instructions


def test_the_tools_tell_the_model_which_templates_there_are(tmp_path):
    _, _, tools = tools_for(tmp_path)
    for tool in tools.values():
        for name in ("tracker", "checklist", "counter", "countdown"):
            assert name in tool.tool.description


@pytest.mark.anyio
async def test_an_offer_creates_nothing_and_comes_as_one_event_just_before_done(tmp_path):
    cfg, book, tools = tools_for(tmp_path)
    provider = Scripted(call("app_offer", template="tracker", params={"what": "Agua", "unit": "L", "goal": 2}, why="Te he oído contar el agua tres veces.", language="es"), "Si quieres, te llevo la cuenta.")
    events = [e async for e in run_turn(general(), cfg, provider, [], "hoy he bebido 1 litro", tools=tools)]
    assert [e.type for e in events if e.type != "delta"] == ["retry", "status", "offer", "done"]
    card = json.loads(next(e for e in events if e.type == "offer").text)
    assert card == {
        "type": "offer",
        "id": "offer-tracker-agua",
        "kind": "app",
        "title": "Tracker: Agua",
        "name": "Agua",
        "reads": ["Its own note"],
        "keeps": ["Stays here"],
        "unlocks": ["Today against your goal", "The last seven days as bars", "Your average"],
        "template": "tracker",
        "params": {"what": "Agua", "unit": "L", "goal": 2, "mode": "total"},
        "why": "Te he oído contar el agua tres veces.",
        "language": "es",
    }
    assert book.listing() == [] and not (tmp_path / "notes").exists()
    told = provider.calls[1][-1]["content"]
    assert "Do not offer it again" in told
    assert events[-1].text == "Si quieres, te llevo la cuenta."


@pytest.mark.anyio
async def test_the_same_offer_twice_in_a_turn_is_shown_once(tmp_path):
    cfg, _, tools = tools_for(tmp_path)
    again = call("app_offer", template="tracker", params={"what": "Agua"}, why="x")
    provider = Scripted(again, again, "ok")
    events = [e async for e in run_turn(general(), cfg, provider, [], "hi", tools=tools)]
    assert [e.type for e in events].count("offer") == 1


@pytest.mark.anyio
async def test_a_declined_offer_and_an_app_that_exists_are_not_offered_again(tmp_path):
    cfg, book, tools = tools_for(tmp_path)
    book.decline("tracker", {"what": "Agua"})
    book.create("counter", {"what": "Leer"})
    for args, saying in (
        (dict(template="tracker", params={"what": "agua"}, why="x"), "already said no"),
        (dict(template="counter", params={"what": "leer"}, why="x"), "already has an app"),
    ):
        provider = Scripted(call("app_offer", **args), "ok")
        events = [e async for e in run_turn(general(), cfg, provider, [], "hi", tools=tools)]
        assert "offer" not in [e.type for e in events]
        assert saying in provider.calls[1][-1]["content"]


@pytest.mark.anyio
async def test_an_offer_for_a_template_that_does_not_exist_or_bad_params_says_so_to_the_model(tmp_path):
    cfg, _, tools = tools_for(tmp_path)
    for args, saying in ((dict(template="game", why="x"), "no template called game"), (dict(template="tracker", params={"goal": "lots"}, why="x"), "must be a number")):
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
    assert ask["title"] == "Making an app" and "template: tracker" in ask["detail"]
    assert [r["id"] for r in book.listing()] == ["agua"]
    assert book.get("agua")["params"]["goal"] == 2 and book.listing()[0]["note"] == "App - Agua"
    assert "Made the app Agua" in provider.calls[1][-1]["content"]
    assert "offer" not in [e.type for e in events]


@pytest.mark.anyio
async def test_a_no_means_no_app(tmp_path):
    book, _, provider, _ = await make_with_answer(tmp_path, False, template="tracker", params={"what": "Agua"})
    assert book.listing() == [] and "did not run" in provider.calls[1][-1]["content"]


@pytest.mark.anyio
async def test_making_an_app_that_exists_or_with_bad_params_makes_nothing_and_says_why(tmp_path):
    cfg, book, tools = tools_for(tmp_path)
    book.create("tracker", {"what": "Agua"})
    make = tools["app_make"]
    assert "already has an app" in await make.run({"template": "tracker", "params": {"what": "agua"}})
    assert "no template called x" in await make.run({"template": "x"})
    assert "Nothing was made" in await make.run({"template": "tracker", "params": {"mode": "never"}})
    assert len(book.listing()) == 1


@pytest.mark.anyio
async def test_a_widget_is_made_only_when_asked(tmp_path):
    _, book, tools = tools_for(tmp_path)
    await tools["app_make"].run({"template": "counter", "params": {"what": "Leer"}})
    await tools["app_make"].run({"template": "counter", "params": {"what": "Correr"}, "widget": True})
    assert {r["id"]: r["widget"] for r in book.listing()} == {"leer": False, "correr": True}


def test_the_offer_event_travels_in_the_stream_in_the_same_shape_as_a_question(tmp_path):
    cfg = settings(tmp_path)
    provider = Scripted(call("app_offer", template="checklist", params={"what": "Compra", "items": "leche, pan"}, why="Apuntas la compra a menudo."), "Mira esto.")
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
