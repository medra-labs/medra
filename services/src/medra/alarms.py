"""The person's alarms (docs/DECISIONS.md, "The Despertador is one kind of alarm with a time, norms, or both, run by its
own agent"; docs/mockups/interactions/despertador.html).

There is one kind of alarm. It may have a time (it rings like any phone alarm), norms in plain words (the Despertador's
agent decides each day's time from them and from what Medra knows), or both (the time is the starting point and the norms
move it that day). It has days (none: once), a name, a switch, a mode (off, shadow or active) and an ordered list of what
happens when it rings, each with an offset from its time. The alarms are kept in `alarm_clock.dir/alarms.json`.

The old Despertador (medra/alarm_clock.py) is the alarm with `legacy`: until the alarms are first written it is worked out
live from the `alarm_clock.*` settings, so nothing changes for anyone, and when they are, it is kept with a copy of those
settings (`migrated_from`). Its rows stay in `nights.jsonl` with no `alarm`; every other alarm's rows carry its id.

Who decides a day's time, newest row first for that morning: the person's change by hand; the agent (`alarm_plan_set`,
which reads the row back before it says it worked); and, written before the agent is woken at each plan, the last good
rule: the alarm's own time, or the old rule (`alarm_clock.rule`) for an alarm with norms only. So when the agent gives no
time in time, the rule's stands, and what could leave the person asleep never rests on the model.

What happens when it rings is one table, `ACTIONS`, and one rule, `what_happens`, over every kind and mode: in shadow
nothing fires in the house or on the phone and each thing is logged as what Medra would do (`shadow.jsonl`), to be
compared with the old alarm (POST /alarm-clock/compare); in active the server does the house's part and reads each back,
and the phone rings at the time unless every house step confirmed. The phone's ring is always the last step and cannot be
removed. "Buenos días" is said when the alarm is stopped, not at a time.
"""

import asyncio
import difflib
import json
import logging
import re
import secrets
from collections.abc import Awaitable, Callable
from dataclasses import dataclass
from datetime import date, datetime, timedelta
from pathlib import Path
from typing import Any, Literal

import httpx
from fastapi import Body, Depends, FastAPI, HTTPException
from fastapi.responses import FileResponse
from pydantic import BaseModel, ConfigDict, Field, ValidationError, field_validator, model_validator

from medra.alarm_clock import LEGACY, AlarmClock, ring_epoch, wake_events
from medra.atomic import append_line, write_atomic
from medra.learning.learners import at, clock, minutes, parse_clock
from medra.schedule import latest_slot
from medra.settings import Settings

log = logging.getLogger("medra")

HM = re.compile(r"^([01]\d|2[0-3]):[0-5]\d$")
ENTITY = re.compile(r"^[a-z_]+\.[a-z0-9_]+$")
MODES = ("off", "shadow", "active")
GROUPS = ("phone", "home_assistant", "tv", "medra", "music")


# --- what can happen when an alarm rings ------------------------------------------------------------------------------


@dataclass(frozen=True)
class ActionKind:
    """One row of ACTIONS: the group it is offered under, where it runs (the server or the phone), whether it is read back
    from the house (a step that confirms: when every one does, the phone stays silent), the Home Assistant domains its
    entity may be of, what its args must hold, whether the person may take it away, and whether it fires on a stop
    instead of at a time."""

    kind: str
    group: str
    runs: Literal["server", "phone"]
    confirms: bool
    domains: tuple[str, ...]
    needs: tuple[str, ...]
    removable: bool = True
    on_stop: bool = False


ACTIONS: dict[str, ActionKind] = {
    row.kind: row
    for row in (
        ActionKind("sound", "phone", "phone", False, (), ()),
        ActionKind("vibrate", "phone", "phone", False, (), ()),
        ActionKind("ha_light", "home_assistant", "server", True, ("light",), ("entity",)),
        ActionKind("ha_script", "home_assistant", "server", True, ("script",), ("entity",)),
        ActionKind("ha_tv", "home_assistant", "server", True, ("remote", "media_player"), ("entity",)),
        ActionKind("ha_switch", "home_assistant", "server", True, ("switch", "input_boolean"), ("entity",)),
        ActionKind("tv_page", "tv", "server", True, (), ("bridge", "device", "page")),
        ActionKind("words", "medra", "server", False, (), ()),
        ActionKind("speech", "medra", "server", False, (), (), on_stop=True),
        ActionKind("music_app", "music", "phone", False, (), ("package",)),
        ActionKind("music_file", "music", "phone", False, (), ("uri",)),
        ActionKind("ring", "phone", "phone", False, (), (), removable=False),
    )
}
KINDS = tuple(ACTIONS)


def what_happens(kind: str, mode: str) -> str:
    """The one rule for what an action does when its moment comes, over every kind and mode: `nothing` while the alarm is
    off, `log` in shadow (nothing fires, in the house or on the phone; Medra keeps what it would do), and in active
    `server` (the server does it and reads it back) or `phone` (the phone does it as it rings). "Buenos días" fires when
    the alarm is stopped, which is a server call in active and a line in the log in shadow too."""
    row = ACTIONS[kind]
    if mode == "off":
        return "nothing"
    if mode == "shadow":
        return "log"
    return row.runs


def args_problem(kind: str, args: dict[str, Any]) -> str | None:
    """Why [args] cannot be a [kind]'s, or None: what it needs is there, and an entity is one of its domains."""
    row = ACTIONS[kind]
    for need in row.needs:
        if not str(args.get(need) or "").strip():
            return f"a {kind} needs its {need}"
    if row.domains:
        entity = str(args.get("entity"))
        if not ENTITY.match(entity) or entity.split(".", 1)[0] not in row.domains:
            return f"a {kind} acts on an entity of {', '.join(row.domains)}"
    if kind == "tv_page" and not re.match(r"^https?://", str(args.get("bridge"))):
        return "a TV page names its bridge's address, http or https"
    return None


class AlarmAction(BaseModel):
    model_config = ConfigDict(extra="forbid")

    id: str = ""
    kind: Literal["sound", "vibrate", "ha_light", "ha_script", "ha_tv", "ha_switch", "tv_page", "words", "speech", "music_app", "music_file", "ring"]
    offset_minutes: int = Field(default=0, ge=-180, le=180)
    args: dict[str, Any] = Field(default_factory=dict)

    @model_validator(mode="after")
    def _args(self) -> "AlarmAction":
        problem = args_problem(self.kind, self.args)
        if problem:
            raise ValueError(problem)
        return self


class AlarmIn(BaseModel):
    """An alarm as the person gives it: a time, norms, or both."""

    model_config = ConfigDict(extra="forbid")

    name: str = Field(min_length=1, max_length=200)
    on: bool = True
    time: str | None = None
    norms: str | None = None
    days: list[int] = Field(default_factory=list)
    mode: Literal["off", "shadow", "active"] = "active"
    actions: list[AlarmAction] = Field(default_factory=list)

    @field_validator("time")
    @classmethod
    def _time(cls, value: str | None) -> str | None:
        if value is not None and not HM.match(value):
            raise ValueError("time is HH:MM")
        return value

    @field_validator("norms")
    @classmethod
    def _norms(cls, value: str | None) -> str | None:
        return value.strip() or None if isinstance(value, str) else None

    @field_validator("days")
    @classmethod
    def _days(cls, value: list[int]) -> list[int]:
        if any(d < 1 or d > 7 for d in value):
            raise ValueError("days are 1 for Monday to 7 for Sunday")
        return sorted(set(value))

    @model_validator(mode="after")
    def _either(self) -> "AlarmIn":
        if self.time is None and self.norms is None:
            raise ValueError("an alarm has a time, norms, or both")
        return self


class Alarm(AlarmIn):
    id: str
    legacy: bool = False


def ring_kind(alarm: AlarmIn) -> str:
    """How the phone rings for [alarm]: `unless_confirmed` when something at home confirms (the phone rings only if it
    did not), `always` otherwise, as any phone alarm."""
    return "unless_confirmed" if any(ACTIONS[a.kind].confirms for a in alarm.actions) else "always"


def normalized(alarm: Alarm, settings: Settings) -> Alarm:
    """[alarm] as it is kept: each action with an id, and the phone's ring once, last, at the time, saying whether it
    waits for the house. Too many actions, too long a name or norms are refused."""
    a = settings.alarm_clock
    if len(alarm.name) > a.name_max_chars:
        raise ValueError(f"the name is longer than {a.name_max_chars} characters")
    if alarm.norms and len(alarm.norms) > a.norms_max_chars:
        raise ValueError(f"the norms are longer than {a.norms_max_chars} characters")
    actions = [x for x in alarm.actions if x.kind != "ring"]
    seen: set[str] = set()
    out = []
    for x in actions:
        aid = x.id if x.id and x.id not in seen else secrets.token_hex(4)
        seen.add(aid)
        out.append(x.model_copy(update={"id": aid}))
    ring = next((x for x in alarm.actions if x.kind == "ring"), None)
    unconfirmed = ring_kind(alarm) == "unless_confirmed"
    out.append(AlarmAction(id=(ring.id if ring and ring.id else "ring"), kind="ring", offset_minutes=0, args={"only_unconfirmed": unconfirmed}))
    if len(out) > a.max_actions:
        raise ValueError(f"an alarm does at most {a.max_actions} things when it rings")
    return alarm.model_copy(update={"actions": out})


# --- the words --------------------------------------------------------------------------------------------------------


def words(settings: Settings, language: str | None) -> dict[str, str]:
    code = (language or "").replace("_", "-").split("-")[0].lower()
    found = settings.alarm_clock.words
    return {**found.get("en", {}), **found.get(code, {})}


def template_words(settings: Settings, language: str | None) -> dict[str, str]:
    """The Despertador app's own words (services/apps/alarm-clock.json), which say why a rule chose a time."""
    try:
        texts = json.loads((settings.app_templates_dir / "alarm-clock.json").read_text()).get("texts") or {}
    except (OSError, json.JSONDecodeError):
        return {}
    code = (language or "").replace("_", "-").split("-")[0].lower()
    return {**(texts.get("en") or {}), **(texts.get(code) or {})}


def action_text(action: AlarmAction, ring: str, w: dict[str, str]) -> tuple[str, str]:
    """An action's label and the line under it, in the person's language. A label the person or a seed gave wins."""
    args = action.args
    name = str(args.get("name") or args.get("entity") or "")
    label = str(args.get("label") or "") or w.get(action.kind, action.kind).format(name=name)
    if action.kind == "ring":
        return label, w["ring_detail_unconfirmed" if ring == "unless_confirmed" else "ring_detail_always"]
    if action.kind == "ha_script" and args.get("variables"):
        said = ", ".join(f"{k} {v}" for k, v in dict(args["variables"]).items())
        return label, f"{args.get('entity')}, {said}"
    if action.kind in ("ha_light", "ha_tv", "ha_switch") and args.get("label"):
        return label, str(args.get("entity"))
    if action.kind == "tv_page":
        return label, f"{args.get('page')}"
    if action.kind == "music_app" and args.get("app_name"):
        return label, f"{args.get('app_name')} · {args.get('query') or ''}".strip(" ·")
    if action.kind == "music_file" and args.get("title"):
        return label, str(args["title"])
    return label, w.get(f"{action.kind}_detail", "")


# --- the old Despertador as an alarm ----------------------------------------------------------------------------------


def migrated(settings: Settings, language: str | None) -> Alarm:
    """The old Despertador (`alarm_clock.*`) as an alarm with norms only: its rule said in words, its days and mode, and
    what its routine's slots and steps name as actions before the time. Nothing of the settings is lost: they are kept
    beside it when the alarms are first written."""
    a, w = settings.alarm_clock, words(settings, language)
    r = a.after_sleep
    lines = [w["norm_calendar"]]
    if a.rule == "after_sleep":
        lines += [w["norm_cache"], w["norm_after_sleep"].format(hours=f"{r.sleep_hours:g}", weekend=w["weekend"], latest=r.weekend_latest)]
        if r.holidays == "weekend":
            lines.append(w["norm_holidays"])
    else:
        lead = settings.learning.alarm
        lines += [w["norm_first_event"].format(lead=lead.lead_minutes, earliest=lead.earliest), w["norm_usual"]]
    slots = a.routine.slots
    lead_min = -(r.start_lead_minutes if a.rule == "after_sleep" else 0) + int(slots.get("start_offset_minutes") or 0)
    actions: list[AlarmAction] = []
    steps = {s.kind: s for s in a.steps}
    if slots.get("sunrise_script") and ENTITY.match(str(slots["sunrise_script"])):
        actions.append(AlarmAction(kind="ha_script", offset_minutes=lead_min, args={"entity": slots["sunrise_script"], "variables": dict(slots.get("sunrise_variables") or {})}))
    elif "light" in steps and steps["light"].entity and ENTITY.match(steps["light"].entity) and steps["light"].entity.startswith("light."):
        actions.append(AlarmAction(kind="ha_light", offset_minutes=lead_min + steps["light"].offset_minutes, args={"entity": steps["light"].entity}))
    tv = slots.get("tv_remote") or (steps["tv"].entity if "tv" in steps else "")
    if tv and ENTITY.match(str(tv)) and str(tv).split(".")[0] in ("remote", "media_player"):
        actions.append(AlarmAction(kind="ha_tv", offset_minutes=lead_min + (0 if slots.get("tv_remote") else steps["tv"].offset_minutes), args={"entity": tv, **({"check": slots["tv_media_player"]} if slots.get("tv_media_player") else {})}))
    if slots.get("tv_bridge_url") and slots.get("tv_device"):
        actions.append(AlarmAction(kind="tv_page", offset_minutes=lead_min, args={"bridge": slots["tv_bridge_url"], "device": slots["tv_device"], "page": slots.get("tv_page") or "/tv/alarm"}))
    alarm = Alarm(id=LEGACY, legacy=True, name=w["name"], on=True, time=None, norms="\n".join(lines), days=list(a.days), mode=a.mode, actions=actions)
    return normalized(alarm, settings)


def in_use(settings: Settings) -> bool:
    """Whether the old Despertador was used, so it is carried over: on, or with evenings kept."""
    return settings.alarm_clock.mode != "off" or (settings.alarm_clock.dir / "nights.jsonl").exists()


class AlarmBook:
    """The alarms, kept whole in `alarm_clock.dir/alarms.json`."""

    def __init__(self, settings: Settings, language: Callable[[], str | None] = lambda: None):
        self.settings = settings
        self.language = language

    @property
    def path(self) -> Path:
        return self.settings.alarm_clock.dir / "alarms.json"

    def kept(self) -> dict[str, Any] | None:
        try:
            found = json.loads(self.path.read_text())
        except (OSError, json.JSONDecodeError):
            return None
        return found if isinstance(found, dict) and isinstance(found.get("alarms"), list) else None

    def all(self) -> list[Alarm]:
        found = self.kept()
        if found is None:
            return [migrated(self.settings, self.language())] if in_use(self.settings) else []
        out = []
        for raw in found["alarms"]:
            try:
                out.append(Alarm.model_validate(raw))
            except ValidationError:
                log.warning("an alarm in alarms.json could not be read and is left out")
        return out

    def get(self, alarm_id: str) -> Alarm | None:
        return next((a for a in self.all() if a.id == alarm_id), None)

    def save(self, alarms: list[Alarm]) -> None:
        found = self.kept()
        body: dict[str, Any] = {"version": 1, "alarms": [a.model_dump(mode="json") for a in alarms]}
        if found is None:
            if any(a.legacy for a in alarms):
                body["migrated_from"] = self.settings.alarm_clock.model_dump(mode="json", exclude={"words", "speech", "talk_prompt"})
        elif "migrated_from" in found:
            body["migrated_from"] = found["migrated_from"]
        self.path.parent.mkdir(parents=True, exist_ok=True)
        write_atomic(self.path, json.dumps(body, ensure_ascii=False, indent=2))

    def put(self, alarm: Alarm) -> None:
        alarms = self.all()
        if any(a.id == alarm.id for a in alarms):
            alarms = [alarm if a.id == alarm.id else a for a in alarms]
        else:
            if len(alarms) >= self.settings.alarm_clock.max_alarms:
                raise ValueError(f"there are already {len(alarms)} alarms, the most there can be")
            alarms.append(alarm)
        self.save(alarms)

    def delete(self, alarm_id: str) -> bool:
        alarms = self.all()
        kept = [a for a in alarms if a.id != alarm_id]
        if len(kept) == len(alarms):
            return False
        self.save(kept)
        return True


# --- a day's time -----------------------------------------------------------------------------------------------------

# The rule's sources that leave the time to a later plan, or say nothing yet: the alarm is pending, not silent.
PENDING = ("after_sleep_later",)
SKIPPED = ("skipped",)


def by_of(row: dict[str, Any] | None) -> str:
    """Who decided a row's time, as the phone shows it: agent, hand, skipped, time (the alarm's own) or fallback."""
    if row is None:
        return "time"
    source = row.get("source")
    if source in ("agent", "hand", "skipped", "time"):
        return str(source)
    return "fallback"


class Alarms:
    """The alarms over the old Despertador's machinery: its rows, its rule, its state file, its lock and its zone."""

    def __init__(self, settings: Settings, clock_: AlarmClock, language: Callable[[], str | None] = lambda: None, now: Callable[[], datetime] | None = None):
        self.settings = settings
        self.clock = clock_
        self.language = language
        self.now = now or clock_.now
        self.book = AlarmBook(settings, language)
        clock_.legacy = self._legacy
        clock_.fires = True
        # Set by the server: Home Assistant (medra/home_assistant.py, Home), a send through the network rule
        # (method, url, body) -> (status, text), the event emitter, the Despertador agent's model (prompt -> text), what
        # Medra knows for the speech and for the agent, and a notice.
        self.home: Any = None
        self.send: Callable[[str, str, Any], Awaitable[tuple[int | None, str]]] | None = None
        self.emit: Callable[..., Any] = lambda kind, **detail: None
        self.ask: Callable[[str], Awaitable[str | None]] | None = None
        self.knows: Callable[[], Awaitable[dict[str, Any]]] | None = None
        self.presence: Callable[[], dict[str, Any]] = lambda: {}
        self.transport: httpx.AsyncBaseTransport | None = None
        self.edge: Callable[[str, str], Awaitable[bytes | None]] | None = None

    def _legacy(self) -> dict[str, Any] | None:
        found = self.book.kept()
        if found is None:
            return None
        alarm = next((a for a in self.book.all() if a.legacy), None)
        return alarm.model_dump() if alarm else {"mode": "off", "on": False}

    @property
    def folder(self) -> Path:
        return self.settings.alarm_clock.dir

    def state(self) -> dict[str, Any]:
        return self.clock.state()

    def write_state(self, **changes: Any) -> None:
        self.folder.mkdir(parents=True, exist_ok=True)
        write_atomic(self.folder / "state.json", json.dumps({**self.state(), **changes}, indent=2, ensure_ascii=False))

    def rows(self, alarm: Alarm) -> list[dict[str, Any]]:
        return self.clock.nights(LEGACY if alarm.legacy else alarm.id)

    def skips(self, alarm: Alarm) -> dict[str, Any]:
        found = (self.state().get("skips") or {}).get(alarm.id)
        return found if isinstance(found, dict) else {}

    def occurrence(self, alarm: Alarm, day: date, rows: list[dict[str, Any]] | None = None) -> dict[str, Any] | None:
        """[alarm] on [day]: its time (or None), who decided it, why and the norm used; None when it does not ring that
        day (not one of its days with nothing decided, or skipped)."""
        rows = self.rows(alarm) if rows is None else rows
        key = day.isoformat()
        if key in self.skips(alarm):
            return {"for": key, "time": None, "by": "skipped", "row": None}
        row = next((r for r in rows if r.get("for") == key), None)
        if row is None and alarm.days and day.isoweekday() not in alarm.days:
            return None
        if row is not None:
            if row.get("source") in SKIPPED:
                return {"for": key, "time": None, "by": "skipped", "row": row}
            if row.get("time"):
                return {"for": key, "time": row["time"], "by": by_of(row), "row": row}
            if row.get("source") in PENDING:
                return {"for": key, "time": None, "by": "pending", "row": row}
            if alarm.time:
                return {"for": key, "time": alarm.time, "by": "time", "row": None}
            return None
        if alarm.time:
            return {"for": key, "time": alarm.time, "by": "time", "row": None}
        return {"for": key, "time": None, "by": "pending", "row": None}

    def next_of(self, alarm: Alarm, now: datetime | None = None) -> dict[str, Any] | None:
        """[alarm]'s next ring: the first day from today whose time is still ahead, or the first still to be decided."""
        now = now or self.now()
        rows = self.rows(alarm)
        zone = self.clock.zone()
        plan_at = self.settings.alarm_clock.after_sleep.plan_at
        for i in range(8):
            day = now.date() + timedelta(days=i)
            found = self.occurrence(alarm, day, rows)
            if found is None or found["by"] == "skipped":
                continue
            if found["time"] is None:
                if i == 0 and now.strftime("%H:%M") >= plan_at and found["row"] is None:
                    continue
                return {**found, "ring_at_epoch": None, "decides_at": plan_at}
            epoch = ring_epoch(found["for"], found["time"], zone)
            if epoch > now.timestamp():
                return {**found, "ring_at_epoch": epoch, "decides_at": None}
        return None

    # --- what the phone reads ----------------------------------------------------------------------------------------

    def view(self, alarm: Alarm, now: datetime | None = None) -> dict[str, Any]:
        lang = self.language()
        w, tw = words(self.settings, lang), template_words(self.settings, lang)
        ring = ring_kind(alarm)
        n = self.next_of(alarm, now)
        nxt = None
        if n is not None:
            row = n.get("row") or {}
            why = None
            if n["by"] == "agent":
                why = row.get("why")
            elif n["by"] in ("fallback", "hand", "pending") and row:
                why = self.why_text(row, lang, tw)
            base = alarm.time if alarm.time and n["time"] and n["time"] != alarm.time else None
            start = parse_clock(n["time"]) if n["time"] else None
            nxt = {
                "for": n["for"],
                "time": n["time"],
                "base": base,
                "by": n["by"],
                "why": why,
                "norm": row.get("norm") if n["by"] == "agent" else None,
                "ring_at_epoch": n["ring_at_epoch"],
                "decides_at": n["decides_at"],
                "starts": [{"action": x.id, "at": clock((start + x.offset_minutes) % 1440)} for x in alarm.actions if start is not None and not ACTIONS[x.kind].on_stop],
            }
        actions = []
        for x in alarm.actions:
            label, detail = action_text(x, ring, w)
            actions.append({**x.model_dump(mode="json"), "label": label, "detail": detail, "group": ACTIONS[x.kind].group, "removable": ACTIONS[x.kind].removable})
        shadow = None
        if alarm.mode == "shadow":
            made = {str(r.get("for")) for r in self.rows(alarm) if r.get("trigger") in ("schedule", "plan", "agent")}
            shadow = {"evenings": len(made), "needed": self.settings.alarm_clock.shadow_days}
        out = alarm.model_dump(mode="json", exclude={"actions"})
        return {**out, "actions": actions, "ring": ring, "next": nxt, "shadow": shadow}

    def why_text(self, row: dict[str, Any], lang: str | None, tw: dict[str, str]) -> str | None:
        """Why the rule chose a row's time, in the person's language, through the Despertador app's own words."""
        from medra.apps.alarm import why_of
        from medra.apps.views import Context

        if not tw:
            return None
        try:
            ctx = Context(today=self.now().date(), created=self.now().date(), chart_days=7, words=tw, max_text=500)
            return why_of(row, {"sleep_hours": self.settings.alarm_clock.after_sleep.sleep_hours}, ctx)[0] or None
        except (KeyError, ValueError, IndexError):
            return None

    def listing(self) -> dict[str, Any]:
        now = self.now()
        alarms = self.book.all()
        views = [self.view(a, now) for a in alarms]

        def order(v: dict[str, Any]) -> tuple[int, float]:
            n = v.get("next") or {}
            return (0 if v["on"] and v["mode"] != "off" else 1, n.get("ring_at_epoch") or 9e12)

        views.sort(key=order)
        ringing = [v for v in views if v["on"] and v["mode"] == "active" and (v.get("next") or {}).get("ring_at_epoch")]
        ringing = ringing or [v for v in views if v["on"] and v["mode"] != "off" and (v.get("next") or {}).get("ring_at_epoch")]
        first = ringing[0] if ringing else None
        ring_at = first["next"]["ring_at_epoch"] if first else None
        a = self.settings.alarm_clock
        return {
            "alarms": views,
            "night": {"next_alarm": first["id"] if first else None, "ring_at_epoch": ring_at, "now_epoch": int(now.timestamp()), "sleep_minutes": int((ring_at - now.timestamp()) // 60) if ring_at else None},
            "decide_at": a.after_sleep.plan_at,
            "evening_at": a.at,
        }

    def rings(self) -> dict[str, Any]:
        """The rings the phone sets: each alarm on and active (or in shadow with `fallback_in_shadow`) with a time ahead."""
        a = self.settings.alarm_clock
        marks = self.state().get("ring_marks") or {}
        out = []
        for alarm in self.book.all():
            if not alarm.on or not (alarm.mode == "active" or (alarm.mode == "shadow" and a.fallback_in_shadow)):
                continue
            n = self.next_of(alarm)
            if n is None or not n["time"]:
                continue
            ring = ring_kind(alarm)
            nid = night_of(alarm, n["for"], n["time"])
            sound = next((x.args for x in alarm.actions if x.kind == "sound"), None)
            music = next(({"package": x.args.get("package"), "query": x.args.get("query") or ""} if x.kind == "music_app" else {"uri": x.args.get("uri")} for x in alarm.actions if x.kind in ("music_app", "music_file")), None)
            grace = a.ring_grace_minutes * 60 if ring == "unless_confirmed" else 0
            out.append({
                "alarm": alarm.id,
                "name": alarm.name,
                "night_id": nid,
                "ring_at_epoch": n["ring_at_epoch"] + grace,
                "state": marks.get(nid, "armed"),
                "ring": ring,
                "sound": sound if sound is not None else ({} if music is None else None),
                "vibrate": any(x.kind == "vibrate" for x in alarm.actions),
                "music": music,
                "speech": any(x.kind == "speech" for x in alarm.actions),
            })
        return {"rings": out, "grace_seconds": a.ring_grace_minutes * 60}

    def mark_ring(self, nid: str, state: str) -> dict[str, Any] | None:
        if state not in ("armed", "verified", "disarmed"):
            raise ValueError("state is armed, verified or disarmed")
        current = {r["night_id"] for r in self.rings()["rings"]}
        if nid not in current:
            return None
        marks = {k: v for k, v in (self.state().get("ring_marks") or {}).items() if k in current}
        marks[nid] = state
        self.write_state(ring_marks=marks)
        self.clock.changed()
        return self.rings()

    # --- changes by the person ---------------------------------------------------------------------------------------

    def create(self, given: AlarmIn) -> dict[str, Any]:
        alarm = normalized(Alarm(id=secrets.token_hex(5), **given.model_dump()), self.settings)
        self.book.put(alarm)
        return self.read_back(alarm)

    def update(self, alarm_id: str, given: AlarmIn) -> dict[str, Any]:
        old = self.book.get(alarm_id)
        if old is None:
            raise KeyError(alarm_id)
        alarm = normalized(Alarm(id=alarm_id, legacy=old.legacy, **given.model_dump()), self.settings)
        self.book.put(alarm)
        self.clock.changed()
        return self.read_back(alarm)

    def read_back(self, alarm: Alarm) -> dict[str, Any]:
        """The alarm as kept, read again: a change counts only when what is kept is what was asked."""
        kept = self.book.get(alarm.id)
        if kept is None or kept.model_dump() != alarm.model_dump():
            raise RuntimeError("the alarm was written but it does not read back as asked")
        return self.view(kept)

    def skip(self, alarm_id: str, undo: bool = False) -> dict[str, Any]:
        alarm = self.book.get(alarm_id)
        if alarm is None:
            raise KeyError(alarm_id)
        skips = {k: v for k, v in (self.state().get("skips") or {}).items() if isinstance(v, dict)}
        mine = {d: v for d, v in (skips.get(alarm_id) or {}).items() if d >= self.now().date().isoformat()}
        if undo:
            if mine:
                mine.pop(max(mine))
        else:
            n = self.next_of(alarm)
            if n is not None:
                mine[n["for"]] = {"given": self.now().isoformat(timespec="seconds")}
        skips[alarm_id] = mine
        self.write_state(skips=skips)
        self.clock.changed()
        return self.view(alarm)

    # --- the agent: deciding times -----------------------------------------------------------------------------------

    def morning_for(self, now: datetime, which: str | None = None) -> date:
        """The morning being decided: today before the morning plan's time, tomorrow after it, unless [which] says."""
        if which == "today":
            return now.date()
        if which == "tomorrow":
            return now.date() + timedelta(days=1)
        if which and re.fullmatch(r"\d{4}-\d{2}-\d{2}", which):
            return date.fromisoformat(which)
        return now.date() if now.strftime("%H:%M") < self.settings.alarm_clock.after_sleep.plan_at else now.date() + timedelta(days=1)

    async def for_agent(self, which: str | None = None) -> dict[str, Any]:
        """What alarms_read gives the Despertador's agent: each alarm with norms, its morning, what decides it now, and the
        facts Medra has for that morning."""
        now = self.now()
        morning = self.morning_for(now, which)
        a = self.settings.alarm_clock
        out = []
        for alarm in self.book.all():
            if not alarm.norms or not alarm.on or alarm.mode == "off":
                continue
            found = self.occurrence(alarm, morning) or {"time": None, "by": "not_a_day"}
            fallback = self.fallback_row(alarm, morning, now if now.date() == morning else None)
            out.append({
                "id": alarm.id, "name": alarm.name, "norms": alarm.norms, "time": alarm.time, "days": alarm.days, "mode": alarm.mode,
                "for": morning.isoformat(), "now": {"time": found.get("time"), "by": found.get("by")},
                "fallback": {"time": fallback.get("time"), "why": fallback.get("why")},
            })
        events = self.clock.learner.calendar(morning, morning) if hasattr(self.clock.learner, "calendar") else []
        r = a.after_sleep
        facts: dict[str, Any] = {
            "morning": morning.isoformat(),
            "weekday": morning.isoweekday(),
            "calendar_readable": self.clock.calendar_fresh(r.calendar_fresh_hours),
            "calendar": [{k: e.get(k) for k in ("title", "start", "end", "calendar", "all_day")} for e in events],
            "wake_events": [{"title": e.get("title"), "start": e.get("start")} for e in wake_events(events, morning, a.calendar_names)],
            "kept_evening_before": self.clock.cached(morning, r.cache_days),
            "sleep_learned": self.clock.sleep(),
            "presence": self.presence(),
        }
        if now.date() == morning:
            hour, minute = divmod(parse_clock(self.settings.learning.sleep.night_from), 60)
            night = datetime.combine(morning - timedelta(days=1), datetime.min.time(), tzinfo=now.tzinfo).replace(hour=hour, minute=minute)
            from medra.alarm_clock import last_screen_off

            off = last_screen_off(self.clock.screen(morning), night, now)
            facts["screen_off_last_night"] = off.strftime("%H:%M") if off else None
        return {"now": now.isoformat(timespec="minutes"), "alarms": out, "facts": facts}

    def fallback_row(self, alarm: Alarm, morning: date, planning: datetime | None) -> dict[str, Any]:
        """The last good rule for [alarm] on [morning]: its own time, or the old rule for an alarm with norms only."""
        if alarm.time:
            return {"for": morning.isoformat(), "time": alarm.time, "source": "time", "why": "the alarm's own time", "because": {}}
        return self.clock.ruled(morning, planning, alarm.days or None)

    async def plan_set(self, args: dict[str, Any]) -> dict[str, Any]:
        """The agent keeps [args]' time for an alarm's morning, and it is read back: the row the phone reads must show it.
        A change the person made by hand for that morning stays above it."""
        alarm = self.book.get(str(args.get("alarm") or ""))
        if alarm is None:
            raise ValueError("there is no such alarm")
        if not alarm.norms or alarm.mode == "off" or not alarm.on:
            raise ValueError("only an alarm with norms that is on is decided by the agent")
        now = self.now()
        day = self.morning_for(now, str(args.get("for") or "") or None)
        if day < now.date() or day > now.date() + timedelta(days=7):
            raise ValueError("the morning is today or one of the next seven days")
        hm = args.get("time")
        if hm is not None and not (isinstance(hm, str) and HM.match(hm)):
            raise ValueError("time is HH:MM, or null when the norms say it does not ring")
        why = str(args.get("why") or "")[:300]
        norm = str(args.get("norm") or "")[:300] or None
        async with self.clock.lock:
            worked = {
                "for": day.isoformat(), "rule": "agent", "time": hm, "starts": hm, "source": "agent" if hm else "skipped",
                "why": why, "norm": norm, "because": {}, "steps": [], "text": f"The agent decided {hm or 'no wake'} for {day.isoformat()}: {why}",
            }
            if alarm.legacy:
                from medra.alarm_clock import by_hand, start_of, steps_from

                start = start_of(parse_clock(hm), self.settings) if hm else None
                worked.update({"starts": clock(start) if start is not None else None, "steps": steps_from(start, self.settings)})
                worked = by_hand(worked, self.clock.hands().get(day.isoformat()), self.settings)
            row = self.clock.row(now, "agent", worked)
            if not alarm.legacy:
                row["alarm"] = alarm.id
            row["actions_would"] = self.would(alarm, day, worked.get("time"))
            self.clock.keep(row)
        found = self.occurrence(alarm, day)
        expected = row.get("time")
        if (found or {}).get("time") != expected:
            raise RuntimeError("the time was kept but the alarm does not show it")
        self.clock.changed()
        return {"alarm": alarm.id, "for": day.isoformat(), "time": expected, "by": (found or {}).get("by"), "why": why}

    def would(self, alarm: Alarm, day: date, hm: str | None) -> list[dict[str, Any]]:
        """What [alarm] would do on [day] at [hm], one line per action at its time: the shadow log."""
        if not hm:
            return []
        start = parse_clock(hm)
        out = []
        for x in alarm.actions:
            when = "on_stop" if ACTIONS[x.kind].on_stop else clock((start + x.offset_minutes) % 1440)
            out.append({"at": when, "action": x.id, "kind": x.kind, "would": what_happens(x.kind, "active"), "args": {k: v for k, v in x.args.items() if k != "norms"}})
        return out

    # --- the plans: the last good rule first, then the agent ---------------------------------------------------------

    async def tick(self) -> None:
        """Each pass: at the evening and the morning plan, the rule's rows for alarms with norms only and the agent woken;
        then what is due of each alarm (shadow: logged; active: done and read back); once alarms that rang are turned off."""
        now = self.now()
        a = self.settings.alarm_clock
        state = self.state()
        every = self.book.all()
        if not any(x.on and x.mode != "off" for x in every):
            return  # nothing to plan or do, and nothing is written
        deciding = [x for x in every if x.norms and x.on and x.mode != "off"]
        for moment, at_, key in (("evening", a.at, "alarms_evening"), ("morning", a.after_sleep.plan_at, "alarms_morning")):
            slot = latest_slot(now, at_, state.get(key))
            if slot is None:
                continue
            self.write_state(**{key: slot.date().isoformat()})
            state = self.state()
            if now - slot > timedelta(hours=a.catch_up_hours if moment == "evening" else a.after_sleep.catch_up_hours):
                continue
            morning = slot.date() + timedelta(days=1) if moment == "evening" else slot.date()
            for alarm in deciding:
                if alarm.legacy or alarm.time:
                    continue  # the old Despertador's rows come from its own evening; an own time needs no row
                row = self.clock.row(now, "schedule" if moment == "evening" else "plan", self.fallback_row(alarm, morning, now if moment == "morning" else None))
                row["alarm"] = alarm.id
                row["actions_would"] = self.would(alarm, morning, row.get("time"))
                self.clock.keep(row)
            if deciding:
                try:
                    self.emit("alarm_plan_due", moment=moment, morning=morning.isoformat())
                except Exception:
                    log.exception("waking the Despertador's agent failed")
        await self.due(now)

    async def due(self, now: datetime) -> None:
        a = self.settings.alarm_clock
        zone = self.clock.zone()
        done = dict(self.state().get("done") or {})
        changed = False
        for alarm in self.book.all():
            if not alarm.on or alarm.mode == "off":
                continue
            for back in (1, 0):
                day = now.date() - timedelta(days=back)
                found = self.occurrence(alarm, day)
                if not found or not found["time"]:
                    continue
                wake = ring_epoch(found["for"], found["time"], zone)
                nid = night_of(alarm, found["for"], found["time"])
                for x in alarm.actions:
                    if ACTIONS[x.kind].on_stop or x.kind == "ring":
                        continue
                    moment = wake + x.offset_minutes * 60
                    key = f"{nid}/{x.id}"
                    if key in done or not (moment <= now.timestamp() <= moment + a.fire_catch_up_minutes * 60):
                        continue
                    done[key] = "started"
                    self.write_state(done=done)
                    rule = what_happens(x.kind, alarm.mode)
                    if rule == "log":
                        self.log_shadow(alarm, found["for"], x, now)
                        done[key] = "logged"
                    elif rule == "server":
                        ok, line = await self.do(x)
                        done[key] = "confirmed" if ok else "failed"
                        append_line(self.folder / "fired.jsonl", json.dumps({"at": now.isoformat(timespec="seconds"), "alarm": alarm.id, "night_id": nid, "action": x.id, "kind": x.kind, "ok": ok, "line": line}, ensure_ascii=False))
                    else:
                        done[key] = "phone"
                    changed = True
                confirming = [x for x in alarm.actions if ACTIONS[x.kind].confirms]
                if alarm.mode == "active" and confirming and all(done.get(f"{nid}/{x.id}") == "confirmed" for x in confirming):
                    if (self.state().get("ring_marks") or {}).get(nid) != "verified":
                        self.mark_ring(nid, "verified")
                if alarm.mode == "shadow" and wake <= now.timestamp() <= wake + a.fire_catch_up_minutes * 60 and f"{nid}/ring" not in done:
                    self.log_shadow(alarm, found["for"], next(x for x in alarm.actions if x.kind == "ring"), now)
                    done[f"{nid}/ring"] = "logged"
                    changed = True
                if not alarm.days and wake + 60 <= now.timestamp() and back == 0 and alarm.mode == "active":
                    self.book.put(alarm.model_copy(update={"on": False}))
        if changed:
            oldest = (now.date() - timedelta(days=a.keep_days)).isoformat()
            self.write_state(done={k: v for k, v in done.items() if (re.search(r"\d{4}-\d{2}-\d{2}", k) or [oldest])[0] >= oldest})

    def log_shadow(self, alarm: Alarm, day: str, x: AlarmAction, now: datetime) -> None:
        """In shadow nothing fires: Medra keeps what it would have done, with the action, at the moment it would have."""
        args = {k: v for k, v in x.args.items() if k != "norms"}
        append_line(self.folder / "shadow.jsonl", json.dumps({"at": now.isoformat(timespec="seconds"), "alarm": alarm.id, "for": day, "action": x.id, "kind": x.kind, "would": "server" if ACTIONS[x.kind].runs == "server" else "phone", "args": args}, ensure_ascii=False))

    def shadow_log(self, alarm_id: str | None = None, limit: int = 200) -> list[dict[str, Any]]:
        try:
            lines = (self.folder / "shadow.jsonl").read_text().splitlines()
        except OSError:
            return []
        out = []
        for line in reversed(lines):
            try:
                row = json.loads(line)
            except json.JSONDecodeError:
                continue
            if alarm_id is None or row.get("alarm") == alarm_id:
                out.append(row)
            if len(out) >= limit:
                break
        return out

    # --- doing it at home, and reading it back -----------------------------------------------------------------------

    async def do(self, x: AlarmAction) -> tuple[bool, str]:
        """Does one house action and reads its effect back. True only when what it changed shows as asked."""
        try:
            if x.kind == "tv_page":
                return await self.open_tv(x)
            call = home_call(x)
            if call is None or self.home is None:
                return False, "Home Assistant is not set up here"
            domain, service, data, entity, confirmed = call
            before = await self.home.states(entity)
            status, text = await self.home.call(domain, service, data)
            if status is None or not 200 <= status < 300:
                return False, f"{domain}.{service} answered {status}: {text[:120]}"
            a = self.settings.alarm_clock
            waited = 0.0
            while True:
                after = await self.home.states(entity)
                if isinstance(after, dict) and confirmed(before if isinstance(before, dict) else {}, after):
                    return True, f"{entity} is {after.get('state')}"
                if waited >= a.check_seconds:
                    return False, f"{entity} did not show it in {a.check_seconds:g} s"
                await asyncio.sleep(a.check_every_seconds)
                waited += a.check_every_seconds
        except Exception as error:
            log.exception("an alarm's action at home failed")
            return False, type(error).__name__

    async def open_tv(self, x: AlarmAction) -> tuple[bool, str]:
        if self.send is None:
            return False, "nothing can be sent from here"
        url = str(x.args["bridge"]).rstrip("/") + self.settings.alarm_clock.tv_open_path.format(device=x.args["device"])
        status, text = await self.send("POST", url, {"type": "webview.navigate", "path": x.args["page"]})
        ok = status is not None and 200 <= status < 300 and '"error"' not in text
        return ok, f"the TV bridge answered {status}"

    # --- talking to change the norms ---------------------------------------------------------------------------------

    async def talk(self, alarm_id: str, ask: str) -> dict[str, Any]:
        alarm = self.book.get(alarm_id)
        if alarm is None:
            raise KeyError(alarm_id)
        if self.ask is None:
            raise RuntimeError(words(self.settings, self.language())["talk_unreachable"])
        a = self.settings.alarm_clock
        prompt = a.talk_prompt.format(name=alarm.name, norms=alarm.norms or "", time=alarm.time or "-", days=",".join(map(str, alarm.days)) or "once", ask=ask[:1000])
        try:
            async with asyncio.timeout(a.talk_timeout_seconds):
                said = await self.ask(prompt)
        except TimeoutError:
            said = None
        found = parse_json(said or "")
        after = str(found.get("norms") or "").strip()
        if not after:
            raise RuntimeError(words(self.settings, self.language())["talk_none"])
        proposal = {
            "id": secrets.token_hex(5), "alarm": alarm.id, "said": str(found.get("said") or "")[:400], "before": alarm.norms or "", "after": after,
            "lines": norm_diff(alarm.norms or "", after), "agent": {"id": a.agent, "name": words(self.settings, self.language())["name"]},
        }
        kept = [p for p in self.state().get("proposals") or [] if isinstance(p, dict)][-(a.talk_keep - 1):]
        self.write_state(proposals=[*kept, proposal])
        return proposal

    def apply(self, alarm_id: str, proposal_id: str) -> dict[str, Any]:
        proposal = next((p for p in self.state().get("proposals") or [] if p.get("id") == proposal_id and p.get("alarm") == alarm_id), None)
        alarm = self.book.get(alarm_id)
        if proposal is None or alarm is None:
            raise KeyError(proposal_id)
        if (alarm.norms or "") != proposal["before"]:
            raise ValueError(words(self.settings, self.language())["talk_changed"])
        given = AlarmIn(**{**alarm.model_dump(exclude={"id", "legacy"}), "norms": proposal["after"]})
        out = self.update(alarm_id, given)
        self.write_state(proposals=[p for p in self.state().get("proposals") or [] if p.get("id") != proposal_id])
        return out

    # --- Buenos días -------------------------------------------------------------------------------------------------

    def voices(self) -> dict[str, Any]:
        import os

        s = self.settings.alarm_clock.speech
        have_edge = self.edge is not None or _edge_installed()
        return {"chain": list(s.voices), "available": {"elevenlabs": bool(os.environ.get(s.elevenlabs_key_env)) and bool(s.elevenlabs_voice), "edge": have_edge, "phone": True}}

    async def dismissed(self, alarm_id: str, night: str | None, where: str, trying: bool = False) -> dict[str, Any]:
        """The alarm was stopped ([where]: phone or tv): if it has "Buenos días", the agent writes it now and it is voiced
        by the first voice of the chain that gives audio. Handed to the TV when the TV stopped it and a TV page is there;
        otherwise the phone says it. In shadow it is written and kept, and nothing is said."""
        alarm = self.book.get(alarm_id)
        if alarm is None:
            raise KeyError(alarm_id)
        speech = next((x for x in alarm.actions if x.kind == "speech"), None)
        if speech is None:
            return {"text": None, "audio_url": None, "voice": None, "spoken_on": None}
        s = self.settings.alarm_clock.speech
        lang = self.language()
        code = (lang or "en").split("-")[0]
        norms = str(speech.args.get("norms") or "") or s.norms.get(code) or s.norms["en"]
        knows = await self.knows() if self.knows is not None else {}
        prompt = s.prompt.format(name=alarm.name, norms=norms, facts=json.dumps(knows, ensure_ascii=False, indent=1), language=lang or "the person's language")
        text = None
        if self.ask is not None:
            try:
                async with asyncio.timeout(s.timeout_seconds):
                    text = await self.ask(prompt)
            except TimeoutError:
                text = None
        text = (text or "").strip()[: s.max_chars] or None
        if text is None:
            return {"text": None, "audio_url": None, "voice": "phone", "spoken_on": None}
        sid = secrets.token_hex(6)
        audio, voice = await self.voice(text, code, str(speech.args.get("voice") or "") or None)
        folder = self.folder / "speech"
        folder.mkdir(parents=True, exist_ok=True)
        if audio:
            (folder / f"{sid}.mp3").write_bytes(audio)
        url = f"/alarms/speech/{sid}.mp3" if audio else None
        spoken = "phone"
        tv = next((x for x in alarm.actions if x.kind == "tv_page"), None)
        if alarm.mode == "shadow" and not trying:
            spoken = None
        elif where == "tv" and tv is not None and self.send is not None:
            target = str(tv.args["bridge"]).rstrip("/") + self.settings.alarm_clock.tv_speech_path
            status, _ = await self.send("POST", target, {"device": tv.args["device"], "text": text, "audio_url": url})
            spoken = "tv" if status is not None and 200 <= status < 300 else "phone"
        append_line(folder / "said.jsonl", json.dumps({"id": sid, "at": self.now().isoformat(timespec="seconds"), "alarm": alarm.id, "night_id": night, "where": where, "voice": voice, "spoken_on": spoken, "text": text}, ensure_ascii=False))
        self.trim_speech(folder)
        return {"text": text, "audio_url": url, "voice": voice, "spoken_on": spoken}

    def trim_speech(self, folder: Path) -> None:
        files = sorted(folder.glob("*.mp3"), key=lambda f: f.stat().st_mtime)
        for f in files[: max(0, len(files) - self.settings.alarm_clock.speech.keep)]:
            f.unlink(missing_ok=True)

    async def voice(self, text: str, code: str, wanted: str | None) -> tuple[bytes | None, str]:
        """The first voice of the chain (from [wanted] on, when the action names one) that gives audio; `phone` gives none
        and the phone speaks the text itself."""
        import os

        s = self.settings.alarm_clock.speech
        chain = list(s.voices)
        if wanted in chain:
            chain = chain[chain.index(wanted):]
        for name in chain:
            try:
                async with asyncio.timeout(s.timeout_seconds):
                    if name == "elevenlabs":
                        key = os.environ.get(s.elevenlabs_key_env)
                        if not key or not s.elevenlabs_voice:
                            continue
                        async with httpx.AsyncClient(transport=self.transport) as client:
                            reply = await client.post(s.elevenlabs_url.format(voice=s.elevenlabs_voice), headers={"xi-api-key": key, "accept": "audio/mpeg"}, json={"text": text, "model_id": s.elevenlabs_model})
                        if reply.status_code == 200 and reply.content:
                            return reply.content, name
                    elif name == "edge":
                        made = await (self.edge or edge_speak)(text, s.edge_voices.get(code) or s.edge_voices.get("en") or "")
                        if made:
                            return made, name
                    elif name == "phone":
                        return None, "phone"
            except Exception:
                log.warning("the voice %s failed; the next one is tried", name, exc_info=True)
        return None, "phone"


def _edge_installed() -> bool:
    import importlib.util

    return importlib.util.find_spec("edge_tts") is not None


async def edge_speak(text: str, voice: str) -> bytes | None:
    """edge-tts's audio for [text], or None without the package or a voice."""
    if not voice or not _edge_installed():
        return None
    import edge_tts  # type: ignore[import-not-found]

    out = b""
    async for chunk in edge_tts.Communicate(text, voice).stream():
        if chunk.get("type") == "audio":
            out += chunk["data"]
    return out or None


def night_of(alarm: Alarm, day: str, hm: str) -> str:
    return f"alarm:{alarm.id}:{day}T{hm}"


def home_call(x: AlarmAction) -> tuple[str, str, dict[str, Any], str, Callable[[dict[str, Any], dict[str, Any]], bool]] | None:
    """What a house action calls and how its effect is read back, for every Home Assistant kind: the domain and service,
    the data, the entity read, and whether the state read after (against the one before) shows it."""
    entity = str(x.args.get("entity") or "")
    domain = entity.split(".", 1)[0]

    def on(before: dict[str, Any], after: dict[str, Any]) -> bool:
        return after.get("state") == "on"

    def awake(before: dict[str, Any], after: dict[str, Any]) -> bool:
        return str(after.get("state")) not in ("off", "unavailable", "unknown", "standby", "None", "")

    def ran(before: dict[str, Any], after: dict[str, Any]) -> bool:
        was = (before.get("attributes") or {}).get("last_triggered")
        now = (after.get("attributes") or {}).get("last_triggered")
        return after.get("state") == "on" or (now is not None and now != was)

    if x.kind == "ha_light":
        data = {"entity_id": entity, **({"brightness_pct": int(x.args["brightness_pct"])} if x.args.get("brightness_pct") is not None else {})}
        return "light", "turn_on", data, entity, on
    if x.kind == "ha_script":
        return "script", "turn_on", {"entity_id": entity, "variables": dict(x.args.get("variables") or {})}, entity, ran
    if x.kind == "ha_tv":
        check = str(x.args.get("check") or entity)
        return domain, "turn_on", {"entity_id": entity}, check, awake
    if x.kind == "ha_switch":
        return domain, "turn_on", {"entity_id": entity}, entity, on
    return None


def parse_json(text: str) -> dict[str, Any]:
    found = re.search(r"\{.*\}", text, re.S)
    if not found:
        return {}
    try:
        value = json.loads(found.group(0))
    except json.JSONDecodeError:
        return {}
    return value if isinstance(value, dict) else {}


def norm_diff(before: str, after: str) -> list[dict[str, str]]:
    """The norms after a change line by line: kept, added (violet on the phone) or removed (struck through)."""
    a = [x for x in before.splitlines() if x.strip()]
    b = [x for x in after.splitlines() if x.strip()]
    out = []
    for line in difflib.ndiff(a, b):
        op, text = line[:2], line[2:]
        if op == "  ":
            out.append({"op": "keep", "text": text})
        elif op == "+ ":
            out.append({"op": "add", "text": text})
        elif op == "- ":
            out.append({"op": "remove", "text": text})
    return out


# --- what can be added, from what is connected ------------------------------------------------------------------------

HA_KINDS = {"light": "ha_light", "script": "ha_script", "remote": "ha_tv", "media_player": "ha_tv", "switch": "ha_switch", "input_boolean": "ha_switch"}


async def catalogue(alarms: Alarms) -> dict[str, Any]:
    """What can happen when an alarm rings, grouped by connection: the phone, the Home Assistant entities in the domains
    the person allows (home_assistant.service_domains), Medra's words and music. The phone fills in its own music apps."""
    settings = alarms.settings
    w = words(settings, alarms.language())
    groups = [{"key": "phone", "label": w["group_phone"], "connected": True, "items": [{"kind": k, "label": w[k], "detail": w.get(f"{k}_detail", ""), "args": {}} for k in ("sound", "vibrate")]}]
    from medra.home_assistant import HomeError, prefixes, the_connection

    connected = the_connection(settings) is not None
    items = []
    if connected and alarms.home is not None:
        allowed = {p.split("/")[3] for p in prefixes(settings) if p.startswith("/api/services/")}
        try:
            found = await alarms.home.entities([d for d in HA_KINDS if d in allowed])
        except HomeError:
            found = []
        for e in found:
            kind = HA_KINDS.get(e["domain"])
            if kind:
                items.append({"kind": kind, "label": e["name"], "detail": w.get(f"{kind}_detail", ""), "args": {"entity": e["entity_id"], "name": e["name"]}})
    groups.append({"key": "home_assistant", "label": w["group_home_assistant"], "connected": connected, "items": items})
    groups.append({"key": "tv", "label": w["group_tv"], "connected": tv_connected(settings, alarms.book.all()), "items": [{"kind": "tv_page", "label": w["tv_page"], "detail": w["tv_page_detail"], "args": {}}]})
    lang = (alarms.language() or "en").split("-")[0]
    norms = settings.alarm_clock.speech.norms
    groups.append({"key": "medra", "label": w["group_medra"], "connected": True, "items": [
        {"kind": "speech", "label": w["speech"], "detail": w["speech_detail"], "args": {"norms": norms.get(lang) or norms["en"]}},
        {"kind": "words", "label": w["words"], "detail": w["words_detail"], "args": {}},
    ]})
    groups.append({"key": "music", "label": w["group_music"], "connected": True, "items": [{"kind": k, "label": w[k], "detail": w[f"{k}_detail"], "args": {}} for k in ("music_app", "music_file")]})
    return {"groups": groups}


def tv_connected(settings: Settings, every: list[Alarm]) -> bool:
    """Whether a TV bridge is really reachable from here: a TV page of some alarm names a bridge that is one of the
    person's hosts. With none, the group says it is not connected."""
    from medra.net_rule import HostBook, same_place

    bridges = [str(x.args.get("bridge") or "") for a in every for x in a.actions if x.kind == "tv_page"]
    hosts = HostBook(settings.connectors_dir).all()
    return any(same_place(h, b) for b in bridges if b for h in hosts)


# --- the agent's tools ------------------------------------------------------------------------------------------------


def alarm_tools(alarms: Alarms) -> list[Any]:
    from medra.harness.manifest import Effect
    from medra.tools.registry import Failed, Said, define

    async def read(args: dict[str, Any]) -> str:
        return json.dumps(await alarms.for_agent(str(args.get("for") or "") or None), ensure_ascii=False)

    async def plan(args: dict[str, Any]) -> str:
        try:
            return json.dumps(await alarms.plan_set(args), ensure_ascii=False)
        except (ValueError, RuntimeError) as error:
            return Failed(str(error))

    def said(args: dict[str, Any], language: str | None = None) -> Any:
        if args.get("time") is None:
            return Said("alarm_plan_set.none", {}, [])
        return Said("alarm_plan_set", {"time": str(args.get("time"))}, [])

    return [
        define(
            "alarms_read",
            {"en": "Reading the alarms", "es": "Leyendo las alarmas"},
            "The alarms that follow norms, with the morning being decided, what decides it now and the last good rule's time, "
            "and what Medra knows for that morning: the calendar (and \"Despertar\" events), whether it could be read, the "
            "time kept the evening before, when the phone was left last night, the sleep learned, whether the person is home.",
            {"for": {"type": "string", "maxLength": 10, "description": "today, tomorrow or YYYY-MM-DD; by default the next morning to decide."}},
            Effect.READ,
            read,
        ),
        define(
            "alarm_plan_set",
            {"en": "Setting an alarm's time", "es": "Poniendo la hora de una alarma"},
            "Keep the time an alarm with norms rings on one morning, as its norms decide. It is read back: it fails unless the "
            "alarm now shows it. A change the person made by hand that morning stays above it.",
            {
                "alarm": {"type": "string", "maxLength": 40, "description": "The alarm's id, from alarms_read."},
                "for": {"type": "string", "maxLength": 10, "description": "today, tomorrow or YYYY-MM-DD."},
                "time": {"type": ["string", "null"], "maxLength": 5, "description": "HH:MM, or null when the norms say it does not ring."},
                "why": {"type": "string", "maxLength": 300, "description": "One short line in the person's language saying why."},
                "norm": {"type": "string", "maxLength": 300, "description": "The norm line that decided it, as written."},
            },
            Effect.WRITE,
            plan,
            ["alarm", "for", "why"],
            describe=said,
        ),
    ]


# --- the routes -------------------------------------------------------------------------------------------------------


def add_alarm_routes(app: FastAPI, alarms: Alarms, authorize: Callable[..., Any]) -> None:
    def refused(error: Exception, status: int = 422) -> HTTPException:
        return HTTPException(status, str(error).splitlines()[0])

    @app.get("/alarms", dependencies=[Depends(authorize)])
    async def list_alarms() -> dict[str, Any]:
        """Every alarm with its next ring, and the night until the next one."""
        return alarms.listing()

    @app.post("/alarms", status_code=201, dependencies=[Depends(authorize)])
    async def create(body: dict[str, Any] = Body(...)) -> dict[str, Any]:
        try:
            async with alarms.clock.lock:
                return alarms.create(AlarmIn.model_validate(body))
        except (ValidationError, ValueError, RuntimeError) as error:
            raise refused(error) from error

    @app.put("/alarms/{alarm_id}", dependencies=[Depends(authorize)])
    async def update(alarm_id: str, body: dict[str, Any] = Body(...)) -> dict[str, Any]:
        try:
            async with alarms.clock.lock:
                return alarms.update(alarm_id, AlarmIn.model_validate(body))
        except KeyError as error:
            raise HTTPException(404, "no such alarm") from error
        except (ValidationError, ValueError, RuntimeError) as error:
            raise refused(error) from error

    @app.delete("/alarms/{alarm_id}", dependencies=[Depends(authorize)])
    async def delete(alarm_id: str) -> dict[str, Any]:
        async with alarms.clock.lock:
            if not alarms.book.delete(alarm_id):
                raise HTTPException(404, "no such alarm")
        alarms.clock.changed()
        return {"deleted": alarm_id}

    @app.post("/alarms/{alarm_id}/skip", dependencies=[Depends(authorize)])
    async def skip(alarm_id: str, body: dict[str, Any] = Body(default={})) -> dict[str, Any]:
        try:
            async with alarms.clock.lock:
                return alarms.skip(alarm_id, body.get("undo") is True)
        except KeyError as error:
            raise HTTPException(404, "no such alarm") from error

    @app.get("/alarms/actions", dependencies=[Depends(authorize)])
    async def actions() -> dict[str, Any]:
        return await catalogue(alarms)

    @app.get("/alarms/shadow", dependencies=[Depends(authorize)])
    async def shadow(alarm: str | None = None) -> dict[str, Any]:
        """What alarms in shadow would have done, newest first."""
        return {"rows": alarms.shadow_log(alarm)}

    @app.post("/alarms/{alarm_id}/talk", dependencies=[Depends(authorize)])
    async def talk(alarm_id: str, body: dict[str, Any] = Body(...)) -> dict[str, Any]:
        ask = str(body.get("ask") or "").strip()
        if not ask:
            raise HTTPException(422, "ask is what the person said")
        try:
            return await alarms.talk(alarm_id, ask)
        except KeyError as error:
            raise HTTPException(404, "no such alarm") from error
        except RuntimeError as error:
            raise HTTPException(502, str(error)) from error

    @app.post("/alarms/{alarm_id}/talk/{proposal_id}/apply", dependencies=[Depends(authorize)])
    async def apply(alarm_id: str, proposal_id: str) -> dict[str, Any]:
        try:
            async with alarms.clock.lock:
                return alarms.apply(alarm_id, proposal_id)
        except KeyError as error:
            raise HTTPException(404, "no such proposal") from error
        except (ValueError, RuntimeError) as error:
            raise HTTPException(409, str(error)) from error

    @app.get("/alarms/rings", dependencies=[Depends(authorize)])
    async def rings() -> dict[str, Any]:
        return alarms.rings()

    @app.post("/alarms/rings", dependencies=[Depends(authorize)])
    async def mark(body: dict[str, Any] = Body(...)) -> dict[str, Any]:
        try:
            async with alarms.clock.lock:
                found = alarms.mark_ring(str(body.get("night_id") or ""), str(body.get("state") or ""))
        except ValueError as error:
            raise HTTPException(422, str(error)) from error
        if found is None:
            raise HTTPException(409, "that night is not one of the rings")
        return found

    @app.post("/alarms/{alarm_id}/dismissed", dependencies=[Depends(authorize)])
    async def dismissed(alarm_id: str, body: dict[str, Any] = Body(default={})) -> dict[str, Any]:
        """The alarm was stopped on the phone or the TV: "Buenos días" is written and voiced now, when it has it."""
        where = str(body.get("where") or "phone")
        if where not in ("phone", "tv"):
            raise HTTPException(422, "where is phone or tv")
        try:
            return await alarms.dismissed(alarm_id, str(body.get("night_id") or "") or None, where)
        except KeyError as error:
            raise HTTPException(404, "no such alarm") from error

    @app.post("/alarms/{alarm_id}/speech/try", dependencies=[Depends(authorize)])
    async def speech_try(alarm_id: str) -> dict[str, Any]:
        try:
            return await alarms.dismissed(alarm_id, None, "phone", trying=True)
        except KeyError as error:
            raise HTTPException(404, "no such alarm") from error

    @app.get("/alarms/speech/voices", dependencies=[Depends(authorize)])
    async def voices() -> dict[str, Any]:
        return alarms.voices()

    @app.get("/alarms/speech/{name}", dependencies=[Depends(authorize)])
    async def speech_audio(name: str) -> FileResponse:
        if not re.fullmatch(r"[0-9a-f]{12}\.mp3", name):
            raise HTTPException(404, "no such audio")
        path = alarms.folder / "speech" / name
        if not path.is_file():
            raise HTTPException(404, "no such audio")
        return FileResponse(path, media_type="audio/mpeg")
