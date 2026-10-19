"""Moving an app's data from the Markdown note it used to keep into its own store, safely and reversibly.

For each app whose data is still in a note, in this order:

1. A copy of the app's file and of its note goes to `apps_dir/migrated/<id>/`, with what was found (`migration.json`).
2. The note's entries are read as the app always read them and written to a new store, which is read back and must
   hold the same records. Anything that fails here takes the new store away and leaves the app's file as it was:
   the app still points at its note, and the next start tries again.
3. The app's file names its store. From here on the app reads and writes the store.
4. Only then, with app_migrated_notes = move, the note leaves the notes folder, and only if the copy in step 1 is
   byte for byte the note. A start that stopped between 3 and 4 finishes 4.

`revert` undoes it for every app (or one): it writes each store's records back into a note in the old line format
and the app's file back in the shape the code before the store reads, so an older server opens the data as it is
now. `python -m medra.apps.migrate revert [app]` runs it.
"""

import json
import logging
import shutil
import sys
from datetime import datetime
from pathlib import Path
from typing import Any

from medra.apps.note import parse, render
from medra.apps.store import plain, typed, write_atomic
from medra.apps.template import AppError

log = logging.getLogger("medra")

# The most a note's text is cut to on the way into a store: nothing the person wrote is cut.
NO_LIMIT = 1_000_000
# The fields an app's file had before the store: an older server refuses a file with any other.
LEGACY_FIELDS = {"id", "template", "name", "icon", "params", "widget", "lang", "state", "created", "note", "screen", "widget_screen", "tools", "grants"}


def backup_dir(book: Any, app_id: str) -> Path:
    return book.settings.apps_dir / "migrated" / Path(app_id).name


def migrate_app(book: Any, app: Any) -> Any:
    """Moves one app's note into a store and gives the app as it now is. Raises AppError (503) with the app untouched
    when it cannot, so a read says so instead of showing an empty app."""
    template = book.template(app.template)
    if template.kind != "note" or app.store:
        return app
    if not book.settings.app_migrate_notes:
        raise AppError("this app's data is still in its note and moving it is turned off (app_migrate_notes)", 503)
    file = book._file(app.id)
    original = file.read_bytes()
    note = book.note_path(app.note) if app.note else None
    note_bytes = note.read_bytes() if note is not None and note.is_file() else None
    text = (note_bytes or b"").decode("utf-8", errors="replace")
    entries, skipped = parse(text, template.entry, NO_LIMIT)
    fields = book.fields_of(app, template)
    backup = backup_dir(book, app.id)
    backup.mkdir(parents=True, exist_ok=True)
    write_atomic(backup / "app.json", original.decode("utf-8"))
    if note_bytes is not None:
        (backup / "note.md").write_bytes(note_bytes)
    key = book.new_store_key(app.id)
    try:
        book.store.create(key, fields, entries, NO_LIMIT)
        stored = [plain(r) for r in book.store.records(key, fields)]
        if stored != [plain(typed(e, fields, NO_LIMIT)) for e in entries]:
            raise AppError("the store did not read back the same records", 500)
        moved = app.model_copy(update={"store": key})
        book._save(moved)
    except Exception as error:
        book.store.discard(key, None)
        write_atomic(file, original.decode("utf-8"))
        log.exception("moving the app %s into its store failed; it still reads its note", app.id)
        raise AppError("this app's data could not be moved into its store; its note is untouched", 503) from error
    write_atomic(backup / "migration.json", json.dumps({"note": app.note, "store": key, "records": len(entries), "lines_not_read": skipped, "at": datetime.now().astimezone().isoformat(timespec="seconds")}, ensure_ascii=False, indent=2) + "\n")
    _move_note(book, moved)
    log.info("moved the app %s from its note into its store (%d records, %d lines not read)", app.id, len(entries), skipped)
    return moved


def _move_note(book: Any, app: Any) -> None:
    """Takes a moved app's old note out of the notes, when app_migrated_notes says so and its copy is the note exactly."""
    if book.settings.app_migrated_notes != "move" or not app.note or not app.store:
        return
    note = book.note_path(app.note)
    copy = backup_dir(book, app.id) / "note.md"
    if note.is_file() and copy.is_file() and note.read_bytes() == copy.read_bytes():
        note.unlink()


def migrate_all(book: Any) -> list[dict[str, Any]]:
    """Moves every app that still keeps its data in a note, and finishes any move that stopped halfway. One app that
    fails does not stop the others; it is logged and stays on its note."""
    done = []
    for app in book._all():
        template = book.templates.get(app.template)
        if template is None or template.kind != "note":
            continue
        if app.store:
            _move_note(book, app)
            continue
        try:
            moved = migrate_app(book, app)
            done.append({"app": app.id, "store": moved.store})
        except AppError as error:
            done.append({"app": app.id, "error": str(error)})
    return done


def revert(book: Any, app_id: str | None = None) -> list[str]:
    """Puts apps back on notes: each store's records become lines in the app's note (in the template's line format,
    under the old note's header when there is a copy of it) and the app's file loses what an older server does not
    read. The store stays where it is. Gives the ids put back."""
    out = []
    for app in book._all():
        if (app_id and app.id != app_id) or not app.store:
            continue
        template = book.templates.get(app.template)
        if template is None or template.entry is None:
            continue
        records = book.store.records(app.store, book.fields_of(app, template))
        copy = backup_dir(book, app.id) / "note.md"
        header = _header(copy.read_text(encoding="utf-8")) if copy.is_file() else f"# {app.name}\n\n{template.words(app.lang).get('note_intro', '')}\n\n"
        name = app.note or f"App - {app.name}"
        lines = "".join(render(r, template.entry, NO_LIMIT) + "\n" for r in records)
        note = book.note_path(name)
        if note.is_file() and note.read_text(encoding="utf-8") != header + lines:
            shutil.copyfile(note, backup_dir(book, app.id) / "note-before-revert.md")
        write_atomic(note, header + lines)
        legacy = {k: v for k, v in json.loads(app.model_dump_json()).items() if k in LEGACY_FIELDS}
        write_atomic(book._file(app.id), json.dumps({**legacy, "note": name}, ensure_ascii=False, indent=2) + "\n")
        out.append(app.id)
    return out


def _header(text: str) -> str:
    """The lines of a note before its first entry: its title and the line that says what it is."""
    kept = []
    for line in text.splitlines(keepends=True):
        if line.lstrip().startswith(("-", "*", "+")):
            break
        kept.append(line)
    return "".join(kept)


def main(argv: list[str]) -> int:
    from medra.apps.book import AppBook
    from medra.settings import load_settings

    book = AppBook(load_settings())
    if argv[:1] == ["revert"]:
        print("\n".join(revert(book, argv[1] if len(argv) > 1 else None)) or "nothing to put back")
        return 0
    if argv[:1] == ["run"]:
        print(json.dumps(migrate_all(book), indent=2))
        return 0
    print("usage: python -m medra.apps.migrate run | revert [app]")
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
