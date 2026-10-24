"""The Despertador in shadow (docs/plans/v1-and-phase-6.md, Phase 6 P1).

Each evening at `alarm_clock.at` it works out when to wake the person tomorrow and keeps it, with why and the steps it
would take, as one line in `alarm_clock.dir/nights.jsonl`. The time is, in order:

1. a "Despertar" event of tomorrow in the phone's calendar signal (`alarm_clock.calendar_names`, by title or calendar
   name): its start is the wake time, on any day;
2. otherwise, on one of `alarm_clock.days`, the same rule as the adviser's proposed alarm (`alarm_choice` in
   learning/consolidate.py, with `learning.alarm`'s lead time and earliest time): the first event minus the lead, or the
   usual waking time the sleep learner found.

The steps (light, then TV a gap later) are params with their own offsets from the wake time. Nothing fires: in shadow it
only keeps the line, and `active` is refused until firing and checking what fired is built (P3), so it works as shadow
and says so. Nothing calls Home Assistant here.

It runs at a time, so it is a row of the schedule table (medra/schedule.py): the evening is marked before the work, a
restart in the middle never works it out twice, and an evening missed while the server was down is worked out once if it
is at most `catch_up_hours` old. It is optional, so it is a row of the features table (medra/features.py) too. Agents read
the last evening in `learning_read` (Learner.summary), and the phone and the person read every evening on GET /alarm-clock.
"""

import asyncio
import json
import logging
from collections.abc import Awaitable, Callable
from datetime import date, datetime, timedelta
from pathlib import Path
from typing import Any

from fastapi import Depends, FastAPI

from medra.atomic import append_line, write_atomic
from medra.learning.consolidate import WEEKDAYS, alarm_choice
from medra.learning.learners import at, clock, minutes
from medra.schedule import latest_slot, missed
from medra.settings import Settings

log = logging.getLogger("medra")

REFUSED = "active is not built yet (it comes with firing and checking, P3), so it works as shadow and fires nothing"


def wake_events(events: list[dict[str, Any]], morning: date, names: list[str]) -> list[dict[str, Any]]:
    """Tomorrow's events with a time that are a wake time themselves: titled, or in a calendar named, one of [names]."""
    wanted = {n.strip().casefold() for n in names if n.strip()}

    def named(e: dict[str, Any]) -> bool:
        return any((e.get(k) or "").strip().casefold() in wanted for k in ("title", "calendar"))

    return sorted((e for e in events if not e.get("all_day") and at(e["start"]).date() == morning and named(e)), key=lambda e: e["start"])


def work_out(events: list[dict[str, Any]], sleep: dict[str, Any] | None, morning: date, settings: Settings) -> dict[str, Any]:
    """Tomorrow's wake as a row: the time (HH:MM, or None), where it came from, why in a line, and each step's time."""
    a, lead = settings.alarm_clock, settings.learning.alarm
    day = WEEKDAYS[morning.weekday()]
    asked = wake_events(events, morning, a.calendar_names)
    wake: int | None = None
    if asked:
        wake, source = minutes(at(asked[0]["start"])), "calendar"
        why = f"the \"{asked[0].get('title') or asked[0].get('calendar')}\" event in the calendar is at {clock(wake)}"
    elif morning.isoweekday() not in a.days:
        source, why = "not_a_day", f"{day} is not one of its days"
    else:
        found = alarm_choice(events,sleep, morning, lead.lead_minutes, lead.earliest)
        if found is None:
            source, why = "nothing", f"there is no event with a time, no usual waking time learned, or the time would be before {lead.earliest}"
        else:
            wake, why, source = found
    steps = [{"kind": s.kind, "entity": s.entity, "at": clock(wake + s.offset_minutes) if wake is not None else None} for s in a.steps]
    if wake is None:
        text = f"Medra would not wake you on {day} {morning.isoformat()}, because {why}."
    else:
        text = f"Medra would wake you on {day} {morning.isoformat()} at {clock(wake)}, because {why}."
    return {"for": morning.isoformat(), "time": clock(wake) if wake is not None else None, "source": source, "why": why, "steps": steps, "text": text}


class AlarmClock:
    """The Despertador's evenings, kept in `alarm_clock.dir`. [learner] gives the calendar signal and the sleep learned."""

    def __init__(self, settings: Settings, learner: Any, now: Callable[[], datetime] | None = None):
        self.settings = settings
        self.learner = learner
        self.now = now or (lambda: datetime.now().astimezone())
        self.lock = asyncio.Lock()

    @property
    def folder(self) -> Path:
        return self.settings.alarm_clock.dir

    # --- what it reads ---------------------------------------------------------------------------------------------------

    def runs(self) -> bool:
        """Whether it works anything out: not off, the server takes signals, and it has something to go on (the calendar
        allowed, or the sleep learned). Its row in the features table says the same."""
        lr = self.settings.learning
        return self.settings.alarm_clock.mode != "off" and lr.enabled and (self.learner.store.kind_on("calendar") or self.learner.runs("sleep"))

    def make(self, morning: date) -> dict[str, Any]:
        """Works out [morning]'s wake from what the learner has now."""
        sleep = self.learner.facts_value("sleep.window") if self.learner.runs("sleep") else None
        return work_out(self.learner.calendar(morning, morning), sleep, morning, self.settings)

    # --- what it keeps ---------------------------------------------------------------------------------------------------

    def state(self) -> dict[str, Any]:
        try:
            found = json.loads((self.folder / "state.json").read_text())
        except (OSError, json.JSONDecodeError):
            return {}
        return found if isinstance(found, dict) else {}

    def nights(self) -> list[dict[str, Any]]:
        """Every evening kept, newest first."""
        try:
            text = (self.folder / "nights.jsonl").read_text()
        except OSError:
            return []
        rows = []
        for line in text.splitlines():
            try:
                row = json.loads(line)
            except json.JSONDecodeError:
                continue  # a line a stop cut halfway
            if isinstance(row, dict):
                rows.append(row)
        return sorted(rows, key=lambda r: str(r.get("made")), reverse=True)

    def keep(self, row: dict[str, Any]) -> None:
        append_line(self.folder / "nights.jsonl", json.dumps(row, ensure_ascii=False))
        oldest = (self.now().date() - timedelta(days=self.settings.alarm_clock.keep_days)).isoformat()
        rows = self.nights()
        if any(str(r.get("for")) < oldest for r in rows):
            kept = [r for r in reversed(rows) if str(r.get("for")) >= oldest]
            write_atomic(self.folder / "nights.jsonl", "".join(json.dumps(r, ensure_ascii=False) + "\n" for r in kept))

    # --- when ------------------------------------------------------------------------------------------------------------

    def slot(self, now: datetime) -> datetime | None:
        """The evening's slot that is due at [now] (medra/schedule.py), while it runs."""
        if not self.runs():
            return None
        return latest_slot(now, self.settings.alarm_clock.at, self.state().get("made"))

    async def evening(self, slot: datetime | None = None) -> dict[str, Any] | None:
        """Works out tomorrow's wake and keeps it. On schedule, [slot] is the evening it runs for: it is marked first, so a
        restart in the middle never works it out twice, and one past the catch-up window is marked and skipped. By hand
        (no slot) it is worked out for tomorrow from now. Fires nothing, in any mode."""
        async with self.lock:
            now = self.now()
            a = self.settings.alarm_clock
            if slot is not None:
                write_atomic(self.folder / "state.json", json.dumps({**self.state(), "made": slot.date().isoformat()}, indent=2))
                if missed(self.settings, "alarm_clock", now, slot):
                    log.info("the Despertador's evening of %s was missed while the server was down; the next one comes as usual", slot.date())
                    return None
            morning = (slot or now).date() + timedelta(days=1)
            row = {
                "made": now.isoformat(timespec="seconds"),
                "trigger": "schedule" if slot is not None else "hand",
                "mode": a.mode,
                **self.make(morning),
                "fired": False,
            }
            if a.mode == "active":
                row["refused"] = REFUSED
            self.keep(row)
            return row

    async def tick(self) -> dict[str, Any] | None:
        slot = self.slot(self.now())
        return None if slot is None else await self.evening(slot)

    async def loop(self, sleep: Callable[[float], Awaitable[None]] = asyncio.sleep) -> None:
        """Looks every `wake_tick_seconds` whether the evening is due, so turning it on needs no restart."""
        while True:
            try:
                await self.tick()
            except Exception:
                log.exception("the Despertador's evening failed")
            await sleep(self.settings.wake_tick_seconds)

    # --- what others read ------------------------------------------------------------------------------------------------

    def lines(self) -> list[str]:
        """The last evening for the adviser (learning_read). Nothing while off or before the first one."""
        a = self.settings.alarm_clock
        found = self.nights()
        if a.mode == "off" or not found:
            return []
        last = found[0]
        out = [f"Despertador ({a.mode}, worked out {str(last['made'])[:16]}): {last['text']} Nothing fires; the person's own alarm still wakes them."]
        if a.mode == "active":
            out.append(f"- Active was refused: {REFUSED}.")
        return out

    def report(self) -> dict[str, Any]:
        """Its params, how far the shadow week is, and every evening kept, newest first."""
        a, lead = self.settings.alarm_clock, self.settings.learning.alarm
        nights = self.nights()
        evenings = sorted({str(r.get("for")) for r in nights if r.get("trigger") == "schedule"})
        return {
            "mode": a.mode,
            "runs": self.runs(),
            "params": {
                "days": a.days,
                "steps": [s.model_dump() for s in a.steps],
                "lead_minutes": lead.lead_minutes,
                "earliest": lead.earliest,
                "at": a.at,
                "calendar_names": a.calendar_names,
            },
            "shadow": {"evenings": len(evenings), "needed": a.shadow_days, "enough": len(evenings) >= a.shadow_days},
            "nights": nights,
        }


def add_alarm_clock_routes(app: FastAPI, clock_: AlarmClock, authorize: Callable[..., Any]) -> None:
    @app.get("/alarm-clock", dependencies=[Depends(authorize)])
    async def alarm_clock() -> dict[str, Any]:
        """The Despertador: its mode and params, how many evenings of shadow it has, and each evening it worked out
        ("Medra would wake you at …, because …"), newest first."""
        return clock_.report()

    @app.post("/alarm-clock/run", dependencies=[Depends(authorize)])
    async def alarm_clock_run() -> dict[str, Any]:
        """Works out tomorrow's wake now, by hand, and keeps it. Fires nothing. Off, nothing is worked out."""
        if clock_.settings.alarm_clock.mode == "off":
            return {"row": None, "reason": "off"}
        return {"row": await clock_.evening()}
