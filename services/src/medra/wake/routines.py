"""Routines: what wakes an agent with nobody talking to it (docs/DECISIONS.md, "An agent can be woken in several ways").

A routine belongs to one agent and has its own prompt, since it runs without a conversation's context, fixed steps the
server runs with no model (medra/steps.py), or both: a wake is a wake. It wakes on any of its triggers (`when`,
wake/triggers.py): a time, a moment worked out from something else, the calendar, events on the server. The older
`schedule` and `events` still say a time and server events, and triggers_of reads them as triggers. A schedule is a cron expression or one of three simple forms (every day at a
time, weekdays at a time, every few hours between two times); every form becomes a cron expression in `cron_of`, so one
scheduler reads them all. Routines are kept with the agents, one JSON file per agent in `routines/` of the agents' folder.
"""

import json
import re
import secrets
from datetime import date, datetime
from pathlib import Path
from collections.abc import Callable
from typing import Any, Literal

from pydantic import BaseModel, Field, ValidationError, model_validator

from medra.settings import Settings
from medra.steps import Prepare, Step, refusal, validate
from medra.wake.admit import TOO_OFTEN, Problem, admit, notes
from medra.wake.facts import OnlyIf
from medra.wake.reads import READS
from medra.wake.templates import TemplateRef
from medra.wake.triggers import CLOCK, MATCH_KEYS, ROUTED, SCHEDULE_KINDS, EventKind, Schedule, Strict, Trigger, cron_of, triggers_of

__all__ = ["CLOCK", "MATCH_KEYS", "ROUTED", "SCHEDULE_KINDS", "EventKind", "Schedule", "Trigger", "cron_of", "triggers_of"]

ROUTINE_ID = re.compile(r"^[a-z0-9]{1,24}$")
# What a routine that filled an app paused for (`paused_for`) when the app was deleted, and when nobody opened it.
APP_GONE = "app_gone"
UNOPENED = "unopened"


class RoutineError(Exception):
    """Something asked of a routine that cannot be done. The message is safe to show."""

    def __init__(self, message: str, status: int = 400):
        super().__init__(message)
        self.status = status


class EventRule(Strict):
    """An event a routine listens to, narrowed by `match` (say `{"app": "agua"}`), or any of its kind when it is empty.
    `routed` narrows it further to the events the router sent to the routine's agent (only for the kinds in ROUTED)."""

    kind: EventKind
    match: dict[str, str] = Field(default_factory=dict)
    routed: bool = False

    @model_validator(mode="after")
    def _check(self) -> "EventRule":
        allowed = MATCH_KEYS[self.kind]
        wrong = [k for k in self.match if k not in allowed]
        if wrong:
            raise ValueError(f"a {self.kind.value} event is narrowed only by {', '.join(allowed)}")
        if self.routed and self.kind not in ROUTED:
            raise ValueError(f"a {self.kind.value} event is not routed")
        return self


class Origin(Strict):
    """Why Medra proposed a routine by itself: the repeat detector saw the person do the same change near the same trigger
    on [seen] of the last [of] days, nights or visits to [place] (wake/repeats.py)."""

    kind: Literal["repeat"] = "repeat"
    pattern: str
    key: str
    seen: int = Field(ge=1)
    of: int = Field(ge=1)
    period: Literal["nights", "days", "visits"]
    place: str | None = None


class FillOptions(Strict):
    """How a routine fills its app (`Routine.fills`, apps/fills.py). Only for a routine that fills one."""

    # Opening the app wakes it when its newest fill is older than `fill.on_open_after_minutes` and its time is still on.
    on_open: bool = False
    # always, changed (a section in `important` changed, or the first fill of its period) or never. None: `fill.notify_default`.
    notify: Literal["always", "changed", "never"] | None = None
    important: list[str] = Field(default_factory=list, max_length=20)
    # Until when its fill is current, as HH:MM after its time (the morning until 14:00). None: its next time.
    until: str | None = Field(default=None, pattern=r"^([01]\d|2[0-3]):[0-5]\d$")


class Routine(Strict):
    id: str
    agent: str
    name: str = Field(min_length=1, max_length=80)
    # What its model turn is told. A routine has a prompt, steps or both.
    prompt: str | None = None
    # What starts it: any of these triggers (wake/triggers.py). `schedule` and `events` are the older way to say a time
    # and server events; triggers_of reads all three.
    when: list[Trigger] = Field(default_factory=list)
    schedule: Schedule | None = None
    events: list[EventRule] = Field(default_factory=list)
    # "Solo si": checks on facts (wake/facts.py), read before anything runs, the model turn included.
    only_if: OnlyIf | None = None
    paused: bool = False
    # Fixed steps the server runs with no model, and the steps run once when one of them fails that way (medra/steps.py).
    steps: list[Step] = Field(default_factory=list)
    fallback: list[Step] = Field(default_factory=list)
    # The model turn beside the steps that keeps a text one of them delivers.
    prepare: Prepare | None = None
    # "Al terminar": when a trigger that lasts ends, the phone's settings its steps changed go back as they were
    # (wake/phone_steps.py, restore_plan). Only for a routine with such a trigger.
    restore: bool = False
    # `ignore`: quiet hours do not hold it (an alarm). Only for a routine with steps.
    quiet: Literal["respect", "ignore"] = "respect"
    # A catch-up window shorter than `steps.catch_up_hours`, for a routine with steps.
    catch_up_minutes: int | None = Field(default=None, ge=0, le=1440)
    # An agent proposed it (routine_propose): it stays paused until the person activates it. An agent never turns one on.
    proposed: bool = False
    # When a run of its steps shows in "Mientras no estabas": only when it fails, or always. None: `steps.away`.
    away: Literal["failures", "always"] | None = None
    # Its own conversation, where every wake is one turn: the routine sees what it did before.
    conversation: str
    created: datetime
    # When the schedule was last set: slots before it never count as missed.
    since: datetime
    # The last day it runs ("Hasta el"): after it the routine ends by itself.
    until: date | None = None
    # When it ended by itself: its `once` slot ran or its `until` passed. The card says "Terminada"; it is also paused.
    finished: datetime | None = None
    # What it paused itself for: the needs that stayed missing longer than `routines.missing_hold_hours` (wake/admit.py).
    paused_for: list[str] = Field(default_factory=list)
    # What the turn of a routine whose agent thinks about the person keeps between runs (wake/turn.py). The person reads,
    # edits or clears it on the card; any other routine keeps none.
    notes: str = ""
    # The template it was made from (wake/templates.py): its id, its version and the values given. The routine is its own
    # copy; a newer version is offered on the card, never applied by itself.
    template: TemplateRef | None = None
    # Why Medra proposed it by itself, when it did (wake/repeats.py).
    origin: Origin | None = None
    # The app it writes into, by id (apps/fills.py): its turn writes one fill through app_data. The apps a routine fills
    # are read from the routines, so the link has one source.
    fills: str | None = None
    # Named sources its turn reads first (wake/reads.py), sent to it as data.
    reads: list[str] = Field(default_factory=list)
    fill: FillOptions = Field(default_factory=FillOptions)


class RoutineChange(Strict):
    """What the API takes to make or change a routine. A field left out stays as it is."""

    name: str | None = None
    prompt: str | None = None
    when: list[Trigger] | None = None
    schedule: Schedule | None = None
    events: list[EventRule] | None = None
    only_if: OnlyIf | None = None
    paused: bool | None = None
    steps: list[Step] | None = None
    fallback: list[Step] | None = None
    prepare: Prepare | None = None
    restore: bool | None = None
    quiet: Literal["respect", "ignore"] | None = None
    catch_up_minutes: int | None = None
    # Only the person activates a proposed routine, with `proposed: false` (and `paused: false`); nothing proposes here.
    proposed: Literal[False] | None = None
    away: Literal["failures", "always"] | None = None
    until: date | None = None
    notes: str | None = None
    fills: str | None = None
    reads: list[str] | None = None
    fill: FillOptions | None = None


def change_of(body: Any) -> RoutineChange:
    """What the API was sent, read as a change; a mistake is a RoutineError that names the field."""
    try:
        return RoutineChange.model_validate(body)
    except ValidationError as error:
        raise RoutineError(_first(error)) from error


class Event(BaseModel):
    """Something that happened on the server. [by] is the routine whose run caused it, if any: such an event wakes no
    routine, so a routine that writes a note cannot wake itself, or another one that wakes it back, without end.
    [routed] lists the agents the router sent it to, or None when it was not routed."""

    kind: EventKind
    detail: dict[str, str] = Field(default_factory=dict)
    by: str | None = None
    routed: list[str] | None = None


def listens(routine: Routine, event: Event) -> bool:
    """Whether [routine] wakes for [event]: one of its rules is of the event's kind, everything the rule names matches and,
    for a `routed` rule, the router sent the event to the routine's agent."""
    if event.by is not None:
        return False
    for rule in triggers_of(routine):
        if rule.kind != "event":
            continue
        if rule.routed and routine.agent not in (event.routed or []):
            continue
        if rule.event is event.kind and all(event.detail.get(k, "").casefold() == v.casefold() for k, v in rule.match.items()):
            return True
    return False


# The wake trigger that is the person asking from the phone (a tap on the routine, "Probar ahora"). An app's button is not:
# its part is code the person did not write, so it runs only what the person turned on.
BY_THE_PERSON = "manual"


def held(routine: Routine, trigger: str) -> str | None:
    """Why [routine] does not run for a wake whose trigger kind is [trigger], or None when it runs. A routine an agent
    proposed, or one the person paused, runs only when the person asks; an app, a slot or an event never runs it. Every way
    of waking a routine goes through here (Waker.wake), and so does what an app may name of the person's routines (offered)."""
    if trigger == BY_THE_PERSON:
        return None
    if routine.proposed:
        return "proposed"
    if routine.paused:
        return "paused"
    return None


def offered(routines: list[Routine]) -> list[Routine]:
    """The routines an app may name: the ones that run when something other than the person wakes them."""
    return [r for r in routines if held(r, "app") is None]


def route(event: Event, routines: list[Routine]) -> list[Routine]:
    """The routines an event wakes. Every event kind goes through here, and a paused routine wakes for none."""
    return [r for r in routines if not r.paused and listens(r, event)]


class RoutineBook:
    """The routines of every agent, one file per agent in the agents' folder."""

    def __init__(self, settings: Settings, now=None):
        self.settings = settings
        self._now = now or (lambda: datetime.now().astimezone())
        # The registry and what each agent may call, for the steps of a routine being saved (the server sets them). Unset,
        # only what steps must be whatever the tools is checked.
        self.tools: Callable[[], dict[str, Any]] | None = None
        self.permission: Callable[[str, Any, dict[str, Any]], Any] | None = None
        # Whether the person has each thing a trigger needs on now (wake/admit.py, `access`). Unset, nothing is asked.
        self.access: Callable[[str], bool] | None = None
        # Why a routine cannot fill the app it names (no such app, not a filled one, too many filled apps), or None.
        # The server sets it from the app book; unset, any app id is taken.
        self.fillable: Callable[[Routine, list["Routine"]], str | None] | None = None
        # Turns what a routine says it fills into an app's id: `home:day` (the home's Tu día) and `new:<name>` (a new
        # filled app), from a template's slot (wake/templates.py, filled_app). The server sets it; unset, it stays as said.
        self.resolve_fills: Callable[[str], str] | None = None

    def _file(self, agent: str) -> Path:
        # In a folder of their own, so the agents' folder still holds only manifests.
        return self.settings.agents_dir / "routines" / f"{Path(agent).name}.json"

    def of(self, agent: str) -> list[Routine]:
        file = self._file(agent)
        if not file.exists():
            return []
        try:
            return [Routine.model_validate(r) for r in json.loads(file.read_text())]
        except (OSError, json.JSONDecodeError, ValidationError):
            return []

    def every(self) -> list[Routine]:
        folder = self.settings.agents_dir / "routines"
        found: list[Routine] = []
        for file in sorted(folder.glob("*.json")) if folder.exists() else []:
            found += self.of(file.stem)
        return found

    def get(self, agent: str, routine_id: str) -> Routine:
        found = next((r for r in self.of(agent) if r.id == routine_id), None)
        if found is None:
            raise RoutineError("there is no such routine", 404)
        return found

    def _save(self, agent: str, routines: list[Routine]) -> None:
        file = self._file(agent)
        file.parent.mkdir(parents=True, exist_ok=True)
        temporary = file.with_suffix(".tmp")
        temporary.write_text(json.dumps([json.loads(r.model_dump_json()) for r in routines], indent=2, ensure_ascii=False) + "\n")
        temporary.replace(file)

    def _checked(self, routine: Routine) -> Routine:
        if not triggers_of(routine):
            raise RoutineError("a routine needs something that starts it: when, a schedule or an event")
        if len(routine.when) > self.settings.routines.max_triggers:
            raise RoutineError("the routine starts on too many things")
        if any((t.for_min or 0) > self.settings.routines.home.for_max_minutes for t in routine.when):
            raise RoutineError(f"a change at home holds at most {self.settings.routines.home.for_max_minutes} minutes before it starts a routine")
        if not routine.prompt and not routine.steps:
            raise RoutineError("a routine needs a prompt, steps or both")
        if len(routine.prompt or "") > self.settings.routine_prompt_max_chars or len((routine.prepare.prompt if routine.prepare else None) or "") > self.settings.routine_prompt_max_chars:
            raise RoutineError("the prompt is too long")
        if not routine.steps and (routine.fallback or routine.prepare or routine.quiet == "ignore" or routine.catch_up_minutes is not None or routine.away is not None):
            raise RoutineError("fallback, prepare, quiet, catch_up_minutes and away are for a routine with steps")
        if routine.proposed and not routine.paused:
            raise RoutineError("an agent proposed this routine: the person activates it, with proposed false")
        if routine.prepare and not (routine.prepare.prompt or routine.prompt):
            raise RoutineError("prepare needs a prompt, its own or the routine's")
        if len(routine.notes) > self.settings.routines.turn.notes_max_chars:
            raise RoutineError(f"the notes are longer than {self.settings.routines.turn.notes_max_chars} characters")
        if routine.fills and not routine.prompt:
            raise RoutineError("a routine that fills an app writes it in its model turn: it needs a prompt")
        if not routine.fills and routine.fill != FillOptions():
            raise RoutineError("fill is for a routine that fills an app (fills)")
        unknown = [name for name in routine.reads if name not in READS]
        if unknown:
            raise RoutineError(f"reads is any of {', '.join(READS)}; {', '.join(unknown)} is not one")
        if routine.fills and self.fillable is not None:
            why = self.fillable(routine, [r for r in self.every() if r.id != routine.id])
            if why:
                raise RoutineError(why, 409)
        if routine.restore and not any(t.held for t in triggers_of(routine)):
            raise RoutineError("restore puts settings back when a trigger that lasts ends: the routine needs one (while)")
        try:
            validate(routine, self.settings)
        except ValueError as error:
            raise RoutineError(str(error)) from error
        if (routine.steps or routine.fallback) and self.tools is not None and self.permission is not None:
            # Every step through the agent's permissions now: nobody is there to say yes when it runs.
            why = refusal(routine, self.settings, self.tools(), self.permission)
            if why:
                raise RoutineError(why)
        if len(routine.events) > self.settings.routine_max_events:
            raise RoutineError("the routine listens to too many events")
        if not routine.paused and self.access is None:
            # Unset, only the minimum interval of a routine with a prompt is asked: it needs nothing turned on.
            problems = [p for p in admit(routine, lambda need: True, self.settings.routines.turn.min_interval_minutes) if p.code == TOO_OFTEN]
            if problems:
                raise RoutineError("it cannot be activated yet: " + problems[0].shown(self.settings, self.settings.language)["text"], 409)
        if not routine.paused and self.access is not None:
            # What it needs is asked now (wake/admit.py): a routine that cannot run yet is kept only as a draft.
            problems = admit(routine, self.access, self.settings.routines.turn.min_interval_minutes)
            if problems:
                said = [p.shown(self.settings, self.settings.language)["text"] for p in problems]
                raise RoutineError("it cannot be activated yet: " + "; ".join(dict.fromkeys(said)), 409)
        return routine

    def _fills_of(self, said: str | None) -> str | None:
        """The app a new routine fills, as an id: `home:day` and `new:<name>` are made into one first (resolve_fills)."""
        said = (said or "").strip()
        if not said:
            return None
        if self.resolve_fills is not None and (said == "home:day" or said.startswith("new:")):
            try:
                return self.resolve_fills(said)
            except Exception as error:
                raise RoutineError(f"the app to fill could not be made: {error}") from error
        return said

    def check(self, routine: Routine) -> Routine:
        """[routine] checked as saving it would check it, without saving it (a change proposed before it is made)."""
        return self._checked(routine)

    def problems(self, routine: Routine) -> list[Problem]:
        """What keeps [routine] from being activated now (wake/admit.py), for the card."""
        return admit(routine, self.access or (lambda need: True), self.settings.routines.turn.min_interval_minutes)

    def notes(self, routine: Routine) -> list[Problem]:
        """What the card says of [routine] without keeping it from being activated (wake/admit.py, `notes`)."""
        return notes(routine, self.access or (lambda need: True))

    def create(self, agent: str, change: RoutineChange, proposed: bool = False, template: TemplateRef | None = None, origin: Origin | None = None) -> Routine:
        """A new routine. [proposed]: an agent proposes it (routine_propose), so it is kept paused until the person
        activates it. [template]: the template it was filled from; [origin]: why Medra proposed it by itself."""
        routines = self.of(agent)
        if self.settings.routines_max_per_agent and len(routines) >= self.settings.routines_max_per_agent:
            raise RoutineError("this agent already has as many routines as are allowed", 409)
        now = self._now()
        routine_id = secrets.token_hex(4)
        try:
            routine = Routine(
                id=routine_id,
                agent=agent,
                name=(change.name or "").strip(),
                prompt=(change.prompt or "").strip() or None,
                when=change.when or [],
                schedule=change.schedule,
                events=change.events or [],
                only_if=change.only_if,
                paused=bool(change.paused) or proposed,
                proposed=proposed,
                away=change.away,
                steps=change.steps or [],
                fallback=change.fallback or [],
                prepare=change.prepare,
                restore=bool(change.restore),
                quiet=change.quiet or "respect",
                catch_up_minutes=change.catch_up_minutes,
                until=change.until,
                notes=(change.notes or "").strip(),
                template=template,
                origin=origin,
                fills=self._fills_of(change.fills),
                reads=list(dict.fromkeys(change.reads or [])),
                fill=change.fill or FillOptions(),
                conversation=f"w_{Path(agent).name[:40]}_{routine_id}",
                created=now,
                since=now,
            )
        except ValidationError as error:
            raise RoutineError(_first(error)) from error
        self._save(agent, [*routines, self._checked(routine)])
        return routine

    def update(self, agent: str, routine_id: str, change: RoutineChange) -> Routine:
        routines = self.of(agent)
        old = self.get(agent, routine_id)
        given = change.model_dump(exclude_unset=True)
        values: dict[str, Any] = json.loads(old.model_dump_json())
        for key, value in given.items():
            values[key] = value.strip() if isinstance(value, str) else value
        if "prompt" in given:
            values["prompt"] = values["prompt"] or None
        if "fills" in given:
            values["fills"] = values["fills"] or None
        for key, empty in (("steps", []), ("fallback", []), ("quiet", "respect"), ("when", []), ("events", []), ("restore", False), ("reads", []), ("fill", {})):
            if key in given and given[key] is None:
                values[key] = empty
        if ("schedule" in given and given["schedule"] != (old.schedule.model_dump() if old.schedule else None)) or (
            "when" in given and [Trigger.model_validate(x) for x in given["when"] or []] != old.when
        ):
            # A new start is a new beginning: slots before it never count as missed.
            values["since"] = self._now().isoformat()
        if "notes" in given:
            values["notes"] = values["notes"] or ""
        if old.paused and given.get("paused") is False:
            # Coming back from a pause is a new start: what was missed while paused is not made up for. One that had ended
            # or paused itself starts again as the person's own.
            values["since"] = self._now().isoformat()
            values["finished"] = None
            values["paused_for"] = []
        try:
            routine = self._checked(Routine.model_validate(values))
        except ValidationError as error:
            raise RoutineError(_first(error)) from error
        self._save(agent, [routine if r.id == routine_id else r for r in routines])
        return routine

    def keep_notes(self, agent: str, routine_id: str, notes: str) -> Routine:
        """Its turn rewrote [routine_id]'s notes: kept as they are, cut at `routines.turn.notes_max_chars`, and nothing
        else checked or changed."""
        cut = notes.strip()[: self.settings.routines.turn.notes_max_chars]
        return self._set(agent, routine_id, notes=cut)

    def retemplate(self, agent: str, routine_id: str, ref: TemplateRef) -> Routine:
        """[routine_id] was filled again from a newer version of its template: it keeps that version now."""
        return self._set(agent, routine_id, template=ref)

    def end(self, agent: str, routine_id: str, why: list[str] | None = None) -> Routine:
        """[routine_id] stops by itself: paused, and either ended ("Terminada": its `once` slot ran or its `until`
        passed) or, with [why], paused for what stayed missing (`paused_for`)."""
        if why:
            return self._set(agent, routine_id, paused=True, paused_for=list(why))
        return self._set(agent, routine_id, paused=True, finished=self._now())

    def _set(self, agent: str, routine_id: str, **fields: Any) -> Routine:
        routines = self.of(agent)
        changed = self.get(agent, routine_id).model_copy(update=fields)
        self._save(agent, [changed if r.id == routine_id else r for r in routines])
        return changed

    def filling(self, app_id: str) -> list[Routine]:
        """The routines that fill [app_id]: the one source of the link between a routine and its app."""
        return [r for r in self.every() if r.fills == app_id]

    def app_gone(self, app_id: str) -> list[Routine]:
        """[app_id] was deleted: every routine that filled it pauses, saying why on its card (`paused_for`), and keeps
        the link, so making the app again or pointing it at another one is a change the person makes."""
        return [self._set(r.agent, r.id, paused=True, paused_for=[APP_GONE]) for r in self.filling(app_id) if not r.paused]

    def delete(self, agent: str, routine_id: str) -> None:
        self.get(agent, routine_id)
        self._save(agent, [r for r in self.of(agent) if r.id != routine_id])

    def forget(self, agent: str) -> None:
        """The agent was let go: its routines go with it."""
        self._file(agent).unlink(missing_ok=True)


def _first(error: ValidationError) -> str:
    first = error.errors()[0]
    where = ".".join(str(p) for p in first.get("loc", ()) if not isinstance(p, int))
    message = str(first.get("msg", "not valid")).removeprefix("Value error, ")
    return f"{where}: {message}" if where else message
