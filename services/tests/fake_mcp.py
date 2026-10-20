"""A small MCP server for the connector tests, run as a process: `python fake_mcp.py stdio` or `python fake_mcp.py http <port>`.

It stands in for a calendar: one tool that says it only reads, one that writes and says nothing, one that is slow and one
that fails. It runs no real service and needs no account. FAKE_MCP_TOKEN, when set, is a secret the stdio server echoes
back only as its length, so a test can tell it arrived without it being printed anywhere."""

import asyncio
import os
import sys

from mcp.server.mcpserver import MCPServer
from mcp.types import ToolAnnotations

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
    if sys.argv[1:2] == ["http"]:
        server.run("streamable-http", host="127.0.0.1", port=int(sys.argv[2]))
    else:
        server.run("stdio")
