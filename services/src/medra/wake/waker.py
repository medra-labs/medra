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
from medra.wake.facts import Checked, FactReader, UnknownBook, evaluate
from medra.wake.admit import NEEDS_ACCESS, admit
from medra.wake.gate import BY_PERSON, Because, Facts, Gate, Kind, Rule, Then, Verdict, rules
from medra.wake.routines import Event, EventKind, Routine, RoutineBook, RoutineError, cron_of, held, route
from medra.wake.triggers import TRIGGERS, Sources, slots_of, triggers_of
from medra.wake.triggers import due as latest_due
from medra.wake.turn import TURN, TurnScope, is_silent, message, run_data, streak, thinks
from medra.wake.fill import window_for
from medra.wake.reads import ReadWorld, read_all

log = logging.getLogger("medra")

# The routine whose run is going on in this task, so what the run causes is known to come from it (Event.by).
current_routine: contextvars.ContextVar[str | None] = contextvars.ContextVar("current_routine", default=None)

# How a wake ended, or why it did not start.
RUNNING, DONE, ERROR, STOPPED, INTERRUPTED, SKIPPED = "running", "done", "error", "stopped", "interrupted", "skipped"
OUTSIDE_WINDOW = "outside_window"  # a filling routine woken outside the window its fill belongs to (wake/fill.py)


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
        # Reads the facts a routine checks (wake/facts.py); the server gives it its sources. With none, a check is unknown.
        self.facts: FactReader | None = FactReader(settings, self.now, wakes=self.log.rows)
        # The one rule for a fact a routine could not read, and how the person is told (the server sends a notice).
        self.unknown = UnknownBook(settings.wake_dir)
        self.tell: Callable[[Routine, list[str]], None] | None = None
        # The steps read facts and follow the same rule.
        self.steps.facts = lambda fact, args, routine_id: self.facts.read(fact, args, routine_id) if self.facts is not None else _none()
        self.steps.unknown = self.heard_unknown
        # How the person is told a routine failed `routines.fail_streak` times in a row (routine, how many, the newest
        # error), and that it paused itself for what stayed missing (routine, the needs). The server sends a notice.
        self.tell_failing: Callable[[Routine, int, str], None] | None = None
        self.tell_missing: Callable[[Routine, list[str]], None] | None = None
        # The failures already told, by routine (the error said), and since when each routine waits for what it needs.
        self.failing_file = settings.wake_dir / "failing.json"
        self.missing_file = settings.wake_dir / "missing.json"
        # The pause before a turn that could not start is tried again (routines.retry); a test gives one that does not wait.
        self.sleep: Callable[[float], Awaitable[None]] = asyncio.sleep
        # Whether the phone holds a routine (wake/phone_plan.py, PhonePlan.owns): then it runs there, from its copy, and the
        # server runs it on no slot and no change, so it never runs twice. "Probar ahora" still runs here.
        self.on_phone: Callable[[str], bool] = lambda routine_id: False
        # What a routine's `reads` read (wake/reads.py); the server gives the sources. With none, every source is unread.
        self.reads: Callable[[], ReadWorld] = ReadWorld
        # The guidance a filling routine's turn gets after its prompt (the app, its kinds of section, its period); the
        # server gives it from the app book.
        self.fill_guidance: Callable[[Routine, dict[str, Any]], str] | None = None
        # Told when the turn of a routine that fills an app ended, with the routine and its wake row: the server marks
        # the app as failed when the turn wrote nothing into it.
        self.after_fill_turn: Callable[[Routine, dict[str, Any]], None] | None = None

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
            if routine.paused or self._expired(routine, now) or self.on_phone(routine.id):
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
            late = missed(self.settings, job_of(routine), now, slot, shorter(routine))
            # Its checks are read before anything runs, the model turn included, and only when no other rule holds it.
            checked = await self._guards(routine, trigger, missed=late)
            verdict = self.consider(routine, trigger, row, missed=late, checked=checked)
            if verdict.then is Then.HOLD:
                # In quiet hours the slot is left due: it runs once when they end.
                continue
            # Written before the run starts, so a restart in the middle never runs this slot again.
            state[routine.id] = slot.isoformat()
            self._save_state(state)
            woken.append(await self._act(routine, trigger, row, verdict))
            if by == "time" and once_at(routine, slot):
                # A one-off slot came: the routine ends ("Terminada"), whatever the gate said of it.
                self._end(routine)
        known = {r.id for r in every}
        if any(k not in known for k in state):
            # A routine that was deleted leaves no slot behind.
            self._save_state({k: v for k, v in state.items() if k in known})
        return woken

    def _expired(self, routine: Routine, now: datetime) -> bool:
        """Whether [routine]'s last day (`until`) has passed: then it ends by itself, once, and wakes for nothing more."""
        if routine.until is None or now.date() <= routine.until:
            return False
        self._end(routine)
        return True

    def _end(self, routine: Routine) -> None:
        try:
            self.routines.end(routine.agent, routine.id)
        except (RoutineError, OSError):
            log.exception("ending a routine failed")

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
        woken = []
        for routine in route(event, self.routines.every()):
            trigger = {"kind": "event", "event": event.kind.value, "detail": event.detail, **({"routing": routing.context()} if routing is not None else {})}
            if self._event_wake(routine, trigger):
                woken.append(routine)
        return woken

    def fire(self, routine: Routine, detail: dict[str, str], event: str = "home") -> bool:
        """A watched trigger started [routine]: a change at home (wake/home.py) or one the phone heard (wake/watch.py,
        [event] says which). The same wake as an event on the server, through the same gate, cooldown and checks. Whether
        it woke."""
        if held(routine, "event") is not None or self.on_phone(routine.id):
            return False
        return self._event_wake(routine, {"kind": "event", "event": event, "detail": dict(detail)})

    def _event_wake(self, routine: Routine, trigger: dict[str, Any]) -> bool:
        """One routine woken by something that happened: decided now (or, with checks to read, in a task of its own) and
        started in a task of its own. Whether it counts as woken (a drop does not)."""
        now = self.now()
        last = self._last_event.get(routine.id)
        cooling = last is not None and (now - last).total_seconds() < self.settings.wake_event_cooldown_seconds
        try:
            loop = asyncio.get_running_loop()
        except RuntimeError:  # no loop: nothing can run now
            loop = None
        row = self._row(routine, trigger)
        occasion = last.isoformat() if cooling and last else now.date().isoformat()
        if routine.only_if is not None and loop is not None and self._would_go(routine, trigger, cooling=cooling):
            # Its checks need reading first: decided in a task of its own, before anything runs.
            self._last_event[routine.id] = now
            task = loop.create_task(self._guarded(routine, trigger, row, cooling, occasion), context=contextvars.Context())
            self._tasks.add(task)
            task.add_done_callback(self._tasks.discard)
            return True
        # Decided now, and its row written now, so a burst for two routines of one agent counts the first in the cap.
        verdict = self.consider(routine, trigger, row, cooling=cooling, occasion=occasion)
        if verdict.then is Then.DROP:
            return False
        self._last_event[routine.id] = now
        if loop is None:
            return True
        if verdict.then is not Then.GO:
            self._skip_row(row, verdict)
            return True
        row = self._running(row, verdict)
        task = loop.create_task(self._start(routine, row), context=contextvars.Context())
        self._tasks.add(task)
        task.add_done_callback(self._tasks.discard)
        return True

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
        if trigger["kind"] == "opened":
            return words.wake_by_open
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

    def _would_go(self, routine: Routine, trigger: dict[str, Any], cooling: bool = False, missed: bool = False) -> bool:
        """Whether the gate's rules would let [routine] through before its checks are read: nothing is read for a wake
        another rule holds back."""
        kind, facts = self._facts(routine, trigger, cooling, missed)
        return rules(kind, facts).go

    async def _guards(self, routine: Routine, trigger: dict[str, Any], cooling: bool = False, missed: bool = False) -> Checked | None:
        """What [routine]'s checks say now (wake/facts.py), read only when it has some and no other rule holds it back. A
        fact that cannot be read goes through the one rule for it (`heard_unknown`)."""
        if routine.only_if is None or not self._would_go(routine, trigger, cooling, missed):
            return None
        checked = await evaluate(routine.only_if, lambda fact, args: self.read_fact(fact, args, routine))
        self.heard_unknown(routine, checked.unknown, checked.read)
        return checked

    async def _guarded(self, routine: Routine, trigger: dict[str, Any], row: dict[str, Any], cooling: bool, occasion: str) -> dict[str, Any]:
        checked = await self._guards(routine, trigger, cooling=cooling)
        verdict = self.consider(routine, trigger, row, cooling=cooling, occasion=occasion, checked=checked)
        if verdict.then is Then.DROP:
            return row
        return await self._act(routine, trigger, row, verdict)

    async def read_fact(self, fact: str, args: dict[str, Any], routine: Routine | None = None) -> dict[str, Any] | None:
        """A fact as it is now (wake/facts.py, FactReader), or None when it cannot be read or no reader is set."""
        if self.facts is None:
            return None
        return await self.facts.read(fact, args, routine.id if routine is not None else None)

    def heard_unknown(self, routine: Routine, unknown: list[str], read: list[str]) -> None:
        """The one rule for a fact a routine could not read, the same for every routine: the person is told once, and again
        only after it was read once more (wake/facts.py, UnknownBook)."""
        try:
            new = self.unknown.heard(routine.id, unknown, read)
        except OSError:
            log.exception("keeping what a routine could not read failed")
            return
        if new and self.tell is not None:
            try:
                self.tell(routine, new)
            except Exception:
                log.exception("telling the person what a routine could not read failed")

    def last_trigger(self, routine: Routine) -> dict[str, Any] | None:
        """The last real thing that started, or would have started, [routine]: the latest slot of its scheduled triggers
        within `routines.look_back_hours` (a time back to `routines.look_ahead_days`), or the latest event it woke for, or
        the latest change a watched trigger heard (`self.heard_last`). None when nothing has yet."""
        now = self.now()
        found: list[tuple[datetime, dict[str, Any]]] = []
        for trigger in triggers_of(routine):
            if trigger.kind == "time" and trigger.schedule is not None:
                slot, _ = due_slot(cron_of(trigger.schedule), now - timedelta(days=self.settings.routines.look_ahead_days), now)
                if slot is not None:
                    found.append((slot, {"kind": "time", "slot": slot.isoformat(timespec="minutes")}))
            elif TRIGGERS[trigger.kind].scheduled:
                slot, _, given = latest_due(slots_of(trigger, self.sources, now - timedelta(hours=self.settings.routines.look_back_hours), now))
                if slot is not None:
                    found.append((slot, {"kind": "time", "slot": slot.isoformat(timespec="minutes"), "by": trigger.kind, "detail": {k: v for k, v in given.items() if k != "slot"}}))
        for row in self.log.rows():
            if row.get("routine") == routine.id and (row.get("trigger") or {}).get("kind") == "event":
                try:
                    found.append((datetime.fromisoformat(str(row["at"])), dict(row["trigger"])))
                except (KeyError, ValueError):
                    pass
                break
        heard = self.heard_last(routine)
        if heard is not None:
            found.append(heard)
        return max(found, key=lambda x: x[0])[1] if found else None

    def heard_last(self, routine: Routine) -> tuple[datetime, dict[str, Any]] | None:
        """The last change a watched trigger of [routine] heard (the home's, wake/home.py); none before it is watched."""
        return None

    async def try_last(self, routine: Routine) -> dict[str, Any]:
        """"Probar con lo último": [routine]'s checks against the last real trigger, read now, and what each step's own
        checks say, without running a step, waking a model, writing the wake log or telling the person anything."""
        trigger = self.last_trigger(routine)
        reader = lambda fact, args: self.read_fact(fact, args, routine)  # noqa: E731
        checked = await evaluate(routine.only_if, reader)
        steps = []
        for i, step in enumerate(routine.steps):
            own = await evaluate(step.only_if, reader) if step.only_if is not None else None
            steps.append({"index": i, "kind": step.kind, "would": "run" if own is None or own.state == "holds" else "skip" if own.state == "held" else "unknown", "guards": own.seen if own else []})
        would = "none" if trigger is None else checked.state
        return {"trigger": trigger, "would": would, "guard": checked.guard, "unknown": checked.unknown, "guards": checked.seen, "steps": steps, "given": given_by(trigger) if trigger else {}}

    def _facts(self, routine: Routine, trigger: dict[str, Any], cooling: bool = False, missed: bool = False, checked: Checked | None = None) -> tuple[Kind, Facts]:
        # Opening an app is not the person asking for a run: it goes by the rules an event goes by.
        kind = {"time": Kind.ROUTINE_TIME, "event": Kind.ROUTINE_EVENT, "opened": Kind.ROUTINE_EVENT}.get(trigger["kind"], Kind.ROUTINE_MANUAL)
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
            guard=checked.state if checked is not None and checked.state != "holds" else None,
            missing=bool(self.missing(routine)),
        )
        return kind, facts

    def missing(self, routine: Routine) -> list[str]:
        """What [routine] needs that is not there now (wake/admit.py, the same `access` the card reads): a connection that
        went away, a signal turned off. Empty when the server does not say (`RoutineBook.access` unset)."""
        has = self.routines.access
        if has is None:
            return []
        return list(dict.fromkeys(str(p.need) for p in admit(routine, has) if p.code == NEEDS_ACCESS))

    def _heard_missing(self, routine: Routine, verdict: Verdict) -> None:
        """A wake held because something [routine] needs is missing starts a wait; after `routines.missing_hold_hours` of
        it the routine pauses itself and says why, once. Once nothing is missing the wait ends."""
        waiting = _read_json(self.missing_file)
        now = self.now()
        if verdict.rule is not Rule.MISSING:
            if routine.id in waiting and not self.missing(routine):
                waiting.pop(routine.id)
                write_atomic(self.missing_file, json.dumps(waiting))
            return
        since = _moment(waiting.get(routine.id))
        if since is None:
            waiting[routine.id] = now.isoformat()
            write_atomic(self.missing_file, json.dumps(waiting))
            return
        if now - since < timedelta(hours=self.settings.routines.missing_hold_hours):
            return
        needs = self.missing(routine)
        waiting.pop(routine.id)
        write_atomic(self.missing_file, json.dumps(waiting))
        try:
            self.routines.end(routine.agent, routine.id, why=needs or ["unknown"])
        except (RoutineError, OSError):
            log.exception("pausing a routine that waited too long failed")
            return
        if self.tell_missing is not None:
            try:
                self.tell_missing(routine, needs)
            except Exception:
                log.exception("telling the person a routine paused itself failed")

    def consider(self, routine: Routine, trigger: dict[str, Any], row: dict[str, Any], cooling: bool = False, missed: bool = False, occasion: str | None = None, checked: Checked | None = None) -> Verdict:
        """The gate's decision on waking [routine] for [trigger] now, with what the rules look at; [checked] is what its
        checks said, when they were read."""
        if checked is not None:
            row["guards"] = checked.seen
        kind, facts = self._facts(routine, trigger, cooling, missed, checked)
        because = {"time": Because.SCHEDULE, "event": Because.EVENT, "app": Because.APP, "opened": Because.APP}.get(trigger["kind"], Because.HAND)
        if kind in (Kind.ROUTINE_TIME, Kind.ROUTINE_STEPS) and trigger["kind"] == "time" and occasion is None:
            occasion = str(trigger.get("slot"))
        context = {"routine": routine.id, "wake": row["id"], "conversation": routine.conversation, "slot": trigger.get("slot"), "event": trigger.get("event"), "detail": trigger.get("detail") or None}
        if trigger.get("routing"):
            # The router's scores, so the log says why this agent got the event (wake/router.py).
            context["routing"] = trigger["routing"]
        verdict = self.gate.decide(kind, facts, agent=routine.agent, subject=routine.id, because=because, occasion=occasion, context=context)
        try:
            self._heard_missing(routine, verdict)
        except OSError:
            log.exception("keeping what a routine waits for failed")
        return verdict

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
        fill = None
        if routine.fills:
            # A fill belongs to its window (wake/fill.py): a wake outside it writes nothing, and the log says why.
            window = window_for(routine, row["trigger"], self.now(), self.settings, self.sources)
            if window is None:
                out = {**row, "outcome": SKIPPED, "reason": OUTSIDE_WINDOW}
                self.log.write({"id": row["id"], "outcome": SKIPPED, "reason": OUTSIDE_WINDOW})
                return out
            fill = {"app": routine.fills, "about": window.about, "valid_until": window.end.isoformat(timespec="minutes"), "wake": row["id"]}
        base = self.settings.prompts.wake.format(prompt=routine.prompt, name=routine.name, why=self.why(row["trigger"]), time=self.now().strftime("%H:%M"))
        if fill is not None and self.fill_guidance is not None:
            base += "\n\n" + self.fill_guidance(routine, fill)
        # What its sources give (wake/reads.py), read now and sent as data with what started it.
        read = await read_all(routine.reads, self.reads()) if routine.reads else None
        # Its prompt and this run's data, quoted; its last runs and notes only for an agent that thinks (wake/turn.py).
        text = message(self.settings, base, run_data(row["trigger"], read), routine.agent, self.routine_rows(routine), routine.notes)
        return await self._begin_turn(routine, row, text, 0, fill)

    async def _begin_turn(self, routine: Routine, row: dict[str, Any], text: str, attempt: int, fill: dict[str, Any] | None = None) -> dict[str, Any]:
        """Starts the routine's model turn with [text]. A turn the server is too busy to start is tried again, up to
        `routines.retry.max` times: nothing was called or changed yet. [fill] is the app it fills and its window."""
        token = current_routine.set(routine.id)
        scope = TURN.set(TurnScope(routine.agent, routine.id, thinks(routine.agent, self.settings), fill=fill))
        if row.get("decision"):
            self._deciding[routine.id] = row["decision"]

        def ended() -> None:
            if self._deciding.get(routine.id) == row.get("decision"):
                self._deciding.pop(routine.id, None)
            self._ended(row["id"], routine.conversation, routine.agent)

        try:
            run = await self.begin(routine, text, ended)
        except RunError as error:
            busy = error.status == 429
            self.log.write({"id": row["id"], "outcome": SKIPPED, "reason": "busy" if busy else "still_running"})
            if busy and attempt < self.settings.routines.retry.max:
                self._retry(routine, row, text, attempt + 1, fill)
            return {**row, "outcome": SKIPPED}
        finally:
            TURN.reset(scope)
            current_routine.reset(token)
        # After a retry the row said skipped: it runs now. Otherwise only the run is added, so a turn that already ended
        # keeps how it ended.
        self.log.write({"id": row["id"], "run": run, **({"outcome": RUNNING, "retry": attempt} if attempt else {})})
        return {**row, "run": run}

    def _retry(self, routine: Routine, row: dict[str, Any], text: str, attempt: int, fill: dict[str, Any] | None = None) -> None:
        try:
            loop = asyncio.get_running_loop()
        except RuntimeError:
            return

        async def later() -> None:
            await self.sleep(self.settings.routines.retry.wait_seconds)
            try:
                now = self.routines.get(routine.agent, routine.id)
            except RoutineError:
                return
            # Paused, deleted or already running meanwhile: nothing is tried again.
            if held(now, str(row["trigger"].get("kind"))) is not None or self.runs.running(now.conversation):
                return
            await self._begin_turn(now, row, text, attempt, fill)

        task = loop.create_task(later(), context=contextvars.Context())
        self._tasks.add(task)
        task.add_done_callback(self._tasks.discard)

    def routine_rows(self, routine: Routine) -> list[dict[str, Any]]:
        """[routine]'s wake rows, newest first."""
        return [r for r in self.log.rows() if r.get("routine") == routine.id]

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
        run = self.steps.open(routine, row["id"], slot or self.now(), slot, given_by(row["trigger"]))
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
            self.heard_end(routine)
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
        # What started the run and what its read steps have read by now, quoted (wake/turn.py).
        kept = self.steps.store.get(run["id"]) or run
        data = run_data(row["trigger"], dict(kept.get("read") or {}))
        rows = self.routine_rows(routine)
        if routine.prepare is not None:
            base = self.settings.prompts.wake_prepare.format(prompt=prompt, name=routine.name, time=at, key=routine.prepare.key)
            # Its answer is the text it keeps: there is nothing to keep silent.
            text = message(self.settings, base, data, routine.agent, rows, routine.notes, silent=False)
            preparing = PREPARING.set((routine.id, run["id"], routine.prepare.key))
        else:
            base = self.settings.prompts.wake.format(prompt=prompt, name=routine.name, why=self.why(row["trigger"]), time=at)
            text = message(self.settings, base, data, routine.agent, rows, routine.notes)
            preparing = None
        token = current_routine.set(routine.id)
        scope = TURN.set(TurnScope(routine.agent, routine.id, thinks(routine.agent, self.settings)))

        def ended() -> None:
            try:
                self.steps.store.keep_prepared(run["id"], ended=True)
            except OSError:
                log.exception("marking the routine's prepared text as ended failed")

        try:
            model_run = await self.begin(routine.model_copy(update={"prompt": prompt}), text, ended)
        except RunError as error:
            ended()
            self.log.write({"id": row["id"], "prepare": "busy" if error.status == 429 else "not_started"})
            return
        finally:
            TURN.reset(scope)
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
            self._ended(row["id"], conversation, str(row.get("agent") or ""))

    def _ended(self, wake_id: str, conversation: str, agent: str = "") -> None:
        try:
            out = self.result(conversation)
            if not thinks(agent, self.settings):
                # Only a thinking agent's routine is sent its earlier runs: the others keep no text of them.
                out.pop("text", None)
            self.log.write({"id": wake_id, **out})
        except Exception:  # the log must never break a run's end
            log.exception("recording the end of a wake failed")
            return
        row = next((r for r in self.log.rows() if r.get("id") == wake_id), None)
        try:
            routine = self.routines.get(str((row or {}).get("agent")), str((row or {}).get("routine")))
        except RoutineError:
            return
        if routine.fills and row is not None and self.after_fill_turn is not None:
            try:
                self.after_fill_turn(routine, row)
            except Exception:
                log.exception("recording how a filling routine ended failed")
        self.heard_end(routine)

    def heard_end(self, routine: Routine) -> None:
        """A run of [routine] ended: after `routines.fail_streak` failures in a row the person is told once; the same error
        again is not told again, and a run that ends well starts the count over."""
        try:
            count, error = streak(self.routine_rows(routine))
            told = _read_json(self.failing_file)
            if count == 0:
                if routine.id in told:
                    told.pop(routine.id)
                    write_atomic(self.failing_file, json.dumps(told, ensure_ascii=False))
                return
            if count < self.settings.routines.fail_streak or told.get(routine.id) == error:
                return
            told[routine.id] = error
            write_atomic(self.failing_file, json.dumps(told, ensure_ascii=False))
        except OSError:
            log.exception("keeping a routine's failures failed")
            return
        if self.tell_failing is not None:
            try:
                self.tell_failing(routine, count, error)
            except Exception:
                log.exception("telling the person a routine keeps failing failed")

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
            if end["type"] == "done" and is_silent(end["text"], self.settings):
                # The one answer that sends nothing (wake/turn.py): logged, shown nowhere.
                out["summary"], out["silent"] = "", True
            elif end["type"] == "done":
                out["text"] = str(end["text"])[: self.settings.routines.turn.previous_run_chars]
            elif end["type"] == "error":
                out["error"] = first_line(end["text"], self.settings.report_max_chars)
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


async def _none() -> None:
    return None


def _read_json(file: Any) -> dict[str, Any]:
    try:
        found = json.loads(file.read_text())
    except (OSError, json.JSONDecodeError):
        return {}
    return found if isinstance(found, dict) else {}


def _moment(value: Any) -> datetime | None:
    try:
        return datetime.fromisoformat(str(value)) if value else None
    except ValueError:
        return None


def once_at(routine: Routine, slot: datetime) -> bool:
    """Whether [slot] is a slot of one of [routine]'s `once` time triggers."""
    for trigger in routine.when:
        if trigger.kind == "time" and trigger.once and trigger.schedule is not None:
            if next(iter(CronSim(cron_of(trigger.schedule), slot - timedelta(minutes=1))), None) == slot:
                return True
    return False


def given_by(trigger: dict[str, Any]) -> dict[str, str]:
    """What started a run, as its steps read it (`{{trigger.<field>}}`): the event's or the moment's detail, and its slot."""
    out = {str(k): str(v) for k, v in (trigger.get("detail") or {}).items() if v is not None}
    if trigger.get("slot"):
        out.setdefault("slot", str(trigger["slot"])[11:16])
    return out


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
