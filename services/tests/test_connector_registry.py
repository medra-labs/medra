"""The catalog's long tail: the MCP registry read a page at a time into a copy on the server, refreshed with
updated_since, searched here, and its server.json turned into the fields the phone asks for. A stand-in registry answers;
nothing goes to the internet."""

import json

import httpx2
import pytest
from fastapi.testclient import TestClient

from medra.connector_registry import Registry, compact, fields_of, fold_key, order_catalog, program_entry, rank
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


PROGRAM = {
    "server": {
        "name": "io.github.pkg/files",
        "title": "Local files",
        "description": "Reads files on the machine",
        "version": "2.1.0",
        "packages": [{"registryType": "npm", "identifier": "@pkg/files-mcp", "version": "2.1.0", "transport": {"type": "stdio"}, "environmentVariables": [{"name": "FILES_ROOT"}]}],
    },
    "_meta": {OFFICIAL: {"status": "active", "isLatest": True, "updatedAt": "2026-10-01T00:00:00Z"}},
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
                    PROGRAM,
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
    assert sorted(registry.servers) == ["ai.autorfp/mcp", "com.apify/web", "com.notion/mcp", "io.github.acme/weather", "io.github.pkg/files"]
    assert registry.complete and not registry.stale()
    assert all(q.get("version") == "latest" for q in stand.asked)
    # Kept on disk: a restart does not read it again.
    again = Registry(settings_for(tmp_path), httpx2.MockTransport(stand.handler))
    assert again.complete and len(again.servers) == 5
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


def row(name, title=None, updated=None, url=None, description="", packages=None):
    return {
        "name": name,
        "title": title,
        "description": description,
        "updated": updated,
        "remotes": [] if packages else [{"type": "streamable-http", "url": url or f"https://{name.replace('/', '.')}.example/mcp"}],
        **({"packages": packages} if packages else {}),
    }


CURATED = Settings().connector_catalog


@pytest.mark.parametrize(
    ("case", "query", "rows", "expected"),
    [
        (
            "curated first, then the registry by how recently each was updated",
            "",
            [row("a/old", "Old", "2025-01-01T00:00:00Z"), row("a/new", "New", "2026-09-01T00:00:00Z"), row("a/unknown", "Unknown")],
            [e.id for e in CURATED] + ["a/new", "a/old", "a/unknown"],
        ),
        (
            "a search finds GitHub's own entry on top, and the registry's GitHubs fold into the newest",
            "git",
            [
                row("com.gateway/github", "GitHub", "2026-01-01T00:00:00Z"),
                row("com.gateway/github-v2", "GitHub MCP Server v2", "2026-08-01T00:00:00Z"),
                row("io.github.someone/github-mcp", None, "2026-03-01T00:00:00Z"),
                row("x/gitlab", "GitLab", "2026-02-01T00:00:00Z"),
            ],
            ["github", "com.gateway/github-v2", "x/gitlab"],
        ),
        (
            "a match in the title or name beats a newer one that matches only in its description",
            "weather",
            [row("a/forecast", "Forecast", "2026-10-01T00:00:00Z", description="weather for any city"), row("b/weather", "Weather", "2025-05-01T00:00:00Z")],
            ["b/weather", "a/forecast"],
        ),
        (
            "the same address under two names shows once, and a curated address is the curated entry",
            "notes",
            [
                row("a/notes", "Notes", "2026-01-01T00:00:00Z", url="https://same.example/mcp"),
                row("b/jotter", "Jotter notes", "2026-02-01T00:00:00Z", url="https://same.example/mcp"),
                row("c/notion-notes", "Notion notes", "2026-03-01T00:00:00Z", url="https://mcp.notion.com/mcp"),
            ],
            ["notion", "b/jotter"],
        ),
        (
            "a server that only runs as a program is not shown",
            "files",
            [row("p/files", "Files", "2026-10-01T00:00:00Z", packages=[{"registry": "npm", "identifier": "files"}]), row("r/files", "Files remote", "2026-01-01T00:00:00Z")],
            ["google_drive", "r/files"],
        ),
    ],
)
def test_the_catalog_order_over_every_case(case, query, rows, expected):
    ordered = order_catalog(query, CURATED, rows, 40)
    assert [getattr(item, "id", None) or item["name"] for item in ordered] == expected, case


def test_the_catalog_order_stops_at_the_limit():
    rows = [row(f"a/s{i}", f"Service {chr(97 + i)}", f"2026-01-{i + 1:02d}T00:00:00Z") for i in range(9)]
    ordered = order_catalog("", CURATED, rows, len(CURATED) + 2)
    assert [getattr(i, "id", None) or i["name"] for i in ordered][-2:] == ["a/s8", "a/s7"]
    assert len(order_catalog("", CURATED, rows, 3)) == 3


@pytest.mark.parametrize(
    ("title", "name", "same_as"),
    [
        ("GitHub", "a/github", ("GitHub MCP Server", "b/github-mcp")),
        ("GitHub", "a/github", (None, "c/github-mcp-v2")),
        ("Weather 1.2", "a/weather", ("weather", "z/weather")),
        ("Notion", "a/notion", ("Notion-API", "b/notion")),
    ],
)
def test_near_duplicate_names_fold_into_one_key(title, name, same_as):
    assert fold_key(row(name, title)) == fold_key(row(same_as[1], same_as[0]))


@pytest.mark.parametrize(("one", "other"), [(("GitHub", "a/github"), ("GitLab", "a/gitlab")), (("Google Drive", "a/drive"), ("Google Calendar", "a/cal"))])
def test_different_services_keep_their_own_keys(one, other):
    assert fold_key(row(one[1], one[0])) != fold_key(row(other[1], other[0]))


def test_a_server_that_only_runs_as_a_program_is_listed_for_medra_toml_not_for_the_phone(tmp_path):
    stand = Stand()
    settings = settings_for(tmp_path, connector_key_env="MEDRA_TEST_NO_KEY")
    app = create_app(settings=settings, provider_of=lambda s, n: None)
    hub: Connectors = app.state.connectors
    hub.directory.transport = httpx2.MockTransport(stand.handler)
    with TestClient(app) as client:
        import asyncio

        asyncio.run(hub.directory.refresh())
        assert "io.github.pkg/files" not in [r["id"] for r in client.get("/connectors/catalog", params={"q": "files"}).json()]
        programs = client.get("/connectors/registry/programs", params={"q": "files"}).json()
        assert [p["name"] for p in programs] == ["io.github.pkg/files"]
        assert programs[0]["medra_toml"] == {"transport": "stdio", "command": "npx", "args": ["-y", "@pkg/files-mcp@2.1.0"], "env": {"FILES_ROOT": "${FILES_ROOT}"}}
        assert client.post("/connectors", json={"registry": "io.github.pkg/files"}).status_code == 422


@pytest.mark.parametrize(
    ("package", "command", "args"),
    [
        ({"registry": "npm", "identifier": "@a/b", "version": "1.0.0"}, "npx", ["-y", "@a/b@1.0.0"]),
        ({"registry": "pypi", "identifier": "b-mcp", "version": "0.3"}, "uvx", ["b-mcp==0.3"]),
        ({"registry": "oci", "identifier": "ghcr.io/a/b", "version": "2"}, "docker", ["run", "-i", "--rm", "ghcr.io/a/b:2"]),
        ({"registry": "nuget", "identifier": "B"}, None, None),
    ],
)
def test_each_kind_of_package_is_written_as_medra_toml_would_run_it(package, command, args):
    entry = program_entry({"packages": [{"transport": "stdio", "env": [], **package}]})
    assert (entry and entry["command"], entry and entry["args"]) == (command, args)


def test_a_registry_copy_kept_in_an_older_form_is_read_again(tmp_path):
    settings = settings_for(tmp_path)
    settings.connectors_dir.mkdir(parents=True)
    (settings.connectors_dir / "registry.json").write_text(json.dumps({"source": SOURCE, "complete": True, "servers": [row("a/b")]}))
    assert Registry(settings).servers == {}


@pytest.mark.parametrize(("entry_id", "first", "other"), [("home_assistant", "token", "sign_in"), ("github", "token", "own_client")])
def test_home_assistant_and_github_start_with_a_token(entry_id, first, other, tmp_path):
    hub = Connectors(Settings(connectors_dir=tmp_path / "connectors", connector_registry_url=""), {})
    entry = next(e for e in hub.settings.connector_catalog if e.id == entry_id)
    shown = hub.catalog_row(entry)
    assert (shown["setup"], shown["alternatives"]) == (first, [other])
    assert [f["name"] for f in shown["fields"]] == ["token"]
    assert shown["guide"]["id"] == f"{entry_id}.token"


def test_githubs_token_guide_names_its_scopes_and_links_to_the_tokens_page(tmp_path):
    hub = Connectors(Settings(connectors_dir=tmp_path / "connectors", connector_registry_url=""), {})
    guide = hub.catalog_row(next(e for e in hub.settings.connector_catalog if e.id == "github"))["guide"]
    assert any((s["link"] or "").startswith("https://github.com/settings/tokens") for s in guide["steps"])
    words = " ".join(s["text"]["en"] for s in guide["steps"])
    assert "repo" in words and "read:org" in words
