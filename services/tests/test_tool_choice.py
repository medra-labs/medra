"""The one rule for a call's permission (manifest.decide_call) over the whole table: the kind of tool, what it says it does,
the person's Always, Ask or Never for it, and the agent. Then the connector page and the question card that set the choice,
the card a connector call leaves in the conversation, adding a connector from the phone, and an agent suggesting one."""

import asyncio
import json
import sys
import time
from pathlib import Path

import pytest
from fastapi.testclient import TestClient
from mcp.types import Tool

from medra.connectors import SUGGEST, Connectors, State
from medra.harness.approvals import ALWAYS, Approvals
from medra.harness.loop import run_turn
from medra.harness.manifest import META_KEY, AgentManifest, Autonomy, Effect, Grant, Permission, decide_call
from medra.providers.base import ToolCall
from medra.server import create_app
from medra.settings import CatalogEntry, Connector, Settings

FAKE = str(Path(__file__).with_name("fake_mcp.py"))
A, Q, D = Permission.ALLOW, Permission.ASK, Permission.DENY


def tool(name: str, effect: Effect, source: str, choice: Permission | None = None) -> Tool:
    meta = {"runs": "backend", "effect": effect.value, "connections": [], "undoable": False, "source": source, "choice": choice.value if choice else None}
    return Tool(name=name, input_schema={"type": "object"}, meta={META_KEY: meta})


# The kinds of tool: one that stands alone, one granted per host, one per app, and a connector's.
KINDS = {
    "builtin": ("notes_add", None, "builtin"),
    "network": ("net_fetch", "network:example.org", "builtin"),
    "app": ("app_data", "app:agua", "builtin"),
    "connector": ("cal__list_events", "mcp:cal", "mcp:cal"),
}


def agent_for(kind: str, who: str) -> AgentManifest:
    name, scope, _ = KINDS[kind]
    has = [scope or name] if kind != "builtin" else [name]
    grants: dict[str, list[Grant]] = {
        "default": [],
        "lacking": [],
        "scope_allow": [Grant(tool=scope or name, permission=A)],
        "scope_deny": [Grant(tool=scope or name, permission=D)],
        "tool_deny": [Grant(tool=name, permission=D)],
        "tool_allow": [Grant(tool=name, permission=A)],
        "strict": [],
    }
    autonomy = Autonomy(read=Q, write=Q, external=Q) if who == "strict" else Autonomy()
    return AgentManifest(id="a", name="a", icon="bot", description="d", tools=[] if who == "lacking" else has, grants=grants[who], autonomy=autonomy)


TABLE = [
    # kind, effect, choice, agent, expected
    ("connector", Effect.READ, None, "default", A),
    ("connector", Effect.WRITE, None, "default", Q),
    ("connector", Effect.READ, Q, "default", Q),  # new to Medra: asks the first time though it only reads
    ("connector", Effect.READ, A, "default", A),
    ("connector", Effect.WRITE, A, "default", A),  # Always on a tool that writes
    ("connector", Effect.WRITE, D, "default", D),
    ("connector", Effect.READ, D, "scope_allow", D),  # Never wins over a grant
    ("connector", Effect.WRITE, A, "scope_deny", D),  # a grant that denies still denies
    ("connector", Effect.WRITE, A, "tool_deny", D),
    ("connector", Effect.READ, Q, "scope_allow", Q),  # Ask comes before a grant for the whole connector
    ("connector", Effect.WRITE, None, "scope_allow", A),
    ("connector", Effect.READ, None, "strict", Q),
    ("connector", Effect.READ, A, "strict", A),
    ("connector", Effect.READ, A, "lacking", D),  # a choice never gives a tool to an agent that lacks it
    ("connector", Effect.READ, None, "lacking", D),
    ("builtin", Effect.READ, None, "default", A),
    ("builtin", Effect.WRITE, None, "default", Q),
    ("builtin", Effect.WRITE, None, "lacking", D),
    ("builtin", Effect.WRITE, None, "tool_allow", A),
    ("builtin", Effect.READ, None, "tool_deny", D),
    ("network", Effect.EXTERNAL, None, "default", Q),
    ("network", Effect.EXTERNAL, None, "scope_allow", A),
    ("network", Effect.EXTERNAL, None, "lacking", D),
    ("app", Effect.WRITE, None, "scope_deny", D),
    ("app", Effect.WRITE, None, "scope_allow", A),
    ("app", Effect.READ, None, "strict", Q),
]


@pytest.mark.parametrize(("kind", "effect", "choice", "who", "expected"), TABLE)
def test_decide_call_over_every_kind_of_tool_choice_and_agent(kind, effect, choice, who, expected):
    name, scope, source = KINDS[kind]
    assert decide_call(agent_for(kind, who), tool(name, effect, source, choice), scope) is expected


def test_the_table_covers_every_kind_every_choice_and_every_agent():
    assert {row[0] for row in TABLE} == set(KINDS)
    assert {row[2] for row in TABLE if row[0] == "connector"} == {None, A, Q, D}
    assert {row[3] for row in TABLE} == {"default", "lacking", "scope_allow", "scope_deny", "tool_deny", "tool_allow", "strict"}


class Scripted:
    def __init__(self, *answers):
        self.answers = list(answers)
        self.calls: list[list[dict]] = []

    async def stream(self, messages, *, model, temperature=None, tools=None):
        self.calls.append(list(messages))
        yield self.answers.pop(0) if self.answers else "ok"


def stdio(name="cal", **kw) -> Connector:
    return Connector(name=name, title="Calendario", kind="google_calendar", transport="stdio", command=sys.executable, args=[FAKE, "stdio"], **kw)


def settings_with(tmp_path, *connectors, **kw) -> Settings:
    return Settings(connectors=list(connectors), connectors_dir=tmp_path / "connectors", connector_retry_seconds=0.2, connector_retry_max_seconds=0.5, **kw)


async def until(check, seconds=20.0):
    end = time.monotonic() + seconds
    while time.monotonic() < end:
        if check():
            return
        await asyncio.sleep(0.05)
    raise AssertionError("it did not happen in time")


def answer_soon(approvals: Approvals, question: str, answer) -> asyncio.Task:
    """The person answers once the question waits (the turn starts waiting only after it showed the card)."""

    async def person():
        while not approvals.answer(question, answer):
            await asyncio.sleep(0.01)

    return asyncio.create_task(person())


def general() -> AgentManifest:
    return AgentManifest(id="general", name="Medra", icon="bot", description="d", tools=[SUGGEST])


@pytest.mark.anyio
async def test_a_new_read_tool_asks_once_and_always_on_the_card_keeps_it_for_every_agent(tmp_path):
    registry: dict = {}
    settings = settings_with(tmp_path, stdio())
    hub = Connectors(settings, registry)
    await hub.start()
    try:
        await until(lambda: hub.live["cal"].state is State.CONNECTED)
        approvals = Approvals()
        calls = [ToolCall(str(i), "cal__list_events", json.dumps({"day": "mon"})) for i in range(2)]
        provider = Scripted(calls[0], calls[1], "Tienes dentista.")
        events = []
        async for e in run_turn(general(), settings, provider, [], "qué tengo el lunes", locale="es-ES", tools=registry, approvals=approvals):
            events.append(e)
            if e.type == "ask":
                answer_soon(approvals, json.loads(e.text)["id"], ALWAYS)
        asks = [json.loads(e.text) for e in events if e.type == "ask"]
        # One question only: Always on it kept the yes for the rest of the turn and from then on.
        assert len(asks) == 1 and asks[0]["always"] == "Siempre"
        assert hub.view("cal")["tools"][0] | {} == {"name": "list_events", "title": "List events", "effect": "read", "choice": "allow", "chosen": True, "new": False, "destructive": False}
        # Each call leaves a card the phone can open: what was asked and what came back.
        cards = [json.loads(e.text) for e in events if e.type == "card"]
        assert cards[0] == {"type": "card", "kind": "connector", "connector": "Calendario", "tool": "List events", "asked": ["Day: mon"], "answer": "mon: Dentist at 10:00", "cut": False, "failed": False}
        # The choice is kept apart from the settings, and read back after a restart.
        again = Connectors(settings, {})
        assert again.chosen("cal", "list_events") is Permission.ALLOW
    finally:
        await hub.stop()


@pytest.mark.anyio
async def test_a_plain_yes_makes_a_new_tool_known_and_never_stops_every_agent(tmp_path):
    registry: dict = {}
    settings = settings_with(tmp_path, stdio())
    hub = Connectors(settings, registry)
    await hub.start()
    try:
        await until(lambda: hub.live["cal"].state is State.CONNECTED)
        approvals = Approvals()
        provider = Scripted(ToolCall("1", "cal__list_events", "{}"), ToolCall("2", "cal__list_events", "{}"), "ok")
        asked = 0
        async for e in run_turn(general(), settings, provider, [], "hoy", tools=registry, approvals=approvals):
            if e.type == "ask":
                asked += 1
                answer_soon(approvals, json.loads(e.text)["id"], True)
        assert asked == 1 and hub.view("cal")["tools"][0]["new"] is False
        hub.choose("cal", "list_events", Permission.DENY)
        provider = Scripted(ToolCall("3", "cal__list_events", "{}"), "ok")
        async for e in run_turn(general(), settings, provider, [], "hoy", tools=registry, approvals=approvals):
            assert e.type != "ask"
        assert provider.calls[1][-1]["content"] == settings.prompts.tool_denied.format(name="cal__list_events")
    finally:
        await hub.stop()


@pytest.mark.anyio
async def test_a_long_answer_is_cut_on_the_card_and_says_so(tmp_path):
    registry: dict = {}
    settings = settings_with(tmp_path, stdio(), connector_card_chars=5)
    hub = Connectors(settings, registry)
    await hub.start()
    try:
        await until(lambda: hub.live["cal"].state is State.CONNECTED)
        told = await registry["cal__list_events"].run({})
        assert told.facts["answer"] == "today" and told.facts["cut"] is True and str(told).startswith("today: Dentist")
    finally:
        await hub.stop()


def test_adding_from_the_phone_by_address_and_from_the_catalog_with_the_command_shown(tmp_path):
    entry = CatalogEntry(id="localcal", title="Calendario local", transport="stdio", command=sys.executable, args=[FAKE, "stdio"], about={"es": "Tu agenda."})
    settings = settings_with(tmp_path, connector_catalog=[entry, CatalogEntry(id="notion", title="Notion", url="https://mcp.notion.com/mcp")], auth_required=False)
    app = create_app(settings=settings, provider_of=lambda s, n: Scripted())
    with TestClient(app) as client:
        catalog = {row["id"]: row for row in client.get("/connectors/catalog").json()}
        assert catalog["localcal"]["command"] == f"{sys.executable} {FAKE} stdio" and catalog["localcal"]["added"] is False
        # A program runs on the server only from the catalog, and only with the command the person was shown.
        assert client.post("/connectors", json={"catalog": "localcal"}).status_code == 409
        assert client.post("/connectors", json={"catalog": "localcal", "command": "rm -rf /"}).status_code == 409
        assert client.post("/connectors", json={"url": "https://x.example/mcp", "command": "evil"}).status_code == 422
        added = client.post("/connectors", json={"catalog": "localcal", "command": catalog["localcal"]["command"]}).json()
        assert added["name"] == "localcal" and added["added"] is True and added["catalog"] == "localcal"
        for _ in range(200):
            row = next(c for c in client.get("/connectors").json() if c["name"] == "localcal")
            if row["state"] == "connected":
                break
            time.sleep(0.05)
        assert row["state"] == "connected" and client.get("/connectors/catalog").json()[0]["added"] is True
        # A remote one by its address, with sign-in.
        remote = client.post("/connectors", json={"url": "https://mcp.example.org/mcp", "title": "Mi servicio"}).json()
        assert remote["title"] == "Mi servicio" and remote["signs_in"] is True and remote["transport"] == "http"
        assert client.post("/connectors", json={"url": "ftp://x"}).status_code == 422
        # Each tool's Always, Ask or Never, read back.
        changed = client.post("/connectors/localcal/tools/create_event", json={"choice": "deny"}).json()
        assert next(t for t in changed["tools"] if t["name"] == "create_event")["choice"] == "deny"
        assert client.post("/connectors/localcal/tools/nope", json={"choice": "deny"}).status_code == 404
        # What was added is kept next to medra.toml's, and comes back after a restart.
        stored = json.loads((tmp_path / "connectors" / "added.json").read_text())
        assert [c["name"] for c in stored] == ["localcal", "mi_servicio"]
    again = Connectors(settings, {})
    assert set(again.live) == {"localcal", "mi_servicio"}
    with TestClient(create_app(settings=settings, provider_of=lambda s, n: Scripted())) as client:
        assert client.delete("/connectors/localcal").json() == {"removed": True}
        assert [c["name"] for c in client.get("/connectors").json()] == ["mi_servicio"]


def test_a_connector_from_medra_toml_cannot_be_removed_from_the_phone(tmp_path):
    settings = settings_with(tmp_path, stdio(), auth_required=False)
    with TestClient(create_app(settings=settings, provider_of=lambda s, n: Scripted())) as client:
        assert client.delete("/connectors/cal").status_code == 409


@pytest.mark.anyio
async def test_an_agent_suggests_a_connector_with_a_card_and_one_light_line(tmp_path):
    settings = settings_with(tmp_path, connector_catalog=[CatalogEntry(id="notion", title="Notion", url="https://mcp.notion.com/mcp", about={"es": "Tus páginas."})])
    registry: dict = {}
    hub = Connectors(settings, registry)
    registry[SUGGEST] = hub.suggest_tool()
    provider = Scripted(ToolCall("1", SUGGEST, json.dumps({"connector": "notion", "why": "Para leer tus apuntes"})), "Puedo hacerlo si conectas Notion.")
    events = [e async for e in run_turn(general(), settings, provider, [], "resume mis apuntes de notion", tools=registry, approvals=Approvals())]
    cards = [json.loads(e.text) for e in events if e.type == "card"]
    assert cards[0]["kind"] == "connector_offer" and cards[0]["entry"]["id"] == "notion" and cards[0]["why"] == "Para leer tus apuntes"
    assert settings.prompts.connector_suggest in provider.calls[0][0]["content"]
    assert provider.calls[1][-1]["content"] == settings.prompts.connector_suggested.format(connector="Notion")
