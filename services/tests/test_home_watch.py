"""Routines that start on a change at home (wake/home.py), against a fake Home Assistant: what a trigger matches, "for N
minutes", the server's own echo, a dropped connection and the change missed in the gap, the network rule for the
websocket, the home's facts, and case 16 of the twenty walked end to end: a damp living room turns the dehumidifier on,
and the server's own call to turn it on starts nothing else."""

import asyncio
import json
from datetime import datetime, timedelta
from zoneinfo import ZoneInfo

import httpx
import pytest

from medra.harness.manifest import AgentManifest, Grant, Permission
from medra.net_rule import Connection, HostBook
from medra.steps import RunStore, Step, StepRunner
from medra.tools.net import net_tools
from medra.tools.registry import decide_entry
from medra.wake.home import EchoBook, HomeFacts, HomeWatch, matches, socket_target
from medra.wake.routines import RoutineBook, RoutineChange, RoutineError
from medra.wake.triggers import Trigger, said
from medra.wake.waker import Waker

from tests.test_wake import FakeRuns, server_settings

ZONE = ZoneInfo("Europe/Madrid")
T0 = datetime(2026, 10, 26, 18, 0, tzinfo=ZONE)
HA = Connection(name="home_assistant", scheme="http", host="ha.example", port=8123, private=True, path_prefixes=["/api/states", "/api/services/switch/"])


def state(entity: str, value, context: str = "c-person", **attributes) -> dict:
    return {"entity_id": entity, "state": str(value), "attributes": {"friendly_name": entity.split(".")[1].replace("_", " "), **attributes}, "context": {"id": context}, "last_changed": T0.isoformat()}


@pytest.mark.parametrize(
    "trigger, value, holds",
    [
        ({"to": "on"}, "on", True),
        ({"to": "on"}, "ON", True),
        ({"to": "on"}, "off", False),
        ({"above": 70}, "72.5", True),
        ({"above": 70}, "70", False),
        ({"above": 70}, "unavailable", False),
        ({"below": 55}, "54", True),
        ({"above": 18, "below": 24}, "21", True),
        ({"above": 18, "below": 24}, "25", False),
        ({}, "anything", True),
    ],
)
def test_what_a_home_trigger_matches(trigger, value, holds):
    t = Trigger.model_validate({"kind": "home", "entity": "sensor.x", **trigger})
    assert matches(t, state("sensor.x", value)) is holds
    with_attribute = Trigger.model_validate({"kind": "home", "entity": "climate.living", "attribute": "current_temperature", "above": 20})
    assert matches(with_attribute, state("climate.living", "heat", current_temperature=21)) is True


def test_a_home_trigger_takes_one_kind_of_condition_and_says_it_on_the_card():
    with pytest.raises(ValueError, match="not both"):
        Trigger.model_validate({"kind": "home", "entity": "sensor.x", "to": "on", "above": 3})
    with pytest.raises(ValueError, match="entity"):
        Trigger.model_validate({"kind": "home", "to": "on"})
    with pytest.raises(ValueError):
        Trigger.model_validate({"kind": "home", "entity": "light.x/../../api"})
    from medra.settings import Settings

    s = Settings()
    damp = Trigger.model_validate({"kind": "home", "entity": "sensor.humedad_salon", "above": 70, "for_min": 30})
    assert said(damp, s, "es") == "Cuando sensor.humedad_salon suba de 70, durante 30 min"


class R:
    def __init__(self, rid: str, *when, paused: bool = False):
        self.id = rid
        self.when = [Trigger.model_validate(w) for w in when]
        self.schedule, self.events, self.paused, self.proposed = None, [], paused, False


def watch_of(routines: list, settings=None, echo: EchoBook | None = None) -> tuple[HomeWatch, list]:
    fired: list = []
    clock = {"t": T0}
    w = HomeWatch(settings or server_settings_for_watch(), lambda: routines, lambda r, d: fired.append((r.id, d)), lambda: clock["t"], echo or EchoBook(50, lambda url: True))
    w.clock = clock  # type: ignore[attr-defined]
    return w, fired


def server_settings_for_watch():
    from medra.settings import Settings

    return Settings()


def at(w: HomeWatch, minutes: float) -> datetime:
    w.clock["t"] = T0 + timedelta(minutes=minutes)  # type: ignore[attr-defined]
    return w.clock["t"]  # type: ignore[attr-defined]


def test_it_starts_once_when_a_state_begins_to_match_after_the_echo_wait():
    door = R("door", {"kind": "home", "entity": "binary_sensor.front_door", "to": "on"})
    w, fired = watch_of([door, R("off", {"kind": "home", "entity": "binary_sensor.front_door", "to": "on"}, paused=True)])
    w.resync([state("binary_sensor.front_door", "off")], at(w, 0))
    w.changed("binary_sensor.front_door", w.states["binary_sensor.front_door"], state("binary_sensor.front_door", "on"), at(w, 1))
    assert w.due(at(w, 1)) == [], "it waits for the echo first"
    assert [r.id for r, _ in w.due(at(w, 1.1))] == ["door"], "a paused routine is not watched"
    assert fired == [] and w.last["door"][1]["detail"] == {"entity": "binary_sensor.front_door", "name": "front door", "state": "on", "from": "off"}
    # Still on: no second start. Off and on again: a second one.
    w.changed("binary_sensor.front_door", w.states["binary_sensor.front_door"], state("binary_sensor.front_door", "on", "c2"), at(w, 2))
    assert w.due(at(w, 3)) == []
    w.changed("binary_sensor.front_door", w.states["binary_sensor.front_door"], state("binary_sensor.front_door", "off"), at(w, 4))
    w.changed("binary_sensor.front_door", w.states["binary_sensor.front_door"], state("binary_sensor.front_door", "on"), at(w, 5))
    assert len(w.due(at(w, 6))) == 1


def test_for_n_minutes_starts_only_if_it_still_holds_and_the_baseline_starts_nothing():
    damp = R("damp", {"kind": "home", "entity": "sensor.living_humidity", "above": 70, "for_min": 30})
    w, _ = watch_of([damp])
    w.resync([state("sensor.living_humidity", 65)], at(w, 0))
    w.changed("sensor.living_humidity", None, state("sensor.living_humidity", 72), at(w, 1))
    assert w.due(at(w, 20)) == []
    w.changed("sensor.living_humidity", None, state("sensor.living_humidity", 68), at(w, 25))
    assert w.due(at(w, 40)) == [], "it went back under before the half hour"
    w.changed("sensor.living_humidity", None, state("sensor.living_humidity", 75), at(w, 41))
    assert [r.id for r, _ in w.due(at(w, 71))] == ["damp"]
    # A server that starts while it is already damp: nothing at once; it counts from the state's own last change.
    fresh, _ = watch_of([damp])
    already = {**state("sensor.living_humidity", 80), "last_changed": (T0 - timedelta(minutes=20)).isoformat()}
    fresh.resync([already], at(fresh, 0))
    assert fresh.due(at(fresh, 5)) == []
    assert [r.id for r, _ in fresh.due(at(fresh, 10))] == ["damp"]
    old = {**state("sensor.living_humidity", 80), "last_changed": (T0 - timedelta(hours=3)).isoformat()}
    restarted, _ = watch_of([damp])
    restarted.resync([old], at(restarted, 0))
    assert restarted.pending == {}, "held long before Medra listened: a restart starts nothing"


def test_a_change_the_server_caused_starts_nothing():
    echo = EchoBook(50, lambda url: url.startswith("http://ha.example:8123/"))
    switch = R("sw", {"kind": "home", "entity": "switch.dehumidifier", "to": "on"})
    w, _ = watch_of([switch], echo=echo)
    w.resync([state("switch.dehumidifier", "off")], at(w, 0))
    echo.heard("http://ha.example:8123/api/services/switch/turn_on", json.dumps([state("switch.dehumidifier", "on", "c-server")]))
    echo.heard("https://elsewhere.example/x", json.dumps([state("switch.x", "on", "c-other")]))
    assert echo.caused("c-server") and not echo.caused("c-other")
    w.changed("switch.dehumidifier", None, state("switch.dehumidifier", "on", "c-server"), at(w, 1))
    assert w.due(at(w, 2)) == [] and w.pending == {}


class FakeSocket:
    """A websocket to a fake Home Assistant: it answers get_states with [states] and then plays [events]; it drops when
    they run out, as a connection that is cut."""

    def __init__(self, states: list, events: list):
        self.states, self.events = states, list(events)
        self.inbox: asyncio.Queue = asyncio.Queue()
        self.sent: list = []

    async def send(self, message: str) -> None:
        sent = json.loads(message)
        self.sent.append(sent)
        if sent.get("type") == "get_states":
            await self.inbox.put(json.dumps({"id": sent["id"], "type": "result", "success": True, "result": self.states}))
        elif sent.get("type") == "subscribe_events":
            for e in self.events:
                await self.inbox.put(json.dumps({"id": sent["id"], "type": "event", "event": {"event_type": "state_changed", "data": e}}))
            await self.inbox.put(None)

    async def recv(self) -> str:
        got = await self.inbox.get()
        if got is None:
            raise ConnectionError("cut")
        return got

    async def close(self) -> None:
        pass


@pytest.mark.anyio
async def test_a_dropped_connection_is_opened_again_and_a_change_missed_in_the_gap_still_counts():
    door = R("door", {"kind": "home", "entity": "binary_sensor.front_door", "to": "on"})
    s = server_settings_for_watch()
    s.routines.home.echo_wait_seconds = 0
    sessions = [
        FakeSocket([state("binary_sensor.front_door", "off")], []),
        # In the gap the door opened: the second session's states show it, with no event.
        FakeSocket([state("binary_sensor.front_door", "on")], []),
    ]
    waits: list[float] = []

    async def connect():
        if not sessions:
            raise asyncio.CancelledError
        return sessions.pop(0)

    async def sleep(seconds):
        waits.append(seconds)

    w, fired = watch_of([door], settings=s)
    w.connect, w.connected, w.sleep = connect, (lambda: True), sleep
    with pytest.raises(asyncio.CancelledError):
        await w.run()
    assert [r for r, _ in fired] == ["door"] and fired[0][1]["from"] == "off"
    assert waits[:2] == [s.routines.home.reconnect_seconds, s.routines.home.reconnect_seconds * 2], "it waits longer each time"
    assert sessions == [] and not w.live


def test_the_websocket_goes_through_the_network_rule():
    uri, ip, name = socket_target(HA, ["192.168.1.20"])
    assert uri == "ws://ha.example:8123/api/websocket" and ip == "192.168.1.20" and name is None
    public = HA.model_copy(update={"private": False, "scheme": "https", "port": 443})
    with pytest.raises(ValueError, match="private network"):
        socket_target(public, ["192.168.1.20"])
    assert socket_target(public, ["93.184.216.34"]) == ("wss://ha.example:443/api/websocket", "93.184.216.34", "ha.example")
    with pytest.raises(ValueError):
        socket_target(HA, ["169.254.1.1"])


@pytest.mark.anyio
async def test_the_home_facts_read_live_states_or_the_rest_api():
    asked: list = []

    async def rest(entity):
        asked.append(entity)
        people = [state("person.ana", "home"), state("person.luis", "not_home")]
        return people if entity is None else (state(entity, 21.5) if entity == "sensor.t" else {})

    facts = HomeFacts(None, rest)
    assert await facts.fact("home", {}) == {"someone_home": True, "who": ["ana"]}
    assert await facts.fact("entity", {"entity": "sensor.t"}) == {"state": "21.5"}
    assert await facts.fact("entity", {"entity": "sensor.gone"}) is None
    assert await facts.fact("entity", {"entity": "../api"}) is None
    w, _ = watch_of([])
    w.live, w.states = True, {"person.ana": state("person.ana", "not_home"), "climate.x": state("climate.x", "heat", current_temperature=19)}
    live = HomeFacts(w, rest)
    asked.clear()
    assert await live.fact("home", {}) == {"someone_home": False, "who": []}
    assert await live.fact("entity", {"entity": "climate.x", "attribute": "current_temperature"}) == {"state": "heat", "attribute": 19}
    assert asked == [], "while connected it reads nothing more"


class Clock:
    def __init__(self):
        self.t = T0

    def now(self):
        return self.t

    async def sleep(self, seconds):
        self.t += timedelta(seconds=seconds)
        await asyncio.sleep(0)


@pytest.mark.anyio
async def test_case_16_a_damp_living_room_turns_the_dehumidifier_on_and_its_own_call_starts_nothing(tmp_path):
    """A tinkerer: "Si la humedad pasa de 70 % media hora, enciende el deshumidificador"."""
    settings = server_settings(tmp_path, connectors_dir=tmp_path / "connectors")
    hosts = HostBook(settings.connectors_dir)
    hosts.add(HA)
    calls: list = []

    def handle(request: httpx.Request) -> httpx.Response:
        calls.append((request.method, request.url.path, json.loads(request.content) if request.content else None))
        # Home Assistant answers a service call with the states it changed, each with the call's context.
        return httpx.Response(200, json=[state("switch.dehumidifier", "on", "c-server")])

    async def resolver(host, port):
        return ["192.168.1.20"]

    echo = EchoBook(settings.routines.home.echo_keep, lambda url: url.startswith("http://ha.example:8123/"))
    tools = {e.tool.name: e for e in net_tools(5, 100_000, transport=httpx.MockTransport(handle), hosts=hosts, resolver=resolver, heard=echo.heard)}
    agent = AgentManifest(id="general", name="Medra", icon="bot", description="d", tools=["net_send"], grants=[Grant(tool="network:ha.example:8123:write", permission=Permission.ALLOW)])
    permission = lambda agent_id, entry, args: decide_entry(agent, entry, args)  # noqa: E731
    clock = Clock()
    book = RoutineBook(settings, now=clock.now)
    book.tools, book.permission = (lambda: tools), permission
    began: list = []

    async def begin(routine, message, ended):
        began.append(routine.name)
        return "r1"

    waker = Waker(settings, book, FakeRuns(), begin, lambda a: True, now=clock.now, steps=StepRunner(settings, lambda: tools, permission, now=clock.now, sleep=clock.sleep))
    dry = book.create(
        "general",
        RoutineChange(
            name="Deshumidificar",
            when=[{"kind": "home", "entity": "sensor.living_humidity", "above": 70, "for_min": 30}],
            steps=[Step(kind="call", tool="net_send", args={"url": "http://ha.example:8123/api/services/switch/turn_on", "method": "POST", "body": {"entity_id": "switch.dehumidifier", "note": "{{trigger.name}}: {{trigger.state}} %"}})],
        ),
    )
    book.create("general", RoutineChange(name="Aviso", prompt="Dime que se ha encendido.", when=[{"kind": "home", "entity": "switch.dehumidifier", "to": "on"}]))
    with pytest.raises(RoutineError, match="at most"):
        book.create("general", RoutineChange(name="Larga", prompt="x", when=[{"kind": "home", "entity": "sensor.x", "for_min": 100_000}]))
    watch = HomeWatch(settings, book.every, waker.fire, clock.now, echo)
    waker.heard_last = watch.last_for

    async def tick(minutes: float) -> None:
        clock.t = T0 + timedelta(minutes=minutes)
        for routine, detail in watch.due(clock.t):
            waker.fire(routine, detail)
        while waker._tasks:
            await asyncio.gather(*list(waker._tasks), return_exceptions=True)

    watch.handle({"id": 1, "type": "result", "success": True, "result": [state("sensor.living_humidity", 64), state("switch.dehumidifier", "off")]})
    clock.t = T0 + timedelta(minutes=1)
    watch.handle({"type": "event", "event": {"data": {"entity_id": "sensor.living_humidity", "new_state": state("sensor.living_humidity", 73)}}})
    await tick(20)
    assert calls == []
    await tick(31.1)
    [(method, path, body)] = calls
    assert path == "/api/services/switch/turn_on" and body == {"entity_id": "switch.dehumidifier", "note": "living humidity: 73 %"}
    [run] = RunStore(settings).every()
    assert run["state"] == "done" and run["routine"] == dry.id and run["trigger"]["state"] == "73"
    # Home Assistant tells of the switch turning on, with the server's own context: "Aviso" never starts.
    clock.t = T0 + timedelta(minutes=31.2)
    watch.handle({"type": "event", "event": {"data": {"entity_id": "switch.dehumidifier", "old_state": state("switch.dehumidifier", "off"), "new_state": state("switch.dehumidifier", "on", "c-server")}}})
    await tick(32)
    assert began == []
    # The person turns it off and on by hand: that one is theirs.
    watch.handle({"type": "event", "event": {"data": {"entity_id": "switch.dehumidifier", "new_state": state("switch.dehumidifier", "off", "c-hand")}}})
    watch.handle({"type": "event", "event": {"data": {"entity_id": "switch.dehumidifier", "new_state": state("switch.dehumidifier", "on", "c-hand")}}})
    await tick(40)
    assert began == ["Aviso"]
    rows = waker.log.rows()
    assert {r["name"] for r in rows} == {"Deshumidificar", "Aviso"} and all(r["trigger"]["event"] == "home" for r in rows)
    # "Probar con lo último" finds the change that started it.
    assert (await waker.try_last(dry))["trigger"]["detail"]["entity"] == "sensor.living_humidity"
