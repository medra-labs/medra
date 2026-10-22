"""The connectors as the phone reads and changes them: their state, the tools each brings and each one's Always, Ask or
Never, which agents may use them, on or off, adding one from the catalog or by address, and signing in.

Every answer is the connector as the server holds it after the change, read back, so the phone shows what is there.
Secrets and tokens are never sent or taken here. Two routes need no device token, because a browser reaches them: the
page a sign-in comes back to (`/connectors/oauth/callback`, which only goes on with a state the server is waiting for)
and this server's Client ID Metadata Document (`/connectors/oauth/client.json`)."""

import html
from collections.abc import Awaitable, Callable
from typing import Any, Literal
from urllib.parse import urlparse

from fastapi import Depends, FastAPI, HTTPException, Request
from fastapi.responses import HTMLResponse, JSONResponse
from pydantic import BaseModel

from medra.connector_auth import CALLBACK, CLIENT_DOCUMENT, client_document
from medra.connector_registry import fields_of, shown_title
from medra.connectors import Connectors, SetupError, SignInError
from medra.harness.agents import AgentBook
from medra.harness.manifest import Permission
from medra.settings import Connector
from medra.tools.registry import in_language


class ConnectorChange(BaseModel):
    enabled: bool | None = None
    agents: list[str] | None = None


class ConnectorAdd(BaseModel):
    """A connector to add: an entry of the catalog, or a remote server by its address. For a stdio entry, [command] is the
    command the person was shown and said yes to; it must be the catalog's, word for word."""

    catalog: str | None = None
    registry: str | None = None
    url: str | None = None
    title: str | None = None
    command: str | None = None
    # What the person gave to set it up (a token, a client ID), checked before anything is added, and the way they
    # picked when it can be set up in more than one.
    values: dict[str, str | None] | None = None
    setup: str | None = None


class ConnectorSetup(BaseModel):
    """Values for a connector's setup, by field name. Null or empty forgets one; [forget] drops all given before."""

    values: dict[str, str | None] = {}
    setup: str | None = None
    forget: bool = False


class ToolChoice(BaseModel):
    # null goes back to what the tool's hints say.
    choice: Literal["allow", "ask", "deny"] | None = None


def page(title: str, line: str, back: str | None) -> HTMLResponse:
    """The small page a sign-in comes back to, with a link that takes the phone back to Medra."""
    link = f'<p><a href="{html.escape(back)}">Medra</a></p>' if back else ""
    refresh = f'<meta http-equiv="refresh" content="1;url={html.escape(back)}">' if back else ""
    body = (
        "<!doctype html><html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'>"
        f"<title>{html.escape(title)}</title>{refresh}"
        "<style>body{font:18px/1.5 system-ui,sans-serif;margin:0;padding:48px 24px;background:#111;color:#eee}"
        "a{color:#9ecbff}@media (prefers-color-scheme: light){body{background:#fafafa;color:#111}a{color:#0b5cad}}</style>"
        f"</head><body><p>{html.escape(line)}</p>{link}</body></html>"
    )
    return HTMLResponse(body)


def add_connector_routes(app: FastAPI, connectors: Connectors, book: AgentBook, authorize: Callable[..., Awaitable[None]]) -> None:
    settings = connectors.settings

    def known(name: str) -> None:
        if name not in connectors.live:
            raise HTTPException(404, "there is no such connector")

    @app.get("/connectors", dependencies=[Depends(authorize)])
    async def list_connectors() -> list[dict[str, Any]]:
        return connectors.listing()

    @app.get("/connectors/catalog", dependencies=[Depends(authorize)])
    async def catalog(q: str = "", limit: int | None = None) -> list[dict[str, Any]]:
        """The services the phone can add, the ones that match [q] best first: connector_catalog's own, with their guides,
        then the MCP registry's. A stdio one comes with its whole command, to be shown before the yes."""
        if limit is not None and limit < 1:
            raise HTTPException(422, "limit must be at least 1")
        return await connectors.search(q[:200], min(limit or settings.connector_catalog_results, settings.connector_catalog_results))

    @app.get("/connectors/registry/programs", dependencies=[Depends(authorize)])
    async def programs(q: str = "", limit: int | None = None) -> list[dict[str, Any]]:
        """The registry's servers that only run as a program, which the phone's catalog leaves out because only medra.toml
        may run one. Each comes with how it would be written there (`medra_toml`), to read and copy by hand."""
        if limit is not None and limit < 1:
            raise HTTPException(422, "limit must be at least 1")
        return connectors.directory.programs(q[:200], min(limit or settings.connector_catalog_results, settings.connector_catalog_results))

    @app.post("/connectors", dependencies=[Depends(authorize)])
    async def add_connector(request: ConnectorAdd) -> dict[str, Any]:
        """Adds a connector from the catalog, or a remote one by its address. Only the catalog can add one that runs a
        program on the server, and only with the command the person was shown."""
        if request.catalog:
            entry = next((e for e in settings.connector_catalog if e.id == request.catalog), None)
            if entry is None:
                raise HTTPException(404, "there is no such entry in the catalog")
            setup = dict(setup=entry.setup, alternatives=entry.alternatives, fields=entry.fields, guide=entry.guide)
            if entry.transport == "stdio":
                if request.command is None or request.command.strip() != entry.shown_command():
                    raise HTTPException(409, "the command was not confirmed as it is")
                config = Connector(name=connectors.free_name(entry.id), title=entry.title, kind=entry.kind, transport="stdio", command=entry.command, args=entry.args, env=entry.env, effects=entry.effects, catalog=entry.id, **setup)
            else:
                url = (entry.url or request.url or "").strip()
                if not url:
                    raise HTTPException(422, "this service needs its address")
                check_url(url)
                config = Connector(name=connectors.free_name(entry.id), title=entry.title, kind=entry.kind, transport="http", url=url, scopes=entry.scopes, effects=entry.effects, catalog=entry.id, **setup)
        elif request.registry:
            if request.command:
                raise HTTPException(422, "a program can only be added from the catalog")
            row = await connectors.directory.find(request.registry)
            if row is None:
                raise HTTPException(404, "there is no such server in the registry")
            if not row.get("remotes"):
                raise HTTPException(422, "this server only runs as a program on the server: add it in medra.toml")
            remote = row["remotes"][0]
            title = shown_title(row)[:60]
            config = Connector(name=connectors.free_name(title), title=title, transport="http", url=remote["url"], fields=fields_of(remote), registry=row["name"])
        elif request.url:
            if request.command:
                raise HTTPException(422, "a program can only be added from the catalog")
            url = request.url.strip()
            check_url(url)
            host = urlparse(url).hostname or "connector"
            title = (request.title or "").strip()[:60] or host
            config = Connector(name=connectors.free_name(title.split(".")[0] if not request.title else title), title=title, transport="http", url=url)
        else:
            raise HTTPException(422, "say which entry of the catalog, or the address")
        if request.setup is not None and request.setup not in [k for k in [config.setup, *config.alternatives] if k]:
            raise HTTPException(422, "this service cannot be set up that way")
        given = {k: v for k, v in (request.values or {}).items()}
        if given or request.setup:
            # The values are checked before anything is added, so a value that does not fit leaves nothing behind.
            try:
                connectors.check_new(config, given, request.setup)
            except SetupError as error:
                raise HTTPException(422, str(error)) from error
        try:
            name = await connectors.add(config, start=not (given or request.setup))
        except ValueError as error:
            raise HTTPException(409, str(error)) from error
        if given or request.setup:
            try:
                await connectors.setup(name, given, request.setup)
            except SetupError as error:
                raise HTTPException(422, str(error)) from error
        return connectors.view(name)

    def check_url(url: str) -> None:
        parsed = urlparse(url)
        if parsed.scheme not in ("https", "http") or not parsed.hostname:
            raise HTTPException(422, "the address must start with https://")
        if parsed.username or parsed.password:
            raise HTTPException(422, "the address cannot carry a password")

    @app.delete("/connectors/{name}", dependencies=[Depends(authorize)])
    async def remove_connector(name: str) -> dict[str, bool]:
        known(name)
        try:
            await connectors.remove(name)
        except ValueError as error:
            raise HTTPException(409, str(error)) from error
        return {"removed": name not in connectors.live}

    @app.post("/connectors/{name}", dependencies=[Depends(authorize)])
    async def change_connector(name: str, request: ConnectorChange) -> dict[str, Any]:
        """Turns a connector on or off, or sets which agents may use it. The answer is the connector as it is now, read
        back after the change, so the phone shows what the server holds."""
        known(name)
        if request.agents is not None:
            strangers = [a for a in request.agents if a not in book.templates]
            if strangers:
                raise HTTPException(422, f"there is no agent called {strangers[0]}")
        await connectors.change(name, request.enabled, request.agents)
        return connectors.view(name)

    @app.post("/connectors/{name}/setup", dependencies=[Depends(authorize)])
    async def set_up(name: str, request: ConnectorSetup) -> dict[str, Any]:
        """Keeps the values the person gave (encrypted on the server; a secret is never sent back), checks them by
        connecting, and answers with the connector as it is after that: connected, needing a sign-in, or still needing
        setup with the reason."""
        known(name)
        try:
            await connectors.setup(name, request.values, request.setup, request.forget)
        except SetupError as error:
            raise HTTPException(422, str(error)) from error
        return connectors.view(name)

    @app.post("/connectors/{name}/reconnect", dependencies=[Depends(authorize)])
    async def reconnect_connector(name: str) -> dict[str, Any]:
        known(name)
        if not connectors.enabled(name):
            raise HTTPException(409, "the connector is off")
        await connectors.reconnect(name)
        return connectors.view(name)

    @app.post("/connectors/{name}/tools/{tool}", dependencies=[Depends(authorize)])
    async def choose_tool(name: str, tool: str, request: ToolChoice) -> dict[str, Any]:
        """Sets one tool to Always, Ask or Never, for every agent. The answer is the connector read back."""
        known(name)
        try:
            connectors.choose(name, tool, Permission(request.choice) if request.choice else None)
        except KeyError:
            raise HTTPException(404, "the connector has no such tool") from None
        return connectors.view(name)

    @app.post("/connectors/{name}/sign-in", dependencies=[Depends(authorize)])
    async def sign_in(name: str) -> dict[str, Any]:
        """The address the phone opens in the browser to sign in, or none when the connector connected without one."""
        known(name)
        if not connectors.enabled(name):
            raise HTTPException(409, "the connector is off")
        try:
            url = await connectors.sign_in(name)
        except SignInError as error:
            raise HTTPException(409, str(error)) from error
        return {"url": url, "connector": connectors.view(name)}

    @app.post("/connectors/{name}/sign-out", dependencies=[Depends(authorize)])
    async def sign_out(name: str) -> dict[str, Any]:
        known(name)
        await connectors.sign_out(name)
        return connectors.view(name)

    @app.get(CALLBACK, include_in_schema=False)
    async def signed_in(request: Request) -> HTMLResponse:
        """Where a service sends the person back. Only a state the server is waiting for goes on."""
        language = request.headers.get("accept-language", "").split(",")[0]
        name = connectors.complete(dict(request.query_params))
        back = settings.connector_return_link or None
        if name is None or request.query_params.get("error"):
            return page("Medra", in_language(settings.connector_sign_in_failed_page, language) or "", back)
        title = connectors.live[name].config.shown_name()
        return page(title, (in_language(settings.connector_signed_in_page, language) or "{connector}").format(connector=title), back)

    @app.get(CLIENT_DOCUMENT, include_in_schema=False)
    async def client_metadata() -> JSONResponse:
        document = client_document(settings)
        if document is None:
            raise HTTPException(404, "this server offers no client document")
        return JSONResponse(document)
