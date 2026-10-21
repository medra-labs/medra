"""Connectors: outside services that bring a bundle of tools over MCP (a calendar, Home Assistant).

Each connector is data: the ones in the settings (`Settings.connectors`, from medra.toml) and the ones the person added
from the phone (kept in `connectors_dir/added.json`, next to them, as the same `Connector`). It says how to reach its MCP
server (a command over stdio, or a Streamable HTTP address), the secrets it needs by name, whether it is on and which
agents may use it. Its tools join the one registry with `source: mcp:<name>`, named `<name>__<tool>`, under the same
grants as every tool: the connector is the call's scope, so an agent has its tools when the person gave it the
connector, and a grant may name the whole connector.

A tool counts as reading only when its server says it only reads (`readOnlyHint`), or the person said so in `effects`;
anything else counts as writing. On each connector's page the person may set a tool to Always, Ask or Never
(`ToolMeta.choice`, decided by `decide_call` like every call). A tool new to Medra, or one its server changed, asks the
first time even when it says it only reads (`connector_new_tools_ask`), and that question can answer Always.

A remote connector that answers 401 or 403 with `WWW-Authenticate` needs the person to sign in (State.NEEDS_SIGN_IN):
the phone asks for the sign-in address (`sign_in`), opens it in the browser, and the service sends the person back to
this server (`complete`), which keeps the tokens encrypted and refreshes them (connector_auth.py). A token never reaches
the phone, the model or a log.

A connector that does not start is reported and tried again later, with a growing wait; it never stops the server.
Secrets are put in only when a server starts, and are taken out of every error before it is kept or shown.
"""

import asyncio
import hashlib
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
from urllib.parse import parse_qs, urlparse

import httpx2
from mcp import Client
from mcp.client.stdio import StdioServerParameters, stdio_client
from mcp.client.streamable_http import streamable_http_client
from mcp.shared._httpx_utils import MCP_DEFAULT_SSE_READ_TIMEOUT, MCP_DEFAULT_TIMEOUT, create_mcp_http_client
from mcp.shared.auth import AuthorizationCodeResult, OAuthClientMetadata
from mcp.shared.exceptions import MCPError
from mcp.types import REQUEST_TIMEOUT, Tool
from mcp_types.jsonrpc import CONNECTION_CLOSED

from medra.connector_auth import (
    CLIENT_REFUSED,
    DOCUMENT,
    Guard,
    NotAllowed,
    ServerOAuth,
    SignInNeeded,
    Storage,
    Vault,
    browser_url_allowed,
    callback_url,
    choose_identity,
    cipher,
    client_document_url,
    origin,
    own_client,
    revoke,
)
from medra.harness.manifest import META_KEY, Effect, Permission, Runs
from medra.settings import CatalogEntry, Connector, Settings, secret
from medra.tools.registry import CALLING, Always, Said, ToolEntry, Told, Words, define, in_language, plain_line

log = logging.getLogger("medra")

SEPARATOR = "__"
PREFIX = "mcp:"
SECRET = re.compile(r"\$\{([A-Za-z_][A-Za-z0-9_]*)\}")
MAX_NAME = 64  # the longest tool name the chat format takes
SUGGEST = "suggest_connector"


class State(StrEnum):
    OFF = "off"
    CONNECTING = "connecting"
    CONNECTED = "connected"
    NEEDS_SIGN_IN = "needs_sign_in"
    FAILED = "failed"


class MissingSecret(Exception):
    """A secret a connector names is not set on the server. The message names the variable, never a value."""


class SignInError(Exception):
    """A sign-in that cannot start, with why in a few words for the phone (no HTTPS address, no key, an address refused)."""


@dataclass
class Live:
    """One connector while the server runs: its state, what it last said, its open session and its sign-in."""

    config: Connector
    state: State = State.OFF
    error: str | None = None
    since: str = ""
    tools: list[Tool] = field(default_factory=list)
    client: Client | None = None
    task: asyncio.Task | None = None
    broken: asyncio.Event = field(default_factory=asyncio.Event)
    # Set when the session is gone (a 401 in the middle of it, or the connection lost), so a call waiting on it returns.
    lost: asyncio.Event = field(default_factory=asyncio.Event)
    secrets: list[str] = field(default_factory=list)
    # The sign-in: the person asked for it (so a 401 waits for them instead of failing), the address they open, the
    # state that address carries, and the code the service sends back.
    interactive: bool = False
    sign_in_url: str | None = None
    pending_state: str | None = None
    code: asyncio.Future | None = None
    url_ready: asyncio.Event = field(default_factory=asyncio.Event)
    wake: asyncio.Event = field(default_factory=asyncio.Event)
    deadline: asyncio.Timeout | None = None
    storage: Storage | None = None
    # The error a service sent the browser back with, for the next choice of identity (choose_identity).
    callback_error: str | None = None
    refreshed: bool = False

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


def fingerprint(tool: Tool) -> str:
    """What a tool is, as its server describes it: a tool whose description, schema or hints change is new again."""
    shape = {"d": tool.description, "s": tool.input_schema, "a": tool.annotations.model_dump() if tool.annotations else None}
    return hashlib.sha256(json.dumps(shape, sort_keys=True, default=str).encode()).hexdigest()[:16]


def as_text(result: Any) -> str:
    """What a tool answered, as text for the model: its text parts, and its structured result when it has nothing else."""
    parts: list[str] = []
    for item in result.content or []:
        text = getattr(item, "text", None)
        parts.append(text if text is not None else f"[{getattr(item, 'type', 'content')}]")
    if not parts and result.structured_content is not None:
        parts.append(json.dumps(result.structured_content, ensure_ascii=False))
    return "\n".join(parts)


def sign_in_wanted(error: BaseException) -> SignInNeeded | None:
    """The SignInNeeded inside [error] (raised through the SDK's task groups and the http client), or None."""
    seen: list[BaseException] = [error]
    while seen:
        one = seen.pop()
        if isinstance(one, SignInNeeded):
            return one
        if isinstance(one, BaseExceptionGroup):
            seen += list(one.exceptions)
        for linked in (one.__cause__, one.__context__):
            if linked is not None and linked not in seen:
                seen.append(linked)
    return None


def http_signs_in(config: Connector) -> bool:
    """Whether the connector signs in with OAuth: a remote one that brings no Authorization header of its own."""
    return config.transport == "http" and not any(k.lower() == "authorization" for k in config.headers)


class Connectors:
    """The person's connectors: each one started, watched and started again when it fails, its tools kept in [registry]."""

    def __init__(self, settings: Settings, registry: dict[str, ToolEntry]):
        self.settings = settings
        self.registry = registry
        self.vault = Vault(settings)
        self._added = self._read_added()
        self.live: dict[str, Live] = {c.name: Live(c) for c in [*settings.connectors, *self._added]}
        self._choices = self._read_choices()

    # What the person chose and added on the phone, over the settings.

    @property
    def _choices_file(self) -> Path:
        return self.settings.connectors_dir / "choices.json"

    @property
    def _added_file(self) -> Path:
        return self.settings.connectors_dir / "added.json"

    def _read_choices(self) -> dict[str, dict[str, Any]]:
        try:
            data = json.loads(self._choices_file.read_text())
        except (FileNotFoundError, ValueError):
            return {}
        return data if isinstance(data, dict) else {}

    def _write(self, file: Path, data: Any) -> None:
        self.settings.connectors_dir.mkdir(parents=True, exist_ok=True)
        tmp = file.with_suffix(".tmp")
        tmp.write_text(json.dumps(data, indent=2, ensure_ascii=False) + "\n")
        tmp.replace(file)

    def _write_choices(self) -> None:
        self._write(self._choices_file, self._choices)

    def _read_added(self) -> list[Connector]:
        try:
            rows = json.loads(self._added_file.read_text())
        except (FileNotFoundError, ValueError):
            return []
        taken = {c.name for c in self.settings.connectors}
        added: list[Connector] = []
        for row in rows if isinstance(rows, list) else []:
            try:
                config = Connector.model_validate(row)
            except ValueError:
                log.warning("an added connector could not be read and is left out: %s", row.get("name") if isinstance(row, dict) else row)
                continue
            if config.name not in taken:
                added.append(config)
                taken.add(config.name)
        return added

    def enabled(self, name: str) -> bool:
        live = self.live[name]
        return bool(self._choices.get(name, {}).get("enabled", live.config.enabled))

    def agents(self, name: str) -> list[str]:
        live = self.live[name]
        return list(self._choices.get(name, {}).get("agents", live.config.agents))

    def given_to(self, name: str, agent_id: str) -> bool:
        """Whether the person gave the connector [name] to the agent [agent_id], and it is on."""
        return name in self.live and self.enabled(name) and agent_id in self.agents(name)

    def added(self, name: str) -> bool:
        return any(c.name == name for c in self._added)

    # Each tool's Always, Ask or Never.

    def chosen(self, name: str, tool: str) -> Permission | None:
        raw = self._choices.get(name, {}).get("tools", {}).get(tool)
        return Permission(raw) if raw in {p.value for p in Permission} else None

    def is_new(self, name: str, tool: Tool) -> bool:
        """A tool the person has not answered for yet, or one its server changed since they did."""
        return self._choices.get(name, {}).get("known", {}).get(tool.name) != fingerprint(tool)

    def choice_for(self, name: str, tool: Tool) -> Permission | None:
        """What decides a call to [tool] before the agent's own grants: the person's choice, or Ask while it is new."""
        chosen = self.chosen(name, tool.name)
        if chosen is not None:
            return chosen
        return Permission.ASK if self.settings.connector_new_tools_ask and self.is_new(name, tool) else None

    def choose(self, name: str, tool: str, choice: Permission | None) -> None:
        """Sets [tool] to Always, Ask or Never (None goes back to what its hints say). The tool is known from then on."""
        found = next((t for t in self.live[name].tools if t.name == tool), None)
        if found is None:
            raise KeyError(tool)
        chosen = self._choices.setdefault(name, {})
        tools = chosen.setdefault("tools", {})
        if choice is None:
            tools.pop(tool, None)
        else:
            tools[tool] = choice.value
        chosen.setdefault("known", {})[tool] = fingerprint(found)
        self._write_choices()
        self._refresh_choice(name, found)

    def _known(self, name: str, tool: Tool) -> None:
        """The person said yes to [tool] once: it is no longer new, and its hints decide from now on."""
        if not self.is_new(name, tool):
            return
        self._choices.setdefault(name, {}).setdefault("known", {})[tool.name] = fingerprint(tool)
        self._write_choices()
        self._refresh_choice(name, tool)

    def _refresh_choice(self, name: str, tool: Tool) -> None:
        # The registered tool's meta is changed in place, so a turn that already holds the entry sees it at once.
        entry = self.registry.get(tool_name(name, tool.name))
        if entry is not None and entry.tool.meta:
            choice = self.choice_for(name, tool)
            entry.tool.meta[META_KEY]["choice"] = choice.value if choice else None

    # Adding and removing from the phone.

    def catalog(self) -> list[dict[str, Any]]:
        """The services the phone can add, each with whether it is added and, for a stdio one, its whole command."""
        rows = []
        for entry in self.settings.connector_catalog:
            row: dict[str, Any] = {
                "id": entry.id,
                "title": entry.title,
                "kind": entry.kind,
                "transport": entry.transport,
                "url": entry.url,
                "url_hint": entry.url_hint,
                "about": entry.about,
                "own_client": entry.own_client,
                "has_client": entry.id in self.settings.connector_oauth_clients,
                "docs": entry.docs,
                "added": any(live.config.catalog == entry.id for live in self.live.values()),
            }
            if entry.transport == "stdio":
                row["command"] = entry.shown_command()
            rows.append(row)
        return rows

    def free_name(self, wanted: str) -> str:
        base = re.sub(r"[^a-z0-9_]", "_", wanted.lower()).strip("_") or "connector"
        if not base[0].isalpha():
            base = "c_" + base
        base = base[:20]
        name, n = base, 2
        while name in self.live:
            name, n = f"{base}_{n}", n + 1
        return name

    async def add(self, config: Connector) -> str:
        """Keeps a connector the person added, next to the medra.toml ones, and starts it."""
        if config.name in self.live:
            raise ValueError(f"there is already a connector called {config.name}")
        self._added.append(config)
        self._write(self._added_file, [c.model_dump(mode="json", exclude_defaults=True) | {"transport": c.transport} for c in self._added])
        self.live[config.name] = Live(config)
        if self.enabled(config.name):
            self._launch(config.name)
        self._refresh_suggest()
        return config.name

    async def remove(self, name: str) -> None:
        """Takes away a connector the person added: it stops, its sign-in is revoked and forgotten, and its choices go."""
        if not self.added(name):
            raise ValueError("only a connector added from the phone can be removed here")
        await self.sign_out(name, restart=False)
        await self._halt(name)
        del self.live[name]
        self._added = [c for c in self._added if c.name != name]
        self._write(self._added_file, [c.model_dump(mode="json", exclude_defaults=True) | {"transport": c.transport} for c in self._added])
        if self._choices.pop(name, None) is not None:
            self._write_choices()
        self._refresh_suggest()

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
        that grows up to connector_retry_max_seconds. A failure is kept and shown, never raised. A service that wants a
        sign-in is tried once more with a refreshed token when there is one, and otherwise waits for the person."""
        wait = self.settings.connector_retry_seconds
        while True:
            live.becomes(State.CONNECTING, live.error if live.state is not State.NEEDS_SIGN_IN else None)
            live.lost = asyncio.Event()
            try:
                async with AsyncExitStack() as stack:
                    async with asyncio.timeout(self.settings.connector_start_timeout_seconds) as deadline:
                        live.deadline = deadline
                        client = await stack.enter_async_context(self._open(live))
                        listing = await self._list(client)
                    live.deadline = None
                    live.client = client
                    live.broken = asyncio.Event()
                    self._register(live, listing)
                    live.becomes(State.CONNECTED)
                    live.refreshed = False
                    wait = self.settings.connector_retry_seconds
                    await self._watch(live, client)
                    raise ConnectionError("the connection was lost")
            except asyncio.CancelledError:
                live.client = None
                live.lost.set()
                raise
            except Exception as error:  # a connector that fails is reported, whatever it raised
                live.client = None
                live.deadline = None
                live.lost.set()
                wanted = sign_in_wanted(error)
                if wanted is not None:
                    if live.storage is not None and live.storage.can_refresh() and not live.refreshed:
                        # A 401 with a refresh token at hand: the token is counted as expired and refreshed at once.
                        live.refreshed = True
                        live.storage.expire()
                        continue
                    self._unregister(live)
                    live.tools = []
                    live.interactive = False
                    live.becomes(State.NEEDS_SIGN_IN, scrub(str(wanted), live.secrets)[:300] or None)
                    live.url_ready.set()
                    live.wake = asyncio.Event()
                    await live.wake.wait()
                    continue
                said = self._describe(error, live)
                log.warning("connector %s failed: %s", live.config.name, said)
                live.becomes(State.FAILED, said)
                live.url_ready.set()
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
            except Exception as error:
                if sign_in_wanted(error):
                    raise
                return
            if [t.model_dump() for t in tools] != [t.model_dump() for t in live.tools]:
                self._register(live, tools)

    def _oauth(self, live: Live) -> ServerOAuth:
        """The SDK's OAuth provider for one connection. Without the person asking to sign in, a 401 is SignInNeeded at
        once; when they asked, the address is handed to the phone and the code waited for (connector_sign_in_seconds)."""
        config = live.config
        redirect = callback_url(self.settings)
        own, used = own_client(self.settings, config, redirect)
        live.secrets += used
        document = client_document_url(self.settings)
        storage = Storage(self.vault, config.name, own, live.secrets, document)
        storage.identity = choose_identity(own is not None, document is not None, **storage.outcome(), callback_error=live.callback_error)
        live.storage = storage
        provider: ServerOAuth | None = None

        async def to_browser(url: str) -> None:
            if not live.interactive:
                raise SignInNeeded()
            if redirect is None:
                raise SignInNeeded("the server needs an HTTPS address (public_url) for sign-in")
            if cipher(self.settings) is None:
                raise SignInNeeded(f"{self.settings.connector_key_env} is not set on the server")
            if not browser_url_allowed(url, self.settings):
                raise SignInNeeded("the sign-in page is not https")
            # Kept before the browser opens: a sign-in with the document that never comes back is known next time.
            storage.attempt(provider.context.client_info if provider else None)
            live.callback_error = None
            live.pending_state = (parse_qs(urlparse(url).query).get("state") or [None])[0]
            live.code = asyncio.get_running_loop().create_future()
            live.sign_in_url = url
            if live.deadline is not None:
                live.deadline.reschedule(None)  # the person takes the time they need, up to connector_sign_in_seconds
            live.becomes(State.NEEDS_SIGN_IN)
            live.url_ready.set()

        async def from_browser() -> AuthorizationCodeResult:
            assert live.code is not None
            try:
                result = await asyncio.wait_for(live.code, self.settings.connector_sign_in_seconds)
            except TimeoutError:
                raise SignInNeeded("the sign-in was not finished in time") from None
            finally:
                live.interactive = False
                live.sign_in_url = live.pending_state = None
            live.becomes(State.CONNECTING)
            if live.deadline is not None:
                live.deadline.reschedule(asyncio.get_running_loop().time() + self.settings.connector_start_timeout_seconds)
            return result

        metadata = OAuthClientMetadata(
            redirect_uris=[redirect or "https://localhost/connectors/oauth/callback"],
            client_name=self.settings.connector_client_name,
            grant_types=["authorization_code", "refresh_token"],
            response_types=["code"],
            token_endpoint_auth_method="none",
            scope=" ".join(config.scopes) or None,
            application_type="web",
        )
        # The SDK offers the document only to a service that says it takes one, and registers otherwise.
        provider = ServerOAuth(
            config.url or "",
            storage,
            client_metadata=metadata,
            redirect_handler=to_browser,
            callback_handler=from_browser,
            client_metadata_url=document if storage.identity == DOCUMENT else None,
        )
        return provider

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
                if http_signs_in(config):
                    # Every request the sign-in makes, besides those to the connector's own address, goes only where
                    # check_address allows.
                    http = await stack.enter_async_context(
                        httpx2.AsyncClient(
                            headers=headers or None,
                            timeout=httpx2.Timeout(MCP_DEFAULT_TIMEOUT, read=MCP_DEFAULT_SSE_READ_TIMEOUT),
                            auth=self._oauth(live),
                            transport=Guard(origin(config.url or ""), self.settings.connector_allow_private),
                        )
                    )
                else:
                    live.storage = None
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
        elif isinstance(error, (MissingSecret, NotAllowed)):
            text = str(error)
        elif isinstance(error, FileNotFoundError):
            text = f"the program {live.config.command} was not found"
        else:
            # An address refused by the guard comes wrapped by the http client: it is said as the guard said it.
            cause = error.__cause__ or error.__context__
            if isinstance(cause, NotAllowed):
                text = str(cause)
            else:
                text = f"{type(error).__name__}: {error}" if str(error) else type(error).__name__
        return scrub(text, live.secrets)[:300]

    # Signing in.

    async def sign_in(self, name: str) -> str | None:
        """Starts the sign-in the person asked for and gives back the address to open in the browser, or None when the
        connector connected without one (its tokens were still good)."""
        live = self.live[name]
        config = live.config
        if not http_signs_in(config):
            raise SignInError("this connector does not sign in")
        if callback_url(self.settings) is None:
            raise SignInError("the server needs an HTTPS address (public_url) for sign-in")
        if cipher(self.settings) is None:
            raise SignInError(f"{self.settings.connector_key_env} is not set on the server")
        if live.sign_in_url and live.code is not None and not live.code.done():
            # Asked again while one waits: with a registered client it is the same page; with the document, the service
            # most likely could not fetch it and never sent the browser back, so this one registers (choose_identity).
            if live.storage is None or live.storage.identity != DOCUMENT:
                return live.sign_in_url
        await self._halt(name)
        live.interactive = True
        live.url_ready = asyncio.Event()
        live.error = None
        self._launch(name)
        loop = asyncio.get_running_loop()
        end = loop.time() + self.settings.connector_start_timeout_seconds
        while loop.time() < end and not live.url_ready.is_set() and live.state is not State.CONNECTED:
            await asyncio.sleep(0.05)
        if live.sign_in_url:
            return live.sign_in_url
        if live.state is State.CONNECTED:
            return None
        live.interactive = False
        raise SignInError(live.error or "the sign-in could not start")

    def complete(self, params: dict[str, str]) -> str | None:
        """The service sent the person back with [params] (code, state, iss, or error). The connector waiting on that
        state goes on; its name is given back, or None when nothing waits on it."""
        state = params.get("state")
        live = next((one for one in self.live.values() if state and one.pending_state == state and one.code is not None and not one.code.done()), None)
        if live is None or live.code is None:
            return None
        if live.storage is not None and cipher(self.settings) is not None:
            # The browser came back, so the attempt did not get lost on the service's page. A service that refused the
            # client (the document it could not fetch) makes the next sign-in register instead.
            error = params.get("error")
            live.callback_error = error
            if error in CLIENT_REFUSED and live.storage.identity == DOCUMENT:
                live.storage.document_refused()
            else:
                self.vault.update(live.config.name, attempt=None)
        if params.get("error") or not params.get("code"):
            live.code.set_exception(SignInNeeded("the sign-in was not allowed" if params.get("error") else "the sign-in came back without a code"))
        else:
            live.code.set_result(AuthorizationCodeResult(code=params["code"], state=state, iss=params.get("iss")))
        return live.config.name

    async def sign_out(self, name: str, restart: bool = True) -> None:
        """Revokes the tokens at the service, when it says where, and forgets them here."""
        live = self.live[name]
        if not http_signs_in(live.config):
            return
        own, _ = own_client(self.settings, live.config, callback_url(self.settings)) if live.config.transport == "http" else (None, [])
        try:
            await revoke(self.settings, self.vault, live.config, own)
        except Exception as error:  # forgetting here matters more than the service hearing it
            log.warning("connector %s: revoking failed: %s", name, type(error).__name__)
        if cipher(self.settings) is not None:
            if restart:
                # Signed out, not removed: the tokens go, and the client and the identity that worked stay for next time.
                self.vault.update(name, tokens=None, expires_at=None, attempt=None)
            else:
                self.vault.forget(name)
        if restart:
            await self.reconnect(name)

    def signed_in(self, name: str) -> bool:
        return cipher(self.settings) is not None and bool(self.vault.record(name).get("tokens"))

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
        choice = self.choice_for(connector, tool)
        meta = {"runs": Runs.BACKEND.value, "effect": effect.value, "connections": [connector], "undoable": False, "source": PREFIX + connector, "choice": choice.value if choice else None}
        schema = tool.input_schema if isinstance(tool.input_schema, dict) and tool.input_schema.get("type") == "object" else {"type": "object", "properties": {}}
        registered = Tool(name=tool_name(connector, tool.name), title=own or service, description=tool.description or own or in_words(tool.name), input_schema=schema, meta={META_KEY: meta})
        titles: Words = {"en": own} if own else {lang: words.format(connector=service) for lang, words in self.settings.connector_titles.items()}
        titles.setdefault("en", service)
        what = own or in_words(tool.name)

        def lines(values: dict[str, Any]) -> list[str]:
            return [line for key, value in values.items() if (line := plain_line(key, value))]

        async def run(arguments: dict[str, Any]) -> str:
            calling = CALLING.get()
            if calling is not None and calling.approved:
                self._known(connector, tool)
            text, failed = await self.call(connector, tool.name, arguments)
            limit = self.settings.connector_card_chars
            facts = {
                "card": "connector",
                "connector": service,
                "tool": what,
                "asked": lines(arguments)[: self.settings.connector_card_lines],
                "answer": text[:limit],
                "cut": len(text) > limit,
                "failed": failed,
            }
            return Told(text, facts=facts)

        def describe(values: dict[str, Any], language: str | None = None) -> Said:
            # The server's own words for what the call does are not known, so its arguments are said as plain words.
            return Said("connector", {"connector": service, "tool": what[:1].lower() + what[1:]}, lines(values))

        def offer(_agent: Any, _arguments: dict[str, Any], language: str | None) -> str | None:
            # Always can be chosen on the question itself, for this one tool and every agent.
            return in_language(self.settings.connector_always, language)

        def keep(agent: Any, _arguments: dict[str, Any]) -> Any:
            self.choose(connector, tool.name, Permission.ALLOW)
            return agent

        return ToolEntry(
            registered,
            run,
            describe=describe,
            scope=lambda _arguments: PREFIX + connector,
            titles=titles,
            given_to=lambda agent_id: self.given_to(connector, agent_id),
            service=service,
            always=Always(offer, keep),
        )

    async def call(self, connector: str, tool: str, arguments: dict[str, Any]) -> tuple[str, bool]:
        """Calls [tool] on [connector] and says what it answered, in words the model can pass on, and whether it failed. A
        timeout or a lost connection is an answer too; a lost connection also starts the connector again. A session that
        a 401 ended is made again (with a refreshed token) and the call tried once more."""
        words = self.settings.prompts
        for attempt in (1, 2):
            live = self.live[connector]
            service = live.config.shown_name()
            seconds = live.config.call_timeout_seconds or self.settings.connector_call_timeout_seconds
            if live.state is State.NEEDS_SIGN_IN:
                return words.connector_needs_sign_in.format(connector=service), True
            client = live.client
            if client is None or live.state is not State.CONNECTED:
                return words.connector_unreachable.format(connector=service), True
            lost = live.lost
            call = asyncio.ensure_future(client.call_tool(tool, arguments, read_timeout_seconds=seconds))
            gone = asyncio.ensure_future(lost.wait())
            try:
                done, _ = await asyncio.wait({call, gone}, timeout=seconds + 5, return_when=asyncio.FIRST_COMPLETED)
            finally:
                gone.cancel()
            closed = False
            if call not in done:
                call.cancel()
                if not lost.is_set():
                    live.broken.set()
                    return words.connector_timeout.format(connector=service, seconds=f"{seconds:g}"), True
                closed = True
            else:
                try:
                    result = call.result()
                except MCPError as error:
                    if error.code == REQUEST_TIMEOUT:
                        return words.connector_timeout.format(connector=service, seconds=f"{seconds:g}"), True
                    if error.code != CONNECTION_CLOSED:
                        return words.connector_error.format(connector=service, error=scrub(error.message, live.secrets)[:500]), True
                    closed = True
                except Exception as error:  # the session broke
                    log.warning("connector %s: a call failed: %s", connector, scrub(f"{type(error).__name__}: {error}", live.secrets))
                    closed = True
            if closed:
                # The session is gone: it is made again (after a 401, with a refreshed token) and the call tried once more.
                live.broken.set()
                if attempt == 1 and await self._settled(connector, client):
                    continue
                if self.live[connector].state is State.NEEDS_SIGN_IN:
                    return words.connector_needs_sign_in.format(connector=service), True
                return words.connector_unreachable.format(connector=service), True
            text = scrub(as_text(result), live.secrets)
            if result.is_error:
                return words.connector_error.format(connector=service, error=text[:500] or "no details"), True
            return text, False
        return words.connector_unreachable.format(connector=self.live[connector].config.shown_name()), True

    async def _settled(self, connector: str, old: Client) -> bool:
        """Waits for a connector whose session [old] was lost to connect again (True), or to fail or need the person (False)."""
        end = asyncio.get_running_loop().time() + self.settings.connector_start_timeout_seconds
        while asyncio.get_running_loop().time() < end:
            live = self.live[connector]
            if live.state is State.CONNECTED and live.client is not None and live.client is not old:
                return True
            if live.state in (State.NEEDS_SIGN_IN, State.FAILED, State.OFF):
                return False
            await asyncio.sleep(0.05)
        return False

    # Suggesting one.

    def suggest_tool(self) -> ToolEntry:
        """The tool an agent offers a connector with: a card the person can add it from. It changes nothing by itself."""

        async def run(arguments: dict[str, Any]) -> str:
            words = self.settings.prompts
            wanted = str(arguments.get("connector", ""))
            entry = next((e for e in self.settings.connector_catalog if e.id == wanted), None)
            if entry is None:
                return words.connector_unknown.format(connector=wanted, known=", ".join(e.id for e in self.settings.connector_catalog))
            if any(live.config.catalog == entry.id and live.state is State.CONNECTED for live in self.live.values()):
                return words.connector_already.format(connector=entry.title)
            row = next(r for r in self.catalog() if r["id"] == entry.id)
            return Told(words.connector_suggested.format(connector=entry.title), facts={"card": "connector_offer", "entry": row, "why": str(arguments.get("why", ""))[:200]})

        def describe(values: dict[str, Any], language: str | None = None) -> Said:
            entry = next((e for e in self.settings.connector_catalog if e.id == values.get("connector")), None)
            return Said(SUGGEST, {"connector": entry.title if entry else str(values.get("connector", ""))})

        return define(
            SUGGEST,
            {"en": "Suggesting a connection", "es": "Proponiendo una conexión"},
            "Shows the person a card to connect a service whose tools would help with what they asked. Only suggest; they decide.",
            {
                "connector": {"type": "string", "enum": [e.id for e in self.settings.connector_catalog] or [""], "description": "; ".join(f"{e.id}: {e.title}" for e in self.settings.connector_catalog)},
                "why": {"type": "string", "description": "In a few words, in the person's language, what it would let you do here."},
            },
            Effect.READ,
            run,
            required=["connector", "why"],
            describe=describe,
        )

    def _refresh_suggest(self) -> None:
        if SUGGEST in self.registry:
            self.registry[SUGGEST] = self.suggest_tool()

    # What the phone shows.

    def listing(self) -> list[dict[str, Any]]:
        return [self.view(name) for name in self.live]

    def view(self, name: str) -> dict[str, Any]:
        """One connector as the phone shows it: its state and why, the tools it brings with each one's Always, Ask or
        Never, which agents may use it, whether it signs in and is signed in, and the secrets it needs by name with
        whether each is set. Never a secret's value, a token, its command or its address."""
        live = self.live[name]
        config = live.config
        tools = []
        for t in live.tools:
            effect = effect_for(config, t)
            chosen = self.chosen(name, t.name)
            new = self.settings.connector_new_tools_ask and self.is_new(name, t)
            default = Permission.ALLOW if effect is Effect.READ else Permission.ASK
            tools.append(
                {
                    "name": t.name,
                    "title": title_of(t) or in_words(t.name),
                    "effect": effect.value,
                    "choice": (chosen or (Permission.ASK if new else default)).value,
                    "chosen": chosen is not None,
                    "new": new and chosen is None,
                    "destructive": bool(t.annotations and t.annotations.destructive_hint),
                }
            )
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
            "tools": tools,
            "secrets": [{"name": s, "set": secret(s) is not None} for s in secrets_named(config)],
            "signs_in": http_signs_in(config),
            "signed_in": http_signs_in(config) and self.signed_in(name),
            "added": self.added(name),
            "catalog": config.catalog,
        }
