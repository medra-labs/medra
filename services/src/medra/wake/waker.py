"""Waking agents: one scheduler, the events on the server, and a log with the reason for every wake.

A woken routine runs as a turn on the server (harness/runs.py) in its own conversation, with its agent's autonomy, so a tool
that needs the person's permission waits for them as any turn does. Every attempt is logged with what woke it (a slot of
its schedule, an event, the person by hand) and how it ended, skipped ones too, with why.

Restarts: the scheduler writes the slot a routine runs for before it starts the run, so a restart never runs a slot twice,
and the slots missed while the server was down run once, as one wake, if the last of them is recent enough.
"""

import asyncio
import contextvars
import json
import logging
import secrets
from collections import defaultdict
from collections.abc import Awaitable, Callable
from datetime import datetime, time, timedelta
from typing import Any
from zoneinfo import ZoneInfo

from cronsim import CronSim

from medra.harness.agents import first_line
from medra.harness.runs import ENDS, RunError, Runs
from medra.settings import Settings
from medra.wake.routines import Event, EventKind, Routine, RoutineBook, cron_of, route

log = logging.getLogger("medra")

# The routine whose run is going on in this task, so what the run causes is known to come from it (Event.by).
current_routine: contextvars.ContextVar[str | None] = contextvars.ContextVar("current_routine", default=None)

# How a wake ended, or why it did not start.
RUNNING, DONE, ERROR, STOPPED, INTERRUPTED, SKIPPED = "running", "done", "error", "stopped", "interrupted", "skipped"


def due_slot(cron: str, after: datetime, now: datetime, limit: int = 100_000) -> tuple[datetime | None, int]:
    """The latest slot of [cron] after [after] and not after [now], and how many slots fell in between (more than one means
    some were missed). None when nothing is due."""
    latest, count = None, 0
    for slot in CronSim(cron, after):
        if slot > now or count >= limit:
            break
        if slot > after:
            latest, count = slot, count + 1
    return latest, count


def quiet(now: datetime, hours: str | None) -> bool:
    """Whether [now] falls in the quiet hours "HH:MM-HH:MM", which may cross midnight."""
    if not hours:
        return False
    start_text, end_text = hours.split("-")
    start = time(*map(int, start_text.split(":")))
    end = time(*map(int, end_text.split(":")))
    at = now.timetz().replace(tzinfo=None)
    if start == end:
        return False
    return start <= at < end if start < end else at >= start or at < end


class WakeLog:
    """Every wake, one JSON line each in [folder]/log.jsonl. A later line with the same id changes the wake (how it ended)."""

    def __init__(self, settings: Settings):
        self.settings = settings
        self.file = settings.wake_dir / "log.jsonl"
        self._written = 0

    def _merged(self) -> dict[str, dict[str, Any]]:
        out: dict[str, dict[str, Any]] = {}
        if not self.file.exists():
            return out
        for line in self.file.read_text().splitlines():
            try:
                row = json.loads(line)
            except json.JSONDecodeError:
                continue
            if isinstance(row, dict) and isinstance(row.get("id"), str):
                out.setdefault(row["id"], {}).update(row)
        return out

    def write(self, row: dict[str, Any]) -> None:
        self.file.parent.mkdir(parents=True, exist_ok=True)
        with self.file.open("a") as out:
            out.write(json.dumps(row, ensure_ascii=False) + "\n")
        self._written += 1
        if self._written >= self.settings.wake_log_keep:
            self._compact()

    def _compact(self) -> None:
        """Keeps the newest wakes, one line each."""
        self._written = 0
        rows = sorted(self._merged().values(), key=lambda r: r.get("at", ""))[-self.settings.wake_log_keep :]
        temporary = self.file.with_suffix(".tmp")
        temporary.write_text("".join(json.dumps(r, ensure_ascii=False) + "\n" for r in rows))
        temporary.replace(self.file)

    def rows(self) -> list[dict[str, Any]]:
        """Every wake, newest first."""
        return sorted(self._merged().values(), key=lambda r: r.get("at", ""), reverse=True)


class Waker:
    """Wakes routines on their schedule, on events and by hand, and keeps the log."""

    def __init__(
        self,
        settings: Settings,
        routines: RoutineBook,
        runs: Runs,
        begin: Callable[[Routine, str, Callable[[], None]], Awaitable[str]],
        active: Callable[[str], bool],
        now: Callable[[], datetime] | None = None,
    ):
        """[begin] starts the routine's turn with a message and a callback for its end, and returns the run's id (it raises
        RunError when it cannot). [active] says whether an agent may work now (it is the person's and not paused)."""
        self.settings = settings
        self.routines = routines
        self.runs = runs
        self.begin = begin
        self.active = active
        self.zone = ZoneInfo(settings.wake_timezone) if settings.wake_timezone else None
        self.now = now or (lambda: datetime.now(self.zone) if self.zone else datetime.now().astimezone())
        self.log = WakeLog(settings)
        self.state_file = settings.wake_dir / "state.json"
        self._last_event: dict[str, datetime] = {}
        self._tasks: set[asyncio.Task] = set()

    # --- the scheduler -------------------------------------------------------------------------------------------

    def _state(self) -> dict[str, str]:
        try:
            found = json.loads(self.state_file.read_text())
        except (OSError, json.JSONDecodeError):
            return {}
        return found if isinstance(found, dict) else {}

    def _save_state(self, state: dict[str, str]) -> None:
        self.state_file.parent.mkdir(parents=True, exist_ok=True)
        temporary = self.state_file.with_suffix(".tmp")
        temporary.write_text(json.dumps(state, indent=2))
        temporary.replace(self.state_file)

    async def tick(self) -> list[dict[str, Any]]:
        """One look at every schedule: each routine with a slot due wakes once, for the latest slot. Returns the wakes."""
        now = self.now()
        state = self._state()
        every = self.routines.every()
        woken: list[dict[str, Any]] = []
        for routine in every:
            if routine.schedule is None or routine.paused:
                continue
            after = routine.since.astimezone(now.tzinfo)
            kept = state.get(routine.id)
            if kept:
                try:
                    after = max(after, datetime.fromisoformat(kept).astimezone(now.tzinfo))
                except ValueError:
                    pass
            slot, count = due_slot(cron_of(routine.schedule), after, now)
            if slot is None or quiet(now, self.settings.wake_quiet_hours):
                # In quiet hours the slot is left due: it runs once when they end.
                continue
            # Written before the run starts, so a restart in the middle never runs this slot again.
            state[routine.id] = slot.isoformat()
            self._save_state(state)
            trigger = {"kind": "time", "slot": slot.isoformat(timespec="minutes"), "missed": count - 1}
            if now - slot > timedelta(hours=self.settings.wake_catch_up_hours):
                woken.append(self._skip(routine, trigger, "missed"))
                continue
            woken.append(await self.wake(routine, trigger))
        known = {r.id for r in every}
        if any(k not in known for k in state):
            # A routine that was deleted leaves no slot behind.
            self._save_state({k: v for k, v in state.items() if k in known})
        return woken

    async def run(self, sleep: Callable[[float], Awaitable[None]] = asyncio.sleep) -> None:
        """The scheduler: a tick now (what was missed while the server was down), then one every `wake_tick_seconds`."""
        while True:
            try:
                await self.tick()
            except Exception:
                log.exception("the routines scheduler failed")
            await sleep(self.settings.wake_tick_seconds)

    # --- events ----------------------------------------------------------------------------------------------------

    def emit(self, kind: EventKind | str, **detail: Any) -> list[Routine]:
        """Something happened on the server. The routines that listen to it wake, each in a task of its own, and the ones
        woken are returned. An event caused by a routine's run wakes nobody (routines.listens)."""
        if not self.settings.wake_enabled:
            return []
        event = Event(kind=EventKind(kind), detail={k: str(v) for k, v in detail.items() if v is not None}, by=current_routine.get())
        now = self.now()
        woken = []
        for routine in route(event, self.routines.every()):
            last = self._last_event.get(routine.id)
            if last is not None and (now - last).total_seconds() < self.settings.wake_event_cooldown_seconds:
                continue
            self._last_event[routine.id] = now
            woken.append(routine)
            trigger = {"kind": "event", "event": event.kind.value, "detail": event.detail}
            try:
                task = asyncio.get_running_loop().create_task(self.wake(routine, trigger), context=contextvars.Context())
            except RuntimeError:  # no loop: nothing can run now
                continue
            self._tasks.add(task)
            task.add_done_callback(self._tasks.discard)
        return woken

    # --- one wake --------------------------------------------------------------------------------------------------

    def _row(self, routine: Routine, trigger: dict[str, Any]) -> dict[str, Any]:
        return {
            "id": "k" + secrets.token_hex(6),
            "agent": routine.agent,
            "routine": routine.id,
            "name": routine.name,
            "trigger": trigger,
            "at": self.now().isoformat(timespec="seconds"),
            "conversation": routine.conversation,
        }

    def _skip(self, routine: Routine, trigger: dict[str, Any], why: str) -> dict[str, Any]:
        row = {**self._row(routine, trigger), "outcome": SKIPPED, "reason": why}
        self.log.write(row)
        return row

    def woken_today(self, agent: str) -> int:
        """How many times [agent] was woken today by its schedule or events (by hand does not count)."""
        today = self.now().date().isoformat()
        return sum(
            1
            for r in self.log.rows()
            if r.get("agent") == agent and r.get("outcome") != SKIPPED and r.get("trigger", {}).get("kind") != "manual" and str(r.get("at", "")).startswith(today)
        )

    def cap(self, agent: str) -> int:
        return self.settings.wake_max_per_day_by_agent.get(agent, self.settings.wake_max_per_day)

    def why(self, trigger: dict[str, Any]) -> str:
        words = self.settings.prompts
        if trigger["kind"] == "time":
            return words.wake_by_time.format(slot=trigger["slot"][11:16])
        if trigger["kind"] == "event":
            return words.wake_by_event.get(trigger["event"], trigger["event"]).format_map(defaultdict(str, trigger.get("detail", {})))
        return words.wake_by_hand

    async def wake(self, routine: Routine, trigger: dict[str, Any]) -> dict[str, Any]:
        """Wakes [routine] for [trigger] unless something says not now, which is logged as the reason. By hand skips the
        quiet hours and the daily cap: the person asked."""
        by_hand = trigger["kind"] == "manual"
        if not by_hand and not self.settings.wake_enabled:
            return self._skip(routine, trigger, "off")
        if not by_hand and quiet(self.now(), self.settings.wake_quiet_hours):
            return self._skip(routine, trigger, "quiet")
        if not self.active(routine.agent):
            return self._skip(routine, trigger, "agent_paused")
        limit = self.cap(routine.agent)
        if not by_hand and limit and self.woken_today(routine.agent) >= limit:
            return self._skip(routine, trigger, "cap")
        if self.runs.running(routine.conversation):
            return self._skip(routine, trigger, "still_running")
        row = {**self._row(routine, trigger), "outcome": RUNNING}
        self.log.write(row)
        message = self.settings.prompts.wake.format(prompt=routine.prompt, name=routine.name, why=self.why(trigger), time=self.now().strftime("%H:%M"))
        token = current_routine.set(routine.id)
        try:
            run = await self.begin(routine, message, lambda: self._ended(row["id"], routine.conversation))
        except RunError as error:
            self.log.write({"id": row["id"], "outcome": SKIPPED, "reason": "busy" if error.status == 429 else "still_running"})
            return {**row, "outcome": SKIPPED}
        finally:
            current_routine.reset(token)
        self.log.write({"id": row["id"], "run": run})
        return {**row, "run": run}

    def resumed_end(self, conversation: str, run: str) -> None:
        """A wake's run that went on after a restart (harness/resume.py) ended: its row says how, as any wake's does."""
        row = next((r for r in self.log.rows() if r.get("run") == run), None)
        if row is not None:
            self._ended(row["id"], conversation)

    def _ended(self, wake_id: str, conversation: str) -> None:
        try:
            self.log.write({"id": wake_id, **self.result(conversation)})
        except Exception:  # the log must never break a run's end
            log.exception("recording the end of a wake failed")

    def result(self, conversation: str, run: str | None = None) -> dict[str, Any]:
        """How the latest run of [conversation] (or [run]) went: its end, the first line it said and the steps it took."""
        events = self.runs._log(conversation).events
        run = run or next((e["run"] for e in reversed(events) if e["type"] == "message" and e.get("run")), None)
        mine = [e for e in events if e.get("run") == run] if run else []
        end = next((e for e in reversed(mine) if e["type"] in ENDS), None)
        did: list[str] = []
        for e in mine:
            if e["type"] == "status" and e["text"] and e["text"] not in did:
                did.append(e["text"])
        out: dict[str, Any] = {"did": did}
        if end is None:
            out["outcome"] = RUNNING if self.runs.running(conversation) else INTERRUPTED
        else:
            out["outcome"] = {"done": DONE, "error": ERROR, "stopped": STOPPED}[end["type"]]
            out["summary"] = first_line(end["text"], self.settings.report_max_chars) if end["type"] == "done" else ""
            out["ended"] = self.now().isoformat(timespec="seconds")
        return out

    def waiting(self, conversation: str) -> dict[str, Any] | None:
        """The question the routine's run waits on, when it waits for the person."""
        if not self.runs.running(conversation):
            return None
        events = self.runs._log(conversation).events
        answered = set()
        for e in reversed(events):
            if e["type"] == "answered":
                try:
                    answered.add(json.loads(e["text"]).get("id"))
                except (json.JSONDecodeError, AttributeError):
                    pass
            elif e["type"] == "ask":
                try:
                    asked = json.loads(e["text"])
                except json.JSONDecodeError:
                    return None
                return None if asked.get("id") in answered else asked
            elif e["type"] == "message":
                return None
        return None

    # --- reading the log -------------------------------------------------------------------------------------------

    def rows(self, agent: str | None = None, routine: str | None = None, ran: bool = False, hours: float | None = None, limit: int = 100) -> list[dict[str, Any]]:
        """The log, newest first, as it is now: a run still going says whether it waits for the person."""
        since = (self.now() - timedelta(hours=hours)).isoformat() if hours else None
        out = []
        for row in self.log.rows():
            if (agent and row.get("agent") != agent) or (routine and row.get("routine") != routine):
                continue
            if since and str(row.get("at", "")) < since:
                break
            if ran and row.get("outcome") == SKIPPED:
                continue
            if row.get("outcome") == RUNNING:
                try:
                    row = {**row, **self.result(row["conversation"], row.get("run"))}
                except RunError:
                    pass
            if row.get("outcome") == RUNNING:
                asked = self.waiting(row["conversation"])
                if asked:
                    row = {**row, "outcome": "waiting", "question": asked.get("title") or ""}
            out.append(row)
            if len(out) >= limit:
                break
        return out

    def forget(self, routine: Routine) -> None:
        self._last_event.pop(routine.id, None)
