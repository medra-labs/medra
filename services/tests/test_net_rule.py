"""The one network rule (medra/net_rule.py): a table of (URL, method, connection, DNS answer -> verdict), then the
sender that follows it, the hosts the phone keeps and the network tools on top. No network: fake resolvers and
httpx's mock transport."""

import json

import httpx
import pytest
from fastapi.testclient import TestClient

from medra.connector_auth import Vault
from medra.features import Send, destinations
from medra.net_rule import Connection, HostBook, Net, decide, declared_place, grant_for, grant_moves, parse, shown_place
from medra.server import create_app
from medra.settings import Settings
from medra.tools.net import net_tools

PUBLIC = ["93.184.215.14"]
HOME = Connection(name="home", scheme="http", host="ha.example", port=8123, private=True, path_prefixes=["/api/services/script/", "/api/states/"])
LAN_IP = Connection(name="lan", scheme="http", host="192.168.1.20", port=8123, private=True)
TAILNET = Connection(name="tv", scheme="https", host="tv.example.ts.net", port=443, private=True)
PUBLIC_API = Connection(name="api", scheme="https", host="api.example.com", port=443)

# (url, method, connection, DNS answer, allowed, grant or part of the reason)
TABLE = [
    # Public https, no connection: global addresses only.
    ("https://api.example.com/v1/x", "GET", None, PUBLIC, True, "network:api.example.com"),
    ("https://api.example.com/v1/x", "head", None, PUBLIC, True, "network:api.example.com"),
    ("https://api.example.com/v1/x", "POST", None, PUBLIC, True, "network:api.example.com:write"),
    ("https://api.example.com/v1/x", "DELETE", None, PUBLIC, True, "network:api.example.com:write"),
    ("https://api.example.com/v1/x", "TRACE", None, PUBLIC, False, "method"),
    ("https://api.example.com/", "GET", None, ["2606:2800:21f:cb07:6820:80da:af6b:8b2c"], True, "network:api.example.com"),
    ("http://api.example.com/", "GET", None, PUBLIC, False, "https"),
    ("https://api.example.com:8443/", "GET", None, PUBLIC, False, "https"),
    ("https://user:pw@api.example.com/", "GET", None, PUBLIC, False, "https"),
    ("https://api.example.com@evil.example/", "GET", None, PUBLIC, False, "https"),
    ("ftp://api.example.com/", "GET", None, PUBLIC, False, "https"),
    ("https://api.example.com/", "GET", None, [], False, "does not resolve"),
    # Rebinding: a name that answers with a private address, even beside a public one, is refused.
    ("https://rebind.example/", "GET", None, ["10.0.0.5"], False, "private"),
    ("https://rebind.example/", "GET", None, [*PUBLIC, "127.0.0.1"], False, "private"),
    ("https://rebind.example/", "GET", None, ["169.254.169.254"], False, "never"),
    ("https://rebind.example/", "GET", None, ["100.100.1.1"], False, "private"),
    ("https://rebind.example/", "GET", None, ["0.0.0.0"], False, "never"),
    ("https://rebind.example/", "GET", None, ["::ffff:93.184.215.14"], False, "IPv4"),
    ("https://rebind.example/", "GET", None, ["fe80::1"], False, "never"),
    ("https://rebind.example/", "GET", None, ["ff02::1"], False, "never"),
    ("https://rebind.example/", "GET", None, ["fc00::1"], False, "private"),
    # NAT64: the well-known prefix is judged by the IPv4 address it carries; the local-use one is never reached.
    ("https://rebind.example/", "GET", None, ["64:ff9b::a00:5"], False, "NAT64"),
    ("https://rebind.example/", "GET", None, ["64:ff9b::7f00:1"], False, "NAT64"),
    ("https://rebind.example/", "GET", None, ["64:ff9b::a9fe:a9fe"], False, "NAT64"),
    ("https://rebind.example/", "GET", None, [*PUBLIC, "64:ff9b::c0a8:101"], False, "NAT64"),
    ("https://rebind.example/", "GET", None, ["64:ff9b:1::a00:5"], False, "local NAT64"),
    ("https://rebind.example/", "GET", None, ["64:ff9b:1:ffff::5db8:d70e"], False, "local NAT64"),
    ("https://[64:ff9b::7f00:1]/", "GET", None, PUBLIC, False, "NAT64"),
    ("https://rebind.example/", "GET", None, ["64:ff9b::5db8:d70e"], True, "network:rebind.example"),
    # Addresses written in other ways: decimal, octal, hex, short, mapped, IPv6 loopback.
    ("https://2130706433/", "GET", None, PUBLIC, False, "https"),
    ("https://0177.0.0.1/", "GET", None, PUBLIC, False, "https"),
    ("https://0x7f.0.0.1/", "GET", None, PUBLIC, False, "https"),
    ("https://127.1/", "GET", None, PUBLIC, False, "https"),
    ("https://127.0.0.1/", "GET", None, PUBLIC, False, "private"),
    ("https://[::1]/", "GET", None, PUBLIC, False, "private"),
    ("https://[::ffff:127.0.0.1]/", "GET", None, PUBLIC, False, "IPv4"),
    ("https://[::]/", "GET", None, PUBLIC, False, "never"),
    ("https://93.184.215.14/", "GET", None, ["10.0.0.1"], True, "network:93.184.215.14"),
    # A private connection: its exact scheme, host and port, its paths, the home ranges.
    ("http://ha.example:8123/api/states/light.bedroom", "GET", HOME, ["192.168.1.20"], True, "network:ha.example:8123"),
    ("http://ha.example:8123/api/services/script/turn_on", "POST", HOME, ["192.168.1.20"], True, "network:ha.example:8123:write"),
    ("http://ha.example:8123/api/config", "GET", HOME, ["192.168.1.20"], False, "paths"),
    ("http://ha.example:8123/api/states/../config", "GET", HOME, ["192.168.1.20"], False, "outside"),
    ("http://ha.example:8123/api/states/%2e%2e/config", "GET", HOME, ["192.168.1.20"], False, "outside"),
    ("http://ha.example:8123/api/states/x", "GET", HOME, ["127.0.0.1"], True, "network:ha.example:8123"),
    ("http://ha.example:8123/api/states/x", "GET", HOME, ["169.254.1.1"], False, "never"),
    ("http://ha.example:8123/api/states/x", "GET", HOME, ["::ffff:192.168.1.20"], False, "IPv4"),
    ("http://ha.example:8123/api/states/x", "GET", HOME, ["224.0.0.1"], False, "never"),
    ("http://ha.example:8124/api/states/x", "GET", HOME, ["192.168.1.20"], False, "is not"),
    ("https://ha.example:8123/api/states/x", "GET", HOME, ["192.168.1.20"], False, "is not"),
    ("http://ha.example/api/states/x", "GET", HOME, ["192.168.1.20"], False, "is not"),
    ("http://u:p@ha.example:8123/api/states/x", "GET", HOME, ["192.168.1.20"], False, "credentials"),
    ("http://192.168.1.20:8123/api/x", "PUT", LAN_IP, ["8.8.8.8"], True, "network:192.168.1.20:8123:write"),
    ("https://tv.example.ts.net/launch", "POST", TAILNET, ["100.101.102.103"], True, "network:tv.example.ts.net:write"),
    # A public connection does not reach the home network, and plain http needs a private one.
    ("https://api.example.com/x", "GET", PUBLIC_API, ["192.168.1.1"], False, "private"),
    ("http://api.example.com:443/x", "GET", PUBLIC_API.model_copy(update={"scheme": "http"}), PUBLIC, False, "home network"),
]


@pytest.mark.parametrize(("url", "method", "connection", "answer", "allowed", "said"), TABLE)
def test_the_rule(url, method, connection, answer, allowed, said):
    verdict = decide(method, url, connection, answer)
    assert verdict.allowed is allowed, (url, verdict)
    if allowed:
        assert verdict.grant == said and verdict.ip
    else:
        assert said in verdict.reason and verdict.grant is None


def test_a_connection_is_strict_about_what_it_names():
    for bad in ({"host": "2130706433"}, {"host": "a b"}, {"scheme": "ftp"}, {"port": 0}, {"path_prefixes": ["api/"]}, {"path_prefixes": ["/api/../"]}, {"name": "Has Space"}):
        with pytest.raises(ValueError):
            Connection.model_validate({**HOME.model_dump(), **bad})


class Seen:
    def __init__(self, status=200, text="ok", headers=None):
        self.requests: list[httpx.Request] = []
        self.answer = (status, text, headers or {})

    def __call__(self, request: httpx.Request) -> httpx.Response:
        self.requests.append(request)
        status, text, headers = self.answer
        return httpx.Response(status, text=text, headers=headers)


def resolver(*answers):
    calls = iter(answers)

    async def resolve(host, port):
        return next(calls)

    return resolve


@pytest.mark.anyio
async def test_the_call_goes_to_the_checked_address_with_the_name_kept():
    seen = Seen()
    net = Net(5, 1000, 1000, 8, resolver=resolver(PUBLIC), transport=httpx.MockTransport(seen))
    assert await net.call("GET", "https://api.example.com/v1/x?q=1") == "ok"
    request = seen.requests[0]
    assert request.url.host == "93.184.215.14" and request.url.path == "/v1/x" and request.url.query == b"q=1"
    assert request.headers["host"] == "api.example.com"
    assert request.extensions["sni_hostname"] == "api.example.com"


@pytest.mark.anyio
async def test_dns_is_asked_on_every_call_so_a_second_answer_cannot_rebind():
    seen = Seen()
    net = Net(5, 1000, 1000, 8, resolver=resolver(PUBLIC, ["127.0.0.1"]), transport=httpx.MockTransport(seen))
    assert await net.call("GET", "https://rebind.example/") == "ok"
    assert "private" in await net.call("GET", "https://rebind.example/")
    assert len(seen.requests) == 1


@pytest.mark.anyio
async def test_no_redirect_size_and_status():
    net = Net(5, 1000, 1000, 8, resolver=resolver(PUBLIC), transport=httpx.MockTransport(Seen(302, "", {"location": "http://127.0.0.1/"})))
    assert "redirects" in await net.call("GET", "https://api.example.com/")
    net = Net(5, 10, 1000, 8, resolver=resolver(PUBLIC), transport=httpx.MockTransport(Seen(text="x" * 100)))
    assert "larger" in await net.call("GET", "https://api.example.com/")
    net = Net(5, 1000, 1000, 8, resolver=resolver(PUBLIC), transport=httpx.MockTransport(Seen(500)))
    assert "500" in await net.call("GET", "https://api.example.com/")
    net = Net(5, 1000, 10, 8, resolver=resolver(PUBLIC), transport=httpx.MockTransport(Seen()))
    assert "body is larger" in await net.call("POST", "https://api.example.com/", {"long": "x" * 50})


@pytest.mark.anyio
async def test_a_connection_adds_its_vault_headers_and_an_echo_is_masked(tmp_path):
    hosts = HostBook(tmp_path)
    hosts.add(HOME.model_copy(update={"headers": "home"}))
    seen = Seen(text='{"echo": "Bearer abcdef123456", "token": "abcdef123456"}')
    net = Net(5, 1000, 1000, 8, hosts=hosts, vault=lambda ref: {"Authorization": "Bearer abcdef123456"} if ref == "home" else {}, resolver=resolver(["192.168.1.20"]), transport=httpx.MockTransport(seen))
    said = await net.call("POST", "http://ha.example:8123/api/services/script/turn_on", {"entity_id": "script.wake"})
    assert "abcdef123456" not in said and "[hidden]" in said
    request = seen.requests[0]
    assert request.headers["authorization"] == "Bearer abcdef123456" and request.headers["host"] == "ha.example:8123"
    assert json.loads(request.content) == {"entity_id": "script.wake"} and request.url.host == "192.168.1.20"
    assert "sni_hostname" not in request.extensions


@pytest.mark.anyio
async def test_net_send_needs_the_write_grant_and_keeps_net_fetch_as_it_was(tmp_path):
    from medra.harness.manifest import AgentManifest, Grant, Permission, decide_call

    hosts = HostBook(tmp_path)
    hosts.add(HOME)
    seen = Seen()
    tools = {t.tool.name: t for t in net_tools(5, 1000, httpx.MockTransport(seen), hosts=hosts, resolver=resolver(["192.168.1.20"], ["192.168.1.20"]))}
    fetch, send = tools["net_fetch"], tools["net_send"]
    assert fetch.scope({"url": "http://ha.example:8123/api/states/x"}) == "network:ha.example:8123"
    assert fetch.scope({"url": "http://other.example/"}) is None
    url = "http://ha.example:8123/api/services/script/turn_on"
    assert send.scope({"url": url, "method": "post"}) == "network:ha.example:8123:write"
    assert send.scope({"url": url, "method": "GET"}) is None
    assert "POST, PUT" in await send.run({"url": url, "method": "GET"})
    agent = AgentManifest(id="a", name="A", icon="bot", description="x", tools=["net_fetch", "net_send"], grants=[Grant(tool="network:ha.example:8123", permission=Permission.ALLOW)])
    assert decide_call(agent, fetch.tool, "network:ha.example:8123") is Permission.ALLOW
    assert decide_call(agent, send.tool, "network:ha.example:8123:write") is Permission.ASK
    assert await send.run({"url": url, "method": "POST", "body": {"x": 1}}) == "ok"
    assert await fetch.run({"url": "http://ha.example:8123/api/states/x"}) == "ok"
    assert [r.method for r in seen.requests] == ["POST", "GET"]


def test_a_grant_for_one_port_never_covers_another_service_on_the_same_host(tmp_path):
    from medra.harness.manifest import AgentManifest, Grant, Permission, decide_call

    hosts = HostBook(tmp_path)
    hosts.add(HOME)
    hosts.add(HOME.model_copy(update={"name": "nas", "port": 9000, "path_prefixes": []}))
    fetch = {t.tool.name: t for t in net_tools(5, 1000, hosts=hosts)}["net_fetch"]
    assert fetch.scope({"url": "http://ha.example:9000/x"}) == "network:ha.example:9000"
    agent = AgentManifest(id="a", name="A", icon="bot", description="x", tools=["net_fetch"], grants=[Grant(tool="network:ha.example:8123", permission=Permission.ALLOW)])
    assert decide_call(agent, fetch.tool, fetch.scope({"url": "http://ha.example:8123/api/states/x"})) is Permission.ALLOW
    assert decide_call(agent, fetch.tool, fetch.scope({"url": "http://ha.example:9000/x"})) is Permission.ASK


SECOND = HOME.model_copy(update={"name": "nas", "port": 9000})
PUBLIC_TOO = Connection(name="site", scheme="https", host="ha.example", port=443)


@pytest.mark.parametrize(
    ("name", "connections", "now"),
    [
        ("network:ha.example", [HOME], "network:ha.example:8123"),
        ("network:ha.example:write", [HOME], "network:ha.example:8123:write"),
        ("network:192.168.1.20:write", [LAN_IP], "network:192.168.1.20:8123:write"),
        # The internet's grant on a host with a connection on 443 too: still one connection away from it.
        ("network:ha.example", [HOME, PUBLIC_TOO], "network:ha.example:8123"),
        # Two services on one host: nobody can tell which one was meant, so it asks again.
        ("network:ha.example", [HOME, SECOND], None),
        # A host with no connection away from 443, a grant that names its port, another kind of grant: as they are.
        ("network:api.example.com", [HOME, PUBLIC_API], None),
        ("network:tv.example.ts.net:write", [TAILNET], None),
        ("network:ha.example:8123", [HOME], None),
        ("network:ha.example:8123:write", [HOME], None),
        ("weather_forecast", [HOME], None),
    ],
)
def test_a_grant_from_before_moves_to_the_one_connection_on_its_host(name, connections, now):
    assert grant_moves([name], connections) == ({name: now} if now else {})


def test_an_agents_grant_from_before_names_its_port_after_a_start(tmp_path):
    from medra.apps.access import AccessBook
    from medra.harness.manifest import Permission

    cfg = Settings(apps_dir=tmp_path / "apps", notes_dir=tmp_path / "notes", agents_dir=tmp_path / "agents", connectors_dir=tmp_path / "connectors")
    HostBook(cfg.connectors_dir).add(HOME)
    AccessBook(cfg).set_tool("general", "network:ha.example", Permission.ALLOW)
    AccessBook(cfg).set_tool("general", "network:api.example.com", Permission.DENY)
    with TestClient(create_app(cfg)):
        pass
    assert AccessBook(cfg).tool_choices("general") == {"network:ha.example:8123": Permission.ALLOW, "network:api.example.com": Permission.DENY}


def test_the_hosts_endpoints_keep_headers_in_the_vault_and_never_show_them(tmp_path, monkeypatch):
    monkeypatch.setenv("MEDRA_TEST_KEY", "a long random test key")
    cfg = Settings(apps_dir=tmp_path / "apps", notes_dir=tmp_path / "notes", agents_dir=tmp_path / "agents", connectors_dir=tmp_path / "connectors", connector_key_env="MEDRA_TEST_KEY")
    with TestClient(create_app(cfg)) as c:
        assert c.get("/network/hosts").json() == []
        added = c.post("/network/hosts", json={"name": "home", "url": "http://ha.example:8123", "private": True, "path_prefixes": ["/api/states/"], "headers": {"Authorization": "Bearer abcdef123456"}})
        assert added.status_code == 200, added.text
        assert added.json() == [{"name": "home", "scheme": "http", "host": "ha.example", "port": 8123, "private": True, "path_prefixes": ["/api/states/"], "title": None, "headers": ["Authorization"]}]
        assert "abcdef123456" not in (tmp_path / "connectors" / "hosts.json").read_text() + (tmp_path / "connectors" / "sign-ins.enc").read_text()
        assert c.post("/network/hosts", json={"name": "again", "url": "http://ha.example:8123"}).status_code == 409
        assert c.post("/network/hosts", json={"name": "bad", "url": "http://0177.0.0.1/"}).status_code == 400
        assert destinations(cfg, Send("home")) == [{"to": "home", "name": "home", "host": "ha.example"}]
        assert c.delete("/network/hosts/home").json() == []
        assert c.delete("/network/hosts/home").status_code == 404
        assert destinations(cfg, Send("home")) == []


def test_a_hosts_headers_stay_with_its_address_and_a_refused_change_changes_nothing(tmp_path, monkeypatch):
    monkeypatch.setenv("MEDRA_TEST_KEY", "a long random test key")
    cfg = Settings(apps_dir=tmp_path / "apps", notes_dir=tmp_path / "notes", agents_dir=tmp_path / "agents", connectors_dir=tmp_path / "connectors", connector_key_env="MEDRA_TEST_KEY")
    with TestClient(create_app(cfg)) as c:
        home = {"name": "home", "url": "http://ha.example:8123", "private": True, "headers": {"Authorization": "Bearer home-token-123"}}
        lan = {"name": "lan", "url": "http://192.168.1.20:8123", "private": True, "headers": {"Authorization": "Bearer lan-token-456"}}
        assert c.post("/network/hosts", json=home).status_code == 200
        assert c.post("/network/hosts", json=lan).status_code == 200
        # Moving lan onto home's address is refused, and lan keeps its own headers.
        clash = c.post("/network/hosts", json={**lan, "url": "http://ha.example:8123", "headers": {"Authorization": "Bearer stolen-789"}})
        assert clash.status_code == 409
        assert Vault(cfg).host_headers("lan") == {"Authorization": "Bearer lan-token-456"}
        assert Vault(cfg).host_headers("home") == {"Authorization": "Bearer home-token-123"}
        # The same address with the headers left out keeps them.
        same = c.post("/network/hosts", json={"name": "home", "url": "http://ha.example:8123", "private": True})
        assert next(r for r in same.json() if r["name"] == "home")["headers"] == ["Authorization"]
        # A new port, host or scheme drops them: they were given for the old place.
        for url in ("http://ha.example:9000", "http://ha2.example:9000", "https://ha2.example:9000"):
            moved = c.post("/network/hosts", json={"name": "lan", "url": url, "private": True})
            assert moved.status_code == 200, moved.text
            assert next(r for r in moved.json() if r["name"] == "lan")["headers"] == []
            assert Vault(cfg).host_headers("lan") == {}
            c.post("/network/hosts", json={**lan, "url": url})


# Every kind of host an app may declare, without and with a port: (declared, the place it is, a URL it then reaches).
PLACES = [
    # A name on the internet: alone it is https on 443; with a port it is one of the person's hosts on that port.
    ("api.open-meteo.com", "api.open-meteo.com", "https://api.open-meteo.com/v1/x"),
    ("api.open-meteo.com:8443", "api.open-meteo.com:8443", "https://api.open-meteo.com:8443/v1/x"),
    ("API.Open-Meteo.com", "api.open-meteo.com", "https://api.open-meteo.com/"),
    ("api.open-meteo.com:443", "api.open-meteo.com", "https://api.open-meteo.com/"),
    # A name on the home network (.local, a tailnet name), with its port.
    ("homeassistant.local:8123", "homeassistant.local:8123", "http://homeassistant.local:8123/api/states"),
    ("tv.example.ts.net:8080", "tv.example.ts.net:8080", "http://tv.example.ts.net:8080/launch"),
    # A name of one label: never alone (it is not a place on the internet), fine with a port.
    ("nas", None, None),
    ("nas:9000", "nas:9000", "http://nas:9000/x"),
    # An IPv4 address: never alone, fine with a port.
    ("192.168.1.20", None, None),
    ("192.168.1.20:8123", "192.168.1.20:8123", "http://192.168.1.20:8123/api/states"),
    # An IPv6 address: only in brackets and with a port.
    ("[fd00::1]", None, None),
    ("fd00::1", None, None),
    ("[fd00::1]:8123", "[fd00::1]:8123", "http://[fd00::1]:8123/api/states"),
    ("[ha.local]:8123", None, None),
    # Ambiguous hosts and bad ports, with and without a port.
    ("2130706433", None, None),
    ("2130706433:80", None, None),
    ("0x7f.1:8123", None, None),
    ("ha.local:0", None, None),
    ("ha.local:65536", None, None),
    ("ha.local:08123", None, None),
    ("ha.local:", None, None),
    ("not a host", None, None),
    ("not a host:80", None, None),
    ("user@ha.local:8123", None, None),
]


@pytest.mark.parametrize(("declared", "place", "url"), PLACES)
def test_a_declared_place_is_the_grant_a_call_there_needs(declared, place, url):
    assert declared_place(declared) == place
    if url is not None:
        # What the app declares is exactly what a call to that address is decided by, so the person's one answer covers it.
        assert grant_for("GET", parse(url)) == f"network:{place}"


def test_a_place_is_named_for_the_person_and_never_by_a_bare_address():
    ha = Connection(name="home_assistant", scheme="http", host="192.168.1.20", port=8123, private=True, title="Home Assistant")
    bare = ha.model_copy(update={"title": None})
    assert shown_place("http://192.168.1.20:8123/api/states", ha) == "Home Assistant"
    assert shown_place("http://192.168.1.20:8123/api/states", bare) == "home assistant"
    assert shown_place("http://ha.example:8123/api/states", HOME) == "ha.example"
    assert shown_place("https://api.example.com/x", None) == "api.example.com"


def test_a_step_names_the_persons_host_and_not_its_address(tmp_path):
    from medra.harness.loop import step_line

    hosts = HostBook(tmp_path)
    hosts.add(Connection(name="home_assistant", scheme="http", host="192.168.1.20", port=8123, private=True, title="Home Assistant"))
    fetch, send = net_tools(5, 1000, hosts=hosts)[:2]
    url = "http://192.168.1.20:8123/api/states/light.bedroom"
    assert step_line(fetch, json.dumps({"url": url}), Settings(), "es") == "Abrir Home Assistant"
    assert step_line(send, json.dumps({"url": url, "method": "POST"}), Settings(), "es") == "Enviar algo a Home Assistant"
