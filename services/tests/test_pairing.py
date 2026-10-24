import json

from fastapi.testclient import TestClient

from medra.devices import Devices, normalise_code, shown_code
from medra.pair import main as pair_main
from medra.pair import pair_link
from medra.server import create_app
from medra.settings import Forget, Settings

from tests.test_loop import Scripted


def settings(tmp_path, **kw) -> Settings:
    return Settings(
        apps_dir=tmp_path / "apps",
        notes_dir=tmp_path / "notes",
        agents_dir=tmp_path / "agents",
        devices_file=tmp_path / "devices.json",
        pairing_file=tmp_path / "pairing.json",
        forget=Forget(epoch_file=tmp_path / "epoch.json"),
        auth_required=True,
        **kw,
    )


def server(s: Settings) -> TestClient:
    return TestClient(create_app(s, provider_of=lambda _, name: Scripted('root = Text("Hi")'), tools={}))


def devices(s: Settings, now=None) -> Devices:
    return Devices(s.devices_file, s.pairing_file, max_attempts=s.pair_max_attempts, **({"now": now} if now else {}))


def test_a_phone_pairs_once_and_then_its_token_lets_it_in(tmp_path):
    s = settings(tmp_path)
    c = server(s)
    assert c.get("/agents").status_code == 401
    code = devices(s).new_code()
    paired = c.post("/pair", json={"code": shown_code(code).lower(), "device_name": "Pixel"})
    assert paired.status_code == 200
    token = paired.json()["token"]
    me = {"Authorization": f"Bearer {token}"}
    assert c.get("/agents", headers=me).status_code == 200
    assert c.get("/devices/me", headers=me).json()["name"] == "Pixel"
    # The code worked once.
    assert c.post("/pair", json={"code": code, "device_name": "Other"}).status_code == 403


def test_only_a_hash_of_the_token_is_kept(tmp_path):
    s = settings(tmp_path)
    c = server(s)
    code = devices(s).new_code()
    token = c.post("/pair", json={"code": code}).json()["token"]
    kept = s.devices_file.read_text()
    assert token not in kept and code not in s.devices_file.read_text()
    assert json.loads(kept)[0]["token_sha256"]


def test_a_wrong_code_counts_and_too_many_void_it(tmp_path):
    s = settings(tmp_path, pair_max_attempts=2)
    c = server(s)
    code = devices(s).new_code()
    assert c.post("/pair", json={"code": "WRONG123"}).status_code == 403
    assert c.post("/pair", json={"code": "WRONG456"}).status_code == 403
    assert c.post("/pair", json={"code": code}).status_code == 403


def test_a_code_expires(tmp_path):
    s = settings(tmp_path)
    clock = [1000.0]
    book = devices(s, now=lambda: clock[0])
    code = book.new_code()
    clock[0] += s.pair_code_minutes * 60 + 1
    try:
        book.pair(code, "Phone")
        raise AssertionError("an expired code paired")
    except Exception as error:
        assert "expired" in str(error)


def test_a_device_can_be_listed_and_revoked(tmp_path):
    s = settings(tmp_path)
    c = server(s)
    first = c.post("/pair", json={"code": devices(s).new_code(), "device_name": "A"}).json()
    second = c.post("/pair", json={"code": devices(s).new_code(), "device_name": "B"}).json()
    a = {"Authorization": f"Bearer {first['token']}"}
    b = {"Authorization": f"Bearer {second['token']}"}
    assert [d["name"] for d in c.get("/devices", headers=a).json()] == ["A", "B"]
    assert "token_sha256" not in c.get("/devices", headers=a).json()[0]
    assert c.delete(f"/devices/{second['device']['id']}", headers=a).json() == {"ok": True}
    assert c.get("/agents", headers=b).status_code == 401
    # Unpairing from the phone itself.
    assert c.delete("/devices/me", headers=a).json() == {"ok": True}
    assert c.get("/agents", headers=a).status_code == 401


def test_the_admin_token_still_lets_in(tmp_path):
    c = server(settings(tmp_path, auth_token="admin"))
    admin = {"Authorization": "Bearer admin"}
    assert c.get("/agents", headers=admin).status_code == 200
    me = c.get("/devices/me", headers=admin).json()
    assert me["id"] is None and me["data_epoch"]
    assert c.get("/agents", headers={"Authorization": "Bearer nope"}).status_code == 401


def test_every_endpoint_but_pairing_and_health_needs_a_token(tmp_path):
    c = server(settings(tmp_path))
    assert c.get("/health").status_code == 200
    for method, path in [("get", "/apps"), ("get", "/app/latest"), ("get", "/proactive/today"), ("get", "/devices"), ("post", "/approve")]:
        assert getattr(c, method)(path).status_code == 401, path


def test_the_command_prints_a_code_and_a_link_the_server_takes(tmp_path, capsys):
    s = settings(tmp_path)
    assert pair_main(["--url", "https://medra.example.org/", "--no-qr"], settings=s) == 0
    out = capsys.readouterr().out
    code = next(line.split()[1] for line in out.splitlines() if line.startswith("Code:"))
    assert pair_link("https://medra.example.org/", normalise_code(code)) in out
    assert server(s).post("/pair", json={"code": code}).status_code == 200
    assert pair_main(["--list"], settings=s) == 0
    assert "Phone" in capsys.readouterr().out


def test_the_command_needs_an_address(tmp_path):
    assert pair_main(["--no-qr"], settings=settings(tmp_path)) == 2
