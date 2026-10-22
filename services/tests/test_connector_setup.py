"""What a connector needs set up, for every kind of MCP server: the one rule (needed_setup) over a table of what servers
say, the values the phone gives and how they are refused, and each kind end to end against the fake servers
(fake_mcp.py and fake_auth.py): none, dynamic registration, a Client ID Metadata Document, the person's own client, an
API key header, a bearer token and a program with variables. No secret given in any of them may show up in an answer,
a file other than the encrypted vault, or the log."""

import asyncio
import json
import logging
import socket
import subprocess
import sys
import time
from pathlib import Path
from urllib.parse import parse_qs, urlparse

import httpx
import pytest
from fastapi.testclient import TestClient

from medra.connector_setup import (
    Declared,
    Evidence,
    SetupKind,
    apply_values,
    check_values,
    fields_for,
    guide_for,
    needed_setup,
)
from medra.connectors import Connectors, State
from medra.server import create_app
from medra.settings import CatalogEntry, Connector, SetupField, Settings

FAKE = str(Path(__file__).with_name("fake_mcp.py"))
KEY = "MEDRA_TEST_CONNECTOR_KEY"
API_KEY = "sk-live-7f3a91c2e4b8d6f0"
WRONG = "sk-wrong-000000000000"


class Scripted:
    async def stream(self, messages, *, model, temperature=None, tools=None):
        yield "ok"


def free_port() -> int:
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


class Fake:
    def __init__(self, mode: str, *flags: str):
        self.port = free_port()
        self.base = f"http://127.0.0.1:{self.port}"
        self.process = subprocess.Popen([sys.executable, FAKE, mode, str(self.port), *flags], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        end = time.monotonic() + 20
        while time.monotonic() < end:
            try:
                httpx.get(self.base + "/mcp", timeout=1)
                return
            except httpx.HTTPError:
                time.sleep(0.05)
        raise AssertionError("the fake server did not start")

    @property
    def url(self) -> str:
        return self.base + "/mcp"

    def stop(self) -> None:
        self.process.terminate()
        self.process.wait()


@pytest.fixture
def fake():
    servers: list[Fake] = []

    def start(mode: str, *flags: str) -> Fake:
        server = Fake(mode, *flags)
        servers.append(server)
        return server

    yield start
    for server in servers:
        server.stop()


@pytest.fixture(autouse=True)
def key(monkeypatch):
    monkeypatch.setenv(KEY, "a long random text that only this server knows")


def settings_for(tmp_path, *connectors, **kw) -> Settings:
    values = dict(
        connectors=list(connectors),
        connectors_dir=tmp_path / "connectors",
        connector_retry_seconds=0.2,
        connector_retry_max_seconds=0.5,
        connector_key_env=KEY,
        public_url="https://medra.test",
        connector_allow_private=True,
        connector_client_metadata=False,
        connector_setup_wait_seconds=15,
        auth_required=False,
    )
    values.update(kw)
    return Settings(**values)


async def until(check, seconds=20.0):
    end = time.monotonic() + seconds
    while time.monotonic() < end:
        if check():
            return
        await asyncio.sleep(0.05)
    raise AssertionError("it did not happen in time")


# The one rule, over every kind of server.

HEADER = SetupField(name="api_key", header="X-API-Key")
BEARER = SetupField(name="api_key", header="Authorization", template="Bearer {api_key}")
ENV = SetupField(name="token", env="API_TOKEN")
URL_PART = SetupField(name="region", url=True, choices=["eu", "us"])


@pytest.mark.parametrize(
    ("case", "evidence", "declared", "document", "expected"),
    [
        ("a program that names nothing", Evidence(transport="stdio"), Declared(), False, SetupKind.NONE),
        ("a program with variables", Evidence(transport="stdio"), Declared(fields=(ENV,)), False, SetupKind.ENV),
        ("not reached yet", Evidence(status=None), Declared(), False, SetupKind.UNKNOWN),
        ("answers without anything", Evidence(status=200), Declared(), False, SetupKind.NONE),
        ("a server error is not a setup", Evidence(status=500), Declared(), False, SetupKind.NONE),
        ("401, metadata, registration", Evidence(status=401, challenge="bearer", resource_metadata=True, auth_server=True, registration=True), Declared(), False, SetupKind.SIGN_IN),
        ("401, metadata, takes the document", Evidence(status=401, challenge="bearer", resource_metadata=True, auth_server=True, cimd=True), Declared(), True, SetupKind.SIGN_IN),
        ("401, the document but none to offer", Evidence(status=401, challenge="bearer", resource_metadata=True, auth_server=True, cimd=True), Declared(), False, SetupKind.OWN_CLIENT),
        ("401, neither registration nor document", Evidence(status=401, challenge="bearer", resource_metadata=True, auth_server=True), Declared(), True, SetupKind.OWN_CLIENT),
        ("401, metadata whose server cannot be read", Evidence(status=401, challenge="bearer", resource_metadata=True), Declared(), False, SetupKind.SIGN_IN),
        ("401, only the legacy server metadata", Evidence(status=401, challenge="bearer", auth_server=True, registration=True), Declared(), False, SetupKind.SIGN_IN),
        ("200 now, a sign-in later, own client (Google)", Evidence(status=200, resource_metadata=True, auth_server=True), Declared(), True, SetupKind.OWN_CLIENT),
        ("200 now, a sign-in that registers (optional)", Evidence(status=200, resource_metadata=True, auth_server=True, registration=True), Declared(), False, SetupKind.SIGN_IN),
        ("401 with a Bearer challenge and no metadata", Evidence(status=401, challenge="bearer"), Declared(), False, SetupKind.TOKEN),
        ("401 with nothing more", Evidence(status=401), Declared(), False, SetupKind.HEADERS),
        ("403 with a Basic challenge", Evidence(status=403, challenge="basic"), Declared(), False, SetupKind.HEADERS),
        ("the registry declares a bearer header", Evidence(status=None), Declared(fields=(BEARER,)), False, SetupKind.TOKEN),
        ("the registry declares an API key header", Evidence(status=401), Declared(fields=(HEADER,)), False, SetupKind.HEADERS),
        ("the registry declares only a part of the address", Evidence(status=200), Declared(fields=(URL_PART,)), False, SetupKind.NONE),
        ("a catalog entry knows better than the server", Evidence(status=200), Declared(setup=SetupKind.OWN_CLIENT), False, SetupKind.OWN_CLIENT),
        ("a catalog entry says token, the server signs in", Evidence(status=401, resource_metadata=True, auth_server=True, registration=True), Declared(setup=SetupKind.TOKEN), False, SetupKind.TOKEN),
        ("a program the catalog says needs nothing", Evidence(transport="stdio"), Declared(setup=SetupKind.NONE, fields=(ENV,)), False, SetupKind.NONE),
    ],
)
def test_needed_setup(case, evidence, declared, document, expected):
    assert needed_setup(evidence, declared, document) is expected, case


@pytest.mark.parametrize(
    ("kind", "declared", "names"),
    [
        (SetupKind.NONE, Declared(), []),
        (SetupKind.SIGN_IN, Declared(), []),
        (SetupKind.SIGN_IN, Declared(fields=(URL_PART,)), ["region"]),
        (SetupKind.OWN_CLIENT, Declared(), ["client_id", "client_secret"]),
        (SetupKind.TOKEN, Declared(), ["token"]),
        (SetupKind.TOKEN, Declared(fields=(BEARER,)), ["api_key"]),
        (SetupKind.HEADERS, Declared(), ["header_name", "header_value"]),
        (SetupKind.HEADERS, Declared(fields=(HEADER,)), ["api_key"]),
        (SetupKind.ENV, Declared(fields=(ENV,)), ["token"]),
        (SetupKind.UNKNOWN, Declared(fields=(URL_PART,)), ["region"]),
    ],
)
def test_the_fields_each_kind_asks_for(kind, declared, names):
    assert [f.name for f in fields_for(kind, declared)] == names


def test_the_guide_is_the_services_own_for_that_way_then_the_kinds():
    guides = Settings().connector_guides
    assert guide_for(SetupKind.TOKEN, "github", guides) == "github.token"
    assert guide_for(SetupKind.OWN_CLIENT, "github", guides) == "github.own_client"
    assert guide_for(SetupKind.OWN_CLIENT, "google_calendar", guides) == "google_calendar"
    assert guide_for(SetupKind.SIGN_IN, "home_assistant", guides) == "sign_in"
    assert guide_for(SetupKind.HEADERS, None, guides) == "headers"
    assert guide_for(SetupKind.ENV, "nothing_like_it", guides) == "env"
    assert guide_for(SetupKind.NONE, "notion", guides) is None
    assert guide_for(SetupKind.UNKNOWN, None, guides) is None
    # Every kind that needs steps has a general guide, and every curated entry's guide exists.
    for kind in (SetupKind.SIGN_IN, SetupKind.OWN_CLIENT, SetupKind.TOKEN, SetupKind.HEADERS, SetupKind.ENV):
        assert kind.value in guides
    for entry in Settings().connector_catalog:
        assert guide_for(SetupKind(entry.setup or "none"), entry.guide, guides) is not None or entry.setup == "none", entry.id


def test_the_guides_put_in_this_servers_callback_url(tmp_path):
    hub = Connectors(settings_for(tmp_path), {})
    row = next(r for r in hub.catalog() if r["id"] == "google_calendar")
    copies = [s for s in row["guide"]["steps"] if s["copies"] == "callback_url"]
    assert copies and copies[0]["copy"] == "https://medra.test/connectors/oauth/callback"
    assert all(s["link"] is None or s["link"].startswith("https://") for s in row["guide"]["steps"])
    plain = Connectors(settings_for(tmp_path, public_url=None), {})
    row = next(r for r in plain.catalog() if r["id"] == "slack")
    assert [s["copy"] for s in row["guide"]["steps"] if s["copies"]] == [None]


@pytest.mark.parametrize(
    ("given", "error"),
    [
        ({"nobody": "x"}, "does not take it"),
        ({"token": "abc\r\nX-Evil: 1"}, "line break"),
        ({"token": "abc\x00"}, "control character"),
        ({"token": "x" * 5000}, "longer than"),
        ({"region": "mars"}, "one of"),
        ({"region": "eu/../admin"}, "one of"),
        ({"header_name": "X Bad"}, "not a header name"),
    ],
)
def test_bad_values_are_refused_with_why(given, error):
    fields = [*fields_for(SetupKind.TOKEN, Declared()), URL_PART, *fields_for(SetupKind.HEADERS, Declared())]
    with pytest.raises(ValueError, match=error):
        check_values(fields, given, 4096)


def test_a_url_part_without_choices_takes_only_plain_characters():
    with pytest.raises(ValueError, match="only letters"):
        check_values([SetupField(name="slug", url=True)], {"slug": "a/b?c"}, 4096)
    assert check_values([SetupField(name="slug", url=True)], {"slug": " my-project "}, 4096) == {"slug": "my-project"}


def test_values_go_where_each_field_says():
    config = Connector(name="x", transport="http", url="https://{region}.example.com/{slug}/mcp")
    fields = [URL_PART, SetupField(name="slug", url=True), BEARER, SetupField(name="header_name", secret=False), SetupField(name="header_value", header="@header_name"), ENV]
    url, headers, env, secrets = apply_values(config, fields, {"region": "eu", "slug": "p 1", "api_key": API_KEY, "header_name": "X-Team", "header_value": "blue", "token": "t"})
    assert url == "https://eu.example.com/p%201/mcp"
    assert headers == {"Authorization": f"Bearer {API_KEY}", "X-Team": "blue"}
    assert env == {"API_TOKEN": "t"}
    assert API_KEY in secrets and "blue" in secrets


# Each kind end to end, through the server's routes.


def wait_state(client: TestClient, name: str, *states: str, seconds: float = 20) -> dict:
    end = time.monotonic() + seconds
    row: dict = {}
    while time.monotonic() < end:
        row = next((c for c in client.get("/connectors").json() if c["name"] == name), {})
        if row.get("state") in states:
            return row
        time.sleep(0.05)
    raise AssertionError(f"{name} stayed {row.get('state')}: {row.get('error')}")


def app_for(tmp_path, *connectors, **kw):
    return create_app(settings=settings_for(tmp_path, *connectors, **kw), provider_of=lambda s, n: Scripted())


def test_a_server_that_wants_nothing_connects_with_nothing_to_set_up(tmp_path, fake):
    server = fake("http")
    with TestClient(app_for(tmp_path)) as client:
        added = client.post("/connectors", json={"url": server.url, "title": "Open"}).json()
        row = wait_state(client, added["name"], "connected")
        assert row["setup"]["kind"] == "none" and row["setup"]["fields"] == [] and row["setup"]["guide"] is None
        assert row["reason"] is None


def test_dynamic_registration_needs_only_a_sign_in(tmp_path, fake):
    server = fake("oauth")
    with TestClient(app_for(tmp_path)) as client:
        added = client.post("/connectors", json={"url": server.url, "title": "Cal"}).json()
        row = wait_state(client, added["name"], "needs_sign_in")
        assert row["setup"]["kind"] == "sign_in" and row["setup"]["fields"] == []
        assert row["reason"] == "sign_in" and row["setup"]["guide"]["id"] == "sign_in"
        assert row["setup"]["callback_url"] == "https://medra.test/connectors/oauth/callback"


def test_a_client_id_metadata_document_needs_only_a_sign_in(tmp_path, fake):
    server = fake("oauth", "cimd", "no-dcr")
    with TestClient(app_for(tmp_path, connector_client_metadata=True)) as client:
        added = client.post("/connectors", json={"url": server.url, "title": "Doc"}).json()
        row = wait_state(client, added["name"], "needs_sign_in")
        assert row["setup"]["kind"] == "sign_in"
    # Without a document to offer, the same service needs the person's own client.
    server = fake("oauth", "cimd", "no-dcr")
    with TestClient(app_for(tmp_path / "b", connector_client_metadata=False)) as client:
        added = client.post("/connectors", json={"url": server.url, "title": "Doc"}).json()
        row = wait_state(client, added["name"], "needs_setup")
        assert row["setup"]["kind"] == "own_client" and row["reason"] == "missing"


def test_a_service_that_needs_your_own_client_checks_it_then_signs_in(tmp_path, fake, caplog):
    caplog.set_level(logging.DEBUG)
    server = fake("oauth", "no-dcr")
    secret = "own-secret"
    with TestClient(app_for(tmp_path)) as client:
        added = client.post("/connectors", json={"url": server.url, "title": "Like Google"}).json()
        name = added["name"]
        row = wait_state(client, name, "needs_setup")
        assert row["setup"]["kind"] == "own_client" and row["reason"] == "missing"
        assert [f["name"] for f in row["setup"]["fields"]] == ["client_id", "client_secret"]
        assert row["setup"]["guide"]["id"] == "own_client"
        # A client the service does not know is said plainly, and nothing signs in.
        answer = client.post(f"/connectors/{name}/setup", json={"values": {"client_id": "made-up.apps.example", "client_secret": "nope-secret-123"}}).json()
        assert answer["state"] == "needs_setup" and answer["reason"] == "unknown_client"
        field = {f["name"]: f for f in answer["setup"]["fields"]}
        assert field["client_id"]["value"] == "made-up.apps.example" and field["client_secret"]["set"] is True and field["client_secret"]["value"] is None
        # The right one: the service knows it, and the sign-in goes on with it.
        answer = client.post(f"/connectors/{name}/setup", json={"values": {"client_id": "own-client", "client_secret": secret}}).json()
        assert answer["state"] == "needs_sign_in", answer
        url = client.post(f"/connectors/{name}/sign-in").json()["url"]
        assert "client_id=own-client" in url
        browser = httpx.get(url)
        back = urlparse(browser.headers["location"])
        client.get(f"{back.path}?{back.query}")
        row = wait_state(client, name, "connected")
        assert row["signed_in"] is True
        everything = json.dumps([row, answer, client.get("/connectors").json(), client.get("/connectors/catalog").json()])
        assert secret not in everything and "nope-secret-123" not in everything
    assert secret not in caplog.text and "nope-secret-123" not in caplog.text
    assert_kept_only_encrypted(tmp_path, [secret, "nope-secret-123"])


def test_an_api_key_header_is_asked_for_checked_and_refused_when_wrong(tmp_path, fake, caplog):
    caplog.set_level(logging.DEBUG)
    server = fake("apikey", API_KEY)
    with TestClient(app_for(tmp_path)) as client:
        added = client.post("/connectors", json={"url": server.url, "title": "Keyed"}).json()
        name = added["name"]
        row = wait_state(client, name, "needs_setup")
        assert row["setup"]["kind"] == "headers" and row["reason"] == "missing"
        assert row["setup"]["guide"]["id"] == "headers"
        # A value that would add a header of its own is refused, and nothing is kept.
        bad = client.post(f"/connectors/{name}/setup", json={"values": {"header_name": "X-API-Key", "header_value": "a\r\nX-Evil: yes"}})
        assert bad.status_code == 422 and "line break" in bad.json()["detail"]
        answer = client.post(f"/connectors/{name}/setup", json={"values": {"header_name": "X-API-Key", "header_value": WRONG}}).json()
        assert answer["state"] == "needs_setup" and answer["reason"] == "refused"
        answer = client.post(f"/connectors/{name}/setup", json={"values": {"header_value": API_KEY}}).json()
        assert answer["state"] == "connected", answer
        assert {f["name"]: f["set"] for f in answer["setup"]["fields"]} == {"header_name": True, "header_value": True}
        listing = client.get("/connectors").json()
        assert API_KEY not in json.dumps([answer, listing]) and WRONG not in json.dumps([answer, listing])
    assert API_KEY not in caplog.text and WRONG not in caplog.text
    assert_kept_only_encrypted(tmp_path, [API_KEY, WRONG])


def test_a_bearer_token_from_a_registry_entry_connects(tmp_path, fake, caplog):
    caplog.set_level(logging.DEBUG)
    server = fake("token", API_KEY)
    with TestClient(app_for(tmp_path)) as client:
        added = client.post("/connectors", json={"url": server.url, "title": "Bearer"}).json()
        name = added["name"]
        row = wait_state(client, name, "needs_setup")
        assert row["setup"]["kind"] == "token" and row["setup"]["guide"]["id"] == "token"
        answer = client.post(f"/connectors/{name}/setup", json={"values": {"token": WRONG}}).json()
        assert answer["reason"] == "refused" and "401" in answer["error"]
        # The refused token is kept and marked refused, so the card says so and offers to replace it.
        token = {f["name"]: f for f in answer["setup"]["fields"]}["token"]
        assert token["set"] is True and token["refused"] is True and token["value"] is None
    # Still marked after a restart, until the person replaces it.
    with TestClient(app_for(tmp_path)) as client:
        row = wait_state(client, name, "needs_setup")
        assert row["reason"] == "refused" and {f["name"]: f for f in row["setup"]["fields"]}["token"]["refused"] is True
        answer = client.post(f"/connectors/{name}/setup", json={"values": {"token": API_KEY}}).json()
        assert answer["state"] == "connected" and answer["signs_in"] is False
        assert {f["name"]: f for f in answer["setup"]["fields"]}["token"]["refused"] is False
        assert API_KEY not in json.dumps(client.get("/connectors").json())
    assert API_KEY not in caplog.text
    assert_kept_only_encrypted(tmp_path, [API_KEY, WRONG])


def test_a_catalog_entry_takes_its_values_when_added_and_refuses_bad_ones_before(tmp_path, fake):
    server = fake("token", API_KEY)
    entry = CatalogEntry(id="keyed", title="Keyed", url=server.url, setup="token")
    with TestClient(app_for(tmp_path, connector_catalog=[entry])) as client:
        bad = client.post("/connectors", json={"catalog": "keyed", "values": {"token": "x\ny"}})
        assert bad.status_code == 422
        assert client.get("/connectors").json() == []  # nothing was added
        row = client.post("/connectors", json={"catalog": "keyed", "values": {"token": API_KEY}}).json()
        assert row["state"] == "connected", row


def test_a_program_with_variables_waits_for_them_and_gets_them(tmp_path, caplog):
    caplog.set_level(logging.DEBUG)
    program = Connector(
        name="local",
        transport="stdio",
        command=sys.executable,
        args=[FAKE, "stdio"],
        env={"FAKE_MCP_NEED": "FAKE_MCP_TOKEN"},
        fields=[SetupField(name="token", env="FAKE_MCP_TOKEN")],
    )
    with TestClient(app_for(tmp_path, program)) as client:
        row = wait_state(client, "local", "needs_setup")
        assert row["setup"]["kind"] == "env" and row["reason"] == "missing" and row["setup"]["guide"]["id"] == "env"
        answer = client.post("/connectors/local/setup", json={"values": {"token": API_KEY}}).json()
        assert answer["state"] == "connected", answer
    hub_settings = settings_for(tmp_path, program)
    hub = Connectors(hub_settings, {})

    async def length() -> str:
        await hub.start()
        try:
            await until(lambda: hub.live["local"].state is State.CONNECTED)
            text, _ = await hub.call("local", "token_length", {})
            return text
        finally:
            await hub.stop()

    assert asyncio.run(length()) == str(len(API_KEY))
    assert API_KEY not in caplog.text
    assert_kept_only_encrypted(tmp_path, [API_KEY])


def test_without_the_key_nothing_is_kept_and_it_says_so(tmp_path, fake, monkeypatch):
    monkeypatch.delenv(KEY)
    server = fake("token", API_KEY)
    with TestClient(app_for(tmp_path)) as client:
        added = client.post("/connectors", json={"url": server.url, "title": "Bearer"}).json()
        row = wait_state(client, added["name"], "needs_setup")
        assert row["reason"] == "no_key" and row["setup"]["can_keep"] is False
        answer = client.post(f"/connectors/{added['name']}/setup", json={"values": {"token": API_KEY}})
        assert answer.status_code == 422 and KEY in answer.json()["detail"]


def test_another_way_can_be_picked_only_when_the_entry_offers_it(tmp_path, fake):
    server = fake("oauth")
    entry = CatalogEntry(id="both", title="Both", url=server.url, setup="token", alternatives=["sign_in"])
    with TestClient(app_for(tmp_path, connector_catalog=[entry])) as client:
        row = client.post("/connectors", json={"catalog": "both"}).json()
        row = wait_state(client, row["name"], "needs_setup")
        assert row["setup"]["kind"] == "token" and row["setup"]["alternatives"] == ["sign_in"]
        assert client.post(f"/connectors/{row['name']}/setup", json={"setup": "headers"}).status_code == 422
        answer = client.post(f"/connectors/{row['name']}/setup", json={"setup": "sign_in"}).json()
        assert answer["setup"]["kind"] == "sign_in" and answer["state"] == "needs_sign_in"


def assert_kept_only_encrypted(tmp_path: Path, secrets: list[str]) -> None:
    """No secret is in any file the server keeps, but in the encrypted vault, where it is not readable either."""
    for file in (tmp_path).rglob("*"):
        if file.is_file():
            data = file.read_bytes()
            for one in secrets:
                assert one.encode() not in data, f"{one[:6]}… is readable in {file.name}"
