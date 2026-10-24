"""The person's data as a whole (medra/backup.py, batch V9): the nightly copy, the export, the deletion and the restore.

The table of places is walked whole: every setting that names somewhere the server keeps data has its row, and every row
is in the copy, the export and the deletion as its kind says, on disk. A day of the server leaves no file that no row
names. After the deletion the server starts again and works, with nothing of the person in it."""

import asyncio
import io
import json
import tarfile
import time
import zipfile
from datetime import datetime
from pathlib import Path
from typing import Any
from zoneinfo import ZoneInfo

import pytest
from fastapi.testclient import TestClient
from pydantic import BaseModel

import medra.backup as backup_module
import medra.settings as settings_module
from medra.backup import KINDS, PLACES, BackupError, Backups, Confirmations, does, export, forget, main, owner, restore
from medra.server import create_app
from medra.settings import ROOT, Settings

from tests.test_features import Network, run_everything, settings_with
from tests.test_wake import Model, server_settings

ZONE = ZoneInfo("Europe/Madrid")
SHIPPED = (ROOT / "services", ROOT / "packages")


def data_paths(model: BaseModel, prefix: str = ""):
    """Every setting that is a path, with its name and its value, nested groups included."""
    for name, info in type(model).model_fields.items():
        value = getattr(model, name)
        if isinstance(value, BaseModel):
            yield from data_paths(value, f"{prefix}{name}.")
        elif isinstance(value, Path) or (value is None and "Path" in str(info.annotation)):
            yield f"{prefix}{name}", value


def put_path(settings: Settings, name: str, value: Path) -> None:
    *owners, last = name.split(".")
    holder: Any = settings
    for part in owners:
        holder = getattr(holder, part)
    setattr(holder, last, value)


def in_root(settings: Settings, root: Path, tmp_path: Path) -> Settings:
    """Every place of data under [root], as on a server whose data folder is [root]."""
    for name, value in list(data_paths(settings)):
        if value is None or any(value.is_relative_to(s) for s in SHIPPED):
            continue
        for base in (ROOT / "data", root, tmp_path):
            if value.is_relative_to(base):
                put_path(settings, name, root / value.relative_to(base))
                break
    settings.backup.data_dir = root
    settings.backup.dir = root / "backups"
    settings.backup.aside_dir = root / ".before-restore"
    return settings


def data_settings(tmp_path: Path, **kw) -> Settings:
    return in_root(server_settings(tmp_path / "data", notify_dir=tmp_path / "data" / "notifications", **kw), tmp_path / "data", tmp_path)


def plant(settings: Settings) -> dict[str, Path]:
    """One file of its own in every place, and the file the notifications keep."""
    planted = {}
    for place in PLACES:
        root = place.path(settings)
        if place.match:
            path = root / place.match.replace("*", "2000-01-01T000000")
        elif root.suffix:  # a file of its own
            path = root
        else:
            path = root / f"{place.id}-planted.txt"
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(f"what {place.id} keeps\n")
        planted[place.id] = path
    (settings.notify_dir / "push.json").write_text("{}")
    return planted


# --- the table -------------------------------------------------------------------------------------------------------


def test_every_setting_that_keeps_data_has_its_row():
    s = Settings()
    ids = [p.id for p in PLACES]
    assert len(ids) == len(set(ids))
    assert {p.kind for p in PLACES} <= set(KINDS)
    for name, value in data_paths(s):
        if name == "backup.data_dir":  # the folder that holds them all, not a place of its own
            continue
        if value is not None and not any(value.is_relative_to(x) for x in SHIPPED):
            assert owner(s, value) is not None, f"{name} keeps data in {value} and no row of medra.backup.PLACES names it"
    # The settings that are unset by default fall back to a place inside another; their rows say so.
    for name in ("memory_dir", "memory_digest.dir", "memory_proposals.file", "memory_search.dir", "router.file"):
        assert owner(s, BY(s, name)).id in {"memory", "digests", "proposals", "search", "router"}, name


def BY(s: Settings, name: str) -> Path:
    return {
        "memory_dir": backup_module.memory_dir(s),
        "memory_digest.dir": backup_module.BY_ID["digests"].path(s),
        "memory_proposals.file": backup_module.BY_ID["proposals"].path(s),
        "memory_search.dir": backup_module.BY_ID["search"].path(s),
        "router.file": backup_module.BY_ID["router"].path(s),
    }[name]


@pytest.mark.parametrize("kind", list(KINDS))
def test_one_rule_over_every_kind(kind):
    s = Settings()
    place = backup_module.Place("x", lambda s: Path("/x"), kind)
    for what in ("backup", "export", "forget"):
        assert does(s, place, what) is KINDS[kind][what]
    s.forget.backups = False
    assert does(s, place, "forget") is (KINDS[kind]["forget"] and kind != "copies")
    # What the person is, is in everything; the paired phones are never handed out; a cache is never copied.
    assert KINDS["person"] == {"backup": True, "export": True, "forget": True}
    assert not KINDS["secret"]["export"] and not KINDS["cache"]["backup"]


@pytest.mark.parametrize("place", [p.id for p in PLACES])
def test_each_place_is_in_the_copy_the_export_and_the_deletion_as_its_kind_says(tmp_path, place):
    s = data_settings(tmp_path)
    s.backup.on = True
    planted = plant(s)
    row = backup_module.BY_ID[place]
    root = s.backup.data_dir
    path = planted[place]

    made = Backups(s, lambda: datetime(2026, 10, 24, 4, 30, tzinfo=ZONE)).make()
    with tarfile.open(s.backup.dir / made["name"]) as archive:
        copied = set(archive.getnames())
    assert (path.relative_to(root).as_posix() in copied) is does(s, row, "backup"), place

    out = tmp_path / "export.zip"
    export(s, out)
    with zipfile.ZipFile(out) as archive:
        names = set(archive.namelist())
        manifest = json.loads(archive.read("medra-export.json"))
    exported = any(n.startswith(f"{place}/") for n in names)
    assert exported is does(s, row, "export"), place
    assert (place in manifest["places"]) is exported

    done = forget(s)
    assert (not path.exists()) is does(s, row, "forget"), place
    assert (place in done["forgotten"]) is does(s, row, "forget")
    # The push addresses are how the phone is reached: kept.
    assert (s.notify_dir / "push.json").exists()


def test_the_copy_leaves_out_what_rebuilds_and_what_is_excluded_and_keeps_a_file_no_row_names(tmp_path):
    s = data_settings(tmp_path)
    plant(s)
    (s.backup.data_dir / "medra.toml").write_text("[morning]\n")
    (s.backup.data_dir / "scratch").mkdir()
    (s.backup.data_dir / "scratch" / "a.txt").write_text("x")
    (s.notes_dir / ".compra.md-abc.tmp").write_text("half")
    s.backup.exclude = ["scratch"]
    made = Backups(s).make()
    with tarfile.open(s.backup.dir / made["name"]) as archive:
        names = archive.getnames()
    assert "medra.toml" in names
    assert not any(n.startswith(("scratch", "backups", ".before-restore")) or n.endswith(".tmp") for n in names), names
    assert not any("/search/" in n or n.startswith(("models/", "images/", "maker/", "app/")) for n in names), names


@pytest.mark.parametrize("kind", list(KINDS))
@pytest.mark.parametrize("what", ["backup", "export", "forget"])
def test_an_incognito_conversation_is_never_copied_or_handed_out_but_is_deleted(tmp_path, kind, what):
    s = data_settings(tmp_path)
    place = backup_module.Place("x", lambda s: s.conversations_dir, kind)
    secret = s.conversations_dir / "c-secret"
    secret.mkdir(parents=True)
    (secret / backup_module.MARK).touch()
    (s.conversations_dir / "c-open").mkdir()
    inside, deeper, elsewhere = secret / "log.jsonl", secret / "attachments" / "a.txt", s.conversations_dir / "c-open" / "log.jsonl"
    assert does(s, place, what, elsewhere) is does(s, place, what)
    assert does(s, place, what, inside) is does(s, place, what, deeper) is (does(s, place, what) and what == "forget")
    # A file no row names is copied unless it is in one.
    assert does(s, None, what, elsewhere) is (what == "backup")
    assert does(s, None, what, inside) is False


def test_an_incognito_conversation_on_disk_stays_out_of_the_copy_and_the_export_and_goes_with_the_deletion(tmp_path):
    s = data_settings(tmp_path)
    s.backup.on = True
    for name, secret in (("c-secret", True), ("c-open", False)):
        folder = s.conversations_dir / name
        folder.mkdir(parents=True)
        (folder / "log.jsonl").write_text("{}\n")
        if secret:
            (folder / backup_module.MARK).touch()
    made = Backups(s).make()
    with tarfile.open(s.backup.dir / made["name"]) as archive:
        copied = archive.getnames()
    assert "conversations/c-open/log.jsonl" in copied and not any("c-secret" in n for n in copied), copied
    out = tmp_path / "export.zip"
    export(s, out)
    with zipfile.ZipFile(out) as archive:
        names = archive.namelist()
    assert "conversations/c-open/log.jsonl" in names and not any("c-secret" in n for n in names), names
    forget(s)
    assert not (s.conversations_dir / "c-secret" / "log.jsonl").exists() and not (s.conversations_dir / "c-open" / "log.jsonl").exists()


def test_the_deletion_takes_half_written_files_and_connector_logs_are_a_cache(tmp_path):
    s = data_settings(tmp_path)
    s.backup.dir.mkdir(parents=True)
    cut = s.backup.dir / "medra-2026-10-24T043000.tar.gz.part"
    cut.write_text("half a copy")
    s.notes_dir.mkdir(parents=True, exist_ok=True)
    temporary = s.notes_dir / ".compra.md-abc.tmp"
    temporary.write_text("half a note")
    s.connectors_dir.mkdir(parents=True, exist_ok=True)
    log = s.connectors_dir / "github.log"
    log.write_text("the connector's own messages\n")
    (s.connectors_dir / "added.json").write_text("[]")
    assert owner(s, cut).id == "backups" and owner(s, log).id == "connector_logs" and owner(s, s.connectors_dir / "added.json").id == "connectors"
    made = Backups(s).make()
    with tarfile.open(s.backup.dir / made["name"]) as archive:
        copied = archive.getnames()
    assert "connectors/added.json" in copied and "connectors/github.log" not in copied
    out = tmp_path / "export.zip"
    export(s, out)
    with zipfile.ZipFile(out) as archive:
        assert "connectors/added.json" in archive.namelist() and not any(n.endswith(".log") for n in archive.namelist())
    forget(s)
    assert not cut.exists() and not temporary.exists() and not log.exists()
    assert (s.connectors_dir / "added.json").exists()


def test_a_file_written_over_while_it_is_copied_is_copied_whole(tmp_path):
    s = data_settings(tmp_path)
    note = s.notes_dir / "Compra.md"
    note.parent.mkdir(parents=True)
    note.write_text("pan\nleche\n")
    archive = tarfile.open(fileobj=io.BytesIO(), mode="w")
    source = note.open("rb")  # the copy opens it, then a write replaces it atomically
    from medra.atomic import write_atomic

    write_atomic(note, "otra cosa entera y más larga\n")
    real_open = Path.open
    try:
        Path.open = lambda self, *a, **k: source if self == note else real_open(self, *a, **k)  # type: ignore[method-assign]
        assert backup_module.add_file(archive, note, "notes/Compra.md")
    finally:
        Path.open = real_open  # type: ignore[method-assign]
    member = archive.getmember("notes/Compra.md")
    assert member.size == len("pan\nleche\n")


def test_only_the_newest_copies_are_kept(tmp_path):
    s = data_settings(tmp_path)
    plant(s)
    s.backup.keep = 2
    other = s.backup.dir / "not-ours.tar.gz"
    other.parent.mkdir(parents=True, exist_ok=True)
    other.write_text("x")
    for day in (21, 22, 23):
        Backups(s, lambda day=day: datetime(2026, 10, day, 4, 30, tzinfo=ZONE)).make()
    kept = [r["name"] for r in Backups(s).listing()]
    assert kept == ["medra-2026-10-23T043000.tar.gz", "medra-2026-10-22T043000.tar.gz"]
    assert other.exists(), "a file that is not one of the copies is never deleted"


def test_off_makes_no_copy(tmp_path):
    s = data_settings(tmp_path)
    plant(s)
    s.backup.on = False
    job = Backups(s, lambda: datetime(2026, 10, 24, 5, 0, tzinfo=ZONE))
    assert asyncio.run(job.tick()) is None
    assert [r["name"] for r in job.listing()] == ["medra-2000-01-01T000000.tar.gz"]
    s.backup.on = True
    made = asyncio.run(job.tick())
    assert made and [r["name"] for r in job.listing()] == [made["name"], "medra-2000-01-01T000000.tar.gz"]
    assert asyncio.run(job.tick()) is None, "one copy a night"


# --- restore ---------------------------------------------------------------------------------------------------------


def test_restore_puts_a_copy_back_and_keeps_what_was_there(tmp_path, monkeypatch, capsys):
    s = data_settings(tmp_path)
    planted = plant(s)
    copy = Backups(s).make()["name"]
    # Things change after the copy: a note is lost, another written, the profile changed.
    planted["notes"].unlink()
    (s.notes_dir / "Nueva.md").write_text("después\n")
    s.profile_file.write_text('{"changed": true}')

    monkeypatch.setattr(settings_module, "load_settings", lambda path=None: s)
    assert main(["restore", str(s.backup.dir / copy)]) == 0
    said = json.loads(capsys.readouterr().out)
    assert planted["notes"].read_text() == "what notes keeps\n"
    assert planted["profile"].read_text() == "what profile keeps\n"
    assert not (s.notes_dir / "Nueva.md").exists()
    aside = Path(said["aside"])
    assert (aside / "notes" / "Nueva.md").read_text() == "después\n" and aside.is_relative_to(s.backup.aside_dir)
    # The copies are still there, and nothing that is not copied came back from the copy.
    assert (s.backup.dir / copy).exists()
    assert not planted["search"].exists() and not planted["models"].exists()
    # The server starts on the restored folder.
    with TestClient(create_app(s, provider_of=lambda st, name: Model())) as client:
        assert client.get("/health").status_code == 200
        assert client.post("/chat", json={"message": "hola"}).status_code == 200


def test_restore_refuses_a_copy_that_is_not_there(tmp_path, monkeypatch, capsys):
    s = data_settings(tmp_path)
    with pytest.raises(BackupError):
        restore(tmp_path / "missing.tar.gz", s)
    monkeypatch.setattr(settings_module, "load_settings", lambda path=None: s)
    assert main(["restore", str(tmp_path / "missing.tar.gz")]) == 1


# --- the endpoints ---------------------------------------------------------------------------------------------------


def test_the_export_is_one_archive_with_everything_of_the_person(tmp_path):
    s = data_settings(tmp_path)
    plant(s)
    with TestClient(create_app(s, provider_of=lambda st, name: Model())) as client:
        answer = client.post("/export")
        assert answer.status_code == 200 and answer.headers["content-type"] == "application/zip"
        assert "attachment" in answer.headers["content-disposition"]
        with zipfile.ZipFile(io.BytesIO(answer.content)) as archive:
            names = archive.namelist()
    assert "notes/notes-planted.txt" in names and "profile/profile.json" in names and "medra-export.json" in names
    assert not any(n.startswith(("devices/", "pairing/", "search/", "backups/")) for n in names)


def test_the_confirmation_expires_and_works_once():
    s = Settings()
    now = [0.0]
    c = Confirmations(s, lambda: now[0])
    token = c.ask()
    assert c.take(token) and not c.take(token)
    token = c.ask()
    now[0] = s.forget.confirm_seconds + 1
    assert not c.take(token)
    assert not c.take("")


def test_forget_everything_asks_first_then_leaves_the_server_working_and_empty(tmp_path, monkeypatch):
    Network(monkeypatch)
    restarted = []
    monkeypatch.setattr(backup_module, "restart_server", lambda: restarted.append(True))
    s = in_root(settings_with(tmp_path, None), tmp_path, tmp_path)
    run_everything(tmp_path, s, Model())  # a real day: a chat, signals, a routine, the night's consolidation
    planted = plant(s)
    assert any(s.conversations_dir.iterdir())

    with TestClient(create_app(s, provider_of=lambda st, name: Model())) as client:
        epoch = client.get("/devices/me").json()["data_epoch"]
        assert epoch and client.get("/devices/me").json()["data_epoch"] == epoch, "the epoch stays until a deletion"
        asked = client.post("/forget-everything").json()
        assert {"notes", "learning", "conversations", "form", "profile", "digests", "backups"} <= set(asked["forgets"])
        assert {"devices", "settings", "connectors"} <= set(asked["keeps"])
        assert client.post("/forget-everything", json={"confirm": "wrong"}).status_code == 403
        assert planted["notes"].exists(), "nothing goes without the confirmation"
        token = client.post("/forget-everything", json={}).json()["confirm"]
        done = client.post("/forget-everything", json={"confirm": token})
        assert done.status_code == 200, done.text
        assert done.json()["restarting"] is True
        # On disk, before anything else: nothing of the person is left, what keeps the server going is.
        for place in PLACES:
            left = backup_module.forgettable(s, place)
            assert (left == []) if does(s, place, "forget") else planted[place.id].exists(), place.id
        time.sleep(0.8)
    assert restarted == [True]

    # Started again: it works, with nothing of the person in it.
    with TestClient(create_app(s, provider_of=lambda st, name: Model())) as client:
        assert client.get("/conversations").json()["conversations"] == []
        # The phones learn the data went: the epoch they kept is not the server's any more.
        assert client.get("/devices/me").json()["data_epoch"] not in ("", epoch)
        assert all(g["notes"] == [] for g in client.get("/memory").json()["groups"])
        assert client.post("/chat", json={"message": "hola"}).status_code == 200
    run_everything(tmp_path, s, Model())


def test_every_file_a_day_of_the_server_writes_has_its_row(tmp_path, monkeypatch):
    Network(monkeypatch)
    s = in_root(settings_with(tmp_path, None), tmp_path, tmp_path)
    s.backup.at, s.backup.catch_up_hours = "00:00", 24  # due at start whatever the hour, so the copy is among what it writes
    run_everything(tmp_path, s, Model())
    written = [p for p in tmp_path.rglob("*") if p.is_file()]
    assert len(written) > 10
    assert [str(p.relative_to(tmp_path)) for p in written if owner(s, p) is None] == []
    assert list(s.backup.dir.glob("medra-*.tar.gz"))
