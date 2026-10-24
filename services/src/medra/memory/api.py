"""What Medra knows about the person, over HTTP (services/README.md, "Memory"): the notes by group, one note with who
used it and its log, and the person's own changes to a line, which win over what an agent writes later."""

from collections.abc import Callable
from typing import Any

from fastapi import Body, Depends, FastAPI, HTTPException

from medra.harness.agents import AgentBook
from medra.memory.book import MemoryBook, NoteError
from medra.tools.registry import in_language
from medra.wake.signals import Signals


def add_memory_routes(app: FastAPI, memory: MemoryBook, book: AgentBook, settings: Any, signals: Signals | None, authorize: Callable[..., Any]) -> None:
    def agent_row(agent_id: str | None) -> dict[str, Any] | None:
        if not agent_id:
            return None
        agent = book.get(agent_id) or book.templates.get(agent_id)
        return {"id": agent_id, "name": agent.name if agent else agent_id, "icon": agent.icon if agent else "bot"}

    def shown(row: dict[str, Any]) -> dict[str, Any]:
        """A note's row with each agent's name and icon, as the phone draws them."""
        out = dict(row)
        out["used_by"] = [{**agent_row(u["agent"]), "at": u["at"]} for u in row.get("used_by", [])]
        if row.get("changed"):
            out["changed"] = {**row["changed"], "agent": agent_row(row["changed"].get("agent"))}
        if "log" in row:
            out["log"] = [{**entry, "agent": agent_row(entry.get("agent"))} for entry in row["log"]]
        return out

    def failed(error: NoteError, name: str | None = None) -> HTTPException:
        detail: Any = str(error)
        if error.status == 409 and name and memory.exists(name):
            detail = {"message": str(error), "note": shown(memory.note(name))}
        return HTTPException(error.status, detail)

    def note_or_404(name: str) -> dict[str, Any]:
        try:
            return shown(memory.note(name))
        except NoteError as error:
            raise failed(error) from None

    def wrote(name: str) -> None:
        # A routine that listens to a note being written wakes for the person's change too, and reads their version.
        if signals is not None:
            signals.emit("note_written", note=name)

    @app.get("/memory", dependencies=[Depends(authorize)])
    async def listing(agent: str | None = None, lang: str | None = None) -> dict[str, Any]:
        """Every note that is memory, by group in the order of `memory_groups`, most recently changed first inside each.
        With `agent`, only the notes it read or wrote. Each note has its first line, how many lines, when it last changed
        and by whom (`person`, `agent`, `outside`), and the agents that used it."""
        rows = [shown(r) for r in memory.listing(agent)]
        groups = []
        for group in settings.memory_groups:
            notes = [r for r in rows if r["group"] == group.id]
            groups.append({"id": group.id, "title": in_language(group.titles, lang) or group.id, "icon": group.icon, "notes": notes})
        return {"groups": groups, "agent": agent_row(agent)}

    @app.get("/memory/notes/{name}", dependencies=[Depends(authorize)])
    async def one(name: str) -> dict[str, Any]:
        """One note: its lines, its group, who used it and when, and its log of changes, newest first."""
        return note_or_404(name)

    @app.get("/memory/notes/{name}/log", dependencies=[Depends(authorize)])
    async def log(name: str) -> list[dict[str, Any]]:
        """Each change to the note, newest first: when, who (`person`, `agent` with its name, `outside`), what (`add`,
        `edit`, `delete`, `made`), which line (from 0), its text and what it said before."""
        return note_or_404(name)["log"]

    @app.post("/memory/notes/{name}/lines", dependencies=[Depends(authorize)])
    async def change(name: str, body: dict[str, Any] = Body(...)) -> dict[str, Any]:
        """The person changes one line: `{"op": "edit", "at": 2, "text": "...", "was": "..."}`, `{"op": "delete", "at": 2,
        "was": "..."}` or `{"op": "add", "text": "...", "at": 3}` (no `at`: at the end). `was` is the line as the phone
        showed it; when the note changed since, nothing is done and a 409 carries the note as it is now. Their version
        wins: an agent that writes a line they changed or deleted again is not obeyed. Answers with the note.

        `{"op": "invalidate", "at": 2, "was": "...", "reason": "..."}` says the line no longer holds: it leaves the note
        and stays in its `history`. With `memory_invalidate` on, a `delete` does the same. `{"op": "restore", "text":
        "...", "at": 3}` brings a line of the history back (no `at`: at the end), with its origin."""
        at = body.get("at")
        if at is not None and not isinstance(at, int):
            raise HTTPException(400, "at is a line number")
        text = body.get("text")
        was = body.get("was")
        reason = body.get("reason")
        if any(value is not None and not isinstance(value, str) for value in (text, was, reason)):
            raise HTTPException(400, "text, was and reason are text")
        try:
            memory.person_changes(name, str(body.get("op")), at, text, was, reason)
        except NoteError as error:
            raise failed(error, name) from None
        wrote(name)
        return note_or_404(name)

    @app.post("/memory/notes", dependencies=[Depends(authorize)])
    async def create(body: dict[str, Any] = Body(...)) -> dict[str, Any]:
        """A note the person starts: `{"name": "...", "group": "people", "text": "first line"}`."""
        name = str(body.get("name") or "").strip()
        try:
            memory.create(name, body.get("group"), str(body.get("text") or ""))
        except NoteError as error:
            raise failed(error) from None
        wrote(name)
        return note_or_404(name)

    @app.post("/memory/notes/{name}/rename", dependencies=[Depends(authorize)])
    async def rename(name: str, body: dict[str, Any] = Body(...)) -> dict[str, Any]:
        """The person renames the note: `{"name": "new name"}`. Its lines, group, readers and log go with it. 409 when
        the name is taken or an app keeps its data in the note; answers with the note under its new name, read back."""
        new = str(body.get("name") or "").strip()
        try:
            memory.rename(name, new)
        except NoteError as error:
            raise failed(error) from None
        wrote(new)
        return note_or_404(new)

    @app.delete("/memory/notes/{name}", dependencies=[Depends(authorize)])
    async def delete(name: str) -> dict[str, Any]:
        """The person deletes the note; a copy stays in the memory folder's `deleted/`. 409 for a note an app keeps its
        data in. Answers whether it is still there, read back."""
        try:
            memory.delete(name)
        except NoteError as error:
            raise failed(error) from None
        return {"deleted": name, "still_there": memory.exists(name)}

    @app.post("/memory/notes/{name}/group", dependencies=[Depends(authorize)])
    async def regroup(name: str, body: dict[str, Any] = Body(...)) -> dict[str, Any]:
        """Moves the note to another group: `{"group": "people"}`."""
        try:
            memory.set_group(name, str(body.get("group")))
        except NoteError as error:
            raise failed(error) from None
        return note_or_404(name)
