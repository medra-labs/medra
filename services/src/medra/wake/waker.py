"""Waking agents: one scheduler, the events on the server, and a log with the reason for every wake.

A woken routine runs as a turn on the server (harness/runs.py) in its own conversation, with its agent's autonomy, so a tool
that needs the person's permission waits for them as any turn does. Every attempt is logged with what woke it (a slot of
its schedule, an event, the person by hand) and how it ended, skipped ones too, with why.

Restarts: the scheduler writes the slot a routine runs for before it starts the run, so a restart never runs a slot twice,
and the slots missed while the server was down run once, as one wake, if the last of them is recent enough.

A routine with fixed steps (medra/steps.py) is the same wake: the gate decides it as `routine_steps` (no daily cap, a short
catch-up window, quiet hours unless it says `quiet: ignore`), the steps run on the server in a task of their own, and its
model turn, when it has one, runs beside them and never holds them up. Its wake row says each step as it ends.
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

from medra.atomic import append_line, write_atomic
from medra.harness.agents import first_line
from medra.harness.runs import ENDS, RunError, Runs
from medra.schedule import missed
from medra.settings import Settings
from medra.steps import DONE as STEPS_DONE
from medra.steps import FAILED as STEPS_FAILED
from medra.steps import PREPARING, StepRunner
from medra.wake.gate import BY_PERSON, Because, Facts, Gate, Kind, Then, Verdict
from medra.wake.routines import Event, EventKind, Routine, RoutineBook, RoutineError, cron_of, held, route
from medra.wake.triggers import TRIGGERS, Sources, slots_of, triggers_of
from medra.wake.triggers import due as latest_due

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
        append_line(self.file, json.dumps(row, ensure_ascii=False))
        self._written += 1
        if self._written >= self.settings.wake_log_keep:
            self._compact()

    def _compact(self) -> None:
        """Keeps the newest wakes, one line each."""
        self._written = 0
        rows = sorted(self._merged().values(), key=lambda r: r.get("at", ""))[-self.settings.wake_log_keep :]
        write_atomic(self.file, "".join(json.dumps(r, ensure_ascii=False) + "\n" for r in rows))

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
        gate: Gate | None = None,
        steps: StepRunner | None = None,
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
        # Every decision on waking goes through the gate (wake/gate.py), which logs it with what was known then.
        self.gate = gate or Gate(settings, self.now)
        self.gate.wakes = self.gate.wakes or self.log.rows
        self.gate.runs = self.gate.runs or runs
        # The decision of each routine's run going on now, for what the run produces (Event.by).
        self._deciding: dict[str, str] = {}
        # Runs a routine's fixed steps (medra/steps.py); the server gives it the registry and the agents' permissions.
        self.steps = steps or StepRunner(settings, lambda: {}, now=self.now)
        # The routines whose steps run now.
        self._stepping: set[str] = set()
        # What a moment or a calendar trigger reads to know when it falls (wake/triggers.py); the server gives them.
        self.sources = Sources(sun=lambda: (settings.routines.sun.latitude, settings.routines.sun.longitude) if settings.routines.sun.latitude is not None and settings.routines.sun.longitude is not None else None)

    # --- the scheduler -------------------------------------------------------------------------------------------

    def _state(self) -> dict[str, str]:
        try:
            found = json.loads(self.state_file.read_text())
        except (OSError, json.JSONDecodeError):
            return {}
        return found if isinstance(found, dict) else {}

    def _save_state(self, state: dict[str, str]) -> None:
        write_atomic(self.state_file, json.dumps(state, indent=2))

    async def tick(self) -> list[dict[str, Any]]:
        """One look at every schedule: each routine with a slot due wakes once, for the latest slot. Returns the wakes."""
        now = self.now()
        state = self._state()
        every = self.routines.every()
        woken: list[dict[str, Any]] = []
        for routine in every:
            if routine.paused:
                continue
            after = routine.since.astimezone(now.tzinfo)
            kept = state.get(routine.id)
            if kept:
                try:
                    after = max(after, datetime.fromisoformat(kept).astimezone(now.tzinfo))
                except ValueError:
                    pass
            found = self.due(routine, after, now)
            if found is None:
                continue
            slot, count, by, given = found
            trigger: dict[str, Any] = {"kind": "time", "slot": slot.isoformat(timespec="minutes"), "missed": count - 1}
            if by != "time":
                # A moment or a calendar event: which kind, and what it gives a step ({{trigger.*}}).
                trigger.update(by=by, detail={k: v for k, v in given.items() if k != "slot"})
            row = self._row(routine, trigger)
            verdict = self.consider(routine, trigger, row, missed=missed(self.settings, job_of(routine), now, slot, shorter(routine)))
            if verdict.then is Then.HOLD:
                # In quiet hours the slot is left due: it runs once when they end.
                continue
            # Written before the run starts, so a restart in the middle never runs this slot again.
            state[routine.id] = slot.isoformat()
            self._save_state(state)
            woken.append(await self._act(routine, trigger, row, verdict))
        known = {r.id for r in every}
        if any(k not in known for k in state):
            # A routine that was deleted leaves no slot behind.
            self._save_state({k: v for k, v in state.items() if k in known})
        return woken

    def due(self, routine: Routine, after: datetime, now: datetime) -> tuple[datetime, int, str, dict[str, str]] | None:
        """The latest slot of any of [routine]'s scheduled triggers (wake/triggers.py) after [after] and not after [now]: the
        slot, how many fell in between, the trigger's kind and what it gives a step. A time reads its cron, as before; a moment
        or a calendar event reads its source back to `routines.look_back_hours`."""
        start = max(after, now - timedelta(hours=self.settings.routines.look_back_hours))
        best: tuple[datetime, int, str, dict[str, str]] | None = None
        for trigger in triggers_of(routine):
            if not TRIGGERS[trigger.kind].scheduled:
                continue
            if trigger.kind == "time" and trigger.schedule is not None:
                slot, count = due_slot(cron_of(trigger.schedule), after, now)
                given: dict[str, str] = {}
            else:
                slot, count, given = latest_due(slots_of(trigger, self.sources, start, now))
            if slot is None:
                continue
            total = count + (best[1] if best else 0)
            if best is None or slot > best[0]:
                best = (slot, total, trigger.kind, given)
            else:
                best = (best[0], total, best[2], best[3])
        return best

    async def run(self, sleep: Callable[[float], Awaitable[None]] = asyncio.sleep) -> None:
        """The scheduler: a tick now (what was missed while the server was down), then one every `wake_tick_seconds`."""
        while True:
            try:
                await self.tick()
            except Exception:
                log.exception("the routines scheduler failed")
            try:
                self.gate.settle()
            except Exception:
                log.exception("settling the outcomes of the decisions failed")
            try:
                self.gate.fit_model()
            except Exception:
                log.exception("fitting the wake model failed")
            await sleep(self.settings.wake_tick_seconds)

    # --- events ----------------------------------------------------------------------------------------------------

    def emit(self, kind: EventKind | str, routing: Any = None, **detail: Any) -> list[Routine]:
        """Something happened on the server. The routines that listen to it wake, each in a task of its own, and the ones
        woken are returned. An event caused by a routine's run wakes nobody (routines.listens). [routing] is the router's
        answer for a routed event (wake/router.py, Routing): its agents, and its scores for the gate's log."""
        routed = list(routing.agents) if routing is not None else None
        event = Event(kind=EventKind(kind), detail={k: str(v) for k, v in detail.items() if v is not None}, by=current_routine.get(), routed=routed)
        if event.by is not None:
            # What a routine's run causes is what it produced (its decision's outcome), and wakes nobody.
            produced = {EventKind.NOTE_WRITTEN: "note", EventKind.APP_ENTRY: "changed", EventKind.LIVE_APP_REFRESHED: "changed"}.get(event.kind)
            if produced:
                self.gate.produced(self._deciding.get(event.by), produced)
            return []
        now = self.now()
        woken = []
        for routine in route(event, self.routines.every()):
            last = self._last_event.get(routine.id)
            cooling = last is not None and (now - last).total_seconds() < self.settings.wake_event_cooldown_seconds
            trigger = {"kind": "event", "event": event.kind.value, "detail": event.detail, **({"routing": routing.context()} if routing is not None else {})}
            try:
                loop = asyncio.get_running_loop()
            except RuntimeError:  # no loop: nothing can run now
                loop = None
            row = self._row(routine, trigger)
            # Decided now, and its row written now, so a burst for two routines of one agent counts the first in the cap.
            verdict = self.consider(routine, trigger, row, cooling=cooling, occasion=last.isoformat() if cooling and last else now.date().isoformat())
            if verdict.then is Then.DROP:
                continue
            self._last_event[routine.id] = now
            woken.append(routine)
            if loop is None:
                continue
            if verdict.then is not Then.GO:
                self._skip_row(row, verdict)
                continue
            row = self._running(row, verdict)
            task = loop.create_task(self._start(routine, row), context=contextvars.Context())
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

    def woken_today(self, agent: str) -> int:
        """How many times [agent] was woken today by its schedule or events (by hand does not count)."""
        today = self.now().date().isoformat()
        return sum(
            1
            for r in self.log.rows()
            if r.get("agent") == agent and r.get("outcome") != SKIPPED and r.get("trigger", {}).get("kind") not in BY_PERSON and str(r.get("at", "")).startswith(today)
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
        quiet hours and the daily cap: the person asked. The gate decides (wake/gate.py). A proposed or paused routine is
        skipped before it unless the person asked (routines.held), and the log says which."""
        row = self._row(routine, trigger)
        if (why := held(routine, trigger["kind"])) is not None:
            out = {**row, "outcome": SKIPPED, "reason": why}
            self.log.write(out)
            return out
        verdict = self.consider(routine, trigger, row)
        return await self._act(routine, trigger, row, verdict)

    def consider(self, routine: Routine, trigger: dict[str, Any], row: dict[str, Any], cooling: bool = False, missed: bool = False, occasion: str | None = None) -> Verdict:
        """The gate's decision on waking [routine] for [trigger] now, with what the rules look at."""
        kind = {"time": Kind.ROUTINE_TIME, "event": Kind.ROUTINE_EVENT}.get(trigger["kind"], Kind.ROUTINE_MANUAL)
        because = {"time": Because.SCHEDULE, "event": Because.EVENT, "app": Because.APP}.get(trigger["kind"], Because.HAND)
        steps = bool(routine.steps)
        if steps and kind is not Kind.ROUTINE_MANUAL:
            kind = Kind.ROUTINE_STEPS
        now = self.now()
        facts = Facts(
            enabled=self.settings.wake_enabled and (not steps or self.settings.steps.on),
            quiet=quiet(now, self.settings.wake_quiet_hours) and not (steps and routine.quiet == "ignore"),
            quiet_hours=self.settings.wake_quiet_hours,
            cooling=cooling,
            missed=missed,
            active=self.active(routine.agent),
            count_today=self.woken_today(routine.agent),
            cap=self.cap(routine.agent),
            running=bool(self.runs.running(routine.conversation)) or routine.id in self._stepping,
        )
        if kind in (Kind.ROUTINE_TIME, Kind.ROUTINE_STEPS) and trigger["kind"] == "time" and occasion is None:
            occasion = str(trigger.get("slot"))
        context = {"routine": routine.id, "wake": row["id"], "conversation": routine.conversation, "slot": trigger.get("slot"), "event": trigger.get("event"), "detail": trigger.get("detail") or None}
        if trigger.get("routing"):
            # The router's scores, so the log says why this agent got the event (wake/router.py).
            context["routing"] = trigger["routing"]
        return self.gate.decide(kind, facts, agent=routine.agent, subject=routine.id, because=because, occasion=occasion, context=context)

    async def _act(self, routine: Routine, trigger: dict[str, Any], row: dict[str, Any], verdict: Verdict) -> dict[str, Any]:
        """Does what the gate decided: starts the run, or logs why not."""
        if not verdict.go:
            return self._skip_row(row, verdict)
        return await self._start(routine, self._running(row, verdict))

    def _skip_row(self, row: dict[str, Any], verdict: Verdict) -> dict[str, Any]:
        out = {**row, "outcome": SKIPPED, "reason": str(verdict.rule), **({"decision": verdict.id} if verdict.id else {})}
        self.log.write(out)
        return out

    def _running(self, row: dict[str, Any], verdict: Verdict) -> dict[str, Any]:
        out = {**row, "outcome": RUNNING, **({"decision": verdict.id} if verdict.id else {})}
        self.log.write(out)
        return out

    async def _start(self, routine: Routine, row: dict[str, Any]) -> dict[str, Any]:
        """Starts the routine's run for its [row], already written as running."""
        if routine.steps:
            return self._start_steps(routine, row)
        message = self.settings.prompts.wake.format(prompt=routine.prompt, name=routine.name, why=self.why(row["trigger"]), time=self.now().strftime("%H:%M"))
        token = current_routine.set(routine.id)
        if row.get("decision"):
            self._deciding[routine.id] = row["decision"]

        def ended() -> None:
            if self._deciding.get(routine.id) == row.get("decision"):
                self._deciding.pop(routine.id, None)
            self._ended(row["id"], routine.conversation)

        try:
            run = await self.begin(routine, message, ended)
        except RunError as error:
            self.log.write({"id": row["id"], "outcome": SKIPPED, "reason": "busy" if error.status == 429 else "still_running"})
            return {**row, "outcome": SKIPPED}
        finally:
            current_routine.reset(token)
        self.log.write({"id": row["id"], "run": run})
        return {**row, "run": run}

    # --- fixed steps -----------------------------------------------------------------------------------------------

    def _start_steps(self, routine: Routine, row: dict[str, Any]) -> dict[str, Any]:
        """Starts the routine's steps in a task of their own, and its model turn beside them."""
        if not self.settings.steps.on:
            # By hand while the steps are off: the gate let the person through, the feature does not.
            self.log.write({"id": row["id"], "outcome": SKIPPED, "reason": "off"})
            return {**row, "outcome": SKIPPED, "reason": "off"}
        slot = None
        if row["trigger"].get("slot"):
            try:
                slot = datetime.fromisoformat(row["trigger"]["slot"])
            except ValueError:
                slot = None
        run = self.steps.open(routine, row["id"], slot or self.now(), slot)
        self.log.write({"id": row["id"], "steps_run": run["id"]})
        self._launch(routine, run, row, prepare=True)
        return {**row, "steps_run": run["id"]}

    def _launch(self, routine: Routine, run: dict[str, Any], row: dict[str, Any], prepare: bool) -> None:
        self._stepping.add(routine.id)
        task = asyncio.get_running_loop().create_task(self._steps(routine, run, row, prepare), context=contextvars.Context())
        self._tasks.add(task)
        task.add_done_callback(self._tasks.discard)

    async def _steps(self, routine: Routine, run: dict[str, Any], row: dict[str, Any], prepare: bool) -> dict[str, Any]:
        helper = asyncio.create_task(self._prepare(routine, run, row)) if prepare and turn_prompt(routine) else None
        try:
            done = await self.steps.run(routine, run, lambda r: self.log.write({"id": row["id"], **said_by(r)}))
            self.log.write({"id": row["id"], **said_by(done), **ended_as(done), "ended": self.now().isoformat(timespec="seconds")})
            return done
        finally:
            self._stepping.discard(routine.id)
            if helper is not None and not helper.done():
                # The turn never started (its offset is past the steps' end): nothing waits for it now.
                helper.cancel()

    async def _prepare(self, routine: Routine, run: dict[str, Any], row: dict[str, Any]) -> None:
        """The routine's model turn beside its steps. With `prepare` it keeps its text with routine_prepare under the key a
        step waits for; a turn that cannot start, or ends without it, leaves the step its default at once."""
        offset = routine.prepare.at_offset_min if routine.prepare and routine.prepare.at_offset_min is not None else self.settings.steps.prepare_offset_minutes
        if offset:
            await self.steps.sleep(offset * 60)
        prompt = turn_prompt(routine) or ""
        at = self.now().strftime("%H:%M")
        if routine.prepare is not None:
            message = self.settings.prompts.wake_prepare.format(prompt=prompt, name=routine.name, time=at, key=routine.prepare.key)
            preparing = PREPARING.set((routine.id, run["id"], routine.prepare.key))
        else:
            message = self.settings.prompts.wake.format(prompt=prompt, name=routine.name, why=self.why(row["trigger"]), time=at)
            preparing = None
        token = current_routine.set(routine.id)

        def ended() -> None:
            try:
                self.steps.store.keep_prepared(run["id"], ended=True)
            except OSError:
                log.exception("marking the routine's prepared text as ended failed")

        try:
            model_run = await self.begin(routine.model_copy(update={"prompt": prompt}), message, ended)
        except RunError as error:
            ended()
            self.log.write({"id": row["id"], "prepare": "busy" if error.status == 429 else "not_started"})
            return
        finally:
            current_routine.reset(token)
            if preparing is not None:
                PREPARING.reset(preparing)
        self.log.write({"id": row["id"], "prepare_run": model_run})

    async def recover_steps(self) -> list[str]:
        """At start: every run of steps a stop left running goes on, when its step may be done again and the routine's
        window is still open, or closes as interrupted with its fallback (medra/steps.py). Returns the runs that go on."""
        now = self.now()
        going = []
        for run in self.steps.cut():
            try:
                routine: Routine | None = self.routines.get(str(run.get("agent")), str(run.get("routine")))
            except RoutineError:
                routine = None
            try:
                slot = datetime.fromisoformat(str(run.get("slot")))
                inside = routine is not None and not missed(self.settings, "steps", now, slot, shorter(routine))
            except (TypeError, ValueError):
                inside = False
            # The model turn is not made again: a step that waits on its text takes its default.
            self.steps.store.keep_prepared(run["id"], ended=True)
            row = next((r for r in self.log.rows() if r.get("id") == run.get("wake")), None) or {"id": run.get("wake") or "k" + secrets.token_hex(6), "trigger": {"kind": "time"}}
            if routine is not None and self.steps.after_cut(routine, run, inside):
                self.log.write({"id": row["id"], "outcome": RUNNING, "resumed": int(run.get("resumed") or 0)})
                self._launch(routine, run, row, prepare=False)
                going.append(run["id"])
            else:
                if routine is None:
                    self.steps.after_cut(None, run, False)
                self.log.write({"id": row["id"], **said_by(run), **ended_as(run), "ended": now.isoformat(timespec="seconds")})
        return going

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
            if row.get("outcome") == RUNNING and not row.get("steps_run"):
                try:
                    row = {**row, **self.result(row["conversation"], row.get("run"))}
                except RunError:
                    pass
            if row.get("outcome") == RUNNING and not row.get("steps_run"):
                asked = self.waiting(row["conversation"])
                if asked:
                    row = {**row, "outcome": "waiting", "question": asked.get("title") or ""}
            out.append(row)
            if len(out) >= limit:
                break
        return out

    def forget(self, routine: Routine) -> None:
        self._last_event.pop(routine.id, None)


def job_of(routine: Routine) -> str:
    """The job in medra/schedule.py whose catch-up window a routine's slot keeps: fixed steps keep a short one."""
    return "steps" if routine.steps else "routines"


def shorter(routine: Routine) -> timedelta | None:
    return timedelta(minutes=routine.catch_up_minutes) if routine.catch_up_minutes is not None else None


def turn_prompt(routine: Routine) -> str | None:
    """What the model turn of a routine is told: its prepare's own prompt, or the routine's."""
    return (routine.prepare.prompt if routine.prepare else None) or routine.prompt


def said_by(run: dict[str, Any]) -> dict[str, Any]:
    """A run of steps as its wake row says it: one line per step done, from each tool's own words, and the steps that
    failed with why."""
    did = [r["line"] for r in run.get("steps", []) if r.get("status") == STEPS_DONE and r.get("kind") != "wait"]
    failed = [{"line": r["line"], "error": r.get("error") or r.get("status")} for r in run.get("steps", []) if r.get("status") in (STEPS_FAILED, INTERRUPTED)]
    return {"did": did, "failed": failed}


def ended_as(run: dict[str, Any]) -> dict[str, Any]:
    outcome = {STEPS_DONE: DONE, STEPS_FAILED: ERROR, INTERRUPTED: INTERRUPTED}.get(str(run.get("state")), RUNNING)
    failed = said_by(run)["failed"]
    return {"outcome": outcome, "summary": f"{failed[0]['line']}: {failed[0]['error']}" if failed else ""}
