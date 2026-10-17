"""The person's notes: plain Markdown files in a folder. These tools only read."""

from pathlib import Path
from typing import Any

from medra.harness.manifest import Effect
from medra.tools.registry import ToolEntry, define


def notes_tools(folder: Path) -> list[ToolEntry]:
    def files() -> list[Path]:
        return sorted(folder.glob("*.md")) if folder.exists() else []

    async def list_notes(_: dict[str, Any]) -> str:
        found = files()
        return "\n".join(f.stem for f in found) if found else "There are no notes yet."

    async def read_note(args: dict[str, Any]) -> str:
        # Only a name inside the folder: no path, so a note cannot reach any other file.
        path = folder / f"{Path(str(args['name'])).name}.md"
        return path.read_text() if path.exists() else f"There is no note called {args['name']}."

    async def search_notes(args: dict[str, Any]) -> str:
        query = str(args["query"]).lower()
        hits = [f"{f.stem}: {line.strip()}" for f in files() for line in f.read_text().splitlines() if query in line.lower()]
        return "\n".join(hits[:20]) if hits else f"Nothing in the notes mentions {args['query']}."

    return [
        define("notes_list", "Looking at your notes", "List the names of the person's notes.", {}, Effect.READ, list_notes),
        define("notes_read", "Reading a note", "Read one of the person's notes by its name.", {"name": {"type": "string"}}, Effect.READ, read_note, ["name"]),
        define("notes_search", "Searching your notes", "Find the lines of the person's notes that mention a word or phrase.", {"query": {"type": "string"}}, Effect.READ, search_notes, ["query"]),
    ]
