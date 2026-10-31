"""What starts a routine (docs/PLATFORM.md, "Routines for many people", "Triggers").

A routine's `when` is a list of triggers, and any of them starts it. Every kind of trigger is one row of `TRIGGERS`, a
closed table: where it is noticed (the server or the phone), how late it may be, what it needs before a routine may use
it, which fields it takes, what it gives a step (`{{trigger.<field>}}`), and whether it is built yet. Old routines keep
working: `triggers_of` reads their `schedule` and `events` as triggers, so one function reads every routine.

`time`, `moment` and `calendar` are slots of the one scheduler (the waker's tick, under the catch-up rule of
medra/schedule.py): `time` is a cron expression, as before; `moment` is a time worked out from something else (the
Despertador's start, sunrise or sunset, an event of the calendar) with an offset; `calendar` is an event of the phone's
calendar starting, ending or lasting. `slots_of` gives the moments a trigger falls on between two times, from `Sources`.
"""

import math
import re
from collections.abc import Callable
from dataclasses import dataclass
from datetime import date, datetime, timedelta, timezone
from enum import StrEnum
from typing import Any, Literal

from cronsim import CronSim, CronSimError
from pydantic import BaseModel, ConfigDict, Field, model_validator

CLOCK = re.compile(r"^([01]\d|2[0-3]):([0-5]\d)$")


class Strict(BaseModel):
    model_config = ConfigDict(extra="forbid")


def _clock(value: str | None, field: str) -> tuple[int, int]:
    found = CLOCK.match(value or "")
    if not found:
        raise ValueError(f"{field} must be a time as HH:MM")
    return int(found.group(1)), int(found.group(2))


# Every kind of schedule, in the order the phone offers them, with the fields each takes (Schedule).
SCHEDULE_KINDS: dict[str, list[str]] = {"day": ["at"], "weekdays": ["at"], "hours": ["every", "start", "end"], "cron": ["cron"]}


class Schedule(Strict):
    """When a routine wakes. `day` and `weekdays` take `at`; `hours` takes `every` hours from `start` to `end`, both included;
    `cron` takes a five-field cron expression in the server's time zone."""

    kind: Literal["day", "weekdays", "hours", "cron"]
    at: str | None = None
    every: int | None = Field(default=None, ge=1, le=23)
    start: str | None = None
    end: str | None = None
    cron: str | None = Field(default=None, max_length=120)

    @model_validator(mode="after")
    def _check(self) -> "Schedule":
        cron_of(self)
        return self


def cron_of(schedule: Schedule) -> str:
    """The cron expression a schedule stands for. Every form goes through here, so the scheduler reads only cron."""
    if schedule.kind in ("day", "weekdays"):
        hour, minute = _clock(schedule.at, "at")
        return f"{minute} {hour} * * {'*' if schedule.kind == 'day' else '1-5'}"
    if schedule.kind == "hours":
        if not schedule.every:
            raise ValueError("every must say how many hours")
        first, minute = _clock(schedule.start, "start")
        last, last_minute = _clock(schedule.end, "end")
        if (last, last_minute) < (first, minute):
            raise ValueError("end must come after start")
        return f"{minute} {first}-{last}/{schedule.every} * * *"
    expression = (schedule.cron or "").strip()
    if len(expression.split()) != 5:
        raise ValueError("cron must have five fields: minute, hour, day of month, month, day of week")
    try:
        CronSim(expression, datetime(2026, 1, 1))
    except CronSimError as error:
        raise ValueError(f"cron is not valid: {error}") from error
    return expression


class EventKind(StrEnum):
    """The changes on the server an agent can be woken by."""

    NOTE_WRITTEN = "note_written"  # a note was written or changed: {note}
    APP_ENTRY = "app_entry"  # an entry was added in an app: {app}
    CONVERSATION_ENDED = "conversation_ended"  # a turn the person started ended: {agent, conversation}
    LIVE_APP_REFRESHED = "live_app_refreshed"  # a live app made its screen again: {app}
    VISIT_ENDED = "visit_ended"  # the person left a place (learning/visit_events.py): {place, name, category, where, minutes, ...}
    NOTIFICATION = "notification"  # a notification reached the person's phone (wake/router.py): {app, label, category}
    ALARM_PLAN_DUE = "alarm_plan_due"  # the alarms with norms are due to be decided (medra/alarms.py): {moment, morning}


# What an event of each kind may be narrowed by. A rule names none (any) or some of them.
MATCH_KEYS: dict[EventKind, tuple[str, ...]] = {
    EventKind.NOTE_WRITTEN: ("note",),
    EventKind.APP_ENTRY: ("app",),
    EventKind.CONVERSATION_ENDED: ("agent",),
    EventKind.LIVE_APP_REFRESHED: ("app",),
    EventKind.VISIT_ENDED: ("place", "name", "category"),
    EventKind.NOTIFICATION: ("app", "category"),
    EventKind.ALARM_PLAN_DUE: ("moment",),
}

# The kinds the router scores against the agents (wake/router.py). A `routed` rule of one of them wakes its routine only
# when the router sent the event to the routine's agent.
ROUTED: frozenset[EventKind] = frozenset({EventKind.NOTIFICATION})


# --- the table of kinds ---------------------------------------------------------------------------------------------------

SERVER, PHONE = "server", "phone"


@dataclass(frozen=True)
class TriggerKind:
    """One row of TRIGGERS. [late] is how late it may be noticed (a words key); [needs] what any trigger of the kind needs
    (the ids of NEEDS in wake/admit.py); [fields] the fields it takes besides `kind`; [match] the keys its `match` may name;
    [gives] what a step may read of it as `{{trigger.<field>}}`; [scheduled] whether the one scheduler finds its slots."""

    kind: str
    where: str
    late: str
    needs: tuple[str, ...]
    fields: tuple[str, ...]
    match: tuple[str, ...]
    gives: tuple[str, ...]
    built: bool
    scheduled: bool = False


# What a `phone` trigger watches: a state of the phone (PHONE_STATES), a Wi-Fi network by name, or a Bluetooth device by
# name. Each one's own need besides its row's: a Wi-Fi network's name is location data on Android (it reads only with
# location allowed all the time, since the phone hears it in the background), and a Bluetooth device's name needs the
# nearby devices permission.
PHONE_WATCHES: tuple[str, ...] = ("state", "wifi", "bluetooth")
PHONE_STATES: tuple[str, ...] = ("charging", "unlock")
PHONE_NEEDS: dict[str, tuple[str, ...]] = {"state": (), "wifi": ("background_location",), "bluetooth": ("nearby_devices",)}
# A state that is a moment, not something that lasts (the first unlock of the day): it has no end, so it cannot be held.
MOMENTS: tuple[str, ...] = ("unlock",)

TRIGGERS: dict[str, TriggerKind] = {
    row.kind: row
    for row in (
        TriggerKind("time", SERVER, "none", (), ("schedule", "once"), (), ("slot",), True, scheduled=True),
        TriggerKind("moment", SERVER, "none", (), ("source", "offset_min", "match"), ("calendar", "title"), ("slot", "title", "starts", "ends"), True, scheduled=True),
        TriggerKind("calendar", SERVER, "calendar", ("calendar",), ("match", "edge", "held"), ("calendar", "title"), ("slot", "title", "starts", "ends"), True, scheduled=True),
        TriggerKind("place", PHONE, "minutes", ("background_location",), ("match", "edge", "held"), ("place",), ("place", "edge"), True),
        TriggerKind("phone", PHONE, "seconds", (), ("match", "edge", "held"), PHONE_WATCHES, (*PHONE_WATCHES, "edge"), True),
        TriggerKind("notification", PHONE, "seconds", ("notification_access",), ("match",), ("app", "contains"), ("app", "label", "title", "text"), True),
        TriggerKind("home", SERVER, "seconds", ("home_assistant",), ("entity", "to", "above", "below", "attribute", "for_min", "held"), (), ("entity", "name", "state", "from"), True),
        TriggerKind("event", SERVER, "none", (), ("event", "match", "routed"), tuple(sorted({k for keys in MATCH_KEYS.values() for k in keys})), tuple(sorted({k for keys in MATCH_KEYS.values() for k in keys})), True),
    )
}

# What a `moment` is worked out from, and what each source needs.
SOURCES: dict[str, tuple[str, ...]] = {"alarm_clock": ("alarm_clock",), "sunrise": ("sun_place",), "sunset": ("sun_place",), "calendar": ("calendar",)}
# Which edge of a calendar event a trigger starts on.
EDGES: dict[str, tuple[str, ...]] = {"calendar": ("start", "end"), "place": ("arrive", "leave"), "phone": ("start", "end")}
# The edges on which a state begins: a held trigger starts its routine on one of these, and its state ends on any other.
BEGINS: frozenset[str] = frozenset({"start", "arrive"})
TRIGGER_KINDS = tuple(TRIGGERS)


class Trigger(BaseModel):
    """One thing that starts a routine. The fields a kind does not take (its row's `fields`) must be left out."""

    model_config = ConfigDict(extra="forbid", populate_by_name=True, serialize_by_alias=True)

    kind: Literal["time", "moment", "calendar", "place", "phone", "notification", "home", "event"]
    # time; `once`: only its next slot, then the routine ends ("Terminada")
    schedule: Schedule | None = None
    once: bool = False
    # moment: what the time is worked out from, and minutes after it (before it when negative)
    source: Literal["alarm_clock", "sunrise", "sunset", "calendar"] | None = None
    offset_min: int | None = Field(default=None, ge=-1440, le=1440)
    # calendar, a moment of the calendar, place, phone, notification, event: what narrows it
    match: dict[str, str] = Field(default_factory=dict)
    edge: Literal["start", "end", "arrive", "leave"] | None = None
    # A trigger that lasts ("Mientras dure"): it starts the routine when the state begins, and gives when it ends.
    held: bool = Field(default=False, alias="while")
    # event
    event: EventKind | None = None
    routed: bool = False
    # home: a Home Assistant entity (picked by name on the card) that becomes `to`, goes above or below a number (its state,
    # or its `attribute`), or changes at all when none is said; `for_min` holds it that long before it counts.
    entity: str | None = Field(default=None, pattern=r"^[a-z_]+\.[a-z0-9_]+$", max_length=255)
    to: str | None = Field(default=None, max_length=255)
    above: float | None = None
    below: float | None = None
    attribute: str | None = Field(default=None, pattern=r"^[a-z0-9_]{1,64}$")
    for_min: int | None = Field(default=None, ge=1)

    @model_validator(mode="after")
    def _check(self) -> "Trigger":
        row = TRIGGERS[self.kind]
        given = {name for name in type(self).model_fields if name != "kind" and getattr(self, name) not in (None, False, {}, [])}
        wrong = sorted(given - set(row.fields))
        if wrong:
            raise ValueError(f"a {self.kind} trigger does not take {', '.join(wrong)}")
        keys = MATCH_KEYS[self.event] if self.kind == "event" and self.event is not None else row.match
        if any(k not in keys for k in self.match):
            raise ValueError(f"a {self.kind} trigger is narrowed only by {', '.join(keys) or 'nothing'}")
        if self.kind == "time" and self.schedule is None:
            raise ValueError("a time trigger says its schedule")
        if self.kind == "moment":
            if self.source is None:
                raise ValueError("a moment says its source: alarm_clock, sunrise, sunset or calendar")
            if self.match and self.source != "calendar":
                raise ValueError("only a moment of the calendar is narrowed by match")
        if self.kind == "event":
            if self.event is None:
                raise ValueError("an event trigger says its event")
            if self.routed and self.event not in ROUTED:
                raise ValueError(f"a {self.event.value} event is not routed")
        if self.edge is not None and self.edge not in EDGES.get(self.kind, ()):
            raise ValueError(f"a {self.kind} trigger's edge is one of {', '.join(EDGES.get(self.kind, ())) or 'none'}")
        if self.held and self.edge is not None:
            raise ValueError("a trigger that lasts has no edge: it starts when the state begins")
        if self.kind == "place" and not (self.match.get("place") or "").strip():
            raise ValueError("a place trigger names its place")
        if self.kind == "phone":
            named = [k for k in PHONE_WATCHES if (self.match.get(k) or "").strip()]
            if len(named) != 1:
                raise ValueError("a phone trigger watches one thing: a state, a Wi-Fi network or a Bluetooth device")
            if named == ["state"] and self.match["state"] not in PHONE_STATES:
                raise ValueError(f"a phone state is one of {', '.join(PHONE_STATES)}")
            if self.match.get("state") in MOMENTS and (self.held or self.edge == "end"):
                raise ValueError(f"{self.match['state']} is a moment: it neither lasts nor ends")
        if self.kind == "notification" and not (self.match.get("app") or "").strip():
            raise ValueError("a notification trigger names its app")
        if self.kind == "home":
            if self.entity is None:
                raise ValueError("a home trigger names its entity")
            if self.to is not None and (self.above is not None or self.below is not None):
                raise ValueError("a home trigger says a state to become, or a number to cross, not both")
            if self.above is not None and self.below is not None and self.above >= self.below:
                raise ValueError("above must be below below: the state is between the two")
        return self


def needs_of(trigger: Trigger) -> tuple[str, ...]:
    """What [trigger] needs before a routine may use it: its row's needs and, for a moment, its source's."""
    extra: tuple[str, ...] = ()
    if trigger.kind == "moment":
        extra = SOURCES.get(trigger.source or "", ())
    elif trigger.kind == "phone":
        extra = tuple(n for k in PHONE_WATCHES if trigger.match.get(k) for n in PHONE_NEEDS[k])
    elif trigger.kind == "notification" and trigger.match.get("contains"):
        extra = ("notification_text",)
    return tuple(dict.fromkeys((*TRIGGERS[trigger.kind].needs, *extra)))


def gives_of(trigger: Trigger) -> tuple[str, ...]:
    """The fields a step may read of [trigger] as `{{trigger.<field>}}`."""
    if trigger.kind == "event" and trigger.event is not None:
        return MATCH_KEYS[trigger.event]
    return TRIGGERS[trigger.kind].gives


def triggers_of(routine: Any) -> list[Trigger]:
    """Every trigger of [routine]: its `when`, then its old `schedule` as a `time` trigger and each of its old `events` as an
    `event` trigger, so a routine saved before `when` existed keeps working. Every reader of what starts a routine (the
    scheduler, the events, admit, the card) goes through here."""
    out = list(getattr(routine, "when", None) or [])
    if getattr(routine, "schedule", None) is not None:
        out.append(Trigger(kind="time", schedule=routine.schedule))
    for rule in getattr(routine, "events", None) or []:
        out.append(Trigger(kind="event", event=rule.kind, match=dict(rule.match), routed=rule.routed))
    return out


# --- when a scheduled trigger falls --------------------------------------------------------------------------------------


def sun_at(day: date, latitude: float, longitude: float, rising: bool) -> datetime | None:
    """Sunrise ([rising]) or sunset on [day] at a place, in UTC, by the sunrise equation (the sun's centre 0.833° below the
    horizon, for refraction and its disc); within a minute or two. None when the sun does not rise or set that day."""
    n = (date(day.year, day.month, day.day) - date(2000, 1, 1)).days + 0.0008
    mean = n - longitude / 360
    anomaly = math.radians((357.5291 + 0.98560028 * mean) % 360)
    centre = 1.9148 * math.sin(anomaly) + 0.0200 * math.sin(2 * anomaly) + 0.0003 * math.sin(3 * anomaly)
    ecliptic = math.radians((math.degrees(anomaly) + centre + 180 + 102.9372) % 360)
    transit = 2451545.0 + mean + 0.0053 * math.sin(anomaly) - 0.0069 * math.sin(2 * ecliptic)
    declination = math.asin(math.sin(ecliptic) * math.sin(math.radians(23.4397)))
    phi = math.radians(latitude)
    cos_hour = (math.sin(math.radians(-0.833)) - math.sin(phi) * math.sin(declination)) / (math.cos(phi) * math.cos(declination))
    if not -1 <= cos_hour <= 1:
        return None
    hour = math.degrees(math.acos(cos_hour)) / 360
    julian = transit - hour if rising else transit + hour
    return datetime(2000, 1, 1, 12, tzinfo=timezone.utc) + timedelta(days=julian - 2451545.0)


@dataclass
class Sources:
    """What a scheduled trigger reads to know when it falls: the Despertador's evenings, newest first
    (alarm_clock.AlarmClock.nights), the phone's calendar between two days (Learner.calendar), and where the person lives
    for the sun (`routines.sun`). The server gives them; left unset, a trigger on that source never falls."""

    nights: Callable[[], list[dict[str, Any]]] = lambda: []
    calendar: Callable[[date, date], list[dict[str, Any]]] = lambda since, until: []
    sun: Callable[[], tuple[float, float] | None] = lambda: None


def _matches(event: dict[str, Any], match: dict[str, str]) -> bool:
    """Whether a calendar event is one [match] names: its calendar's name, and words in its title, ignoring case."""
    if event.get("all_day"):
        return False
    calendar = (match.get("calendar") or "").strip().casefold()
    title = (match.get("title") or "").strip().casefold()
    if calendar and str(event.get("calendar") or "").strip().casefold() != calendar:
        return False
    return not title or title in str(event.get("title") or "").casefold()


def _moment(value: Any, zone: Any) -> datetime | None:
    try:
        found = datetime.fromisoformat(str(value))
    except ValueError:
        return None
    return found if found.tzinfo is not None else found.replace(tzinfo=zone)


def slots_of(trigger: Trigger, sources: Sources, start: datetime, end: datetime) -> list[tuple[datetime, dict[str, str]]]:
    """Every moment [trigger] falls on after [start] and not after [end], oldest first, each with what it gives a step
    (`{{trigger.<field>}}`). Only the scheduled kinds fall on moments; any other gives none."""
    zone = start.tzinfo
    out: list[tuple[datetime, dict[str, str]]] = []
    offset = timedelta(minutes=trigger.offset_min or 0)
    if trigger.kind == "time" and trigger.schedule is not None:
        for slot in CronSim(cron_of(trigger.schedule), start):
            if slot > end:
                break
            out.append((slot, {}))
            if len(out) > 10_000:
                break
    elif trigger.kind == "moment" and trigger.source == "alarm_clock":
        seen: set[str] = set()
        for row in sources.nights():
            morning = str(row.get("for") or "")
            if morning in seen:
                continue
            seen.add(morning)  # the newest row of each morning is the one that holds
            if not row.get("starts"):
                continue
            begins = _moment(f"{morning}T{row['starts']}", zone)
            if begins is not None:
                out.append((begins + offset, {"wake": str(row.get("time") or ""), "starts": str(row["starts"])}))
    elif trigger.kind == "moment" and trigger.source in ("sunrise", "sunset"):
        place = sources.sun()
        if place is not None:
            day = (start - offset).date() - timedelta(days=1)
            while day <= (end - offset).date() + timedelta(days=1):
                found = sun_at(day, place[0], place[1], trigger.source == "sunrise")
                if found is not None:
                    local = found.astimezone(zone)
                    out.append((local + offset, {"at": local.strftime("%H:%M")}))
                day += timedelta(days=1)
    elif trigger.kind in ("moment", "calendar"):
        edge = "end" if trigger.kind == "calendar" and trigger.edge == "end" else "start"
        margin = timedelta(minutes=abs(trigger.offset_min or 0)) + timedelta(days=1)
        for event in sources.calendar((start - margin).date(), (end + margin).date()):
            if not _matches(event, trigger.match):
                continue
            begins, ends = _moment(event.get("start"), zone), _moment(event.get("end") or event.get("start"), zone)
            if begins is None or ends is None:
                continue
            at = (ends if edge == "end" else begins) + offset
            out.append((at, {"title": str(event.get("title") or ""), "starts": begins.strftime("%H:%M"), "ends": ends.strftime("%H:%M")}))
    found = sorted(((at, {"slot": at.isoformat(timespec="minutes"), **given}) for at, given in out if start < at <= end), key=lambda x: x[0])
    return found


def due(trigger_slots: list[tuple[datetime, dict[str, str]]]) -> tuple[datetime | None, int, dict[str, str]]:
    """The latest of the slots due (already narrowed to after the last run and not after now), how many fell (more than one
    means some were missed), and what the latest gives a step."""
    if not trigger_slots:
        return None, 0, {}
    latest = max(trigger_slots, key=lambda x: x[0])
    return latest[0], len(trigger_slots), latest[1]


# --- how the card says it ------------------------------------------------------------------------------------------------


def words_of(settings: Any, language: str | None) -> dict[str, str]:
    """The routines' words in [language], English filling what it lacks (`routines.words`)."""
    code = (language or getattr(settings, "language", None) or "en").split("-")[0].lower()
    words = settings.routines.words
    return {**words.get("en", {}), **words.get(code, {})}


def said(trigger: Trigger, settings: Any, language: str | None) -> str:
    """The line of the card's "Cuándo" for [trigger], in [language]."""
    w = words_of(settings, language)
    match = "«" + (trigger.match.get("title") or trigger.match.get("calendar") or "") + "»" if trigger.match else w["calendar.any"]
    if trigger.kind == "time" and trigger.schedule is not None:
        s = trigger.schedule
        line = w[f"schedule.{s.kind}"].format(at=s.at or "", every=s.every or "", start=s.start or "", end=s.end or "", cron=s.cron or "")
        return w["once"].format(line=line) if trigger.once else line
    if trigger.kind == "moment":
        line = w[f"moment.{trigger.source}"].format(match=match)
        if trigger.offset_min:
            line += ", " + w["offset.before" if trigger.offset_min < 0 else "offset.after"].format(minutes=abs(trigger.offset_min))
        return line
    if trigger.kind == "calendar":
        return w["calendar.while" if trigger.held else f"calendar.{trigger.edge or 'start'}"].format(match=match)
    if trigger.kind == "home":
        what = trigger.entity or ""
        if trigger.attribute:
            what = w["home.attribute"].format(attribute=trigger.attribute, entity=what)
        if trigger.to is not None:
            line = w["home.to"].format(entity=what, to=trigger.to)
        elif trigger.above is not None and trigger.below is not None:
            line = w["home.between"].format(entity=what, above=f"{trigger.above:g}", below=f"{trigger.below:g}")
        elif trigger.above is not None:
            line = w["home.above"].format(entity=what, above=f"{trigger.above:g}")
        elif trigger.below is not None:
            line = w["home.below"].format(entity=what, below=f"{trigger.below:g}")
        else:
            line = w["home.any"].format(entity=what)
        if trigger.for_min:
            line += ", " + w["home.for"].format(minutes=trigger.for_min)
        return line
    if trigger.kind == "place":
        way = "while" if trigger.held else trigger.edge or "arrive"
        return w[f"place.{way}"].format(place=trigger.match.get("place", ""))
    if trigger.kind == "phone":
        way = "while" if trigger.held else trigger.edge or "start"
        what = next(k for k in PHONE_WATCHES if trigger.match.get(k))
        key = f"phone.{trigger.match['state']}" if what == "state" else f"phone.{what}"
        if trigger.match.get("state") in MOMENTS:
            return w[key]
        return w[f"{key}.{way}"].format(name=trigger.match.get(what, ""))
    if trigger.kind == "notification":
        line = w["notification.app"].format(app=trigger.match.get("app", ""))
        if trigger.match.get("contains"):
            line += ", " + w["notification.contains"].format(words=trigger.match["contains"])
        return line
    return w.get(f"trigger.{trigger.kind}", trigger.kind)
