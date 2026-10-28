"""Medra's own MCP server: a coding agent the person likes (Claude Code, Cursor, Codex) builds and changes their apps and
widgets at the computer, with the app maker's own tools.

Every Medra answers MCP over the standard Streamable HTTP transport at `mcp_server.path` on the address its server already
has, when `mcp_server.on`. Nothing here assumes a network or a host: the agent reaches whatever address the phone does.

An outside agent is paired the way a phone is (devices.py, `python -m medra.pair --agent`): it gets its own token and its
grants (`apps`, `widgets`), is listed with the phones and is taken back the same way. Every request is let in by `admit`
and every call is decided by `allowed`, the one rule for every tool and every kind of thing it touches.

The tools are the app maker's (maker/tools.py), not a second implementation: the agent opens a working copy, which is a
maker workspace (maker/workspace.py) of its own, and calls app_read, app_write, app_check, app_look, app_try and app_deliver
on it, each taking the copy's id. A copy never touches the person's app until app_deliver, which is refused unless the
current version passed the checks and was looked at, as in the maker. app_look answers with the renders as MCP images at
every widget size, in light and dark, with the measurements in words. The published app's history is the same
app_versions and app_rollback agents use (tools/app_history.py).

Copies live in this process: a restart closes them, and the agent opens another. Their files are under
`mcp_server.copies_dir`, one folder per copy, removed when it closes.
"""

import asyncio
import base64
import json
import logging
import secrets
import shutil
import time
from collections.abc import AsyncIterator, Callable
from contextlib import asynccontextmanager
from dataclasses import dataclass
from pathlib import Path
from typing import Any

from mcp.server.lowlevel import Server
from mcp.server.streamable_http_manager import StreamableHTTPSessionManager
from mcp.types import CallToolRequestParams, CallToolResult, ImageContent, ListToolsResult, TextContent, Tool
from starlette.responses import JSONResponse, Response

from medra.apps.book import AppBook
from medra.apps.template import AppError
from medra.apps.versions import authored
from medra.check import Reader
from medra.devices import AGENT, Device, Devices
from medra.harness.skills import skills_of
from medra.maker.pictures import Pictures
from medra.maker.render import Renderer
from medra.maker.tools import maker_tools
from medra.maker.words import say
from medra.maker.workspace import Workspace
from medra.settings import Settings
from medra.tools.app_history import app_history_tools
from medra.tools.registry import ToolEntry

log = logging.getLogger("medra")

APP, WIDGET = "app", "widget"
# The grant each kind of thing needs. A call that touches no app or widget (listing, reading the guide) needs any of them.
GRANT_OF = {APP: "apps", WIDGET: "widgets"}
GRANTS = tuple(GRANT_OF.values())
# Where the endpoint puts the agent it let in, in the request's scope, for the call to read.
CLIENT = "medra.client"

# The tools that take no working copy. Every other tool takes `copy`.
LIST, OPEN, CLOSE, SKILL = "medra_list", "copy_open", "copy_close", "skill_read"
HISTORY = ("app_versions", "app_rollback")

RendererOf = Callable[[Settings, Path], Any]


def admit(devices: Devices, token: str | None) -> Device | None:
    """The outside agent a bearer token belongs to, or None. A phone's token is not an agent's: it is let in elsewhere."""
    if not token:
        return None
    found = devices.find(token)
    return found if found is not None and found.kind == AGENT else None


def allowed(client: Device | None, kind: str | None) -> bool:
    """The one rule every MCP call goes through: an outside agent may touch a kind of thing (an app, a widget) only when
    its grants name it. [kind] None is a call that touches neither, which any grant allows."""
    if client is None or client.kind != AGENT:
        return False
    if kind is None:
        return any(g in client.grants for g in GRANTS)
    return GRANT_OF.get(kind, "") in client.grants


def standalone_widget(row: dict[str, Any]) -> bool:
    """Whether a row of the person's apps is a widget with no app ("A widget does not need an app", 2026-10-28).

    TODO(standalone widgets): the model is being built (an app with no full screen, left out of the list of apps). Until
    it lands, no row is one; when it does, this is the one place that tells them apart."""
    return row.get("kind") == WIDGET


def bearer(headers: Any) -> str | None:
    scheme, _, value = str(headers.get("authorization") or "").partition(" ")
    return value.strip() or None if scheme.lower() == "bearer" else None


@dataclass
class Copy:
    """One working copy: a maker workspace of its own, owned by the agent that opened it."""

    id: str
    owner: str
    kind: str
    ws: Workspace
    tools: dict[str, ToolEntry]
    used: float


class Refusal(Exception):
    """A call that is not done; its message says why, to the agent."""


class McpServer:
    def __init__(
        self,
        settings: Settings,
        book: AppBook,
        devices: Devices,
        reader: Reader | None,
        known: set[str],
        renderer_of: RendererOf | None = None,
        pictures: Any = None,
        clock: Callable[[], float] = time.time,
    ) -> None:
        self.settings = settings
        self.book = book
        self.devices = devices
        self.reader = reader
        self.known = known
        self.renderer_of = renderer_of or (lambda s, folder: Renderer(s, folder))
        self.pictures = pictures if pictures is not None else Pictures(settings)
        self.clock = clock
        self.copies: dict[str, Copy] = {}
        self.texts = settings.mcp_server.texts
        # The maker's tools as one copy has them, for their names, descriptions and inputs, and the guide.
        sample = self._maker_tools(Workspace(settings, book, settings.mcp_server.copies_dir / "_", reader, known))
        self.skill = sample.pop(SKILL, None)
        self.maker = sample
        self.history = {e.tool.name: e for e in app_history_tools(book) if e.tool.name in HISTORY}
        self.listed = self._listed()
        self.lowlevel = Server("medra", instructions=self.texts.get("instructions"), on_list_tools=self._list_tools, on_call_tool=self._call_tool)
        # Stateless, answered in JSON: each request is let in by its own token, and no session outlives it.
        self.manager = StreamableHTTPSessionManager(app=self.lowlevel, json_response=True, stateless=True)

    def said(self, key: str, **values: Any) -> str:
        return say(self.texts, key, **values)

    # --- the tools ----------------------------------------------------------------------------------------------

    def _maker_tools(self, ws: Workspace) -> dict[str, ToolEntry]:
        catalogue = " ".join(t.for_model() for t in self.book.templates.values())
        skill = skills_of(self.settings).get(self.settings.app_maker_skill)
        renderer = self.renderer_of(self.settings, ws.folder)
        renderer.pictures = self.pictures
        # vision off: the pictures go back as MCP images (look), not as a message for a model of Medra's.
        return maker_tools(ws, renderer, self.settings, False, skill, catalogue, self.pictures)

    def _listed(self) -> list[Tool]:
        copy = {"type": "string", "maxLength": 40, "description": self.said("copy")}

        def tool(name: str, description: str, params: dict[str, Any], required: list[str]) -> Tool:
            return Tool(name=name, description=description, input_schema={"type": "object", "properties": params, "required": required, "additionalProperties": False})

        opening = {
            "app": {"type": "string", "maxLength": 80, "description": self.said("copy_open.app")},
            "kind": {"type": "string", "enum": [APP, WIDGET], "description": self.said("copy_open.kind")},
            "summary": {"type": "string", "maxLength": 200, "description": self.said("copy_open.summary")},
        }
        tools = [
            tool(LIST, self.said(LIST), {}, []),
            tool(OPEN, self.said(OPEN), opening, []),
            tool(CLOSE, self.said(CLOSE), {"copy": copy}, ["copy"]),
        ]
        if self.skill is not None:
            tools.append(Tool(name=SKILL, title=self.skill.tool.title, description=self.skill.tool.description, input_schema=self.skill.tool.input_schema))
        for entry in self.maker.values():
            schema = json.loads(json.dumps(entry.tool.input_schema))
            schema["properties"] = {"copy": copy, **schema.get("properties", {})}
            schema["required"] = ["copy", *schema.get("required", [])]
            tools.append(Tool(name=entry.tool.name, title=entry.tool.title, description=entry.tool.description, input_schema=schema))
        for entry in self.history.values():
            tools.append(Tool(name=entry.tool.name, title=entry.tool.title, description=entry.tool.description, input_schema=entry.tool.input_schema))
        return tools

    def names(self) -> list[str]:
        return [t.name for t in self.listed]

    async def _list_tools(self, ctx: Any, params: Any) -> ListToolsResult:
        return ListToolsResult(tools=self.listed if allowed(self._client(ctx), None) else [])

    def _client(self, ctx: Any) -> Device | None:
        """The agent the endpoint let in for this request; read again from its token when the scope does not carry it."""
        request = getattr(ctx, "request", None)
        if request is None:
            return None
        found = request.scope.get(CLIENT) if hasattr(request, "scope") else None
        return found if isinstance(found, Device) else admit(self.devices, bearer(request.headers))

    async def _call_tool(self, ctx: Any, params: CallToolRequestParams) -> CallToolResult:
        return await self.call(self._client(ctx), params.name, dict(params.arguments or {}))

    # --- one call -----------------------------------------------------------------------------------------------

    def kind_of(self, ref: str) -> tuple[str, str]:
        """The id of the app or widget [ref] names (an id or a name) and its kind."""
        try:
            app = self.book.match(ref)
        except AppError as error:
            raise Refusal(self.said("no_app", app=ref)) from error
        return app.id, WIDGET if standalone_widget(self.book.row(app.id)) else APP

    def kind_for(self, client: Device, name: str, args: dict[str, Any]) -> str | None:
        """What a call touches, which `allowed` decides on: the copy's kind, the app it names, or nothing."""
        if name in (LIST, SKILL):
            return None
        if name == OPEN:
            return self.kind_of(str(args["app"]))[1] if args.get("app") else (WIDGET if args.get("kind") == WIDGET else APP)
        if name in HISTORY:
            return self.kind_of(str(args.get("app") or ""))[1]
        return self.copy_of(client, args).kind

    def copy_of(self, client: Device, args: dict[str, Any]) -> Copy:
        found = self.copies.get(str(args.get("copy") or ""))
        if found is None or found.owner != client.id:
            raise Refusal(self.said("no_copy", copy=args.get("copy")))
        return found

    async def call(self, client: Device | None, name: str, args: dict[str, Any]) -> CallToolResult:
        """One call from an outside agent: let in by its grants (allowed), then done by the maker's own tool."""
        if name not in self.names():
            return error(self.said("unknown_tool", name=name))
        try:
            if client is None or not allowed(client, self.kind_for(client, name, args)):
                raise Refusal(self.said("not_granted", grants=", ".join(client.grants if client else []) or self.said("no_grants")))
            return await self._run(client, name, args)
        except Refusal as refused:
            return error(str(refused))

    async def _run(self, client: Device, name: str, args: dict[str, Any]) -> CallToolResult:
        if name == LIST:
            return text(json.dumps(self.listing(client), ensure_ascii=False))
        if name == SKILL and self.skill is not None:
            return text(await self.skill.run(args))
        if name == OPEN:
            return text(self.open(client, args))
        if name == CLOSE:
            copy = self.copy_of(client, args)
            self.close(copy.id)
            return text(self.said("closed", copy=copy.id))
        if name in HISTORY:
            with authored("agent", f"mcp:{client.id}"):
                return text(str(await self.history[name].run(args)))
        copy = self.copy_of(client, args)
        copy.used = self.clock()
        given = {k: v for k, v in args.items() if k != "copy"}
        seen = len(copy.ws.renders)
        answer = str(await copy.tools[name].run(given))
        if name == "app_deliver" and copy.ws.delivered is not None:
            answer += "\n" + self.reopen(client, copy)
        if name == "app_look":
            return looked(answer, copy.ws.renders[seen:])
        return text(answer)

    def listing(self, client: Device) -> dict[str, Any]:
        """The person's apps and standalone widgets, each only when this agent's grants name its kind."""
        rows = [{k: r.get(k) for k in ("id", "name", "template", "widget", "state")} | {"kind": WIDGET if standalone_widget(r) else APP} for r in self.book.listing()]
        return {
            "apps": [r for r in rows if r["kind"] == APP] if allowed(client, APP) else [],
            "widgets": [r for r in rows if r["kind"] == WIDGET] if allowed(client, WIDGET) else [],
        }

    # --- working copies -----------------------------------------------------------------------------------------

    def open(self, client: Device, args: dict[str, Any]) -> str:
        app_id, kind = self.kind_of(str(args["app"])) if args.get("app") else (None, WIDGET if args.get("kind") == WIDGET else APP)
        if app_id is None and kind == WIDGET:
            # TODO(standalone widgets): start a widget with no app here once the model exists (standalone_widget).
            raise Refusal(self.said("widgets_not_yet"))
        copy = self._new_copy(client, app_id, kind, str(args.get("summary") or "").strip() or None)
        if app_id is None:
            return self.said("opened_new", copy=copy.id, kind=kind, templates=", ".join(self.book.templates))
        return self.said("opened", copy=copy.id, kind=kind) + "\n" + copy.ws.read("app")

    def _new_copy(self, client: Device, app_id: str | None, kind: str, summary: str | None, copy_id: str | None = None) -> Copy:
        mine = sorted((c for c in self.copies.values() if c.owner == client.id and c.id != copy_id), key=lambda c: c.used)
        for old in mine[: max(0, len(mine) - self.settings.mcp_server.copies_max + 1)]:
            self.close(old.id)
        copy_id = copy_id or secrets.token_hex(6)
        folder = self.settings.mcp_server.copies_dir / f"{time.strftime('%Y%m%d-%H%M%S')}-{copy_id}"
        folder.mkdir(parents=True, exist_ok=True)
        try:
            ws = Workspace(self.settings, self.book, folder, self.reader, self.known, app_id)
        except AppError as error:
            shutil.rmtree(folder, ignore_errors=True)
            raise Refusal(str(error)) from error
        # A change is summed up in its version by the line the agent gave; a new app's first version says it was made.
        ws.summary = summary if app_id else None
        tools = self._maker_tools(ws)
        tools.pop(SKILL, None)
        copy = Copy(copy_id, client.id, kind, ws, tools, self.clock())
        self.copies[copy_id] = copy
        return copy

    def reopen(self, client: Device, copy: Copy) -> str:
        """After a delivery the copy works on the published app, so another delivery changes it rather than making a second."""
        delivered = str((copy.ws.delivered or {}).get("id") or "")
        if not delivered:
            return ""
        summary = copy.ws.summary
        self.close(copy.id)
        self._new_copy(client, delivered, copy.kind, summary, copy.id)
        return self.said("reopened", id=delivered)

    def close(self, copy_id: str) -> None:
        copy = self.copies.pop(copy_id, None)
        if copy is not None:
            shutil.rmtree(copy.ws.folder, ignore_errors=True)

    # --- the endpoint -------------------------------------------------------------------------------------------

    async def __call__(self, scope: Any, receive: Any, send: Any) -> None:
        """The ASGI endpoint: off unless mcp_server.on, and only for an outside agent's token, checked on every request."""
        if scope.get("type") != "http":
            return
        if not self.settings.mcp_server.on:
            await JSONResponse({"detail": "Not Found"}, status_code=404)(scope, receive, send)
            return
        headers = {k.decode("latin-1").lower(): v.decode("latin-1") for k, v in scope.get("headers") or []}
        client = admit(self.devices, bearer(headers))
        if client is None:
            await Response("missing or wrong token", status_code=401, headers={"WWW-Authenticate": "Bearer"})(scope, receive, send)
            return
        scope[CLIENT] = client
        await self.manager.handle_request(scope, receive, send)

    @asynccontextmanager
    async def running(self) -> AsyncIterator[None]:
        """The transport's own task group, for the server's lifespan. Copies left open are thrown away when it ends."""
        # A transport runs once, so each start of the server (a restart of its lifespan) gets a fresh one.
        self.manager = StreamableHTTPSessionManager(app=self.lowlevel, json_response=True, stateless=True)
        # It runs in a task of its own, so its task group never interleaves with the cancel scopes the rest of the
        # lifespan opens (the connectors' clients) and the server stops cleanly whatever else is running.
        started, stop = asyncio.Event(), asyncio.Event()

        async def serve() -> None:
            async with self.manager.run():
                started.set()
                await stop.wait()

        task = asyncio.create_task(serve())
        await started.wait()
        try:
            yield
        finally:
            stop.set()
            await task
            for copy_id in list(self.copies):
                self.close(copy_id)


def text(answer: str) -> CallToolResult:
    return CallToolResult(content=[TextContent(text=answer)])


def error(answer: str) -> CallToolResult:
    return CallToolResult(content=[TextContent(text=answer)], is_error=True)


def looked(answer: str, pictures: list[Path]) -> CallToolResult:
    """The look's words, then each render it drew as an image, named by what and which theme it is (`widget-small-dark`)."""
    content: list[Any] = [TextContent(text=answer)]
    for path in pictures:
        if path is None or not path.exists():
            continue
        content.append(TextContent(text=path.stem))
        content.append(ImageContent(data=base64.b64encode(path.read_bytes()).decode(), mime_type="image/png"))
    return CallToolResult(content=content)
