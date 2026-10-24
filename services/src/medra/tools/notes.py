"""The person's notes: plain Markdown files in a folder. The model reads them and, once the person agrees, adds to them.

What Medra keeps about each note besides its text (its group, who read it, the log of changes) lives in `MemoryBook`
(medra/memory), which every read and write here goes through, so the person sees which agents use a note and a line
the person changed is not written back by an agent.
"""

import asyncio
from collections.abc import Callable
from pathlib import Path
from typing import Any

from medra.harness.manifest import Effect
from medra.memory.book import NAME, MemoryBook, NoteError
from medra.search.notes import NotesSearch
from medra.settings import MemorySearch, PromptTexts
from medra.tools.registry import CALLING, INCOGNITO, Told, ToolEntry, define, says

__all__ = ["NAME", "first_line", "notes_tools"]

KEPT_OUT = PromptTexts().note_kept_out


def first_line(text: str, limit: int = 200) -> str:
    """A note's first line of text, without Markdown's heading or list marks, cut to [limit]."""
    for line in text.splitlines():
        plain = line.strip().lstrip("#").strip().removeprefix("- ").removeprefix("* ").strip()
        if plain:
            return plain[:limit]
    return ""


def caller() -> str | None:
    """The agent whose turn calls the tool now, or None outside a turn."""
    calling = CALLING.get()
    return getattr(getattr(calling, "agent", None), "id", None) if calling else None


def conversation() -> str | None:
    """The conversation the call is made in, or None outside one."""
    calling = CALLING.get()
    return calling.conversation if calling else None


def notes_tools(folder: Path, max_bytes: int = 200_000, on_write: Callable[[str], None] | None = None, memory: MemoryBook | None = None, kept_out: str = KEPT_OUT, search: NotesSearch | None = None) -> list[ToolEntry]:
    """[on_write] is told the name of a note after it was written. [memory] keeps the groups and the log; without one, a
    `.memory` folder beside the notes. [kept_out] tells the model which lines the person's version kept out. With the
    memory's `invalidate` on (`memory_invalidate`), agents also get notes_invalidate. [search] finds the lines for
    notes_search (`memory_search`); without one, the lines that contain the words as written, as always."""
    book = memory or MemoryBook(folder, max_bytes=max_bytes)
    finder = search or NotesSearch(book, MemorySearch())

    async def list_notes(_: dict[str, Any]) -> str:
        found = book.names()
        return "\n".join(found) if found else "There are no notes yet."

    def read_by(name: str) -> None:
        # An incognito conversation leaves no mark of which agent read the note (medra/incognito.py).
        if not INCOGNITO.get():
            book.was_read(name, caller())

    async def read_note(args: dict[str, Any]) -> str:
        name = str(args["name"]).strip()
        if not book.exists(name):
            return f"There is no note called {args['name']}."
        read_by(name)
        return book.read(name)

    async def search_notes(args: dict[str, Any]) -> str:
        # BM25 and the embeddings are CPU work: off the event loop.
        hits = [(line.note, line.text) for line in await asyncio.to_thread(finder.search, str(args["query"]))]
        for name in dict.fromkeys(name for name, _ in hits):
            read_by(name)
        return "\n".join(f"{name}: {line}" for name, line in hits) if hits else f"Nothing in the notes mentions {args['query']}."

    async def add_to_note(args: dict[str, Any]) -> str:
        if book.path(args["name"]) is None:
            return "That is not a valid note name: use letters, digits, spaces, dots, dashes or underscores."
        name = str(args["name"]).strip()
        try:
            written = book.agent_adds(name, str(args["text"]), caller(), args.get("group"), conversation())
        except NoteError as error:
            return f"The note {name} was not written: {error}."
        refused = kept_out.format(name=name, lines="; ".join(f'"{line}"' + (f' (the person has "{now}")' if now else " (the person deleted it)") for line, now in written.kept_out)) if written.kept_out else ""
        if not written.added:
            return refused or f"Nothing was added to {name}."
        # The card shows the note as it is on disk now: read back, so it is what the person will find.
        kept = book.read(name)
        at, line = written.added[0]
        if line not in kept:
            return f"The note {name} could not be written."
        if on_write is not None:
            on_write(name)
        text = f"Added to the note {name}." + (" " + refused if refused else "")
        return Told(text, facts={"name": name, "line": first_line(kept), "made": written.made, "added": first_line(line) or line, "at": at})

    async def invalidate_line(args: dict[str, Any]) -> str:
        if book.path(args["name"]) is None:
            return "That is not a valid note name: use letters, digits, spaces, dots, dashes or underscores."
        name = str(args["name"]).strip()
        before = book.read(name).splitlines()
        try:
            at, gone = book.agent_invalidates(name, str(args["line"]), caller(), conversation(), args.get("reason"))
        except NoteError as error:
            return f"Nothing was taken out of {name}: {error}."
        # Read back: the line is out of the note the person and the agents read.
        after = book.read(name).splitlines()
        if len(after) != len(before) - 1 or after.count(gone) != before.count(gone) - 1:
            return f"The line could not be taken out of {name}."
        if on_write is not None:
            on_write(name)
        text = f'Taken out of the note {name}: "{gone.strip()}" no longer holds. It stays in the note\'s history, where the person can bring it back.'
        return Told(text, facts={"name": name, "line": first_line("\n".join(after)), "made": False, "invalidated": first_line(gone) or gone.strip(), "at": at})

    group = {"type": "string", "enum": book.groups, "description": "Where a new note goes: what it is about."}
    invalidating = (
        [
            define(
                "notes_invalidate",
                {"en": "Updating a note", "es": "Actualizando una nota"},
                "Say that a line of one of the person's notes no longer holds (they moved, changed their mind, it was wrong). The line leaves the note and stays in its history.",
                {"name": {"type": "string", "maxLength": 100}, "line": {"type": "string", "maxLength": 2000}, "reason": {"type": "string", "maxLength": 300}},
                Effect.WRITE,
                invalidate_line,
                ["name", "line"],
                describe=says("notes_invalidate", {"note": "name"}, ["line", "reason"]),
            )
        ]
        if book.invalidate
        else []
    )
    return [
        define(
            "notes_add",
            {"en": "Saving to a note", "es": "Guardando en una nota"},
            "Add a line to one of the person's notes, creating the note if it does not exist. A new note goes in a group.",
            {"name": {"type": "string", "maxLength": 100}, "text": {"type": "string", "maxLength": max_bytes}, "group": group},
            Effect.WRITE,
            add_to_note,
            ["name", "text"],
            describe=says("notes_add", {"note": "name"}, ["text"]),
        ),
        define("notes_list", {"en": "Looking at your notes", "es": "Mirando tus notas"}, "List the names of the person's notes.", {}, Effect.READ, list_notes, describe=says("notes_list")),
        define("notes_read", {"en": "Reading a note", "es": "Leyendo una nota"}, "Read one of the person's notes by its name.", {"name": {"type": "string", "maxLength": 100}}, Effect.READ, read_note, ["name"], describe=says("notes_read", {"note": "name"})),
        define("notes_search", {"en": "Searching your notes", "es": "Buscando en tus notas"}, "Find the lines of the person's notes about a word, a phrase or a question.", {"query": {"type": "string", "maxLength": 200}}, Effect.READ, search_notes, ["query"], describe=says("notes_search", {"query": "query"})),
        *invalidating,
    ]
