"""The tools an agent can use. Each is an MCP tool (a name, a description and a JSON Schema) and a function that runs it."""

import json
from collections.abc import Awaitable, Callable
from dataclasses import dataclass
from typing import Any

from mcp.types import Tool

from medra.harness.manifest import META_KEY, Effect, Runs

Run = Callable[[dict[str, Any]], Awaitable[str]]
# What a call would do, in the person's words: a title and a detail for the question card. None falls back to the arguments.
Describe = Callable[[dict[str, Any]], tuple[str, str] | None]
# The grant a call needs beyond the tool's own, from its arguments: "network:api.open-meteo.com" for one host, "app:agua" for one app.
Scope = Callable[[dict[str, Any]], str | None]
# What happens when the person says no to a call (an app they did not want is remembered as a declined offer).
Refused = Callable[[dict[str, Any]], None]


class Invalid(Exception):
    """A call that cannot work, found out before the person is asked about it. The message goes to the model, which can correct the call."""


class Told(str):
    """What a tool says to the model, with an `event` the person should see too (an offer card). Plain text everywhere else."""

    def __new__(cls, text: str, event: dict[str, Any] | None = None):
        told = super().__new__(cls, text)
        told.event = event
        return told


@dataclass(frozen=True)
class ToolEntry:
    tool: Tool
    run: Run
    describe: Describe | None = None
    refused: Refused | None = None
    scope: Scope | None = None


def define(
    name: str,
    title: str,
    description: str,
    params: dict[str, Any],
    effect: Effect,
    run: Run,
    required: list[str] | None = None,
    connections: list[str] | None = None,
    describe: Describe | None = None,
    refused: Refused | None = None,
    origin: str = "builtin",
    scope: Scope | None = None,
) -> ToolEntry:
    """A tool that runs on the backend. Its effect says what a call does, which is what its permission is decided by."""
    meta = {"runs": Runs.BACKEND.value, "effect": effect.value, "connections": connections or [], "undoable": False, "source": origin}
    schema = {"type": "object", "properties": params, "required": required or [], "additionalProperties": False}
    return ToolEntry(Tool(name=name, title=title, description=description, input_schema=schema, meta={META_KEY: meta}), run, describe, refused, scope)


def scope_of(entry: ToolEntry, arguments: str | dict[str, Any]) -> str | None:
    """The grant a call needs beyond its tool's, from its arguments (JSON text or parsed). None when the tool has none or the arguments do not parse."""
    if entry.scope is None:
        return None
    if isinstance(arguments, str):
        try:
            arguments = json.loads(arguments)
        except ValueError:
            return None
    return entry.scope(arguments) if isinstance(arguments, dict) else None


def for_model(entries: list[ToolEntry]) -> list[dict[str, Any]]:
    """The tools in the shape the OpenAI chat format takes them."""
    return [{"type": "function", "function": {"name": e.tool.name, "description": e.tool.description or "", "parameters": e.tool.input_schema}} for e in entries]
