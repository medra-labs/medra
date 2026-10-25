"""Routines that start on a change at home, and the facts of the home (docs/PLATFORM.md, "Routines for many people").

The server listens to Home Assistant's websocket (`/api/websocket`) while some active routine has a `home` trigger,
connecting through the one network rule (net_rule.decide, the same connection, addresses and token as the REST calls).
`HomeWatch` keeps the last state of every entity and turns changes into starts:

- A `home` trigger matches a state (`matches`): it becomes `to`, goes above or below a number, or changes at all. It starts
  its routine when it begins to match, never again while it keeps matching.
- "For N minutes" (`for_min`): the start waits that long and happens only if it still matches then.
- Its own echo: Home Assistant gives each service call a context id, and a call's answer lists the states it changed with
  that id. Every `net_send` the server makes to Home Assistant tells `EchoBook` the ids it caused, and a change with one
  of them starts nothing. A change waits `routines.home.echo_wait_seconds` before it starts anything, so the answer has
  time to arrive.
- Reconnects: when the connection drops it connects again, waiting longer each time (`reconnect_seconds` doubling up to
  `reconnect_max_seconds`), reads every state again and compares it with the last one it knew, so a change missed in the
  gap still counts.

`HomeFacts` reads the `home` and `entity` facts: from the live states while connected, else through the REST API.
"""

import asyncio
import json
import logging
import re
from collections import deque
from collections.abc import Awaitable, Callable
from dataclasses import dataclass, field
from datetime import datetime, timedelta
from typing import Any, Protocol

from medra.net_rule import Connection, decide, parse, resolve

log = logging.getLogger("medra")

WEBSOCKET = "/api/websocket"
ENTITY = re.compile(r"^[a-z_]+\.[a-z0-9_]+$")
GET_STATES, SUBSCRIBE = 1, 2


class Socket(Protocol):
    async def send(self, message: str) -> None: ...

    async def recv(self) -> str | bytes: ...

    async def close(self) -> None: ...


def _number(value: Any) -> float | None:
    if isinstance(value, bool):
        return None
    try:
        return float(value)
    except (TypeError, ValueError):
        return None


def value_of(trigger: Any, state: dict[str, Any] | None) -> Any:
    """What a home trigger compares: the entity's state, or its `attribute`."""
    if not state:
        return None
    if trigger.attribute:
        return (state.get("attributes") or {}).get(trigger.attribute)
    return state.get("state")


def matches(trigger: Any, state: dict[str, Any] | None) -> bool:
    """Whether [state] is what [trigger] waits for: `to` (ignoring case), above and below (a number strictly beyond each),
    or any state at all when it names none. Unknown and unavailable never match a number."""
    value = value_of(trigger, state)
    if value is None:
        return False
    if trigger.to is not None:
        return str(value).strip().casefold() == trigger.to.strip().casefold()
    if trigger.above is None and trigger.below is None:
        return True
    number = _number(value)
    if number is None:
        return False
    return (trigger.above is None or number > trigger.above) and (trigger.below is None or number < trigger.below)


def context_of(state: dict[str, Any] | None) -> str | None:
    context = (state or {}).get("context")
    return str(context["id"]) if isinstance(context, dict) and context.get("id") else None


class EchoBook:
    """The context ids of the changes the server itself caused in Home Assistant, newest kept (`routines.home.echo_keep`).
    `heard` is told the answer of every call the server sends there; Home Assistant answers a service call with the states
    it changed, each with the call's context."""

    def __init__(self, keep: int, is_home: Callable[[str], bool]):
        self.ids: deque[str] = deque(maxlen=keep)
        self.is_home = is_home

    def heard(self, url: str, text: str) -> None:
        if not self.is_home(url):
            return
        try:
            answer = json.loads(text)
        except (TypeError, ValueError):
            return
        for state in answer if isinstance(answer, list) else [answer]:
            found = context_of(state) if isinstance(state, dict) else None
            if found and found not in self.ids:
                self.ids.append(found)

    def caused(self, context: str | None) -> bool:
        return context is not None and context in self.ids


@dataclass
class Pending:
    """A start waiting: until [at] (the echo wait, or "for N minutes"), for the change with [context]."""

    routine: str
    index: int
    at: datetime
    context: str | None
    detail: dict[str, str]
    heard: datetime


@dataclass
class HomeWatch:
    """Turns Home Assistant's changes into starts of the routines that watch them. [routines] gives every routine now;
    [fire] starts one for its trigger's detail (the waker); [connect] opens an authenticated socket (`connect_home`)."""

    settings: Any
    routines: Callable[[], list[Any]]
    fire: Callable[[Any, dict[str, str]], Any]
    now: Callable[[], datetime]
    echo: EchoBook
    connect: Callable[[], Awaitable[Socket]] | None = None
    connected: Callable[[], bool] = lambda: False
    sleep: Callable[[float], Awaitable[None]] = asyncio.sleep
    states: dict[str, dict[str, Any]] = field(default_factory=dict)
    matched: dict[tuple[str, int], bool] = field(default_factory=dict)
    pending: dict[tuple[str, int], Pending] = field(default_factory=dict)
    last: dict[str, tuple[datetime, dict[str, Any]]] = field(default_factory=dict)
    live: bool = False

    def watched(self) -> dict[str, list[tuple[Any, int, Any]]]:
        """Each entity some active routine starts on, with the routine and the index of its trigger (triggers_of)."""
        from medra.wake.routines import held
        from medra.wake.triggers import triggers_of

        out: dict[str, list[tuple[Any, int, Any]]] = {}
        for routine in self.routines():
            if held(routine, "event") is not None:
                continue
            for i, trigger in enumerate(triggers_of(routine)):
                if trigger.kind == "home" and trigger.entity:
                    out.setdefault(trigger.entity, []).append((routine, i, trigger))
        return out

    def _wait(self, trigger: Any) -> timedelta:
        h = self.settings.routines.home
        minutes = min(trigger.for_min or 0, h.for_max_minutes)
        return max(timedelta(seconds=h.echo_wait_seconds), timedelta(minutes=minutes))

    def changed(self, entity: str, old: dict[str, Any] | None, new: dict[str, Any] | None, now: datetime, watched: dict[str, list[tuple[Any, int, Any]]] | None = None) -> None:
        """A change of [entity] from [old] to [new]: each trigger that begins to match waits its time (`Pending`); one that
        stops matching drops its wait. A trigger with no condition waits on every change of state."""
        if new is not None:
            self.states[entity] = new
        for routine, index, trigger in (watched if watched is not None else self.watched()).get(entity, []):
            key = (routine.id, index)
            now_matches = matches(trigger, new)
            before = self.matched.get(key, matches(trigger, old))
            self.matched[key] = now_matches
            plain = trigger.to is None and trigger.above is None and trigger.below is None
            begins = (now_matches and value_of(trigger, new) != value_of(trigger, old)) if plain else (now_matches and not before)
            if begins:
                name = str(((new or {}).get("attributes") or {}).get("friendly_name") or entity)
                detail = {"entity": entity, "name": name, "state": str(value_of(trigger, new)), "from": "" if value_of(trigger, old) is None else str(value_of(trigger, old))}
                self.pending[key] = Pending(routine.id, index, now + self._wait(trigger), context_of(new), detail, now)
            elif not now_matches:
                self.pending.pop(key, None)

    def due(self, now: datetime) -> list[tuple[Any, dict[str, str]]]:
        """The starts whose wait is over: still matching, and not a change the server caused. Each is taken off."""
        watched = {(r.id, i): (r, t) for entries in self.watched().values() for r, i, t in entries}
        out = []
        for key, waiting in list(self.pending.items()):
            if now < waiting.at:
                continue
            del self.pending[key]
            found = watched.get(key)
            if found is None or not self.matched.get(key):
                continue
            if self.echo.caused(waiting.context):
                log.info("a change of %s at home came from the server itself; it starts nothing", waiting.detail.get("entity"))
                continue
            routine, _ = found
            self.last[routine.id] = (waiting.heard, {"kind": "event", "event": "home", "detail": waiting.detail})
            out.append((routine, waiting.detail))
        return out

    def resync(self, states: list[Any], now: datetime) -> None:
        """Every state, read when the connection opens: the first time it is the baseline (a trigger already matching starts
        nothing, but one with "for N minutes" counts from when the state last changed); after a gap, each state that differs
        from the last one known is a change."""
        watched = self.watched()
        first = not self.states
        for state in states:
            if not isinstance(state, dict) or not isinstance(state.get("entity_id"), str):
                continue
            entity = state["entity_id"]
            old = self.states.get(entity)
            if first or old is None:
                self.states[entity] = state
                for routine, index, trigger in watched.get(entity, []):
                    key = (routine.id, index)
                    self.matched[key] = matches(trigger, state)
                    if not (self.matched[key] and trigger.for_min):
                        continue
                    # Already matching: it starts once it has held N minutes from its last change, if that is still ahead.
                    try:
                        since = datetime.fromisoformat(str(state.get("last_changed")))
                    except ValueError:
                        since = now
                    at = since + self._wait(trigger)
                    if at > now:
                        name = str((state.get("attributes") or {}).get("friendly_name") or entity)
                        detail = {"entity": entity, "name": name, "state": str(value_of(trigger, state)), "from": ""}
                        self.pending[key] = Pending(routine.id, index, at, context_of(state), detail, since)
                continue
            if (old.get("state"), old.get("attributes")) != (state.get("state"), state.get("attributes")):
                self.changed(entity, old, state, now, watched)

    async def _fire_due(self) -> None:
        for routine, detail in self.due(self.now()):
            try:
                result = self.fire(routine, detail)
                if asyncio.iscoroutine(result):
                    await result
            except Exception:
                log.exception("starting a routine on a change at home failed")

    def handle(self, message: dict[str, Any]) -> None:
        """One message from the websocket: the answer with every state, or a state that changed."""
        now = self.now()
        if message.get("id") == GET_STATES and message.get("type") == "result" and message.get("success"):
            self.resync(message.get("result") or [], now)
        elif message.get("type") == "event":
            data = (message.get("event") or {}).get("data") or {}
            entity = data.get("entity_id")
            if isinstance(entity, str):
                self.changed(entity, data.get("old_state") or self.states.get(entity), data.get("new_state"), now)

    async def session(self) -> None:
        """One connection: every state, then every change, until it drops or nothing is watched any more."""
        if self.connect is None:
            return
        socket = await self.connect()
        try:
            await socket.send(json.dumps({"id": GET_STATES, "type": "get_states"}))
            await socket.send(json.dumps({"id": SUBSCRIBE, "type": "subscribe_events", "event_type": "state_changed"}))
            self.live = True
            while self.watched():
                try:
                    raw = await asyncio.wait_for(socket.recv(), timeout=self.settings.routines.home.tick_seconds)
                except TimeoutError:
                    raw = None
                if raw is not None:
                    try:
                        message = json.loads(raw)
                    except ValueError:
                        message = None
                    if isinstance(message, dict):
                        self.handle(message)
                await self._fire_due()
        finally:
            self.live = False
            try:
                await socket.close()
            except Exception:
                pass

    async def run(self) -> None:
        """Listens while it is on, Home Assistant is connected and some active routine watches it; connects again when
        the connection drops, waiting longer each time."""
        h = self.settings.routines.home
        wait = h.reconnect_seconds
        while True:
            if not h.on or not self.connected() or not self.watched():
                self.pending.clear()
                await self.sleep(h.tick_seconds)
                continue
            try:
                await self.session()
                wait = h.reconnect_seconds
            except asyncio.CancelledError:
                raise
            except Exception as error:
                log.info("the connection to Home Assistant dropped (%s); trying again in %g s", type(error).__name__, wait)
                await self._fire_due()
                await self.sleep(wait)
                wait = min(wait * 2, h.reconnect_max_seconds)

    def last_for(self, routine: Any) -> tuple[datetime, dict[str, Any]] | None:
        """The last change at home that started [routine], for "Probar con lo último"."""
        return self.last.get(routine.id)


def socket_target(connection: Connection, ips: list[str]) -> tuple[str, str, str | None]:
    """Where the websocket goes, by the one network rule: the URI (with the host's name, for the Host header), the checked
    address it connects to, and the name for TLS. ValueError when the rule refuses it."""
    host = f"[{connection.host}]" if ":" in connection.host else connection.host
    base = f"{connection.scheme}://{host}:{connection.port}"
    allowed = connection.model_copy(update={"path_prefixes": [*connection.path_prefixes, WEBSOCKET]})
    verdict = decide("GET", base + WEBSOCKET, allowed, ips)
    if not verdict.allowed or verdict.ip is None:
        raise ValueError(verdict.reason)
    return f"{'wss' if connection.scheme == 'https' else 'ws'}://{host}:{connection.port}{WEBSOCKET}", verdict.ip, connection.host if connection.scheme == "https" else None


def connector(settings: Any, resolver: Callable[[str, int], Awaitable[list[str]]] | None = None) -> Callable[[], Awaitable[Socket]]:
    """Opens an authenticated websocket to the person's Home Assistant: its connection and token as the REST calls have
    them, through the one network rule."""

    async def connect() -> Socket:
        from websockets.asyncio.client import connect as open_socket

        from medra.connector_auth import Vault
        from medra.home_assistant import the_connection, token_of

        connection = the_connection(settings)
        if connection is None or not connection.headers:
            raise ConnectionError("Home Assistant is not connected")
        token = token_of(Vault(settings).host_headers(connection.headers))
        if not token:
            raise ConnectionError("Home Assistant has no token")
        target = parse(f"{connection.scheme}://{connection.host}:{connection.port}/")
        ips = [connection.host] if target is not None and target.literal else await (resolver or resolve)(connection.host, connection.port)
        uri, ip, server_name = socket_target(connection, ips)
        ha = settings.home_assistant
        extra: dict[str, Any] = {"server_hostname": server_name} if server_name else {}
        socket = await open_socket(uri, host=ip, port=connection.port, proxy=None, open_timeout=ha.check_timeout_seconds, max_size=ha.max_bytes, **extra)
        hello = json.loads(await socket.recv())
        if hello.get("type") != "auth_required":
            await socket.close()
            raise ConnectionError("the address did not answer as Home Assistant does")
        await socket.send(json.dumps({"type": "auth", "access_token": token}))
        said = json.loads(await socket.recv())
        if said.get("type") != "auth_ok":
            await socket.close()
            raise ConnectionError("Home Assistant did not take the token")
        return socket

    return connect


@dataclass
class HomeFacts:
    """The `home` and `entity` facts (wake/facts.py): from the live states while the watch is connected, else through
    Home Assistant's REST API ([states]: one entity's state, or every state when given None)."""

    watch: HomeWatch | None
    states: Callable[[str | None], Awaitable[Any]]

    async def _all(self) -> list[dict[str, Any]]:
        if self.watch is not None and self.watch.live and self.watch.states:
            return list(self.watch.states.values())
        found = await self.states(None)
        return found if isinstance(found, list) else []

    async def _one(self, entity: str) -> dict[str, Any] | None:
        if self.watch is not None and self.watch.live and entity in self.watch.states:
            return self.watch.states[entity]
        found = await self.states(entity)
        return found if isinstance(found, dict) and found else None

    async def fact(self, fact: str, args: dict[str, Any]) -> dict[str, Any] | None:
        if fact == "entity":
            entity = str(args.get("entity") or "")
            if not ENTITY.match(entity):
                return None
            state = await self._one(entity)
            if state is None or state.get("state") in (None, "unavailable", "unknown"):
                return None
            out: dict[str, Any] = {"state": state.get("state")}
            if args.get("attribute"):
                out["attribute"] = (state.get("attributes") or {}).get(str(args["attribute"]))
            return out
        if fact == "home":
            people = [s for s in await self._all() if str(s.get("entity_id", "")).startswith("person.")]
            if not people:
                return None
            who = [str((s.get("attributes") or {}).get("friendly_name") or s["entity_id"]) for s in people if s.get("state") == "home"]
            return {"someone_home": bool(who), "who": who}
        return None
