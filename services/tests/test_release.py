import hashlib
import json

from fastapi.testclient import TestClient

from medra.server import create_app
from medra.settings import Settings

from tests.test_loop import Scripted

APK = b"PK\x03\x04 not really an apk, but bytes all the same" * 100


def client(tmp_path, apk: bytes | None = APK, info: dict | str | None = None, **kw) -> TestClient:
    folder = tmp_path / "app"
    folder.mkdir(parents=True)
    if apk is not None:
        (folder / "medra.apk").write_bytes(apk)
    if info is not None:
        (folder / "medra.json").write_text(info if isinstance(info, str) else json.dumps(info))
    cfg = Settings(
        apps_dir=tmp_path / "apps",
        notes_dir=tmp_path / "notes",
        agents_dir=tmp_path / "agents",
        app_release_apk=folder / "medra.apk",
        app_release_info=folder / "medra.json",
        **kw,
    )
    return TestClient(create_app(cfg, provider_of=lambda s, name: Scripted()))


def test_the_latest_build_is_described_from_the_apk_itself(tmp_path):
    c = client(tmp_path, info={"version_code": 312, "version_name": "2026.10.19-abc1234", "notes": "Updates without cables"})
    assert c.get("/app/latest").json() == {
        "version_code": 312,
        "version_name": "2026.10.19-abc1234",
        "size": len(APK),
        "sha256": hashlib.sha256(APK).hexdigest(),
        "notes": "Updates without cables",
    }


def test_the_apk_is_sent_as_an_android_package(tmp_path):
    c = client(tmp_path, info={"version_code": 5})
    response = c.get("/app/latest.apk")
    assert response.status_code == 200
    assert response.headers["content-type"] == "application/vnd.android.package-archive"
    assert response.content == APK
    assert c.get("/app/latest").json()["version_name"] == "5"


def test_a_new_apk_gets_a_new_checksum(tmp_path):
    c = client(tmp_path, info={"version_code": 1})
    first = c.get("/app/latest").json()["sha256"]
    (tmp_path / "app" / "medra.apk").write_bytes(b"another build, longer than the first one" * 1000)
    assert c.get("/app/latest").json()["sha256"] != first


def test_without_a_build_there_is_nothing_to_offer(tmp_path):
    assert client(tmp_path / "a", apk=None, info={"version_code": 1}).get("/app/latest").status_code == 404
    assert client(tmp_path / "b", info=None).get("/app/latest.apk").status_code == 404
    assert client(tmp_path / "c", info="not json").get("/app/latest").status_code == 404
    assert client(tmp_path / "d", info={"version_name": "x"}).get("/app/latest").status_code == 404


def test_updates_can_be_turned_off(tmp_path):
    c = client(tmp_path, info={"version_code": 1}, app_release_enabled=False)
    assert c.get("/app/latest").status_code == 404
    assert c.get("/app/latest.apk").status_code == 404


def test_the_update_needs_the_token_like_everything_else(tmp_path):
    c = client(tmp_path, info={"version_code": 1}, auth_token="secret")
    assert c.get("/app/latest").status_code == 401
    assert c.get("/app/latest.apk").status_code == 401
    good = {"Authorization": "Bearer secret"}
    assert c.get("/app/latest", headers=good).status_code == 200
    assert c.get("/app/latest.apk", headers=good).content == APK


def test_health_answers_without_a_token(tmp_path):
    c = client(tmp_path, auth_token="secret")
    assert c.get("/health").json() == {"ok": True}
