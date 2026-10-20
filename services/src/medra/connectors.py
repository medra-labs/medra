"""Connectors: outside services that bring a bundle of tools over MCP (a calendar, Home Assistant).

Each connector is data in the settings (`Settings.connectors`): how to reach its MCP server (a command over stdio, or a
Streamable HTTP address), the secrets it needs by name, whether it is on and which agents may use it. Its tools join the
one registry with `source: mcp:<name>`, named `<name>__<tool>`, under the same grants as every tool: the connector is the
call's scope, so an agent has its tools when the person gave it the connector, and a grant may name the whole connector.

A tool counts as reading only when its server says it only reads (`readOnlyHint`), or the person said so in `effects`;
anything else counts as writing, so it asks first under the default autonomy. A connector that does not start is
reported and tried again later, with a growing wait; it never stops the server. Secrets are put in only when a server
starts, and are taken out of every error before it is kept or shown.
"""

import asyncio
import json
import logging
import re
from collections.abc import AsyncIterator
from contextlib import AsyncExitStack, asynccontextmanager
from dataclasses import dataclass, field
from datetime import UTC, datetime
from enum import StrEnum
from pathlib import Path
from typing import Any

from mcp import Client
from mcp.client.stdio import StdioServerParameters, stdio_client
from mcp.client.streamable_http import streamable_http_client
from mcp.shared._httpx_utils import create_mcp_http_client
from mcp.shared.exceptions import MCPError
from mcp.types import REQUEST_TIMEOUT, Tool

from medra.harness.manifest import META_KEY, Effect, Runs
from medra.settings import Connector, Settings, secret
from medra.tools.registry import Said, ToolEntry, Words, in_language, plain_line

log = logging.getLogger("medra")

SEPARATOR = "__"
PREFIX = "mcp:"
SECRET = re.compile(r"\$\{([A-Za-z_][A-Za-z0-9_]*)\}")
MAX_NAME = 64  # the longest tool name the chat format takes


class State(StrEnum):
    OFF = "off"
    CONNECTING = "connecting"
    CONNECTED = "connected"
    FAILED = "failed"


class MissingSecret(Exception):
    """A secret a connector names is not set on the server. The message names the variable, never a value."""


@dataclass
class Live:
    """One connector while the server runs: its state, what it last said, and its open session."""

    config: Connector
    state: State = State.OFF
    error: str | None = None
    since: str = ""
    tools: list[Tool] = field(default_factory=list)
    client: Client | None = None
    task: asyncio.Task | None = None
    broken: asyncio.Event = field(default_factory=asyncio.Event)
    secrets: list[str] = field(default_factory=list)

    def becomes(self, state: State, error: str | None = None) -> None:
        self.state, self.error, self.since = state, error, datetime.now(UTC).isoformat(timespec="seconds")


def secrets_named(config: Connector) -> list[str]:
    """The secrets a connector needs, by the name of their variable."""
    return list(dict.fromkeys(m.group(1) for value in [*config.env.values(), *config.headers.values()] for m in SECRET.finditer(value)))


def fill(value: str) -> tuple[str, list[str]]:
    """[value] with each `${NAME}` replaced by that secret, and the secrets put in, to scrub them from errors later."""
    used: list[str] = []

    def one(match: re.Match[str]) -> str:
        found = secret(match.group(1))
        if found is None:
            raise MissingSecret(f"{match.group(1)} is not set on the server")
        used.append(found)
        return found

    return SECRET.sub(one, value), used


def scrub(text: str, secrets: list[str]) -> str:
    """[text] with every secret in it hidden, so an error can be kept and shown."""
    for value in sorted(secrets, key=len, reverse=True):
        if value:
            text = text.replace(value, "•••")
    return text


def tool_name(connector: str, name: str) -> str:
    """The registry's name for a connector's tool: safe for the chat format and at most 64 characters."""
    safe = re.sub(r"[^A-Za-z0-9_-]", "_", name)
    return (connector + SEPARATOR + safe)[:MAX_NAME]


def in_words(name: str) -> str:
    """A tool's name as words, for one with no title: `list_events` is "List events"."""
    words = re.sub(r"([a-z])([A-Z])", r"\1 \2", name).replace("_", " ").replace("-", " ").replace(".", " ").split()
    text = " ".join(words).lower()
    return text[:1].upper() + text[1:]


def title_of(tool: Tool) -> str | None:
    return tool.title or (tool.annotations.title if tool.annotations else None)


def effect_for(config: Connector, tool: Tool) -> Effect:
    """What a call does. The person's word in `effects` comes first; otherwise only a tool that says it only reads
    counts as reading, and everything else as writing, so it asks first unless the person allowed it."""
    if tool.name in config.effects:
        return Effect(config.effects[tool.name])
    return Effect.READ if tool.annotations is not None and tool.annotations.read_only_hint is True else Effect.WRITE


def as_text(result: Any) -> str:
    """What a tool answered, as text for the model: its text parts, and its structured result when it has nothing else."""
    parts: list[str] = []
    for item in result.content or []:
        text = getattr(item, "text", None)
        parts.append(text if text is not None else f"[{getattr(item, 'type', 'content')}]")
    if not parts and result.structured_content is not None:
        parts.append(json.dumps(result.structured_content, ensure_ascii=False))
    return "\n".join(parts)


class Connectors:
    """The person's connectors: each one started, watched and started again when it fails, its tools kept in [registry]."""

    def __init__(self, settings: Settings, registry: dict[str, ToolEntry]):
        self.settings = settings
        self.registry = registry
        self.live: dict[str, Live] = {c.name: Live(c) for c in settings.connectors}
        self._choices = self._read_choices()

    # What the person chose on the phone, over the settings.

    @property
    def _choices_file(self) -> Path:
        return self.settings.connectors_dir / "choices.json"

    def _read_choices(self) -> dict[str, dict[str, Any]]:
        try:
            data = json.loads(self._choices_file.read_text())
        except (FileNotFoundError, ValueError):
            return {}
        return data if isinstance(data, dict) else {}

    def _write_choices(self) -> None:
        self.settings.connectors_dir.mkdir(parents=True, exist_ok=True)
        tmp = self._choices_file.with_suffix(".tmp")
        tmp.write_text(json.dumps(self._choices, indent=2, ensure_ascii=False) + "\n")
        tmp.replace(self._choices_file)

    def enabled(self, name: str) -> bool:
        live = self.live[name]
        return bool(self._choices.get(name, {}).get("enabled", live.config.enabled))

    def agents(self, name: str) -> list[str]:
        live = self.live[name]
        return list(self._choices.get(name, {}).get("agents", live.config.agents))

    def given_to(self, name: str, agent_id: str) -> bool:
        """Whether the person gave the connector [name] to the agent [agent_id], and it is on."""
        return name in self.live and self.enabled(name) and agent_id in self.agents(name)

    # Starting and stopping.

    async def start(self) -> None:
        """Starts every connector that is on, each in its own task: none waits for another, and none can stop the server."""
        for name in self.live:
            if self.enabled(name):
                self._launch(name)

    async def stop(self) -> None:
        for name in self.live:
            await self._halt(name)

    def _launch(self, name: str) -> None:
        live = self.live[name]
        if live.task is None or live.task.done():
            live.becomes(State.CONNECTING)
            live.task = asyncio.create_task(self._supervise(live), name=f"connector {name}")

    async def _halt(self, name: str) -> None:
        live = self.live[name]
        task, live.task = live.task, None
        if task is not None and not task.done():
            task.cancel()
            try:
                await task
            except (asyncio.CancelledError, Exception):
                pass
        self._unregister(live)
        live.tools = []
        live.becomes(State.OFF)

    async def reconnect(self, name: str) -> None:
        await self._halt(name)
        if self.enabled(name):
            self._launch(name)

    async def change(self, name: str, enabled: bool | None = None, agents: list[str] | None = None) -> None:
        """Turns a connector on or off, or changes which agents may use it, and keeps the choice."""
        chosen = self._choices.setdefault(name, {})
        if agents is not None:
            chosen["agents"] = list(dict.fromkeys(agents))
        if enabled is not None:
            chosen["enabled"] = enabled
        self._write_choices()
        if enabled is True:
            self._launch(name)
        elif enabled is False:
            await self._halt(name)

    async def _supervise(self, live: Live) -> None:
        """Keeps one connector up: connects, lists its tools, and waits until it breaks; then tries again after a wait
        that grows up to connector_retry_max_seconds. A failure is kept and shown, never raised."""
        wait = self.settings.connector_retry_seconds
        while True:
            live.becomes(State.CONNECTING, live.error)
            try:
                async with AsyncExitStack() as stack:
                    async with asyncio.timeout(self.settings.connector_start_timeout_seconds):
                        client = await stack.enter_async_context(self._open(live))
                        listing = await self._list(client)
                    live.client = client
                    live.broken = asyncio.Event()
                    self._register(live, listing)
                    live.becomes(State.CONNECTED)
                    wait = self.settings.connector_retry_seconds
                    await self._watch(live, client)
                    raise ConnectionError("the connection was lost")
            except asyncio.CancelledError:
                live.client = None
                raise
            except Exception as error:  # a connector that fails is reported, whatever it raised
                live.client = None
                said = self._describe(error, live)
                log.warning("connector %s failed: %s", live.config.name, said)
                live.becomes(State.FAILED, said)
            await asyncio.sleep(wait)
            wait = min(wait * 2, self.settings.connector_retry_max_seconds)

    async def _watch(self, live: Live, client: Client) -> None:
        """Returns when the connection breaks: a call found it broken, or the tools, read again now and then, did not
        come. A server that changed its tools has them changed in the registry too."""
        while True:
            try:
                await asyncio.wait_for(live.broken.wait(), self.settings.connector_ping_seconds)
                return
            except TimeoutError:
                pass
            try:
                async with asyncio.timeout(self.settings.connector_start_timeout_seconds):
                    tools = await self._list(client, fresh=True)
            except Exception:
                return
            if [t.model_dump() for t in tools] != [t.model_dump() for t in live.tools]:
                self._register(live, tools)

    @asynccontextmanager
    async def _open(self, live: Live) -> AsyncIterator[Client]:
        config = live.config
        live.secrets = []
        async with AsyncExitStack() as stack:
            if config.transport == "stdio":
                env: dict[str, str] = {}
                for key, value in config.env.items():
                    env[key], used = fill(value)
                    live.secrets += used
                self.settings.connectors_dir.mkdir(parents=True, exist_ok=True)
                # The server's own messages go to its log on the server, never to the phone or the model.
                errlog = stack.enter_context(open(self.settings.connectors_dir / f"{config.name}.log", "a"))
                params = StdioServerParameters(command=config.command or "", args=config.args, env=env or None, cwd=config.cwd)
                transport = stdio_client(params, errlog=errlog)
            else:
                headers: dict[str, str] = {}
                for key, value in config.headers.items():
                    headers[key], used = fill(value)
                    live.secrets += used
                http = await stack.enter_async_context(create_mcp_http_client(headers=headers or None))
                transport = streamable_http_client(config.url or "", http_client=http)
            timeout = config.call_timeout_seconds or self.settings.connector_call_timeout_seconds
            client = await stack.enter_async_context(Client(transport, read_timeout_seconds=timeout))
            yield client

    async def _list(self, client: Client, fresh: bool = False) -> list[Tool]:
        tools: list[Tool] = []
        cursor: str | None = None
        while True:
            page = await client.list_tools(cursor=cursor, cache_mode="refresh" if fresh else "use")
            tools += page.tools
            cursor = page.next_cursor
            if not cursor:
                return tools

    def _describe(self, error: BaseException, live: Live) -> str:
        while isinstance(error, BaseExceptionGroup) and error.exceptions:
            error = error.exceptions[0]
        if isinstance(error, TimeoutError):
            text = f"it did not answer within {self.settings.connector_start_timeout_seconds:g} seconds"
        elif isinstance(error, MissingSecret):
            text = str(error)
        elif isinstance(error, FileNotFoundError):
            text = f"the program {live.config.command} was not found"
        else:
            text = f"{type(error).__name__}: {error}" if str(error) else type(error).__name__
        return scrub(text, live.secrets)[:300]

    # The registry.

    def _register(self, live: Live, tools: list[Tool]) -> None:
        self._unregister(live)
        live.tools = tools
        for tool in tools:
            entry = self._entry(live, tool)
            if entry.tool.name in self.registry and not self._is_ours(live, self.registry[entry.tool.name]):
                log.warning("connector %s: the tool %s clashes with another tool and is left out", live.config.name, tool.name)
                continue
            self.registry[entry.tool.name] = entry

    def _unregister(self, live: Live) -> None:
        for name in [n for n, e in self.registry.items() if self._is_ours(live, e)]:
            del self.registry[name]

    def _is_ours(self, live: Live, entry: ToolEntry) -> bool:
        return entry.scope is not None and entry.given_to is not None and entry.scope({}) == PREFIX + live.config.name

    def _entry(self, live: Live, tool: Tool) -> ToolEntry:
        config = live.config
        connector = config.name
        service = config.shown_name()
        own = title_of(tool)
        effect = effect_for(config, tool)
        meta = {"runs": Runs.BACKEND.value, "effect": effect.value, "connections": [connector], "undoable": False, "source": PREFIX + connector}
        schema = tool.input_schema if isinstance(tool.input_schema, dict) and tool.input_schema.get("type") == "object" else {"type": "object", "properties": {}}
        registered = Tool(name=tool_name(connector, tool.name), title=own or service, description=tool.description or own or in_words(tool.name), input_schema=schema, meta={META_KEY: meta})
        titles: Words = {"en": own} if own else {lang: words.format(connector=service) for lang, words in self.settings.connector_titles.items()}
        titles.setdefault("en", service)
        what = own or in_words(tool.name)

        async def run(arguments: dict[str, Any]) -> str:
            return await self.call(connector, tool.name, arguments)

        def describe(values: dict[str, Any], language: str | None = None) -> Said:
            # The server's own words for what the call does are not known, so its arguments are said as plain words.
            return Said("connector", {"connector": service, "tool": what[:1].lower() + what[1:]}, [plain_line(key, value) for key, value in values.items()])

        return ToolEntry(
            registered,
            run,
            describe=describe,
            scope=lambda _arguments: PREFIX + connector,
            titles=titles,
            given_to=lambda agent_id: self.given_to(connector, agent_id),
            service=service,
        )

    async def call(self, connector: str, tool: str, arguments: dict[str, Any]) -> str:
        """Calls [tool] on [connector] and says what it answered, in words the model can pass on. A timeout or a lost
        connection is an answer too; a lost connection also starts the connector again."""
        live = self.live[connector]
        words = self.settings.prompts
        service = live.config.shown_name()
        seconds = live.config.call_timeout_seconds or self.settings.connector_call_timeout_seconds
        client = live.client
        if client is None or live.state is not State.CONNECTED:
            return words.connector_unreachable.format(connector=service)
        try:
            async with asyncio.timeout(seconds + 5):
                result = await client.call_tool(tool, arguments, read_timeout_seconds=seconds)
        except MCPError as error:
            if error.code == REQUEST_TIMEOUT:
                return words.connector_timeout.format(connector=service, seconds=f"{seconds:g}")
            return words.connector_error.format(connector=service, error=scrub(error.message, live.secrets)[:500])
        except TimeoutError:
            live.broken.set()
            return words.connector_timeout.format(connector=service, seconds=f"{seconds:g}")
        except Exception as error:  # the session broke: start again, and tell the model it did not work
            log.warning("connector %s: a call failed: %s", connector, scrub(f"{type(error).__name__}: {error}", live.secrets))
            live.broken.set()
            return words.connector_unreachable.format(connector=service)
        text = scrub(as_text(result), live.secrets)
        if result.is_error:
            return words.connector_error.format(connector=service, error=text[:500] or "no details")
        return text

    # What the phone shows.

    def listing(self) -> list[dict[str, Any]]:
        return [self.view(name) for name in self.live]

    def view(self, name: str) -> dict[str, Any]:
        """One connector as the phone shows it: its state and why, the tools it brings, which agents may use it, and the
        secrets it needs by name with whether each is set. Never a secret's value, its command or its address."""
        live = self.live[name]
        config = live.config
        return {
            "name": name,
            "title": config.shown_name(),
            "kind": config.kind,
            "transport": config.transport,
            "enabled": self.enabled(name),
            "state": live.state.value,
            "error": live.error,
            "since": live.since,
            "agents": self.agents(name),
            "tools": [{"name": t.name, "title": title_of(t) or in_words(t.name), "effect": effect_for(config, t).value} for t in live.tools],
            "secrets": [{"name": s, "set": secret(s) is not None} for s in secrets_named(config)],
        }

