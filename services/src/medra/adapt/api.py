"""The system's changes to its own pieces over HTTP (services/README.md, "Adapting by itself"): who may make each kind,
the changes with approve, decline and undo, each piece's history with a way back to any version, and the skills."""

from collections.abc import Callable
from typing import Any

from fastapi import Body, Depends, FastAPI, HTTPException

from medra.adapt.book import ChangeBook, ChangeError


def add_change_routes(app: FastAPI, book: ChangeBook, authorize: Callable[..., Any]) -> None:
    def failed(error: ChangeError) -> HTTPException:
        return HTTPException(error.status, str(error))

    @app.get("/adapting", dependencies=[Depends(authorize)])
    async def adapting() -> dict[str, Any]:
        """Who may change each kind of piece now: fixed, propose or adapt, and the server's default."""
        return {"kinds": book.rows()}

    @app.post("/adapting", dependencies=[Depends(authorize)])
    async def choose(body: dict[str, Any] = Body(...)) -> dict[str, Any]:
        """The person's choice for one kind, `{"kind", "who"}` (who null gives it back to the default), as read back."""
        try:
            return book.choose(str(body.get("kind") or ""), body.get("who"))
        except ChangeError as error:
            raise failed(error) from None

    @app.get("/changes", dependencies=[Depends(authorize)])
    async def changes(state: str | None = None, lang: str | None = None, limit: int = 50) -> dict[str, Any]:
        """The changes, newest first, as the phone shows them; `state` keeps one state (proposed, applied, declined, undone)."""
        rows = [c for c in book.every() if state is None or c.get("state") == state]
        rows.sort(key=lambda c: str(c.get("made", "")), reverse=True)
        return {"changes": [book.shown(c, lang) for c in rows[: max(limit, 0)]]}

    @app.get("/changes/{change_id}", dependencies=[Depends(authorize)])
    async def change(change_id: str, lang: str | None = None) -> dict[str, Any]:
        try:
            return book.shown(book.get(change_id), lang)
        except ChangeError as error:
            raise failed(error) from None

    @app.post("/changes/{change_id}/{action}", dependencies=[Depends(authorize)])
    async def act(change_id: str, action: str, lang: str | None = None) -> dict[str, Any]:
        """Approve or decline a proposal, or undo a change that was made. Answers with the change as it is kept now."""
        try:
            if action in ("approve", "decline"):
                done = book.decide(change_id, action == "approve")
            elif action == "undo":
                done = book.undo(change_id)
            else:
                raise HTTPException(404, "no such action")
        except ChangeError as error:
            raise failed(error) from None
        return book.shown(done, lang)

    @app.get("/history/{subject}", dependencies=[Depends(authorize)])
    async def history(subject: str) -> dict[str, Any]:
        """Every version of an agent (`agent:<id>`) or a skill (`skill:<name>`), oldest first."""
        try:
            return {"subject": subject, "versions": book.history(subject)}
        except ChangeError as error:
            raise failed(error) from None

    @app.post("/history/{subject}/restore", dependencies=[Depends(authorize)])
    async def restore(subject: str, body: dict[str, Any] = Body(...)) -> dict[str, Any]:
        """Back to version `{"version": n}`, kept as a new version."""
        try:
            version = book.restore(subject, int(body.get("version", -1)))
        except (ChangeError, ValueError, TypeError) as error:
            raise failed(error if isinstance(error, ChangeError) else ChangeError("version is a number", 422)) from None
        return {"subject": subject, "version": version}

    @app.get("/skills", dependencies=[Depends(authorize)])
    async def skills(lang: str | None = None) -> dict[str, Any]:
        """Every skill, with the title and description of a shipped one in [lang] (setting_words.shipped_skill_words)."""
        return {"skills": book.skills(lang)}

    @app.get("/skills/{name}", dependencies=[Depends(authorize)])
    async def skill(name: str, lang: str | None = None) -> dict[str, Any]:
        """One skill to read and edit: what it does, its guide, whose it is and who has it."""
        try:
            return book.skill(name, lang)
        except ChangeError as error:
            raise failed(error) from None

    @app.post("/skills", dependencies=[Depends(authorize)])
    async def write_skill(body: dict[str, Any] = Body(...), lang: str | None = None) -> dict[str, Any]:
        """A skill the person writes or edits by hand, `{"name", "description", "body", "agents"?}`: kept as a change made
        by the person, with its diff and history, as an agent's change is. A shipped one edited gets the person's own
        copy. Answers with the skill as read back."""
        try:
            return book.write_skill(str(body.get("name") or "").strip(), str(body.get("description") or ""), str(body.get("body") or ""), [str(a) for a in body.get("agents") or []], lang)
        except ChangeError as error:
            raise failed(error) from None

    @app.post("/skills/{name}/archive", dependencies=[Depends(authorize)])
    async def archive(name: str) -> dict[str, Any]:
        """Archives a skill: no agent sees it any more, and it is kept with its history."""
        try:
            return {"name": name, "version": book.archive(name)}
        except ChangeError as error:
            raise failed(error) from None
