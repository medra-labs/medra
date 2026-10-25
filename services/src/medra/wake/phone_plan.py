"""Routines that run on the phone by themselves (docs/PLATFORM.md, "How server and phone split one routine").

A routine whose triggers, checks and steps are all on the phone or a time runs on the phone, from a copy, with no network
at the moment it runs. `where_of` is the one function that says where each part of a routine is: a trigger the phone
notices (`place`, `phone`, `notification`) is `phone`; a scheduled trigger that does not last (`time`, `moment`, a
`calendar` edge) is `time`, since its slots are worked out ahead as absolute moments; a fact the phone can read alone
(`day`, worked out ahead for the next days; `time`, its own clock; `ran`, its own runs and the server's last one) is
`phone`; a `phone`, `wait` or `read` step of such a fact is `phone`; anything else, a model turn included, is `server`.
`kept_on_server` lists the parts that keep a routine on the server, and a routine with none runs on the phone.
tests/test_phone_plan.py walks the whole table of trigger, fact and step kinds.

`GET /routines/phone-plan` gives the phone each such routine: its copy (with its version), its next slots as epochs, what
each slot gives a step, and the day facts it needs already worked out. The phone sets exact alarms for the slots,
registers its watchers, checks and runs everything itself, and sends each run to the wake log when it can
(`POST /routines/phone-runs`, idempotent by the phone's run id).

Never twice: the server remembers which routines the phone was last handed (`handed`) and runs none of them on a slot or a
change the phone heard; the phone runs only what it was handed. A routine that became mixed stays the phone's until the
phone reads the plan again (the server pushes "check now" when the plan changes), and a routine that became phone-only
stays the server's until then, so in between it runs once, from whichever copy holds it. "Probar ahora" still runs on
the server.
"""

import asyncio
import hashlib
import json
import logging
from collections.abc import Awaitable, Callable
from datetime import date, datetime, time, timedelta
from typing import Any, Literal

from pydantic import BaseModel, ConfigDict, Field, ValidationError, model_validator

from medra.atomic import write_atomic
from medra.schedule import limit
from medra.steps import Step, read_line, said_of
from medra.wake.facts import FACTS
from medra.wake.phone_steps import phone_line
from medra.wake.plan import data_fields, shown_tokens
from medra.wake.triggers import TRIGGERS, Trigger, slots_of, triggers_of
from medra.wake.watch import resolve

log = logging.getLogger("medra")

TIME, PHONE, SERVER = "time", "phone", "server"

# The facts the phone reads by itself, and how: `day` from the plan (worked out ahead), `time` from its clock, `ran` from
# its own runs and the server's last one. Every other fact is read on the server.
PHONE_FACTS: dict[str, str] = {"day": "plan", "time": "clock", "ran": "log"}
# The step kinds the phone runs by itself; a read step only of a fact it reads by itself.
PHONE_STEP_KINDS: tuple[str, ...] = ("phone", "wait", "read")


class PlanError(Exception):
    """What the phone sent cannot be taken. The message is safe to show."""


# --- where each part is ---------------------------------------------------------------------------------------------------


def trigger_where(trigger: Trigger) -> str:
    """Where [trigger] is noticed for a routine on the phone: `phone`, `time` (slots worked out ahead) or `server`."""
    row = TRIGGERS[trigger.kind]
    if row.where == PHONE:
        return PHONE
    if row.scheduled and not trigger.held:
        # A held calendar trigger lasts while its event does: its end is followed on the server.
        return TIME
    return SERVER


def fact_where(fact: str) -> str:
    return PHONE if fact in PHONE_FACTS and FACTS[fact].built else SERVER


def step_where(step: Step) -> str:
    """Where [step] runs for a routine on the phone, its own checks included."""
    if step.kind not in PHONE_STEP_KINDS:
        return SERVER
    if step.kind == "read" and fact_where(str(step.fact)) != PHONE:
        return SERVER
    if step.only_if is not None and any(fact_where(g.fact) != PHONE for g in step.only_if.guards):
        return SERVER
    return PHONE


def kept_on_server(routine: Any) -> list[str]:
    """The parts that keep [routine] on the server, in the order the card reads them ("when 1", "only_if 2", "steps 3",
    "prompt"); empty when it runs on the phone. One function over every kind (tests/test_phone_plan.py)."""
    out: list[str] = []
    if getattr(routine, "prompt", None) or getattr(routine, "prepare", None) is not None:
        out.append("prompt")
    triggers = triggers_of(routine)
    if not triggers:
        out.append("when")
    for i, trigger in enumerate(triggers, 1):
        if trigger_where(trigger) == SERVER:
            out.append(f"when {i}")
    only_if = getattr(routine, "only_if", None)
    for i, guard in enumerate(only_if.guards if only_if else [], 1):
        if fact_where(guard.fact) != PHONE:
            out.append(f"only_if {i}")
    if not getattr(routine, "steps", None):
        out.append("steps")
    for name in ("steps", "fallback"):
        for i, step in enumerate(getattr(routine, name, None) or [], 1):
            if step_where(step) != PHONE:
                out.append(f"{name} {i}")
    return out


def runs_on_phone(routine: Any) -> bool:
    return not kept_on_server(routine)


# --- the plan -------------------------------------------------------------------------------------------------------------


def version_of(value: Any) -> str:
    return hashlib.sha256(json.dumps(value, sort_keys=True, ensure_ascii=False, default=str).encode()).hexdigest()[:16]


def quiet_end(slot: datetime, hours: str | None) -> datetime | None:
    """When the quiet hours "HH:MM-HH:MM" that hold [slot] end, or None when [slot] is not in them."""
    from medra.wake.waker import quiet

    if not hours or not quiet(slot, hours):
        return None
    end_text = hours.split("-")[1]
    end = datetime.combine(slot.date(), time(*map(int, end_text.split(":"))), tzinfo=slot.tzinfo)
    return end if end > slot else end + timedelta(days=1)


def _step_copy(step: Step, settings: Any, language: str | None, fields: list[dict[str, Any]] | None = None) -> dict[str, Any]:
    """A step as the phone runs it: its fields, its line in the person's words, and what it does on failure, how often it
    is tried again and the pause before, worked out from `steps.*` when it does not say."""
    s = settings.steps
    out = step.model_dump(mode="json", exclude_none=True, exclude_defaults=True)
    out["kind"] = step.kind
    if step.kind == "phone":
        out["line"] = phone_line(step.action, step.args, settings, language)
    elif step.kind == "read":
        out["line"] = read_line(step, settings, language)
    else:
        out["line"] = said_of(step, None, lambda entry, args: "", language, settings)
    # A value its text carries is shown by its name ("[hora prevista]"), as on the card; the args keep the token.
    out["line"] = shown_tokens(out["line"], fields or [])
    out["on_fail"] = step.on_fail or s.on_fail
    out["retries"] = min(step.retries if step.retries is not None else s.retries, s.max_retries)
    out["backoff_s"] = step.backoff_s if step.backoff_s is not None else s.backoff_seconds
    if step.kind == "wait":
        out["seconds"] = min(float(step.seconds or 0), s.max_wait_seconds)
    return out


def _trigger_copy(index: int, trigger: Trigger, places: list[dict[str, Any]]) -> dict[str, Any]:
    out = {"index": index, "where": trigger_where(trigger), **trigger.model_dump(mode="json", by_alias=True, exclude_none=True, exclude_defaults=True)}
    out["kind"] = trigger.kind
    if trigger.kind == "place":
        place = resolve(trigger.match.get("place", ""), places)
        # The place by its id, as the phone's geofence says it; a place not known is never heard.
        out["place_id"] = str(place["id"]) if place is not None else None
        out["place_name"] = str(place.get("name") or place["id"]) if place is not None else trigger.match.get("place", "")
    return out


def facts_used(routine: Any) -> set[str]:
    only_if = getattr(routine, "only_if", None)
    found = {g.fact for g in (only_if.guards if only_if else [])}
    for step in [*(getattr(routine, "steps", None) or []), *(getattr(routine, "fallback", None) or [])]:
        if step.kind == "read" and step.fact:
            found.add(step.fact)
        found |= {g.fact for g in (step.only_if.guards if step.only_if else [])}
    return found


def plan_of(
    routines: list[Any],
    settings: Any,
    now: datetime,
    sources: Any,
    places: list[dict[str, Any]],
    day: Callable[[date], dict[str, Any] | None],
    after: Callable[[Any], datetime],
    last_ran: Callable[[Any], str | None],
    active: Callable[[str], bool] = lambda agent: True,
    language: str | None = None,
) -> dict[str, Any]:
    """What the phone keeps and runs: every active routine that runs on the phone, with its copy, its slots from today's
    midnight for `routines.phone_plan.days` days (after [after] of each routine, the slot it last ran or when it was set,
    moved out of quiet hours as the server would, cut at `slots_max`), and the `day` fact of each of those days ([day],
    None when it cannot be said). [last_ran] is the day the server last ran a routine, for the `ran` fact. `version`
    changes when any of it does, which is not every minute: the window starts at midnight."""
    from medra.wake.routines import held

    p = settings.routines.phone_plan
    start = datetime.combine(now.date(), time(0), tzinfo=now.tzinfo)
    end = start + timedelta(days=p.days)
    on = settings.wake_enabled and settings.steps.on
    out_routines: list[dict[str, Any]] = []
    needs_day = False
    for routine in routines if on else []:
        if held(routine, "event") is not None or routine.finished is not None or not runs_on_phone(routine) or not active(routine.agent):
            continue
        if routine.until is not None and now.date() > routine.until:
            continue
        catch_up = limit(settings, "steps", timedelta(minutes=routine.catch_up_minutes) if routine.catch_up_minutes is not None else None)
        hours = settings.wake_quiet_hours if routine.quiet != "ignore" else None
        since = after(routine)
        slots: dict[str, dict[str, Any]] = {}
        triggers = triggers_of(routine)
        for index, trigger in enumerate(triggers):
            if trigger_where(trigger) != TIME:
                continue
            found = slots_of(trigger, sources, max(start, since), end)
            if trigger.kind == "time" and trigger.once:
                found = found[:1]
            for at, given in found:
                runs_at = quiet_end(at, hours) or at
                if runs_at - at > catch_up:
                    continue  # its quiet hours last longer than it may be late: the server would skip it too
                detail = {k: v for k, v in given.items() if k != "slot"}
                key = runs_at.isoformat()
                if key in slots:
                    slots[key]["missed"] += 1
                    continue
                slots[key] = {
                    "at": int(runs_at.timestamp()),
                    "slot": at.isoformat(timespec="minutes"),
                    "trigger": index,
                    "once": bool(trigger.kind == "time" and trigger.once),
                    "missed": 0,
                    # What the run gives a step ({{trigger.*}}) and how the wake log names it, as the server's tick does.
                    "detail": {**detail, "slot": at.strftime("%H:%M")},
                    "by": trigger.kind,
                }
        ordered = [slots[k] for k in sorted(slots, key=lambda k: slots[k]["at"])][: p.slots_max]
        copy = json.loads(routine.model_dump_json(exclude={"since", "created", "notes", "paused_for", "conversation"}))
        uses = facts_used(routine)
        fields = data_fields(routine, settings, language)
        needs_day = needs_day or "day" in uses
        out_routines.append(
            {
                "id": routine.id,
                "agent": routine.agent,
                "name": routine.name,
                "version": version_of(copy),
                "when": [_trigger_copy(i, t, places) for i, t in enumerate(triggers)],
                "only_if": routine.only_if.model_dump(mode="json", exclude_none=True) if routine.only_if else None,
                "steps": [_step_copy(s, settings, language, fields) for s in routine.steps],
                "fallback": [_step_copy(s, settings, language, fields) for s in routine.fallback],
                "restore": routine.restore,
                "quiet_hours": hours,
                "catch_up_minutes": catch_up.total_seconds() / 60,
                "cooldown_seconds": settings.wake_event_cooldown_seconds,
                "event_max_age_minutes": routine.catch_up_minutes if routine.catch_up_minutes is not None else settings.routines.watch.max_age_minutes,
                "until": routine.until.isoformat() if routine.until else None,
                "ran_on": last_ran(routine),
                "slots": ordered,
            }
        )
    days: dict[str, Any] = {}
    if needs_day:
        for i in range(p.days + 1):
            d = now.date() + timedelta(days=i)
            days[d.isoformat()] = day(d)
    zone = getattr(now.tzinfo, "key", None) or settings.wake_timezone or None
    body: dict[str, Any] = {
        "zone": zone,
        "offset_minutes": int((now.utcoffset() or timedelta()).total_seconds() // 60),
        "from": int(start.timestamp()),
        "until": int(end.timestamp()),
        "days": days,
        "text": bool(settings.router.share_text),
        "text_max": settings.routines.watch.text_max_chars,
        "routines": out_routines,
    }
    body["version"] = version_of(body)
    return body


# --- a run the phone sends back -----------------------------------------------------------------------------------------


class RanStep(BaseModel):
    model_config = ConfigDict(extra="ignore")

    line: str = ""
    status: Literal["done", "failed", "skipped", "interrupted"]
    error: str | None = None
    read: dict[str, Any] | None = None


class PhoneRun(BaseModel):
    """One run the phone did by itself: [id] is its own, the same when it sends it again."""

    model_config = ConfigDict(extra="forbid")

    id: str = Field(pattern=r"^[A-Za-z0-9_-]{1,64}$")
    routine: str = Field(min_length=1, max_length=64)
    version: str | None = Field(default=None, max_length=64)
    at: datetime
    ended: datetime | None = None
    trigger: dict[str, Any]
    outcome: Literal["done", "error", "skipped", "interrupted"]
    reason: str | None = Field(default=None, max_length=200)
    steps: list[RanStep] = Field(default_factory=list)
    guards: list[dict[str, Any]] | None = None
    unknown: list[str] = Field(default_factory=list)
    read: list[str] = Field(default_factory=list)

    @model_validator(mode="after")
    def _check(self) -> "PhoneRun":
        if self.trigger.get("kind") not in ("time", "event"):
            raise ValueError("a run on the phone starts on a time or on something the phone heard")
        if any(f not in FACTS for f in [*self.unknown, *self.read]):
            raise ValueError("unknown and read name facts")
        return self


class PhonePlan:
    """The server's side of the phone-only routines: the plan, which routines the phone holds, and the runs it sends
    back, written to the wake log through [waker]. [routines] gives every routine; [places] the person's known places;
    [active] whether an agent may work now."""

    def __init__(self, settings: Any, waker: Any, routines: Callable[[], list[Any]], places: Callable[[], list[dict[str, Any]]], active: Callable[[str], bool] = lambda agent: True):
        self.settings = settings
        self.waker = waker
        self.routines = routines
        self.places = places
        self.active = active
        self.file = settings.wake_dir / "phone_plan.json"
        self._version: str | None = None

    def _held(self) -> dict[str, Any]:
        try:
            found = json.loads(self.file.read_text())
        except (OSError, ValueError):
            return {}
        return found if isinstance(found, dict) else {}

    def _after(self, routine: Any) -> datetime:
        now = self.waker.now()
        after = routine.since.astimezone(now.tzinfo)
        kept = self.waker._state().get(routine.id)
        if kept:
            try:
                after = max(after, datetime.fromisoformat(kept).astimezone(now.tzinfo))
            except ValueError:
                pass
        return after

    def _last_ran(self, routine: Any) -> str | None:
        row = next((r for r in self.waker.routine_rows(routine) if r.get("outcome") not in ("skipped", None)), None)
        return str(row.get("at"))[:10] if row else None

    def _day(self, day: date) -> dict[str, Any] | None:
        facts = self.waker.facts
        return facts.day_of(day) if facts is not None else None

    def plan(self, language: str | None = None) -> dict[str, Any]:
        """The plan, its lines in [language] (the phone's, so its runs reach the log in the person's words), or in
        `language` from the settings."""
        return plan_of(
            self.routines(),
            self.settings,
            self.waker.now(),
            self.waker.sources,
            self.places(),
            self._day,
            self._after,
            self._last_ran,
            self.active,
            language or self.settings.language,
        )

    def fetched(self, language: str | None = None) -> dict[str, Any]:
        """The plan, as the phone reads it now: from here on the routines in it are the phone's to run."""
        plan = self.plan(language)
        held = {"version": plan["version"], "handed": [r["id"] for r in plan["routines"]], "at": self.waker.now().isoformat(timespec="seconds")}
        if self._held().get("handed") != held["handed"] or self._held().get("version") != held["version"]:
            write_atomic(self.file, json.dumps(held, indent=1))
        return plan

    def owns(self, routine_id: str) -> bool:
        """Whether the phone holds [routine_id] (it was in the last plan the phone read): then the server runs it on no slot
        and no change the phone heard, so it never runs twice."""
        return routine_id in (self._held().get("handed") or [])

    def take(self, body: Any) -> dict[str, Any]:
        """One run the phone did by itself, written to the wake log once whatever times it is sent."""
        try:
            ran = PhoneRun.model_validate(body)
        except ValidationError as error:
            first = error.errors()[0]
            where = ".".join(str(p) for p in first.get("loc", ()) if not isinstance(p, int))
            message = str(first.get("msg", "not valid")).removeprefix("Value error, ")
            raise PlanError(f"{where}: {message}" if where else message) from error
        if any(r.get("id") == ran.id for r in self.waker.log.rows()):
            return {"taken": False, "why": "seen"}
        routine = next((r for r in self.routines() if r.id == ran.routine), None)
        if routine is None:
            return {"taken": False, "why": "no_routine"}
        p = self.settings.routines.phone_plan
        cut = p.report_line_chars
        trigger = dict(ran.trigger)
        detail = {str(k): str(v)[:cut] for k, v in (trigger.get("detail") or {}).items() if v is not None}
        if not self.settings.router.share_text:
            # A notification's words stay on the phone without the share-text switch, in the log as anywhere else.
            detail.pop("title", None)
            detail.pop("text", None)
        trigger["detail"] = detail
        steps = ran.steps[: p.report_steps_max]
        did = [s.line[:cut] for s in steps if s.status == "done" and s.line]
        failed = [{"line": s.line[:cut], "error": (s.error or s.status)[:cut]} for s in steps if s.status in ("failed", "interrupted")]
        zone = self.waker.now().tzinfo
        at = ran.at if ran.at.tzinfo is not None else ran.at.replace(tzinfo=zone)
        row: dict[str, Any] = {
            "id": ran.id,
            "agent": routine.agent,
            "routine": routine.id,
            "name": routine.name,
            "trigger": trigger,
            "at": at.astimezone(zone).isoformat(timespec="seconds"),
            "conversation": routine.conversation,
            "where": "phone",
            "version": ran.version,
            "outcome": ran.outcome,
            "did": did,
            "failed": failed,
            "summary": f"{failed[0]['line']}: {failed[0]['error']}" if failed else "",
        }
        if ran.reason:
            row["reason"] = ran.reason
        if ran.guards is not None:
            row["guards"] = ran.guards
        if ran.ended is not None:
            ended = ran.ended if ran.ended.tzinfo is not None else ran.ended.replace(tzinfo=zone)
            row["ended"] = ended.astimezone(zone).isoformat(timespec="seconds")
        self.waker.log.write(row)
        if ran.unknown or ran.read:
            # The same one rule as on the server: told once per fact until it reads again.
            self.waker.heard_unknown(routine, list(ran.unknown), list(ran.read))
        if ran.outcome != "skipped":
            self.waker.heard_end(routine)
        slot = trigger.get("slot")
        if trigger.get("kind") == "time" and slot and ran.outcome != "skipped":
            from medra.wake.waker import once_at

            try:
                if once_at(routine, datetime.fromisoformat(str(slot))):
                    self.waker._end(routine)
            except ValueError:
                pass
        return {"taken": True}

    async def run(self, ping: Callable[[], Any], sleep: Callable[[float], Awaitable[None]] = asyncio.sleep) -> None:
        """Tells the phone (a push's "check now", [ping]) whenever its plan changes, so it reads it again."""
        while True:
            try:
                version = self.plan()["version"]
                if self._version is not None and version != self._version:
                    ping()
                self._version = version
            except Exception:
                log.exception("working out the phone's plan failed")
            await sleep(self.settings.routines.phone_plan.check_seconds)


def add_phone_plan_routes(app: Any, plan: PhonePlan, authorize: Callable[..., Any]) -> None:
    """GET /routines/phone-plan and POST /routines/phone-runs (services/README.md, "Routines")."""
    from fastapi import Body, Depends, HTTPException

    @app.get("/routines/phone-plan", dependencies=[Depends(authorize)])
    async def routines_phone_plan(lang: str | None = None) -> dict[str, Any]:
        """The routines that run on the phone by themselves: each with its copy, its next times and the day facts it needs,
        its lines in the phone's language ([lang])."""
        return plan.fetched(lang)

    @app.post("/routines/phone-runs", dependencies=[Depends(authorize)])
    async def routines_phone_runs(body: dict[str, Any] = Body(...)) -> dict[str, Any]:
        """A run the phone did by itself, for the wake log. Sent again, it is taken once."""
        try:
            return plan.take(body)
        except PlanError as error:
            raise HTTPException(400, str(error)) from error
