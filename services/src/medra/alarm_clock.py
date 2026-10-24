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

Tonight's alarm (GET /alarm-clock/tonight, docs/PLATFORM.md, "The phone as a dead man's switch") is the newest evening as
an absolute moment: the phone sets its own alarm at `ring_at_epoch + grace_seconds` and, when it fires, rings unless the
server says the night is `verified` (the house woke the person) or `disarmed`. The steps' checks mark it (`mark`), and each
change, a new evening included, pushes "check now" to the phone through the notify path, so it reads the night again.
"""

import asyncio
import json
import logging
from collections.abc import Awaitable, Callable
from datetime import date, datetime, timedelta
from pathlib import Path
from typing import Any

from fastapi import Body, Depends, FastAPI, HTTPException

from medra.atomic import append_line, write_atomic
from medra.learning.consolidate import WEEKDAYS, alarm_choice
from medra.learning.learners import at, clock, minutes
from medra.schedule import latest_slot, missed
from medra.settings import Settings

log = logging.getLogger("medra")

# What tonight's alarm can be: armed (the phone rings at ring_at + grace unless told otherwise), disarmed (nobody rings
# tonight), verified (the house woke the person, the phone stays silent), off (no wake tonight, or the Despertador is off).
STATES = ("armed", "disarmed", "verified", "off")
# What a night can be marked as. armed takes a mark back.
MARKS = ("armed", "disarmed", "verified")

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


def ring_epoch(morning: str, hm: str, zone: Any = None) -> int:
    """[morning]'s [hm] (HH:MM) as seconds since the epoch, read in [zone] (a ZoneInfo), or the server's own zone. The zone of
    that morning is used, so a night across a daylight saving change rings at the right hour."""
    h, m = (int(p) for p in hm.split(":"))
    local = datetime.combine(date.fromisoformat(morning), datetime.min.time()).replace(hour=h, minute=m)
    return int((local.replace(tzinfo=zone) if zone is not None else local.astimezone()).timestamp())


def night_id(row: dict[str, Any]) -> str | None:
    """The id of an evening's alarm: its morning and time, so working it out again to another time is another night."""
    return f"{row['for']}T{row['time']}" if row.get("for") and row.get("time") else None


def tonight_of(mode: str, newest: dict[str, Any] | None, marks: dict[str, str], grace_minutes: int, zone: Any = None, in_shadow: bool = False) -> dict[str, Any]:
    """Tonight's alarm as the phone reads it, from the newest evening kept and the marks given to it. In shadow the phone
    stays silent unless [in_shadow] (`alarm_clock.fallback_in_shadow`), since the old alarm still wakes the person."""
    grace = grace_minutes * 60
    nid = night_id(newest) if newest else None
    if mode == "off" or nid is None or (mode == "shadow" and not in_shadow):
        return {"ring_at_epoch": None, "grace_seconds": grace, "state": "off", "night_id": None}
    state = marks.get(nid, "armed")
    return {"ring_at_epoch": ring_epoch(newest["for"], newest["time"], zone), "grace_seconds": grace, "state": state if state in STATES else "armed", "night_id": nid}


class AlarmClock:
    """The Despertador's evenings, kept in `alarm_clock.dir`. [learner] gives the calendar signal and the sleep learned."""

    def __init__(self, settings: Settings, learner: Any, now: Callable[[], datetime] | None = None):
        self.settings = settings
        self.learner = learner
        self.now = now or (lambda: datetime.now().astimezone())
        self.lock = asyncio.Lock()
        # Called when tonight's alarm changes (a new evening, a mark): the server pushes "check now" to the phone.
        self.on_change: Callable[[], None] = lambda: None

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
        self.changed()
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

    # --- tonight's alarm on the phone -------------------------------------------------------------------------------------

    def zone(self) -> Any:
        from zoneinfo import ZoneInfo

        return ZoneInfo(self.settings.wake_timezone) if self.settings.wake_timezone else None

    def marks(self) -> dict[str, str]:
        found = self.state().get("marks")
        return {str(k): str(v) for k, v in found.items()} if isinstance(found, dict) else {}

    def tonight(self) -> dict[str, Any]:
        """Tonight's alarm for the phone: when to ring (an absolute moment), the grace after it, its state and its id."""
        nights = self.nights()
        a = self.settings.alarm_clock
        return tonight_of(a.mode, nights[0] if nights else None, self.marks(), a.grace_minutes, self.zone(), a.fallback_in_shadow)

    def mark(self, nid: str, state: str) -> dict[str, Any] | None:
        """Marks tonight's alarm [state] (verified when the house woke the person, disarmed when nobody should ring, armed to
        take a mark back) and pushes the change to the phone. None when [nid] is not tonight's night: a check that comes late
        never marks the next one."""
        if state not in MARKS:
            raise ValueError(f"a night is marked one of {', '.join(MARKS)}")
        now = self.tonight()
        if now["night_id"] is None or now["night_id"] != nid:
            return None
        if now["state"] != state:
            kept = {r for r in (night_id(x) for x in self.nights()) if r}
            marks = {k: v for k, v in self.marks().items() if k in kept}
            marks[nid] = state
            write_atomic(self.folder / "state.json", json.dumps({**self.state(), "marks": marks}, indent=2))
            self.changed()
        return self.tonight()

    def changed(self) -> None:
        try:
            self.on_change()
        except Exception:
            log.exception("telling the phone that tonight's alarm changed failed")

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

    @app.get("/alarm-clock/tonight", dependencies=[Depends(authorize)])
    async def alarm_clock_tonight() -> dict[str, Any]:
        """Tonight's alarm for the phone: `ring_at_epoch` (seconds), `grace_seconds`, `state` (armed, disarmed, verified or
        off) and `night_id`. The phone rings at ring_at + grace unless the state is verified or disarmed."""
        return clock_.tonight()

    @app.post("/alarm-clock/tonight", dependencies=[Depends(authorize)])
    async def alarm_clock_mark(body: dict[str, Any] = Body(...)) -> dict[str, Any]:
        """Marks tonight's alarm: `{night_id, state}` with state verified, disarmed or armed. 409 when the night is not
        tonight's; the phone is told through the push."""
        state, nid = str(body.get("state") or ""), str(body.get("night_id") or "")
        if state not in MARKS:
            raise HTTPException(422, f"state is one of {', '.join(MARKS)}")
        async with clock_.lock:
            found = clock_.mark(nid, state)
        if found is None:
            raise HTTPException(409, "that night is not tonight's")
        return found
