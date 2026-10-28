"""routine_propose: an agent writes a routine of fixed steps as data and proposes it (docs/PLATFORM.md, "Who does what").

It never turns one on. The routine is kept paused and marked `proposed`; the person sees its plan card with "Activar" and
"Ahora no", and only their "Activar" (`proposed: false`, `paused: false` through the routine's update) starts it. Its
steps go through the agent's permissions when it is saved, as any routine's do, so a step that would ask is refused now.

Every proposal goes through `propose`, whoever makes it: an agent from the person's words, or Medra when it notices a
repeat (wake/repeats.py). From words, the agent first looks at the templates (`routine_ideas`) and, when one fits, names
it with its slots' values (`template`, `values`); only when none fits does it write the plan from the tables. Either way
the draft is checked by admit on the card and stays off until the person activates it.
"""

import json
from typing import Any

from medra.harness.manifest import Effect
from medra.tools.registry import CALLING, Failed, Said, ToolEntry, define
from medra.wake.reads import READS
from medra.wake.routines import Origin, Routine, RoutineBook, RoutineError, change_of
from medra.wake.templates import TemplateError, TemplateRef, Templates, fill, ideas

# What a proposal may carry: the routine's own fields, never `paused` or `proposed`.
FIELDS = ("name", "prompt", "when", "only_if", "schedule", "events", "steps", "fallback", "prepare", "quiet", "catch_up_minutes", "away", "restore", "fills", "reads", "fill")


class ProposeError(Exception):
    """A proposal that was not made. The message is safe to show."""


def propose(routines: RoutineBook, agent: str, body: dict[str, Any], template: TemplateRef | None = None, origin: Origin | None = None) -> Routine:
    """The one way a routine is proposed: kept paused and `proposed`, then read back, so what the person will see is a
    routine kept off until they activate it. Raises ProposeError."""
    if not body.get("steps") and not body.get("fills"):
        raise ProposeError("A proposed routine has steps, or fills an app; a routine with only a prompt is made by the person.")
    try:
        made = routines.create(agent, change_of(body), proposed=True, template=template, origin=origin)
    except RoutineError as error:
        raise ProposeError(f"Not proposed: {error}") from error
    kept = routines.get(agent, made.id)
    if not (kept.proposed and kept.paused):
        raise ProposeError("The routine was not kept as a proposal.")
    return kept


async def known_of(templates: Templates | None) -> dict[str, Any] | None:
    """What the server knows of each slot type now, for checking a value; None when it cannot say."""
    if templates is None or templates.known is None:
        return None
    try:
        found = templates.known()
        return await found if hasattr(found, "__await__") else found
    except Exception:
        return None


def propose_tools(routines: RoutineBook, templates: Templates | None = None) -> list[ToolEntry]:
    async def run(args: dict[str, Any]) -> str:
        calling = CALLING.get()
        agent = getattr(calling.agent, "id", None) if calling is not None else None
        if not agent:
            return Failed("routine_propose works only in an agent's turn.")
        ref = None
        if args.get("template"):
            if templates is None:
                return Failed("There are no templates here; write the plan from the tables.")
            try:
                template = templates.get(str(args["template"]))
                values = args.get("values") if isinstance(args.get("values"), dict) else {}
                body, ref = fill(template, values, routines.settings, getattr(calling, "language", None), await known_of(templates), templates.context())
            except TemplateError as error:
                return Failed(f"Not proposed: {error}")
            if args.get("name"):
                body["name"] = str(args["name"])
        else:
            body = {k: args[k] for k in FIELDS if k in args}
        try:
            kept = propose(routines, agent, body, ref)
        except ProposeError as error:
            return Failed(str(error))
        return json.dumps({"proposed": kept.id, "name": kept.name, "steps": len(kept.steps), "template": ref.id if ref else None, "on": False, "said": "The person sees its plan card with Activar and Ahora no. It runs only when they activate it."})

    async def list_ideas(args: dict[str, Any]) -> str:
        if templates is None:
            return json.dumps({"ideas": []})
        calling = CALLING.get()
        has = routines.access or (lambda need: True)
        rows = ideas(templates, has, routines.settings, getattr(calling, "language", None) if calling is not None else None)
        keep = ("id", "name", "about", "slots", "state", "missing")
        return json.dumps({"ideas": [{k: r[k] for k in keep if k in r} for r in rows if "slots" in r]}, ensure_ascii=False)

    return [
        define(
            "routine_ideas",
            {"en": "Looking at routine templates", "es": "Mirando plantillas de rutinas"},
            "The templates a routine can be made from, each with its slots (name, type, label, default) and whether its "
            "needs are met now. Look here before proposing a routine: when one fits, propose it with routine_propose's "
            "`template` and `values`.",
            {},
            Effect.READ,
            list_ideas,
            [],
            describe=lambda args, language=None: Said("routine_ideas", {}, []),
        ),
        define(
            "routine_propose",
            {"en": "Proposing a routine", "es": "Proponiendo una rutina"},
            "Propose a routine the server runs with no model. When one of routine_ideas fits, pass only `template` (its id) "
            "and `values` (each slot's value: a device by its entity id, a place by its name, an app by its package, a time "
            "as HH:MM; a slot left out takes its default), and optionally `name`. Only when none fits, write the plan: "
            "`name`, what starts it in `when` (a list, any "
            "of them starts it: {kind: time, schedule: {kind: day|weekdays, at: HH:MM}}, {kind: moment, source: "
            "alarm_clock|sunrise|sunset|calendar, offset_min, match: {calendar, title}}, {kind: calendar, match: {calendar, "
            "title}, edge: start|end} or {kind: calendar, match, while: true}), or the older `schedule` or `events`; "
            "`only_if` when it should run only if some facts hold ({all: [...]} or {any: [...]}, each {fact, field, op, "
            "value, args}); `steps` (each {kind: call|check|wait|read|phone, ...}), and optionally `fallback`, `prepare` and "
            "`prompt`. A routine that writes an app at its time (Tu día in the evening) has no steps: give `prompt`, what starts "
            "it, `fills` (the app's id, from app_routines), and optionally `reads` and `fill`. It is kept off: the person "
            "activates it or not. Never say it is on.",
            {
                "template": {"type": "string"},
                "values": {"type": "object"},
                "name": {"type": "string", "maxLength": 80},
                "prompt": {"type": "string"},
                "when": {"type": "array", "items": {"type": "object"}},
                "only_if": {"type": "object"},
                "schedule": {"type": "object"},
                "events": {"type": "array", "items": {"type": "object"}},
                "steps": {"type": "array", "items": {"type": "object"}},
                "fallback": {"type": "array", "items": {"type": "object"}},
                "prepare": {"type": "object"},
                "restore": {"type": "boolean"},
                "quiet": {"type": "string", "enum": ["respect", "ignore"]},
                "catch_up_minutes": {"type": "integer", "minimum": 0, "maximum": 1440},
                "away": {"type": "string", "enum": ["failures", "always"]},
                "fills": {"type": "string", "description": "The id of the app it writes at its time."},
                "reads": {"type": "array", "items": {"type": "string", "enum": list(READS)}},
                "fill": {"type": "object", "description": "notify (always, changed, never), important, on_open, until (HH:MM)."},
            },
            Effect.WRITE,
            run,
            [],
            describe=lambda args, language=None: Said("routine_propose", {"name": str(args.get("name") or args.get("template") or "")}, [str(args.get("name") or args.get("template") or "")]),
        ),
    ]
