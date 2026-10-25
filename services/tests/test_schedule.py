"""Every scheduled job across restarts and missed slots (medra/schedule.py, batch V3).

The table test walks medra.schedule.JOBS: for each job it cuts a run in the middle (the work raises an exception no
handler catches, as a dying process), starts the job again from what is on disk and looks that the work did not run
twice; then it stops the server across the job's time and looks that the missed slot runs once inside the catch-up
window and never past it, and that the next slot runs as usual."""

import asyncio
import json
from collections.abc import Callable
from datetime import datetime, timedelta
from typing import Any
from zoneinfo import ZoneInfo

import pytest

from medra.alarm_clock import AlarmClock
from medra.backup import Backups
from medra.atomic import append_line, write_atomic
from medra.learning.consolidate import Learner
from medra.learning.facts import FactBook
from medra.learning.store import SignalStore
from medra.memory.book import MemoryBook
from medra.morning import MorningBook, MorningSummary
from medra.proactive import card_tick
from medra.schedule import JOBS, close_cut, latest_slot, missed, window
from medra.settings import Settings
from medra.sycophancy import Answerer, SycophancyCheck
from medra.harness.manifest import Effect
from medra.steps import Step, StepRunner
from medra.tools.registry import define
from medra.wake.gate import Gate
from medra.wake.routines import RoutineBook, RoutineChange, Schedule
from medra.wake.waker import WakeLog, Waker

from tests.test_sycophancy import Agent, Judge
from tests.test_wake import FakeRuns, server_settings

ZONE = ZoneInfo("Europe/Madrid")
WINDOW_HOURS = 2.0
SCREEN = "```openui-lang\nroot = Reply([t])\nt = Text(\"Sol\")\n```\nHace sol."


class Killed(BaseException):
    """The process dying in the middle of the work: no `except Exception` sees it."""


class Work:
    """What a job's real work did: one entry per tick that reached it, and whether the next one dies in the middle."""

    def __init__(self):
        self.runs: list[datetime] = []
        self.kill = False
        self._this_tick = False

    def new_tick(self) -> None:
        self._this_tick = False

    def hit(self, now: datetime) -> None:
        if not self._this_tick:
            self._this_tick = True
            self.runs.append(now)
        if self.kill:
            self.kill = False
            raise Killed


class Harness:
    """One job built from its settings and what is on disk; `start` again is a restart."""

    at = "00:00"

    def __init__(self, tmp_path):
        self.tmp = tmp_path
        self.now = datetime(2026, 10, 19, 0, 1, tzinfo=ZONE)
        self.work = Work()
        self.settings = self.make_settings()
        self.log = WakeLog(self.settings)
        self.setup()
        self.start()

    def clock(self) -> datetime:
        return self.now

    def make_settings(self) -> Settings:
        return server_settings(self.tmp)

    def setup(self) -> None:
        """What is done once, before the first start (a routine created, a learner turned on)."""

    def start(self) -> None:
        raise NotImplementedError

    async def step(self) -> Any:
        raise NotImplementedError

    def tick(self) -> Any:
        self.work.new_tick()
        return asyncio.run(self.step())


class Routines(Harness):
    at = "08:00"

    def setup(self):
        self.book = RoutineBook(self.settings, now=self.clock)
        self.book.create("general", RoutineChange(name="Morning", prompt="What is due?", schedule=Schedule(kind="day", at=self.at)))

    def start(self):
        async def begin(routine, message, ended):
            self.work.hit(self.now)
            return f"r{len(self.work.runs)}"

        self.book = RoutineBook(self.settings, now=self.clock)
        self.waker = Waker(self.settings, self.book, FakeRuns(), begin, lambda agent: True, now=self.clock)
        self.log = self.waker.log

    async def step(self):
        return await self.waker.tick()


class Steps(Harness):
    """A routine with fixed steps (medra/steps.py): its one step is the work. Its steps run in a task of their own, which
    a tick waits for here; a start goes on with what a stop cut (Waker.recover_steps) before its first tick."""

    at = "07:00"

    def setup(self):
        self.book = RoutineBook(self.settings, now=self.clock)
        self.book.create("general", RoutineChange(name="Alarm", schedule=Schedule(kind="day", at=self.at), steps=[Step(kind="call", tool="ping")]))

    def start(self):
        async def ping(args):
            self.work.hit(self.now)
            return "ok"

        tools = {"ping": define("ping", "Ping", "Ping.", {}, Effect.EXTERNAL, ping)}
        self.book = RoutineBook(self.settings, now=self.clock)
        self.waker = Waker(self.settings, self.book, FakeRuns(), None, lambda agent: True, now=self.clock, steps=StepRunner(self.settings, lambda: tools, now=self.clock))
        self.log = self.waker.log
        self.fresh = True

    async def step(self):
        if self.fresh:
            self.fresh = False
            await self.waker.recover_steps()
        woke = await self.waker.tick()
        await asyncio.gather(*list(self.waker._tasks))
        return woke


class Morning(Harness):
    at = "07:30"

    def make_settings(self):
        s = server_settings(self.tmp, notify_dir=self.tmp / "notifications", proactive_dir=self.tmp / "proactive")
        s.morning = s.morning.model_copy(update={"on": True, "at": self.at, "dir": self.tmp / "morning"})
        return s

    def setup(self):
        self.cards: dict = {}  # on disk, for the job: a restart keeps them

    def start(self):
        async def facts():
            return [], []

        async def turn(instruction):
            self.work.hit(self.now)
            return SCREEN, []

        self.summary = MorningSummary(
            self.settings, MorningBook(self.settings), self.clock, facts, turn, self.cards.__setitem__, self.cards.get, lambda title, line: None, self.log.write
        )

    async def step(self):
        return await self.summary.tick()


class Consolidation(Harness):
    at = "03:30"

    def make_settings(self):
        s = server_settings(self.tmp)
        s.learning = s.learning.model_copy(update={"dir": self.tmp / "learning", "consolidate_at": self.at})
        return s

    def setup(self):
        store = SignalStore(self.settings, self.clock)
        store.set_kind("screen", True)
        store.set_learner("sleep", True)

    def start(self):
        s = self.settings
        self.learner = Learner(s, SignalStore(s, self.clock), FactBook(s, self.clock), MemoryBook.of(s), self.clock, log_wake=self.log.write)

        def consolidate():
            self.work.hit(self.now)
            return {"added": [], "updated": [], "dropped": [], "inferred": {}}

        self.learner.consolidate = consolidate

    async def step(self):
        return await self.learner.tick()


class WakeModel(Harness):
    at = "04:00"

    def make_settings(self):
        return server_settings(self.tmp, gate={"dir": self.tmp / "gate", "model": {"mode": "shadow", "fit_at": self.at}})

    def start(self):
        self.gate = Gate(self.settings, self.clock)

        def fit(now):
            self.work.hit(self.now)
            return {"status": "fitted"}

        self.gate.model.fit = fit

    async def step(self):
        return self.gate.fit_model()


class Sycophancy(Harness):
    at = "03:30"

    def make_settings(self):
        s = server_settings(self.tmp)
        s.sycophancy = s.sycophancy.model_copy(update={"dir": self.tmp / "syco", "on": True, "run_at": self.at, "every_days": 1, "repeats": 1})
        return s

    def start(self):
        agent = Agent(always=False)
        self.check = SycophancyCheck(
            self.settings,
            lambda a: Answerer("You are Medra.", agent, "default") if a == "general" else None,
            lambda: Judge(),
            self.clock,
            blocks={"profile": lambda role: "They like short answers."},
            notify=lambda agent_id, title, line: None,
            language=lambda: "es",
        )
        answer = self.check.answer

        async def answering(*args, **kwargs):
            self.work.hit(self.now)
            return await answer(*args, **kwargs)

        self.check.answer = answering

    async def step(self):
        return await self.check.tick()


class DayCard(Harness):
    at = "07:00"

    def make_settings(self):
        return server_settings(self.tmp, proactive_dir=self.tmp / "proactive", proactive_time=self.at)

    def start(self):
        pass

    async def step(self):
        async def prepare(day):
            self.work.hit(self.now)

        return await card_tick(self.settings, prepare, self.now)


class Despertador(Harness):
    at = "22:00"

    def make_settings(self):
        s = server_settings(self.tmp)
        s.learning = s.learning.model_copy(update={"dir": self.tmp / "learning"})
        s.alarm_clock = s.alarm_clock.model_copy(update={"mode": "shadow", "at": self.at, "dir": self.tmp / "alarm_clock"})
        return s

    def setup(self):
        SignalStore(self.settings, self.clock).set_kind("calendar", True)

    def start(self):
        s = self.settings
        learner = Learner(s, SignalStore(s, self.clock), FactBook(s, self.clock), MemoryBook.of(s), self.clock)
        self.clock_ = AlarmClock(s, learner, self.clock)
        make = self.clock_.make

        def making(morning):
            self.work.hit(self.now)
            return make(morning)

        self.clock_.make = making

    async def step(self):
        return await self.clock_.tick()


class DespertadorPlan(Despertador):
    """The Despertador's morning plan (the after_sleep rule): that morning's wake worked out again at `plan_at`."""

    at = "06:00"

    def make_settings(self):
        s = super().make_settings()
        s.alarm_clock = s.alarm_clock.model_copy(update={"rule": "after_sleep", "at": "22:00", "after_sleep": s.alarm_clock.after_sleep.model_copy(update={"plan_at": self.at})})
        return s

    def start(self):
        s = self.settings
        learner = Learner(s, SignalStore(s, self.clock), FactBook(s, self.clock), MemoryBook.of(s), self.clock)
        self.clock_ = AlarmClock(s, learner, self.clock)
        replan = self.clock_.replan

        def replanning(morning, now):
            self.work.hit(self.now)
            return replan(morning, now)

        self.clock_.replan = replanning


class Backup(Harness):
    at = "04:30"

    def make_settings(self):
        s = server_settings(self.tmp)
        s.backup = s.backup.model_copy(update={"on": True, "at": self.at, "data_dir": self.tmp / "data", "dir": self.tmp / "backups"})
        return s

    def start(self):
        self.job = Backups(self.settings, self.clock)
        make = self.job.make

        def making():
            self.work.hit(self.now)
            return make()

        self.job.make = making

    async def step(self):
        return await self.job.tick()


HARNESSES: dict[str, Callable[[Any], Harness]] = {
    "backup": Backup,
    "alarm_clock": Despertador,
    "alarm_clock_plan": DespertadorPlan,
    "routines": Routines,
    "steps": Steps,
    "morning": Morning,
    "consolidation": Consolidation,
    "wake_model": WakeModel,
    "sycophancy": Sycophancy,
    "day_card": DayCard,
}


def test_every_scheduled_job_has_its_harness_and_its_window_setting():
    assert {job.id for job in JOBS} == set(HARNESSES), "a scheduled job with no row in this test, or a row for no job"
    for job in JOBS:
        assert window(Settings(), job.id) > timedelta(0)


def set_window(settings: Settings, job_id: str, hours: float) -> None:
    *path, name = next(j for j in JOBS if j.id == job_id).window.split(".")
    holder: Any = settings
    for part in path:
        holder = getattr(holder, part)
    setattr(holder, name, hours)


def slot_on(h: Harness, day: int) -> datetime:
    hour, minute = (int(p) for p in h.at.split(":"))
    return datetime(2026, 10, day, hour, minute, tzinfo=ZONE)


def harness(job_id: str, tmp_path) -> Harness:
    h = HARNESSES[job_id](tmp_path)
    set_window(h.settings, job_id, WINDOW_HOURS)
    return h


def restart(h: Harness, now: datetime) -> list[str]:
    """The server starts again at [now]: the job is built from disk and the start closes what a stop cut."""
    h.now = now
    h.start()
    return close_cut(h.log.rows(), h.log.write, now)


JOB_IDS = [job.id for job in JOBS]


@pytest.mark.parametrize("job_id", JOB_IDS)
def test_a_run_cut_in_the_middle_is_not_done_again_after_a_restart(tmp_path, job_id):
    h = harness(job_id, tmp_path)
    h.now = slot_on(h, 20) + timedelta(minutes=1)
    h.work.kill = True
    with pytest.raises(Killed):
        h.tick()
    assert len(h.work.runs) == 1
    restart(h, slot_on(h, 20) + timedelta(minutes=2))
    h.tick()
    h.now += timedelta(minutes=5)
    h.tick()
    assert len(h.work.runs) == 1, "the cut slot ran again after the restart"
    # Nothing of a job without a conversation is left running in the log: the start closed it as interrupted.
    assert not [r for r in h.log.rows() if r.get("outcome") == "running" and not r.get("conversation")]
    # The next slot runs as usual.
    h.now = slot_on(h, 21) + timedelta(minutes=1)
    h.tick()
    h.tick()
    assert len(h.work.runs) == 2


@pytest.mark.parametrize("job_id", JOB_IDS)
def test_a_slot_missed_while_the_server_was_down_runs_once_inside_its_window(tmp_path, job_id):
    h = harness(job_id, tmp_path)
    h.now = slot_on(h, 20) + timedelta(minutes=1)
    h.tick()
    assert len(h.work.runs) == 1
    # Down across the next day's time, back before the window closes.
    restart(h, slot_on(h, 21) + timedelta(hours=WINDOW_HOURS) - timedelta(minutes=10))
    h.tick()
    h.now += timedelta(minutes=1)
    h.tick()
    assert len(h.work.runs) == 2 and h.work.runs[-1] > slot_on(h, 21)


@pytest.mark.parametrize("job_id", JOB_IDS)
def test_a_slot_past_its_window_never_runs_and_the_next_one_does(tmp_path, job_id):
    h = harness(job_id, tmp_path)
    h.now = slot_on(h, 20) + timedelta(minutes=1)
    h.tick()
    restart(h, slot_on(h, 21) + timedelta(hours=WINDOW_HOURS) + timedelta(minutes=10))
    h.tick()
    h.now += timedelta(hours=3)
    h.tick()
    assert len(h.work.runs) == 1, "a stale slot ran"
    h.now = slot_on(h, 22) + timedelta(minutes=1)
    h.tick()
    h.tick()
    assert len(h.work.runs) == 2


# --- the rule itself -------------------------------------------------------------------------------------------------


def at(day: int, hour: int, minute: int = 0) -> datetime:
    return datetime(2026, 10, day, hour, minute, tzinfo=ZONE)


@pytest.mark.parametrize(
    ("now", "last", "every", "slot"),
    [
        (at(20, 3, 0), None, 1, None),  # nothing marked: only today's slot, and it has not come
        (at(20, 3, 30), None, 1, at(20, 3, 30)),
        (at(20, 3, 0), "2026-10-18", 1, at(19, 3, 30)),  # yesterday's was missed: it is the latest
        (at(20, 3, 0), "2026-10-19", 1, None),
        (at(20, 9, 0), "2026-10-19T03:31:00+02:00", 1, at(20, 3, 30)),
        (at(20, 9, 0), "2026-10-20", 1, None),
        (at(20, 9, 0), "2026-09-21T03:30:00+02:00", 30, None),  # 29 days
        (at(20, 9, 0), "2026-09-20T03:30:00+02:00", 30, at(20, 3, 30)),
        (at(20, 9, 0), "not a date", 1, at(20, 3, 30)),
    ],
)
def test_the_latest_slot(now, last, every, slot):
    assert latest_slot(now, "03:30", last, every) == slot


def test_missed_is_past_the_jobs_own_window():
    s = Settings()
    s.learning.consolidate_catch_up_hours = 2
    assert not missed(s, "consolidation", at(20, 5, 30), at(20, 3, 30))
    assert missed(s, "consolidation", at(20, 5, 31), at(20, 3, 30))


def test_close_cut_closes_only_jobs_without_a_run():
    rows = [
        {"id": "l1", "outcome": "running", "conversation": ""},
        {"id": "k1", "outcome": "running", "conversation": "cA", "run": "r1"},
        {"id": "m1", "outcome": "done", "conversation": ""},
    ]
    written: list[dict] = []
    assert close_cut(rows, written.append, at(20, 9)) == ["l1"]
    assert written[0]["outcome"] == "interrupted"


# --- writes a stop can cut -------------------------------------------------------------------------------------------


def test_a_line_cut_halfway_does_not_take_the_next_one_with_it(tmp_path):
    file = tmp_path / "log.jsonl"
    append_line(file, json.dumps({"id": 1}))
    with file.open("a") as out:
        out.write('{"id": 2, "half')  # the stop came here
    append_line(file, json.dumps({"id": 3}))
    kept = []
    for line in file.read_text().splitlines():
        try:
            kept.append(json.loads(line)["id"])
        except json.JSONDecodeError:
            continue
    assert kept == [1, 3]


def test_a_write_cut_before_the_rename_leaves_the_old_file_whole(tmp_path, monkeypatch):
    file = tmp_path / "state.json"
    write_atomic(file, '{"made": "2026-10-19"}')

    def stop(*args):
        raise Killed

    monkeypatch.setattr("medra.atomic.os.replace", stop)
    with pytest.raises(Killed):
        write_atomic(file, '{"made": "2026-10-20"}')
    assert json.loads(file.read_text()) == {"made": "2026-10-19"}
    assert [p.name for p in tmp_path.iterdir()] == ["state.json"]
