"""Which apps each agent reaches and what it may do there (apps/reach.py), and Medra opened from inside an app
(apps/context.py): an ordinary conversation with the app in context, marked with it and taken up again."""

import json

import pytest
from fastapi.testclient import TestClient

from medra.apps.book import AppBook
from medra.apps.context import app_context, marked, with_app
from medra.apps.reach import AppAction, app_permission
from medra.harness.agents import AgentBook
from medra.harness.loop import run_turn
from medra.harness.manifest import AgentManifest, AppCaller, Autonomy, Grant, Permission
from medra.maker.agent import delegate_tools
from medra.providers.base import ToolCall
from medra.server import create_app
from medra.settings import Settings
from medra.tools.app_data import app_data_tools
from medra.tools.registry import decide_entry
from tests.test_loop import Scripted
from tests.test_runs import until

ALLOW, ASK, DENY = Permission.ALLOW, Permission.ASK, Permission.DENY


def settings(tmp_path, **kw) -> Settings:
    return Settings(
        apps_dir=tmp_path / "apps",
        notes_dir=tmp_path / "notes",
        agents_dir=tmp_path / "agents",
        conversations_dir=tmp_path / "conversations",
        check_enabled=False,
        run_ping_seconds=0.2,
        **kw,
    )


def agent(apps: list[str] | None = None, tools: list[str] | None = None) -> AgentManifest:
    """An agent with app_data and change_app, reaching [apps] (None is all), asking before writes as a hire does."""
    return AgentManifest(id="a", name="A", icon="sparkle", description="d", tools=["app_data", "change_app"] if tools is None else tools, apps=apps, autonomy=Autonomy(write=Permission.ASK))


def two_apps(tmp_path, **kw) -> AppBook:
    """`run`, whose changes the person allowed, and `read`, which follows the default (ask)."""
    b = AppBook(settings(tmp_path, **kw))
    b.create("counter", {"what": "Run"})
    b.create("counter", {"what": "Read"})
    b.set_data_changes("run", "allow")
    return b


# Every kind of caller, by what it is: Medra (all apps), a hire with apps chosen, a hire with none, an agent without the
# tools, the app's own part and another app's part.
CALLERS = {
    "all": lambda b: agent(None),
    "chosen": lambda b: agent(["run"]),
    "none": lambda b: agent([]),
    "no_tools": lambda b: agent(None, tools=[]),
    "itself": lambda b: b.caller("run"),
    "other_app": lambda b: AppCaller(id="walk", tools=["app_data", "app:run", "app:read"]),
}

# caller × app × action → the permission the call gets. read and add are app_data; rebuild is change_app.
TABLE = [
    ("all", "run", "read", ALLOW), ("all", "run", "add", ALLOW), ("all", "run", "rebuild", ASK),
    ("all", "read", "read", ALLOW), ("all", "read", "add", ASK), ("all", "read", "rebuild", ASK),
    ("chosen", "run", "read", ALLOW), ("chosen", "run", "add", ALLOW), ("chosen", "run", "rebuild", ASK),
    ("chosen", "read", "read", DENY), ("chosen", "read", "add", DENY), ("chosen", "read", "rebuild", DENY),
    ("none", "run", "read", DENY), ("none", "run", "add", DENY), ("none", "run", "rebuild", DENY),
    ("none", "read", "read", DENY), ("none", "read", "add", DENY), ("none", "read", "rebuild", DENY),
    ("no_tools", "run", "read", DENY), ("no_tools", "run", "add", DENY), ("no_tools", "run", "rebuild", DENY),
    ("no_tools", "read", "read", DENY), ("no_tools", "read", "add", DENY), ("no_tools", "read", "rebuild", DENY),
    ("itself", "run", "read", ALLOW), ("itself", "run", "add", ALLOW), ("itself", "run", "rebuild", DENY),
    ("itself", "read", "read", DENY), ("itself", "read", "add", DENY), ("itself", "read", "rebuild", DENY),
    ("other_app", "run", "read", DENY), ("other_app", "run", "add", DENY), ("other_app", "run", "rebuild", DENY),
    ("other_app", "read", "read", DENY), ("other_app", "read", "add", DENY), ("other_app", "read", "rebuild", DENY),
]


def test_the_table_has_every_kind_of_caller_app_and_action():
    assert {(c, a, x) for c, a, x, _ in TABLE} == {(c, a, x) for c in CALLERS for a in ("run", "read") for x in ("read", "add", "rebuild")}


@pytest.mark.parametrize(("caller", "app", "action", "expected"), TABLE)
def test_one_rule_decides_every_caller_on_every_app_for_every_action(tmp_path, caller, app, action, expected):
    b = two_apps(tmp_path)
    s = b.settings
    entries = {e.tool.name: e for e in [*app_data_tools(b), *delegate_tools(s, b, lambda *_: Scripted(), None, set())]}
    if action == "rebuild":
        entry, args = entries["change_app"], {"app": app, "request": "más grande"}
    else:
        entry, args = entries["app_data"], {"app": app, "action": action, "values": {"value": 1}}
    assert decide_entry(CALLERS[caller](b), entry, args) is expected
    assert decide_entry(CALLERS[caller](b), entry, json.dumps(args)) is expected  # as the model sends it


def test_the_rule_itself_reads_free_and_changes_as_the_app_says():
    reached = agent(None)
    assert app_permission(reached, "x", AppAction.READ, ASK) is ALLOW
    assert app_permission(reached, "x", AppAction.CHANGE, ASK) is ASK
    assert app_permission(reached, "x", AppAction.CHANGE, ALLOW) is ALLOW
    assert app_permission(reached, "x", AppAction.REBUILD, ALLOW) is None  # the agent's own grants decide
    assert app_permission(agent(["y"]), "x", AppAction.READ, ALLOW) is DENY


def test_an_agents_own_grant_cannot_reach_an_app_it_does_not_reach(tmp_path):
    b = two_apps(tmp_path)
    granted = agent(["run"]).model_copy(update={"grants": [Grant(tool="app:read", permission=ALLOW), Grant(tool="app_data", permission=ALLOW)]})
    assert decide_entry(granted, app_data_tools(b)[0], {"app": "read", "action": "read"}) is DENY


def test_the_default_for_changes_is_a_setting_and_never_is_read_as_ask(tmp_path):
    b = two_apps(tmp_path, app_data_changes="allow")
    assert b.get("read")["data_changes"] == "allow"
    assert decide_entry(agent(None), app_data_tools(b)[0], {"app": "read", "action": "add"}) is ALLOW
    # A file from before access was set per agent: never, and its own agent's switch.
    file = b._file("read")
    kept = json.loads(file.read_text())
    file.write_text(json.dumps({**kept, "agents": "deny", "agent": True}))
    assert b.data_changes("read") is ASK and b.get("read")["data_changes"] == "ask"


def test_the_answer_for_changes_is_set_from_the_phone_and_read_back(tmp_path):
    s = settings(tmp_path)
    AppBook(s).create("counter", {"what": "Run"})
    with TestClient(create_app(s, provider_of=lambda *_: Scripted())) as client:
        got = client.get("/apps/run").json()
        assert got["data_changes"] == "ask" and got["conversation"] is None and "agent" not in got
        assert client.post("/apps/run/access", json={"permission": "allow"}).json()["data_changes"] == "allow"
        assert client.post("/apps/run/access", json={"permission": None}).json()["data_changes"] == "ask"
        assert client.post("/apps/run/access", json={"permission": "deny"}).status_code == 422
        assert client.post("/apps/nope/access", json={"permission": "allow"}).status_code == 404
        assert client.post("/apps/run/agent", json={"message": "hola"}).status_code in (404, 405)  # no agent of its own


@pytest.mark.anyio
async def test_a_turn_by_an_agent_that_does_not_reach_the_app_is_refused(tmp_path):
    b = two_apps(tmp_path)
    tools = {e.tool.name: e for e in app_data_tools(b)}
    provider = Scripted(ToolCall("1", "app_data", json.dumps({"app": "run", "action": "add", "values": {"value": 1}})), "No llego a esa app.")
    events = [e async for e in run_turn(agent([]), settings(tmp_path), provider, [], "apunta", None, None, False, tools)]
    assert events[-1].text == "No llego a esa app." and b.records("run") == []


# --- which apps each agent reaches, kept per agent ---------------------------------------------------------------


def test_medra_reaches_every_app_and_a_hire_the_ones_chosen_when_it_was_hired(tmp_path):
    s = settings(tmp_path)
    book = AgentBook(s)
    assert book.get("general").apps is None
    assert book.hire("planner").apps == []  # hired_agent_apps: none were chosen
    book.release("planner")
    assert book.hire("planner", apps=["run"]).apps == ["run"]
    assert book.set_apps("general", ["run", "run"]).apps == ["run"]
    assert book.get("general").apps == ["run"]
    assert book.set_apps("general", None).apps is None
    book.release("planner")
    assert not (s.agents_dir / "apps" / "planner.json").exists()
    assert AgentBook(settings(tmp_path / "fresh", core_agent_apps="none", hired_agent_apps="all")).get("general").apps == []


def test_the_phone_sets_an_agents_apps_and_sees_what_the_server_keeps(tmp_path):
    s = settings(tmp_path)
    AppBook(s).create("counter", {"what": "Run"})
    with TestClient(create_app(s, provider_of=lambda *_: Scripted())) as client:
        rows = {r["id"]: r for r in client.get("/agents").json()}
        assert rows["general"]["apps"] is None
        assert client.post("/agents/general/apps", json={"apps": ["run"]}).json() == {"id": "general", "apps": ["run"]}
        assert {r["id"]: r for r in client.get("/agents").json()}["general"]["apps"] == ["run"]
        assert client.post("/agents/general/apps", json={"apps": ["nope"]}).status_code == 404
        assert client.post("/agents/general/apps", json={"apps": None}).json()["apps"] is None
        assert client.post("/agents/study/apps", json={"apps": []}).status_code in (404, 409)  # not hired
        assert client.post("/agents/hire", json={"template": "study", "apps": ["run"]}).status_code == 200
        assert {r["id"]: r for r in client.get("/agents").json()}["study"]["apps"] == ["run"]


# --- Medra opened from inside an app -----------------------------------------------------------------------------


def test_the_context_says_the_app_its_figures_and_what_the_agent_can_do_there(tmp_path):
    b = AppBook(settings(tmp_path))
    b.create("hydration", {"what": "Agua"}, lang="es")
    b.append("agua", {"value": 250})
    told = app_context(agent(None), b, "agua")
    assert "Agua" in told and "id agua" in told and '"summary"' in told and "app_data" in told and "change_app" in told
    assert "app_data" not in app_context(agent(None, tools=["change_app"]), b, "agua")
    out = app_context(agent(["other"]), b, "agua")
    assert "cannot reach" in out and '"summary"' not in out
    assert with_app(agent(None), b, "gone").instructions == agent(None).instructions
    assert with_app(agent(None), b, None) == agent(None)


def test_medra_from_inside_an_app_is_an_ordinary_conversation_marked_with_the_app(tmp_path):
    s = settings(tmp_path)
    b = AppBook(s)
    b.create("tracker", {"what": "Correr", "unit": "km"}, lang="es")
    b.set_data_changes("correr", "allow")
    provider = Scripted(ToolCall("1", "app_data", json.dumps({"app": "correr", "action": "add", "values": {"value": 5}})), "Hecho: 5 km hoy.", "Llevas 5 km.")
    with TestClient(create_app(s, provider_of=lambda *_: provider)) as client:
        started = client.post("/runs", json={"message": "apunta que hoy corrí 5 km", "app": "correr", "locale": "es-ES"}).json()
        conversation = started["conversation"]
        assert started["app"] == "correr"
        events = until(client, conversation, "done")
        assert events[-1]["text"] == "Hecho: 5 km hoy."
        assert [r["value"] for r in AppBook(s).records("correr")] == [5]
        system = provider.calls[0][0]["content"]
        assert "Correr" in system and "id correr" in system and "change_app" in system
        assert client.get("/apps/correr").json()["conversation"] == conversation  # taken up again when the app opens
        assert marked(s.conversations_dir, conversation) == "correr"
        assert {r["id"]: r for r in client.get("/conversations").json()["conversations"]}[conversation]["app"] == "correr"
        # Taken up again without naming the app (from Conversaciones), it still has the app in context.
        again = client.post("/runs", json={"message": "¿cómo voy?", "conversation": conversation}).json()
        assert again["app"] == "correr"
        until(client, conversation, "done")
        assert "id correr" in provider.calls[-1][0]["content"]
        assert client.post("/runs", json={"message": "hola", "app": "nope"}).status_code == 404


def test_from_inside_an_app_changes_ask_unless_the_person_allowed_them(tmp_path):
    s = settings(tmp_path)
    AppBook(s).create("tracker", {"what": "Correr", "unit": "km"}, lang="es")
    provider = Scripted(ToolCall("1", "app_data", json.dumps({"app": "correr", "action": "add", "values": {"value": 5}})), "Vale.")
    with TestClient(create_app(s, provider_of=lambda *_: provider)) as client:
        started = client.post("/runs", json={"message": "apunta 5 km", "app": "correr"}).json()
        events = until(client, started["conversation"], "ask")
        assert any(e["type"] == "ask" for e in events) and AppBook(s).records("correr") == []
        client.post(f"/conversations/{started['conversation']}/stop")
