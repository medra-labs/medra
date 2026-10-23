"""An agent's level in each app (apps/reach.py, kept by apps/access.py), the question that offers to keep a yes for
one app, and Medra opened from inside an app (apps/context.py): an ordinary conversation with the app in context."""

import json

import pytest
from fastapi.testclient import TestClient

from medra.apps.access import AccessBook
from medra.apps.book import AppBook
from medra.apps.context import app_context, marked, with_app
from medra.apps.reach import AppAction, app_permission, raised
from medra.harness.agents import AgentBook
from medra.harness.approvals import ALWAYS
from medra.harness.loop import run_turn
from medra.harness.manifest import AgentManifest, AppAccess, AppCaller, AppLevel, Autonomy, Grant, Permission
from medra.maker.agent import delegate_tools
from medra.providers.base import ToolCall
from medra.server import create_app
from medra.settings import Settings
from medra.tools.app_data import app_data_tools
from medra.tools.registry import decide_entry
from tests.test_loop import Scripted
from tests.test_runs import until

ALLOW, ASK, DENY = Permission.ALLOW, Permission.ASK, Permission.DENY
NONE, READ, CHANGE = AppLevel.NONE, AppLevel.READ, AppLevel.CHANGE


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


def agent(access: AppAccess | None, tools: list[str] | None = None, agent_id: str = "a") -> AgentManifest:
    """An agent with app_data and change_app and the levels in [access], asking before writes as a hire does."""
    return AgentManifest(id=agent_id, name="A", icon="sparkle", description="d", tools=["app_data", "change_app"] if tools is None else tools, access=access, autonomy=Autonomy(write=ASK))


def one_app(tmp_path, **kw) -> AppBook:
    b = AppBook(settings(tmp_path, **kw))
    b.create("counter", {"what": "Run"})
    return b


def levels_of(s: Settings, agent_id: str, level: AppLevel | None) -> AppAccess:
    """The agent's levels as the book keeps them: its default for its kind, or [level] set for `run`."""
    access = AccessBook(s)
    if level is not None:
        access.set_level(agent_id, "run", level)
    return access.of(agent_id)


# Every kind of caller: Medra and a hire (each at its default and at every level the person can set), one of the
# person's agents without the tools, an agent that is not the person's (a sub-agent, no levels), the app's own part and
# another app's part.
CALLERS = {
    "medra": lambda b: agent(levels_of(b.settings, "general", None), agent_id="general"),
    "medra_none": lambda b: agent(levels_of(b.settings, "general", NONE), agent_id="general"),
    "medra_read": lambda b: agent(levels_of(b.settings, "general", READ), agent_id="general"),
    "hire": lambda b: agent(levels_of(b.settings, "planner", None), agent_id="planner"),
    "hire_read": lambda b: agent(levels_of(b.settings, "planner", READ), agent_id="planner"),
    "hire_change": lambda b: agent(levels_of(b.settings, "planner", CHANGE), agent_id="planner"),
    "no_tools": lambda b: agent(AppAccess(others=CHANGE), tools=[]),
    "sub_agent": lambda b: agent(None),
    "itself": lambda b: b.caller("run"),
    # Another app's part: it declares it reads `run` and the person has not answered, allowed it, or said no; or it
    # does not declare it, and a grant left over from an earlier version must not let it in.
    "other_app": lambda b: AppCaller(id="walk", tools=["app_data", "app:run"]),
    "other_app_allowed": lambda b: AppCaller(id="walk", tools=["app_data", "app:run"], grants=[Grant(tool="app:run", permission=ALLOW)]),
    "other_app_denied": lambda b: AppCaller(id="walk", tools=["app_data", "app:run"], grants=[Grant(tool="app:run", permission=DENY)]),
    "other_app_undeclared": lambda b: AppCaller(id="walk", tools=["app_data"], grants=[Grant(tool="app:run", permission=ALLOW)]),
    # Another app's part that declares it writes to `run` (app:run:write): its own grant, apart from reading. A yes to
    # reading never answers for writing, and writing declared does not let it read.
    "other_app_writes": lambda b: AppCaller(id="walk", tools=["app_data", "app:run:write"]),
    "other_app_writes_allowed": lambda b: AppCaller(id="walk", tools=["app_data", "app:run:write"], grants=[Grant(tool="app:run:write", permission=ALLOW)]),
    "other_app_writes_denied": lambda b: AppCaller(id="walk", tools=["app_data", "app:run:write"], grants=[Grant(tool="app:run:write", permission=DENY)]),
    "other_app_reads_allowed_writes_asked": lambda b: AppCaller(id="walk", tools=["app_data", "app:run", "app:run:write"], grants=[Grant(tool="app:run", permission=ALLOW)]),
    "other_app_write_grant_undeclared": lambda b: AppCaller(id="walk", tools=["app_data", "app:run"], grants=[Grant(tool="app:run:write", permission=ALLOW)]),
}

# caller × action → the permission a call on `run` gets. read and add are app_data; rebuild is change_app, which the
# level never decides (its plan card is where the person sees what will be built), so the agent's own grants do.
TABLE = [
    ("medra", "read", ALLOW), ("medra", "add", ALLOW), ("medra", "rebuild", ASK),
    ("medra_none", "read", ASK), ("medra_none", "add", ASK), ("medra_none", "rebuild", ASK),
    ("medra_read", "read", ALLOW), ("medra_read", "add", ASK), ("medra_read", "rebuild", ASK),
    ("hire", "read", ASK), ("hire", "add", ASK), ("hire", "rebuild", ASK),
    ("hire_read", "read", ALLOW), ("hire_read", "add", ASK), ("hire_read", "rebuild", ASK),
    ("hire_change", "read", ALLOW), ("hire_change", "add", ALLOW), ("hire_change", "rebuild", ASK),
    ("no_tools", "read", DENY), ("no_tools", "add", DENY), ("no_tools", "rebuild", DENY),
    ("sub_agent", "read", ASK), ("sub_agent", "add", ASK), ("sub_agent", "rebuild", ASK),
    ("itself", "read", ALLOW), ("itself", "add", ALLOW), ("itself", "rebuild", DENY),
    ("other_app", "read", ASK), ("other_app", "add", DENY), ("other_app", "rebuild", DENY),
    ("other_app_allowed", "read", ALLOW), ("other_app_allowed", "add", DENY), ("other_app_allowed", "rebuild", DENY),
    ("other_app_denied", "read", DENY), ("other_app_denied", "add", DENY), ("other_app_denied", "rebuild", DENY),
    ("other_app_undeclared", "read", DENY), ("other_app_undeclared", "add", DENY), ("other_app_undeclared", "rebuild", DENY),
    ("other_app_writes", "read", DENY), ("other_app_writes", "add", ASK), ("other_app_writes", "rebuild", DENY),
    ("other_app_writes_allowed", "read", DENY), ("other_app_writes_allowed", "add", ALLOW), ("other_app_writes_allowed", "rebuild", DENY),
    ("other_app_writes_denied", "read", DENY), ("other_app_writes_denied", "add", DENY), ("other_app_writes_denied", "rebuild", DENY),
    ("other_app_reads_allowed_writes_asked", "read", ALLOW), ("other_app_reads_allowed_writes_asked", "add", ASK), ("other_app_reads_allowed_writes_asked", "rebuild", DENY),
    ("other_app_write_grant_undeclared", "read", ASK), ("other_app_write_grant_undeclared", "add", DENY), ("other_app_write_grant_undeclared", "rebuild", DENY),
]


def test_the_table_has_every_kind_of_caller_and_action():
    assert {(c, x) for c, x, _ in TABLE} == {(c, x) for c in CALLERS for x in ("read", "add", "rebuild")}


@pytest.mark.parametrize(("caller", "action", "expected"), TABLE)
def test_one_rule_decides_every_caller_at_every_level_for_every_action(tmp_path, caller, action, expected):
    b = one_app(tmp_path)
    s = b.settings
    entries = {e.tool.name: e for e in [*app_data_tools(b), *delegate_tools(s, b, lambda *_: Scripted(), None, set())]}
    if action == "rebuild":
        entry, args = entries["change_app"], {"app": "run", "request": "más grande"}
    else:
        entry, args = entries["app_data"], {"app": "run", "action": action, "values": {"value": 1}}
    who = CALLERS[caller](b)
    assert decide_entry(who, entry, args) is expected
    assert decide_entry(who, entry, json.dumps(args)) is expected  # as the model sends it


def test_the_rule_itself_compares_the_level_with_what_the_action_needs():
    for level, read, change in ((NONE, ASK, ASK), (READ, ALLOW, ASK), (CHANGE, ALLOW, ALLOW)):
        who = agent(AppAccess(levels={"x": level}))
        assert app_permission(who, "x", AppAction.READ) is read
        assert app_permission(who, "x", AppAction.CHANGE) is change
        assert app_permission(who, "x", AppAction.REBUILD) is None  # the agent's own grants decide
    assert app_permission(agent(AppAccess(others=CHANGE)), "y", AppAction.CHANGE) is ALLOW  # an app made later
    assert app_permission(agent(None), "x", AppAction.READ) is None
    assert raised(AppAccess(), "x", AppAction.READ).level("x") is READ
    assert raised(AppAccess(levels={"x": CHANGE}), "x", AppAction.READ).level("x") is CHANGE  # never lowered


def test_an_agents_own_grant_for_the_app_does_not_skip_the_level(tmp_path):
    b = one_app(tmp_path)
    granted = agent(AppAccess(levels={"run": READ})).model_copy(update={"grants": [Grant(tool="app:run", permission=ALLOW), Grant(tool="app_data", permission=ALLOW)]})
    assert decide_entry(granted, app_data_tools(b)[0], {"app": "run", "action": "add", "values": {"value": 1}}) is ASK


# --- the defaults and where the levels are kept ------------------------------------------------------------------


def test_medra_reads_and_changes_every_app_and_a_hire_only_the_ones_given(tmp_path):
    s = settings(tmp_path)
    book = AgentBook(s)
    assert book.get("general").access == AppAccess(others=CHANGE)
    assert book.hire("planner").access == AppAccess(others=NONE)
    book.release("planner")
    assert book.hire("planner", apps={"run": "read"}).access == AppAccess(levels={"run": READ}, others=NONE)
    assert book.set_level("general", "run", "read").access.level("run") is READ
    assert book.get("general").access.level("other") is CHANGE
    book.release("planner")
    assert not (s.agents_dir / "apps" / "planner.json").exists()
    fresh = AgentBook(settings(tmp_path / "fresh", core_agent_apps="read", hired_agent_apps="all"))  # "all" from before reads as change
    assert fresh.get("general").access.others is READ and fresh.settings.hired_agent_apps == "change"
    assert Settings(app_data_changes="ask").core_agent_apps == "change"  # a setting from before is dropped


def test_the_phone_sets_a_level_and_sees_what_the_server_keeps(tmp_path):
    s = settings(tmp_path)
    AppBook(s).create("counter", {"what": "Run"})
    with TestClient(create_app(s, provider_of=lambda *_: Scripted())) as client:
        rows = {r["id"]: r for r in client.get("/agents").json()}
        assert rows["general"]["access"] == {"levels": {}, "others": "change"}
        assert rows["study"]["access"] is None  # not hired
        got = client.post("/agents/general/apps", json={"app": "run", "level": "read"}).json()
        assert got["level"] == "read" and got["access"] == {"levels": {"run": "read"}, "others": "change"}
        assert {r["id"]: r for r in client.get("/agents").json()}["general"]["access"]["levels"] == {"run": "read"}
        assert client.post("/agents/general/apps", json={"app": "nope", "level": "read"}).status_code == 404
        assert client.post("/agents/general/apps", json={"app": "run", "level": "all"}).status_code == 422
        assert client.post("/agents/study/apps", json={"app": "run", "level": "read"}).status_code in (404, 409)  # not hired
        assert client.post("/agents/hire", json={"template": "study", "apps": {"run": "change"}}).status_code == 200
        assert {r["id"]: r for r in client.get("/agents").json()}["study"]["access"] == {"levels": {"run": "change"}, "others": "none"}
        client.post("/agents/study/release")
        assert client.post("/agents/hire", json={"template": "study", "apps": ["run"]}).status_code == 200  # ids start at hired_agent_given_level
        assert {r["id"]: r for r in client.get("/agents").json()}["study"]["access"]["levels"] == {"run": "change"}
        assert client.post("/apps/run/access", json={"permission": "allow"}).status_code in (404, 405)  # the per-app answer is gone
        assert "data_changes" not in client.get("/apps/run").json()


def write_legacy(s: Settings, apps: dict[str, str | None], reach: dict[str, list[str] | None]) -> AppBook:
    """Apps and agents as they were kept before levels: each app's answer for changes, each agent's reach."""
    b = AppBook(s)
    for name, said in apps.items():
        b.create("counter", {"what": name})
        if said is not None:
            file = b._file(name.lower())
            file.write_text(json.dumps({**json.loads(file.read_text()), "agents": said}))
    for agent_id, apps_reached in reach.items():
        file = s.agents_dir / "apps" / f"{agent_id}.json"
        file.parent.mkdir(parents=True, exist_ok=True)
        file.write_text(json.dumps({"apps": apps_reached}))
    return b


def test_reach_and_the_apps_answers_from_before_become_levels_once(tmp_path):
    s = settings(tmp_path)
    b = write_legacy(s, {"Run": "allow", "Read": "ask", "Never": "deny", "Quiet": None}, {"planner": None, "study": ["run", "read"]})
    for hire in ("planner", "study"):
        AgentBook(s).hire(hire)  # writes the hire's file; its reach from before is put back below
    write_legacy(s, {}, {"planner": None, "study": ["run", "read"]})
    access = AccessBook(s)
    assert access.migrate(["general", "planner", "study"], b)
    medra, planner, study = (access.of(a) for a in ("general", "planner", "study"))
    # Medra reached every app: "go ahead" is change, ask and never are read, and where the person said nothing it takes
    # the new default (read and change).
    assert [medra.level(a) for a in ("run", "read", "never", "quiet", "later")] == [CHANGE, READ, READ, CHANGE, CHANGE]
    # A hire that reached all of them could read each and change where the app said so; it reads apps made later.
    assert [planner.level(a) for a in ("run", "read", "never", "quiet", "later")] == [CHANGE, READ, READ, READ, READ]
    # A hire that reached only some keeps not seeing the others.
    assert [study.level(a) for a in ("run", "read", "never", "quiet", "later")] == [CHANGE, READ, NONE, NONE, NONE]
    assert b.legacy_changes() == {} and not access.migrate(["general", "planner", "study"], b)  # once


def test_with_nothing_from_before_nothing_is_written(tmp_path):
    s = settings(tmp_path)
    b = write_legacy(s, {"Run": None}, {})
    assert not AccessBook(s).migrate(["general"], b)
    assert not (s.agents_dir / "apps").exists()


def test_the_server_moves_access_from_before_when_it_starts(tmp_path):
    s = settings(tmp_path)
    write_legacy(s, {"Run": "ask"}, {})
    with TestClient(create_app(s, provider_of=lambda *_: Scripted())) as client:
        assert {r["id"]: r for r in client.get("/agents").json()}["general"]["access"]["levels"] == {"run": "read"}


# --- the question, and a yes kept for one app -------------------------------------------------------------------


class Answering:
    """Approvals that answer every question at once with [answer], and keep the questions."""

    def __init__(self, answer):
        self.answer, self.asked = answer, []

    def new_id(self):
        return f"ask_{len(self.asked)}"

    async def wait_answer(self, question_id, seconds):
        return self.answer


@pytest.mark.anyio
@pytest.mark.parametrize(("answer", "logged", "level"), [(True, 2, READ), (ALWAYS, 2, CHANGE), (False, 0, READ)])
async def test_a_change_without_the_level_asks_and_always_keeps_the_yes_for_that_app(tmp_path, answer, logged, level):
    b = AppBook(settings(tmp_path))
    b.create("hydration", {"what": "Agua"}, lang="es")
    s = b.settings
    AccessBook(s).set_level("general", "agua", READ)
    who = agent(AccessBook(s).of("general"), agent_id="general").model_copy(update={"name": "Medra"})
    add = ToolCall("1", "app_data", json.dumps({"app": "agua", "action": "add", "values": {"value": 250}}))
    again = ToolCall("2", "app_data", json.dumps({"app": "agua", "action": "add", "values": {"value": 250}}))
    provider = Scripted(add, again, "Hecho.")
    approvals = Answering(answer)
    events = [e async for e in run_turn(who, s, provider, [], "apunta 250 ml", None, "es-ES", {e.tool.name: e for e in app_data_tools(b)}, approvals)]
    asks = [json.loads(e.text) for e in events if e.type == "ask"]
    # The card says what will happen in the person's words, never the call's arguments, and offers to keep the yes.
    assert asks[0]["title"] == "Medra quiere apuntar 250 ml en Agua" and asks[0]["detail"] == "" and asks[0]["always"] == "Siempre en Agua"
    # A yes kept for Agua is the level there from then on: the second call in the same turn does not ask.
    assert len(asks) == (1 if answer == ALWAYS else 2)
    assert len(b.records("agua")) == logged
    assert AccessBook(s).of("general").level("agua") is level
    answered = [json.loads(e.text) for e in events if e.type == "answered"]
    assert answered[0].get("always", False) is (answer == ALWAYS)


@pytest.mark.anyio
async def test_a_read_without_any_level_asks_and_always_gives_read_only(tmp_path):
    b = one_app(tmp_path)
    s = b.settings
    who = agent(AccessBook(s).of("planner"), agent_id="planner")
    provider = Scripted(ToolCall("1", "app_data", json.dumps({"app": "run", "action": "read"})), "Vale.")
    events = [e async for e in run_turn(who, s, provider, [], "mira", None, "en", {e.tool.name: e for e in app_data_tools(b)}, Answering(ALWAYS))]
    ask = next(json.loads(e.text) for e in events if e.type == "ask")
    assert ask["title"] == "A wants to look at Run" and ask["always"] == "Always in Run"
    assert AccessBook(s).of("planner").level("run") is READ


def test_the_phone_answers_always_through_approve(tmp_path):
    s = settings(tmp_path)
    AppBook(s).create("tracker", {"what": "Correr", "unit": "km"}, lang="es")
    AccessBook(s).set_level("general", "correr", READ)
    provider = Scripted(ToolCall("1", "app_data", json.dumps({"app": "correr", "action": "add", "values": {"value": 5}})), "Vale.")
    with TestClient(create_app(s, provider_of=lambda *_: provider)) as client:
        started = client.post("/runs", json={"message": "apunta 5 km", "app": "correr", "locale": "es-ES"}).json()
        events = until(client, started["conversation"], "ask")
        ask = json.loads(next(e for e in events if e["type"] == "ask")["text"])
        assert ask["title"] == "Medra quiere apuntar 5 km en Correr" and ask["always"] == "Siempre en Correr"
        assert client.post("/approve", json={"id": ask["id"], "allow": True, "always": True}).json() == {"accepted": True}
        until(client, started["conversation"], "done")
    assert [r["value"] for r in AppBook(s).records("correr")] == [5]
    assert AccessBook(s).of("general").level("correr") is CHANGE


# --- Medra opened from inside an app -----------------------------------------------------------------------------


def test_the_context_says_the_app_its_figures_and_what_the_agent_can_do_there(tmp_path):
    b = AppBook(settings(tmp_path))
    b.create("hydration", {"what": "Agua"}, lang="es")
    b.append("agua", {"value": 250})
    full = agent(AppAccess(others=CHANGE))
    told = app_context(full, b, "agua")
    assert "Agua" in told and "id agua" in told and '"summary"' in told and "change its settings" in told and "at once with app_data" in told and "change_app" in told
    assert "app_data" not in app_context(agent(AppAccess(others=CHANGE), tools=["change_app"]), b, "agua")
    reading = app_context(agent(AppAccess(others=READ)), b, "agua")
    assert '"summary"' in reading and "asks the person first" in reading
    out = app_context(agent(AppAccess(others=NONE)), b, "agua")
    assert "no access" in out and '"summary"' not in out
    assert with_app(full, b, "gone").instructions == full.instructions
    assert with_app(full, b, None) == full


def test_medra_from_inside_an_app_is_an_ordinary_conversation_marked_with_the_app(tmp_path):
    s = settings(tmp_path)
    b = AppBook(s)
    b.create("tracker", {"what": "Correr", "unit": "km"}, lang="es")
    provider = Scripted(ToolCall("1", "app_data", json.dumps({"app": "correr", "action": "add", "values": {"value": 5}})), "Hecho: 5 km hoy.", "Llevas 5 km.")
    with TestClient(create_app(s, provider_of=lambda *_: provider)) as client:
        started = client.post("/runs", json={"message": "apunta que hoy corrí 5 km", "app": "correr", "locale": "es-ES"}).json()
        conversation = started["conversation"]
        assert started["app"] == "correr"
        events = until(client, conversation, "done")
        assert events[-1]["text"] == "Hecho: 5 km hoy."
        assert not any(e["type"] == "ask" for e in events)  # Medra reads and changes every app by default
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
        assert client.post("/apps/correr/agent", json={"message": "hola"}).status_code in (404, 405)  # no agent of its own
