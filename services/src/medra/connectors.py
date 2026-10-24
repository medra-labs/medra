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

What a connector needs set up (nothing, a sign-in, the person's own OAuth client, a token, header values, a program's
variables) is decided by one rule, connector_setup.needed_setup, from what its server says when it starts and what its
catalog entry or the MCP registry declares. One that lacks a value waits as "needs setup" (State.NEEDS_SETUP) with why,
until the person gives it from the phone (`setup`); the values are kept encrypted with the sign-ins and checked by
connecting.

A connector that does not start is reported and tried again later, with a growing wait; it never stops the server.
Secrets are put in only when a server starts, and are taken out of every error before it is kept or shown.
"""

import asyncio
import hashlib
import json
import logging
import re
from collections.abc import AsyncIterator, Callable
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
from medra.connector_registry import Registry, fields_of, order_catalog, shown_title
from medra.connector_setup import (
    CLIENT_ID,
    CLIENT_SECRET,
    OAUTH,
    Declared,
    Evidence,
    Reason,
    Setup,
    SetupKind,
    TOKEN_FIELD,
    apply_values,
    check_client,
    check_values,
    fields_for,
    guide_for,
    missing,
    needed_setup,
    probe,
)
from medra.apps.access import AccessBook
from medra.home_assistant import shared_token
from medra.harness.manifest import META_KEY, Effect, Permission, Runs, given
from medra.settings import CatalogEntry, Connector, SetupField, Settings, secret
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
    NEEDS_SETUP = "needs_setup"
    FAILED = "failed"


class MissingSecret(Exception):
    """A secret a connector names is not set on the server. The message names the variable, never a value."""


class SignInError(Exception):
    """A sign-in that cannot start, with why in a few words for the phone (no HTTPS address, no key, an address refused)."""


class SetupError(Exception):
    """Values the server will not keep, with why in a few words for the phone, and the Reason when there is one."""

    def __init__(self, why: str, reason: Reason | None = None):
        super().__init__(why)
        self.reason = reason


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
    # What its server said when it last started, and why it is where it is, for the phone to say what to do.
    evidence: Evidence | None = None
    reason: Reason | None = None

    def becomes(self, state: State, error: str | None = None, reason: Reason | None = None) -> None:
        self.state, self.error, self.since = state, error, datetime.now(UTC).isoformat(timespec="seconds")
        self.reason = reason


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


def field_view(spec: SetupField) -> dict[str, Any]:
    """A field as the phone shows it, with no value."""
    return {
        "name": spec.name,
        "label": spec.label,
        "about": spec.about,
        "secret": spec.secret,
        "required": spec.required,
        "default": spec.default if not spec.secret else None,
        "choices": spec.choices,
        "placeholder": spec.placeholder,
    }


class Connectors:
    """The person's connectors: each one started, watched and started again when it fails, its tools kept in [registry]."""

    def __init__(self, settings: Settings, registry: dict[str, ToolEntry]):
        self.settings = settings
        self.registry = registry
        self.vault = Vault(settings)
        # The MCP registry, the catalog's long tail; the server keeps it fresh (server.py runs directory.run).
        self.directory = Registry(settings)
        self._added = self._read_added()
        self.live: dict[str, Live] = {c.name: Live(c) for c in [*settings.connectors, *self._added]}
        self._choices = self._read_choices()
        # Whether an agent has every connection not given or taken one by one (kept with its levels in apps), and the
        # person's agents; the server sets [mine] once it has the agent book.
        self.access = AccessBook(settings)
        self.mine: Callable[[], list[str]] = lambda: []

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

    def taken_from(self, name: str) -> list[str]:
        """The agents the person took the connector [name] away from, although they have every other connection."""
        return list(self._choices.get(name, {}).get("agents_off", []))

    def has(self, name: str, agent_id: str) -> bool:
        """Whether the agent has the connector, on or off: given to it, or not taken away from an agent that has every
        other connection (manifest.given, the rule for every kind given one by one)."""
        return given(agent_id, self.agents(name), self.taken_from(name), self.access.other_connections(agent_id))

    def given_to(self, name: str, agent_id: str) -> bool:
        """Whether the person gave the connector [name] to the agent [agent_id], and it is on."""
        return name in self.live and self.enabled(name) and self.has(name, agent_id)

    def holders(self, name: str) -> list[str]:
        """Every agent that has the connector [name]: the ones given it, then the person's others that have it."""
        return [a for a in dict.fromkeys([*self.agents(name), *self.mine()]) if self.has(name, a)]

    def _give(self, name: str, agent_id: str, on: bool | None) -> None:
        """Gives the connector to one agent, takes it away, or (None) leaves it to the agent's choice for every other one."""
        agents = [a for a in self.agents(name) if a != agent_id] + ([agent_id] if on else [])
        off = [a for a in self.taken_from(name) if a != agent_id] + ([agent_id] if on is False and self.access.other_connections(agent_id) else [])
        chosen = self._choices.setdefault(name, {})
        chosen["agents"] = agents
        if off or "agents_off" in chosen:
            chosen["agents_off"] = off

    def give(self, name: str, agent_id: str, on: bool | None) -> bool:
        """[_give], kept, and read back from disk: True when the agent has the connector as the person chose."""
        self._give(name, agent_id, on)
        self._write_choices()
        self._choices = self._read_choices()
        return on is None or self.has(name, agent_id) is on

    def of_agent(self, agent_id: str) -> dict[str, Any]:
        """One agent's connections as the phone shows them, the same shape for every kind given one by one: the person's
        choice for each connector they set (`on` or `off`) and the one for every other connector (`others`)."""
        levels = {n: "on" for n in self.live if agent_id in self.agents(n)}
        levels |= {n: "off" for n in self.live if agent_id in self.taken_from(n) and n not in levels}
        return {"levels": levels, "others": "on" if self.access.other_connections(agent_id) else "off"}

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
        """The services of connector_catalog, as the phone shows them."""
        return [self.catalog_row(entry) for entry in self.settings.connector_catalog]

    def catalog_row(self, entry: CatalogEntry) -> dict[str, Any]:
        """One curated service: whether it is added, what it needs set up with the fields the phone asks and the guide it
        shows, and for a stdio one its whole command."""
        declared = Declared(SetupKind(entry.setup) if entry.setup else None, tuple(entry.fields))
        kind = needed_setup(Evidence(transport=entry.transport), declared, client_document_url(self.settings) is not None)
        row: dict[str, Any] = {
            "id": entry.id,
            "source": "medra",
            "title": entry.title,
            "kind": entry.kind,
            "transport": entry.transport,
            "url": entry.url,
            "url_hint": entry.url_hint,
            "about": entry.about,
            "own_client": kind is SetupKind.OWN_CLIENT,
            "has_client": entry.id in self.settings.connector_oauth_clients,
            "docs": entry.docs,
            "added": any(live.config.catalog == entry.id for live in self.live.values()),
            "setup": kind.value,
            "alternatives": [k for k in entry.alternatives if k != kind.value],
            "fields": [field_view(f) for f in fields_for(kind, declared)],
            "guide": self.guide_view(guide_for(kind, entry.guide, self.settings.connector_guides)),
        }
        if entry.transport == "stdio":
            row["command"] = entry.shown_command()
        return row

    def registry_row(self, row: dict[str, Any]) -> dict[str, Any]:
        """One server of the MCP registry as the catalog shows it. What it needs is what the registry declares; for the
        rest, Medra asks the server once it is added."""
        remote = row["remotes"][0]
        fields = fields_of(remote)
        declared = Declared(None, tuple(fields))
        kind = needed_setup(Evidence(status=None), declared, client_document_url(self.settings) is not None)
        description = row.get("description") or ""
        return {
            "id": row["name"],
            "source": "registry",
            "title": shown_title(row),
            "kind": "other",
            "transport": "http",
            "url": remote["url"],
            "url_hint": None,
            "about": {"en": description} if description else {},
            "own_client": False,
            "has_client": False,
            "docs": row.get("website") or row.get("repository"),
            "added": any(live.config.registry == row["name"] for live in self.live.values()),
            "setup": kind.value,
            "alternatives": [],
            "fields": [field_view(f) for f in fields_for(kind, declared)],
            "guide": self.guide_view(guide_for(kind, None, self.settings.connector_guides)),
            "icon": row.get("icon"),
        }

    async def search(self, query: str = "", limit: int | None = None) -> list[dict[str, Any]]:
        """The catalog's search: the curated services that match first, then the MCP registry's, best first, up to
        [limit] (connector_catalog_results), in the order order_catalog gives."""
        limit = limit or self.settings.connector_catalog_results
        found: list[dict[str, Any]] = []
        if self.directory.source:
            found = list(self.directory.servers.values())
            if query.strip() and not self.directory.complete:
                names = set(self.directory.servers)
                found += [r for r in await self.directory.search_live(query, limit) if r["name"] not in names]
        ordered = order_catalog(query, self.settings.connector_catalog, found, limit)
        return [self.catalog_row(item) if isinstance(item, CatalogEntry) else self.registry_row(item) for item in ordered]

    def guide_view(self, guide: str | None) -> dict[str, Any] | None:
        """A guide as the phone shows it, with this server's own addresses put in: {callback_url} in its words, and the
        value each step lets the person copy (None when this server has no HTTPS address yet)."""
        if guide is None or guide not in self.settings.connector_guides:
            return None
        spec = self.settings.connector_guides[guide]
        values = {
            "callback_url": callback_url(self.settings),
            "public_url": (self.settings.public_url or "").rstrip("/") or None,
            "client_document_url": client_document_url(self.settings),
        }
        unset = {"en": "(your server's https address)", "es": "(la dirección https de tu servidor)"}

        def words(texts: dict[str, str]) -> dict[str, str]:
            out = {}
            for lang, text in texts.items():
                for key, value in values.items():
                    text = text.replace("{" + key + "}", value or unset.get(lang, unset["en"]))
                out[lang] = text
            return out

        return {
            "id": guide,
            "title": spec.title,
            "intro": words(spec.intro),
            "steps": [
                {"text": words(s.text), "link": s.link, "link_label": s.link_label, "copy": values.get(s.copy_value) if s.copy_value else None, "copies": s.copy_value}
                for s in spec.steps
            ],
            "docs": spec.docs,
        }

    def free_name(self, wanted: str) -> str:
        base = re.sub(r"[^a-z0-9_]", "_", wanted.lower()).strip("_") or "connector"
        if not base[0].isalpha():
            base = "c_" + base
        base = base[:20]
        name, n = base, 2
        while name in self.live:
            name, n = f"{base}_{n}", n + 1
        return name

    def check_new(self, config: Connector, given: dict[str, str | None], kind: str | None = None) -> None:
        """SetupError when [given] does not fit what [config] would need, before it is added."""
        if given and cipher(self.settings) is None:
            raise SetupError(f"{self.settings.connector_key_env} is not set on the server, so it cannot keep the values", Reason.NO_KEY)
        chosen = kind or config.setup
        declared = Declared(SetupKind(chosen) if chosen else None, tuple(config.fields))
        found = needed_setup(Evidence(transport=config.transport), declared, client_document_url(self.settings) is not None)
        try:
            check_values(fields_for(found, declared), given, self.settings.connector_value_max_chars)
        except ValueError as error:
            raise SetupError(str(error)) from None

    async def add(self, config: Connector, start: bool = True) -> str:
        """Keeps a connector the person added, next to the medra.toml ones, and starts it (unless [start] is False, when
        its setup starts it)."""
        if config.name in self.live:
            raise ValueError(f"there is already a connector called {config.name}")
        self._added.append(config)
        self._write(self._added_file, [c.model_dump(mode="json", exclude_defaults=True) | {"transport": c.transport} for c in self._added])
        self.live[config.name] = Live(config)
        if start and self.enabled(config.name):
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

    # Setting up: what each connector needs, the values the person gave, and checking them by connecting.

    def own_values(self, name: str) -> dict[str, str]:
        """The values the person gave [name] from the phone, from the vault. Nothing without the key."""
        if cipher(self.settings) is None:
            return {}
        return dict(self.vault.record(name).get("values") or {})

    def values(self, name: str) -> dict[str, str]:
        """The values [name] uses: the person's own, and the Home Assistant token given once when it is that service at
        the same address and has no token of its own (home_assistant.shared_token)."""
        values = self.own_values(name)
        if not values.get(TOKEN_FIELD) and name in self.live and (token := shared_token(self.settings, self.vault, self.live[name].config)):
            values[TOKEN_FIELD] = token
        return values

    def refused_fields(self, name: str) -> list[str]:
        """The fields whose kept values the service last refused (a 401 or 403 to them). They stay kept, so the card says
        they are set and refused, until the person types new ones."""
        if cipher(self.settings) is None:
            return []
        return list(self.vault.record(name).get("refused") or [])

    def kinds(self, name: str) -> list[str]:
        """The ways [name] can be set up that a person wrote down: its own first, then the alternatives."""
        config = self.live[name].config
        return list(dict.fromkeys(k for k in [config.setup, *config.alternatives] if k))

    def declared(self, name: str) -> Declared:
        config = self.live[name].config
        chosen = self._choices.get(name, {}).get("setup")
        kind = chosen if chosen in self.kinds(name) else config.setup
        return Declared(SetupKind(kind) if kind else None, tuple(config.fields))

    def setup_of(self, name: str) -> Setup:
        """What [name] needs set up, from what its server said when it last started and what was declared for it."""
        live = self.live[name]
        evidence = live.evidence or Evidence(transport=live.config.transport)
        declared = self.declared(name)
        kind = needed_setup(evidence, declared, client_document_url(self.settings) is not None)
        return Setup(kind, fields_for(kind, declared))

    def _has_own_client(self, name: str) -> bool:
        config = self.live[name].config
        return name in self.settings.connector_oauth_clients or (config.catalog is not None and config.catalog in self.settings.connector_oauth_clients)

    def _lacking(self, name: str, setup: Setup) -> list[str]:
        lacking = missing(setup.fields, self.values(name))
        if setup.kind is SetupKind.OWN_CLIENT and self._has_own_client(name):
            lacking = [f for f in lacking if f not in (CLIENT_ID, CLIENT_SECRET)]
        return lacking

    def _applied(self, name: str) -> tuple[str | None, dict[str, str], dict[str, str], list[str]]:
        """The connector's address, headers and variables with the person's values in, and the secrets that went in."""
        return apply_values(self.live[name].config, self.setup_of(name).fields, self.values(name))

    def signs_in(self, name: str) -> bool:
        """Whether [name] signs in with OAuth: a remote one that is not set up with a token or headers, and that carries
        no Authorization header of its own."""
        live = self.live[name]
        if not http_signs_in(live.config):
            return False
        if self.setup_of(name).kind in (SetupKind.TOKEN, SetupKind.HEADERS):
            return False
        _, headers, _, _ = self._applied(name)
        return not any(k.lower() == "authorization" for k in headers)

    def _guard(self, url: str) -> httpx2.AsyncClient:
        return httpx2.AsyncClient(timeout=self.settings.connector_start_timeout_seconds, transport=Guard(origin(url), self.settings.connector_allow_private))

    async def _prepare(self, live: Live) -> tuple[Reason, str] | None:
        """What stops [live] from starting before it is tried: a value it needs, or, asked over the network, a service
        that refuses the values given or does not know the person's client. None when it can be tried."""
        name = live.config.name
        setup = self.setup_of(name)
        lacking = self._lacking(name, setup)
        if lacking and cipher(self.settings) is None:
            return Reason.NO_KEY, f"{self.settings.connector_key_env} is not set on the server, so it cannot keep the values this connector needs"
        if lacking:
            return Reason.MISSING, "it needs " + ", ".join(lacking)
        if live.config.transport != "http":
            return None
        url = self._applied(name)[0] or ""
        own_headers: dict[str, str] = {}
        try:
            for key, value in live.config.headers.items():
                own_headers[key], _ = fill(value)
        except MissingSecret:
            return None  # said when it starts, as before
        async with self._guard(url) as http:
            # Asked first as medra.toml has it, without what the person gave, so what it needs is known whatever they gave.
            live.evidence = await probe(url, own_headers, http)
            if own_headers and live.evidence.status in (401, 403) and not self.signs_in(name):
                return Reason.REFUSED, f"the service answered {live.evidence.status} to the headers in medra.toml"
            setup = self.setup_of(name)
            lacking = self._lacking(name, setup)
            if lacking and cipher(self.settings) is None:
                return Reason.NO_KEY, f"{self.settings.connector_key_env} is not set on the server, so it cannot keep the values this connector needs"
            if lacking:
                return Reason.MISSING, "it needs " + ", ".join(lacking)
            _, given, _, _ = self._applied(name)
            if given and setup.kind in (SetupKind.TOKEN, SetupKind.HEADERS):
                # Then with the person's values, to see that the service takes them.
                checked = await probe(url, {**own_headers, **given}, http)
                # The values the service refused stay kept, marked, until the person gives new ones (refused_fields).
                sent = sorted(f.name for f in setup.fields if f.header and self.values(name).get(f.name))
                if checked.status in (401, 403):
                    self.vault.update(name, refused=sent)
                    return Reason.REFUSED, f"the service answered {checked.status} to the values given"
                if self.vault.record(name).get("refused"):
                    self.vault.update(name, refused=[])
        if setup.kind is SetupKind.OWN_CLIENT and cipher(self.settings) is not None and self.vault.record(name).get("client_refused"):
            return Reason.UNKNOWN_CLIENT, "the service does not know this client ID, or the secret does not match it"
        return None

    async def setup(self, name: str, given: dict[str, str | None], kind: str | None = None, forget: bool = False) -> None:
        """Keeps the values the person gave [name] (encrypted, with its sign-ins), checks a client they made at the
        service's token endpoint, and starts it again, waiting up to connector_setup_wait_seconds for it to settle, so the
        answer is the state it reached. [kind] picks another way to set it up; [forget] drops what was given before. A
        value that does not fit is SetupError, and nothing is kept."""
        if cipher(self.settings) is None:
            raise SetupError(f"{self.settings.connector_key_env} is not set on the server, so it cannot keep the values", Reason.NO_KEY)
        if kind is not None and kind not in self.kinds(name):
            raise SetupError("this connector cannot be set up that way")
        previous = self._choices.get(name, {}).get("setup")
        if kind is not None:
            self._choices.setdefault(name, {})["setup"] = kind
        setup = self.setup_of(name)
        try:
            kept = check_values(setup.fields, given, self.settings.connector_value_max_chars)
        except ValueError as error:
            if kind is not None:
                self._choices[name]["setup"] = previous
            raise SetupError(str(error)) from None
        if kind is not None:
            self._write_choices()
        record = {} if forget else self.own_values(name)
        for key, value in kept.items():
            if value is None:
                record.pop(key, None)
            else:
                record[key] = value
        # A value given anew is no longer the refused one; checking it again marks it if the service refuses it too.
        refused = [] if forget else [f for f in self.refused_fields(name) if f not in kept]
        self.vault.update(name, values=record, client_refused=False, refused=refused)
        if setup.kind is SetupKind.OWN_CLIENT and record.get(CLIENT_ID):
            if await self._client_known(self.live[name], record) is False:
                self.vault.update(name, client_refused=True)
        if kept and setup.kind is SetupKind.OWN_CLIENT:
            # A new client signs in again: the old tokens were made for the old one.
            self.vault.update(name, tokens=None, expires_at=None, attempt=None)
        if self.enabled(name):
            await self.reconnect(name)
            await self._settle_after_setup(name)

    async def _client_known(self, live: Live, record: dict[str, str]) -> bool | None:
        """Whether the service knows the client in [record], asked at its token endpoint (check_client)."""
        url, headers, _, _ = self._applied(live.config.name)
        async with self._guard(url or "") as http:
            evidence = live.evidence
            if evidence is None or not evidence.token_endpoint:
                evidence = live.evidence = await probe(url or "", headers, http)
            if not evidence.token_endpoint:
                return None
            try:
                return await check_client(http, evidence.token_endpoint, record[CLIENT_ID], record.get(CLIENT_SECRET))
            except Exception:  # the check is a help; signing in says the rest
                return None

    async def _settle_after_setup(self, name: str) -> None:
        loop = asyncio.get_running_loop()
        end = loop.time() + self.settings.connector_setup_wait_seconds
        while loop.time() < end and self.live[name].state in (State.CONNECTING, State.OFF):
            await asyncio.sleep(0.05)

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
            # [agents] are the ones that should have it now: only an agent whose answer changes gets a choice of its own,
            # so one that has it through its choice for every other connection keeps following that choice.
            wanted = list(dict.fromkeys(agents))
            for agent_id in dict.fromkeys([*self.agents(name), *wanted, *self.mine()]):
                if (agent_id in wanted) is not self.has(name, agent_id):
                    self._give(name, agent_id, agent_id in wanted)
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
            kept = live.state not in (State.NEEDS_SIGN_IN, State.NEEDS_SETUP)
            live.becomes(State.CONNECTING, live.error if kept else None, live.reason if kept else None)
            live.lost = asyncio.Event()
            try:
                async with asyncio.timeout(self.settings.connector_start_timeout_seconds):
                    problem = await self._prepare(live)
            except asyncio.CancelledError:
                raise
            except Exception as error:  # asking the server is a help; connecting says the rest
                log.warning("connector %s: asking what it needs failed: %s", live.config.name, type(error).__name__)
                problem = None
            if problem is not None:
                reason, why = problem
                self._unregister(live)
                live.tools = []
                live.becomes(State.NEEDS_SETUP, scrub(why, live.secrets + self._applied(live.config.name)[3])[:300], reason)
                live.url_ready.set()
                live.wake = asyncio.Event()
                await live.wake.wait()
                continue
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
                    live.becomes(State.NEEDS_SIGN_IN, scrub(str(wanted), live.secrets)[:300] or None, Reason.SIGN_IN)
                    live.url_ready.set()
                    live.wake = asyncio.Event()
                    await live.wake.wait()
                    continue
                said = self._describe(error, live)
                log.warning("connector %s failed: %s", live.config.name, said)
                live.becomes(State.FAILED, said, self._reason_of(error))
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
        own, used = own_client(self.settings, config, redirect, self.values(config.name))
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
            url, given_headers, given_env, given = self._applied(config.name)
            live.secrets += given
            if config.transport == "stdio":
                env: dict[str, str] = {}
                for key, value in config.env.items():
                    env[key], used = fill(value)
                    live.secrets += used
                env.update(given_env)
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
                headers.update(given_headers)
                if self.signs_in(config.name):
                    # Every request the sign-in makes, besides those to the connector's own address, goes only where
                    # check_address allows.
                    http = await stack.enter_async_context(
                        httpx2.AsyncClient(
                            headers=headers or None,
                            timeout=httpx2.Timeout(MCP_DEFAULT_TIMEOUT, read=MCP_DEFAULT_SSE_READ_TIMEOUT),
                            auth=self._oauth(live),
                            transport=Guard(origin(url or ""), self.settings.connector_allow_private),
                        )
                    )
                else:
                    live.storage = None
                    http = await stack.enter_async_context(create_mcp_http_client(headers=headers or None))
                transport = streamable_http_client(url or "", http_client=http)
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

    def _reason_of(self, error: BaseException) -> Reason:
        while isinstance(error, BaseExceptionGroup) and error.exceptions:
            error = error.exceptions[0]
        if isinstance(error, TimeoutError):
            return Reason.TIMEOUT
        if isinstance(error, MissingSecret):
            return Reason.MISSING
        if isinstance(error, FileNotFoundError):
            return Reason.NOT_FOUND
        chain = [error, error.__cause__, error.__context__]
        if any(isinstance(e, (httpx2.ConnectError, ConnectionRefusedError, OSError)) and not isinstance(e, FileNotFoundError) for e in chain if e is not None):
            return Reason.UNREACHABLE
        return Reason.ERROR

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
        if not self.signs_in(name):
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
        if not self.signs_in(name):
            return
        own, _ = own_client(self.settings, live.config, callback_url(self.settings), self.values(name))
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
            {"en": "Suggesting a connection", "es": "Proponiendo un servidor MCP"},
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
            "agents": self.holders(name),
            "tools": tools,
            "secrets": [{"name": s, "set": secret(s) is not None} for s in secrets_named(config)],
            "signs_in": self.signs_in(name),
            "signed_in": self.signs_in(name) and self.signed_in(name),
            "added": self.added(name),
            "catalog": config.catalog,
            "registry": config.registry,
            "reason": live.reason.value if live.reason else None,
            "setup": self.setup_view(name),
        }

    def setup_view(self, name: str) -> dict[str, Any]:
        """What [name] needs set up, as the phone shows it: the kind, the other ways it could be, each field with whether
        it is given (and its value only when it is not secret), the guide with this server's addresses in it, and the
        address a service sends the person back to. Never a secret's value."""
        setup = self.setup_of(name)
        values = self.values(name)
        refused = set(self.refused_fields(name))
        config = self.live[name].config
        fields = []
        for spec in setup.fields:
            row = field_view(spec)
            given = values.get(spec.name)
            if spec.name in (CLIENT_ID, CLIENT_SECRET) and not given and self._has_own_client(name):
                row["set"], row["value"], row["in_settings"] = True, None, True
            else:
                row["set"] = bool(given)
                row["value"] = given if given and not spec.secret else None
            row["refused"] = bool(given) and spec.name in refused
            fields.append(row)
        return {
            "kind": setup.kind.value,
            "alternatives": [k for k in self.kinds(name) if k != setup.kind.value],
            "fields": fields,
            "guide": self.guide_view(guide_for(setup.kind, config.guide, self.settings.connector_guides)),
            "callback_url": callback_url(self.settings) if setup.kind in OAUTH else None,
            "can_keep": cipher(self.settings) is not None,
        }
