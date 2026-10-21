"""Signing in to a remote connector, against fake_mcp.py's `oauth` mode: a fake calendar behind a small authorization server
of its own (fake_auth.py) that approves every sign-in at once. No real account is used."""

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

from medra.connector_auth import NotAllowed, Vault, check_address, choose_identity, client_document
from medra.connectors import Connectors, SignInError, State
from medra.server import create_app
from medra.settings import Connector, OAuthClient, Settings

FAKE = str(Path(__file__).with_name("fake_mcp.py"))
KEY = "MEDRA_TEST_CONNECTOR_KEY"


class Scripted:
    async def stream(self, messages, *, model, temperature=None, tools=None):
        yield "ok"


def free_port() -> int:
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


class Fake:
    """The fake calendar with its authorization server, as a process on a free port."""

    def __init__(self, *flags: str):
        self.port = free_port()
        self.base = f"http://127.0.0.1:{self.port}"
        self.process = subprocess.Popen([sys.executable, FAKE, "oauth", str(self.port), *flags], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        end = time.monotonic() + 20
        while time.monotonic() < end:
            try:
                httpx.get(self.base + "/test/stats", timeout=1)
                return
            except httpx.HTTPError:
                time.sleep(0.05)
        raise AssertionError("the fake server did not start")

    @property
    def url(self) -> str:
        return self.base + "/mcp"

    def stats(self) -> dict:
        return httpx.get(self.base + "/test/stats").json()

    def revoke_all(self, keep_refresh: bool = False) -> None:
        httpx.post(self.base + "/test/revoke" + ("?keep_refresh=1" if keep_refresh else ""))

    def stop(self) -> None:
        self.process.terminate()
        self.process.wait()


@pytest.fixture
def fake(request):
    servers: list[Fake] = []

    def start(*flags: str) -> Fake:
        server = Fake(*flags)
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
        connector_allow_private=True,  # the fake runs on 127.0.0.1 over http
        connector_client_metadata=False,
    )
    values.update(kw)
    return Settings(**values)


def remote(fake: Fake, name="cal", **kw) -> Connector:
    return Connector(name=name, title="Calendario", transport="http", url=fake.url, **kw)


async def until(check, seconds=20.0):
    end = time.monotonic() + seconds
    while time.monotonic() < end:
        if check():
            return
        await asyncio.sleep(0.05)
    raise AssertionError("it did not happen in time")


async def approve_in_browser(url: str) -> dict[str, str]:
    """What the person's browser does: opens the sign-in page, which the fake approves at once, and is sent back with these."""
    async with httpx.AsyncClient() as http:
        answer = await http.get(url)
    assert answer.status_code == 302
    back = urlparse(answer.headers["location"])
    assert f"{back.scheme}://{back.netloc}{back.path}" == "https://medra.test/connectors/oauth/callback"
    return {k: v[0] for k, v in parse_qs(back.query).items()}


async def sign_in(hub: Connectors, name: str = "cal") -> None:
    url = await hub.sign_in(name)
    assert url is not None
    assert hub.complete(await approve_in_browser(url)) == name
    await until(lambda: hub.live[name].state is State.CONNECTED)


@pytest.mark.anyio
async def test_a_remote_that_wants_a_sign_in_needs_one_and_then_connects_with_pkce_and_its_tools(tmp_path, fake, caplog):
    caplog.set_level(logging.DEBUG)
    server = fake()
    registry: dict = {}
    hub = Connectors(settings_for(tmp_path, remote(server)), registry)
    await hub.start()
    try:
        # A 401 with WWW-Authenticate is "needs sign-in", not "failed", and nothing is asked of anyone yet.
        await until(lambda: hub.live["cal"].state is State.NEEDS_SIGN_IN)
        view = hub.view("cal")
        assert view["signs_in"] is True and view["signed_in"] is False and view["error"] is None and not registry
        assert server.stats()["authorized"] == 0
        url = await hub.sign_in("cal")
        query = parse_qs(urlparse(url).query)
        assert query["code_challenge_method"] == ["S256"] and query["redirect_uri"] == ["https://medra.test/connectors/oauth/callback"]
        assert query["resource"] == [server.url]
        # Asking again while it waits gives the same address.
        assert await hub.sign_in("cal") == url
        assert hub.complete(await approve_in_browser(url)) == "cal"
        await until(lambda: hub.live["cal"].state is State.CONNECTED)
        assert "Dentist" in str(await registry["cal__list_events"].run({}))
        assert server.stats()["registered"] == 1  # no client of its own and no CIMD: dynamic registration
        assert hub.view("cal")["signed_in"] is True
        # The tokens are on disk only encrypted, and never in what the phone reads or in the log.
        tokens = Vault(hub.settings).record("cal")["tokens"]
        stored = (tmp_path / "connectors" / "sign-ins.enc").read_bytes()
        for token in (tokens["access_token"], tokens["refresh_token"]):
            assert token.encode() not in stored
            assert token not in json.dumps(hub.listing()) and token not in caplog.text
    finally:
        await hub.stop()
    # After a restart it connects with what it kept, without asking again.
    again: dict = {}
    hub = Connectors(settings_for(tmp_path, remote(server)), again)
    await hub.start()
    try:
        await until(lambda: hub.live["cal"].state is State.CONNECTED)
        assert server.stats()["authorized"] == 1
    finally:
        await hub.stop()


@pytest.mark.anyio
async def test_an_expired_token_is_refreshed_before_it_is_used_after_a_restart(tmp_path, fake):
    server = fake("ttl=1")
    hub = Connectors(settings_for(tmp_path, remote(server)), {})
    await hub.start()
    try:
        await until(lambda: hub.live["cal"].state is State.NEEDS_SIGN_IN)
        await sign_in(hub)
    finally:
        await hub.stop()
    await asyncio.sleep(1.5)
    hub = Connectors(settings_for(tmp_path, remote(server)), {})
    await hub.start()
    try:
        await until(lambda: hub.live["cal"].state is State.CONNECTED)
        assert server.stats()["refreshed"] >= 1 and server.stats()["authorized"] == 1
    finally:
        await hub.stop()


@pytest.mark.anyio
async def test_a_401_in_the_middle_of_a_session_is_mended_by_a_refresh_and_the_call_goes_through(tmp_path, fake):
    server = fake()
    registry: dict = {}
    hub = Connectors(settings_for(tmp_path, remote(server)), registry)
    await hub.start()
    try:
        await until(lambda: hub.live["cal"].state is State.NEEDS_SIGN_IN)
        await sign_in(hub)
        server.revoke_all(keep_refresh=True)
        said = str(await registry["cal__create_event"].run({"title": "Gym"}))
        assert said == "Created Gym"
        assert server.stats()["refreshed"] == 1 and server.stats()["authorized"] == 1
        assert hub.live["cal"].state is State.CONNECTED
    finally:
        await hub.stop()


@pytest.mark.anyio
async def test_a_401_that_a_refresh_cannot_mend_needs_the_person_and_the_model_is_told(tmp_path, fake):
    server = fake()
    registry: dict = {}
    settings = settings_for(tmp_path, remote(server))
    hub = Connectors(settings, registry)
    await hub.start()
    try:
        await until(lambda: hub.live["cal"].state is State.NEEDS_SIGN_IN)
        await sign_in(hub)
        server.revoke_all()
        said = str(await registry["cal__list_events"].run({}))
        assert said == settings.prompts.connector_needs_sign_in.format(connector="Calendario")
        await until(lambda: hub.live["cal"].state is State.NEEDS_SIGN_IN)
        assert not registry and hub.view("cal")["signed_in"] is False
        # Signing in again brings it back.
        await sign_in(hub)
        assert "Dentist" in str(await registry["cal__list_events"].run({}))
    finally:
        await hub.stop()


@pytest.mark.anyio
async def test_signing_out_revokes_at_the_service_and_forgets_the_tokens(tmp_path, fake):
    server = fake()
    hub = Connectors(settings_for(tmp_path, remote(server)), {})
    await hub.start()
    try:
        await until(lambda: hub.live["cal"].state is State.NEEDS_SIGN_IN)
        await sign_in(hub)
        await hub.sign_out("cal")
        assert server.stats()["revoked"] == 2 and server.stats()["live_refresh"] == 0
        assert Vault(hub.settings).record("cal").get("tokens") is None
        await until(lambda: hub.live["cal"].state is State.NEEDS_SIGN_IN)
    finally:
        await hub.stop()


@pytest.mark.anyio
async def test_a_service_that_takes_a_client_metadata_document_gets_it_and_one_that_does_not_gets_a_registration(tmp_path, fake):
    with_cimd = fake("cimd")
    without = fake()
    settings = settings_for(tmp_path, remote(with_cimd, name="a"), remote(without, name="b"), connector_client_metadata=True)
    hub = Connectors(settings, {})
    await hub.start()
    try:
        await until(lambda: hub.live["a"].state is State.NEEDS_SIGN_IN and hub.live["b"].state is State.NEEDS_SIGN_IN)
        await sign_in(hub, "a")
        await sign_in(hub, "b")
        assert with_cimd.stats()["client_ids"] == ["https://medra.test/connectors/oauth/client.json"] and with_cimd.stats()["registered"] == 0
        assert without.stats()["registered"] == 1 and without.stats()["client_ids"][0].startswith("dcr-")
    finally:
        await hub.stop()
    document = client_document(settings)
    assert document["client_id"] == "https://medra.test/connectors/oauth/client.json"
    assert document["redirect_uris"] == ["https://medra.test/connectors/oauth/callback"]


@pytest.mark.anyio
async def test_the_persons_own_client_comes_before_anything_else(tmp_path, fake):
    server = fake("cimd")
    settings = settings_for(tmp_path, remote(server), connector_client_metadata=True, connector_oauth_clients={"cal": OAuthClient(client_id="own-client")})
    hub = Connectors(settings, {})
    await hub.start()
    try:
        await until(lambda: hub.live["cal"].state is State.NEEDS_SIGN_IN)
        await sign_in(hub)
        assert server.stats()["client_ids"] == ["own-client"] and server.stats()["registered"] == 0 and server.stats()["cimd"] == 0
    finally:
        await hub.stop()


@pytest.mark.anyio
async def test_a_sign_in_that_comes_back_from_another_issuer_is_refused(tmp_path, fake):
    server = fake("bad-iss")
    hub = Connectors(settings_for(tmp_path, remote(server)), {})
    await hub.start()
    try:
        await until(lambda: hub.live["cal"].state is State.NEEDS_SIGN_IN)
        url = await hub.sign_in("cal")
        hub.complete(await approve_in_browser(url))
        await until(lambda: hub.live["cal"].state is State.FAILED)
        assert "iss" in hub.live["cal"].error.lower() or "issuer" in hub.live["cal"].error.lower()
        assert Vault(hub.settings).record("cal").get("tokens") is None
    finally:
        await hub.stop()


@pytest.mark.anyio
async def test_discovery_does_not_follow_a_service_to_a_private_address_or_plain_http(tmp_path, fake):
    server = fake("as=https://10.1.2.3")
    hub = Connectors(settings_for(tmp_path, remote(server), connector_allow_private=False), {})
    await hub.start()
    try:
        await until(lambda: hub.live["cal"].state is State.FAILED)
        assert hub.live["cal"].error == "10.1.2.3 is on a private network"
    finally:
        await hub.stop()
    plain = fake("as=http://auth.example.org")
    hub = Connectors(settings_for(tmp_path, remote(plain), connector_allow_private=False), {})
    await hub.start()
    try:
        await until(lambda: hub.live["cal"].state is State.FAILED)
        assert hub.live["cal"].error == "auth.example.org is not https"
    finally:
        await hub.stop()


@pytest.mark.anyio
@pytest.mark.parametrize(
    ("url", "refused"),
    [
        ("https://8.8.8.8/.well-known/oauth-authorization-server", None),
        ("http://8.8.8.8/token", "8.8.8.8 is not https"),
        ("https://127.0.0.1/token", "127.0.0.1 is on a private network"),
        ("https://192.168.1.1/token", "192.168.1.1 is on a private network"),
        ("https://169.254.169.254/latest", "169.254.169.254 is on a private network"),
        ("https://[::1]/token", "::1 is on a private network"),
        ("http://192.168.1.20:8123/.well-known/oauth-protected-resource", None),  # the connector's own address
    ],
)
async def test_check_address(url, refused):
    home = "http://192.168.1.20:8123"
    if refused is None:
        await check_address(url, home, allow_private=False)
    else:
        with pytest.raises(NotAllowed, match=refused.replace(".", r"\.").replace("[", r"\[")):
            await check_address(url, home, allow_private=False)


@pytest.mark.anyio
async def test_sign_in_needs_an_https_address_and_the_key(tmp_path, fake, monkeypatch):
    server = fake()
    hub = Connectors(settings_for(tmp_path, remote(server), public_url="http://192.168.1.5:8000"), {})
    await hub.start()
    try:
        await until(lambda: hub.live["cal"].state is State.NEEDS_SIGN_IN)
        with pytest.raises(SignInError, match="HTTPS"):
            await hub.sign_in("cal")
        hub.settings = settings_for(tmp_path, remote(server))
        monkeypatch.delenv(KEY)
        with pytest.raises(SignInError, match=KEY):
            await hub.sign_in("cal")
    finally:
        await hub.stop()


def test_the_whole_sign_in_through_the_server_routes(tmp_path, fake):
    server = fake()
    app = create_app(settings=settings_for(tmp_path, remote(server), auth_required=False), provider_of=lambda s, n: Scripted())
    with TestClient(app) as client:
        for _ in range(400):
            row = next(c for c in client.get("/connectors").json() if c["name"] == "cal")
            if row["state"] == "needs_sign_in":
                break
            time.sleep(0.05)
        assert row["state"] == "needs_sign_in"
        answer = client.post("/connectors/cal/sign-in").json()
        browser = httpx.get(answer["url"])
        back = urlparse(browser.headers["location"])
        # A state nothing waits for goes nowhere.
        wrong = client.get("/connectors/oauth/callback", params={"code": "x", "state": "nobody"}, headers={"accept-language": "es-ES"})
        assert "no terminó" in wrong.text
        page = client.get(f"{back.path}?{back.query}", headers={"accept-language": "es-ES,es"})
        assert "Calendario está conectado" in page.text and "medra://connections" in page.text
        for _ in range(400):
            row = next(c for c in client.get("/connectors").json() if c["name"] == "cal")
            if row["state"] == "connected":
                break
            time.sleep(0.05)
        assert row["state"] == "connected" and row["signed_in"] is True
        assert "access_token" not in json.dumps(row)
        # Signing out goes back to needing a sign-in.
        out = client.post("/connectors/cal/sign-out").json()
        assert out["signed_in"] is False


@pytest.mark.parametrize(
    ("own", "document", "worked", "failed", "pending", "callback", "expected"),
    [
        # The person's own client comes first, whatever happened before.
        (True, True, None, False, False, None, "own"),
        (True, True, "registered", True, True, "invalid_client", "own"),
        (True, False, None, False, False, None, "own"),
        # No document offered (no public HTTPS address, or turned off): registration.
        (False, False, None, False, False, None, "registered"),
        (False, False, "document", False, False, None, "registered"),
        # The document first, and again once it worked.
        (False, True, None, False, False, None, "document"),
        (False, True, "document", False, False, None, "document"),
        (False, True, "document", False, False, "access_denied", "document"),  # the person said no: not the document's fault
        # Left for registration when it failed, and kept once registration worked.
        (False, True, None, False, False, "invalid_client", "registered"),
        (False, True, None, False, False, "unauthorized_client", "registered"),
        (False, True, None, True, False, None, "registered"),  # refused at the token exchange, or a refusing callback before
        (False, True, None, False, True, None, "registered"),  # a sign-in with it never came back
        (False, True, "registered", False, False, None, "registered"),
        (False, True, "document", True, False, None, "registered"),
    ],
)
def test_choose_identity(own, document, worked, failed, pending, callback, expected):
    assert choose_identity(own, document, worked, failed, pending, callback) == expected


async def document_first(tmp_path, fake, fails: str) -> tuple[Fake, Connectors]:
    server = fake("cimd", f"cimd-fails={fails}")
    hub = Connectors(settings_for(tmp_path, remote(server), connector_client_metadata=True), {})
    await hub.start()
    await until(lambda: hub.live["cal"].state is State.NEEDS_SIGN_IN)
    first = await hub.sign_in("cal")
    assert parse_qs(urlparse(first).query)["client_id"] == ["https://medra.test/connectors/oauth/client.json"]
    return server, hub


def client_of(url: str) -> str:
    return parse_qs(urlparse(url).query)["client_id"][0]


@pytest.mark.anyio
async def test_a_service_that_cannot_fetch_the_document_shows_its_own_page_and_the_next_tap_registers(tmp_path, fake):
    server, hub = await document_first(tmp_path, fake, "page")
    try:
        first = hub.live["cal"].sign_in_url
        async with httpx.AsyncClient() as http:
            assert (await http.get(first)).status_code == 400  # the service's own error page; the browser never comes back
        # The person taps "Iniciar sesión" again: this time Medra registers, and the sign-in goes through.
        second = await hub.sign_in("cal")
        assert client_of(second).startswith("dcr-")
        assert hub.complete(await approve_in_browser(second)) == "cal"
        await until(lambda: hub.live["cal"].state is State.CONNECTED)
        assert server.stats()["registered"] == 1 and Vault(hub.settings).record("cal")["identity"] == "registered"
        # Registration stays: signing out and in again registers no new client and never offers the document.
        await hub.sign_out("cal")
        await until(lambda: hub.live["cal"].state is State.NEEDS_SIGN_IN)
        third = await hub.sign_in("cal")
        assert client_of(third) == client_of(second) and server.stats()["registered"] == 1
    finally:
        await hub.stop()


@pytest.mark.anyio
async def test_a_service_that_sends_back_invalid_client_makes_the_next_sign_in_register(tmp_path, fake):
    server, hub = await document_first(tmp_path, fake, "refuse")
    try:
        assert hub.complete(await approve_in_browser(hub.live["cal"].sign_in_url)) == "cal"
        await until(lambda: hub.live["cal"].state is State.NEEDS_SIGN_IN and not hub.live["cal"].sign_in_url)
        second = await hub.sign_in("cal")
        assert client_of(second).startswith("dcr-")
        hub.complete(await approve_in_browser(second))
        await until(lambda: hub.live["cal"].state is State.CONNECTED)
    finally:
        await hub.stop()


@pytest.mark.anyio
async def test_a_service_that_rejects_the_document_at_the_token_exchange_makes_the_next_sign_in_register(tmp_path, fake):
    server, hub = await document_first(tmp_path, fake, "token")
    try:
        hub.complete(await approve_in_browser(hub.live["cal"].sign_in_url))
        await until(lambda: hub.live["cal"].state is State.FAILED)
        assert Vault(hub.settings).record("cal")["document_failed"] is True
        second = await hub.sign_in("cal")
        assert client_of(second).startswith("dcr-")
        hub.complete(await approve_in_browser(second))
        await until(lambda: hub.live["cal"].state is State.CONNECTED)
        assert Vault(hub.settings).record("cal")["identity"] == "registered"
    finally:
        await hub.stop()


@pytest.mark.anyio
async def test_a_document_that_works_is_remembered_and_used_again(tmp_path, fake):
    server = fake("cimd")
    hub = Connectors(settings_for(tmp_path, remote(server), connector_client_metadata=True), {})
    await hub.start()
    try:
        await until(lambda: hub.live["cal"].state is State.NEEDS_SIGN_IN)
        await sign_in(hub)
        assert Vault(hub.settings).record("cal")["identity"] == "document"
        await hub.sign_out("cal")
        await until(lambda: hub.live["cal"].state is State.NEEDS_SIGN_IN)
        await sign_in(hub)
        assert server.stats()["client_ids"] == ["https://medra.test/connectors/oauth/client.json"] * 2 and server.stats()["registered"] == 0
    finally:
        await hub.stop()
