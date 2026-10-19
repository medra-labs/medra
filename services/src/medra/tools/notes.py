"""The person's notes: plain Markdown files in a folder. The model reads them and, once the person agrees, adds to them."""

import re
from collections.abc import Callable
from pathlib import Path
from typing import Any

from medra.harness.manifest import Effect
from medra.tools.registry import Told, ToolEntry, define

# A note's name: letters, digits, spaces, dots, dashes and underscores. No separators, no leading dot.
NAME = re.compile(r"^\w[\w .-]{0,99}$")


def first_line(text: str, limit: int = 200) -> str:
    """A note's first line of text, without Markdown's heading or list marks, cut to [limit]."""
    for line in text.splitlines():
        plain = line.strip().lstrip("#").strip().removeprefix("- ").removeprefix("* ").strip()
        if plain:
            return plain[:limit]
    return ""


def notes_tools(folder: Path, max_bytes: int = 200_000, on_write: Callable[[str], None] | None = None) -> list[ToolEntry]:
    """[on_write] is told the name of a note after it was written."""

    def inside(path: Path) -> bool:
        """A regular file that really lives in the folder: a symlink out of it is not a note."""
        return not path.is_symlink() and path.resolve().parent == folder.resolve()

    def files() -> list[Path]:
        return [f for f in sorted(folder.glob("*.md")) if inside(f) and f.is_file()] if folder.exists() else []

    def target(name: Any) -> Path | None:
        text = str(name).strip()
        if not NAME.match(text) or ".." in text:
            return None
        path = folder / f"{text}.md"
        return path if inside(path) else None

    def read(path: Path) -> str:
        """At most max_bytes of a note, and bytes that are not UTF-8 become a replacement mark rather than an error."""
        with path.open("rb") as handle:
            return handle.read(max_bytes).decode("utf-8", errors="replace")

    async def list_notes(_: dict[str, Any]) -> str:
        found = files()
        return "\n".join(f.stem for f in found) if found else "There are no notes yet."

    async def read_note(args: dict[str, Any]) -> str:
        path = target(args["name"])
        return read(path) if path and path.is_file() else f"There is no note called {args['name']}."

    async def search_notes(args: dict[str, Any]) -> str:
        query = str(args["query"]).lower()
        hits = [f"{f.stem}: {line.strip()}" for f in files() for line in read(f).splitlines() if query in line.lower()]
        return "\n".join(hits[:20]) if hits else f"Nothing in the notes mentions {args['query']}."

    async def add_to_note(args: dict[str, Any]) -> str:
        path = target(args["name"])
        if path is None:
            return "That is not a valid note name: use letters, digits, spaces, dots, dashes or underscores."
        folder.mkdir(parents=True, exist_ok=True)
        existing = path.read_text(encoding="utf-8", errors="replace") if path.is_file() else ""
        addition = ("\n" if existing and not existing.endswith("\n") else "") + str(args["text"]).rstrip() + "\n"
        if len((existing + addition).encode()) > max_bytes:
            return f"The note {path.stem} would pass the size limit, so nothing was added."
        path.write_text(existing + addition, encoding="utf-8")
        # The card shows the note as it is on disk now: read back, so it is what the person will find.
        kept = read(path) if path.is_file() else ""
        if addition.strip() not in kept:
            return f"The note {path.stem} could not be written."
        if on_write is not None:
            on_write(path.stem)
        return Told(f"Added to the note {path.stem}.", facts={"name": path.stem, "line": first_line(kept), "made": not existing})

    return [
        define("notes_add", {"en": "Saving to a note", "es": "Guardando en una nota"}, "Add a line to one of the person's notes, creating the note if it does not exist.", {"name": {"type": "string", "maxLength": 100}, "text": {"type": "string", "maxLength": max_bytes}}, Effect.WRITE, add_to_note, ["name", "text"]),
        define("notes_list", {"en": "Looking at your notes", "es": "Mirando tus notas"}, "List the names of the person's notes.", {}, Effect.READ, list_notes),
        define("notes_read", {"en": "Reading a note", "es": "Leyendo una nota"}, "Read one of the person's notes by its name.", {"name": {"type": "string", "maxLength": 100}}, Effect.READ, read_note, ["name"]),
        define("notes_search", {"en": "Searching your notes", "es": "Buscando en tus notas"}, "Find the lines of the person's notes that mention a word or phrase.", {"query": {"type": "string", "maxLength": 200}}, Effect.READ, search_notes, ["query"]),
    ]
