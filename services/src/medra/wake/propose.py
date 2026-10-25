"""routine_propose: an agent writes a routine of fixed steps as data and proposes it (docs/PLATFORM.md, "Who does what").

It never turns one on. The routine is kept paused and marked `proposed`; the person sees its plan card with "Activar" and
"Ahora no", and only their "Activar" (`proposed: false`, `paused: false` through the routine's update) starts it. Its
steps go through the agent's permissions when it is saved, as any routine's do, so a step that would ask is refused now.
"""

import json
from typing import Any

from medra.harness.manifest import Effect
from medra.tools.registry import CALLING, Failed, Said, ToolEntry, define
from medra.wake.routines import RoutineBook, RoutineError, change_of

# What a proposal may carry: the routine's own fields, never `paused` or `proposed`.
FIELDS = ("name", "prompt", "when", "only_if", "schedule", "events", "steps", "fallback", "prepare", "quiet", "catch_up_minutes", "away")


def propose_tools(routines: RoutineBook) -> list[ToolEntry]:
    async def run(args: dict[str, Any]) -> str:
        calling = CALLING.get()
        agent = getattr(calling.agent, "id", None) if calling is not None else None
        if not agent:
            return Failed("routine_propose works only in an agent's turn.")
        body = {k: args[k] for k in FIELDS if k in args}
        if not body.get("steps"):
            return Failed("A proposed routine has steps; a routine with only a prompt is made by the person.")
        try:
            made = routines.create(agent, change_of(body), proposed=True)
        except RoutineError as error:
            return Failed(f"Not proposed: {error}")
        # Read back: what the person will see is a routine kept off until they activate it.
        kept = routines.get(agent, made.id)
        if not (kept.proposed and kept.paused):
            return Failed("The routine was not kept as a proposal.")
        return json.dumps({"proposed": kept.id, "name": kept.name, "steps": len(kept.steps), "on": False, "said": "The person sees its plan card with Activar and Ahora no. It runs only when they activate it."})

    return [
        define(
            "routine_propose",
            {"en": "Proposing a routine", "es": "Proponiendo una rutina"},
            "Propose a routine of fixed steps the server runs with no model: `name`, what starts it in `when` (a list, any "
            "of them starts it: {kind: time, schedule: {kind: day|weekdays, at: HH:MM}}, {kind: moment, source: "
            "alarm_clock|sunrise|sunset|calendar, offset_min, match: {calendar, title}}, {kind: calendar, match: {calendar, "
            "title}, edge: start|end} or {kind: calendar, match, while: true}), or the older `schedule` or `events`; "
            "`only_if` when it should run only if some facts hold ({all: [...]} or {any: [...]}, each {fact, field, op, "
            "value, args}); `steps` (each {kind: call|check|wait|read, ...}), and optionally `fallback`, `prepare` and "
            "`prompt`. It is kept off: the person activates it or not. Never say it is on.",
            {
                "name": {"type": "string", "maxLength": 80},
                "prompt": {"type": "string"},
                "when": {"type": "array", "items": {"type": "object"}},
                "only_if": {"type": "object"},
                "schedule": {"type": "object"},
                "events": {"type": "array", "items": {"type": "object"}},
                "steps": {"type": "array", "items": {"type": "object"}},
                "fallback": {"type": "array", "items": {"type": "object"}},
                "prepare": {"type": "object"},
                "quiet": {"type": "string", "enum": ["respect", "ignore"]},
                "catch_up_minutes": {"type": "integer", "minimum": 0, "maximum": 1440},
                "away": {"type": "string", "enum": ["failures", "always"]},
            },
            Effect.WRITE,
            run,
            ["name", "steps"],
            describe=lambda args, language=None: Said("routine_propose", {"name": str(args.get("name", ""))}, [str(args.get("name", ""))]),
        )
    ]
