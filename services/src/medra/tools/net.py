"""The one network tool: a GET to any https address. There is no tool per service; the weather, the news or a price are
know-how over this one. It is granted per host (`network:<host>`), the same grant an app's part needs to reach the host
directly from the phone, so one Allow covers both ways. A host that needs a key gets it here, from the server's
settings (`network_secrets`), and neither the model nor an app's code ever sees it.
"""

from typing import Any
from urllib.parse import urlsplit

import httpx

from medra.harness.manifest import Effect
from medra.tools.registry import Said, ToolEntry, define


def host_of(url: str) -> str | None:
    """The host of an https address, or None when it is not one (another scheme, a port, credentials, no host)."""
    try:
        parts = urlsplit(url)
    except ValueError:
        return None
    if parts.scheme != "https" or not parts.hostname or parts.username or parts.password or parts.port not in (None, 443):
        return None
    return parts.hostname.lower()


def net_tools(timeout: float, max_bytes: int, transport: httpx.AsyncBaseTransport | None = None, secrets: dict[str, dict[str, str]] | None = None) -> list[ToolEntry]:
    keys = {h.lower(): v for h, v in (secrets or {}).items()}

    def scope(args: dict[str, Any]) -> str | None:
        host = host_of(str(args.get("url", "")))
        return f"network:{host}" if host else None

    async def fetch(args: dict[str, Any]) -> str:
        url = str(args.get("url", ""))
        host = host_of(url)
        if host is None:
            return "The address must be https, with no port and no credentials."
        try:
            async with httpx.AsyncClient(timeout=timeout, transport=transport, follow_redirects=False) as http:
                async with http.stream("GET", url, headers={"Accept": "application/json, text/plain, */*", **keys.get(host, {})}) as response:
                    body = b""
                    async for chunk in response.aiter_bytes():
                        body += chunk
                        if len(body) > max_bytes:
                            return f"The answer is larger than {max_bytes} bytes."
                    if response.is_redirect:
                        return "The address redirects; give the final https address."
                    if response.status_code >= 400:
                        return f"The source answered {response.status_code}."
                    return body.decode(response.encoding or "utf-8", errors="replace")
        except httpx.HTTPError as error:
            return f"The source could not be reached ({type(error).__name__})."

    return [
        define(
            "net_fetch",
            {"en": "Reading an address", "es": "Leyendo una dirección web"},
            "GET any https address (an API, a feed) and return its body as text. The person grants it per host the first time.",
            {"url": {"type": "string", "maxLength": 2048}},
            Effect.EXTERNAL,
            fetch,
            ["url"],
            scope=scope,
            describe=lambda args, language=None: Said("net_fetch", {"host": urlsplit(str(args.get("url", ""))).hostname or str(args.get("url", ""))}, [str(args.get("url", ""))]),
        ),
    ]
