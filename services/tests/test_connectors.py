"""Connectors (MCP) against a fake calendar server run as a process, over stdio and over Streamable HTTP."""

import asyncio
import json
import socket
import subprocess
import sys
import time
from pathlib import Path

import pytest
from fastapi.testclient import TestClient
from mcp.types import Tool, ToolAnnotations

from medra.connectors import Connectors, State, effect_for, in_words, tool_name
from medra.harness.approvals import Approvals
from medra.harness.loop import run_turn
from medra.harness.manifest import AgentManifest, Effect, Grant, Permission, decide_call, tool_meta
from medra.providers.base import ToolCall
from medra.server import create_app
from medra.settings import Connector, Settings
from medra.tools.registry import available_to, scope_of, with_bundles

FAKE = str(Path(__file__).with_name("fake_mcp.py"))


class Scripted:
    def __init__(self, *answers):
        self.answers = list(answers)
        self.calls: list[list[dict]] = []

    async def stream(self, messages, *, model, temperature=None, tools=None):
        self.calls.append(list(messages))
        answer = self.answers.pop(0)
        if isinstance(answer, ToolCall):
            yield answer
            return
        yield answer


def stdio(name="cal", **kw) -> Connector:
    return Connector(name=name, title="Calendario", kind="google_calendar", transport="stdio", command=sys.executable, args=[FAKE, "stdio"], **kw)


def settings_with(tmp_path, *connectors, **kw) -> Settings:
    return Settings(connectors=list(connectors), connectors_dir=tmp_path / "connectors", connector_retry_seconds=0.2, connector_retry_max_seconds=0.5, **kw)


def agent(id="general", tools=None, grants=None) -> AgentManifest:
    return AgentManifest(id=id, name=id, icon="bot", description="d", tools=tools or [], grants=grants or [])


async def until(check, seconds=20.0):
    end = time.monotonic() + seconds
    while time.monotonic() < end:
        if check():
            return
        await asyncio.sleep(0.05)
    raise AssertionError("it did not happen in time")


def free_port() -> int:
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


def http_server(port: int) -> subprocess.Popen:
    return subprocess.Popen([sys.executable, FAKE, "http", str(port)], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)


@pytest.mark.anyio
async def test_a_stdio_connector_lists_its_tools_and_they_join_the_registry_with_their_source(tmp_path):
    registry: dict = {}
    hub = Connectors(settings_with(tmp_path, stdio()), registry)
    await hub.start()
    try:
        await until(lambda: hub.live["cal"].state is State.CONNECTED)
        assert {"cal__list_events", "cal__create_event", "cal__slow", "cal__boom"} <= set(registry)
        meta = tool_meta(registry["cal__list_events"].tool)
        assert meta.origin == "mcp:cal" and meta.connections == ["cal"]
        # Only a tool that says it only reads counts as reading; one that says nothing writes, so it asks.
        assert meta.effect is Effect.READ
        assert tool_meta(registry["cal__create_event"].tool).effect is Effect.WRITE
        assert "Dentist" in await registry["cal__list_events"].run({"day": "mon"})
    finally:
        await hub.stop()
    assert not registry and hub.live["cal"].state is State.OFF


@pytest.mark.anyio
async def test_an_http_connector_works_the_same_and_a_call_reaches_the_server(tmp_path):
    port = free_port()
    server = http_server(port)
    registry: dict = {}
    hub = Connectors(settings_with(tmp_path, Connector(name="home", title="Casa", transport="http", url=f"http://127.0.0.1:{port}/mcp")), registry)
    try:
        await hub.start()
        await until(lambda: hub.live["home"].state is State.CONNECTED)
        assert await registry["home__create_event"].run({"title": "Gym"}) == "Created Gym"
        assert "Gym" in await registry["home__list_events"].run({})
    finally:
        await hub.stop()
        server.terminate()
        server.wait()


@pytest.mark.anyio
async def test_a_connector_that_cannot_be_reached_is_reported_and_connects_once_its_server_is_up(tmp_path):
    port = free_port()
    registry: dict = {}
    hub = Connectors(settings_with(tmp_path, Connector(name="home", transport="http", url=f"http://127.0.0.1:{port}/mcp")), registry)
    await hub.start()
    server = None
    try:
        await until(lambda: hub.live["home"].state is State.FAILED)
        assert hub.view("home")["error"] and not registry
        server = http_server(port)
        await until(lambda: hub.live["home"].state is State.CONNECTED)
        assert hub.view("home")["error"] is None and "home__list_events" in registry
    finally:
        await hub.stop()
        if server:
            server.terminate()
            server.wait()


@pytest.mark.anyio
async def test_a_connection_that_drops_is_told_to_the_model_and_made_again(tmp_path):
    port = free_port()
    server = http_server(port)
    registry: dict = {}
    hub = Connectors(settings_with(tmp_path, Connector(name="home", title="Casa", transport="http", url=f"http://127.0.0.1:{port}/mcp")), registry)
    try:
        await hub.start()
        await until(lambda: hub.live["home"].state is State.CONNECTED)
        server.terminate()
        server.wait()
        said = await registry["home__list_events"].run({})
        assert said.startswith("Casa ")
        await until(lambda: hub.live["home"].state is not State.CONNECTED)
        server = http_server(port)
        await until(lambda: hub.live["home"].state is State.CONNECTED)
        assert "Dentist" in await registry["home__list_events"].run({})
    finally:
        await hub.stop()
        server.terminate()
        server.wait()


def test_a_connector_that_fails_to_start_does_not_stop_the_server_and_says_why(tmp_path):
    broken = Connector(name="gone", title="Gone", transport="stdio", command="medra-no-such-program")
    app = create_app(settings=settings_with(tmp_path, broken, stdio()), provider_of=lambda s, n: Scripted("ok"))
    with TestClient(app) as client:
        for _ in range(200):
            rows = {c["name"]: c for c in client.get("/connectors").json()}
            if rows["gone"]["state"] == "failed" and rows["cal"]["state"] == "connected":
                break
            time.sleep(0.05)
        assert rows["gone"]["state"] == "failed" and "medra-no-such-program" in rows["gone"]["error"]
        assert rows["cal"]["state"] == "connected" and rows["cal"]["title"] == "Calendario"
        tools = {t["name"]: t for t in rows["cal"]["tools"]}
        assert tools["create_event"] | {} == {"name": "create_event", "title": "Create an event", "effect": "write", "choice": "ask", "chosen": False, "new": True, "destructive": False}
        assert tools["list_events"]["title"] == "List events" and tools["list_events"]["effect"] == "read"
        # A new tool asks first, even one that only reads; the page says it is new.
        assert tools["list_events"]["choice"] == "ask" and tools["list_events"]["new"] is True
        assert rows["cal"]["signs_in"] is False and rows["cal"]["added"] is False
        assert client.get("/health").json() == {"ok": True}


@pytest.mark.anyio
async def test_a_server_that_never_answers_counts_as_failed_after_the_start_timeout(tmp_path):
    silent = Connector(name="mute", transport="stdio", command=sys.executable, args=["-c", "import time; time.sleep(30)"])
    hub = Connectors(settings_with(tmp_path, silent, connector_start_timeout_seconds=0.5), {})
    await hub.start()
    try:
        await until(lambda: hub.live["mute"].state is State.FAILED)
        assert "did not answer within 0.5 seconds" in hub.live["mute"].error
    finally:
        await hub.stop()


@pytest.mark.anyio
async def test_a_slow_call_times_out_with_words_for_the_model_and_the_connector_keeps_working(tmp_path):
    registry: dict = {}
    hub = Connectors(settings_with(tmp_path, stdio(call_timeout_seconds=0.5)), registry)
    await hub.start()
    try:
        await until(lambda: hub.live["cal"].state is State.CONNECTED)
        said = await registry["cal__slow"].run({"seconds": 5})
        assert "Calendario did not answer within 0.5 seconds" in said
        await until(lambda: hub.live["cal"].state is State.CONNECTED)
        assert "Dentist" in await registry["cal__list_events"].run({})
        # A tool that fails on the server is an answer the model can pass on, not a crash.
        assert (await registry["cal__boom"].run({})).startswith("Calendario answered with an error")
    finally:
        await hub.stop()


@pytest.mark.anyio
async def test_secrets_reach_the_server_and_never_the_phone(tmp_path, monkeypatch):
    monkeypatch.setenv("MEDRA_TEST_CAL_TOKEN", "s3cret-value")
    registry: dict = {}
    hub = Connectors(settings_with(tmp_path, stdio(env={"FAKE_MCP_TOKEN": "${MEDRA_TEST_CAL_TOKEN}"})), registry)
    await hub.start()
    try:
        await until(lambda: hub.live["cal"].state is State.CONNECTED)
        assert await registry["cal__token_length"].run({}) == str(len("s3cret-value"))
        shown = json.dumps(hub.listing())
        assert "s3cret-value" not in shown and hub.view("cal")["secrets"] == [{"name": "MEDRA_TEST_CAL_TOKEN", "set": True}]
    finally:
        await hub.stop()


@pytest.mark.anyio
async def test_a_missing_secret_is_named_and_the_connector_does_not_start(tmp_path, monkeypatch):
    monkeypatch.delenv("MEDRA_TEST_MISSING", raising=False)
    hub = Connectors(settings_with(tmp_path, stdio(env={"FAKE_MCP_TOKEN": "${MEDRA_TEST_MISSING}"})), {})
    await hub.start()
    try:
        await until(lambda: hub.live["cal"].state is State.FAILED)
        assert hub.live["cal"].error == "MEDRA_TEST_MISSING is not set on the server"
        assert hub.view("cal")["secrets"] == [{"name": "MEDRA_TEST_MISSING", "set": False}]
    finally:
        await hub.stop()


@pytest.mark.anyio
async def test_only_the_agents_the_person_gave_a_connector_to_have_its_tools_under_their_own_permissions(tmp_path):
    registry: dict = {}
    hub = Connectors(settings_with(tmp_path, stdio(agents=["general"])), registry)
    await hub.start()
    try:
        await until(lambda: hub.live["cal"].state is State.CONNECTED)
        general = with_bundles(agent("general"), registry)
        planner = with_bundles(agent("planner"), registry)
        assert "mcp:cal" in general.tools and "cal__create_event" in available_to(general, registry)
        assert not any(n.startswith("cal__") for n in available_to(planner, registry))
        read, write = registry["cal__list_events"], registry["cal__create_event"]
        # A tool new to Medra asks the first time even when it says it only reads; once the person said yes, it reads.
        assert decide_call(general, read.tool, scope_of(read, "{}")) is Permission.ASK
        hub._known("cal", next(t for t in hub.live["cal"].tools if t.name == "list_events"))
        assert decide_call(general, read.tool, scope_of(read, "{}")) is Permission.ALLOW
        assert decide_call(general, write.tool, scope_of(write, "{}")) is Permission.ASK
        assert decide_call(planner, read.tool, scope_of(read, "{}")) is Permission.DENY
        # A grant can name the whole connector, as one names a host or an app.
        strict = with_bundles(agent("general", grants=[Grant(tool="mcp:cal", permission=Permission.DENY)]), registry)
        assert decide_call(strict, read.tool, scope_of(read, "{}")) is Permission.DENY
        # Taking it back from the agent, or turning it off, takes the tools away at once.
        await hub.change("cal", agents=["planner"])
        assert "mcp:cal" not in with_bundles(agent("general"), registry).tools
        assert "mcp:cal" in with_bundles(agent("planner"), registry).tools
        await hub.change("cal", enabled=False)
        assert not registry and hub.view("cal")["enabled"] is False
        # The choice is kept apart from the settings, and read back when the server starts again.
        again = Connectors(settings_with(tmp_path, stdio(agents=["general"])), {})
        assert again.agents("cal") == ["planner"] and again.enabled("cal") is False
    finally:
        await hub.stop()


@pytest.mark.anyio
async def test_a_write_tool_asks_with_the_connectors_name_and_the_prompt_names_the_service(tmp_path):
    registry: dict = {}
    settings = settings_with(tmp_path, stdio())
    hub = Connectors(settings, registry)
    await hub.start()
    try:
        await until(lambda: hub.live["cal"].state is State.CONNECTED)
        approvals = Approvals()
        provider = Scripted(ToolCall("1", "cal__create_event", json.dumps({"title": "Gym"})), "Done.")
        seen: list[str] = []

        async def person():
            while not seen:
                await asyncio.sleep(0.01)
            approvals.answer(seen[0], True)

        task = asyncio.create_task(person())
        events = []
        async for e in run_turn(agent("general"), settings, provider, [], "add gym", locale="es-ES", tools=registry, approvals=approvals):
            events.append(e)
            if e.type == "ask":
                seen.append(json.loads(e.text)["id"])
        await task
        ask = json.loads(next(e for e in events if e.type == "ask").text)
        assert ask["title"] == "general quiere usar Calendario: create an event" and ask["detail"] == "Title: Gym"
        assert "Calendario" in provider.calls[0][0]["content"]
        assert provider.calls[1][-1] == {"role": "tool", "tool_call_id": "1", "content": "Created Gym"}
        assert events[-1].text == "Done."
        # A read tool with no title of its own says the service on the status line, in the person's language.
        assert registry["cal__list_events"].title_in("es") == "Usando Calendario"
    finally:
        await hub.stop()


@pytest.mark.anyio
async def test_a_healthy_connector_stays_connected_while_it_is_checked(tmp_path):
    hub = Connectors(settings_with(tmp_path, stdio(), connector_ping_seconds=0.1), {})
    await hub.start()
    try:
        await until(lambda: hub.live["cal"].state is State.CONNECTED)
        since = hub.live["cal"].since
        await asyncio.sleep(1.0)
        assert hub.live["cal"].state is State.CONNECTED and hub.live["cal"].since == since
    finally:
        await hub.stop()


@pytest.mark.parametrize(
    ("annotations", "effects", "expected"),
    [
        (None, {}, Effect.WRITE),
        (ToolAnnotations(), {}, Effect.WRITE),
        (ToolAnnotations(read_only_hint=False), {}, Effect.WRITE),
        (ToolAnnotations(read_only_hint=True), {}, Effect.READ),
        (ToolAnnotations(read_only_hint=True, open_world_hint=True), {}, Effect.READ),
        (ToolAnnotations(destructive_hint=False), {}, Effect.WRITE),
        (ToolAnnotations(idempotent_hint=True), {}, Effect.WRITE),
        (None, {"t": "read"}, Effect.READ),
        (ToolAnnotations(read_only_hint=True), {"t": "write"}, Effect.WRITE),
    ],
)
def test_only_a_tool_that_says_it_only_reads_or_that_the_person_trusts_counts_as_reading(annotations, effects, expected):
    config = Connector(name="c", transport="http", url="http://x/mcp", effects=effects)
    assert effect_for(config, Tool(name="t", input_schema={"type": "object"}, annotations=annotations)) is expected


def test_names_are_safe_for_the_model_and_titles_read_as_words():
    assert tool_name("ha", "light.turn_on") == "ha__light_turn_on"
    assert len(tool_name("x", "a" * 100)) == 64
    assert in_words("HassTurnOn") == "Hass turn on" and in_words("list_events") == "List events"


def test_a_connector_needs_a_way_to_be_reached():
    with pytest.raises(ValueError):
        Connector(name="a", transport="stdio")
    with pytest.raises(ValueError):
        Connector(name="a", transport="http")


@pytest.mark.anyio
async def test_a_server_that_goes_away_is_noticed_by_the_ping_with_no_call(tmp_path):
    port = free_port()
    server = http_server(port)
    hub = Connectors(settings_with(tmp_path, Connector(name="home", transport="http", url=f"http://127.0.0.1:{port}/mcp"), connector_ping_seconds=0.2), {})
    try:
        await hub.start()
        await until(lambda: hub.live["home"].state is State.CONNECTED)
        server.terminate()
        server.wait()
        await until(lambda: hub.live["home"].state is State.FAILED)
    finally:
        await hub.stop()
        server.terminate()
        server.wait()
