"""The old notes apps kept their data in before each had its own store ("App - Agua"): deleted once, only where nothing
is lost (apps/migrate.clean_old_notes), and the notes the person changes from Memory (create, rename, delete)."""

import json

import pytest
from fastapi.testclient import TestClient

from medra.apps.book import AppBook
from medra.apps.migrate import clean_old_notes, migrate_all
from medra.server import create_app
from tests.test_app_store import SAMPLES, TODAY, entries_for, legacy, settings
from tests.test_loop import Scripted


def left_behind(tmp_path, template: str, **kw) -> tuple[AppBook, str, str]:
    """An app of [template] moved into its store with its old note left where it was (app_migrated_notes keep)."""
    b = AppBook(settings(tmp_path, app_migrated_notes="keep", **kw), today=TODAY)
    app = legacy(b, template, entries_for(b, template))
    migrate_all(b)
    note = b.instance(app).note
    assert (tmp_path / "notes" / f"{note}.md").is_file()
    return b, app, note


@pytest.mark.parametrize("template", sorted(SAMPLES))
def test_every_kind_of_app_loses_its_old_note_once_its_store_holds_every_entry(tmp_path, template):
    b, app, note = left_behind(tmp_path, template)
    path = tmp_path / "notes" / f"{note}.md"
    original = path.read_bytes()
    done = clean_old_notes(b)
    assert done == [{"note": note, "app": app, "deleted": True, "why": "its store holds every entry"}]
    assert not path.exists()
    assert (tmp_path / "apps" / "migrated" / app / "note-deleted.md").read_bytes() == original  # a copy, byte for byte
    assert b.get(app)["data"]["entries"] == AppBook(b.settings, today=TODAY).get(app)["data"]["entries"]  # the data is the store's
    assert clean_old_notes(b) == []  # once
    logged = json.loads((tmp_path / "apps" / "migrated" / "old-notes.json").read_text())
    assert logged["notes"] == done


def test_a_note_with_a_line_its_store_does_not_have_stays(tmp_path):
    b, app, note = left_behind(tmp_path, "tracker")
    path = tmp_path / "notes" / f"{note}.md"
    path.write_text(path.read_text(encoding="utf-8") + "- 2026-10-20: 99\n", encoding="utf-8")  # written after the move
    assert clean_old_notes(b) == [{"note": note, "app": app, "deleted": False, "why": "the note has lines its app's store does not"}]
    assert path.is_file()


def test_the_note_of_an_app_that_is_gone_is_deleted_and_a_note_no_app_kept_stays(tmp_path):
    b, app, note = left_behind(tmp_path, "counter")
    b.delete(app)  # notes stay when an app goes; this one is now the app's data with no app
    mine = tmp_path / "notes" / "App - ideas.md"
    mine.write_text("# Mis ideas\n\n- una app de recetas\n", encoding="utf-8")
    assert clean_old_notes(b) == [{"note": note, "app": app, "deleted": True, "why": "the app is gone"}]
    assert not (tmp_path / "notes" / f"{note}.md").exists() and mine.is_file()


def test_turned_off_nothing_is_deleted(tmp_path):
    b, app, note = left_behind(tmp_path, "tracker", app_old_notes_delete=False)
    assert clean_old_notes(b) == [] and (tmp_path / "notes" / f"{note}.md").is_file()


def test_the_server_cleans_once_when_it_starts(tmp_path):
    b, app, note = left_behind(tmp_path, "tracker")
    with TestClient(create_app(b.settings, provider_of=lambda *_: Scripted())):
        pass
    assert not (tmp_path / "notes" / f"{note}.md").exists()
    assert (tmp_path / "apps" / "migrated" / "old-notes.json").is_file()


# --- Memory: the person creates, renames and deletes notes -------------------------------------------------------


def test_memory_creates_renames_and_deletes_a_note(tmp_path):
    with TestClient(create_app(settings(tmp_path), provider_of=lambda *_: Scripted())) as c:
        made = c.post("/memory/notes", json={"name": "Recetas", "group": "other", "text": "Lentejas"})
        assert made.status_code == 200 and made.json()["name"] == "Recetas"
        c.post("/memory/notes/Recetas/lines", json={"op": "add", "text": "Croquetas"})
        renamed = c.post("/memory/notes/Recetas/rename", json={"name": "Recetas de casa"})
        assert renamed.status_code == 200 and renamed.json()["name"] == "Recetas de casa"
        note = c.get("/memory/notes/Recetas de casa").json()
        assert note["group"] == "other" and any("Croquetas" in line for line in note["lines"]) and any("Lentejas" in line for line in note["lines"])
        assert note["log"][0]["op"] == "rename" and note["log"][0]["was"] == "Recetas"
        assert c.get("/memory/notes/Recetas").status_code == 404
        # A name that is taken or not a name is refused, and nothing moves.
        c.post("/memory/notes", json={"name": "Otra"})
        assert c.post("/memory/notes/Otra/rename", json={"name": "Recetas de casa"}).status_code == 409
        assert c.post("/memory/notes/Otra/rename", json={"name": "../fuera"}).status_code == 400
        assert c.post("/memory/notes/Nada/rename", json={"name": "Algo"}).status_code == 404
        gone = c.delete("/memory/notes/Recetas de casa")
        assert gone.status_code == 200 and gone.json() == {"deleted": "Recetas de casa", "still_there": False}
        assert c.get("/memory/notes/Recetas de casa").status_code == 404
        assert "Recetas de casa" not in {n["name"] for g in c.get("/memory").json()["groups"] for n in g["notes"]}
        assert c.delete("/memory/notes/Recetas de casa").status_code == 404
        assert (tmp_path / "notes" / ".memory" / "deleted").is_dir()  # a copy of what was deleted


def test_an_apps_own_note_is_not_renamed_or_deleted_from_memory(tmp_path):
    s = settings(tmp_path, app_migrate_notes=False)
    b = AppBook(s, today=TODAY)
    app = legacy(b, "tracker", [], "Peso")
    note = b.instance(app).note
    with TestClient(create_app(s, provider_of=lambda *_: Scripted())) as c:
        assert c.post(f"/memory/notes/{note}/rename", json={"name": "Peso viejo"}).status_code == 409
        assert c.delete(f"/memory/notes/{note}").status_code == 409
    assert (tmp_path / "notes" / f"{note}.md").is_file()
