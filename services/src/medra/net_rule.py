"""The one rule for every request the server makes to an address someone named: `net_fetch`, `net_send`, an app's
`medra.fetch` (which runs `net_fetch`) and, later, a routine's steps (docs/PLATFORM.md, "Network, one rule").

- `decide(method, url, connection, resolved_ips) -> Verdict` is pure: the address, the method, the person's connection
  for that host (or None) and what its name resolved to now. tests/test_net_rule.py walks it as a table.
- A connection (`HostBook`, kept in `connectors_dir/hosts.json`) is one of the person's own hosts: an exact scheme, host
  and port, whether it is on the private network, the paths it may reach and a reference to its headers in the encrypted
  vault (connector_auth.Vault). Without one, only https on port 443 to addresses on the internet.
- Grants: `network:<place>` reads (GET, HEAD) and `network:<place>:write` changes (POST, PUT, PATCH, DELETE). The
  place is the host for https on 443 and the host with its port anywhere else (`place_of`).
- `Net.call` resolves the name on every call, checks every address, connects to the checked one with the original name
  for SNI and Host (so a second answer from DNS cannot point it elsewhere), follows no redirect, keeps to the size and
  time limits and masks a secret the host echoes back.
"""

import asyncio
import ipaddress
import json
import re
import socket
from collections.abc import Awaitable, Callable
from dataclasses import dataclass
from pathlib import Path
from typing import Any
from urllib.parse import urlsplit

import httpx
from pydantic import BaseModel, Field, field_validator

from medra.atomic import write_atomic
from medra.harness.manifest import NETWORK
from medra.tools.registry import Failed

READ = frozenset({"GET", "HEAD"})
WRITE = frozenset({"POST", "PUT", "PATCH", "DELETE"})
WRITE_GRANT = ":write"  # network:<host>:write, the grant to change something on a host
DEFAULT_PORT = {"https": 443, "http": 80}
NOT_HTTPS = "The address must be https, with no port and no credentials."
# The ranges a connection marked private may reach: RFC 1918, the tailnet's shared space (100.64.0.0/10) and loopback.
PRIVATE = tuple(ipaddress.ip_network(n) for n in ("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "100.64.0.0/10", "127.0.0.0/8", "::1/128"))
# NAT64 (RFC 6052, RFC 8215): IPv6 addresses that a gateway turns into IPv4 ones. The well-known prefix holds the IPv4
# address in its last 32 bits; the local-use prefix places it as each network decides, so it is never reached.
NAT64 = ipaddress.ip_network("64:ff9b::/96")
NAT64_LOCAL = ipaddress.ip_network("64:ff9b:1::/48")
HOST = re.compile(r"^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)*$")
NUMERIC_LABEL = re.compile(r"^(0x[0-9a-f]*|[0-9]+)$")
# Ways to step outside a path prefix once the server at the other end decodes the path.
ESCAPES = re.compile(r"(^|/)\.\.?(/|$)|%2e|%2f|%5c|\\", re.IGNORECASE)


@dataclass(frozen=True)
class Verdict:
    """Whether a request may go out, why not when it may not, the grant it needs and the address it connects to."""

    allowed: bool
    reason: str = ""
    grant: str | None = None
    ip: str | None = None


@dataclass(frozen=True)
class Target:
    scheme: str
    host: str
    port: int
    path: str
    literal: bool


class Connection(BaseModel):
    """One of the person's own hosts. [headers] names the entry in the vault whose headers are added to each request."""

    name: str = Field(pattern=r"^[a-z0-9][a-z0-9_-]{0,63}$")
    scheme: str = Field(pattern=r"^https?$")
    host: str
    port: int = Field(ge=1, le=65535)
    private: bool = False
    path_prefixes: list[str] = Field(default_factory=list)
    headers: str | None = None
    # The name the person knows it by ("Home Assistant"), for the lines that name it. Unset, its host name.
    title: str | None = Field(default=None, max_length=80)

    @field_validator("host")
    @classmethod
    def _host(cls, value: str) -> str:
        value = value.lower()
        if parse_host(value) is None:
            raise ValueError("not a host name or a plain IP address")
        return value

    @field_validator("path_prefixes")
    @classmethod
    def _prefixes(cls, value: list[str]) -> list[str]:
        for prefix in value:
            if not prefix.startswith("/") or ESCAPES.search(prefix):
                raise ValueError(f"{prefix} is not a plain path")
        return value

    def matches(self, target: Target) -> bool:
        return (self.scheme, self.host, self.port) == (target.scheme, target.host, target.port)


def same_place(connection: Connection | None, url: str | None) -> bool:
    """Whether [connection] is at [url]'s scheme, host and port. The one rule for where a connection's headers (a token)
    go: they were given for one place, so they reach a connector only at that place, and a connection moved to a new
    scheme, host or port drops them and asks for them again."""
    target = parse(url or "")
    return connection is not None and target is not None and connection.matches(target)


def parse_host(host: str) -> tuple[str, bool] | None:
    """[host] as it is compared and whether it is an IP address. None for anything ambiguous: a number that is not a
    plain dotted IPv4 (2130706433, 0177.0.0.1, 0x7f.1), or characters a name does not have."""
    try:
        return str(ipaddress.ip_address(host)), True
    except ValueError:
        pass
    labels = host.split(".")
    if all(NUMERIC_LABEL.match(label) for label in labels if label):
        return None
    return (host, False) if HOST.match(host) else None


def parse(url: str) -> Target | None:
    """The parts of [url] the rule reads, or None when it is not a plain http(s) address: credentials, a bad port, an
    ambiguous host."""
    try:
        parts = urlsplit(url)
        port = parts.port
    except ValueError:
        return None
    if parts.scheme not in DEFAULT_PORT or "@" in parts.netloc or not parts.hostname:
        return None
    host = parse_host(parts.hostname.lower())
    if host is None:
        return None
    return Target(parts.scheme, host[0], port or DEFAULT_PORT[parts.scheme], parts.path or "/", host[1])


def place_of(scheme: str, host: str, port: int) -> str:
    """What a grant names of an address: the host alone for https on 443 (the internet, as an app declares it), the host
    and its port anywhere else, so a Siempre for one of the person's hosts covers that port only, never another service
    on the same machine with its own headers (`ha.example:8123`, `[fd00::1]:8123`)."""
    if (scheme, port) == ("https", DEFAULT_PORT["https"]):
        return host
    return f"[{host}]:{port}" if ":" in host else f"{host}:{port}"


PLACE = re.compile(r"^(?:\[(?P<v6>[0-9a-f:.]+)\]|(?P<host>[^\[\]:]+))(?::(?P<port>[0-9]{1,5}))?$")
# A place an app may declare without a port is a name on the internet, such as api.open-meteo.com: a dotted name ending
# in letters. With a port it may be any host the rule reads (a name, an IPv4 address, an IPv6 address in brackets).
PUBLIC_NAME = re.compile(r"^(?=.{1,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,63}$")


def declared_place(text: str) -> str | None:
    """The one rule for a place an app declares to reach (`network:<place>`, `network:<place>:write`), written as the grant
    a call there needs (`place_of`), or None when it is not one. `api.open-meteo.com` is https on 443; `ha.local:8123`,
    `192.168.1.20:8123` and `[fd00::1]:8123` are one port of one of the person's hosts, reached through a connection;
    port 443 written out is the host alone. tests/test_net_rule.py walks it over every kind of host, with and without a
    port."""
    found = PLACE.match(text.strip().lower())
    if found is None:
        return None
    raw = found.group("v6") or found.group("host") or ""
    host = parse_host(raw)
    if host is None or (found.group("v6") is not None and ":" not in host[0]):
        return None  # brackets hold an IPv6 address and nothing else
    port = found.group("port")
    if port is None:
        return host[0] if not host[1] and PUBLIC_NAME.match(host[0]) else None
    number = int(port)
    if not 1 <= number <= 65535 or port != str(number):
        return None
    return place_of("https", host[0], number)


def place_of_url(url: str) -> str | None:
    """What a grant names of [url] (`place_of`), or None when the rule cannot read it."""
    target = parse(url)
    return place_of(target.scheme, target.host, target.port) if target else None


def shown_place(url: str, connection: "Connection | None") -> str:
    """How a step or a question names the place [url] reaches, for the person: the connection's title ("Home Assistant"),
    else the host's name, else (a bare address) the connection's name. Never a raw IP when there is a name for it."""
    target = parse(url)
    if connection is not None and connection.title:
        return connection.title
    if target is not None and not target.literal:
        return target.host
    if connection is not None:
        return connection.name.replace("_", " ")
    return target.host if target is not None else url


def grant_for(method: str, target: Target) -> str:
    place = place_of(target.scheme, target.host, target.port)
    return f"{NETWORK}{place}{WRITE_GRANT}" if method.upper() in WRITE else f"{NETWORK}{place}"


def grant_moves(names: list[str], connections: list[Connection]) -> dict[str, str]:
    """The grants among [names] made before a grant named the port, each with the one it is now. A grant for a host
    (`network:<host>`, `network:<host>:write`) moves to the one connection the person has on that host away from https
    on 443; on a host with none it stays as it is (it is the internet's), and on a host with two or more nobody can tell
    which one the person meant, so it stays and the next call there asks again."""
    out = {}
    for name in names:
        if not name.startswith(NETWORK):
            continue
        rest = name[len(NETWORK) :]
        write = rest.endswith(WRITE_GRANT)
        host = rest.removesuffix(WRITE_GRANT)
        if ":" in host or "[" in host:
            continue  # it names a port already, or it is an IPv6 address, which only ever came with one
        places = [c for c in connections if c.host == host and place_of(c.scheme, c.host, c.port) != host]
        if len(places) == 1:
            c = places[0]
            out[name] = grant_for("POST" if write else "GET", Target(c.scheme, c.host, c.port, "/", False))
    return out


def address_refused(ip: str, private: bool) -> str | None:
    """Why the server will not connect to [ip], or None. Link-local, unspecified, multicast and IPv4 inside IPv6 never;
    the private ranges only for a connection marked private; otherwise only addresses on the internet."""
    try:
        address = ipaddress.ip_address(ip)
    except ValueError:
        return f"{ip} is not an address"
    if isinstance(address, ipaddress.IPv6Address) and address.ipv4_mapped is not None:
        return f"{ip} is an IPv4 address written as IPv6"
    if isinstance(address, ipaddress.IPv6Address) and address in NAT64_LOCAL:
        return f"{ip} is an IPv4 address behind a local NAT64"
    if isinstance(address, ipaddress.IPv6Address) and address in NAT64:
        # The well-known prefix carries the IPv4 address it reaches in its last 32 bits: that one is what is judged.
        inner = ipaddress.IPv4Address(int(address) & 0xFFFFFFFF)
        why = address_refused(str(inner), private)
        return f"{ip} reaches {inner} through NAT64, and {why}" if why else None
    if address.is_link_local or address.is_unspecified or address.is_multicast:
        return f"{ip} is never reached"
    if address.is_global:
        return None
    if private and any(address in network for network in PRIVATE if network.version == address.version):
        return None
    return f"{ip} is on a private network" if not private else f"{ip} is outside the home network"


def decide(method: str, url: str, connection: Connection | None, resolved_ips: list[str]) -> Verdict:
    """The one rule: whether [method] on [url] may go out, given the person's [connection] for its host (None when there
    is none) and the addresses its name resolved to now."""
    method = method.upper()
    if method not in READ | WRITE:
        return Verdict(False, f"{method} is not a method the server sends")
    target = parse(url)
    if target is None:
        return Verdict(False, NOT_HTTPS if connection is None else "The address has credentials, a bad port or an unclear host.")
    if connection is None:
        if target.scheme != "https" or target.port != 443:
            return Verdict(False, NOT_HTTPS)
    else:
        if not connection.matches(target):
            return Verdict(False, f"The address is not {connection.scheme}://{connection.host}:{connection.port}.")
        if target.scheme == "http" and not connection.private:
            return Verdict(False, "Plain http only goes to a host on the home network.")
        if ESCAPES.search(target.path):
            return Verdict(False, "The path steps outside where it starts.")
        if connection.path_prefixes and not any(target.path.startswith(p) for p in connection.path_prefixes):
            return Verdict(False, f"{target.path} is not among the paths of {connection.name}.")
    ips = [target.host] if target.literal else list(resolved_ips)
    if not ips:
        return Verdict(False, f"{target.host} does not resolve.")
    private = bool(connection and connection.private)
    for ip in ips:
        if (why := address_refused(ip, private)) is not None:
            return Verdict(False, why)
    return Verdict(True, grant=grant_for(method, target), ip=str(ipaddress.ip_address(ips[0].split("%")[0])))


class HostBook:
    """The person's own hosts, in `connectors_dir/hosts.json`. Read on every call: small, and changed from the phone."""

    def __init__(self, directory: Path):
        self.file = directory / "hosts.json"

    def all(self) -> list[Connection]:
        try:
            raw = json.loads(self.file.read_text())
        except (OSError, ValueError):
            return []
        out = []
        for row in raw if isinstance(raw, list) else []:
            try:
                out.append(Connection.model_validate(row))
            except ValueError:
                continue
        return out

    def _save(self, rows: list[Connection]) -> None:
        self.file.parent.mkdir(parents=True, exist_ok=True)
        write_atomic(self.file, json.dumps([r.model_dump() for r in rows], indent=1))

    def add(self, connection: Connection) -> Connection:
        """Adds [connection], or replaces the one with its name. Two connections never share scheme, host and port."""
        rows = [r for r in self.all() if r.name != connection.name]
        if any((r.scheme, r.host, r.port) == (connection.scheme, connection.host, connection.port) for r in rows):
            raise ValueError(f"{connection.scheme}://{connection.host}:{connection.port} is already a connection")
        self._save([*rows, connection])
        return connection

    def remove(self, name: str) -> Connection | None:
        rows = self.all()
        gone = next((r for r in rows if r.name == name), None)
        if gone is not None:
            self._save([r for r in rows if r.name != name])
        return gone

    def find(self, url: str) -> Connection | None:
        target = parse(url)
        return next((c for c in self.all() if c.matches(target)), None) if target else None


def hosts_line(connections: list[Connection]) -> str:
    """The person's own hosts as an agent reads them: name, address and paths, never their headers."""
    return "\n".join(
        f"- {c.name}: {c.scheme}://{f'[{c.host}]' if ':' in c.host else c.host}:{c.port}" + (f" (paths: {', '.join(c.path_prefixes)})" if c.path_prefixes else "") for c in connections
    )


Resolver = Callable[[str, int], Awaitable[list[str]]]


async def resolve(host: str, port: int) -> list[str]:
    """Every address [host] resolves to now, in the order the system gives them. Empty when it does not resolve."""
    try:
        found = await asyncio.get_running_loop().getaddrinfo(host, port, type=socket.SOCK_STREAM)
    except OSError:
        return []
    return list(dict.fromkeys(str(item[4][0]) for item in found))


def mask(text: str, secrets: list[str], min_chars: int) -> str:
    """[text] with every secret in it hidden: a header's whole value and, for "Bearer <token>", the token alone."""
    parts = set()
    for value in secrets:
        parts.add(value)
        if " " in value:
            parts.add(value.split(" ", 1)[1])
    for part in sorted((p for p in parts if len(p) >= min_chars), key=len, reverse=True):
        text = text.replace(part, "[hidden]")
    return text


@dataclass
class Net:
    """Sends what the rule allows. [secrets] are the headers by host from the settings (`network_secrets`); [vault]
    gives a connection's headers by its reference. The model and an app never see either."""

    timeout: float
    max_bytes: int
    max_body_bytes: int
    mask_min_chars: int
    hosts: HostBook | None = None
    secrets: dict[str, dict[str, str]] | None = None
    vault: Callable[[str], dict[str, str]] | None = None
    resolver: Resolver | None = None
    transport: httpx.AsyncBaseTransport | None = None

    def connection(self, url: str) -> Connection | None:
        return self.hosts.find(url) if self.hosts is not None else None

    def grant(self, method: str, url: str) -> str | None:
        """The grant a call needs, without resolving anything: None for an address the rule refuses on its face."""
        connection = self.connection(url)
        target = parse(url)
        if target is None or (connection is None and (target.scheme != "https" or target.port != 443)):
            return None
        return grant_for(method, target)

    async def call(self, method: str, url: str, body: Any = None) -> str:
        reply = await self.exchange(method, url, body)
        if reply.status is not None and reply.status >= 400:
            return Failed(f"The source answered {reply.status}.")
        return reply.text

    async def exchange(self, method: str, url: str, body: Any = None) -> "Reply":
        """What [method] on [url] brought back under the rule: the status and the body with any secret masked, or no status
        and a Failed saying why nothing came back (the rule refused it, the host did not answer, a limit)."""
        connection = self.connection(url)
        target = parse(url)
        ips: list[str] = []
        if target is not None and not target.literal:
            ips = await (self.resolver or resolve)(target.host, target.port)
        verdict = decide(method, url, connection, ips)
        if not verdict.allowed or target is None or verdict.ip is None:
            return Reply(None, Failed(verdict.reason))
        payload = None
        if body is not None:
            payload = json.dumps(body).encode()
            if len(payload) > self.max_body_bytes:
                return Reply(None, Failed(f"The body is larger than {self.max_body_bytes} bytes."))
        keys = {**{h.lower(): v for h, v in (self.secrets or {}).items()}.get(target.host, {})}
        if connection is not None and connection.headers and self.vault is not None:
            keys.update(self.vault(connection.headers))
        named = target.host if target.port == DEFAULT_PORT[target.scheme] else f"{target.host}:{target.port}"
        headers = {"Accept": "application/json, text/plain, */*", **keys, "Host": named}
        if payload is not None:
            headers["Content-Type"] = "application/json"
        address = httpx.URL(url).copy_with(host=verdict.ip)
        extensions = {"sni_hostname": target.host} if target.scheme == "https" else {}
        try:
            async with httpx.AsyncClient(timeout=self.timeout, transport=self.transport, follow_redirects=False) as http:
                request = http.build_request(method.upper(), address, headers=headers, content=payload, extensions=extensions)
                response = await http.send(request, stream=True)
                try:
                    data = b""
                    async for chunk in response.aiter_bytes():
                        data += chunk
                        if len(data) > self.max_bytes:
                            return Reply(None, Failed(f"The answer is larger than {self.max_bytes} bytes."))
                finally:
                    await response.aclose()
        except httpx.HTTPError as error:
            return Reply(None, Failed(f"The source could not be reached ({type(error).__name__})."))
        if response.is_redirect:
            return Reply(None, Failed("The address redirects; give the final https address."))
        return Reply(response.status_code, mask(data.decode(response.encoding or "utf-8", errors="replace"), list(keys.values()), self.mask_min_chars))


@dataclass(frozen=True)
class Reply:
    status: int | None
    text: str
