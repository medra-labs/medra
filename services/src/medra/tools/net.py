"""The network tools: `net_fetch` reads (GET) and `net_send` changes (POST, PUT, PATCH, DELETE with a JSON body). There
is no tool per service; the weather, the news or a price are know-how over these. Both go through the one network rule
(medra/net_rule.py): https to the internet, or one of the person's own hosts as its connection allows. Reading is
granted per host (`network:<host>`), the same grant an app's part needs to reach the host directly from the phone, so one
Allow covers both ways; changing needs `network:<host>:write`. A host that needs a key gets it here, from the server's
settings (`network_secrets`) or its connection's entry in the vault, and neither the model nor an app's code ever sees it.
"""

from collections.abc import Callable
from typing import Any
from urllib.parse import urlsplit

import httpx

from medra import net_rule
from medra.harness.manifest import Effect
from medra.net_rule import WRITE, HostBook, Net, Resolver
from medra.tools.registry import Failed, Said, ToolEntry, define


def host_of(url: str) -> str | None:
    """The host of an https address, or None when it is not one (another scheme, a port, credentials, no host)."""
    try:
        parts = urlsplit(url)
    except ValueError:
        return None
    if parts.scheme != "https" or not parts.hostname or parts.username or parts.password or parts.port not in (None, 443):
        return None
    return parts.hostname.lower()


def shown_host(args: dict[str, Any], hosts: HostBook | None = None) -> str:
    """The place a call reaches as the person reads it (net_rule.shown_place): a connection's title, else the host's name."""
    url = str(args.get("url", ""))
    connection = hosts.find(url) if hosts is not None else None
    if connection is None and net_rule.parse(url) is None:
        return urlsplit(url).hostname or url
    return net_rule.shown_place(url, connection)


def net_tools(
    timeout: float,
    max_bytes: int,
    transport: httpx.AsyncBaseTransport | None = None,
    secrets: dict[str, dict[str, str]] | None = None,
    hosts: HostBook | None = None,
    vault: Callable[[str], dict[str, str]] | None = None,
    resolver: Resolver | None = None,
    max_body_bytes: int = 100_000,
    mask_min_chars: int = 8,
    heard: Callable[[str, str], None] | None = None,
) -> list[ToolEntry]:
    """[heard] is told the address and the answer of every change sent that went through, so what the server itself
    caused can be told apart (wake/home.py, EchoBook)."""
    net = Net(timeout, max_bytes, max_body_bytes, mask_min_chars, hosts, secrets, vault, resolver, transport)

    def method_of(args: dict[str, Any]) -> str:
        return str(args.get("method", "")).upper()

    async def fetch(args: dict[str, Any]) -> str:
        return await net.call("GET", str(args.get("url", "")))

    async def send(args: dict[str, Any]) -> str:
        method = method_of(args)
        if method not in WRITE:
            return Failed("The method must be POST, PUT, PATCH or DELETE.")
        url = str(args.get("url", ""))
        answer = await net.call(method, url, args.get("body"))
        if heard is not None and not isinstance(answer, Failed):
            try:
                heard(url, answer)
            except Exception:  # hearing the answer never changes it
                pass
        return answer

    def send_scope(args: dict[str, Any]) -> str | None:
        return net.grant(method_of(args), str(args.get("url", ""))) if method_of(args) in WRITE else None

    return [
        define(
            "net_fetch",
            {"en": "Reading an address", "es": "Leyendo una dirección web"},
            "GET any https address (an API, a feed) and return its body as text. The person grants it per host the first time.",
            {"url": {"type": "string", "maxLength": 2048}},
            Effect.EXTERNAL,
            fetch,
            ["url"],
            scope=lambda args: net.grant("GET", str(args.get("url", ""))),
            describe=lambda args, language=None: Said("net_fetch", {"host": shown_host(args, hosts)}, [str(args.get("url", ""))]),
        ),
        define(
            "net_send",
            {"en": "Sending to an address", "es": "Enviando a una dirección web"},
            "Send a JSON body to an address with POST, PUT, PATCH or DELETE: an https API, or one of the person's own hosts "
            "they connected. Returns the answer's body as text. The person grants changes per host the first time.",
            {
                "url": {"type": "string", "maxLength": 2048},
                "method": {"type": "string", "enum": sorted(WRITE)},
                "body": {"description": "The JSON body, if any."},
            },
            Effect.EXTERNAL,
            send,
            ["url", "method"],
            scope=send_scope,
            describe=lambda args, language=None: Said("net_send", {"host": shown_host(args, hosts)}, [f"{method_of(args)} {args.get('url', '')}"]),
        ),
    ]
