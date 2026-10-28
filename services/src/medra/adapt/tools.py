"""The tools an agent changes Medra's own pieces with: `agent_make` (a new agent), `instructions_edit` (an agent's
instructions) and `skill_write` (a new skill, or one that exists). Each goes through `run_change`, which asks the one rule
(rule.decide_change) whether to apply, propose or refuse, from the person's setting for that kind, who calls and the
call's grant, and answers with the change as it was kept, which the conversation shows as a card."""

import json
from typing import Any

from medra.adapt.book import ChangeBook, ChangeError
from medra.adapt.rule import Kind, Outcome, decide_change
from medra.harness.manifest import Effect, Permission, decide
from medra.harness.runs import CURRENT
from medra.tools.registry import CALLING, Failed, Told, ToolEntry, define, says
from medra.wake.reads import READS
from medra.wake.waker import current_routine

WHY = {"type": "string", "maxLength": 400, "description": "Why, in one sentence in the person's language, from what you saw them need. They read it before deciding."}


def change_tools(book: ChangeBook) -> list[ToolEntry]:
    words = book.settings.prompts
    entries: dict[str, ToolEntry] = {}

    def run_change(name: str, kind_of: Any) -> Any:
        async def run(args: dict[str, Any]) -> str:
            calling = CALLING.get()
            agent = calling.agent if calling else None
            by = str(getattr(agent, "id", "") or "")
            kind: Kind = kind_of(args)
            permission = decide(agent, entries[name].tool) if agent is not None else Permission.DENY
            try:
                prepared = book.prepare(kind, args, by)
            except ChangeError as error:
                return f"Nothing changed: {error}."
            except ValueError as error:
                return f"Nothing changed: {error}."
            caller = book.caller_kind(agent, kind, prepared["subject"], prepared["content"].get("agents") if kind is Kind.NEW_SKILL else None)
            verdict = decide_change(kind, book.who(kind), caller, permission)
            what = book.shown({**prepared, "id": "", "state": "proposed"}, None)["title"]
            if verdict.outcome is Outcome.REFUSE:
                return words.adapting_done[verdict.reason].format(what=what, kind=what)
            scope = CURRENT.get()
            where = {"conversation": scope.conversation if scope else None, "run": scope.run if scope else None, "routine": current_routine.get()}
            try:
                change = book.make(prepared, where) if verdict.outcome is Outcome.APPLY else book.propose(prepared, where)
            except ChangeError as error:
                return f"Nothing changed: {error}."
            told = words.adapting_done["applied" if change["state"] == "applied" else "proposed"].format(what=what)
            if prepared.get("left_out"):
                told += " Tools it cannot have were left out: " + ", ".join(prepared["left_out"]) + "."
            shown = book.shown(change, None)
            return Told(told, facts={"change": {k: shown[k] for k in ("id", "kind", "subject", "name", "why", "diff", "state")}})

        return run

    entries["agent_make"] = define(
        "agent_make",
        {"en": "Shaping a new agent", "es": "Dando forma a un agente"},
        "Add a new agent to the person's agents, for a job they keep coming back to. Give it a name, a few words of what it "
        "does (role) and its instructions, written as you would brief a colleague. Whether it is added now or proposed first "
        "is the person's setting.",
        {
            "name": {"type": "string", "maxLength": 40},
            "role": {"type": "string", "maxLength": 60, "description": "What it does, in a few words in the person's language."},
            "instructions": {"type": "string", "maxLength": 6000},
            "icon": {"type": "string", "maxLength": 40, "description": "A Lucide icon name for what it does, such as briefcase."},
            "tools": {"type": "array", "items": {"type": "string"}, "maxItems": 12, "description": "Tools it needs, from yours."},
            "why": WHY,
            "language": {"type": "string", "maxLength": 10, "description": "The person's language code, such as es."},
        },
        Effect.WRITE,
        run_change("agent_make", lambda _: Kind.NEW_AGENT),
        ["name", "role", "instructions", "why"],
        describe=says("agent_make", {"name": "name"}, ["role"]),
    )
    entries["instructions_edit"] = define(
        "instructions_edit",
        {"en": "Rewriting instructions", "es": "Reescribiendo instrucciones"},
        "Change an agent's instructions, your own by default: give the whole new text. Whether it changes now or is proposed "
        "first is the person's setting.",
        {"agent": {"type": "string", "maxLength": 64, "description": "The agent's id; empty for yourself."}, "instructions": {"type": "string", "maxLength": 6000}, "why": WHY},
        Effect.WRITE,
        run_change("instructions_edit", lambda _: Kind.AGENT_INSTRUCTIONS),
        ["instructions", "why"],
        describe=lambda args, language=None: says("instructions_edit", {"agent": "agent"})({**args, "agent": args.get("agent") or "—"}, language),
    )
    entries["skill_write"] = define(
        "skill_write",
        {"en": "Writing a guide", "es": "Escribiendo una guía"},
        "Write a skill: a guide for a kind of task that you or another agent load with skill_read when it comes up. A new name "
        "makes a new skill; an existing one replaces its guide. Whether it is written now or proposed first is the person's setting.",
        {
            "name": {"type": "string", "maxLength": 64, "description": "lowercase-with-dashes"},
            "description": {"type": "string", "maxLength": 200, "description": "One line: when to load it."},
            "body": {"type": "string", "maxLength": 20000, "description": "The guide, in Markdown."},
            "agents": {"type": "array", "items": {"type": "string"}, "maxItems": 8, "description": "For a new skill, the agents that get it; empty for yourself."},
            "why": WHY,
        },
        Effect.WRITE,
        run_change("skill_write", lambda args: book.kind_of_skill(str(args.get("name") or ""))),
        ["name", "description", "body", "why"],
        describe=says("skill_write", {"name": "name"}),
    )

    async def filled_by(args: dict[str, Any]) -> str:
        """The routines that fill an app, found by the app's name or id: the one helper for changing what it contains."""
        if book.apps is None or book.routines is None:
            return Failed("There are no apps filled by routines on this server.")
        try:
            app = book.apps.match(str(args.get("app") or "")[:80])
        except Exception as error:
            return Failed(f"{error}.")
        rows = [
            {"routine": f"{r.agent}/{r.id}", "name": r.name, "prompt": r.prompt, "reads": r.reads, "fill": json.loads(r.fill.model_dump_json()), "paused": r.paused}
            for r in book.routines.filling(app.id)
        ]
        kinds = book.apps.template(app.template).sections if book.apps.is_filled(app) else {}
        return json.dumps({"app": app.id, "name": app.name, "filled": bool(kinds), "kinds": kinds, "routines": rows, "sources": {k: v.about for k, v in READS.items()}}, ensure_ascii=False)

    entries["app_routines"] = define(
        "app_routines",
        {"en": "Looking at what fills an app", "es": "Mirando qué llena una app"},
        "The routines that fill one of the person's apps (such as Tu día): each with its id, prompt, the sources it reads and "
        "how it fills (when it notifies, until when its content holds). Read it before changing what such an app contains.",
        {"app": {"type": "string", "maxLength": 80, "description": "The app's name or id."}},
        Effect.READ,
        filled_by,
        ["app"],
        describe=says("app_routines", {"app": "app"}),
    )
    entries["routine_edit"] = define(
        "routine_edit",
        {"en": "Changing a routine", "es": "Cambiando una rutina"},
        "Change what a routine does when it runs, by its id from app_routines (agent/id): its whole new `prompt`, the "
        "`reads` it reads first (the sources app_routines lists), and `fill` (notify: always, changed or never; important: "
        "the section keys whose change notifies; on_open; until: HH:MM). To put something in an app a routine fills or take "
        "it out (\"ponme también el calendario\", \"quita el tiempo\"), change the prompt and the reads of the routine that "
        "writes it; the app draws any section of its kinds with no build. Whether it changes now or is proposed first is "
        "the person's setting.",
        {
            "routine": {"type": "string", "maxLength": 80, "description": "agent/id, from app_routines."},
            "prompt": {"type": "string"},
            "reads": {"type": "array", "items": {"type": "string", "enum": list(READS)}},
            "fill": {"type": "object"},
            "why": WHY,
        },
        Effect.WRITE,
        run_change("routine_edit", lambda _: Kind.ROUTINE_EDIT),
        ["routine", "why"],
        describe=says("routine_edit", {"name": "routine"}),
    )
    return list(entries.values())
