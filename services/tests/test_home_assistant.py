"""The person's Home Assistant as one of their own hosts (medra/home_assistant.py): the paths its connection may reach and
where an address is, as tables; then connecting it to a fake Home Assistant through the one network rule, the entities
by name, the token shared with the MCP connector, the mDNS answer, and the token never in an answer or the log. No
network: a fake resolver and httpx's mock transport. The addresses and tokens are invented."""

import asyncio
import json
import logging
import socket
import struct

import httpx
import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient

from medra.connector_auth import Vault
from medra.connectors import Connectors
from medra.home_assistant import Home, HomeError, add_home_assistant_routes, announced, entity_rows, mdns_question, origin, place_of, prefixes, shared_token
from medra.net_rule import Connection, HostBook, decide, hosts_line
from medra.settings import Connector, HomeAssistant, Settings
from medra.tools.net import net_tools
from medra.tools.skills import skill_tools
from medra.harness.skills import load_skills

KEY = "MEDRA_TEST_KEY"
TOKEN = "fake-long-lived-token-abcdef0123456789"
WRONG = "wrong-token-9876543210"
HOME_IP = ["192.168.1.20"]
PUBLIC = ["93.184.215.14"]
STATES = [
    {"entity_id": "light.luz_dormitorio", "state": "off", "attributes": {"friendly_name": "Luz del dormitorio"}},
    {"entity_id": "script.amanecer_dormitorio", "state": "off", "attributes": {"friendly_name": "Amanecer"}},
    {"entity_id": "switch.enchufe", "state": "on", "attributes": {}},
    {"entity_id": "sensor.salon_temperatura", "state": "21.5", "attributes": {"friendly_name": "Temperatura del salón"}},
]


@pytest.fixture(autouse=True)
def key(monkeypatch):
    monkeypatch.setenv(KEY, "a long random text that only this server knows")


def settings_for(tmp_path, **kw) -> Settings:
    return Settings(connectors_dir=tmp_path / "connectors", connector_key_env=KEY, auth_required=False, **kw)


# --- the paths a connection may reach, over every kind of domain ------------------------------------------------------

# (domain, path called, reached with the default settings)
DOMAINS = [
    ("light", "/api/services/light/turn_on", True),
    ("switch", "/api/services/switch/turn_off", True),
    ("script", "/api/services/script/turn_on", True),
    ("scene", "/api/services/scene/turn_on", True),
    ("media_player", "/api/services/media_player/media_pause", True),
    ("cover", "/api/services/cover/open_cover", True),
    ("climate", "/api/services/climate/set_temperature", True),
    ("input_boolean", "/api/services/input_boolean/toggle", True),
    ("states", "/api/states/light.luz_dormitorio", True),
    ("all states", "/api/states", True),
    ("shell_command", "/api/services/shell_command/anything", False),
    ("hassio", "/api/services/hassio/addon_start", False),
    ("homeassistant", "/api/services/homeassistant/restart", False),
    ("python_script", "/api/services/python_script/run", False),
    ("lock", "/api/services/lock/unlock", False),
    ("config", "/api/config", False),
    ("config writes", "/api/config/core/update", False),
    ("hassio api", "/api/hassio/addons", False),
    ("template", "/api/template", False),
    ("root", "/api/", False),
    ("escape", "/api/states/../config", False),
]


@pytest.mark.parametrize(("domain", "path", "reached"), DOMAINS)
def test_the_paths_of_the_connection(domain, path, reached):
    connection = Connection(name="home_assistant", scheme="http", host="ha.example", port=8123, private=True, path_prefixes=prefixes(Settings()))
    verdict = decide("POST", f"http://ha.example:8123{path}", connection, HOME_IP)
    assert verdict.allowed is reached, (domain, verdict.reason)


def test_a_domain_it_never_calls_stays_out_even_when_named():
    settings = Settings(home_assistant=HomeAssistant(service_domains=["light", "shell_command", "HASSIO", "light", "bad/one"]))
    assert prefixes(settings) == ["/api/states", "/api/services/light/"]
    with pytest.raises(ValueError):
        HomeAssistant(read_paths=["/api/config/"])


# (addresses resolved, on the home network, or part of why not)
PLACES = [
    (["192.168.1.20"], True),
    (["10.0.0.7", "172.16.4.2"], True),
    (["100.101.102.103"], True),  # the tailnet
    (["127.0.0.1"], True),
    (PUBLIC, False),
    (["2606:2800:21f:cb07:6820:80da:af6b:8b2c"], False),
    ([], "resolve"),
    (["192.168.1.20", *PUBLIC], "both"),
    (["169.254.1.1"], "never"),
    (["224.0.0.251"], "never"),
    (["::ffff:192.168.1.20"], "IPv4"),
    (["fc00::1"], "outside"),
]


@pytest.mark.parametrize(("ips", "expected"), PLACES)
def test_where_an_address_is(ips, expected):
    if isinstance(expected, bool):
        assert place_of(ips) is expected
    else:
        with pytest.raises(HomeError) as error:
            place_of(ips)
        assert expected in str(error.value)


def test_an_origin_drops_what_was_pasted_after_it():
    assert origin("http://ha.example:8123/api/mcp") == "http://ha.example:8123"
    assert origin("192.168.1.20:8123") == "http://192.168.1.20:8123"
    assert origin("https://ha.example") == "https://ha.example:443"
    for bad in ("http://u:p@ha.example:8123", "ftp://ha.example", "http://0177.0.0.1:8123"):
        with pytest.raises(HomeError):
            origin(bad)


def test_entities_by_the_name_the_person_knows():
    rows = entity_rows([*STATES, {"state": "x"}, "junk"], 10)
    assert [r["name"] for r in rows] == ["Amanecer", "Luz del dormitorio", "switch.enchufe", "Temperatura del salón"]
    assert rows[1] == {"entity_id": "light.luz_dormitorio", "name": "Luz del dormitorio", "domain": "light", "state": "off"}
    assert len(entity_rows(STATES, 2)) == 2


# --- a fake Home Assistant through the rule ---------------------------------------------------------------------------


class FakeHome:
    def __init__(self):
        self.requests: list[httpx.Request] = []

    def __call__(self, request: httpx.Request) -> httpx.Response:
        self.requests.append(request)
        given = request.headers.get("authorization", "")
        if given != f"Bearer {TOKEN}":
            # Home Assistant does not echo it, but a careless one might: it is masked either way.
            return httpx.Response(401, json={"message": f"Invalid token {given}"})
        path = request.url.path
        if path == "/api/":
            return httpx.Response(200, json={"message": "API running."})
        if path == "/api/config":
            return httpx.Response(200, json={"location_name": "Casa", "version": "2026.10.1", "time_zone": "Europe/Madrid"})
        if path == "/api/states":
            return httpx.Response(200, json=STATES)
        if path.startswith("/api/states/"):
            return httpx.Response(200, json=next(s for s in STATES if s["entity_id"] == path.rsplit("/", 1)[1]))
        if path.startswith("/api/services/"):
            return httpx.Response(200, json=[])
        return httpx.Response(404, json={"message": "Not found"})


def answering(table: dict[str, list[str]]):
    async def resolve(host, port):
        return table.get(host, [])

    return resolve


RESOLVE = answering({"ha.example": HOME_IP, "ha.public.example": PUBLIC, "mixed.example": [*HOME_IP, *PUBLIC]})


def app_for(settings: Settings, fake: FakeHome, connectors=None) -> TestClient:
    app = FastAPI()

    async def anyone() -> None:
        return None

    add_home_assistant_routes(app, Home(settings, RESOLVE, httpx.MockTransport(fake)), anyone, connectors)
    return TestClient(app)


def test_connecting_checks_the_token_keeps_it_once_and_never_shows_it(tmp_path, caplog):
    caplog.set_level(logging.DEBUG)
    settings = settings_for(tmp_path)
    fake = FakeHome()
    said: list[str] = []
    with app_for(settings, fake) as client:
        assert client.get("/home-assistant").json() == {"connected": False}

        wrong = client.post("/home-assistant", json={"url": "http://ha.example:8123", "token": WRONG})
        said.append(wrong.text)
        assert wrong.status_code == 400 and wrong.json()["detail"]["reason"] == "refused"
        assert HostBook(settings.connectors_dir).all() == []

        public = client.post("/home-assistant", json={"url": "http://ha.public.example:8123", "token": TOKEN})
        said.append(public.text)
        assert public.status_code == 400 and public.json()["detail"]["reason"] == "public_http"
        mixed = client.post("/home-assistant", json={"url": "http://mixed.example:8123", "token": TOKEN})
        said.append(mixed.text)
        assert mixed.status_code == 400 and mixed.json()["detail"]["reason"] == "refused_address"
        nowhere = client.post("/home-assistant", json={"url": "http://nowhere.example:8123", "token": TOKEN})
        said.append(nowhere.text)
        assert nowhere.json()["detail"]["reason"] == "unreachable"
        missing = client.post("/home-assistant", json={"url": "http://ha.example:8123"})
        assert missing.json()["detail"]["reason"] == "missing"
        assert len([r for r in fake.requests if r.url.host != "192.168.1.20"]) == 0
        assert HostBook(settings.connectors_dir).all() == []

        good = client.post("/home-assistant", json={"url": "http://ha.example:8123/api/mcp", "token": TOKEN})
        said.append(good.text)
        assert good.status_code == 200, good.text
        body = good.json()
        assert body["connected"] and body["private"] and body["token"] and body["url"] == "http://ha.example:8123"
        assert body["home"] == {"location_name": "Casa", "version": "2026.10.1"}
        assert body["path_prefixes"] == prefixes(settings)
        # The check asked only what it reads, at the checked address, with the name kept.
        assert [(r.method, r.url.path) for r in fake.requests[-2:]] == [("GET", "/api/"), ("GET", "/api/config")]
        assert fake.requests[-1].url.host == "192.168.1.20" and fake.requests[-1].headers["host"] == "ha.example:8123"

        # Changing only the address keeps the token given before.
        again = client.post("/home-assistant", json={"url": "http://ha.example:8123"})
        said.append(again.text)
        assert again.status_code == 200 and again.json()["token"]

        state = client.get("/home-assistant")
        said.append(state.text)
        assert state.json()["connected"] and "home" not in state.json()

        files = (settings.connectors_dir / "hosts.json").read_text() + (settings.connectors_dir / "sign-ins.enc").read_text()
        assert TOKEN not in files
        assert Vault(settings).host_headers("home_assistant") == {"Authorization": f"Bearer {TOKEN}"}

        gone = client.delete("/home-assistant")
        said.append(gone.text)
        assert gone.json() == {"connected": False}
        assert Vault(settings).host_headers("home_assistant") == {}
        assert client.delete("/home-assistant").status_code == 404
    for text in [*said, caplog.text]:
        assert TOKEN not in text and WRONG not in text


def test_entities_are_listed_by_name_and_kept_briefly(tmp_path, caplog):
    caplog.set_level(logging.DEBUG)
    settings = settings_for(tmp_path)
    fake = FakeHome()
    with app_for(settings, fake) as client:
        assert client.get("/home-assistant/entities").status_code == 404
        assert client.post("/home-assistant", json={"url": "http://ha.example:8123", "token": TOKEN}).status_code == 200
        asked = len(fake.requests)
        rows = client.get("/home-assistant/entities").json()
        assert [r["name"] for r in rows][:2] == ["Amanecer", "Luz del dormitorio"]
        lights = client.get("/home-assistant/entities", params={"domain": "light,script"}).json()
        assert [r["entity_id"] for r in lights] == ["script.amanecer_dormitorio", "light.luz_dormitorio"]
        assert len(fake.requests) == asked + 1, "the second list came from the cache"
    # A token revoked in Home Assistant says so when the list is asked again.
    Vault(settings).keep_host_headers("home_assistant", {"Authorization": f"Bearer {WRONG}"})
    stale = settings.model_copy(update={"home_assistant": HomeAssistant(entities_cache_seconds=0)})
    with app_for(stale, fake) as client:
        refused = client.get("/home-assistant/entities")
        assert refused.status_code == 502 and refused.json()["detail"]["reason"] == "refused"
        assert TOKEN not in refused.text and WRONG not in refused.text
    assert TOKEN not in caplog.text and WRONG not in caplog.text


@pytest.mark.anyio
async def test_steps_and_agents_reach_it_through_the_network_tools(tmp_path):
    settings = settings_for(tmp_path)
    fake = FakeHome()
    with app_for(settings, fake) as client:
        assert client.post("/home-assistant", json={"url": "http://ha.example:8123", "token": TOKEN}).status_code == 200
    vault = Vault(settings)
    tools = {t.tool.name: t for t in net_tools(5, 100_000, httpx.MockTransport(fake), hosts=HostBook(settings.connectors_dir), vault=vault.host_headers, resolver=RESOLVE)}
    base = "http://ha.example:8123"
    turned = await tools["net_send"].run({"url": f"{base}/api/services/script/turn_on", "method": "POST", "body": {"entity_id": "script.amanecer_dormitorio"}})
    assert turned == "[]" and fake.requests[-1].headers["authorization"] == f"Bearer {TOKEN}"
    state = json.loads(await tools["net_fetch"].run({"url": f"{base}/api/states/light.luz_dormitorio"}))
    assert state["state"] == "off"
    asked = len(fake.requests)
    for path in ("/api/services/shell_command/x", "/api/services/hassio/addon_stop", "/api/config/core/update"):
        refused = await tools["net_send"].run({"url": base + path, "method": "POST", "body": {}})
        assert "is not among the paths" in refused
    assert len(fake.requests) == asked


def test_the_skill_says_where_the_hosts_are_and_never_their_headers(tmp_path):
    settings = settings_for(tmp_path)
    with app_for(settings, FakeHome()) as client:
        assert client.post("/home-assistant", json={"url": "http://ha.example:8123", "token": TOKEN}).status_code == 200
    line = hosts_line(HostBook(settings.connectors_dir).all())
    assert line.startswith("- home_assistant: http://ha.example:8123 (paths: /api/states, /api/services/light/") and TOKEN not in line
    read = skill_tools(load_skills(Settings().skills_dir), lambda: line)[0].run

    text = asyncio.run(read({"name": "home-assistant"}))
    assert "- home_assistant: http://ha.example:8123" in text and "{own_hosts}" not in text


def test_a_new_address_needs_the_token_again(tmp_path):
    settings = settings_for(tmp_path)
    fake = FakeHome()
    with app_for(settings, fake) as client:
        assert client.post("/home-assistant", json={"url": "http://ha.example:8123", "token": TOKEN}).status_code == 200
        asked = len(fake.requests)
        for url in ("http://ha.example:8124", "https://ha.example:8123", "http://192.168.1.20:8123"):
            moved = client.post("/home-assistant", json={"url": url})
            assert moved.status_code == 400 and moved.json()["detail"]["reason"] == "missing", url
        # Nothing was sent to the new address, and the connection is where it was, with its token.
        assert len(fake.requests) == asked
        assert client.get("/home-assistant").json()["url"] == "http://ha.example:8123"
        assert Vault(settings).host_headers("home_assistant") == {"Authorization": f"Bearer {TOKEN}"}
        # With the token, it moves.
        assert client.post("/home-assistant", json={"url": "http://192.168.1.20:8123", "token": TOKEN}).status_code == 200


class Sharing:
    """The connectors as the routes see them: one MCP connector at Home Assistant's address that has no token of its own."""

    def __init__(self, settings: Settings):
        self.settings = settings
        self.config = Connector(name="ha_mcp", kind="home_assistant", transport="http", url="http://ha.example:8123/api/mcp", setup="token")
        self.live = {"ha_mcp": type("Live", (), {"config": self.config})()}
        self.restarted: list[tuple[str, str | None]] = []

    def own_values(self, name: str) -> dict:
        return {}

    def enabled(self, name: str) -> bool:
        return True

    async def reconnect(self, name: str) -> None:
        # What it would start with now: the shared token, or none.
        self.restarted.append((name, shared_token(self.settings, Vault(self.settings), self.config)))


def test_disconnecting_restarts_the_connector_that_shared_the_token_without_it(tmp_path):
    settings = settings_for(tmp_path)
    hub = Sharing(settings)
    with app_for(settings, FakeHome(), hub) as client:
        assert client.post("/home-assistant", json={"url": "http://ha.example:8123", "token": TOKEN}).status_code == 200
        assert hub.restarted == [("ha_mcp", TOKEN)]
        assert client.delete("/home-assistant").json() == {"connected": False}
        assert hub.restarted == [("ha_mcp", TOKEN), ("ha_mcp", None)]


def test_the_mcp_connector_at_the_same_address_uses_the_same_token(tmp_path):
    settings = settings_for(tmp_path)
    with app_for(settings, FakeHome()) as client:
        assert client.post("/home-assistant", json={"url": "http://ha.example:8123", "token": TOKEN}).status_code == 200
    vault = Vault(settings)
    same = Connector(name="home_assistant", kind="home_assistant", transport="http", url="http://ha.example:8123/api/mcp", setup="token")
    assert shared_token(settings, vault, same) == TOKEN
    assert shared_token(settings, vault, same.model_copy(update={"url": "http://other.example:8123/api/mcp"})) is None
    assert shared_token(settings, vault, same.model_copy(update={"url": "https://ha.example:8123/api/mcp"})) is None
    assert shared_token(settings, vault, same.model_copy(update={"kind": "other"})) is None
    off = settings.model_copy(update={"home_assistant": HomeAssistant(share_token=False)})
    assert shared_token(off, vault, same) is None

    hub = Connectors(settings.model_copy(update={"connectors": [same]}), {})
    assert hub.own_values("home_assistant") == {}
    assert hub.values("home_assistant") == {"token": TOKEN}
    vault.update("home_assistant", values={"token": "its-own-token-123456"})
    assert hub.values("home_assistant") == {"token": "its-own-token-123456"}


# --- mDNS ---------------------------------------------------------------------------------------------------------------


def labels(name: str) -> bytes:
    return b"".join(bytes([len(p)]) + p.encode() for p in name.split(".")) + b"\0"


def record(owner: str, kind: int, body: bytes) -> bytes:
    return labels(owner) + struct.pack("!HHIH", kind, 1, 120, len(body)) + body


def announcement(service: str, instance: str, txt: dict[str, str], host: str, port: int, ip: str) -> bytes:
    text = b"".join(bytes([len(e)]) + e for e in (f"{k}={v}".encode() for k, v in txt.items()))
    answers = [
        record(service, 12, labels(instance)),
        record(instance, 33, struct.pack("!HHH", 0, 0, port) + labels(host)),
        record(instance, 16, text),
        record(host, 1, socket.inet_aton(ip)),
    ]
    return struct.pack("!6H", 0, 0x8400, 0, 1, 0, 3) + b"".join(answers)


def test_an_mdns_answer_offers_the_address_it_announces():
    service = "_home-assistant._tcp.local"
    instance = f"Casa.{service}"
    with_url = announcement(service, instance, {"location_name": "Casa", "version": "2026.10.1", "internal_url": "http://192.168.1.20:8123"}, "ha.local", 8123, "192.168.1.20")
    assert announced(with_url, service) == [{"url": "http://192.168.1.20:8123", "name": "Casa", "version": "2026.10.1"}]
    bare = announcement(service, instance, {"version": "2026.10.1"}, "ha.local", 8123, "192.168.1.21")
    assert announced(bare, service) == [{"url": "http://192.168.1.21:8123", "name": "Casa", "version": "2026.10.1"}]
    assert mdns_question(service).endswith(b"\x00\x0c\x80\x01")


def test_discovery_is_a_setting_and_says_when_the_server_cannot_look(tmp_path):
    service = "_home-assistant._tcp.local"
    packet = announcement(service, f"Casa.{service}", {"location_name": "Casa", "base_url": "http://192.168.1.20:8123"}, "ha.local", 8123, "192.168.1.20")

    def app_with(settings, answers):
        app = FastAPI()

        async def anyone() -> None:
            return None

        async def ask(question, seconds):
            return answers

        add_home_assistant_routes(app, Home(settings, RESOLVE, ask_network=ask), anyone)
        return TestClient(app)

    with app_with(settings_for(tmp_path), [packet, packet, b"junk"]) as client:
        assert client.get("/home-assistant/discover").json() == {"on": True, "multicast": True, "found": [{"url": "http://192.168.1.20:8123", "name": "Casa", "version": None}]}
    with app_with(settings_for(tmp_path), None) as client:
        assert client.get("/home-assistant/discover").json() == {"on": True, "multicast": False, "found": []}
    with app_with(settings_for(tmp_path, home_assistant=HomeAssistant(discovery=False)), [packet]) as client:
        assert client.get("/home-assistant/discover").json() == {"on": False, "multicast": False, "found": []}
