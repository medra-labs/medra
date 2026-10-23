"""Turns that run on the server, like Claude Code's: the phone starts one and watches it, and the turn does not depend on it.

A conversation is a log of events on disk, one JSON line each with a sequence number: `message` (what the person said),
then what the turn sends (`status`, `delta`, `ask`, `answered`, `offer`, `app`, `card`, `retry`) and how it ended (`done`, `error`,
`stopped`). What the person does on the phone about an answer is kept in the same log: an offer made or turned down
(`offer_made`, `offer_declined`) and what they chose in a screen (`chose`: the turn, the group and the label). A tap that
asks the agent is a new `message`, and the screen it came from is not changed. Logs from before that may hold `edited`
(the turn and the screen the model patched in place), which is still the answer the model sees for that turn.
A run is one turn: it starts from a message, runs as a task of its own and appends every event to the log.
A client reads the log from where it left off (`events after N`) and keeps reading while the run goes on, so leaving the
screen, losing the connection or closing the app only means reading again from the last number it saw. The history the
model is given is the log's own: each message with the answer that closed it.
"""

import asyncio
import contextvars
import json
import logging
import re
import secrets
import time
from collections.abc import AsyncIterator, Callable, Coroutine
from dataclasses import dataclass, field
from datetime import datetime
from pathlib import Path
from typing import Any

from medra.providers.base import Message
from medra.providers.failures import cause_of

log = logging.getLogger("medra")

# A conversation's id names its folder, so it is kept to letters, digits, dashes and underscores.
ID = re.compile(r"^[A-Za-z0-9_-]{1,64}$")
# The events that close a run.
ENDS = {"done", "error", "stopped"}


class RunError(Exception):
    def __init__(self, message: str, status: int = 400):
        super().__init__(message)
        self.status = status


@dataclass
class Run:
    id: str
    conversation: str
    task: asyncio.Task | None = None


@dataclass
class Log:
    """One conversation's events, in memory as they are on disk, and a way to wait for the next one."""

    path: Path
    events: list[dict[str, Any]] = field(default_factory=list)
    changed: asyncio.Condition = field(default_factory=asyncio.Condition)

    @property
    def last(self) -> int:
        return self.events[-1]["seq"] if self.events else 0


@dataclass(frozen=True)
class Scope:
    """The run a piece of work belongs to, for work that starts its own run inside it (a sub-agent such as the app
    maker). Its events go into the same conversation's log with their own run id and `parent` set to this run, so a
    client shows them nested under the step that started them."""

    runs: "Runs"
    conversation: str
    run: str

    def child(self) -> "Child":
        return Child(self, "r" + secrets.token_hex(6))


@dataclass(frozen=True)
class Child:
    """A run started inside another one. It writes to its parent's conversation and never closes it: only the parent's
    own events end a turn."""

    scope: Scope
    id: str

    async def emit(self, type_: str, text: str = "") -> dict[str, Any]:
        if type_ in ENDS:
            raise RunError("a run inside another one cannot end the turn")
        return await self.scope.runs.append(self.scope.conversation, type_, text, self.id, parent=self.scope.run)


# The run the current task works for, set while a run's turn goes on. None outside a run (a request to /chat, a test).
CURRENT: contextvars.ContextVar[Scope | None] = contextvars.ContextVar("medra_run", default=None)


# Starts the agent's turn: given the history and the message, it yields (type, text) pairs.
Turn = Callable[[list[Message], str], AsyncIterator[tuple[str, str]]]


class Runs:
    """The conversations kept on this server and the runs going on in them, at most one per conversation."""

    def __init__(self, folder: Path, error_text: str = "Something went wrong.", ping_seconds: float = 15.0, approvals: Any = None, secrets: list[str] | None = None) -> None:
        self.folder = folder
        # What a failure's cause must never show (the providers' keys): it is masked before the cause goes into a log.
        self.secrets = secrets or []
        # Where a question a run puts in its log waits for the person's answer (harness/approvals.py, harness/asking.py).
        self.approvals = approvals
        self.error_text = error_text
        self.ping_seconds = ping_seconds
        self._logs: dict[str, Log] = {}
        self._running: dict[str, Run] = {}
        # Told of every event once it is in a log, such as the titler (harness/titles.py). A listener must not block.
        self.listeners: list[Callable[[str, dict[str, Any]], None]] = []
        # Work that runs beside a conversation's turn and writes into its log when it ends (its title). A client following
        # the log keeps reading until it is over, so what it writes arrives without the client asking again.
        self._side: dict[str, set[asyncio.Task]] = {}
        # What the person said to the run going on in each conversation while it worked (`steer`), in order. Every loop
        # working for the run reads the lines that came since it started, at its next step (harness/steering.py).
        # Each line is {"id", "text", "run", "state"}: `waiting` until a loop reads it, then `read`; `removed` when the person
        # took it back before that. They are kept until the conversation's next run starts.
        self._steers: dict[str, list[dict[str, str]]] = {}
        # True once the server is stopping: a run cut then is left open in its log instead of ending as stopped.
        self.closing = False

    def new_id(self) -> str:
        return f"c{int(time.time() * 1000)}{secrets.token_hex(3)}"

    def _log(self, conversation: str) -> Log:
        if not ID.match(conversation):
            raise RunError("that is not a conversation id")
        found = self._logs.get(conversation)
        if found is None:
            path = self.folder / conversation / "events.jsonl"
            events = []
            if path.exists():
                for line in path.read_text().splitlines():
                    try:
                        events.append(json.loads(line))
                    except json.JSONDecodeError:
                        continue
            found = self._logs[conversation] = Log(path, events)
        return found

    def exists(self, conversation: str) -> bool:
        return bool(self._log(conversation).events)

    def events(self, conversation: str) -> list[dict[str, Any]]:
        return self._log(conversation).events

    def side(self, conversation: str, work: Coroutine[Any, Any, Any]) -> asyncio.Task:
        """Runs [work] beside the conversation's turn: it never holds the turn, and followers of the log wait for it."""
        tasks = self._side.setdefault(conversation, set())

        async def go() -> None:
            try:
                await work
            except Exception:
                log.exception("work beside a turn failed")
            finally:
                tasks.discard(task)
                log_ = self._log(conversation)
                async with log_.changed:
                    log_.changed.notify_all()

        task = asyncio.create_task(go())
        tasks.add(task)
        return task

    def busy(self, conversation: str) -> bool:
        """Whether work beside the turn (Runs.side) still goes on in the conversation."""
        return any(not t.done() for t in self._side.get(conversation, ()))

    async def append(self, conversation: str, type_: str, text: str = "", run: str | None = None, parent: str | None = None, cause: str | None = None, agent: str | None = None) -> dict[str, Any]:
        """Adds one event to the log, on disk first, and wakes whoever reads it. [parent] is set for an event of a run
        started inside another one (Scope.child). [cause] says what failed, for an `error`: the text stays the words the
        person reads, and the cause is for whoever looks into it (providers/failures.py keeps it free of secrets)."""
        log_ = self._log(conversation)
        event = {"seq": log_.last + 1, "type": type_, "text": text, "run": run, "at": datetime.now().astimezone().isoformat(timespec="seconds")}
        if parent:
            event["parent"] = parent
        if cause:
            event["cause"] = cause
        if agent:
            # A message says which agent it was for, so the conversation's list knows whose it is on any phone.
            event["agent"] = agent
        log_.path.parent.mkdir(parents=True, exist_ok=True)
        with log_.path.open("a") as out:
            out.write(json.dumps(event, ensure_ascii=False) + "\n")
        async with log_.changed:
            log_.events.append(event)
            log_.changed.notify_all()
        for listener in list(self.listeners):
            try:
                listener(conversation, event)
            except Exception:
                log.exception("a listener of the log failed")
        return event

    def history(self, conversation: str) -> list[Message]:
        """What the model is given: each message the person sent and the answer that closed its run, when there was one."""
        answers: dict[int, tuple[str, str]] = {}  # by turn: what the person said and the answer, as it is now
        turn = -1
        said: str | None = None
        for event in self._log(conversation).events:
            if event["type"] == "message":
                turn += 1
                said = event["text"]
            elif event["type"] == "done" and said is not None:
                answers[turn] = (said, event["text"])
                said = None
            elif event["type"] == "edited":
                # An older log: the phone kept the screen the model patched after a tap, and that is the answer now.
                edit = self._data(event)
                at, text = edit.get("turn"), edit.get("text")
                if isinstance(at, int) and isinstance(text, str) and at in answers:
                    answers[at] = (answers[at][0], text)
        return [m for _, (q, a) in sorted(answers.items()) for m in ({"role": "user", "content": q}, {"role": "assistant", "content": a})]

    @staticmethod
    def _data(event: dict[str, Any]) -> dict[str, Any]:
        try:
            data = json.loads(event.get("text") or "{}")
        except json.JSONDecodeError:
            return {}
        return data if isinstance(data, dict) else {}

    def running(self, conversation: str) -> Run | None:
        run = self._running.get(conversation)
        return run if run and run.task and not run.task.done() else None

    def count(self) -> int:
        return sum(1 for c in list(self._running) if self.running(c))

    @staticmethod
    def open_run(events: list[dict[str, Any]]) -> tuple[str | None, list[str]]:
        """The last run of a log when it has no end yet, and the questions in it nobody answered."""
        run = next((e.get("run") for e in reversed(events) if e.get("type") == "message" and e.get("run")), None)
        if run is None:
            return None, []
        mine = [e for e in events if e.get("run") == run]
        if any(e.get("type") in ENDS for e in mine):
            return None, []
        asked = [Runs._data(e).get("id") for e in mine if e.get("type") == "ask"]
        answered = {Runs._data(e).get("id") for e in mine if e.get("type") == "answered"}
        return run, [a for a in asked if isinstance(a, str) and a not in answered]

    async def recover(self, text: str) -> list[str]:
        """Closes the runs a restart of the server cut. A run lives in this process, so one that was working, or waiting for
        the person's answer, when the server stopped has no end in its log and nothing will ever answer its question. Each
        open question is closed as `expired` with the reason `restart` (it was not a no), and the run ends with an `error`
        whose cause is `interrupted`, so the conversation, the wake log and the home's block say it stopped and why, and
        nothing waits there forever. A run that waited for a yes is gone on with first (waiting(), harness/resume.py), so it
        is running by then and left alone. Returns the conversations it closed."""
        closed: list[str] = []
        for path in sorted(self.folder.glob("*/events.jsonl")) if self.folder.exists() else []:
            conversation = path.parent.name
            if not ID.match(conversation) or self.running(conversation):
                continue
            run, questions = self.open_run(self._read(path))
            if run is None:
                continue
            for question in questions:
                await self.append(conversation, "answered", json.dumps({"id": question, "allow": False, "expired": "restart"}), run)
            await self.append(conversation, "error", text, run, cause="interrupted")
            closed.append(conversation)
        return closed

    async def start(self, conversation: str, message: str, turn: Turn, seed: list[Message] | None = None, on_end: Callable[[], None] | None = None, agent: str | None = None) -> tuple[Run, int]:
        """Stores the message and starts its run. Returns the run and the number of the event before the message, so a
        client that reads after it sees its own message first. A conversation that is new here may be seeded with the
        history a client kept before turns ran on the server."""
        if self.running(conversation):
            raise RunError("a turn is still running in this conversation", 409)
        # A conversation may hold events before its first message (a file attached first): it is new until it has one.
        said = any(e["type"] == "message" for e in self.events(conversation))
        history = self.history(conversation) if said else list(seed or [])
        if seed and not said:
            # The earlier exchanges are kept as the log's own, so the next turn sees them too.
            for i in range(0, len(seed) - 1, 2):
                await self.append(conversation, "message", seed[i].get("content") or "")
                await self.append(conversation, "done", seed[i + 1].get("content") or "")
        before = self._log(conversation).last
        run = Run("r" + secrets.token_hex(6), conversation)
        self._steers[conversation] = []
        self.clear_checkpoint(conversation)
        await self.append(conversation, "message", message, run.id, agent=agent)
        self._launch(run, lambda: turn(history, message), on_end)
        return run, before

    async def resume(self, conversation: str, run_id: str, events: Callable[[], AsyncIterator[tuple[str, str]]], on_end: Callable[[], None] | None = None) -> Run:
        """Goes on with the run [run_id] a restart cut, under its own id and with no new message: its log continues where it
        stopped, so a client that follows it sees the same run and the same question (harness/resume.py)."""
        if self.running(conversation):
            raise RunError("a turn is still running in this conversation", 409)
        run = Run(run_id, conversation)
        self._steers.setdefault(conversation, [])
        self._launch(run, events, on_end)
        return run

    def _launch(self, run: Run, events: Callable[[], AsyncIterator[tuple[str, str]]], on_end: Callable[[], None] | None) -> None:
        conversation = run.conversation

        async def go() -> None:
            ended = False
            CURRENT.set(Scope(self, conversation, run.id))
            try:
                async for type_, text in events():
                    await self.append(conversation, type_, text, run.id)
                    ended = ended or type_ in ENDS
            except asyncio.CancelledError:
                if self.closing:
                    # Cut by the server stopping, not by the person: the log stays open for the next start (recover, resume).
                    raise
                await asyncio.shield(self.append(conversation, "stopped", "", run.id))
                ended = True
            except Exception as error:  # a run that fails says so in the log, with its cause; the trace stays in the server's log
                log.exception("a run failed")
                await self.append(conversation, "error", self.error_text, run.id, cause=cause_of(error, self.secrets))
                ended = True
            finally:
                if not ended and not self.closing:
                    await self.append(conversation, "error", self.error_text, run.id)
                if on_end and not self.closing:
                    on_end()

        run.task = asyncio.create_task(go())
        self._running[conversation] = run

    def _checkpoint_file(self, conversation: str) -> Path:
        if not ID.match(conversation):
            raise RunError("that is not a conversation id")
        return self.folder / conversation / "pending.json"

    def checkpoint(self, conversation: str, data: dict[str, Any]) -> None:
        """Keeps on disk where the conversation's run waits for the person (harness/resume.py), so a restart can go on from
        there. Written whole or not at all."""
        file = self._checkpoint_file(conversation)
        file.parent.mkdir(parents=True, exist_ok=True)
        fresh = file.with_suffix(".tmp")
        fresh.write_text(json.dumps(data, ensure_ascii=False))
        fresh.replace(file)

    def checkpoint_of(self, conversation: str) -> dict[str, Any] | None:
        try:
            data = json.loads(self._checkpoint_file(conversation).read_text())
        except (OSError, ValueError, RunError):
            return None
        return data if isinstance(data, dict) else None

    def clear_checkpoint(self, conversation: str) -> None:
        try:
            self._checkpoint_file(conversation).unlink(missing_ok=True)
        except (OSError, RunError):
            pass

    def waiting(self) -> list[tuple[str, dict[str, Any]]]:
        """The runs a restart cut while they waited for the person, with where each one waited: a run with no end in its
        log, a checkpoint of that same run, and the question it kept still unanswered there. Anything else is closed by
        recover()."""
        found: list[tuple[str, dict[str, Any]]] = []
        for path in sorted(self.folder.glob("*/pending.json")) if self.folder.exists() else []:
            conversation = path.parent.name
            if not ID.match(conversation) or self.running(conversation):
                continue
            saved = self.checkpoint_of(conversation)
            run, questions = self.open_run(self._read(path.parent / "events.jsonl"))
            if saved is None or run is None or saved.get("run") != run or saved.get("question") not in questions:
                self.clear_checkpoint(conversation)
                continue
            found.append((conversation, saved))
        return found

    @staticmethod
    def _read(path: Path) -> list[dict[str, Any]]:
        """A log read apart from the cache, so looking over every conversation does not keep them all in memory."""
        events = []
        try:
            lines = path.read_text().splitlines()
        except OSError:
            return events
        for line in lines:
            try:
                events.append(json.loads(line))
            except json.JSONDecodeError:
                continue
        return events

    def steers(self, conversation: str) -> list[dict[str, str]]:
        """The steering lines the run going on in the conversation was given so far, oldest first, without the ones taken back."""
        return [line for line in self._steers.get(conversation, []) if line["state"] != "removed"]

    def unread_steers(self, conversation: str) -> list[dict[str, str]]:
        return [line for line in self._steers.get(conversation, []) if line["state"] == "waiting"]

    def mark_read(self, conversation: str, ids: list[str]) -> None:
        for line in self._steers.get(conversation, []):
            if line["id"] in ids and line["state"] == "waiting":
                line["state"] = "read"

    async def steer(self, conversation: str, text: str) -> dict[str, Any]:
        """The person nudges the run going on in the conversation: the line goes into the log (`steer`, under the run, with
        its id) and reaches the loops working for it at their next step. A conversation with nothing running is a 409."""
        run = self.running(conversation)
        if run is None:
            raise RunError("nothing is running in this conversation", 409)
        line = {"id": "s" + secrets.token_hex(5), "text": text, "run": run.id, "state": "waiting"}
        self._steers.setdefault(conversation, []).append(line)
        event = await self.append(conversation, "steer", json.dumps({"id": line["id"], "text": text}, ensure_ascii=False), run.id)
        return {**event, "id": line["id"]}

    async def unsteer(self, conversation: str, steer_id: str) -> None:
        """Takes back a steering line no loop has read yet (`steer_removed` in the log). One already read is a 409: it reached the agent."""
        line = next((x for x in self._steers.get(conversation, []) if x["id"] == steer_id), None)
        if line is None or line["state"] == "removed":
            raise RunError("there is no such line waiting", 404)
        if line["state"] == "read":
            raise RunError("the agent has already read it", 409)
        line["state"] = "removed"
        await self.append(conversation, "steer_removed", json.dumps({"id": steer_id}), line["run"])

    async def stop(self, conversation: str) -> bool:
        """Stops the run going on in the conversation. False when none is."""
        run = self.running(conversation)
        if run is None or run.task is None:
            return False
        run.task.cancel()
        try:
            await run.task
        except asyncio.CancelledError:
            pass
        return True

    async def follow(self, conversation: str, after: int, keep: bool = True) -> AsyncIterator[dict[str, Any]]:
        """The events after number [after], and then, while a run goes on (and [keep]), each new one as it comes. It
        ends once nothing runs and every event has been given."""
        log_ = self._log(conversation)
        seen = after
        while True:
            fresh = [e for e in log_.events if e["seq"] > seen]
            for event in fresh:
                seen = event["seq"]
                yield event
            if fresh and fresh[-1]["type"] in ENDS and log_.last <= seen and not self.busy(conversation):
                return
            if not keep or (self.running(conversation) is None and not self.busy(conversation)):
                # A last look: the run may have written its end just now.
                if not [e for e in log_.events if e["seq"] > seen]:
                    return
                continue
            async with log_.changed:
                # Checked again under the lock: what ended since then has already told the waiters, so this would wait for nothing.
                if log_.last <= seen and (self.running(conversation) is not None or self.busy(conversation)):
                    try:
                        await asyncio.wait_for(log_.changed.wait(), self.ping_seconds)
                    except TimeoutError:
                        # Nothing new for a while: a ping keeps the connection open through proxies and tells the client the run lives.
                        yield {"seq": seen, "type": "ping", "text": "", "run": None}
