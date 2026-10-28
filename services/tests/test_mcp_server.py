"""Medra's own MCP server: a coding agent paired like a phone builds and changes apps with the app maker's tools, through
a real MCP client over Streamable HTTP, on a working copy that touches the person's app only when it is delivered."""

import base64
import json
from contextlib import asynccontextmanager
from datetime import date
from pathlib import Path

import httpx2
import pytest
from fastapi.testclient import TestClient
from mcp import Client
from mcp.client.streamable_http import streamable_http_client
from mcp.types import ImageContent, TextContent
from starlette.applications import Starlette
from starlette.routing import Route

import medra.mcp_server as mcp_server
from medra.apps.book import AppBook
from medra.check import library_reader
from medra.devices import Device
from medra.maker.render import Render
from medra.mcp_server import APP, CLOSE, GRANTS, LIST, OPEN, SKILL, WIDGET, McpServer, allowed
from medra.pair import devices_of
from medra.server import create_app
from medra.settings import Settings

pytestmark = pytest.mark.skipif(library_reader(Settings()) is None, reason="the library's reader needs Node and its bundle")

PNG = base64.b64decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==")
WIDGET_PROGRAM = 'root = Reply([s, t])\ns = Stat("Hoy", "1,2 l")\nt = Text("Faltan 800 ml")'


def settings(tmp_path: Path, on: bool = True) -> Settings:
    return Settings(
        apps_dir=tmp_path / "apps",
        notes_dir=tmp_path / "notes",
        agents_dir=tmp_path / "agents",
        app_maker_dir=tmp_path / "maker",
        conversations_dir=tmp_path / "conversations",
        devices_file=tmp_path / "devices.json",
        pairing_file=tmp_path / "pairing.json",
        mcp_server={"on": on, "copies_dir": tmp_path / "copies"},
    )


class DrawingRenderer:
    """Stands in for the browser: every render is clean and writes a small picture, as Chromium would."""

    available = True

    def __init__(self, settings, folder):
        self.folder = folder
        self.pictures = None

    def draw(self, name, theme, report):
        path = Path(self.folder) / f"{name}-{theme}.png"
        path.write_bytes(PNG)
        return Render(name, theme, path, report)

    async def screen(self, tree, state, context, tools, name):
        return [self.draw("screen", t, {"measure": {"width": 360, "height": 700}}) for t in ("light", "dark")], {"full_screen_part": False, "approximated": ["Stat"], "boxed": [], "parts": 0}

    async def widget(self, tree, state, name, lang, context=None, tools=None):
        return [self.draw(f"widget-{s}", t, {"widget": {"cut": [], "empty": False}}) for s in ("small", "medium", "large") for t in ("light", "dark")]

    async def run_part(self, props, context, tools, taps):
        return {"faults": [], "calls": []}


class NoPictures:
    async def many(self, finds):
        return {}


def served(cfg: Settings, book: AppBook | None = None) -> McpServer:
    book = book or AppBook(cfg, today=date(2026, 10, 28))
    return McpServer(cfg, book, devices_of(cfg), library_reader(cfg), {"app_data", "net_fetch"}, renderer_of=DrawingRenderer, pictures=NoPictures())


@asynccontextmanager
async def connected(server: McpServer, token: str | None):
    """A real MCP client over Streamable HTTP, against the endpoint as the server mounts it."""
    asgi = Starlette(routes=[Route(server.settings.mcp_server.path, endpoint=server, methods=["GET", "POST", "DELETE"])])
    headers = {"Authorization": f"Bearer {token}"} if token else {}
    async with server.running():
        async with httpx2.AsyncClient(transport=httpx2.ASGITransport(app=asgi), base_url="http://medra.test", headers=headers) as http:
            async with Client(streamable_http_client("http://medra.test/mcp", http_client=http)) as client:
                yield client


def said(result) -> str:
    return "\n".join(c.text for c in result.content if isinstance(c, TextContent))


async def opened(client, **args) -> str:
    result = await client.call_tool(OPEN, args)
    assert not result.is_error, said(result)
    return said(result).split()[2]


@pytest.mark.anyio
async def test_an_agent_changes_an_existing_app_and_the_live_app_waits_for_delivery(tmp_path):
    cfg = settings(tmp_path)
    book = AppBook(cfg, today=date(2026, 10, 28))
    app_id = book.create("hydration", {"what": "Agua"}, True, "es")["id"]
    server = served(cfg, book)
    _, token = server.devices.add_agent("Claude Code", ["apps", "widgets"])
    async with connected(server, token) as client:
        names = {t.name for t in (await client.list_tools()).tools}
        assert {LIST, OPEN, CLOSE, SKILL, "app_read", "app_write", "app_check", "app_look", "app_try", "app_deliver", "app_versions", "app_rollback"} <= names
        listed = json.loads(said(await client.call_tool(LIST, {})))
        assert [a["id"] for a in listed["apps"]] == [app_id] and listed["widgets"] == []

        copy = await opened(client, app=app_id, summary="Un widget con lo que falta")
        assert app_id in said(await client.call_tool("app_read", {"copy": copy, "what": "app"}))
        await client.call_tool("app_write", {"copy": copy, "target": "widget", "content": WIDGET_PROGRAM})
        # Written on the copy only: the person's app is as it was, and delivery waits for the check and the look.
        assert not book.instance(app_id).widget_screen
        assert "not delivered" in said(await client.call_tool("app_deliver", {"copy": copy})).lower()
        assert not book.instance(app_id).widget_screen

        checked = said(await client.call_tool("app_check", {"copy": copy}))
        assert "passes every check" in checked, checked
        look = await client.call_tool("app_look", {"copy": copy})
        images = [c for c in look.content if isinstance(c, ImageContent)]
        labels = [c.text for c in look.content if isinstance(c, TextContent)][1:]
        assert len(images) == 8 and all(i.mime_type == "image/png" and base64.b64decode(i.data) == PNG for i in images)
        assert {f"widget-{s}-{t}" for s in ("small", "medium", "large") for t in ("light", "dark")} | {"screen-light", "screen-dark"} == set(labels)
        tried = said(await client.call_tool("app_try", {"copy": copy, "calls": [{"action": "add", "values": {"value": 250}}]}))
        assert "250" in tried or "add" in tried
        assert book.get(app_id)["data"].get("entries") in (None, []), "trying writes to the copy's data, never the person's"

        delivered = said(await client.call_tool("app_deliver", {"copy": copy}))
        assert app_id in delivered, delivered
        assert book.get(app_id)["widget_program"].startswith("root = Reply([s, t])")

        versions = json.loads(said(await client.call_tool("app_versions", {"app": app_id})))["versions"]
        assert [v["n"] for v in versions][:2] == [2, 1] and versions[0]["summary"] == "Un widget con lo que falta"
        back = await client.call_tool("app_rollback", {"app": app_id, "version": 1})
        assert not back.is_error and not book.instance(app_id).widget_screen
        assert json.loads(said(await client.call_tool("app_versions", {"app": app_id})))["versions"][0]["by"] == {"kind": "agent", "id": f"mcp:{server.devices.all()[0].id}"}


@pytest.mark.anyio
async def test_a_new_app_is_made_once_and_a_second_delivery_changes_it(tmp_path):
    cfg = settings(tmp_path)
    server = served(cfg)
    _, token = server.devices.add_agent("Cursor", ["apps"])
    async with connected(server, token) as client:
        copy = await opened(client)
        started = said(await client.call_tool("app_new", {"copy": copy, "template": "hydration", "params": {"what": "Agua", "cups": "250, 750"}, "language": "es"}))
        assert "hydration" in started
        assert server.book.listing() == [], "a new app lives in the copy until it is delivered"
        for tool in ("app_check", "app_look", "app_deliver"):
            await client.call_tool(tool, {"copy": copy})
        [made] = server.book.listing()
        await client.call_tool("app_params", {"copy": copy, "params": {"cups": "250, 500"}})
        for tool in ("app_check", "app_look", "app_deliver"):
            await client.call_tool(tool, {"copy": copy})
        [again] = server.book.listing()
        assert again["id"] == made["id"] and server.book.get(made["id"])["params"]["cups"] == "250, 500"
        closed = await client.call_tool(CLOSE, {"copy": copy})
        assert not closed.is_error and not list((tmp_path / "copies").iterdir())


@pytest.mark.anyio
async def test_who_is_let_in(tmp_path):
    cfg = settings(tmp_path)
    server = served(cfg)
    devices = server.devices
    _, agent = devices.add_agent("Codex", ["apps"])
    devices.new_code()
    pending = json.loads(cfg.pairing_file.read_text())
    assert pending
    asgi = Starlette(routes=[Route("/mcp", endpoint=server, methods=["GET", "POST", "DELETE"])])
    body = {"jsonrpc": "2.0", "id": 1, "method": "tools/list"}
    async with server.running():
        async with httpx2.AsyncClient(transport=httpx2.ASGITransport(app=asgi), base_url="http://medra.test") as http:
            assert (await http.post("/mcp", json=body)).status_code == 401
            assert (await http.post("/mcp", json=body, headers={"Authorization": "Bearer wrong"})).status_code == 401
    # A revoked agent is refused at once, by a real client too.
    async with connected(server, agent) as client:
        assert (await client.list_tools()).tools
    devices.revoke(devices.all()[0].id)
    with pytest.raises(Exception):
        async with connected(server, agent) as client:
            await client.list_tools()
    # Off, the endpoint is not there at all.
    off = served(settings(tmp_path / "off", on=False))
    _, token = off.devices.add_agent("Codex", ["apps"])
    async with off.running():
        async with httpx2.AsyncClient(transport=httpx2.ASGITransport(app=Starlette(routes=[Route("/mcp", endpoint=off, methods=["POST"])])), base_url="http://medra.test") as http:
            assert (await http.post("/mcp", json=body, headers={"Authorization": f"Bearer {token}"})).status_code == 404


GRANT_SETS = [[], ["apps"], ["widgets"], ["apps", "widgets"]]


@pytest.mark.anyio
@pytest.mark.parametrize("kind", [APP, WIDGET])
@pytest.mark.parametrize("grants", GRANT_SETS, ids=["none", "apps", "widgets", "both"])
async def test_every_tool_is_decided_by_the_grants_for_each_kind(tmp_path, monkeypatch, grants, kind):
    """The whole table: every tool the server lists, for an app and for a standalone widget, under every set of grants."""
    cfg = settings(tmp_path)
    book = AppBook(cfg, today=date(2026, 10, 28))
    target = book.create("hydration", {"what": "Agua"}, True, "es")["id"]
    monkeypatch.setattr(mcp_server, "standalone_widget", lambda row: kind == WIDGET and row.get("id") == target)
    server = served(cfg, book)
    client, _ = server.devices.add_agent("Agent", grants)
    copy = server._new_copy(client, target, kind, None)
    refusal = server.said("not_granted", grants="")[:30]
    args = {
        LIST: {}, SKILL: {"name": "app-maker"}, OPEN: {"app": target}, CLOSE: {"copy": copy.id},
        "app_versions": {"app": target}, "app_rollback": {"app": target, "version": 1},
        "app_new": {"copy": copy.id, "template": "hydration", "language": "es"}, "app_read": {"copy": copy.id},
        "app_write": {"copy": copy.id, "target": "widget", "content": WIDGET_PROGRAM}, "app_patch": {"copy": copy.id, "target": "widget", "find": "x", "replace": "y"},
    }
    for name in server.names():
        result = await server.call(client, name, args.get(name, {"copy": copy.id}))
        touches = None if name in (LIST, SKILL) else kind
        let_in = allowed(client, touches)
        assert let_in == (bool(grants) if touches is None else {APP: "apps", WIDGET: "widgets"}[kind] in grants)
        assert said(result).startswith(refusal) != let_in, (name, grants, kind, said(result))
    # Without a client, or with a phone, nothing is let in.
    assert not allowed(None, None) and not allowed(Device("p", "Phone", "x", 0.0, kind="phone", grants=list(GRANTS)), APP)


@pytest.mark.anyio
async def test_a_copy_is_its_agents_own(tmp_path):
    cfg = settings(tmp_path)
    book = AppBook(cfg, today=date(2026, 10, 28))
    target = book.create("hydration", {"what": "Agua"}, True, "es")["id"]
    server = served(cfg, book)
    one, _ = server.devices.add_agent("One", ["apps"])
    other, _ = server.devices.add_agent("Other", ["apps"])
    copy = server._new_copy(one, target, APP, None)
    result = await server.call(other, "app_read", {"copy": copy.id})
    assert result.is_error and copy.id in said(result)
    # Past copies_max the oldest copy closes.
    for _ in range(cfg.mcp_server.copies_max):
        server._new_copy(one, target, APP, None)
    assert copy.id not in server.copies and len([c for c in server.copies.values() if c.owner == one.id]) == cfg.mcp_server.copies_max


def test_the_server_mounts_mcp_and_keeps_agent_tokens_out_of_the_rest(tmp_path):
    cfg = settings(tmp_path).model_copy(update={"auth_token": "admin", "auth_required": True})
    with TestClient(create_app(cfg)) as client:
        admin = {"Authorization": "Bearer admin"}
        made = client.post("/devices/agents", json={"name": "Claude Code"}, headers=admin).json()
        assert made["device"]["kind"] == "agent" and made["device"]["grants"] == ["apps", "widgets"] and made["path"] == "/mcp"
        agent = {"Authorization": f"Bearer {made['token']}"}
        # Listed with the phones and removable the same way; its token does not open the rest of the API.
        assert [d["name"] for d in client.get("/devices", headers=admin).json()] == ["Claude Code"]
        assert client.get("/devices", headers=agent).status_code == 401
        assert client.post("/devices/agents", json={"name": "More"}, headers=agent).status_code == 401
        rpc = {"Accept": "application/json, text/event-stream", "MCP-Protocol-Version": "2025-11-25"}
        listed = client.post("/mcp", json={"jsonrpc": "2.0", "id": 1, "method": "tools/list"}, headers={**agent, **rpc})
        assert listed.status_code == 200 and any(t["name"] == "copy_open" for t in listed.json()["result"]["tools"])
        assert client.post("/mcp", json={"jsonrpc": "2.0", "id": 1, "method": "tools/list"}, headers={**admin, **rpc}).status_code == 401
        assert client.delete(f"/devices/{made['device']['id']}", headers=admin).json() == {"ok": True}
        assert client.post("/mcp", json={"jsonrpc": "2.0", "id": 1, "method": "tools/list"}, headers={**agent, **rpc}).status_code == 401


def test_pairing_an_agent_from_the_command_line_prints_how_to_connect(tmp_path, capsys):
    from medra.pair import main

    cfg = settings(tmp_path)
    assert main(["--agent", "Claude Code", "--url", "https://medra.example.org", "--grants", "apps"], cfg) == 0
    out = capsys.readouterr().out
    assert "claude mcp add --transport http medra https://medra.example.org/mcp --header" in out
    [agent] = devices_of(cfg).all()
    assert agent.kind == "agent" and agent.grants == ["apps"] and agent.token_sha256 not in out
    assert main(["--agent", "X", "--grants", "notes"], cfg) == 2
