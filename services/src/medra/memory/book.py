"""What Medra knows about the person: the Markdown notes, with what Medra keeps about each one beside it.

The notes stay plain `.md` files in `notes_dir`, and they are the source (docs/DECISIONS.md, "Memory starts as plain
Markdown only"). Beside each one, in `memory_dir`, a small JSON file keeps what a note cannot say about itself: its group
(about you, preferences, people, routines...), which agents read it and when, and a log of each change to a line (who,
when, which line, what it said before). Deleting that folder loses the groups and the log, never a note.

The person's edit wins. A line the person changed or deleted is remembered, and an agent that writes it again later is
not obeyed: the line is left out and the agent is told the person's version stands. A change made to the file elsewhere
(by hand on the server, or by a sync) is noticed by its hash and logged as made outside Medra.

Each line also says where it came from and since when it holds (`memory_provenance`): the meta's `lines`, keyed by the
line's `plain`, keeps `{source: {kind, id, agent}, valid_from, valid_until}`, and `record` is the one place that writes it
for every writer. A line that no longer holds is invalidated rather than deleted (`memory_invalidate`): it leaves the
`.md`, so agents read only what holds now, and goes to the meta's `history` with when it stopped holding and why. The
log keeps its ops (`add`, `edit`, `delete`, `made`): an invalidation is a `delete` marked `invalidated`, and a line
brought back from the history is an `add` marked `restored`.
"""

import hashlib
import json
import re
import shutil
from collections.abc import Callable, Iterable
from dataclasses import dataclass
from datetime import datetime
from pathlib import Path
from typing import Any

# A note's name: letters, digits, spaces, dots, dashes and underscores. No separators, no leading dot.
NAME = re.compile(r"^\w[\w .-]{0,99}$")

PERSON = "person"
AGENT = "agent"
OUTSIDE = "outside"
CONVERSATION = "conversation"
SIGNAL = "signal"
PROPOSAL = "proposal"

# Where a line can come from: the person, an agent outside any conversation, an agent in a conversation (its id), a
# signal a learner read, a proposal the person accepted, or a change made to the file outside Medra.
SOURCES = (PERSON, AGENT, CONVERSATION, SIGNAL, PROPOSAL, OUTSIDE)

# The meta of a note whose lines carry their origin and validity. An older one is brought up to it once, in `_current`.
VERSION = 2
# Where the one-off pass at start (`upgrade`) keeps a copy of the memory folder as it was before version 2.
BACKUP = "before-v2"

# The groups a note can be in when nothing else is set. The titles and the order are settings (`memory_groups`).
DEFAULT_GROUPS = ("about", "preferences", "people", "routines", "other")


class NoteError(Exception):
    def __init__(self, message: str, status: int = 400, note: dict[str, Any] | None = None):
        super().__init__(message)
        self.status = status
        # The note as it is now, for a conflict: the phone shows it instead of what it had.
        self.note = note


@dataclass(frozen=True)
class Written:
    """What an agent's write did: the lines it added (with where they landed) and the lines it left out because the person
    had changed or deleted them."""

    added: list[tuple[int, str]]
    kept_out: list[tuple[str, str | None]]  # (the line the agent wrote, what the person has there now, if anything)
    made: bool


def source_of(kind: str, id: str | None = None, agent: str | None = None) -> dict[str, Any]:
    """A line's origin: one of SOURCES, the conversation, signal or proposal it came from, and the agent that wrote it."""
    if kind not in SOURCES:
        raise ValueError(f"a line's source is one of: {', '.join(SOURCES)}")
    return {"kind": kind, "id": id, "agent": agent}


def mtime_iso(path: Path | None) -> str:
    """When the file last changed, or now when there is no file."""
    if path is None or not path.is_file():
        return now_iso()
    return datetime.fromtimestamp(path.stat().st_mtime).astimezone().isoformat(timespec="seconds")


def now_iso() -> str:
    return datetime.now().astimezone().isoformat(timespec="seconds")


def plain(line: str) -> str:
    """A line as it is compared for "the same thing": no list mark, no case, no extra spaces or closing stop."""
    text = re.sub(r"^\s*(?:[-*+]|\d+[.)])\s+", "", line).strip().lower()
    return re.sub(r"\s+", " ", text).rstrip(" .;,")


def lines_of(text: str) -> list[str]:
    return text.splitlines()


def text_of(lines: list[str]) -> str:
    return "\n".join(lines) + "\n" if lines else ""


def digest(text: str) -> str:
    return hashlib.sha256(text.encode()).hexdigest()


class MemoryBook:
    def __init__(
        self,
        notes_dir: Path,
        meta_dir: Path | None = None,
        max_bytes: int = 200_000,
        groups: Iterable[str] = DEFAULT_GROUPS,
        default_group: str = "other",
        log_max: int = 500,
        hidden: Callable[[], set[str]] | None = None,
        provenance: bool = True,
        invalidate: bool = True,
        history_max: int = 500,
    ):
        self.notes_dir = notes_dir
        self.meta_dir = meta_dir or notes_dir / ".memory"
        self.max_bytes = max_bytes
        self.groups = list(groups)
        self.default_group = default_group if default_group in self.groups else (self.groups[-1] if self.groups else "other")
        self.log_max = log_max
        # Notes that are not memory (an app's data): left out of the listing, still readable by name.
        self.hidden = hidden or (lambda: set())
        # Each line keeps where it came from and since when it holds (`memory_provenance`).
        self.provenance = provenance
        # A line the person deletes is invalidated and kept in the note's history (`memory_invalidate`).
        self.invalidate = invalidate
        self.history_max = history_max

    @classmethod
    def of(cls, settings: Any, hidden: Callable[[], set[str]] | None = None) -> "MemoryBook":
        return cls(
            settings.notes_dir,
            settings.memory_dir,
            settings.max_note_bytes,
            [g.id for g in settings.memory_groups],
            settings.memory_default_group,
            settings.memory_log_max,
            hidden,
            settings.memory_provenance,
            settings.memory_invalidate,
            settings.memory_history_max,
        )

    # --- files ----------------------------------------------------------------------------------------------

    def inside(self, path: Path) -> bool:
        """A regular file that really lives in the folder: a symlink out of it is not a note."""
        return not path.is_symlink() and path.resolve().parent == self.notes_dir.resolve()

    def names(self) -> list[str]:
        if not self.notes_dir.exists():
            return []
        return [f.stem for f in sorted(self.notes_dir.glob("*.md")) if self.inside(f) and f.is_file()]

    def path(self, name: Any) -> Path | None:
        text = str(name).strip()
        if not NAME.match(text) or ".." in text:
            return None
        path = self.notes_dir / f"{text}.md"
        return path if self.inside(path) else None

    def exists(self, name: str) -> bool:
        path = self.path(name)
        return bool(path and path.is_file())

    def read(self, name: str) -> str:
        """At most max_bytes of a note, and bytes that are not UTF-8 become a replacement mark rather than an error."""
        path = self.path(name)
        if not path or not path.is_file():
            return ""
        with path.open("rb") as handle:
            return handle.read(self.max_bytes).decode("utf-8", errors="replace")

    def _write(self, name: str, text: str) -> None:
        path = self.path(name)
        if path is None:
            raise NoteError("that is not a valid note name: use letters, digits, spaces, dots, dashes or underscores")
        if len(text.encode()) > self.max_bytes:
            raise NoteError("the note would pass the size limit", 409)
        self.notes_dir.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")

    def _meta_file(self, name: str) -> Path:
        return self.meta_dir / f"{name}.json"

    def meta(self, name: str) -> dict[str, Any]:
        try:
            data = json.loads(self._meta_file(name).read_text(encoding="utf-8"))
            return data if isinstance(data, dict) else {}
        except (OSError, ValueError):
            return {}

    def _save_meta(self, name: str, meta: dict[str, Any]) -> None:
        meta["log"] = meta.get("log", [])[-self.log_max :]
        meta["removed"] = meta.get("removed", [])[-self.log_max :]
        if "history" in meta:
            meta["history"] = meta["history"][-self.history_max :]
        if self.provenance:
            # Every write goes through `_current` first, which brings an older meta up to version 2.
            meta.setdefault("lines", {})
            meta["version"] = VERSION
        self.meta_dir.mkdir(parents=True, exist_ok=True)
        file = self._meta_file(name)
        temp = file.with_suffix(".tmp")
        temp.write_text(json.dumps(meta, ensure_ascii=False, indent=1), encoding="utf-8")
        temp.replace(file)

    def _current(self, name: str) -> dict[str, Any]:
        """The note's meta, with a change made to the file outside Medra logged once, and an older meta brought up to
        version 2: each line's origin and validity (`_migrate`)."""
        meta = self.meta(name)
        text = self.read(name)
        path = self.path(name)
        changed = False
        known = meta.get("hash")
        if known and known != digest(text):
            at = mtime_iso(path)
            meta.setdefault("log", []).append({"at": at, "by": OUTSIDE, "op": "edit", "line": None, "text": None, "was": None})
            meta["hash"] = digest(text)
            if self.provenance and meta.get("version") == VERSION:
                self._settle_outside(meta, text, at)
            changed = True
        if self.provenance and meta.get("version") != VERSION and path is not None and path.is_file():
            self._migrate(meta, text, mtime_iso(path))
            meta["hash"] = digest(text)
            changed = True
        if changed:
            self._save_meta(name, meta)
        return meta

    # --- where each line came from, and until when it held ---------------------------------------------------

    def record(self, meta: dict[str, Any], kind: str, line: str, id: str | None = None, agent: str | None = None, at: str | None = None) -> None:
        """The one place a line's origin is written, for every writer (the person, an agent, a routine, a learner, a
        proposal, an edit outside Medra): [kind] is one of SOURCES, [id] the conversation, signal or proposal it came
        from, [agent] who wrote it. Two lines with the same `plain` share one record, and the first origin stays."""
        source = source_of(kind, id, agent)
        key = plain(line)
        if not self.provenance or not key:
            return
        records = meta.setdefault("lines", {})
        if key not in records:
            records[key] = {"source": source, "valid_from": at or now_iso(), "valid_until": None}

    def _retire(self, meta: dict[str, Any], line: str, reason: str | None, by: dict[str, Any], still: bool = False, keep: bool | None = None) -> None:
        """[line] left the note. Its record goes, unless another line with the same `plain` is [still] there, and with
        [keep] (by default `memory_invalidate`) it goes to the history with when it stopped holding, why and who said so."""
        key = plain(line)
        if not key:
            return
        records = meta.get("lines") or {}
        record = records.get(key) if still else records.pop(key, None)
        if not (self.invalidate if keep is None else keep):
            return
        record = record if isinstance(record, dict) else {}
        meta.setdefault("history", []).append(
            {"line": line, "plain": key, "source": record.get("source"), "valid_from": record.get("valid_from"), "valid_until": now_iso(), "reason": reason, "by": by}
        )

    def _migrate(self, meta: dict[str, Any], text: str, at: str) -> None:
        """An older note's lines take their origin from the latest change in the log that wrote them, else from outside
        Medra at the file's time."""
        latest: dict[str, dict[str, Any]] = {}
        for entry in meta.get("log") or []:
            if isinstance(entry, dict) and entry.get("op") in ("add", "edit", "made") and entry.get("text"):
                latest[plain(str(entry["text"]))] = entry
        meta["lines"] = {}
        for line in lines_of(text):
            entry = latest.get(plain(line))
            if entry is None:
                self.record(meta, OUTSIDE, line, at=at)
            elif entry.get("by") == PERSON:
                self.record(meta, PERSON, line, at=entry.get("at"))
            elif entry.get("by") == AGENT:
                self.record(meta, AGENT, line, agent=entry.get("agent"), at=entry.get("at"))
            else:
                self.record(meta, OUTSIDE, line, at=entry.get("at"))
        meta.setdefault("history", [])
        meta["version"] = VERSION

    def _settle_outside(self, meta: dict[str, Any], text: str, at: str) -> None:
        """The file was changed outside Medra: a line that came is from outside, a line that went no longer holds."""
        lines = lines_of(text)
        keys = {plain(line) for line in lines}
        for key in [k for k in (meta.get("lines") or {}) if k not in keys]:
            self._retire(meta, key, OUTSIDE, source_of(OUTSIDE))
        for line in lines:
            self.record(meta, OUTSIDE, line, at=at)

    def origin(self, meta: dict[str, Any], line: str) -> dict[str, Any] | None:
        """Where [line] came from and since when it holds, or None when that is not kept."""
        record = (meta.get("lines") or {}).get(plain(line))
        return dict(record) if isinstance(record, dict) else None

    def history(self, name: str) -> list[dict[str, Any]]:
        """The lines of [name] that no longer hold, newest first."""
        if not self.exists(name):
            return []
        return list(reversed([h for h in self._current(name).get("history") or [] if isinstance(h, dict)]))

    def upgrade(self) -> list[str]:
        """The one-off pass at start: when a note's meta is older than version 2, the memory folder is copied to
        `before-v2/` first, then every note is brought up to it. Returns the notes whose text changed on the way, which
        must be none: only the meta changes."""
        if not self.provenance:
            return []
        names = [n for n in self.names() if self.meta(n).get("version") != VERSION]
        if not names:
            return []
        backup = self.meta_dir / BACKUP
        if self.meta_dir.is_dir() and not backup.exists():
            shutil.copytree(self.meta_dir, backup, ignore=shutil.ignore_patterns(BACKUP))
        before = {n: digest(self.read(n)) for n in names}
        for name in names:
            self._current(name)
        return [n for n in names if digest(self.read(n)) != before[n]]

    def _log(self, meta: dict[str, Any], by: str, op: str, line: int | None, text: str | None, was: str | None = None, agent: str | None = None, **marks: Any) -> None:
        entry: dict[str, Any] = {"at": now_iso(), "by": by, "op": op, "line": line, "text": text, "was": was, **marks}
        if agent:
            entry["agent"] = agent
        meta.setdefault("log", []).append(entry)

    # --- what an agent does -------------------------------------------------------------------------------

    def was_read(self, name: str, agent: str | None) -> None:
        """An agent read the note: kept so the person sees who uses it."""
        if not agent or not self.exists(name):
            return
        meta = self._current(name)
        meta.setdefault("readers", {})[agent] = now_iso()
        self._save_meta(name, meta)

    def agent_adds(self, name: str, text: str, agent: str | None, group: str | None = None, conversation: str | None = None) -> Written:
        """An agent adds [text] at the end of the note, creating it. A line the person changed or deleted is left out.
        Each line comes from [conversation] when the agent wrote it in one, else from the agent alone."""
        path = self.path(name)
        if path is None:
            raise NoteError("that is not a valid note name: use letters, digits, spaces, dots, dashes or underscores")
        meta = self._current(name)
        removed = {r["plain"]: r.get("now") for r in meta.get("removed", []) if isinstance(r, dict)}
        existing = self.read(name)
        lines = lines_of(existing)
        made = not path.is_file()
        added: list[tuple[int, str]] = []
        kept_out: list[tuple[str, str | None]] = []
        for line in str(text).rstrip().splitlines():
            key = plain(line)
            if key and key in removed:
                kept_out.append((line.strip(), removed[key]))
                continue
            lines.append(line.rstrip())
            if line.strip():
                added.append((len(lines) - 1, line.strip()))
        if not added:
            return Written([], kept_out, False)
        self._write(name, text_of(lines))
        if made or (group and group in self.groups):
            meta["group"] = group if group in self.groups else meta.get("group")
        for at, line in added:
            self._log(meta, AGENT, "add", at, line, agent=agent)
            self.record(meta, CONVERSATION if conversation else AGENT, line, conversation, agent)
        if agent:
            meta.setdefault("writers", {})[agent] = now_iso()
        meta["hash"] = digest(self.read(name))
        self._save_meta(name, meta)
        return Written(added, kept_out, made)

    def agent_sets(self, name: str, lines: list[str], agent: str, group: str | None = None, kind: str = SIGNAL, ids: list[str] | None = None) -> None:
        """A note that something on the server keeps as a whole (the facts learned, learning/facts.py): its lines become
        [lines], and each line that went or came is logged as [agent]'s. The person's own changes to it are read first
        with `person_removed`, so nothing they did is lost.

        Each line comes from [kind] (a signal a learner read) with its id in [ids], beside [lines]. A line whose words
        changed but whose id stays (a fact seen once more) keeps its record; a line whose id went no longer holds."""
        path = self.path(name)
        if path is None:
            raise NoteError("that is not a valid note name: use letters, digits, spaces, dots, dashes or underscores")
        meta = self._current(name)
        made = not path.is_file()
        old = lines_of(self.read(name))
        if not made and old == lines:
            return
        self._write(name, text_of(lines))
        if made:
            meta["group"] = group if group in self.groups else self.default_group
        named = list(ids or [])
        named += [None] * (len(lines) - len(named))
        records = meta.get("lines") or {}
        by_id = {r["source"].get("id"): key for key, r in records.items() if isinstance(r, dict) and isinstance(r.get("source"), dict) and r["source"].get("id") and r["source"].get("kind") == kind and r["source"].get("agent") == agent}
        new_keys = {plain(line) for line in lines}
        carried: set[str] = set()
        for line, fact in zip(lines, named):
            key, was = plain(line), by_id.get(fact)
            if fact and was and key and key not in records and was not in new_keys:
                records[key] = records.pop(was)
                carried.add(was)
        kept = set(lines)
        for at, line in enumerate(old):
            if line.strip() and line not in kept:
                self._log(meta, AGENT, "delete", at, None, line, agent=agent)
                if plain(line) not in carried:
                    self._retire(meta, line, "dropped", source_of(kind, None, agent), still=plain(line) in new_keys)
        before = set(old)
        for at, (line, fact) in enumerate(zip(lines, named)):
            if line.strip() and line not in before:
                self._log(meta, AGENT, "add", at, line, agent=agent)
                self.record(meta, kind, line, fact, agent)
        meta.setdefault("writers", {})[agent] = now_iso()
        meta["hash"] = digest(self.read(name))
        self._save_meta(name, meta)

    def agent_invalidates(self, name: str, line: str, agent: str | None, conversation: str | None = None, reason: str | None = None) -> tuple[int, str]:
        """An agent says [line] no longer holds: the first line of the note that is the same thing (`plain`) leaves it and
        goes to the history, with [reason] and where the agent said so. Returns where the line was and the line as it was."""
        if not self.exists(name):
            raise NoteError("there is no note by that name", 404)
        meta = self._current(name)
        lines = lines_of(self.read(name))
        key = plain(line)
        at = next((i for i, kept in enumerate(lines) if key and plain(kept) == key), None)
        if at is None:
            raise NoteError("that line is not in the note", 404)
        old = lines.pop(at)
        self._write(name, text_of(lines))
        self._log(meta, AGENT, "delete", at, None, old, agent=agent, invalidated=True)
        by = source_of(CONVERSATION if conversation else AGENT, conversation, agent)
        self._retire(meta, old, reason, by, still=any(plain(kept) == key for kept in lines), keep=True)
        if agent:
            meta.setdefault("writers", {})[agent] = now_iso()
        meta["hash"] = digest(self.read(name))
        self._save_meta(name, meta)
        return at, old

    def proposal_applies(self, name: str, op: str, line: str | None, new: str | None, proposal: str, group: str | None = None) -> str | None:
        """The person accepted the proposal [proposal]: [op] is `add` ([new] at the end of the note, made when it is not
        there), `update` (the first line that is the same thing as [line] becomes [new]) or `invalidate` ([line] leaves the
        note for its history). It is the person's decision, so it is logged as theirs and an agent that writes the old line
        again is not obeyed; each new line comes from the proposal. Returns the line as it is in the note now (None after an
        invalidation)."""
        path = self.path(name)
        if path is None:
            raise NoteError("that is not a valid note name: use letters, digits, spaces, dots, dashes or underscores")
        if op != "add" and not self.exists(name):
            raise NoteError("there is no note by that name", 404)
        meta = self._current(name)
        made = not path.is_file()
        lines = lines_of(self.read(name))
        clean = None if new is None else " ".join(str(new).splitlines()).strip()
        by = source_of(PROPOSAL, proposal)
        if op in ("add", "update") and not clean:
            raise NoteError("a line needs some text")
        if op == "add":
            last = next((kept for kept in reversed(lines) if kept.strip() and not kept.lstrip().startswith("#")), None)
            if last is not None and clean is not None:
                clean = keep_mark(last, clean)  # a list goes on as a list
            lines.append(clean)
            meta["removed"] = [r for r in meta.get("removed", []) if r.get("plain") != plain(clean)]
            self._log(meta, PERSON, "add", len(lines) - 1, clean, proposal=proposal)
            self.record(meta, PROPOSAL, clean, proposal)
            if made:
                meta["group"] = group if group in self.groups else self.default_group
        elif op in ("update", "invalidate"):
            key = plain(line or "")
            at = next((i for i, kept in enumerate(lines) if key and plain(kept) == key), None)
            if at is None:
                raise NoteError("that line is not in the note any more", 409)
            old = lines[at]
            if op == "update":
                lines[at] = keep_mark(old, clean)
                self._remember_removed(meta, old, lines[at])
                self._log(meta, PERSON, "edit", at, lines[at], old, proposal=proposal)
                self._retire(meta, old, "updated", by, still=any(plain(kept) == key for i, kept in enumerate(lines) if i != at))
                self.record(meta, PROPOSAL, lines[at], proposal)
            else:
                lines.pop(at)
                self._remember_removed(meta, old, None)
                self._log(meta, PERSON, "delete", at, None, old, invalidated=True, proposal=proposal)
                self._retire(meta, old, "invalidated", by, still=any(plain(kept) == key for kept in lines), keep=True)
        else:
            raise NoteError("the change is add, update or invalidate")
        self._write(name, text_of(lines))
        meta["hash"] = digest(self.read(name))
        self._save_meta(name, meta)
        if op == "invalidate":
            return None
        return lines[-1] if op == "add" else lines[at]

    def person_removed(self, name: str) -> list[dict[str, Any]]:
        """The lines of [name] the person changed (`now` is their line) or deleted (`now` is None), as `plain`, `was`, `now`."""
        if not self.exists(name):
            return []
        return [dict(r) for r in self._current(name).get("removed", []) if isinstance(r, dict)]

    def settle_removed(self, name: str, keys: set[str]) -> None:
        """The person's changes under [keys] (their `plain`) were taken in by whatever keeps the note: they are not kept as
        lines an agent may not write again."""
        if not keys or not self.exists(name):
            return
        meta = self._current(name)
        meta["removed"] = [r for r in meta.get("removed", []) if r.get("plain") not in keys]
        self._save_meta(name, meta)

    # --- what the person does -----------------------------------------------------------------------------

    def person_changes(self, name: str, op: str, at: int | None = None, text: str | None = None, was: str | None = None, reason: str | None = None) -> None:
        """The person edits, deletes, invalidates, adds or restores one line. [was] is the line as the phone showed it:
        when the line at [at] is no longer that, nothing changes and the conflict says so (409), with the note as it is
        now. With `memory_invalidate` on, a delete is an invalidation: the line leaves the note and stays in its history
        ([reason] says why). `restore` brings the line [text] back from the history, at [at] or at the end."""
        if not self.exists(name):
            raise NoteError("there is no note by that name", 404)
        meta = self._current(name)
        lines = lines_of(self.read(name))
        new = None if text is None else " ".join(str(text).splitlines()).rstrip()
        person = source_of(PERSON)
        if op == "delete" and self.invalidate:
            op = "invalidate"
        if op in ("edit", "delete", "invalidate"):
            if at is None or not 0 <= at < len(lines):
                raise NoteError("that line is not in the note any more", 409)
            if was is not None and lines[at] != was:
                raise NoteError("that line changed since it was opened", 409)
        if op == "edit":
            if new is None or not new.strip():
                raise NoteError("a line needs some text; delete it instead")
            old = lines[at]
            if old == new:
                return
            lines[at] = new
            self._remember_removed(meta, old, new)
            self._log(meta, PERSON, "edit", at, new, old)
            self._retire(meta, old, reason or "edited", person, still=any(plain(line) == plain(old) for line in lines))
            self.record(meta, PERSON, new)
        elif op in ("delete", "invalidate"):
            old = lines.pop(at)
            self._remember_removed(meta, old, None)
            self._log(meta, PERSON, "delete", at, None, old, **({"invalidated": True} if op == "invalidate" else {}))
            self._retire(meta, old, reason or ("invalidated" if op == "invalidate" else "deleted"), person, still=any(plain(line) == plain(old) for line in lines), keep=op == "invalidate")
        elif op == "add":
            if new is None or not new.strip():
                raise NoteError("a line needs some text")
            where = len(lines) if at is None else max(0, min(at, len(lines)))
            lines.insert(where, new)
            # A line the person writes back is theirs again: agents may write it too.
            meta["removed"] = [r for r in meta.get("removed", []) if r.get("plain") != plain(new)]
            self._log(meta, PERSON, "add", where, new)
            self.record(meta, PERSON, new)
        elif op == "restore":
            key = plain(new or "")
            history = meta.get("history") or []
            found = next((i for i in range(len(history) - 1, -1, -1) if isinstance(history[i], dict) and history[i].get("plain") == key), None) if key else None
            if found is None:
                raise NoteError("that line is not in the note's history", 404)
            entry = history.pop(found)
            line = str(entry.get("line") or new)
            where = len(lines) if at is None else max(0, min(at, len(lines)))
            lines.insert(where, line)
            meta["removed"] = [r for r in meta.get("removed", []) if r.get("plain") != key]
            self._log(meta, PERSON, "add", where, line, restored=True)
            if self.provenance and isinstance(entry.get("source"), dict):
                meta.setdefault("lines", {}).setdefault(key, {"source": entry["source"], "valid_from": entry.get("valid_from") or now_iso(), "valid_until": None})
            self.record(meta, PERSON, line)
        else:
            raise NoteError("the change is edit, delete, invalidate, add or restore")
        self._write(name, text_of(lines))
        meta["hash"] = digest(self.read(name))
        self._save_meta(name, meta)

    def _remember_removed(self, meta: dict[str, Any], old: str, now: str | None) -> None:
        """[old] was changed to [now] (None: deleted) by the person: an agent that writes it again is not obeyed. The
        person's new line is theirs, so it is never a removed one."""
        key = plain(old)
        keep = [r for r in meta.get("removed", []) if r.get("plain") not in (key, plain(now or ""))]
        meta["removed"] = keep + ([{"plain": key, "was": old, "now": now}] if key and key != plain(now or "") else [])

    def create(self, name: str, group: str | None = None, text: str = "") -> None:
        """The person starts a note of their own."""
        if self.exists(name):
            raise NoteError("there is already a note by that name", 409)
        lines = [" ".join(line.splitlines()).rstrip() for line in str(text).splitlines()]
        self._write(name, text_of(lines))
        meta: dict[str, Any] = {"group": group if group in self.groups else self.default_group}
        self._log(meta, PERSON, "made", None, lines[0] if lines else None)
        for line in lines:
            self.record(meta, PERSON, line)
        meta["hash"] = digest(self.read(name))
        self._save_meta(name, meta)

    def _theirs(self, name: str) -> None:
        """Refuses a note that is not the person's to rename or delete: one that is not there, or one an app keeps its
        data in (it would lose its data)."""
        if not self.exists(name):
            raise NoteError("there is no note by that name", 404)
        if name in self.hidden():
            raise NoteError("an app keeps its data in that note; change it from the app", 409)

    def rename(self, name: str, new: str) -> None:
        """The person gives the note another name. Its text, group, readers and log go with it, and the log says so."""
        self._theirs(name)
        new = str(new).strip()
        target = self.path(new)
        if target is None:
            raise NoteError("that is not a valid note name: use letters, digits, spaces, dots, dashes or underscores")
        if new != name and target.exists():
            raise NoteError("there is already a note by that name", 409)
        meta = self._current(name)
        source = self.path(name)
        assert source is not None
        source.replace(target)
        self._log(meta, PERSON, "rename", None, new, name)
        self._save_meta(new, meta)
        if new != name:
            self._meta_file(name).unlink(missing_ok=True)
        if not self.exists(new) or self.exists(name) != (new == name):
            raise NoteError("the note was renamed but does not show under its new name", 500)

    def delete(self, name: str) -> None:
        """The person deletes the note. A copy of it and of what Medra knew of it goes to the memory folder's `deleted/`,
        so nothing they wrote is lost for good by a tap."""
        self._theirs(name)
        path = self.path(name)
        assert path is not None
        kept = self.meta_dir / "deleted"
        kept.mkdir(parents=True, exist_ok=True)
        stamp = datetime.now().strftime("%Y%m%d-%H%M%S")
        shutil.copyfile(path, kept / f"{name}.{stamp}.md")
        if self._meta_file(name).is_file():
            shutil.copyfile(self._meta_file(name), kept / f"{name}.{stamp}.json")
        path.unlink()
        self._meta_file(name).unlink(missing_ok=True)

    def set_group(self, name: str, group: str) -> None:
        if not self.exists(name):
            raise NoteError("there is no note by that name", 404)
        if group not in self.groups:
            raise NoteError(f"the group is one of: {', '.join(self.groups)}")
        meta = self._current(name)
        meta["group"] = group
        self._save_meta(name, meta)

    # --- what the phone shows -----------------------------------------------------------------------------

    def group_of(self, meta: dict[str, Any]) -> str:
        group = meta.get("group")
        return group if group in self.groups else self.default_group

    def changed(self, name: str, meta: dict[str, Any]) -> dict[str, Any] | None:
        """The last change: when, and who (`person`, `agent` with its id, or `outside`). Without a log, the file's time."""
        log = meta.get("log") or []
        if log:
            last = log[-1]
            return {"at": last["at"], "by": last["by"], "agent": last.get("agent")}
        path = self.path(name)
        if path and path.is_file():
            return {"at": datetime.fromtimestamp(path.stat().st_mtime).astimezone().isoformat(timespec="seconds"), "by": None, "agent": None}
        return None

    def users(self, meta: dict[str, Any]) -> dict[str, str]:
        """The agents that read or wrote the note, with the last time they did."""
        out: dict[str, str] = {}
        for agent, at in [*(meta.get("readers") or {}).items(), *(meta.get("writers") or {}).items()]:
            out[agent] = max(out.get(agent, ""), at)
        return out

    def summary(self, name: str) -> dict[str, Any]:
        meta = self._current(name)
        text = self.read(name)
        first = next((plain_heading(line) for line in lines_of(text) if plain_heading(line)), "")
        return {
            "name": name,
            "group": self.group_of(meta),
            "first_line": first,
            "count": sum(1 for line in lines_of(text) if line.strip()),
            "changed": self.changed(name, meta),
            "used_by": [{"agent": a, "at": at} for a, at in sorted(self.users(meta).items(), key=lambda kv: kv[1], reverse=True)],
        }

    def listing(self, agent: str | None = None) -> list[dict[str, Any]]:
        """Every note that is memory (not an app's data), most recently changed first; with [agent], the ones it used."""
        hidden = self.hidden()
        rows = [self.summary(n) for n in self.names() if n not in hidden]
        if agent:
            rows = [r for r in rows if any(u["agent"] == agent for u in r["used_by"])]
        return sorted(rows, key=lambda r: (r["changed"] or {}).get("at") or "", reverse=True)

    def note(self, name: str) -> dict[str, Any]:
        if not self.exists(name):
            raise NoteError("there is no note by that name", 404)
        meta = self._current(name)
        text = self.read(name)
        lines = lines_of(text)
        return {
            **self.summary(name),
            "lines": lines,
            # Beside `lines`: where each one came from and since when it holds (None when that is not kept).
            "origins": [self.origin(meta, line) for line in lines],
            # The lines that no longer hold, newest first.
            "history": list(reversed([h for h in meta.get("history") or [] if isinstance(h, dict)])),
            "log": list(reversed(meta.get("log") or [])),
        }


def keep_mark(line: str, text: str) -> str:
    """New words for [line], with the list mark it had when they bring none."""
    new = " ".join(text.split())
    mark = line[: len(line) - len(line.lstrip())] + (line.lstrip()[:2] if line.lstrip()[:2] in ("- ", "* ", "+ ") else "")
    if mark.strip() and not new.startswith(mark.strip()):
        return mark + new
    return new


def plain_heading(line: str) -> str:
    """A note's line as text, without Markdown's heading or list marks."""
    return line.strip().lstrip("#").strip().removeprefix("- ").removeprefix("* ").strip()
