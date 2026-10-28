import pytest
from fastapi.testclient import TestClient

from medra.apps.book import AppBook
from medra.server import create_app
from medra.settings import Settings

from tests.test_loop import Scripted

TOKEN = {"Authorization": "Bearer secret"}


def client(tmp_path, **kw) -> TestClient:
    cfg = Settings(apps_dir=tmp_path / "apps", notes_dir=tmp_path / "notes", agents_dir=tmp_path / "agents", **kw)
    return TestClient(create_app(cfg, provider_of=lambda s, name: Scripted()))


def test_the_templates_are_listed_without_their_programs(tmp_path):
    rows = {r["id"]: r for r in client(tmp_path).get("/app-templates").json()}
    assert set(rows) == {"tracker", "checklist", "counter", "countdown", "weather", "live", "hydration", "meditation", "mood", "workout", "canvas", "alarm-clock", "sleep", "workouts", "code", "home", "correlations", "filled"}
    tracker = rows["tracker"]
    assert tracker["reads"] == ["Its own data"] and tracker["keeps"] == ["Stays here"] and tracker["unlocks"]
    assert [p["name"] for p in tracker["params"]] == ["what", "unit", "unit_one", "goal", "mode"]
    assert tracker["params"][4]["options"] == ["total", "latest"] and tracker["languages"] == ["en", "es"]
    assert "screen" not in tracker and "texts" not in tracker


def test_an_app_goes_from_creation_to_deletion_through_the_endpoints(tmp_path):
    c = client(tmp_path)
    assert c.get("/apps").json() == []
    made = c.post("/apps", json={"template": "tracker", "params": {"what": "Agua", "goal": 2}, "widget": True, "language": "es"})
    assert made.status_code == 200
    body = made.json()
    assert body["id"] == "agua" and body["kind"] == "app" and body["widget_program"] and body["program"].startswith("root = Reply(")
    assert [r["id"] for r in c.get("/apps").json()] == ["agua"]
    assert c.get("/apps/agua").json()["data"]["summary"]["entries"] == 0

    logged = c.post("/apps/agua/entries", json={"values": {"value": "1,5"}})
    assert logged.status_code == 200 and logged.json()["data"]["entries"][0]["value"] == 1.5
    assert [r["value"] for r in AppBook(Settings(apps_dir=tmp_path / "apps", notes_dir=tmp_path / "notes")).records("agua")] == [1.5]

    paused = c.post("/apps/agua/state", json={"paused": True})
    assert paused.json()["state"] == "paused"
    assert c.post("/apps/agua/entries", json={"values": {"value": 1}}).status_code == 409
    assert c.post("/apps/agua/state", json={"paused": False}).json()["state"] == "active"
    assert c.post("/apps/agua/state", json={"widget": False}).json()["widget_program"] is None

    assert c.delete("/apps/agua").json() == {"ok": True}
    assert c.get("/apps/agua").status_code == 404
    assert not (tmp_path / "notes").exists() and len(list((tmp_path / "apps" / "deleted").glob("agua-*.json"))) == 1  # its data is kept aside, and no note was ever written


def test_mistakes_are_plain_codes(tmp_path):
    c = client(tmp_path)
    assert c.post("/apps", json={"template": "nope"}).status_code == 400
    assert c.post("/apps", json={"template": "tracker", "params": {"goal": "lots"}}).status_code == 400
    assert c.post("/apps", json={}).status_code == 422
    assert c.get("/apps/zzz").status_code == 404
    assert c.post("/apps/zzz/entries", json={"values": {}}).status_code == 404
    assert c.post("/apps/zzz/state", json={"paused": True}).status_code == 404
    assert c.delete("/apps/zzz").status_code == 404
    c.post("/apps", json={"template": "tracker", "params": {"what": "Peso"}})
    assert c.post("/apps/peso/entries", json={"values": {"value": "mucho"}}).status_code == 400


def test_a_declined_offer_is_remembered_through_the_endpoint(tmp_path):
    c = client(tmp_path)
    assert c.post("/apps/offers/decline", json={"template": "tracker", "params": {"what": "Agua"}}).json() == {"id": "offer-tracker-agua"}
    assert (tmp_path / "apps" / "declined.json").is_file()
    assert c.post("/apps/offers/decline", json={"template": "nope"}).status_code == 400
    assert c.get("/apps").json() == []


def test_every_app_endpoint_needs_the_token_when_there_is_one(tmp_path):
    c = client(tmp_path, auth_token="secret")
    calls = [
        ("get", "/app-templates", None),
        ("get", "/apps", None),
        ("post", "/apps", {"template": "counter"}),
        ("get", "/apps/read", None),
        ("post", "/apps/read/entries", {"values": {}}),
        ("post", "/apps/read/state", {"paused": True}),
        ("post", "/apps/offers/decline", {"template": "counter"}),
        ("delete", "/apps/read", None),
    ]
    for method, url, body in calls:
        assert getattr(c, method)(url, **({"json": body} if body is not None else {})).status_code == 401, url
        assert getattr(c, method)(url, headers={"Authorization": "Bearer wrong"}, **({"json": body} if body is not None else {})).status_code == 401, url
    assert c.post("/apps", json={"template": "counter"}, headers=TOKEN).status_code == 200
    assert c.get("/apps/read", headers=TOKEN).status_code == 200
    assert c.get("/apps", headers=TOKEN).json()[0]["id"] == "read"


def test_with_apps_turned_off_the_endpoints_and_the_tools_are_gone(tmp_path):
    c = client(tmp_path, apps_enabled=False)
    for url in ("/app-templates", "/apps", "/apps/x"):
        assert c.get(url).status_code == 404
    assert c.post("/apps", json={"template": "counter"}).status_code == 404
    from medra.tools.catalogue import build_tools

    assert "app_make" not in build_tools(Settings(apps_enabled=False)) and "app_make" in build_tools(Settings())


@pytest.mark.parametrize("name", ["../x", "a/b"])
def test_an_id_cannot_walk_out_of_the_apps_folder(tmp_path, name):
    c = client(tmp_path)
    (tmp_path / "x.json").write_text("{}")
    assert c.get(f"/apps/{name}").status_code == 404
