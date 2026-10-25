"""The card a conversation shows for what a tool did: one function maps every tool that changes something to its card."""

import json
from datetime import date

import pytest

from medra.apps.book import AppBook
from medra.harness.cards import CARDS, card_of
from medra.harness.loop import run_turn
from medra.harness.manifest import AgentManifest, Effect, Grant, Permission, effect_of
from medra.providers.base import ToolCall
from medra.settings import Settings
from medra.tools.catalogue import build_tools
from medra.tools.web import web_tools

from tests.test_loop import Scripted
from tests.test_web import FakeProvider


def everything(tmp_path):
    cfg = Settings(apps_dir=tmp_path / "apps", notes_dir=tmp_path / "notes", agents_dir=tmp_path / "agents")
    book = AppBook(cfg, today=date(2026, 10, 18))
    tools = build_tools(cfg, book)
    search = FakeProvider(text=[{"title": "Vigo weather", "href": "https://example.org/vigo", "body": "Rain"}, {"title": "Ad", "href": "https://www.bing.com/aclick?x"}])
    tools.update({e.tool.name: e for e in web_tools(cfg, search)})
    return cfg, book, tools


def water_with_a_glass(book):
    water(book)
    book.append("agua", {"value": 250})


def water(book):
    book.create("hydration", {"what": "Agua"}, lang="es")


def shopping(book):
    book.settings.notes_dir.mkdir(parents=True, exist_ok=True)
    (book.settings.notes_dir / "Compra.md").write_text("# Compra\n- Pan\n- Leche\n")


def water_renamed(book):
    water(book)
    book.change("agua", name="Mi agua")


# Every tool that changes something, and a search: what a call does and the card it leaves. A tool that writes and is
# missing here fails the first test, so a new one gets its card.
CASES = [
    ("notes_add", None, {"name": "Compra", "text": "Leche"}, {"type": "card", "kind": "note", "name": "Compra", "line": "Leche", "made": True, "added": "Leche", "at": 0}),
    ("notes_invalidate", shopping, {"name": "Compra", "line": "pan"}, {"type": "card", "kind": "note", "name": "Compra", "line": "Compra", "made": False, "invalidated": "Pan", "at": 1}),
    ("app_make", None, {"template": "tracker", "params": {"what": "Peso", "unit": "kg"}, "language": "es"}, {"type": "app", "action": "made", "id": "peso"}),
    ("app_update", water, {"app": "Agua", "params": {"goal": 10}}, {"type": "app", "action": "changed", "id": "agua"}),
    ("app_data", water, {"app": "Agua", "action": "add", "values": {"value": 250}}, {"type": "app", "action": "logged", "id": "agua"}),
    ("app_data", water_with_a_glass, {"app": "Agua", "action": "undo"}, {"type": "app", "action": "logged", "id": "agua"}),
    ("app_data", water, {"app": "Agua", "action": "params", "params": {"goal": 9}}, {"type": "app", "action": "changed", "id": "agua"}),
    ("app_data", water, {"app": "Agua", "action": "reminder", "reminder": {"on": True, "every": 2, "start": "09:00", "end": "13:00"}}, {"type": "card", "kind": "reminder", "on": True, "times": ["09:00", "11:00", "13:00"]}),
    ("app_data", water, {"app": "Agua", "action": "read"}, None),
    ("app_rollback", water_renamed, {"app": "Mi agua", "version": 1}, {"type": "app", "action": "changed", "id": "agua"}),
    ("app_copy", water, {"app": "Agua"}, {"type": "app", "action": "made", "id": "agua-copia"}),
    # Run alone, with no agent behind the call, a notification is held, and its card says so.
    ("notify", None, {"title": "Pan", "line": "Se acabó"}, {"type": "card", "kind": "notification", "title": "Pan", "line": "Se acabó", "sent": False, "reason": "no_agent"}),
    ("routine_prepare", None, {"key": "speech", "text": "Buenos días"}, None),
    ("routine_notes", None, {"notes": "Duerme tarde los domingos"}, None),
    ("web_search", None, {"query": "tiempo en Vigo"}, {"type": "card", "kind": "search", "query": "tiempo en Vigo", "sources": [{"title": "Vigo weather", "url": "https://example.org/vigo"}]}),
]


def test_every_tool_that_changes_something_has_a_card_and_a_case(tmp_path):
    _, _, tools = everything(tmp_path)
    writes = {name for name, entry in tools.items() if effect_of(entry.tool) is Effect.WRITE}
    assert writes, "no tool writes"
    assert writes <= set(CARDS), f"no card for {writes - set(CARDS)}"
    assert writes | {"web_search"} <= {name for name, *_ in CASES}


@pytest.mark.anyio
@pytest.mark.parametrize("tool, setup, args, card", CASES, ids=[f"{c[0]}-{c[2].get('action', '')}" for c in CASES])
async def test_a_tool_s_result_maps_to_its_card(tmp_path, tool, setup, args, card):
    _, book, tools = everything(tmp_path)
    if setup:
        setup(book)
    result = await tools[tool].run(args)
    shown = card_of(tool, args, result)
    if card is None:
        assert shown is None
        return
    assert shown is not None, str(result)
    assert {k: shown.get(k) for k in card} == card
    if card["type"] == "app" or card.get("kind") == "reminder":
        app = shown if card["type"] == "app" else shown["app"]
        assert app["name"] and app["icon"] and app["template_name"]


@pytest.mark.anyio
async def test_a_changed_note_shows_its_first_line_as_it_is_on_disk(tmp_path):
    cfg, _, tools = everything(tmp_path)
    cfg.notes_dir.mkdir(parents=True)
    (cfg.notes_dir / "Compra.md").write_text("# Compra\n\n- Pan\n")
    args = {"name": "Compra", "text": "- Leche"}
    shown = card_of("notes_add", args, await tools["notes_add"].run(args))
    assert shown == {"type": "card", "kind": "note", "name": "Compra", "line": "Compra", "made": False, "added": "Leche", "at": 3}


@pytest.mark.anyio
async def test_nothing_to_show_is_no_card(tmp_path):
    _, _, tools = everything(tmp_path)
    tools.update({e.tool.name: e for e in web_tools(Settings(), FakeProvider())})
    assert card_of("web_search", {"query": "x"}, await tools["web_search"].run({"query": "x"})) is None
    assert card_of("notes_add", {"name": "../x", "text": "y"}, await tools["notes_add"].run({"name": "../x", "text": "y"})) is None


@pytest.mark.anyio
async def test_a_turn_shows_the_card_right_after_the_tool_ran(tmp_path):
    _, _, tools = everything(tmp_path)
    agent = AgentManifest(id="t", name="T", icon="bot", description="t", tools=["notes_add"], grants=[Grant(tool="notes_add", permission=Permission.ALLOW)])
    provider = Scripted(ToolCall("1", "notes_add", json.dumps({"name": "Compra", "text": "Leche"})), "Apuntado.")
    events = [e async for e in run_turn(agent, Settings(), provider, [], "apunta leche", tools=tools)]
    assert [e.type for e in events if e.type != "delta"] == ["step", "status", "card", "done"]
    assert json.loads(next(e.text for e in events if e.type == "card"))["kind"] == "note"
