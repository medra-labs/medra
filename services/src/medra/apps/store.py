"""An app's own data: a small store of records, one JSON file per app, in the shape the app declares.

Each app has its fields (from its template's entry, plus any its own screen adds) and its records, oldest first. A
record is a set of typed values: a date, a number, a text, a check (true or false) or a time of day (`HH:MM`). The
file says which fields it holds, so it can be read without the app, and is written whole to a temporary file and
renamed, so a reader never sees half of it.

The store is the only place an app's data is kept. Every reader and writer (the phone's bridge, the app-data tool,
the in-app agent, widgets and summaries, the app maker) goes through `AppBook`, which goes through here.
"""

import json
import os
import tempfile
import threading
from datetime import date
from pathlib import Path
from typing import Any

from medra.apps.template import AppError, Piece, clean_text, date_of, number_of, time_of

VERSION = 1
# One lock per store file: the bridge and an agent may write to the same app at once, and a write reads the file first.
_LOCKS: dict[Path, threading.Lock] = {}
_GUARD = threading.Lock()


def lock_for(path: Path) -> threading.Lock:
    with _GUARD:
        return _LOCKS.setdefault(path.resolve(), threading.Lock())


def typed(values: dict[str, Any], fields: list[Piece], max_text: int) -> dict[str, Any]:
    """One record's values as the store keeps them, checked against the fields. A value that cannot be its field's kind
    raises AppError in words the model can correct its call from. A field left out is an empty text when it is optional."""
    out: dict[str, Any] = {}
    for f in fields:
        raw = values.get(f.name)
        if f.kind == "check":
            out[f.name] = raw.strip().lower() in ("x", "true", "yes", "1") if isinstance(raw, str) else bool(raw)
            continue
        blank = raw is None or (isinstance(raw, str) and not raw.strip())
        if blank:
            if f.optional:
                out[f.name] = ""
                continue
            raise AppError(f"the entry needs {f.name} ({f.kind})")
        if f.kind == "date":
            value: Any = date_of(raw)
        elif f.kind == "number":
            value = number_of(raw)
        elif f.kind == "time":
            value = time_of(raw)
        else:
            value = clean_text(raw, max_text) or None
        if value is None:
            raise AppError(f"{f.name} must be a {f.kind}, not {clean_text(raw, 40)!r}")
        out[f.name] = value
    return out


def plain(record: dict[str, Any]) -> dict[str, Any]:
    """A record as JSON keeps it: a date as ISO text."""
    return {k: v.isoformat() if isinstance(v, date) else v for k, v in record.items()}


def revived(record: dict[str, Any], fields: list[Piece]) -> dict[str, Any]:
    """A record as the views read it: a date field as a date. A value of a field the app no longer declares is kept as it is."""
    out = dict(record)
    for f in fields:
        if f.kind == "date" and isinstance(out.get(f.name), str):
            out[f.name] = date_of(out[f.name])
    return out


class AppStore:
    """The stores of the apps in [folder], one file per store key (an app's `store`)."""

    def __init__(self, folder: Path, max_bytes: int):
        self.folder = folder
        self.max_bytes = max_bytes

    def path(self, key: str) -> Path:
        name = Path(key).name
        if not name or name != key or key.startswith("."):
            raise AppError("that is not a valid store", 500)
        return self.folder / f"{name}.json"

    def exists(self, key: str) -> bool:
        return self.path(key).is_file()

    def _read(self, key: str) -> dict[str, Any]:
        file = self.path(key)
        try:
            found = json.loads(file.read_text(encoding="utf-8"))
        except FileNotFoundError:
            return {"version": VERSION, "fields": [], "records": []}
        except (OSError, ValueError) as error:
            raise AppError("the app's data could not be read; nothing was changed", 500) from error
        if not isinstance(found, dict) or not isinstance(found.get("records"), list):
            raise AppError("the app's data could not be read; nothing was changed", 500)
        return found

    def _write(self, key: str, data: dict[str, Any]) -> None:
        text = json.dumps(data, ensure_ascii=False, indent=1) + "\n"
        if len(text.encode()) > self.max_bytes:
            raise AppError("the app's data is full, so nothing was added", 409)
        write_atomic(self.path(key), text)

    def records(self, key: str, fields: list[Piece], limit: int | None = None) -> list[dict[str, Any]]:
        """The records, oldest first: the latest [limit] of them when given."""
        rows = [r for r in self._read(key)["records"] if isinstance(r, dict)]
        rows = rows[-limit:] if limit else rows
        return [revived(r, fields) for r in rows]

    def create(self, key: str, fields: list[Piece], records: list[dict[str, Any]], max_text: int) -> None:
        """A new store with these records, checked against the fields. An existing one is never overwritten."""
        made = [plain(typed(r, fields, max_text)) for r in records]
        with lock_for(self.path(key)):
            if self.exists(key):
                raise AppError("that store already exists", 409)
            self._write(key, {"version": VERSION, "fields": [f.model_dump() for f in fields], "records": made})

    def add(self, key: str, fields: list[Piece], records: list[dict[str, Any]], max_text: int) -> None:
        """Adds records, checked against the fields, at the end."""
        made = [plain(typed(r, fields, max_text)) for r in records]
        with lock_for(self.path(key)):
            data = self._read(key)
            data["fields"] = [f.model_dump() for f in fields]
            data["records"] = [*data["records"], *made]
            self._write(key, data)

    def remove_last(self, key: str) -> None:
        with lock_for(self.path(key)):
            data = self._read(key)
            if not data["records"]:
                raise AppError("there is nothing to undo", 409)
            data["records"] = data["records"][:-1]
            self._write(key, data)

    def discard(self, key: str, keep_in: Path | None) -> None:
        """Takes the store away: into [keep_in] when given, so data deleted by mistake can be brought back by hand."""
        file = self.path(key)
        if not file.is_file():
            return
        if keep_in is None:
            file.unlink()
            return
        keep_in.mkdir(parents=True, exist_ok=True)
        os.replace(file, keep_in / file.name)


def write_atomic(path: Path, text: str) -> None:
    """Written to a temporary file in the same folder, flushed to disk and renamed, so a reader never sees half of it."""
    path.parent.mkdir(parents=True, exist_ok=True)
    fd, name = tempfile.mkstemp(dir=path.parent, prefix=f".{path.name}-", suffix=".tmp")
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as out:
            out.write(text)
            out.flush()
            os.fsync(out.fileno())
        os.replace(name, path)
    except BaseException:
        Path(name).unlink(missing_ok=True)
        raise
