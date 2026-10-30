"""The person's Home Assistant as one of their own hosts (docs/PLATFORM.md, "Home Assistant" and "Connections").

The person gives the address and a long-lived token. Medra resolves the address, takes it as on the home network when
every address it resolves to is in the home ranges (net_rule.PRIVATE) and as on the internet when every one is global,
checks the token with `GET /api/` and `GET /api/config` through the one network rule, and only then keeps:
- the token, once, in the encrypted vault as the connection's `Authorization` header;
- a connection in `hosts.json` (`home_assistant.connection_name`) whose paths are `prefixes(settings)`: the states and
  the services of the domains the settings name, never one in `home_assistant.never_domains`.
Agents and a routine's steps then reach the REST API with net_fetch and net_send (services/skills/home-assistant). The
Home Assistant MCP connector on the same address uses the same token when it has none of its own (`shared_token`).

`entities` lists what the person can pick by name ("Luz del dormitorio"), kept for `entities_cache_seconds`. `discover`
looks for Home Assistant on the local network with one mDNS question, when `home_assistant.discovery` is on.

The token never goes back in an answer or into the log: errors say what happened in Medra's words, and what Home
Assistant answers goes through the rule's mask.
"""

import asyncio
import ipaddress
import json
import re
import logging
import socket
import struct
import time
from collections.abc import Awaitable, Callable
from dataclasses import dataclass
from typing import TYPE_CHECKING, Any

import httpx
from fastapi import Depends, FastAPI, HTTPException
from pydantic import BaseModel, Field

from medra.connector_auth import SignInNeeded, Vault
from medra.net_rule import PRIVATE, Connection, HostBook, Net, Resolver, address_refused, parse, resolve, same_place
from medra.settings import Connector, Settings

if TYPE_CHECKING:
    from medra.connectors import Connectors

log = logging.getLogger(__name__)

KIND = "home_assistant"
SERVICES = "/api/services/"
ENTITY_ID = re.compile(r"^[a-z_]+\.[a-z0-9_]+$")


class HomeError(Exception):
    """Why Home Assistant was not connected, with a reason the phone can act on."""

    def __init__(self, reason: str, message: str):
        super().__init__(message)
        self.reason = reason


# --- the pure parts ---------------------------------------------------------------------------------------------------


def prefixes(settings: Settings) -> list[str]:
    """The one rule for the paths a Home Assistant connection may reach: the read paths, then `/api/services/<domain>/` for
    each domain the settings name that is not one it never calls. tests/test_home_assistant.py walks it as a table."""
    never = {d.strip().lower() for d in settings.home_assistant.never_domains}
    domains = [d.strip().lower() for d in settings.home_assistant.service_domains]
    shown = [d for d in dict.fromkeys(domains) if d and d.replace("_", "").isalnum() and d not in never]
    return [*settings.home_assistant.read_paths, *(f"{SERVICES}{d}/" for d in shown)]


def place_of(ips: list[str]) -> bool:
    """Whether addresses a name resolved to are on the home network (True) or on the internet (False). HomeError when they
    do not resolve, mix the two, or one is never reached (link-local, multicast, IPv4 written as IPv6)."""
    if not ips:
        raise HomeError("unreachable", "The address does not resolve.")
    home = []
    for ip in ips:
        if (why := address_refused(ip, private=True)) is not None:
            raise HomeError("refused_address", why)
        address = ipaddress.ip_address(ip)
        home.append(any(address in n for n in PRIVATE if n.version == address.version) and not address.is_global)
    if all(home):
        return True
    if not any(home):
        return False
    raise HomeError("refused_address", "The address resolves both to the home network and to the internet.")


def origin(url: str) -> str:
    """[url] as an origin, scheme, host and port: a path the person pasted (…/api/mcp) is dropped."""
    text = url.strip()
    if "://" not in text:
        text = "http://" + text
    target = parse(text)
    if target is None:
        raise HomeError("invalid", "The address must be http or https, with a plain host and no credentials.")
    host = f"[{target.host}]" if ":" in target.host else target.host
    return f"{target.scheme}://{host}:{target.port}"


def entity_rows(states: Any, limit: int) -> list[dict[str, Any]]:
    """The entities in Home Assistant's `/api/states` answer, by the name the person knows them by."""
    rows = []
    for item in states if isinstance(states, list) else []:
        if not isinstance(item, dict) or not isinstance(item.get("entity_id"), str) or "." not in item["entity_id"]:
            continue
        attributes = item.get("attributes") if isinstance(item.get("attributes"), dict) else {}
        name = attributes.get("friendly_name")
        entity = item["entity_id"]
        row = {"entity_id": entity, "name": name if isinstance(name, str) and name.strip() else entity, "domain": entity.split(".", 1)[0], "state": str(item.get("state", ""))}
        # A sensor's unit and device class, when it has them, so a reading can be shown and picked by what it measures.
        for key, attribute in (("unit", "unit_of_measurement"), ("device_class", "device_class")):
            if isinstance(attributes.get(attribute), str) and attributes[attribute].strip():
                row[key] = attributes[attribute].strip()
        rows.append(row)
    rows.sort(key=lambda r: (r["name"].casefold(), r["entity_id"]))
    return rows[:limit]


def bearer(token: str) -> dict[str, str]:
    return {"Authorization": f"Bearer {token}"}


def token_of(headers: dict[str, str]) -> str | None:
    value = next((v for k, v in headers.items() if k.lower() == "authorization"), "")
    return value.split(" ", 1)[1] if value.lower().startswith("bearer ") and " " in value else None



def the_connection(settings: Settings) -> Connection | None:
    return next((c for c in HostBook(settings.connectors_dir).all() if c.name == settings.home_assistant.connection_name), None)


def shared_token(settings: Settings, vault: Vault, connector: Connector | None) -> str | None:
    """The Home Assistant token for [connector], when it is a Home Assistant MCP connector at the same scheme, host and
    port as the connection and `home_assistant.share_token` is on. None otherwise: a token never goes to another host."""
    if connector is None or not settings.home_assistant.share_token or KIND not in (connector.kind, connector.catalog):
        return None
    connection = the_connection(settings)
    if connection is None or not connection.headers or not same_place(connection, connector.url):
        return None
    try:
        return token_of(vault.host_headers(connection.headers))
    except SignInNeeded:
        return None


# --- talking to Home Assistant ----------------------------------------------------------------------------------------


class OneHost(HostBook):
    """A book with one connection, kept nowhere: the address being checked before anything is kept."""

    def __init__(self, connection: Connection):
        self.only = connection

    def all(self) -> list[Connection]:
        return [self.only]


@dataclass
class Home:
    settings: Settings
    resolver: Resolver | None = None
    transport: httpx.AsyncBaseTransport | None = None
    # What the mDNS question is sent with: the question, how long to listen; the answers, or None without multicast.
    ask_network: Callable[[bytes, float], Awaitable[list[bytes] | None]] | None = None

    def __post_init__(self) -> None:
        self._cache: tuple[tuple[Any, ...], float, list[dict[str, Any]]] | None = None

    def _net(self, hosts: HostBook, vault: Callable[[str], dict[str, str]]) -> Net:
        ha = self.settings.home_assistant
        return Net(ha.check_timeout_seconds, ha.max_bytes, self.settings.net_send_max_body_bytes, self.settings.net_mask_min_chars, hosts=hosts, vault=vault, resolver=self.resolver, transport=self.transport)

    async def check(self, url: str, token: str) -> tuple[Connection, dict[str, Any]]:
        """The connection [url] would be, and what Home Assistant says about itself, asked with [token]. HomeError when
        the address is not one Medra reaches, Home Assistant refuses the token, or it is not Home Assistant."""
        base = origin(url)
        target = parse(base)
        assert target is not None
        ips = [target.host] if target.literal else await (self.resolver or resolve)(target.host, target.port)
        private = place_of(ips)
        if target.scheme == "http" and not private:
            raise HomeError("public_http", "This address is on the internet; give its https address. Plain http only goes to the home network.")
        name = self.settings.home_assistant.connection_name
        probe = Connection(name=name, scheme=target.scheme, host=target.host, port=target.port, private=private, path_prefixes=["/api/"], headers=name, title=self.settings.home_assistant.title or None)
        net = self._net(OneHost(probe), lambda ref: bearer(token))
        first = await net.exchange("GET", base + "/api/")
        if first.status in (401, 403):
            raise HomeError("refused", "Home Assistant did not take the token.")
        if first.status is None:
            raise HomeError("unreachable", f"Home Assistant could not be reached: {first.text}")
        if first.status != 200 or "message" not in _json(first.text, {}):
            raise HomeError("not_home_assistant", f"The address answered {first.status}, not as Home Assistant does.")
        second = await net.exchange("GET", base + "/api/config")
        config = _json(second.text, {}) if second.status == 200 else {}
        about = {k: config[k] for k in ("location_name", "version") if isinstance(config.get(k), str)}
        kept = probe.model_copy(update={"path_prefixes": prefixes(self.settings)})
        return kept, about

    def forget_cache(self) -> None:
        self._cache = None

    async def states(self, entity: str | None = None) -> Any:
        """One entity's state (`GET /api/states/<entity>`), or every state, through the kept connection: what a routine's
        `home` and `entity` facts read when the server is not listening (wake/home.py). None when it cannot be read."""
        connection = the_connection(self.settings)
        if connection is None or (entity is not None and not ENTITY_ID.match(entity)):
            return None
        net = self._net(HostBook(self.settings.connectors_dir), Vault(self.settings).host_headers)
        path = "/api/states" + (f"/{entity}" if entity else "")
        reply = await net.exchange("GET", f"{connection.scheme}://{_host(connection.host)}:{connection.port}{path}")
        if reply.status != 200:
            return None
        return _json(reply.text, {} if entity else [])

    async def call(self, domain: str, service: str, data: dict[str, Any]) -> tuple[int | None, str]:
        """Calls [domain].[service] with [data] through the kept connection and the one network rule, which only lets
        through the domains `prefixes` allows: the status (None when nothing came back) and what came back, masked."""
        connection = the_connection(self.settings)
        if connection is None:
            return None, "Home Assistant is not connected."
        if not domain.replace("_", "").isalnum() or not service.replace("_", "").isalnum():
            return None, "That is not a Home Assistant service."
        net = self._net(HostBook(self.settings.connectors_dir), Vault(self.settings).host_headers)
        reply = await net.exchange("POST", f"{connection.scheme}://{_host(connection.host)}:{connection.port}{SERVICES}{domain}/{service}", data)
        return reply.status, str(reply.text)

    async def entities(self, domains: list[str]) -> list[dict[str, Any]]:
        """The person's entities by name, from `GET /api/states` through the kept connection."""
        connection = the_connection(self.settings)
        if connection is None:
            raise HomeError("not_connected", "Home Assistant is not connected.")
        key = (connection.scheme, connection.host, connection.port, connection.headers)
        ha = self.settings.home_assistant
        if self._cache is None or self._cache[0] != key or time.monotonic() - self._cache[1] > ha.entities_cache_seconds:
            vault = Vault(self.settings)
            net = self._net(HostBook(self.settings.connectors_dir), vault.host_headers)
            reply = await net.exchange("GET", f"{connection.scheme}://{_host(connection.host)}:{connection.port}/api/states")
            if reply.status in (401, 403):
                raise HomeError("refused", "Home Assistant did not take the token.")
            if reply.status != 200:
                raise HomeError("unreachable", reply.text if reply.status is None else f"Home Assistant answered {reply.status}.")
            self._cache = (key, time.monotonic(), entity_rows(_json(reply.text, []), ha.max_entities))
        rows = self._cache[2]
        wanted = {d.strip().lower() for d in domains if d.strip()}
        return [r for r in rows if r["domain"] in wanted] if wanted else list(rows)

    async def discover(self) -> list[dict[str, Any]] | None:
        """The Home Assistants that answered on the local network, or None when this server cannot ask by multicast."""
        ha = self.settings.home_assistant
        answers = await (self.ask_network or multicast)(mdns_question(ha.discovery_service), ha.discovery_seconds)
        if answers is None:
            return None
        found: dict[str, dict[str, Any]] = {}
        for packet in answers:
            try:
                for row in announced(packet, ha.discovery_service):
                    found.setdefault(row["url"], row)
            except (ValueError, IndexError, struct.error):
                continue
        return sorted(found.values(), key=lambda r: r["url"])


def _host(host: str) -> str:
    return f"[{host}]" if ":" in host else host


def _json(text: str, empty: Any) -> Any:
    try:
        value = json.loads(text)
    except ValueError:
        return empty
    return value if isinstance(value, type(empty)) else empty


# --- mDNS, best effort ------------------------------------------------------------------------------------------------

MDNS = ("224.0.0.251", 5353)
PTR, TXT, SRV, A = 12, 16, 33, 1


def mdns_question(service: str) -> bytes:
    """One mDNS question for [service]'s instances (PTR), asking for the answer back to the asking port (RFC 6762, 5.4)."""
    name = b"".join(bytes([len(p)]) + p.encode() for p in service.strip(".").split(".")) + b"\0"
    return struct.pack("!6H", 0, 0, 1, 0, 0, 0) + name + struct.pack("!HH", PTR, 0x8001)


def _name(data: bytes, at: int) -> tuple[str, int]:
    labels: list[str] = []
    end = None
    for _ in range(128):
        length = data[at]
        if length & 0xC0 == 0xC0:
            end = at + 2 if end is None else end
            at = ((length & 0x3F) << 8) | data[at + 1]
            continue
        if length == 0:
            return ".".join(labels), end if end is not None else at + 1
        labels.append(data[at + 1 : at + 1 + length].decode(errors="replace"))
        at += 1 + length
    raise ValueError("a name that does not end")


def announced(packet: bytes, service: str) -> list[dict[str, Any]]:
    """The Home Assistants an mDNS answer announces: an address to offer (its internal or base URL, else its host and
    port) and the name it gives itself. Nothing is connected from here; the person picks one and gives a token."""
    _, _, questions, answers, authority, extra = struct.unpack("!6H", packet[:12])
    at = 12
    for _ in range(questions):
        _, at = _name(packet, at)
        at += 4
    ptr: list[str] = []
    srv: dict[str, tuple[str, int]] = {}
    txt: dict[str, dict[str, str]] = {}
    ips: dict[str, str] = {}
    for _ in range(answers + authority + extra):
        owner, at = _name(packet, at)
        kind, _, _, length = struct.unpack("!HHIH", packet[at : at + 10])
        at += 10
        body = packet[at : at + length]
        if kind == PTR and owner.lower() == service.strip(".").lower():
            ptr.append(_name(packet, at)[0])
        elif kind == SRV:
            srv[owner] = (_name(packet, at + 6)[0], struct.unpack("!H", body[4:6])[0])
        elif kind == TXT:
            pairs, i = {}, 0
            while i < len(body):
                size = body[i]
                key, _, value = body[i + 1 : i + 1 + size].decode(errors="replace").partition("=")
                pairs[key] = value
                i += 1 + size
            txt[owner] = pairs
        elif kind == A and length == 4:
            ips[owner] = socket.inet_ntoa(body)
        at += length
    out = []
    for instance in dict.fromkeys(ptr):
        about = txt.get(instance, {})
        url = about.get("internal_url") or about.get("base_url")
        if not url and instance in srv:
            host, port = srv[instance]
            url = f"http://{ips.get(host, host)}:{port}"
        if not url:
            continue
        try:
            url = origin(url)
        except HomeError:
            continue
        out.append({"url": url, "name": about.get("location_name") or instance.split(".", 1)[0], "version": about.get("version")})
    return out


async def multicast(question: bytes, seconds: float) -> list[bytes] | None:
    """Sends [question] to the mDNS group from a port of its own and collects what comes back for [seconds]. None when
    the server cannot send to the group (no multicast route)."""

    def ask() -> list[bytes] | None:
        got: list[bytes] = []
        try:
            with socket.socket(socket.AF_INET, socket.SOCK_DGRAM, socket.IPPROTO_UDP) as sock:
                sock.setsockopt(socket.IPPROTO_IP, socket.IP_MULTICAST_TTL, 255)
                sock.sendto(question, MDNS)
                deadline = time.monotonic() + seconds
                while (left := deadline - time.monotonic()) > 0:
                    sock.settimeout(left)
                    try:
                        data, _ = sock.recvfrom(9000)
                    except TimeoutError:
                        break
                    got.append(data)
        except OSError:
            return None
        return got

    return await asyncio.to_thread(ask)


# --- what the phone reads and changes ---------------------------------------------------------------------------------


class HomeConnect(BaseModel):
    url: str = Field(max_length=2048, description="Where the server reaches Home Assistant, such as http://homeassistant.local:8123.")
    # The long-lived token. Left out, the one kept before is used again (to change only the address).
    token: str | None = Field(default=None, max_length=4096)


def add_home_assistant_routes(app: FastAPI, home: Home, authorize: Callable[..., Awaitable[None]], connectors: "Connectors | None" = None) -> None:
    settings = home.settings

    def sharing() -> list[str]:
        if connectors is None:
            return []
        vault = Vault(settings)
        return sorted(n for n, live in connectors.live.items() if not connectors.own_values(n).get("token") and shared_token(settings, vault, live.config))

    def state() -> dict[str, Any]:
        connection = the_connection(settings)
        if connection is None:
            return {"connected": False}
        try:
            kept = bool(connection.headers and token_of(Vault(settings).host_headers(connection.headers)))
        except SignInNeeded:
            kept = False
        return {
            "connected": True,
            "name": connection.name,
            "url": f"{connection.scheme}://{_host(connection.host)}:{connection.port}",
            "private": connection.private,
            "path_prefixes": connection.path_prefixes,
            "token": kept,
            "shared_with": sharing(),
        }

    def failed(error: HomeError, status: int = 400) -> HTTPException:
        return HTTPException(status, {"reason": error.reason, "message": str(error)})

    async def restart_sharers() -> None:
        if connectors is None:
            return
        for name in sharing():
            if connectors.enabled(name):
                try:
                    await connectors.reconnect(name)
                except Exception as error:  # the connection is kept either way; the connector says its own state
                    log.info("the Home Assistant connector %s did not start again: %s", name, type(error).__name__)

    @app.get("/home-assistant", dependencies=[Depends(authorize)])
    async def home_state() -> dict[str, Any]:
        return state()

    @app.post("/home-assistant", dependencies=[Depends(authorize)])
    async def connect(request: HomeConnect) -> dict[str, Any]:
        vault = Vault(settings)
        name = settings.home_assistant.connection_name
        token = (request.token or "").strip()
        if not token:
            before = the_connection(settings)
            try:
                # The token kept is used again only at the address it was given for (net_rule.same_place).
                moved = not same_place(before, origin(request.url))
            except HomeError as error:
                raise failed(error) from None
            try:
                token = (token_of(vault.host_headers(before.headers)) or "") if before and before.headers and not moved else ""
            except SignInNeeded:
                token = ""
            if not token and before is not None and moved:
                raise failed(HomeError("missing", "A new address needs the token again: give the long-lived token from your Home Assistant profile."))
        if not token:
            raise failed(HomeError("missing", "Give the long-lived token from your Home Assistant profile."))
        if any(c in token for c in "\r\n\t ") or not token.isprintable():
            raise failed(HomeError("invalid", "The token has spaces or line breaks; paste it again."))
        try:
            connection, about = await home.check(request.url, token)
        except HomeError as error:
            log.info("Home Assistant was not connected: %s", error.reason)
            raise failed(error) from None
        book = HostBook(settings.connectors_dir)
        clash = next((c for c in book.all() if c.name != name and (c.scheme, c.host, c.port) == (connection.scheme, connection.host, connection.port)), None)
        if clash is not None:
            raise failed(HomeError("taken", f"The address is already the connection {clash.name}."), 409)
        try:
            vault.keep_host_headers(name, bearer(token))
        except SignInNeeded as error:
            raise failed(HomeError("no_key", str(error))) from None
        book.add(connection)
        home.forget_cache()
        # Read back: what the phone shows is what the server now holds.
        now = state()
        held = the_connection(settings)
        if held != connection or not now.get("token"):
            raise failed(HomeError("not_kept", "The connection was not kept."), 500)
        await restart_sharers()
        log.info("Home Assistant connected at %s", now["url"])
        return {**state(), "home": about}

    @app.delete("/home-assistant", dependencies=[Depends(authorize)])
    async def disconnect() -> dict[str, Any]:
        name = settings.home_assistant.connection_name
        # The connectors that use its token, found while it is still there: once it is gone none of them shares it, and
        # each must start again without it.
        sharers = sharing()
        gone = HostBook(settings.connectors_dir).remove(name)
        if gone is None:
            raise HTTPException(404, {"reason": "not_connected", "message": "Home Assistant is not connected."})
        if gone.headers:
            try:
                Vault(settings).forget_host_headers(gone.headers)
            except SignInNeeded:
                pass
        home.forget_cache()
        now = state()
        if now["connected"]:
            raise HTTPException(500, {"reason": "not_kept", "message": "The connection is still there."})
        if connectors is not None:
            for connector in sharers:
                if connectors.enabled(connector):
                    try:
                        await connectors.reconnect(connector)
                    except Exception:  # it says its own state: now it needs a token
                        pass
        return now

    @app.get("/home-assistant/entities", dependencies=[Depends(authorize)])
    async def entities(domain: str | None = None) -> list[dict[str, Any]]:
        """The entities by name, for the phone to pick one; `domain=light,switch` keeps those."""
        try:
            return await home.entities((domain or "").split(","))
        except HomeError as error:
            raise failed(error, 404 if error.reason == "not_connected" else 502) from None

    @app.get("/home-assistant/discover", dependencies=[Depends(authorize)])
    async def discover() -> dict[str, Any]:
        """The Home Assistants announced on the local network, to offer one's address. `multicast` false: this server
        cannot look (it then finds nothing, and the person types the address)."""
        if not settings.home_assistant.discovery:
            return {"on": False, "multicast": False, "found": []}
        found = await home.discover()
        return {"on": True, "multicast": found is not None, "found": found or []}

