"""A small MCP server for the connector tests, run as a process: `python fake_mcp.py stdio`, `python fake_mcp.py http <port>`
or `python fake_mcp.py oauth <port> [cimd] [ttl=<seconds>] [bad-iss] [as=<issuer>] [cimd-fails=page|refuse|token]`.

It stands in for a calendar: one tool that says it only reads, one that writes and says nothing, one that is slow and one
that fails. It runs no real service and needs no account. FAKE_MCP_TOKEN, when set, is a secret the stdio server echoes
back only as its length, so a test can tell it arrived without it being printed anywhere.

In `oauth` mode the MCP endpoint wants a bearer token, and the same process is a small authorization server
(fake_auth.py): it publishes its metadata, registers clients (or takes a Client ID Metadata Document with `cimd`),
approves every sign-in at once, issues tokens that last `ttl` seconds, refreshes and revokes them. `/test/...` lets a test
see what happened and pull the tokens from under a session."""

import asyncio
import os
import sys

from mcp.server.mcpserver import MCPServer
from mcp.types import ToolAnnotations

OAUTH = sys.argv[1:2] == ["oauth"]
if OAUTH:
    from mcp.server.auth.settings import AuthSettings

    from fake_auth import FakeAuth

    PORT = int(sys.argv[2])
    # FAKE_MCP_HOST lets a phone on the network reach it, for a check by hand; the tests keep it on loopback.
    HOST = os.environ.get("FAKE_MCP_HOST", "127.0.0.1")
    BASE = f"http://{HOST}:{PORT}"
    FLAGS = sys.argv[3:]
    auth = FakeAuth(
        BASE,
        cimd="cimd" in FLAGS,
        ttl=next((float(f.split("=", 1)[1]) for f in FLAGS if f.startswith("ttl=")), 3600.0),
        bad_iss="bad-iss" in FLAGS,
        cimd_fails=next((f.split("=", 1)[1] for f in FLAGS if f.startswith("cimd-fails=")), None),
    )
    # `as=` names another authorization server in the resource's metadata, to see that the client refuses to follow it.
    ISSUER = next((f.split("=", 1)[1] for f in FLAGS if f.startswith("as=")), BASE)
    server = MCPServer("fake-calendar", token_verifier=auth, auth=AuthSettings(issuer_url=ISSUER, resource_server_url=f"{BASE}/mcp", validate_token_resource=False))
    auth.routes(server)
else:
    server = MCPServer("fake-calendar")
EVENTS: list[str] = ["Dentist at 10:00"]


@server.tool(annotations=ToolAnnotations(read_only_hint=True))
def list_events(day: str = "today") -> str:
    """The events of a day."""
    return f"{day}: " + "; ".join(EVENTS)


@server.tool(title="Create an event")
def create_event(title: str) -> str:
    """Adds an event to the calendar."""
    EVENTS.append(title)
    return f"Created {title}"


@server.tool(annotations=ToolAnnotations(read_only_hint=True))
async def slow(seconds: float = 5) -> str:
    """Waits before answering."""
    await asyncio.sleep(seconds)
    return "late"


@server.tool(annotations=ToolAnnotations(read_only_hint=True))
def boom() -> str:
    """Always fails."""
    raise RuntimeError("the calendar is on fire")


@server.tool(annotations=ToolAnnotations(read_only_hint=True))
def token_length() -> str:
    """How long the token the server was started with is."""
    return str(len(os.environ.get("FAKE_MCP_TOKEN", "")))


if __name__ == "__main__":
    if OAUTH:
        server.run("streamable-http", host=HOST, port=PORT)
    elif sys.argv[1:2] == ["http"]:
        server.run("streamable-http", host="127.0.0.1", port=int(sys.argv[2]))
    else:
        server.run("stdio")
