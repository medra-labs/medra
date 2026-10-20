"""The app planner: the role that works out what the person wants before the builder builds it.

It reads what Medra already knows (the person's notes, their apps, what was said earlier in the conversation), asks only
what is the person's to decide (ask_person, within app_plan_max_questions), and writes a short plan with plan_write. It
changes nothing. Whether the plan is shown to the person before building is decided here in code, not by the model:

- app_plan "always": shown every time.
- app_plan "when_missing" (the default): shown when the planner asked the person anything, or when it decided something
  big on its own (the `assumed` it lists); a clear request with nothing big assumed goes straight to the builder.

A shown plan has three answers: build, build and show every step, and keep planning (with what to change), which goes back
to the planner. The person may edit the plan's text before approving; the builder gets the text as they left it.
"""

import asyncio
import logging
from collections.abc import Callable
from dataclasses import dataclass
from typing import Any

from medra.apps.book import AppBook
from medra.apps.template import clean_text
from medra.harness.asking import PLANNING, SPEAKER, Planning, ask, can_ask, record
from medra.harness.loop import FENCE, run_turn
from medra.harness.manifest import AgentManifest, Effect
from medra.harness.runs import CURRENT, Child
from medra.providers.base import ModelProvider
from medra.settings import Settings
from medra.tools.ask import ask_tools
from medra.memory.book import MemoryBook
from medra.tools.notes import notes_tools
from medra.tools.registry import ToolEntry, define

log = logging.getLogger("medra")

ProviderOf = Callable[[Settings, str], ModelProvider]

CHOICES = ("build", "build_steps", "replan")


@dataclass
class Planned:
    """What a planning came to: the plan to build (None when there is none to build) and the planner's last words."""

    planning: Planning
    report: str
    calls: list[str]


def plan_text(value: Any, limit: int) -> str:
    """A plan as lines: each line without control characters, empty lines dropped, cut to [limit]."""
    lines = [clean_text(line, limit) for line in str(value or "").splitlines()]
    return "\n".join(line for line in lines if line)[:limit].rstrip()


def design_of(value: Any, settings: Settings) -> dict[str, str] | None:
    """The plan's design idea, cleaned: its kind (one of app_kinds) and four short lines."""
    if not isinstance(value, dict):
        return None
    design = {key: clean_text(value.get(key) or "", 300) for key in ("feel", "interaction", "life", "structure")}
    kind = str(value.get("kind") or "")
    design["kind"] = kind if kind in settings.app_kinds else "other"
    return design


def design_text(design: dict[str, str] | None) -> str:
    """The design idea as the builder reads it."""
    if not design:
        return ""
    names = {"kind": "Kind", "feel": "Feel", "interaction": "Its interaction", "life": "Life", "structure": "Structure"}
    return "\n".join(f"{names[k]}: {design[k]}" for k in names if design.get(k))


def load_planner(settings: Settings) -> AgentManifest:
    agent = AgentManifest.model_validate_json(settings.app_planner_agent.read_text())
    return agent.model_copy(update={"model": settings.app_planner_model})


def shows_plan(planning: Planning, assumed: list[str]) -> bool:
    """Whether the plan is put to the person before building. The one place this rule lives."""
    if planning.mode == "always":
        return True
    if planning.mode == "never":
        return False
    return planning.asked > 0 or bool(assumed)


def conversation_so_far(settings: Settings) -> str:
    """The last exchanges of the conversation the job was asked in, as plain lines, screens left out."""
    scope = CURRENT.get()
    turns = settings.app_planner_history_turns
    if scope is None or not turns:
        return settings.prompts.app_planner_no_history
    try:
        history = scope.runs.history(scope.conversation)[-turns * 2 :]
    except Exception:  # the history is a help, never a reason to fail
        log.exception("reading the conversation for the planner failed")
        return settings.prompts.app_planner_no_history
    lines = []
    for message in history:
        text = FENCE.sub("[a screen]", message.get("content") or "").strip().replace("\n", " ")
        if text:
            who = "Person" if message["role"] == "user" else "Medra"
            lines.append(f"{who}: {text[:400]}")
    return "\n".join(lines) or settings.prompts.app_planner_no_history


def planner_tools(settings: Settings, book: AppBook) -> dict[str, ToolEntry]:
    """What the planner may use: read the notes and the apps, ask the person, and write the plan. Nothing that changes anything."""
    words = settings.prompts

    async def apps_list(_: dict[str, Any]) -> str:
        rows = book.listing()
        if not rows:
            return "The person has no apps yet."
        return "\n".join(f"- {r['name']} (id {r['id']}, {r['template_name']}): {r['description']}" for r in rows)

    async def plan_write(args: dict[str, Any]) -> str:
        planning = PLANNING.get()
        if planning is None:
            return "There is no app being planned."
        if planning.plan is not None or planning.phase != "planning":
            return "The plan is already approved. Answer in words."
        text = plan_text(args.get("plan", ""), settings.app_plan_max_chars)
        name = clean_text(args.get("name", ""), 40)
        assumed = [clean_text(a, 160) for a in args.get("assumed", []) if str(a).strip()]
        planning.design = design_of(args.get("design"), settings)
        planning.rounds += 1
        if not shows_plan(planning, assumed) or not can_ask():
            planning.plan, planning.name = text, name
            return words.plan_unshown
        body = {"title": name or text.splitlines()[0][:60], "detail": text.splitlines()[0][:200], "plan": text, "name": name, "assumed": assumed, "design": planning.design, "language": args.get("language", "")}
        answer = await ask("plan", body, settings.run_approval_seconds)
        if not isinstance(answer, dict):
            return words.plan_unanswered
        planning.answered = True
        choice = answer.get("choice") if answer.get("choice") in CHOICES else "build"
        edited = plan_text(answer.get("plan"), settings.app_plan_max_chars) or text
        if choice == "replan":
            return words.plan_again.format(note=clean_text(answer.get("note") or "", 1000) or "-", plan=edited)
        planning.plan, planning.name, planning.shown, planning.steps = edited, name, True, choice == "build_steps"
        # The conversation may take its name from what the person approved (harness/titles.py).
        await record("plan_approved", {"subject": clean_text(args.get("subject") or name, 60), "name": name})
        return words.plan_approved.format(edited=words.plan_approved_edited if edited != text else "")

    entries = [*notes_tools(settings.notes_dir, settings.max_note_bytes, memory=MemoryBook.of(settings)), *ask_tools(settings)]
    entries += [
        define("apps_list", {"en": "Looking at your apps", "es": "Mirando tus apps"}, "List the person's apps: name, id, kind and what it is for.", {}, Effect.READ, apps_list),
        define(
            "plan_write",
            {"en": "Writing the plan", "es": "Escribiendo el plan"},
            "Write the plan the builder will build, once you know what the person wants. Short plain lines in the person's language: what the app is for, "
            "what it shows, what it keeps, and its key choices; and `design`, your idea of how this app should feel and come alive. `assumed` lists only the big choices you made on your own that the person did not say "
            "and that shape the app (empty when there were none). Medra decides whether the person sees the plan first; the answer says what happens next.",
            {
                "name": {"type": "string", "maxLength": 40, "description": "The app's name, in the person's language."},
                "subject": {"type": "string", "maxLength": 60, "description": "What the app is about in 2 to 5 words, in the person's language, such as \"Seguir episodios de Naruto\"."},
                "plan": {"type": "string", "minLength": 10, "maxLength": settings.app_plan_max_chars},
                "assumed": {"type": "array", "maxItems": 6, "items": {"type": "string", "maxLength": 160}},
                "design": {
                    "type": "object",
                    "description": "Your design idea for this one app, from its content and the person's answers, not from a fixed list. Plain description for the builder, "
                    "never titles, slogans or lines for the screen.",
                    "properties": {
                        "kind": {"type": "string", "enum": list(settings.app_kinds), "description": "What kind of app it is: " + "; ".join(f"{k}: {v}" for k, v in settings.app_kinds.items())},
                        "feel": {"type": "string", "minLength": 3, "maxLength": 300, "description": "What it should feel like, and the look its subject asks for (a Naruto app can feel like Naruto, as long as it stays readable)."},
                        "interaction": {"type": "string", "minLength": 3, "maxLength": 300, "description": "The one interaction that makes it this app: swipe through cards, hold a big ring, scrub a timeline, flip a card to answer."},
                        "life": {"type": "string", "minLength": 3, "maxLength": 300, "description": "How it moves and changes as it is used: what enters, what answers a touch, the small moment when something is done, the states it goes through."},
                        "structure": {"type": "string", "minLength": 3, "maxLength": 300, "description": "The structure its content asks for: a gallery of characters with their pictures, a shelf of covers, one card at a time, a timeline."},
                    },
                    "required": ["kind", "feel", "interaction", "life", "structure"],
                    "additionalProperties": False,
                },
                "language": {"type": "string", "maxLength": 8, "description": "The person's language as a code, such as es."},
            },
            Effect.READ,
            plan_write,
            ["name", "subject", "plan", "assumed", "design", "language"],
        ),
    ]
    return {e.tool.name: e for e in entries}


async def run_planner(
    settings: Settings,
    book: AppBook,
    provider: ModelProvider,
    agent: AgentManifest,
    planning: Planning,
    message: str,
    language: str,
    child: Child | None,
) -> Planned:
    """One turn of the planner, with its questions going to the person through [child]'s run. Never raises."""
    tools = planner_tools(settings, book)
    limited = settings.model_copy(update={"max_tool_rounds": settings.app_planner_max_steps, "language": None})
    names = {e.title_in(language): name for name, e in tools.items()}
    calls: list[str] = []
    report = ""
    speaker = SPEAKER.set(child)
    current = PLANNING.set(planning)
    try:
        async for event in run_turn(agent, limited, provider, [], message, None, language, False, tools, None, role="app_planner"):
            if event.type == "status":
                calls.append(names.get(event.text, event.text))
                if child is not None:
                    await child.emit("status", event.text)
            elif event.type == "done":
                report = event.text.strip()
    except asyncio.CancelledError:
        raise
    except Exception:  # a planning that fails says so to the caller; the cause stays in the log
        log.exception("the app planner failed")
        report = report or "The planner failed on the server."
    finally:
        PLANNING.reset(current)
        SPEAKER.reset(speaker)
    return Planned(planning, report, calls)


def planner_message(settings: Settings, book: AppBook, request: str, language: str, app_id: str | None, planning: Planning) -> str:
    words = settings.prompts
    if app_id is None:
        target = words.app_planner_new
    else:
        app = book.instance(app_id)
        row = book.row(app_id)
        target = words.app_planner_change.format(name=app.name, id=app.id, template=app.template, description=row.get("description") or row.get("template_name"), params=app.params)
    asking = words.app_planner_asking.get(planning.mode, "").format(questions=planning.limit)
    return words.app_planner_job.format(
        kind="a change to an app" if app_id else "a new app",
        target=target,
        request=request,
        history=conversation_so_far(settings),
        language=language,
        asking=asking,
    )
