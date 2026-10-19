"""A GET to an https address, as a tool: what an app's `medra.fetch` runs on the server, for a source that needs the
server (it does not let a page read it, or it wants a key the server keeps).

The tool itself reaches out, so it asks first. For an app the permission is the one for the host, `network:<host>`,
the same the person grants when the app reaches the host directly, so one Allow covers both ways.
"""

from typing import Any
from urllib.parse import urlsplit

import httpx

from medra.harness.manifest import Effect
from medra.tools.registry import ToolEntry, define


def host_of(url: str) -> str | None:
    """The host of an https address, or None when it is not one (another scheme, a port, credentials, no host)."""
    try:
        parts = urlsplit(url)
    except ValueError:
        return None
    if parts.scheme != "https" or not parts.hostname or parts.username or parts.password or parts.port not in (None, 443):
        return None
    return parts.hostname.lower()


def net_tools(timeout: float, max_bytes: int, transport: httpx.AsyncBaseTransport | None = None) -> list[ToolEntry]:
    async def fetch(args: dict[str, Any]) -> str:
        url = str(args.get("url", ""))
        if host_of(url) is None:
            return "The address must be https, with no port and no credentials."
        try:
            async with httpx.AsyncClient(timeout=timeout, transport=transport, follow_redirects=False) as http:
                async with http.stream("GET", url, headers={"Accept": "application/json, text/plain, */*"}) as response:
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
            "Reading an address",
            "GET an https address and return its body as text. For an app, the person grants it per host.",
            {"url": {"type": "string", "maxLength": 2048}},
            Effect.EXTERNAL,
            fetch,
            ["url"],
        ),
    ]
