"""Pages opened by tapping something in an answer (docs/DECISIONS.md, "Tapping opens a page").

A piece that carries `@Open(title, what, context?)` opens a page about that one thing over the conversation. The page is
written when it is tapped by the `page` role (roles.py), from the screen it was tapped in, up to `page_context_depth` pages
opened before it, and tools that only read, under the agent's usual grants. It streams as it is written.

A page is kept as a child of its answer, not as a message: `conversations_dir/<conversation>/pages/<id>.json`, with the turn
of the answer it came from, the page it was opened from (none for one opened from the answer itself), what was asked and the
text once written. Its id is a hash of (turn, parent page, title, what, context), so the same tap finds the page it already
made: tapping twice costs one call, and a page opened again after leaving comes back from there. A page opened from an answer
also leaves one `opened` event in the conversation's log, the quiet line "Abriste: <title>" under the answer.
"""

import asyncio
import hashlib
import json
import logging
import time
from collections.abc import AsyncIterator, Awaitable, Callable
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

from fastapi import Depends, FastAPI, HTTPException
from fastapi.responses import StreamingResponse
from pydantic import BaseModel, Field

from medra.harness.loop import Check, run_turn
from medra.harness.manifest import AgentManifest, Effect, effect_of
from medra.harness.runs import ID, RunError, Runs
from medra.providers.fallback import Route
from medra.settings import Settings
from medra.tools.registry import INCOGNITO, ToolEntry

log = logging.getLogger("medra")

FENCE_START = "```openui-lang"


class PageRequest(BaseModel):
    # The answer the tap came from, as the log counts its turns (0 is the first message).
    turn: int = Field(ge=0)
    # The page the tap came from, or none when it was tapped in the answer itself.
    parent: str | None = None
    title: str = Field(min_length=1, max_length=200)
    what: str = Field(min_length=1, max_length=2000)
    context: Any = None
    agent: str = "general"
    locale: str | None = None


@dataclass
class Writing:
    """A page being written: its events so far, and a way to wait for the next one."""

    events: list[dict[str, Any]] = field(default_factory=list)
    changed: asyncio.Condition = field(default_factory=asyncio.Condition)
    task: asyncio.Task | None = None
    done: bool = False


def page_id(turn: int, parent: str | None, title: str, what: str, context: Any) -> str:
    """The same tap gives the same id: the cache key is (where it was tapped, what it asks for)."""
    key = json.dumps([turn, parent, title.strip(), what.strip(), context], ensure_ascii=False, sort_keys=True)
    return "p" + hashlib.sha256(key.encode()).hexdigest()[:16]


def screen_of(text: str) -> str:
    """The whole answer as the model wrote it: its words and its screen, so the page sees what the person saw."""
    return text.strip()


class Pages:
    """The pages of every conversation: kept on disk, written once, followed while they are written."""

    def __init__(self, settings: Settings, runs: Runs) -> None:
        self.settings = settings
        self.runs = runs
        self._writing: dict[tuple[str, str], Writing] = {}

    def _folder(self, conversation: str) -> Path:
        if not ID.match(conversation):
            raise RunError("that is not a conversation id")
        return self.settings.conversations_dir / conversation / "pages"

    def get(self, conversation: str, page: str) -> dict[str, Any] | None:
        if not ID.match(page):
            return None
        path = self._folder(conversation) / f"{page}.json"
        try:
            return json.loads(path.read_text()) if path.exists() else None
        except (OSError, json.JSONDecodeError):
            return None

    def listing(self, conversation: str) -> list[dict[str, Any]]:
        """Every page of the conversation, oldest first, without their text."""
        folder = self._folder(conversation)
        rows = []
        for path in folder.glob("*.json") if folder.exists() else []:
            try:
                page = json.loads(path.read_text())
            except (OSError, json.JSONDecodeError):
                continue
            rows.append({k: v for k, v in page.items() if k != "text"})
        return sorted(rows, key=lambda r: r.get("created", 0))

    def _keep(self, conversation: str, page: dict[str, Any]) -> None:
        folder = self._folder(conversation)
        folder.mkdir(parents=True, exist_ok=True)
        tmp = folder / f".{page['id']}.tmp"
        tmp.write_text(json.dumps(page, ensure_ascii=False, indent=1))
        tmp.replace(folder / f"{page['id']}.json")

    def answer(self, conversation: str, turn: int) -> tuple[str, str] | None:
        """What the person said in turn [turn] and the answer that closed it, from the log."""
        at = -1
        said: str | None = None
        for event in self.runs.events(conversation):
            if event["type"] == "message":
                at += 1
                said = event["text"] if at == turn else None
            elif event["type"] == "done" and at == turn and said is not None:
                return said, event["text"]
        return None

    def chain(self, conversation: str, parent: str | None, most: int) -> list[dict[str, Any]]:
        """The pages this one is opened from, nearest first, at most [most]."""
        out: list[dict[str, Any]] = []
        seen: set[str] = set()
        while parent and parent not in seen and len(out) < most:
            seen.add(parent)
            page = self.get(conversation, parent)
            if page is None:
                break
            out.append(page)
            parent = page.get("parent")
        return out

    def message(self, request: PageRequest, asked: str, screen: str, earlier: list[dict[str, Any]]) -> str:
        """What the page writer is told: the tap, the screen it came from and the pages before it, oldest first."""
        words = self.settings.prompts
        parts = [words.page.format(title=request.title, what=request.what)]
        if request.context is not None:
            parts.append(words.page_context.format(context=json.dumps(request.context, ensure_ascii=False)))
        parts.append(words.page_asked.format(asked=asked))
        parts.append(words.page_parent.format(screen=screen))
        for page in reversed(earlier):
            screen = screen_of(page.get("text", ""))
            parts.append(words.page_earlier.format(title=page["title"], screen=screen) if page.get("title") else words.page_answer.format(screen=screen))
        return "\n\n".join(parts)

    def writing(self, conversation: str, page: str) -> Writing | None:
        w = self._writing.get((conversation, page))
        return w if w and not w.done else None

    async def open(
        self,
        conversation: str,
        request: PageRequest,
        write: Callable[[str], AsyncIterator[tuple[str, str]]],
        then: Callable[[str], Awaitable[None]] | None = None,
    ) -> tuple[str, bool]:
        """The page for [request]: the one kept when it was written already (True), or one started now (False). [write]
        is given the message and yields (type, text) as the page is written; [then] runs with the page's id once it is
        written whole (the prefetch)."""
        pid = page_id(request.turn, request.parent, request.title, request.what, request.context)
        kept = self.get(conversation, pid)
        if kept and kept.get("state") == "done":
            return pid, True
        if self.writing(conversation, pid):
            return pid, False
        if request.parent is not None and self.get(conversation, request.parent) is None:
            raise RunError("there is no such page to open this from", 404)
        found = self.answer(conversation, request.turn)
        if found is None:
            raise RunError("that answer is not in this conversation, or is still being written", 409)
        asked, answer = found
        # The screen it was tapped in, then up to page_context_depth screens before it, nearest first: the pages it was
        # opened from, and the answer itself when there is room.
        depth = self.settings.page_context_depth
        screens = self.chain(conversation, request.parent, depth + 1)
        if len(screens) < depth + 1:
            screens.append({"title": "", "text": answer})
        message = self.message(request, asked, screen_of(screens[0].get("text", "")), screens[1:])
        page = {
            "id": pid,
            "turn": request.turn,
            "parent": request.parent,
            "title": request.title,
            "what": request.what,
            "context": request.context,
            "state": "writing",
            "created": kept.get("created", time.time()) if kept else time.time(),
            "text": "",
        }
        self._keep(conversation, page)
        w = Writing()
        self._writing[(conversation, pid)] = w

        async def go() -> None:
            text = ""
            ended: dict[str, Any] | None = None
            try:
                async for type_, said in write(message):
                    if type_ == "delta":
                        text += said
                        if len(text) > self.settings.page_max_chars:
                            ended = {"type": "error", "text": self.settings.prompts.server_error, "cause": "too_long"}
                            break
                    elif type_ == "retry":
                        text = ""
                    elif type_ == "done":
                        text = said
                        ended = {"type": "done", "text": said}
                        break
                    await self._emit(w, {"type": type_, "text": said})
            except asyncio.CancelledError:
                ended = {"type": "error", "text": self.settings.prompts.server_error, "cause": "stopped"}
            except Exception:  # a page that fails says so; the cause stays in the server's log
                log.exception("a page failed")
            ended = ended or {"type": "error", "text": self.settings.prompts.server_error}
            self._keep(conversation, {**page, "state": "done" if ended["type"] == "done" else "failed", "text": text})
            w.done = True
            await self._emit(w, {k: v for k, v in ended.items() if k != "cause"})
            self._writing.pop((conversation, pid), None)
            if then is not None and ended["type"] == "done":
                try:
                    await then(pid)
                except Exception:
                    log.exception("prefetching pages failed")

        w.task = asyncio.create_task(go())
        if request.parent is None and not kept:
            # The quiet line under the answer that opens it again: once, the first time it is opened.
            await self.runs.append(conversation, "opened", json.dumps({"turn": request.turn, "page": pid, "title": request.title}, ensure_ascii=False))
        return pid, False

    async def _emit(self, w: Writing, event: dict[str, Any]) -> None:
        async with w.changed:
            w.events.append(event)
            w.changed.notify_all()

    async def follow(self, conversation: str, pid: str) -> AsyncIterator[dict[str, Any]]:
        """The page's events: those of the writing going on, from the start, then each new one; or the kept page as one
        `done` (an `error` when it failed)."""
        w = self._writing.get((conversation, pid))
        if w is not None:
            seen = 0
            while True:
                async with w.changed:
                    while len(w.events) <= seen:
                        await w.changed.wait()
                    fresh = w.events[seen:]
                seen += len(fresh)
                for event in fresh:
                    yield event
                if fresh and fresh[-1]["type"] in ("done", "error"):
                    return
        page = self.get(conversation, pid)
        if page is None:
            return
        if page.get("state") == "done":
            yield {"type": "done", "text": page.get("text", "")}
        else:
            yield {"type": "error", "text": self.settings.prompts.server_error}


def read_only(tools: dict[str, ToolEntry] | None) -> dict[str, ToolEntry]:
    """The tools a page may use: those that only read. Whether the agent may use each is decided as for any call."""
    return {name: e for name, e in (tools or {}).items() if effect_of(e.tool) is Effect.READ}


def opens_in(read: Callable[[str], dict | None] | None, text: str) -> list[dict[str, Any]]:
    """The pages a written page can open, in order, as the reader finds them (`opens`), with literal arguments."""
    from medra.check import FENCE

    block = FENCE.search(text)
    verdict = read(block.group(1)) if read and block else None
    return [o for o in (verdict or {}).get("opens") or [] if isinstance(o, dict) and isinstance(o.get("title"), str) and isinstance(o.get("what"), str)]


def add_page_routes(
    app: FastAPI,
    settings: Settings,
    pages: Pages,
    agent_for: Callable[[str], AgentManifest],
    route_for: Callable[[AgentManifest], Route],
    check: Check | None,
    tools: dict[str, ToolEntry] | None,
    authorize: Callable[..., Any],
    reader: Callable[[str], dict | None] | None = None,
) -> None:
    def require() -> None:
        if not settings.pages_enabled:
            raise HTTPException(404, "pages are turned off")

    def stream(conversation: str, pid: str, cached: bool, title: str) -> StreamingResponse:
        async def events():
            head = {"type": "page", "text": json.dumps({"id": pid, "title": title, "cached": cached}, ensure_ascii=False)}
            yield f"data: {json.dumps(head, ensure_ascii=False)}\n\n"
            async for event in pages.follow(conversation, pid):
                yield f"data: {json.dumps(event, ensure_ascii=False)}\n\n"

        return StreamingResponse(events(), media_type="text/event-stream")

    def writer(conversation: str, request: PageRequest, agent: AgentManifest):
        provider = route_for(agent)
        readable = read_only(tools)
        limited = settings.model_copy(update={"max_tool_rounds": settings.page_tool_rounds})

        async def write(message: str):
            # A page of an incognito conversation leaves no mark of the notes it read (medra/incognito.py).
            if (settings.conversations_dir / conversation / "incognito").exists():
                INCOGNITO.set(True)
            async for event in run_turn(agent, limited, provider, [], message, check, request.locale, readable, None, role="page"):
                yield event.type, event.text

        return write

    def prefetch(conversation: str, request: PageRequest, agent: AgentManifest) -> Callable[[str], Awaitable[None]] | None:
        """Once a page is written, the first page_prefetch pages it can open are written ahead, one after another, with no
        prefetch of their own. A prefetched page is the same page a tap would get: it is kept under the same id."""
        if not settings.page_prefetch or reader is None:
            return None

        async def ahead(pid: str) -> None:
            kept = pages.get(conversation, pid)
            for o in opens_in(reader, (kept or {}).get("text", ""))[: settings.page_prefetch]:
                next_ = PageRequest(turn=request.turn, parent=pid, title=o["title"], what=o["what"], context=o.get("context"), agent=request.agent, locale=request.locale)
                found, cached = await pages.open(conversation, next_, writer(conversation, next_, agent))
                if not cached:
                    async for _ in pages.follow(conversation, found):
                        pass

        return ahead

    @app.post("/conversations/{conversation}/pages", dependencies=[Depends(authorize)])
    async def open_page(conversation: str, request: PageRequest) -> StreamingResponse:
        """Opens the page a tap asks for and streams it as it is written: first `page` ({id, title, cached}), then the
        turn's own events (`delta`, `retry`, `status`) and `done` with the whole text, or `error`. A page already written
        comes back at once from the cache, as `page` and `done`."""
        require()
        try:
            if not pages.runs.exists(conversation):
                raise HTTPException(404, "no such conversation")
            agent = agent_for(request.agent)
            pid, cached = await pages.open(conversation, request, writer(conversation, request, agent), prefetch(conversation, request, agent))
        except RunError as error:
            raise HTTPException(error.status, str(error)) from error
        return stream(conversation, pid, cached, request.title)

    @app.get("/conversations/{conversation}/pages", dependencies=[Depends(authorize)])
    async def list_pages(conversation: str) -> dict[str, list[dict[str, Any]]]:
        """The conversation's pages, oldest first, without their text."""
        require()
        try:
            return {"pages": pages.listing(conversation)}
        except RunError as error:
            raise HTTPException(error.status, str(error)) from error

    @app.get("/conversations/{conversation}/pages/{page}", dependencies=[Depends(authorize)])
    async def read_page(conversation: str, page: str) -> StreamingResponse:
        """A page as it is kept, or as it is being written, in the same stream as when it was opened."""
        require()
        try:
            kept = pages.get(conversation, page)
        except RunError as error:
            raise HTTPException(error.status, str(error)) from error
        if kept is None:
            raise HTTPException(404, "no such page")
        return stream(conversation, page, kept.get("state") == "done", kept.get("title", ""))
