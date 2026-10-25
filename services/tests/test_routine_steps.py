"""Routines of fixed steps (medra/steps.py, docs/PLATFORM.md "Engineering"), against a fake Home Assistant and a fake TV
bridge reached through the one network rule (medra/net_rule.py) with a fake resolver and httpx's mock transport. No
network, no model: the clock is fake and the model turn is a stand-in that keeps its text, or never does."""

import asyncio
import json
from datetime import datetime, timedelta
from zoneinfo import ZoneInfo

import httpx
import pytest
from fastapi.testclient import TestClient

from medra.harness.manifest import AgentManifest, Effect, Grant, Permission
from medra.harness.manifest import Runs as ToolRuns
from medra.net_rule import Connection, HostBook
from medra.server import create_app
from medra.steps import RunStore, Step, StepRunner, chosen_by_template, fill, holds, pointed, prepare_tools
from medra.tools.net import net_tools
from medra.tools.registry import decide_entry, define
from medra.wake.routines import RoutineBook, RoutineChange, RoutineError, Schedule
from medra.wake.waker import Waker

from tests.test_wake import FakeRuns, Model, server_settings

ZONE = ZoneInfo("Europe/Madrid")
HA = Connection(name="home", scheme="http", host="ha.example", port=8123, private=True, path_prefixes=["/api/services/script/", "/api/states/"])
TV = Connection(name="tv", scheme="https", host="tv.example.ts.net", port=443, private=True)
DNS = {"ha.example": ["192.168.1.20"], "tv.example.ts.net": ["100.101.102.103"]}

SUNRISE = {"kind": "call", "tool": "net_send", "args": {"url": "http://ha.example:8123/api/services/script/turn_on", "method": "POST", "body": {"entity_id": "script.sunrise"}}, "idempotent": True}
LIGHT_ON = {"kind": "check", "tool": "net_fetch", "args": {"url": "http://ha.example:8123/api/states/light.bedroom"}, "pointer": "/state", "op": "eq", "value": "on", "every_s": 5, "timeout_s": 60}
TV_PAGE = {
    "kind": "call",
    "tool": "net_send",
    "args": {"url": "https://tv.example.ts.net/launch", "method": "POST", "body": {"page": "https://example.org/morning", "say": "{{prepared.speech}}"}},
    "timeout_s": 30,
    "default": "Buenos días, son las {{wake.time}}.",
}
FALLBACK = [{"kind": "call", "tool": "net_send", "args": {"url": "http://ha.example:8123/api/services/script/turn_on", "method": "POST", "body": {"entity_id": "script.all_lights"}}}]


class Killed(BaseException):
    """The process dying in the middle of a step: no `except Exception` sees it."""


class Clock:
    """The fake clock: a sleep moves it on at once. [kill_at] makes one sleep of that length die, as a stop would."""

    def __init__(self, now: datetime):
        self.t = now
        self.kill_at: float | None = None

    def now(self) -> datetime:
        return self.t

    async def sleep(self, seconds: float) -> None:
        if self.kill_at is not None and seconds == self.kill_at:
            self.kill_at = None
            raise Killed
        self.t += timedelta(seconds=seconds)
        await asyncio.sleep(0)


class Home:
    """A fake Home Assistant and a fake TV bridge. The light turns on a read after the sunrise script starts, so its check
    passes on its second poll. The TV can fail its next [tv_fails] calls or die in the middle of one."""

    def __init__(self):
        self.calls: list[tuple[str, str, str, dict | None]] = []
        self.light = "off"
        self.warming = False
        self.tv_fails = 0
        self.tv_kill = False

    def handle(self, request: httpx.Request) -> httpx.Response:
        host = request.headers["host"].split(":")[0]
        body = json.loads(request.content) if request.content else None
        self.calls.append((host, request.method, request.url.path, body))
        if host == "ha.example":
            if request.method == "POST":
                self.warming = True
                return httpx.Response(200, json=[])
            state = self.light
            if self.warming:
                self.light = "on"
            return httpx.Response(200, json={"entity_id": "light.bedroom", "state": state, "attributes": {"brightness": 3}})
        if host == "tv.example.ts.net":
            if self.tv_kill:
                self.tv_kill = False
                raise Killed
            if self.tv_fails:
                self.tv_fails -= 1
                return httpx.Response(500, json={"error": "busy"})
            return httpx.Response(200, json={"ok": True})
        return httpx.Response(404)

    def tv(self) -> list[dict]:
        return [c[3] for c in self.calls if c[0] == "tv.example.ts.net"]

    def scripts(self) -> list[str]:
        return [c[3]["entity_id"] for c in self.calls if c[0] == "ha.example" and c[1] == "POST"]


class World:
    """A server's routines, waker and steps with the fake home, and an agent that may reach both hosts."""

    def __init__(self, tmp_path, grants: list[str] | None = None, **kw):
        self.tmp = tmp_path
        self.clock = Clock(datetime(2026, 10, 26, 6, 59, tzinfo=ZONE))
        self.settings = server_settings(tmp_path, connectors_dir=tmp_path / "connectors", **kw)
        hosts = HostBook(self.settings.connectors_dir)
        hosts.add(HA)
        hosts.add(TV)
        self.home = Home()

        async def resolver(host, port):
            return DNS.get(host, [])

        self.tools = {e.tool.name: e for e in net_tools(5, 100_000, transport=httpx.MockTransport(self.home.handle), hosts=hosts, resolver=resolver)}
        self.tools.update({e.tool.name: e for e in prepare_tools(self.settings)})
        granted = ["network:ha.example:8123", "network:ha.example:8123:write", "network:tv.example.ts.net:write"] if grants is None else grants
        self.agent = AgentManifest(id="general", name="Medra", icon="bot", description="d", tools=["net_fetch", "net_send"], grants=[Grant(tool=g, permission=Permission.ALLOW) for g in granted])
        self.speech: str | None = None
        self.began: list[str] = []
        self.start()

    def permission(self, agent_id, entry, args):
        return decide_entry(self.agent, entry, args)

    def start(self) -> None:
        """The server starting: everything built again from disk."""

        async def begin(routine, message, ended):
            # The model turn beside the steps: it keeps its text with routine_prepare, or is late and never does.
            self.began.append(message)
            if self.speech is not None:
                said = await self.tools["routine_prepare"].run({"key": "speech", "text": self.speech})
                assert said.startswith("Kept"), said
                ended()
            return "r1"

        self.book = RoutineBook(self.settings, now=self.clock.now)
        self.book.tools = lambda: self.tools
        self.book.permission = self.permission
        self.runner = StepRunner(self.settings, lambda: self.tools, self.permission, now=self.clock.now, sleep=self.clock.sleep)
        self.waker = Waker(self.settings, self.book, FakeRuns(), begin, lambda agent: True, now=self.clock.now, steps=self.runner)

    def routine(self, steps, **kw):
        kw.setdefault("schedule", Schedule(kind="day", at="07:00"))
        return self.book.create("general", RoutineChange(name="Despertador", steps=[Step(**s) for s in steps], **kw))

    async def at_seven(self) -> list[dict]:
        self.clock.t = datetime(2026, 10, 26, 7, 0, 20, tzinfo=ZONE)
        woke = await self.waker.tick()
        await self.settle()
        return woke

    async def settle(self) -> None:
        await asyncio.gather(*list(self.waker._tasks), return_exceptions=True)
        await asyncio.sleep(0)

    def wake(self, wake_id: str) -> dict:
        return next(r for r in self.waker.log.rows() if r["id"] == wake_id)


def only_run(w: World) -> dict:
    [run] = RunStore(w.settings).every()
    return run


@pytest.mark.anyio
async def test_a_morning_runs_its_steps_checks_the_light_and_the_tv_says_the_text_written_at_the_hour(tmp_path):
    w = World(tmp_path)
    w.speech = "Has dormido siete horas. Hoy tienes clase a las nueve."
    r = w.routine([SUNRISE, LIGHT_ON, TV_PAGE], prompt="Escribe unas palabras para el día con el sueño de anoche.", prepare={"key": "speech"}, quiet="ignore", catch_up_minutes=10)
    [woke] = await w.at_seven()
    assert woke["steps_run"]
    run = only_run(w)
    assert run["state"] == "done" and run["wake_time"] == "07:00"
    light = run["steps"][1]
    assert light["status"] == "done" and light["polls"] == 2, "the check passes on its second read"
    assert w.home.scripts() == ["script.sunrise"]
    assert w.home.tv() == [{"page": "https://example.org/morning", "say": "Has dormido siete horas. Hoy tienes clase a las nueve."}]
    # The model turn ran beside the steps with the routine's prompt and the key it keeps.
    assert len(w.began) == 1 and "speech" in w.began[0] and "sueño de anoche" in w.began[0]
    row = w.wake(woke["id"])
    assert row["outcome"] == "done" and len(row["did"]) == 3 and row["failed"] == []
    assert w.waker.steps.of("general", r.id, 5)[0]["id"] == run["id"]


@pytest.mark.anyio
async def test_retries_run_out_and_the_fallback_runs_once(tmp_path):
    w = World(tmp_path)
    w.home.tv_fails = 99
    tv = {**TV_PAGE, "retries": 2, "backoff_s": 1}
    w.routine([SUNRISE, LIGHT_ON, tv], prompt="Unas palabras.", prepare={"key": "speech"}, fallback=[Step(**s) for s in FALLBACK])
    w.speech = "Hola."
    [woke] = await w.at_seven()
    run = only_run(w)
    assert len(w.home.tv()) == 3, "one try and two retries"
    assert run["state"] == "failed"
    failed = run["steps"][2]
    assert failed["status"] == "failed" and failed["tries"] == 3 and "500" in failed["error"]
    assert w.home.scripts() == ["script.sunrise", "script.all_lights"]
    assert [s["status"] for s in run["steps"] if s["phase"] == "fallback"] == ["done"]
    row = w.wake(woke["id"])
    assert row["outcome"] == "error" and row["failed"][0]["error"].startswith("The source answered 500")


@pytest.mark.anyio
async def test_the_model_turn_late_leaves_the_step_its_default_and_the_light_never_waits(tmp_path):
    w = World(tmp_path)
    w.speech = None  # the turn starts and never keeps its text
    w.routine([SUNRISE, LIGHT_ON, TV_PAGE], prompt="Unas palabras.", prepare={"key": "speech"})
    await w.at_seven()
    run = only_run(w)
    assert run["state"] == "done" and run.get("prepared_default") is True
    assert w.home.tv() == [{"page": "https://example.org/morning", "say": "Buenos días, son las 07:00."}]
    # The TV waited its own 30 s for the text, after the light; the light did not wait for the model.
    assert w.home.calls[0][3] == {"entity_id": "script.sunrise"}
    assert w.clock.t >= datetime(2026, 10, 26, 7, 0, 50, tzinfo=ZONE)


@pytest.mark.anyio
async def test_a_wait_cut_by_a_restart_goes_on_inside_the_window_and_nothing_is_done_twice(tmp_path):
    w = World(tmp_path)
    w.routine([SUNRISE, {"kind": "wait", "seconds": 600}, {**TV_PAGE, "args": {**TV_PAGE["args"], "body": {"page": "https://example.org/morning"}}}])
    w.clock.kill_at = 600
    await w.at_seven()
    run = only_run(w)
    assert run["state"] == "running" and run["steps"][1]["status"] == "running"
    # The server comes back two minutes later.
    w.clock.t += timedelta(minutes=2)
    w.start()
    assert await w.waker.recover_steps() == [run["id"]]
    await w.settle()
    run = only_run(w)
    assert run["state"] == "done" and run["resumed"] == 1
    assert w.home.scripts() == ["script.sunrise"] and len(w.home.tv()) == 1
    # Only what was left of the wait was waited.
    assert w.clock.t < datetime(2026, 10, 26, 7, 11, 30, tzinfo=ZONE)


@pytest.mark.anyio
async def test_a_step_that_may_not_be_done_twice_is_interrupted_by_a_restart_and_the_fallback_runs(tmp_path):
    w = World(tmp_path)
    w.routine([SUNRISE, {**TV_PAGE, "args": {**TV_PAGE["args"], "body": {"page": "https://example.org/morning"}}}], fallback=[Step(**s) for s in FALLBACK])
    w.home.tv_kill = True
    [woke] = await w.at_seven()
    w.start()
    assert await w.waker.recover_steps() == [only_run(w)["id"]]
    await w.settle()
    run = only_run(w)
    assert run["state"] == "interrupted"
    assert [s["status"] for s in run["steps"]] == ["done", "interrupted", "done"]
    assert len(w.home.tv()) == 1, "the TV is never asked twice"
    assert w.home.scripts() == ["script.sunrise", "script.all_lights"]
    assert w.wake(woke["id"])["outcome"] == "interrupted"


@pytest.mark.anyio
async def test_an_idempotent_step_cut_past_the_window_closes_as_interrupted(tmp_path):
    w = World(tmp_path)
    w.routine([{**SUNRISE, "timeout_s": 5}, {"kind": "wait", "seconds": 60}], catch_up_minutes=5)
    w.clock.kill_at = 60
    await w.at_seven()
    w.clock.t += timedelta(minutes=20)
    w.start()
    assert await w.waker.recover_steps() == []
    assert only_run(w)["state"] == "interrupted"


def test_a_step_that_would_ask_is_refused_when_the_routine_is_saved(tmp_path):
    w = World(tmp_path, grants=["network:ha.example:8123", "network:ha.example:8123:write"])
    with pytest.raises(RoutineError, match="would ask the person"):
        w.routine([SUNRISE, LIGHT_ON, TV_PAGE], prompt="x", prepare={"key": "speech"})
    with pytest.raises(RoutineError, match="never a question or a phone action"):
        w.routine([{"kind": "call", "tool": "routine_prepare", "args": {"key": "speech", "text": "x"}}])
    w.tools["vibrate"] = define("vibrate", "Vibrate", "Vibrate.", {}, Effect.EXTERNAL, lambda args: None, runs=ToolRuns.PHONE)
    w.agent = w.agent.model_copy(update={"tools": [*w.agent.tools, "vibrate"]})
    with pytest.raises(RoutineError, match="phone action"):
        w.routine([{"kind": "call", "tool": "vibrate"}])
    with pytest.raises(RoutineError, match="changes nothing"):
        w.routine([{**LIGHT_ON, "tool": "net_send", "args": {**LIGHT_ON["args"], "method": "POST"}}])
    # Allowed, the same routine is saved.
    w.agent = w.agent.model_copy(update={"grants": [*w.agent.grants, Grant(tool="network:tv.example.ts.net:write", permission=Permission.ALLOW)]})
    assert w.routine([SUNRISE, LIGHT_ON, TV_PAGE], prompt="x", prepare={"key": "speech"}).steps


@pytest.mark.parametrize(
    ("change", "said"),
    [
        ({"steps": [{"kind": "wait", "seconds": 99_999}]}, "a wait is at most"),
        ({"steps": [{"kind": "call", "tool": "net_fetch", "args": {"url": "{{now}}"}}]}, "the only templates"),
        ({"steps": [TV_PAGE]}, "no model turn prepares speech"),
        ({"steps": [{**TV_PAGE, "default": None}], "prompt": "x", "prepare": {"key": "speech"}}, "needs a default"),
        ({"steps": [{"kind": "wait", "seconds": 1}], "fallback": [{"kind": "wait", "seconds": 1, "on_fail": "fallback"}]}, "runs once"),
        ({"prompt": "x", "quiet": "ignore"}, "for a routine with steps"),
        ({}, "a prompt, steps or both"),
        ({"steps": [{"kind": "check", "tool": "net_fetch", "pointer": "state", "op": "eq", "value": "on"}]}, "JSON pointer"),
        ({"steps": [{"kind": "wait", "seconds": 1, "tool": "net_fetch"}]}, "only seconds"),
        ({"steps": [{"kind": "check", "tool": "net_fetch", "pointer": "/a", "op": "gte", "value": "x"}]}, "takes a number"),
    ],
)
def test_what_a_step_cannot_be_is_refused_with_why(tmp_path, change, said):
    w = World(tmp_path)
    with pytest.raises((RoutineError, ValueError), match=said):
        w.book.create("general", RoutineChange(name="x", schedule=Schedule(kind="day", at="07:00"), **change))


@pytest.mark.parametrize(
    ("document", "pointer", "op", "value", "passes"),
    [
        ({"state": "on"}, "/state", "eq", "on", True),
        ({"state": "off"}, "/state", "eq", "on", False),
        ({"attributes": {"brightness": 3}}, "/attributes/brightness", "gte", 1, True),
        ({"attributes": {"brightness": "3"}}, "/attributes/brightness", "lte", 2, False),
        ({"state": "playing"}, "/state", "in", ["on", "playing"], True),
        ({"a/b": {"~": 1}}, "/a~1b/~0", "eq", 1, True),
        ({"list": [5, 6]}, "/list/1", "eq", 6, True),
        ({"list": [5, 6]}, "/list/2", "eq", 6, False),
        ({"state": "on"}, "/missing", "eq", None, False),
        ({"n": "21.5"}, "/n", "eq", 21.5, True),
        # A device among the connected ones (the TV bridge's /api/tvs).
        ({"connected": ["kitchen", "bedroom"]}, "/connected", "has", "bedroom", True),
        ({"connected": ["kitchen"]}, "/connected", "has", "bedroom", False),
        ({"connected": "bedroom"}, "/connected", "has", "bedroom", False),
        ({"connected": [1, 2]}, "/connected", "has", "2", True),
        ({}, "/connected", "has", "bedroom", False),
    ],
)
def test_a_check_reads_a_json_pointer_and_compares(document, pointer, op, value, passes):
    assert holds(pointed(document, pointer), op, value) is passes


def test_templates_are_only_the_wake_time_and_the_prepared_texts():
    filled = fill({"say": "{{prepared.speech}} ({{ wake.time }})", "n": [1, "{{other}}"]}, "07:00", {"speech": "Hola"})
    assert filled == {"say": "Hola (07:00)", "n": [1, "{{other}}"]}


HA_URL = "http://ha.example:8123/api/services/script/turn_on"


@pytest.mark.parametrize(
    ("tool", "args", "chosen"),
    [
        # What the call carries may hold a prepared text or the time.
        ("net_send", {"url": HA_URL, "method": "POST", "body": {"message": "{{prepared.speech}}"}}, []),
        ("net_send", {"url": HA_URL, "method": "POST", "body": "{{wake.time}}"}, []),
        # Where it goes may not: the path or service on an allowed host, the host, the method.
        ("net_send", {"url": "http://ha.example:8123/api/services/{{prepared.speech}}", "method": "POST"}, ["url"]),
        ("net_send", {"url": "https://{{prepared.speech}}/x", "method": "POST"}, ["url"]),
        ("net_send", {"url": HA_URL + "?at={{wake.time}}", "method": "POST"}, ["url"]),
        ("net_send", {"url": HA_URL, "method": "{{prepared.speech}}"}, ["method"]),
        ("net_fetch", {"url": "http://ha.example:8123/api/states/{{prepared.speech}}"}, ["url"]),
        # Any argument that decides the call's scope, whatever its name.
        ("scoped", {"target": "{{prepared.speech}}", "text": "x"}, ["target"]),
        ("scoped", {"target": "a", "text": "{{prepared.speech}}"}, []),
        ("plain", {"text": "{{prepared.speech}}"}, []),
    ],
)
def test_a_template_never_decides_where_a_step_goes(tmp_path, tool, args, chosen):
    w = World(tmp_path)
    tools = {
        **w.tools,
        "scoped": define("scoped", "Scoped", "x", {}, Effect.WRITE, lambda a: None, scope=lambda a: f"thing:{a.get('target')}"),
        "plain": define("plain", "Plain", "x", {}, Effect.WRITE, lambda a: None),
    }
    assert chosen_by_template(tools[tool], args, w.settings.steps.literal_args) == chosen


def test_a_step_whose_template_picks_the_service_is_refused_when_saved(tmp_path):
    w = World(tmp_path)
    step = {**SUNRISE, "args": {**SUNRISE["args"], "url": "http://ha.example:8123/api/services/script/{{prepared.speech}}"}, "default": "turn_on"}
    with pytest.raises(RoutineError, match="url decides where the call goes"):
        w.routine([step], prompt="x", prepare={"key": "speech"})


@pytest.mark.anyio
async def test_quiet_hours_hold_a_routine_with_steps_unless_it_says_ignore(tmp_path):
    w = World(tmp_path)
    w.settings.wake_quiet_hours = "22:00-07:30"
    held = w.routine([SUNRISE])
    alarm = w.routine([SUNRISE], quiet="ignore")
    [woke] = await w.at_seven()
    assert woke["routine"] == alarm.id != held.id
    assert w.home.scripts() == ["script.sunrise"] and w.wake(woke["id"])["outcome"] == "done"


@pytest.mark.anyio
async def test_off_runs_no_step(tmp_path):
    w = World(tmp_path)
    w.settings.steps.on = False
    w.routine([SUNRISE])
    [woke] = await w.at_seven()
    assert woke["outcome"] == "skipped" and woke["reason"] == "off"
    assert w.home.calls == [] and RunStore(w.settings).every() == []


@pytest.mark.anyio
async def test_routine_prepare_works_only_in_the_turn_that_prepares(tmp_path):
    w = World(tmp_path)
    said = await w.tools["routine_prepare"].run({"key": "speech", "text": "Hola"})
    assert "only in a routine's turn" in said


def test_the_api_refuses_a_step_the_agent_may_not_make_and_lists_the_runs(tmp_path):
    s = server_settings(tmp_path, connectors_dir=tmp_path / "connectors")
    HostBook(s.connectors_dir).add(TV)
    with TestClient(create_app(s, provider_of=lambda st, name: Model())) as client:
        made = client.post("/agents/general/routines", json={"name": "Tele", "schedule": {"kind": "day", "at": "07:00"}, "steps": [{**TV_PAGE, "args": {**TV_PAGE["args"], "body": {}}}]})
        # Every step goes through the agent's permissions when it is saved: net_send to a host nobody allowed would ask, and
        # nobody is there to answer when it runs.
        assert made.status_code == 400 and "would ask the person" in made.json()["detail"], made.text
        fine = client.post("/agents/general/routines", json={"name": "Espera", "schedule": {"kind": "day", "at": "07:00"}, "steps": [{"kind": "wait", "seconds": 1}]})
        assert fine.status_code == 200, fine.text
        assert fine.json()["prompt"] is None and fine.json()["steps"][0]["kind"] == "wait"
        assert client.get(f"/routines/general/{fine.json()['id']}/runs").json() == {"runs": []}
        assert client.get("/routines/general/nope/runs").status_code == 404
