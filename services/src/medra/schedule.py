"""Every job the server runs at a time of day, in one table, and the one rule for a slot missed while it was down.

Each job keeps its own mark of the last slot it ran for and writes it before the work starts (atomically,
medra/atomic.py), so a restart in the middle never runs that slot again: the cut run is closed as interrupted instead
(`close_cut`). A slot missed while the server was down runs once when it is back, for the latest slot only, if it is at
most the job's catch-up window old (`missed`); an older one is marked as handled, logged and skipped, and the job waits
for its next slot.

tests/test_schedule.py walks the whole table: for each job it cuts a run in the middle, starts again and looks that nothing
was done twice, then stops the server across the job's time and looks that the slot runs once inside the window and never
past it. A job added here without its row in that test fails it.

Not in the table, because they have no slot to miss: the live apps (made again when each is due, apps/live.py), settling
the decisions' outcomes (every few minutes, wake/gate.py), the titles backfill and the connector registry (once at start).
"""

from collections.abc import Callable
from dataclasses import dataclass
from datetime import date, datetime, time, timedelta
from typing import Any

from medra.settings import Settings


@dataclass(frozen=True)
class Job:
    id: str
    window: str  # the setting, by its dotted name, that says how old a missed slot may be and still run
    where: str  # the module that runs it and keeps its mark


JOBS: tuple[Job, ...] = (
    # A routine's slots: a time, a moment worked out from something else (the Despertador, the sun, an event) and a calendar
    # event all fall here (wake/triggers.py), under the one catch-up rule.
    Job("routines", "wake_catch_up_hours", "wake/waker.py"),
    # A routine with fixed steps (medra/steps.py): a short window, since an alarm two hours late is no use.
    Job("steps", "steps.catch_up_hours", "wake/waker.py"),
    Job("morning", "morning.catch_up_hours", "morning.py"),
    Job("consolidation", "learning.consolidate_catch_up_hours", "learning/consolidate.py"),
    Job("wake_model", "gate.model.fit_catch_up_hours", "wake/gate.py"),
    Job("sycophancy", "sycophancy.catch_up_hours", "sycophancy.py"),
    Job("day_card", "proactive_catch_up_hours", "proactive.py"),
    Job("alarm_clock", "alarm_clock.catch_up_hours", "alarm_clock.py"),
    # The Despertador's morning plan (the after_sleep rule): a short window, like a routine with steps.
    Job("alarm_clock_plan", "alarm_clock.after_sleep.catch_up_hours", "alarm_clock.py"),
    Job("backup", "backup.catch_up_hours", "backup.py"),
)
BY_ID = {job.id: job for job in JOBS}


def window(settings: Settings, job_id: str) -> timedelta:
    """How old a missed slot of [job_id] may be and still run, from its setting."""
    value: Any = settings
    for part in BY_ID[job_id].window.split("."):
        value = getattr(value, part)
    return timedelta(hours=float(value))


def missed(settings: Settings, job_id: str, now: datetime, slot: datetime, shorter: timedelta | None = None) -> bool:
    """The one catch-up rule: whether [slot] is too old to run at [now]. Every job in the table asks it. [shorter] is a
    window one item of the job asks for (a routine's `catch_up_minutes`); it can only narrow the job's own."""
    return now - slot > limit(settings, job_id, shorter)


def limit(settings: Settings, job_id: str, shorter: timedelta | None = None) -> timedelta:
    """The window [missed] reads: the job's own, or [shorter] when it is less."""
    own = window(settings, job_id)
    return min(own, shorter) if shorter is not None else own


def latest_slot(now: datetime, at: str, last: str | None, every_days: int = 1) -> datetime | None:
    """The latest time of day [at] ("HH:MM") not after [now], when it is due: the last slot marked is at least [every_days]
    days before it. [last] is a date or a moment in ISO form; with nothing marked yet, only today's slot counts, once its
    time has come (a job never catches up a night from before it existed)."""
    hour, minute = (int(p) for p in at.split(":"))
    slot = datetime.combine(now.date(), time(hour, minute), tzinfo=now.tzinfo)
    if slot > now:
        if not last:
            return None
        slot -= timedelta(days=1)
    if last:
        try:
            done = date.fromisoformat(str(last)[:10])
        except ValueError:
            return slot
        if (slot.date() - done).days < every_days:
            return None
    return slot


def close_cut(rows: list[dict[str, Any]], write: Callable[[dict[str, Any]], None], now: datetime) -> list[str]:
    """At start: the wakes of jobs that run on the server itself (no conversation, so no run to go on with) that a stop left
    running are closed as interrupted, so the log never shows them running forever. Returns their ids."""
    closed = []
    for row in rows:
        if row.get("outcome") == "running" and not row.get("conversation") and not row.get("run"):
            write({"id": row["id"], "outcome": "interrupted", "ended": now.isoformat(timespec="seconds")})
            closed.append(row["id"])
    return closed
