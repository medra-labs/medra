"""The routes for attaching files to a conversation. Nothing here serves a file or its text back: what reaches the phone
is its name, kind, size and whether it could be read, and its text goes only to the model (store.py)."""

import asyncio
import json
import shutil
from collections.abc import Callable
from typing import Any

from fastapi import Depends, FastAPI, File, Form, HTTPException, UploadFile

from medra.attachments.extract import KINDS, kind_of
from medra.attachments.store import Shelf, public
from medra.harness.runs import ID, RunError, Runs
from medra.incognito import is_incognito, mark_incognito
from medra.settings import Settings
from medra.tools.registry import in_language

CHUNK = 1 << 16


def clean_name(name: str | None, kind: str) -> str:
    """The file's name as the person gave it, without a folder, kept short."""
    base = (name or "").replace("\\", "/").rsplit("/", 1)[-1].strip()
    base = "".join(c for c in base if c.isprintable())[:120]
    return base or f"file.{kind}"


def add_attachment_routes(app: FastAPI, settings: Settings, runs: Runs, authorize: Callable[..., Any]) -> None:
    words = settings.attachments
    shelf = Shelf(settings, runs.folder)

    def say(texts: dict[str, str], language: str | None, **fields: Any) -> str:
        text = in_language(texts, language or settings.language) or ""
        for key, value in fields.items():
            text = text.replace("{" + key + "}", str(value))
        return text

    def checked(conversation: str) -> None:
        if not words.enabled:
            raise HTTPException(404, "attachments are turned off")
        if not ID.match(conversation or ""):
            raise HTTPException(400, "that is not a conversation id")

    async def attach(conversation: str, file: UploadFile, incognito: bool, lang: str | None) -> dict[str, Any]:
        checked(conversation)
        allowed = [k for k in words.types if k in KINDS]
        kind = kind_of(file.filename or "", file.content_type)
        name = clean_name(file.filename, kind or "bin")
        if kind is None or kind not in allowed:
            raise HTTPException(415, say(words.not_allowed, lang, name=name, types=", ".join(allowed)))
        if len(shelf.listing(conversation)) >= words.max_per_conversation:
            raise HTTPException(409, say(words.too_many, lang, count=words.max_per_conversation))
        # Incognito is chosen when a conversation starts; a file can be its start, before any message.
        if incognito and not is_incognito(runs.folder, conversation):
            if not settings.incognito.enabled:
                raise HTTPException(403, "incognito conversations are turned off")
            if runs.exists(conversation):
                raise HTTPException(409, "only a new conversation can be incognito")
            mark_incognito(runs.folder, conversation)
        attachment = shelf.new_id()
        where = shelf.where(conversation, attachment)
        where.mkdir(parents=True, exist_ok=True)
        limit = int(words.max_mb * 1024 * 1024)
        size = 0
        try:
            with (where / f"file.{kind}").open("wb") as out:
                while chunk := await file.read(CHUNK):
                    size += len(chunk)
                    if size > limit:
                        raise HTTPException(413, say(words.too_big, lang, name=name, mb=f"{words.max_mb:g}"))
                    out.write(chunk)
            meta = await asyncio.to_thread(shelf.add, conversation, attachment, name, kind, size)
        except BaseException:
            shutil.rmtree(where, ignore_errors=True)
            raise
        shown = public(meta, settings, lang)
        event = await runs.append(conversation, "attachment", json.dumps(shown, ensure_ascii=False))
        return {**shown, "conversation": conversation, "seq": event["seq"]}

    @app.post("/attachments", dependencies=[Depends(authorize)])
    async def attach_new(file: UploadFile = File(...), incognito: bool = Form(False), lang: str | None = None) -> dict[str, Any]:
        """Attaches a file to a new conversation, which the server names: its id comes back as `conversation`."""
        return await attach(runs.new_id(), file, incognito, lang)

    @app.post("/conversations/{conversation}/attachments", dependencies=[Depends(authorize)])
    async def attach_to(conversation: str, file: UploadFile = File(...), incognito: bool = Form(False), lang: str | None = None) -> dict[str, Any]:
        """Attaches a file to a conversation, new or not. The conversation's log gets an `attachment` event."""
        try:
            return await attach(conversation, file, incognito, lang)
        except RunError as error:
            raise HTTPException(error.status, str(error)) from error

    @app.get("/conversations/{conversation}/attachments", dependencies=[Depends(authorize)])
    async def list_attachments(conversation: str, lang: str | None = None) -> dict[str, list[dict[str, Any]]]:
        checked(conversation)
        return {"attachments": [public(m, settings, lang) for m in shelf.listing(conversation)]}

    @app.delete("/conversations/{conversation}/attachments/{attachment}", dependencies=[Depends(authorize)])
    async def remove_attachment(conversation: str, attachment: str) -> dict[str, Any]:
        """Takes a file out of the conversation. The log keeps an `attachment_removed` event, so it is drawn the same later."""
        checked(conversation)
        if not ID.match(attachment) or not shelf.remove(conversation, attachment):
            raise HTTPException(404, "no such attachment")
        event = await runs.append(conversation, "attachment_removed", json.dumps({"id": attachment}))
        return {"ok": True, "seq": event["seq"]}
