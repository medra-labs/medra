"""The Despertador in shadow (docs/plans/v1-and-phase-6.md, Phase 6 P1).

Each evening at `alarm_clock.at` it works out when to wake the person tomorrow and keeps it, with why and the steps it
would take, as one line in `alarm_clock.dir/nights.jsonl`. The time is, in order:

1. a "Despertar" event of tomorrow in the phone's calendar signal (`alarm_clock.calendar_names`, by title or calendar
   name): its start is the wake time, on any day;
2. otherwise, on one of `alarm_clock.days`, the same rule as the adviser's proposed alarm (`alarm_choice` in
   learning/consolidate.py, with `learning.alarm`'s lead time and earliest time): the first event minus the lead, or the
   usual waking time the sleep learner found.

With `alarm_clock.rule` set to `after_sleep` (Phase 6 P3, the rule Jose's old alarm planner follows), step 2 is instead:
the time kept from a "Despertar" of the same weekday when the calendar cannot be read; else, worked out again each morning
at `after_sleep.plan_at`, the last time the screen went off last night plus `after_sleep.sleep_hours`, capped at
`after_sleep.weekend_latest` on a weekend day; a holiday counts as a weekend day and its "Despertar" does not count. The
steps then start `after_sleep.start_lead_minutes` before the wake time, so the light has dawned when it is time to get up.

The steps (light, then TV a gap later) are params with their own offsets from when the steps start. Nothing fires: in
shadow it only keeps the line, with what the Despertador's routine (`alarm_clock.routine`, a template the person fills and
installs by hand, always paused) would do and when, and `active` is refused until firing and checking what fired is built,
so it works as shadow and says so. Nothing calls Home Assistant here. The time another alarm chose for a morning can be
given (POST /alarm-clock/compare), and the report puts both side by side.

It runs at a time, so it is a row of the schedule table (medra/schedule.py), and so is the morning plan: the evening is marked before the work, a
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
import math
import re
from collections.abc import Awaitable, Callable
from datetime import date, datetime, time, timedelta
from pathlib import Path
from typing import Any

from fastapi import Body, Depends, FastAPI, HTTPException

from medra.atomic import append_line, write_atomic
from medra.learning.consolidate import WEEKDAYS, alarm_choice
from medra.learning.learners import at, clock, minutes, parse_clock
from medra.learning.store import SIGNALS
from medra.schedule import latest_slot, missed
from medra.settings import AfterSleepRule, Settings

log = logging.getLogger("medra")

# What tonight's alarm can be: armed (the phone rings at ring_at + grace unless told otherwise), disarmed (nobody rings
# tonight), verified (the house woke the person, the phone stays silent), off (no wake tonight, or the Despertador is off).
STATES = ("armed", "disarmed", "verified", "off")
# What a night can be marked as. armed takes a mark back.
MARKS = ("armed", "disarmed", "verified")

class ChangeRefused(Exception):
    """A change by hand that cannot be kept: [status] as HTTP says it, and why in a line."""

    def __init__(self, status: int, why: str):
        super().__init__(why)
        self.status = status


# The id of the alarm the old Despertador is carried over as (medra/alarms.py): its rows in nights.jsonl have no `alarm`.
LEGACY = "despertador"

REFUSED = "active is not built yet (it comes with firing and checking, P3), so it works as shadow and fires nothing"


def wake_events(events: list[dict[str, Any]], morning: date, names: list[str]) -> list[dict[str, Any]]:
    """Tomorrow's events with a time that are a wake time themselves: titled, or in a calendar named, one of [names]."""
    wanted = {n.strip().casefold() for n in names if n.strip()}

    def named(e: dict[str, Any]) -> bool:
        return any((e.get(k) or "").strip().casefold() in wanted for k in ("title", "calendar"))

    return sorted((e for e in events if not e.get("all_day") and at(e["start"]).date() == morning and named(e)), key=lambda e: e["start"])


def holiday_of(events: list[dict[str, Any]], morning: date, names: list[str]) -> str | None:
    """The holiday [morning] is, when the calendar says so: an all-day event of that day in a calendar named, or titled,
    one of [names]. Its title, or None."""
    wanted = {n.strip().casefold() for n in names if n.strip()}
    for e in events:
        if e.get("all_day") and at(e["start"]).date() == morning and any((e.get(k) or "").strip().casefold() in wanted for k in ("title", "calendar")):
            return str(e.get("title") or e.get("calendar"))
    return None


def last_screen_off(screen: list[dict[str, Any]], since: datetime, until: datetime) -> datetime | None:
    """The last time the screen went off between [since] and [until]: when the person put the phone down for the night."""
    offs = [at(i["at"]) for i in screen if i.get("state") == "off" and since <= at(i["at"]) <= until]
    return max(offs) if offs else None


def after_sleep_choice(
    morning: date, holiday: str | None, screen_off: datetime | None, cached: dict[str, Any] | None, planning: int | None, calendar_fresh: bool, r: AfterSleepRule
) -> tuple[int | None, str, str]:
    """The after_sleep rule when the calendar has no "Despertar" for [morning]: the wake time in minutes from that
    midnight (or None), where it came from and why. [cached] is the newest "Despertar" kept for the same weekday; it counts
    only when the calendar cannot be read. [planning] is the minute of [morning] it is worked out at, or None in the
    evening, when last night is not known yet."""
    weekend = holiday is not None or morning.isoweekday() in r.weekend_days
    said = f"{holiday} is a holiday, so a \"Despertar\" does not count and it is a weekend day; " if holiday else ""
    if not calendar_fresh and cached and not holiday:
        why = f"the calendar could not be read, and {cached['time']} was the \"Despertar\" of {WEEKDAYS[morning.weekday()]} {cached['for']}"
        return parse_clock(cached["time"]), "cache", why
    if planning is None:
        return None, "after_sleep_later", f"{said}there is no \"Despertar\" in the calendar, so it is worked out at {r.plan_at} from when the screen went off last night"
    if screen_off is None:
        return None, "nothing", f"{said}there is no \"Despertar\" in the calendar and the screen did not go off last night, as far as Medra knows"
    off = minutes(screen_off) - (1440 if screen_off.date() < morning else 0)
    wake = math.ceil((off + r.sleep_hours * 60) / r.round_minutes) * r.round_minutes
    why = f"{said}there is no \"Despertar\" in the calendar; the screen went off at {clock(off)} and {r.sleep_hours:g} h of sleep make {clock(wake)}"
    latest = parse_clock(r.weekend_latest)
    if weekend and wake > latest:
        wake = latest
        why += f", capped at {r.weekend_latest} on a weekend day"
    if wake - r.start_lead_minutes < planning:
        return None, "passed", f"{why}, but its start ({clock(wake - r.start_lead_minutes)}) had passed when it was planned at {clock(planning)}"
    return wake, "after_sleep", why


def steps_from(start: int | None, settings: Settings) -> list[dict[str, Any]]:
    """Each step of `alarm_clock.steps` at its time from when the steps start ([start], minutes from midnight, or None)."""
    return [{"kind": s.kind, "entity": s.entity, "at": clock(start + s.offset_minutes) if start is not None else None} for s in settings.alarm_clock.steps]


def start_of(wake: int | None, settings: Settings) -> int | None:
    """When the steps start for a wake at [wake]: before it by the lead with the after_sleep rule, at it otherwise."""
    if wake is None:
        return None
    a = settings.alarm_clock
    return wake - (a.after_sleep.start_lead_minutes if a.rule == "after_sleep" else 0)


def wake_text(morning: date, wake: int | None, start: int | None, why: str) -> str:
    day = WEEKDAYS[morning.weekday()]
    if wake is None:
        return f"Medra would not wake you on {day} {morning.isoformat()}, because {why}."
    text = f"Medra would wake you on {day} {morning.isoformat()} at {clock(wake)}, because {why}."
    if start != wake:
        text += f" The light and the TV would start at {clock(start)}."
    return text


def work_out(
    events: list[dict[str, Any]],
    sleep: dict[str, Any] | None,
    morning: date,
    settings: Settings,
    screen_off: datetime | None = None,
    cached: dict[str, Any] | None = None,
    calendar_fresh: bool = True,
    planning: int | None = None,
) -> dict[str, Any]:
    """Tomorrow's wake as a row: the time (HH:MM, or None), when the steps start, where it came from, why in a line, and
    each step's time. The after_sleep rule also reads [screen_off], [cached], [calendar_fresh] and [planning]
    (after_sleep_choice). `because` holds the facts behind why, so an app says it in the person's language."""
    a, lead = settings.alarm_clock, settings.learning.alarm
    r = a.after_sleep
    after = a.rule == "after_sleep"
    day = WEEKDAYS[morning.weekday()]
    holiday = holiday_of(events, morning, r.holiday_calendars) if after and r.holidays == "weekend" else None
    asked = [] if holiday else wake_events(events, morning, a.calendar_names)
    wake: int | None = None
    because: dict[str, Any] = {"holiday": holiday} if holiday else {}
    if asked:
        wake, source = minutes(at(asked[0]["start"])), "calendar"
        why = f"the \"{asked[0].get('title') or asked[0].get('calendar')}\" event in the calendar is at {clock(wake)}"
        because["title"] = asked[0].get("title") or asked[0].get("calendar")
    elif morning.isoweekday() not in a.days:
        source, why = "not_a_day", f"{day} is not one of its days"
    elif after:
        wake, source, why = after_sleep_choice(morning, holiday, screen_off, cached, planning, calendar_fresh, r)
        if source == "cache" and cached:
            because.update({"from": cached["for"], "at": cached["time"]})
        elif source == "after_sleep_later":
            because["plan_at"] = r.plan_at
        elif source in ("after_sleep", "passed") and screen_off is not None:
            off = minutes(screen_off) - (1440 if screen_off.date() < morning else 0)
            because.update({"off": clock(off), "hours": r.sleep_hours, "capped": r.weekend_latest if "capped" in why else None})
    else:
        found = alarm_choice(events, sleep, morning, lead.lead_minutes, lead.earliest)
        if found is None:
            source, why = "nothing", f"there is no event with a time, no usual waking time learned, or the time would be before {lead.earliest}"
            because["earliest"] = lead.earliest
        else:
            wake, why, source = found
            timed = [e for e in events if not e.get("all_day") and at(e["start"]).date() == morning]
            if source == "first_event" and timed:
                first = min(timed, key=lambda e: e["start"])
                because.update({"title": first.get("title") or "", "event_at": clock(minutes(at(first["start"]))), "lead": lead.lead_minutes})
    start = start_of(wake, settings)
    return {
        "for": morning.isoformat(),
        "rule": a.rule,
        "time": clock(wake) if wake is not None else None,
        "starts": clock(start) if start is not None else None,
        "source": source,
        "why": why,
        "because": because,
        "steps": steps_from(start, settings),
        "text": wake_text(morning, wake, start, why),
    }


# What a change by hand keeps of the row the rule worked out, so taking the change back gives that row again.
RULED = ("time", "starts", "source", "why", "because", "steps", "text")


def by_rule(row: dict[str, Any]) -> dict[str, Any]:
    """[row] as the rule worked it out, without any change by hand."""
    ruled = row.get("by_rule")
    out = {k: v for k, v in row.items() if k != "by_rule"}
    return {**out, **ruled} if isinstance(ruled, dict) else out


def by_hand(row: dict[str, Any], hand: dict[str, Any] | None, settings: Settings) -> dict[str, Any]:
    """[row] with the person's change for its morning ([hand]: `time` HH:MM, or None to skip that morning), the rule's own
    row kept in `by_rule`. No change, the rule's row."""
    ruled = by_rule(row)
    if hand is None:
        return ruled
    morning = date.fromisoformat(ruled["for"])
    hm = hand.get("time")
    wake = parse_clock(hm) if hm else None
    start = start_of(wake, settings)
    was = f"{ruled['time']} without the change" if ruled.get("time") else "no wake without the change"
    why = f"the person changed it by hand ({was})" if wake is not None else f"the person skipped this morning by hand ({was})"
    return {
        **ruled,
        "time": clock(wake) if wake is not None else None,
        "starts": clock(start) if start is not None else None,
        "source": "hand" if wake is not None else "skipped",
        "why": why,
        "because": {"rule_time": ruled.get("time"), "given": hand.get("given")},
        "steps": steps_from(start, settings),
        "text": wake_text(morning, wake, start, why),
        "by_rule": {k: ruled.get(k) for k in RULED},
    }


# --- the routine's template (services/routines/despertador.json) -------------------------------------------------------

# One way to fill a ${name} for every template (wake/templates.py).
from medra.wake.templates import slotted  # noqa: E402


def filled_routine(settings: Settings) -> dict[str, Any]:
    """The Despertador's routine as the person's values fill it: `routine` (what POST /agents/{agent}/routines takes,
    always paused), `agent`, `missing` (the slots with no value), `ready` (none missing and the routine valid) and `error`
    (why it is not valid, or None). Never installed here."""
    from pydantic import ValidationError

    from medra.steps import validate
    from medra.wake.routines import Routine, RoutineChange

    r = settings.alarm_clock.routine
    try:
        template = json.loads(r.template.read_text())
    except (OSError, json.JSONDecodeError) as error:
        return {"routine": None, "agent": r.agent, "missing": [], "needs": {}, "ready": False, "error": f"the template cannot be read ({type(error).__name__})"}
    values = {name: (spec or {}).get("default") for name, spec in (template.get("slots") or {}).items()} | dict(r.slots)
    # A slot's value may hold other slots (the speech's prompt holds the person's name): those are filled first.
    for _ in range(3):
        values = {k: slotted(v, values, set()) for k, v in values.items()}
    missing: set[str] = set()
    routine = {**slotted(template.get("routine") or {}, values, missing), "paused": True}
    error = None
    try:
        change = RoutineChange.model_validate(routine)
        now = datetime.now().astimezone()
        validate(Routine(id="template", agent=r.agent, conversation="template", created=now, since=now, **change.model_dump(exclude_none=True)), settings)
    except (ValidationError, ValueError) as found:
        error = str(found).splitlines()[0] or type(found).__name__
    # What each of the Despertador's steps (`alarm_clock.steps`, and the speech) still lacks, from the template's `needs`.
    needs = {str(k): sorted({str(x) for x in v if x in missing}) for k, v in (template.get("needs") or {}).items() if isinstance(v, list)}
    return {"routine": routine, "agent": r.agent, "missing": sorted(missing), "needs": needs, "ready": not missing and error is None, "error": error}


def would_do(routine: dict[str, Any] | None, start: str | None) -> list[dict[str, Any]]:
    """What the routine would do on a morning whose steps start at [start] (HH:MM): one line per step at its time when
    nothing is retried (a call, a check, a wait), and the model turn that writes the speech, in the order they come."""
    if not routine or start is None:
        return []
    begin = parse_clock(start)
    seconds = 0.0
    out: list[tuple[float, dict[str, Any]]] = []
    prepare = routine.get("prepare") or {}
    if prepare:
        offset = prepare.get("at_offset_min")
        late = offset * 60.0 if isinstance(offset, int) else 0.0
        out.append((late, {"at": clock(begin + late / 60), "kind": "model", "line": f"the model turn writes \"{prepare.get('key')}\""}))
    for step in routine.get("steps") or []:
        args = step.get("args") or {}
        if step.get("kind") == "wait":
            line = f"wait {step.get('seconds')} s"
        elif step.get("kind") == "check":
            line = f"GET {args.get('url')} {step.get('pointer')} {step.get('op')} {json.dumps(step.get('value'), ensure_ascii=False)}"
        else:
            body = json.dumps(args.get("body"), ensure_ascii=False) if "body" in args else ""
            line = f"{str(args.get('method') or 'GET').upper()} {args.get('url')} {body}".strip()
        out.append((seconds, {"at": clock(begin + seconds / 60), "kind": step.get("kind"), "line": line}))
        if step.get("kind") == "wait" and isinstance(step.get("seconds"), int | float):
            seconds += float(step["seconds"])
    return [row for _, row in sorted(out, key=lambda x: x[0])]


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
        # The old Despertador is one alarm among the person's (medra/alarms.py, the one with `legacy`): its mode and days
        # come from there once the alarms are kept. Unset, they are the settings', as before.
        self.legacy: Callable[[], dict[str, Any] | None] = lambda: None
        # Whether an active alarm fires what it does at home (medra/alarms.py). False, active is refused and works as shadow.
        self.fires = False
        # What runs after each pass, set by the alarms (medra/alarms.py, Alarms.tick).
        self.after_tick: Callable[[], Awaitable[None]] | None = None

    def mode(self) -> str:
        """The old Despertador's mode: its alarm's (off while that alarm is off), or the setting before the alarms are kept."""
        found = self.legacy()
        if found is None:
            return self.settings.alarm_clock.mode
        return str(found.get("mode") or "off") if found.get("on", True) else "off"

    def ruling(self, days: list[int] | None = None) -> Settings:
        """The settings the rule works the time out with: the old Despertador's days ([days], or its alarm's)."""
        found = self.legacy()
        wanted = days if days is not None else (found or {}).get("days")
        if not wanted:
            return self.settings
        copy = self.settings.model_copy()
        copy.alarm_clock = self.settings.alarm_clock.model_copy(update={"days": sorted(set(wanted))})
        return copy

    @property
    def folder(self) -> Path:
        return self.settings.alarm_clock.dir

    # --- what it reads ---------------------------------------------------------------------------------------------------

    def runs(self) -> bool:
        """Whether it works anything out: not off, the server takes signals, and it has something to go on (the calendar
        allowed, or the sleep learned). Its row in the features table says the same."""
        lr = self.settings.learning
        return self.mode() != "off" and lr.enabled and (self.learner.store.kind_on("calendar") or self.learner.runs("sleep"))

    def make(self, morning: date, planning: datetime | None = None) -> dict[str, Any]:
        """Works out [morning]'s wake from what the learner has now, with the person's change for it when there is one
        (set_time). [planning] is the moment of the morning plan (the after_sleep rule), when last night is known; None
        in the evening."""
        return by_hand(self.ruled(morning, planning), self.hands().get(morning.isoformat()), self.settings)

    def ruled(self, morning: date, planning: datetime | None = None, days: list[int] | None = None) -> dict[str, Any]:
        """[morning]'s wake as the rule works it out, before any change by hand."""
        sleep = self.sleep()
        if self.settings.alarm_clock.rule != "after_sleep":
            return work_out(self.learner.calendar(morning, morning), sleep, morning, self.ruling(days))
        r = self.settings.alarm_clock.after_sleep
        off = None
        if planning is not None:
            # The night starts when the sleep learner's does (`learning.sleep.night_from`) the evening before.
            hour, minute = divmod(parse_clock(self.settings.learning.sleep.night_from), 60)
            night = datetime.combine(morning - timedelta(days=1), time(hour, minute), tzinfo=planning.tzinfo)
            off = last_screen_off(self.screen(morning), night, planning)
        return work_out(
            self.learner.calendar(morning, morning),
            sleep,
            morning,
            self.ruling(days),
            screen_off=off,
            cached=self.cached(morning, r.cache_days),
            calendar_fresh=self.calendar_fresh(r.calendar_fresh_hours),
            planning=minutes(planning) if planning is not None else None,
        )

    def sleep(self) -> dict[str, Any] | None:
        """The sleep window learned (start, end, hours), when the sleep learner runs."""
        return self.learner.facts_value("sleep.window") if self.learner.runs("sleep") else None

    def screen(self, morning: date) -> list[dict[str, Any]]:
        """The screen signal of the night before [morning], when the person allows it."""
        store = getattr(self.learner, "store", None)
        if store is None or not store.kind_on("screen") or not hasattr(store, "read"):
            return []
        return store.read("screen", morning - timedelta(days=1), morning)

    def calendar_fresh(self, hours: float) -> bool:
        """Whether the calendar can be read: allowed, and the phone sent it at most [hours] ago (its newest day kept)."""
        store = getattr(self.learner, "store", None)
        if store is None or not store.kind_on("calendar"):
            return False
        try:
            folder = Path(store.root) / SIGNALS / "calendar"
            newest = max((f.stat().st_mtime for f in folder.glob("*.jsonl")), default=None)
        except (AttributeError, OSError, TypeError):
            return True
        return newest is not None and self.now().timestamp() - newest <= hours * 3600

    def cached(self, morning: date, days: int) -> dict[str, Any] | None:
        """The newest "Despertar" kept for [morning]'s weekday at most [days] days before it: what the calendar said last."""
        oldest = (morning - timedelta(days=days)).isoformat()
        for row in self.nights():
            day = str(row.get("for") or "")
            try:
                same = date.fromisoformat(day).weekday() == morning.weekday()
            except ValueError:
                continue
            if row.get("source") == "calendar" and row.get("time") and same and oldest <= day < morning.isoformat():
                return {"for": day, "time": row["time"]}
        return None

    # --- what it keeps ---------------------------------------------------------------------------------------------------

    def state(self) -> dict[str, Any]:
        try:
            found = json.loads((self.folder / "state.json").read_text())
        except (OSError, json.JSONDecodeError):
            return {}
        return found if isinstance(found, dict) else {}

    def nights(self, alarm: str | None = LEGACY) -> list[dict[str, Any]]:
        """Every evening kept for [alarm], newest first: the old Despertador's by default (rows with no `alarm`), every
        alarm's with None."""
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
            if isinstance(row, dict) and (alarm is None or str(row.get("alarm") or LEGACY) == alarm):
                rows.append(row)
        # Two rows made in the same second: the one written later is the newer.
        return [r for _, r in sorted(enumerate(rows), key=lambda x: (str(x[1].get("made")), x[0]), reverse=True)]

    def keep(self, row: dict[str, Any]) -> None:
        append_line(self.folder / "nights.jsonl", json.dumps(row, ensure_ascii=False))
        oldest = (self.now().date() - timedelta(days=self.settings.alarm_clock.keep_days)).isoformat()
        rows = self.nights(None)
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
            row = self.row(now, "schedule" if slot is not None else "hand", self.make(morning))
            self.keep(row)
        self.changed()
        return row

    def row(self, now: datetime, trigger: str, worked: dict[str, Any]) -> dict[str, Any]:
        """A morning worked out, as it is kept: when and how, the mode, the time and why, and what the routine would do."""
        a = self.settings.alarm_clock
        row = {"made": now.isoformat(timespec="seconds"), "trigger": trigger, "mode": self.mode(), **worked, "fired": False}
        filled = filled_routine(self.settings)
        row["would"] = would_do(filled["routine"], worked.get("starts"))
        if self.mode() == "active" and not self.fires:
            row["refused"] = REFUSED
        return row

    def plan_slot(self, now: datetime) -> datetime | None:
        """The morning plan's slot that is due at [now], with the after_sleep rule only."""
        if not self.runs() or self.settings.alarm_clock.rule != "after_sleep":
            return None
        return latest_slot(now, self.settings.alarm_clock.after_sleep.plan_at, self.state().get("planned"))

    def replan(self, morning: date, now: datetime) -> dict[str, Any]:
        """[morning]'s wake worked out again at [now], that same morning, when last night is known."""
        return self.make(morning, planning=now)

    async def plan(self, slot: datetime) -> dict[str, Any] | None:
        """The morning plan (the after_sleep rule): at `after_sleep.plan_at` it works out that morning's wake again, from
        the calendar as it is now and from when the screen went off last night, and keeps it as the newest row, so the
        phone reads it. Marked first, like the evening; one past its short catch-up window is skipped. Fires nothing."""
        async with self.lock:
            now = self.now()
            write_atomic(self.folder / "state.json", json.dumps({**self.state(), "planned": slot.date().isoformat()}, indent=2))
            if missed(self.settings, "alarm_clock_plan", now, slot):
                log.info("the Despertador's morning plan of %s was missed while the server was down", slot.date())
                return None
            row = self.row(now, "plan", self.replan(slot.date(), now))
            self.keep(row)
        self.changed()
        return row

    async def tick(self) -> dict[str, Any] | None:
        now = self.now()
        planned = self.plan_slot(now)
        if planned is not None:
            await self.plan(planned)
        slot = self.slot(now)
        row = None if slot is None else await self.evening(slot)
        if self.after_tick is not None:
            # The alarms (medra/alarms.py): their plans after the old Despertador's rows, then what is due of each.
            await self.after_tick()
        return row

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
        return tonight_of(self.mode(), nights[0] if nights else None, self.marks(), a.grace_minutes, self.zone(), a.fallback_in_shadow)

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

    # --- a change by hand: the next morning's time, from the Despertador app -------------------------------------------

    def hands(self) -> dict[str, dict[str, Any]]:
        """The person's changes by morning: `time` (HH:MM, or None for a morning skipped) and when it was given."""
        found = self.state().get("hand")
        return {str(k): v for k, v in found.items() if isinstance(v, dict)} if isinstance(found, dict) else {}

    def next_morning(self) -> date:
        """The morning the app shows and may change: the newest one worked out, while it is not past; else today, before
        that morning's plan (`after_sleep.plan_at`) has run; else tomorrow."""
        now = self.now()
        today = now.date()
        nights = self.nights()
        if nights:
            try:
                newest = date.fromisoformat(str(nights[0].get("for")))
            except ValueError:
                newest = None
            if newest is not None and newest >= today:
                return newest
        if now.strftime("%H:%M") < self.settings.alarm_clock.after_sleep.plan_at:
            return today
        return today + timedelta(days=1)

    def set_time(self, morning: date, hm: str | None, undo: bool = False) -> dict[str, Any]:
        """The person's change for the next morning: a time (HH:MM), None to skip that morning, or [undo] to take the
        change back to what the rule works out. It changes only Medra's own plan (the row tonight's alarm is read from)
        and never calls Home Assistant or another alarm. It keeps the morning as the newest row, reads it back, and fails
        unless the newest row, which tonight's alarm reads, now shows what was asked. The caller holds the lock."""
        if self.mode() == "off":
            raise ChangeRefused(409, "the Despertador is off")
        wanted = self.next_morning()
        if morning != wanted:
            raise ChangeRefused(409, f"only the next morning ({wanted.isoformat()}) can be changed")
        if hm is not None:
            parse_clock(hm)
        now = self.now()
        key = morning.isoformat()
        hands = {k: v for k, v in self.hands().items() if k >= now.date().isoformat()}
        if undo:
            hands.pop(key, None)
        else:
            hands[key] = {"time": hm, "given": now.isoformat(timespec="seconds")}
        write_atomic(self.folder / "state.json", json.dumps({**self.state(), "hand": hands}, indent=2))
        kept = next((r for r in self.nights() if r.get("for") == key), None)
        base = by_rule(kept) if kept else self.ruled(morning)
        dropped = ("made", "trigger", "mode", "fired", "would", "refused")
        worked = {k: v for k, v in by_hand(base, hands.get(key), self.settings).items() if k not in dropped}
        self.keep(self.row(now, "change", worked))
        shown = self.nights()[0]
        expected = base.get("time") if undo else hm
        if shown.get("for") != key or shown.get("time") != expected or (hands.get(key) or None) != (self.hands().get(key) or None):
            raise ChangeRefused(500, "the change was kept but the Despertador does not show it")
        self.changed()
        return shown

    def app_view(self) -> dict[str, Any]:
        """What the Despertador app shows (apps/alarm.py): the next morning (kept, or worked out now when no evening has
        yet), the person's change for it, the routine's readiness by step, the week around it, and the latest rows."""
        a = self.settings.alarm_clock
        today = self.now().date()
        morning = self.next_morning()
        key = morning.isoformat()
        nights = self.nights()
        newest: dict[str, dict[str, Any]] = {}
        for row in nights:
            newest.setdefault(str(row.get("for")), row)
        filled = filled_routine(self.settings)
        on = self.mode() != "off"
        upcoming = newest.get(key) or (self.make(morning) if on else None)
        if upcoming is not None and "would" not in upcoming:
            upcoming = {**upcoming, "would": would_do(filled["routine"], upcoming.get("starts"))}
        others = self.others()
        monday = morning - timedelta(days=morning.weekday())
        week = []
        for i in range(7):
            day = monday + timedelta(days=i)
            row = newest.get(day.isoformat())
            ahead = row is None and on and day > morning
            if ahead:
                row = self.make(day)
            found = row or {}
            week.append({"for": day.isoformat(), "time": found.get("time"), "source": found.get("source"), "ahead": ahead, "other": (others.get(day.isoformat()) or {}).get("time")})
        return {
            "mode": self.mode(),
            "working": self.runs(),
            "rule": a.rule,
            "today": today.isoformat(),
            "morning": key,
            "next": upcoming,
            "hand": self.hands().get(key),
            "sleep": self.sleep(),
            "sleep_hours": a.after_sleep.sleep_hours,
            "routine": {k: filled[k] for k in ("ready", "missing", "error", "needs")},
            "week": week,
            "made": [{k: r.get(k) for k in ("made", "trigger", "for", "time", "source")} for r in nights[: a.app_rows]],
        }

    # --- what others read ------------------------------------------------------------------------------------------------

    def lines(self) -> list[str]:
        """The last evening for the adviser (learning_read). Nothing while off or before the first one."""
        a = self.settings.alarm_clock
        found = self.nights()
        if self.mode() == "off" or not found:
            return []
        last = found[0]
        out = [f"Despertador ({self.mode()}, worked out {str(last['made'])[:16]}): {last['text']} Nothing fires; the person's own alarm still wakes them."]
        if self.mode() == "active" and not self.fires:
            out.append(f"- Active was refused: {REFUSED}.")
        return out

    def others(self) -> dict[str, dict[str, Any]]:
        found = self.state().get("others")
        return {str(k): v for k, v in found.items() if isinstance(v, dict)} if isinstance(found, dict) else {}

    def compare(self, morning: str, hm: str, source: str) -> dict[str, Any]:
        """Keeps the time another alarm chose for [morning] (the old system's, given by hand or by a script of the
        person's), so the report puts it beside Medra's. Mornings older than `keep_days` are dropped."""
        date.fromisoformat(morning)
        parse_clock(hm)
        oldest = (self.now().date() - timedelta(days=self.settings.alarm_clock.keep_days)).isoformat()
        others = {k: v for k, v in self.others().items() if k >= oldest}
        others[morning] = {"time": hm, "source": source, "given": self.now().isoformat(timespec="seconds")}
        write_atomic(self.folder / "state.json", json.dumps({**self.state(), "others": others}, indent=2))
        return self.side_by_side()[morning]

    def side_by_side(self) -> dict[str, dict[str, Any]]:
        """Each morning with another alarm's time: Medra's newest time for it, the other's, and the minutes between."""
        newest: dict[str, dict[str, Any]] = {}
        for row in self.nights():
            newest.setdefault(str(row.get("for")), row)
        out = {}
        for morning, other in sorted(self.others().items()):
            mine = newest.get(morning) or {}
            diff = parse_clock(mine["time"]) - parse_clock(other["time"]) if mine.get("time") and other.get("time") else None
            out[morning] = {"for": morning, "medra": mine.get("time"), "medra_source": mine.get("source"), "other": other.get("time"), "other_source": other.get("source"), "minutes": diff}
        return out

    def report(self) -> dict[str, Any]:
        """Its params, how far the shadow week is, the mornings side by side with another alarm, and every evening kept,
        newest first."""
        a, lead = self.settings.alarm_clock, self.settings.learning.alarm
        nights = self.nights()
        evenings = sorted({str(r.get("for")) for r in nights if r.get("trigger") == "schedule"})
        return {
            "mode": self.mode(),
            "runs": self.runs(),
            "params": {
                "rule": a.rule,
                "days": a.days,
                "steps": [s.model_dump() for s in a.steps],
                "lead_minutes": lead.lead_minutes,
                "earliest": lead.earliest,
                "at": a.at,
                "calendar_names": a.calendar_names,
                "after_sleep": a.after_sleep.model_dump(),
            },
            "shadow": {"evenings": len(evenings), "needed": a.shadow_days, "enough": len(evenings) >= a.shadow_days},
            "compared": list(self.side_by_side().values()),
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
        if clock_.mode() == "off":
            return {"row": None, "reason": "off"}
        return {"row": await clock_.evening()}

    @app.post("/alarm-clock/compare", dependencies=[Depends(authorize)])
    async def alarm_clock_compare(body: dict[str, Any] = Body(...)) -> dict[str, Any]:
        """The time another alarm chose for a morning: `{for: YYYY-MM-DD, time: HH:MM, source}` (source says whose, "hermes"
        by default). Kept beside Medra's for the shadow comparison; it changes nothing else."""
        morning, hm, source = str(body.get("for") or ""), str(body.get("time") or ""), str(body.get("source") or "hermes")[:40]
        if not re.fullmatch(r"\d{4}-\d{2}-\d{2}", morning) or not re.fullmatch(r"([01]\d|2[0-3]):[0-5]\d", hm):
            raise HTTPException(422, "for is a date as YYYY-MM-DD and time is HH:MM")
        try:
            date.fromisoformat(morning)
        except ValueError as error:
            raise HTTPException(422, "for is a date as YYYY-MM-DD") from error
        async with clock_.lock:
            return clock_.compare(morning, hm, source)

    @app.get("/alarm-clock/routine", dependencies=[Depends(authorize)])
    async def alarm_clock_routine() -> dict[str, Any]:
        """The Despertador's routine as the person's values fill it (`alarm_clock.routine`), always paused, with the slots
        still missing and whether it is valid. Nothing is installed: the person adds it to its agent by hand."""
        return filled_routine(clock_.settings)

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

    @app.post("/alarm-clock/time", dependencies=[Depends(authorize)])
    async def alarm_clock_time(body: dict[str, Any] = Body(...)) -> dict[str, Any]:
        """The person's change for the next morning: `{for: YYYY-MM-DD, time: HH:MM}`, `time: null` to skip it, or
        `undo: true` to go back to what the rule works out. Only Medra's own plan changes. It answers with the row as read
        back and tonight's alarm; 409 for another morning or while off."""
        try:
            return await change_time(clock_, body)
        except ChangeRefused as error:
            raise HTTPException(error.status, str(error)) from error


HM = re.compile(r"([01]\d|2[0-3]):[0-5]\d")


async def change_time(clock_: AlarmClock, args: dict[str, Any]) -> dict[str, Any]:
    """The one way a change by hand comes in, for the endpoint and the app's tool: checked, kept under the lock, read back."""
    morning, hm, undo = str(args.get("for") or ""), args.get("time"), args.get("undo") is True
    try:
        day = date.fromisoformat(morning) if re.fullmatch(r"\d{4}-\d{2}-\d{2}", morning) else None
    except ValueError:
        day = None
    if day is None:
        raise ChangeRefused(422, "for is a date as YYYY-MM-DD")
    if not undo and hm is not None and not (isinstance(hm, str) and HM.fullmatch(hm)):
        raise ChangeRefused(422, "time is HH:MM, or null to skip that morning")
    async with clock_.lock:
        row = clock_.set_time(day, None if undo else hm, undo)
    return {"row": row, "tonight": clock_.tonight()}


def alarm_clock_tools(clock_: AlarmClock) -> list[Any]:
    """The Despertador app's part changes the next morning's time through `alarm_clock_set` (medra.tools.call). The app's
    template declares it and the person is asked once per app; agents are not given it by default."""
    from medra.harness.manifest import Effect
    from medra.tools.registry import Failed, Said, define

    async def run(args: dict[str, Any]) -> str:
        try:
            return json.dumps(await change_time(clock_, args), ensure_ascii=False)
        except ChangeRefused as error:
            return Failed(str(error))

    def said(args: dict[str, Any], language: str | None = None) -> Any:
        if args.get("undo") is True:
            return Said("alarm_clock_set.undo", {}, [])
        if args.get("time") is None:
            return Said("alarm_clock_set.skip", {}, [])
        return Said("alarm_clock_set", {"time": str(args.get("time"))}, [])

    return [
        define(
            "alarm_clock_set",
            {"en": "Changing the Despertador's time", "es": "Cambiando la hora del Despertador"},
            "Change the next morning's wake time in Medra's own Despertador plan: a time (HH:MM), null to skip that morning, "
            "or undo to go back to the rule. Nothing rings and nothing in the home is called. Answers with the row as read back.",
            {
                "for": {"type": "string", "maxLength": 10, "description": "The morning, YYYY-MM-DD: the next one the app shows."},
                "time": {"type": ["string", "null"], "maxLength": 5, "description": "HH:MM, or null to skip that morning."},
                "undo": {"type": "boolean", "description": "True to take the change back."},
            },
            Effect.WRITE,
            run,
            ["for"],
            describe=said,
        )
    ]
