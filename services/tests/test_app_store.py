"""An app's own data: the store, the one data API every reader and writer goes through, and moving old notes into
stores. Which agents reach an app, and Medra opened from inside one, are in test_app_reach.py."""

import json
from datetime import date

import pytest
from fastapi.testclient import TestClient

from medra.apps.book import AppBook, summary_of
from medra.apps.migrate import LEGACY_FIELDS, migrate_all, migrate_app, revert
from medra.apps.note import parse, render
from medra.apps.sectors import SECTOR_VIEWS
from medra.apps.template import AppError
from medra.apps.views import VIEWS as NOTE_VIEWS
from medra.server import create_app
from medra.settings import Settings
from medra.tools.app_data import app_data_tools
from tests.test_loop import Scripted

TODAY = date(2026, 10, 18)
VIEWS = {**NOTE_VIEWS, **SECTOR_VIEWS}

# One entry a person could log in each kind of app, as the phone or a model sends it.
SAMPLES = {
    "tracker": {"value": 2, "date": "2026-10-18"},
    "canvas": {"kind": "libro", "item": "Dune", "note": "leyendo", "date": "2026-10-18"},
    "counter": {"value": 1, "date": "2026-10-18"},
    "countdown": {"date": "2026-12-24"},
    "checklist": {"item": "Pan"},
    "hydration": {"value": 250},
    "meditation": {"minutes": 10, "date": "2026-10-18"},
    "mood": {"mood": 3, "activities": ["Work"], "note": "ok", "date": "2026-10-18"},
    "workout": {"exercise": "Squat", "weight": 60, "reps": 8, "date": "2026-10-18"},
}
# Kinds whose note keeps nothing, because their data is the server's own (the Despertador's plan, apps/alarm.py): every
# way in refuses to write, and says so.
REFUSES = {"alarm-clock": {"time": "07:00", "date": "2026-10-18"}}


def settings(tmp_path, **kw) -> Settings:
    return Settings(
        apps_dir=tmp_path / "apps",
        notes_dir=tmp_path / "notes",
        agents_dir=tmp_path / "agents",
        conversations_dir=tmp_path / "conversations",
        check_enabled=False,
        run_ping_seconds=0.2,
        **kw,
    )


def book(tmp_path, **kw) -> AppBook:
    return AppBook(settings(tmp_path, **kw), today=TODAY)


def note_templates(b: AppBook) -> list[str]:
    return sorted(t.id for t in b.templates.values() if t.kind == "note")


def test_every_kind_of_app_has_a_sample():
    assert set(note_templates(AppBook(Settings()))) == set(SAMPLES) | set(REFUSES)


def agent_made(b: AppBook, app_id: str) -> None:
    """What the app maker leaves: a screen of its own and a field its screen adds."""
    b.set_screen(app_id, "root = Reply([Text(\"Mine\")])")
    b.set_fields(app_id, [{"name": "place", "kind": "text"}])


# --- the one data API, for every kind of app -------------------------------------------------------------------


@pytest.mark.anyio
@pytest.mark.parametrize("made_by", ["template", "agent"])
async def test_every_way_in_reads_and_writes_the_same_records_for_every_kind_of_app(tmp_path, made_by):
    """The phone's log, the app's part through the bridge and an agent's app_data call all write the same store, and every way out (records, the screen's figures, the widget, the tool's answer) reads it."""
    s = settings(tmp_path)
    b = AppBook(s)
    with TestClient(create_app(s, provider_of=lambda *_: Scripted())) as client:
        for template in note_templates(b):
            app = b.create(template, {"what": f"{template} app"}, widget=True)["id"]
            if template in REFUSES:
                with pytest.raises(AppError):
                    b.append(app, REFUSES[template])
                said = client.post(f"/apps/{app}/tools/app_data", json={"args": {"action": "add", "values": REFUSES[template]}}).json()["result"]
                assert "alarm_clock_set" in said and "Nothing was changed" in said, said
                assert b.records(app) == [] and b.get(app)["widget_program"], template
                continue
            if made_by == "agent":
                agent_made(b, app)
            before = len(b.records(app))
            sample = SAMPLES[template] | ({"place": "Gym"} if made_by == "agent" else {})
            b.append(app, sample)  # the phone's own form (POST /apps/{id}/entries goes here)
            bridged = client.post(f"/apps/{app}/tools/app_data", json={"args": {"action": "add", "values": {**sample, "item": "Leche"} if template == "checklist" else sample}})
            assert bridged.status_code == 200, (template, bridged.text)
            general = app_data_tools(b)[0]
            told = json.loads(await general.run({"app": app, "action": "add", "values": {**sample, "item": "Huevos"} if template == "checklist" else sample}))
            rows = b.records(app)
            assert len(rows) == before + 3, template
            if made_by == "agent":
                assert all(r.get("place") == "Gym" for r in rows[before:]), template
            got = b.get(app)
            assert got["data"]["entries"] == rows[-len(got["data"]["entries"]) :]
            assert got["widget_program"] and got["data"]["summary"]
            assert json.loads(client.get(f"/apps/{app}").text)["data"]["summary"] == got["data"]["summary"]
            assert told["entries"][-1] == rows[-1], template
            fields = {f["name"]: f["kind"] for f in got["fields"]}
            for row in rows:
                assert set(row) <= set(fields), (template, row)


def test_a_value_that_is_not_its_fields_kind_is_refused_and_nothing_is_written(tmp_path):
    b = book(tmp_path)
    b.create("workout", {"what": "Gym"})
    with pytest.raises(AppError):
        b.append("gym", {"exercise": "Squat", "weight": "heavy", "reps": 8})
    assert b.records("gym") == []


def test_an_app_cannot_redeclare_a_field_of_its_template_and_a_live_app_has_none(tmp_path):
    b = book(tmp_path)
    b.create("tracker", {"what": "Peso"})
    with pytest.raises(AppError):
        b.set_fields("peso", [{"name": "value", "kind": "text"}])
    live = b.create("weather", {"place": "Vigo"})["id"]
    with pytest.raises(AppError):
        b.set_fields(live, [{"name": "x", "kind": "text"}])


# --- moving notes into stores ------------------------------------------------------------------------------------


def legacy(b: AppBook, template: str, entries: list[dict], name: str | None = None, header: str = "# X\n\nold words\n\n", extra: str = "") -> str:
    """An app as it was before the store: its file names a note, and its data is lines in that note."""
    made = b.create(template, {"what": name or f"{template} app"})
    app = b.instance(made["id"])
    t = b.template(template)
    b.store.discard(app.store, None)
    note = f"App - {app.name}"
    lines = "".join(render(e, t.entry, 200) + "\n" for e in entries)
    b.settings.notes_dir.mkdir(parents=True, exist_ok=True)
    (b.settings.notes_dir / f"{note}.md").write_text(header + lines + extra, encoding="utf-8")
    old = {k: v for k, v in json.loads(app.model_dump_json()).items() if k in LEGACY_FIELDS}
    b._file(app.id).write_text(json.dumps({**old, "note": note}, ensure_ascii=False, indent=2))
    return app.id


def summary_from_note(b: AppBook, app_id: str) -> dict:
    """What the app showed before the store, worked out the way it was: from the note's lines."""
    app = b.instance(app_id)
    t = b.template(app.template)
    text = (b.settings.notes_dir / f"{app.note}.md").read_text(encoding="utf-8")
    return summary_of(t.view, parse(text, t.entry, b.settings.app_max_entries)[0], app.params, b._context(app, t))


def entries_for(b: AppBook, template: str) -> list[dict]:
    """A few typed entries for a kind of app, made by its own view from the samples, as the old code wrote them."""
    t = b.template(template)
    probe = b.instance(b.create(template, {"what": f"probe {template}"})["id"])
    ctx = b._context(probe, t)
    made = VIEWS[t.view].seed(probe.params, ctx)
    for sample in (SAMPLES[template], SAMPLES[template] | ({"item": "Leche"} if template == "checklist" else {})):
        made += VIEWS[t.view].entries(sample, probe.params, made, ctx)
    b.delete(probe.id, keep_data=False)
    return made


@pytest.mark.parametrize("template", sorted(SAMPLES))
def test_moving_an_apps_note_keeps_every_figure_for_every_kind_of_app(tmp_path, template):
    b = book(tmp_path)
    app = legacy(b, template, entries_for(b, template))
    before = summary_from_note(b, app)
    note = b.settings.notes_dir / f"{b.instance(app).note}.md"
    original = note.read_bytes()
    moved = migrate_all(b)
    assert moved == [{"app": app, "store": b.instance(app).store}]
    assert b.get(app)["data"]["summary"] == before
    assert not note.exists()  # moved out of the notes...
    backup = tmp_path / "apps" / "migrated" / app
    assert (backup / "note.md").read_bytes() == original  # ...with a copy kept, byte for byte
    assert json.loads((backup / "app.json").read_text())["note"] == b.instance(app).note
    assert migrate_all(b) == []  # once


def test_a_note_edited_by_hand_moves_what_the_app_read_and_keeps_the_rest_in_the_copy(tmp_path):
    b = book(tmp_path)
    app = legacy(b, "tracker", [], "Peso")
    path = tmp_path / "notes" / "App - Peso.md"
    path.write_bytes(
        "# Peso, a mi manera\n\nHoy pesé mucho.\n"
        "* 2026-10-16:   70,5   \n"
        "- 2026-10-17: 71\n"
        "- 2026-13-45: 99\n"
        "- 2026-10-17: lots\n"
        "-2026-10-18:72\n"
        "- \n"
        "  - 2026-10-18: 72.25 kg?\n"
        "random line\n".encode()
        + b"- 2026-10-18: \xff\xfe broken bytes\n"
    )
    got = b.get(app)  # the first read moves it
    assert [e["value"] for e in got["data"]["entries"]] == [70.5, 71, 72]
    report = json.loads((tmp_path / "apps" / "migrated" / app / "migration.json").read_text())
    assert report["records"] == 3 and report["lines_not_read"] == 5
    assert (tmp_path / "apps" / "migrated" / app / "note.md").read_bytes().endswith(b"\xff\xfe broken bytes\n")


def test_a_move_that_fails_halfway_leaves_the_app_on_its_note_and_the_next_start_finishes_it(tmp_path, monkeypatch):
    b = book(tmp_path)
    app = legacy(b, "hydration", entries_for(b, "hydration"), "Agua")
    file = b._file(app)
    app_before = file.read_bytes()
    note = tmp_path / "notes" / "App - Agua.md"
    note_before = note.read_bytes()
    summary = summary_from_note(b, app)
    real_save = AppBook._save

    def broken(self, instance):
        if instance.store:
            raise OSError("disk full")
        real_save(self, instance)

    monkeypatch.setattr(AppBook, "_save", broken)
    assert migrate_all(b)[0]["error"].startswith("this app's data could not be moved")
    with pytest.raises(AppError) as error:
        b.get(app)
    assert error.value.status == 503
    assert file.read_bytes() == app_before and note.read_bytes() == note_before
    assert list((tmp_path / "apps" / "data").glob("*.json")) == []  # the half-made store is gone
    monkeypatch.setattr(AppBook, "_save", real_save)
    assert b.get(app)["data"]["summary"] == summary


def test_a_store_that_does_not_read_back_the_same_is_not_used(tmp_path, monkeypatch):
    b = book(tmp_path)
    app = legacy(b, "tracker", [{"date": TODAY, "value": 2.0}], "Peso")
    monkeypatch.setattr(type(b.store), "records", lambda self, key, fields, limit=None: [])
    with pytest.raises(AppError):
        migrate_app(b, b.instance(app))
    assert b.instance(app).store == "" and (tmp_path / "notes" / "App - Peso.md").is_file()


def test_a_start_that_stopped_before_the_note_left_takes_it_out_next_time(tmp_path):
    b = book(tmp_path, app_migrated_notes="keep")
    app = legacy(b, "counter", entries_for(b, "counter"), "Leer")
    migrate_all(b)
    note = tmp_path / "notes" / "App - Leer.md"
    assert note.is_file()  # keep leaves it
    moving = AppBook(settings(tmp_path), today=TODAY)
    migrate_all(moving)
    assert not note.exists() and moving.get(app)["data"]["summary"]["today"] >= 1
    # A note the person changed after the copy was made is theirs, and is never taken out.
    b2 = book(tmp_path / "two", app_migrated_notes="keep")
    other = legacy(b2, "counter", [], "Correr")
    migrate_all(b2)
    (tmp_path / "two" / "notes" / "App - Correr.md").write_text("mine now\n")
    migrate_all(AppBook(settings(tmp_path / "two"), today=TODAY))
    assert (tmp_path / "two" / "notes" / "App - Correr.md").read_text() == "mine now\n" and other


def test_a_symlinked_note_is_refused_and_the_app_is_left_as_it_was(tmp_path):
    b = book(tmp_path)
    app = legacy(b, "counter", [], "Run")
    target = tmp_path / "outside.md"
    target.write_text("- 2026-10-18: +1\n")
    path = tmp_path / "notes" / "App - Run.md"
    path.unlink()
    path.symlink_to(target)
    before = b._file(app).read_bytes()
    with pytest.raises(AppError):
        b.append(app, {})
    assert target.read_text() == "- 2026-10-18: +1\n" and b._file(app).read_bytes() == before


def test_moving_can_be_turned_off_and_then_says_so(tmp_path):
    b = book(tmp_path, app_migrate_notes=False)
    app = legacy(b, "counter", [], "Run")
    with pytest.raises(AppError) as error:
        b.get(app)
    assert error.value.status == 503 and "app_migrate_notes" in str(error.value)


def test_the_server_moves_every_app_when_it_starts(tmp_path):
    s = settings(tmp_path)
    b = AppBook(s, today=TODAY)
    apps = [legacy(b, t, entries_for(b, t)) for t in sorted(SAMPLES)]
    with TestClient(create_app(s, provider_of=lambda *_: Scripted())):
        pass
    assert all(AppBook(s).instance(a).store for a in apps) and list((tmp_path / "notes").glob("*.md")) == []


def test_revert_puts_every_record_back_into_a_note_an_older_server_reads(tmp_path):
    b = book(tmp_path)
    app = legacy(b, "hydration", entries_for(b, "hydration"), "Agua", header="# Agua\n\nMine.\n\n")
    migrate_all(b)
    b.append(app, {"value": 330})
    rows = b.records(app)
    assert revert(b) == [app]
    kept = json.loads(b._file(app).read_text())
    assert set(kept) <= LEGACY_FIELDS and kept["note"] == "App - Agua"
    text = (tmp_path / "notes" / "App - Agua.md").read_text()
    assert text.startswith("# Agua\n\nMine.\n\n")
    t = b.template("hydration")
    assert [{k: v.isoformat() if isinstance(v, date) else v for k, v in e.items()} for e in parse(text, t.entry, 1000)[0]] == rows
    # and the current server moves it again, with the record added after the first move
    assert len(AppBook(settings(tmp_path), today=TODAY).records(app)) == len(rows)


