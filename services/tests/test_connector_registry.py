"""The catalog's long tail: the MCP registry read a page at a time into a copy on the server, refreshed with
updated_since, searched here, and its server.json turned into the fields the phone asks for. A stand-in registry answers;
nothing goes to the internet."""

import json

import httpx2
import pytest
from fastapi.testclient import TestClient

from medra.connector_registry import Registry, compact, fields_of, rank
from medra.connectors import Connectors
from medra.server import create_app
from medra.settings import Settings

SOURCE = "https://registry.test/v0.1/servers"
OFFICIAL = "io.modelcontextprotocol.registry/official"


def server(name, title=None, description="", remotes=None, status="active", latest=True):
    return {
        "server": {"name": name, "title": title, "description": description, "version": "1.0.0", "remotes": remotes if remotes is not None else [{"type": "streamable-http", "url": f"https://{name.split('/')[-1]}.example/mcp"}]},
        "_meta": {OFFICIAL: {"status": status, "isLatest": latest}},
    }


APIFY = {
    "type": "streamable-http",
    "url": "https://avalonai--web.apify.actor/mcp",
    "headers": [
        {
            "name": "Authorization",
            "description": "Apify API token as a Bearer token",
            "isRequired": True,
            "isSecret": True,
            "value": "Bearer {apify_token}",
            "variables": {"apify_token": {"description": "Your Apify API token", "isRequired": True, "isSecret": True}},
        }
    ],
}
REGIONAL = {
    "type": "streamable-http",
    "url": "https://{api_host}/mcp",
    "variables": {"api_host": {"description": "Your region's host", "isRequired": True, "choices": ["api.eu.example", "api.us.example"]}},
    "headers": [{"name": "X-API-Key", "description": "Your key", "isSecret": True, "isRequired": True}],
}


class Stand:
    """A registry with two pages, and what changed since, that records what it was asked."""

    def __init__(self):
        self.asked: list[dict] = []
        self.pages = {
            None: {"servers": [server("io.github.acme/weather", "Weather", "Forecasts for any city"), server("com.apify/web", "Web content", remotes=[APIFY])], "metadata": {"nextCursor": "page2"}},
            "page2": {
                "servers": [
                    server("ai.example/old", "Old one", status="deprecated"),
                    server("ai.example/sse-only", "SSE only", remotes=[{"type": "sse", "url": "https://sse.example/sse"}]),
                    server("ai.example/no-remote", "Package only", remotes=[]),
                    server("ai.autorfp/mcp", "AutoRFP", "Search RFP projects", remotes=[REGIONAL]),
                    server("com.notion/mcp", "Notion again", remotes=[{"type": "streamable-http", "url": "https://mcp.notion.com/mcp"}]),
                ],
                "metadata": {},
            },
        }
        self.since = {"servers": [server("io.github.acme/weather", "Weather", status="deleted"), server("dev.new/calendario", "Calendário", "Tu agenda")], "metadata": {}}

    def handler(self, request: httpx2.Request) -> httpx2.Response:
        query = dict(request.url.params)
        self.asked.append(query)
        if request.url.path.endswith("/versions/latest"):
            return httpx2.Response(200, json=server("io.github.solo/found", "Found by name"))
        if "search" in query:
            return httpx2.Response(200, json={"servers": [server("io.github.live/only", "Live result")], "metadata": {}})
        if "updated_since" in query:
            return httpx2.Response(200, json=self.since)
        return httpx2.Response(200, json=self.pages[query.get("cursor")])


def settings_for(tmp_path, **kw) -> Settings:
    return Settings(connectors_dir=tmp_path / "connectors", connector_registry_url=SOURCE, **kw)


@pytest.mark.anyio
async def test_the_registry_is_read_whole_then_only_what_changed(tmp_path):
    stand = Stand()
    registry = Registry(settings_for(tmp_path), httpx2.MockTransport(stand.handler))
    assert registry.stale()
    await registry.refresh()
    assert sorted(registry.servers) == ["ai.autorfp/mcp", "com.apify/web", "com.notion/mcp", "io.github.acme/weather"]
    assert registry.complete and not registry.stale()
    assert all(q.get("version") == "latest" for q in stand.asked)
    # Kept on disk: a restart does not read it again.
    again = Registry(settings_for(tmp_path), httpx2.MockTransport(stand.handler))
    assert again.complete and len(again.servers) == 4
    # The next read asks only for what changed: a deleted one goes, a new one comes.
    await again.refresh()
    assert "updated_since" in stand.asked[-1]
    assert "io.github.acme/weather" not in again.servers and "dev.new/calendario" in again.servers


@pytest.mark.anyio
async def test_a_first_read_that_stops_goes_on_from_where_it_was(tmp_path):
    stand = Stand()
    calls = {"n": 0}

    def flaky(request):
        calls["n"] += 1
        if calls["n"] == 2:
            return httpx2.Response(503)
        return stand.handler(request)

    registry = Registry(settings_for(tmp_path), httpx2.MockTransport(flaky))
    with pytest.raises(httpx2.HTTPStatusError):
        await registry.refresh()
    assert not registry.complete and registry.cursor == "page2"
    await registry.refresh()
    assert registry.complete and stand.asked[-1].get("cursor") == "page2"


@pytest.mark.anyio
async def test_search_matches_title_name_and_words_without_accents(tmp_path):
    stand = Stand()
    registry = Registry(settings_for(tmp_path), httpx2.MockTransport(stand.handler))
    await registry.refresh()
    await registry.refresh()
    assert [r["name"] for r in registry.search("calendario", 5)] == ["dev.new/calendario"]
    assert [r["name"] for r in registry.search("rfp", 5)] == ["ai.autorfp/mcp"]
    assert registry.search("nothing like this", 5) == []
    assert rank("cal", "Calendar") < rank("cal", "My calendar") < rank("rfp", "AutoRFP", "", "") + 10


@pytest.mark.parametrize(
    ("query", "title", "name", "words", "better_than"),
    [
        ("notion", "Notion", "com.notion/mcp", "", ("Notion helper", "x/notion-helper", "")),
        ("cal", "Calendar", "a/calendar", "", ("Planner", "a/planner", "calendar sync")),
    ],
)
def test_rank_puts_the_closer_match_first(query, title, name, words, better_than):
    assert rank(query, title, name, words) < rank(query, *better_than)


def test_server_json_becomes_the_fields_the_phone_asks_for():
    fields = fields_of(APIFY)
    assert [(f.name, f.header, f.template, f.secret, f.required) for f in fields] == [("apify_token", "Authorization", "Bearer {apify_token}", True, True)]
    fields = {f.name: f for f in fields_of(REGIONAL)}
    assert fields["api_host"].url and fields["api_host"].choices == ["api.eu.example", "api.us.example"]
    assert fields["X-API-Key"].header == "X-API-Key" and fields["X-API-Key"].secret
    # A fixed header is a field with its value as the default, not asked for.
    fixed = fields_of({"url": "https://x.example/mcp", "headers": [{"name": "X-Client", "value": "medra"}]})
    assert fixed[0].default == "medra" and not fixed[0].required
    assert compact({"name": "a/b", "remotes": [{"type": "sse", "url": "https://x"}]}, ["streamable-http"]) is None


def test_the_catalog_puts_medras_entries_first_then_the_registry(tmp_path):
    stand = Stand()
    settings = settings_for(tmp_path, connector_key_env="MEDRA_TEST_NO_KEY")
    app = create_app(settings=settings, provider_of=lambda s, n: None)
    hub: Connectors = app.state.connectors
    hub.directory.transport = httpx2.MockTransport(stand.handler)
    with TestClient(app) as client:
        import asyncio

        asyncio.run(hub.directory.refresh())
        rows = client.get("/connectors/catalog").json()
        sources = [r["source"] for r in rows]
        assert sources[: len(settings.connector_catalog)] == ["medra"] * len(settings.connector_catalog)
        assert "registry" in sources
        # A registry server at a curated entry's address is the curated one.
        assert "com.notion/mcp" not in [r["id"] for r in rows]
        found = client.get("/connectors/catalog", params={"q": "web"}).json()
        apify = next(r for r in found if r["id"] == "com.apify/web")
        assert apify["setup"] == "token" and [f["name"] for f in apify["fields"]] == ["apify_token"] and apify["guide"]["id"] == "token"
        found = client.get("/connectors/catalog", params={"q": "calendar"}).json()
        assert found[0]["id"] == "google_calendar"
        assert len(client.get("/connectors/catalog", params={"limit": 2}).json()) == 2
        # Added from the registry, it keeps the fields its server.json declares.
        added = client.post("/connectors", json={"registry": "ai.autorfp/mcp"}).json()
        assert added["registry"] == "ai.autorfp/mcp" and {f["name"] for f in added["setup"]["fields"]} >= {"api_host", "X-API-Key"}
        assert client.post("/connectors", json={"registry": "nobody/here"}).status_code in (404, 200)


@pytest.mark.anyio
async def test_until_the_first_read_is_complete_the_registrys_own_search_helps(tmp_path):
    stand = Stand()
    hub = Connectors(settings_for(tmp_path), {})
    hub.directory.transport = httpx2.MockTransport(stand.handler)
    rows = await hub.search("live")
    assert "io.github.live/only" in [r["id"] for r in rows]
    assert json.dumps(rows)  # what the phone reads is plain JSON
