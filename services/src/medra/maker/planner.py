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
from medra.attachments.store import attachment_tools, with_current
from medra.harness.asking import PLANNING, SPEAKER, Planning, ask, can_ask, record
from medra.harness.loop import FENCE, run_turn
from medra.harness.manifest import AgentManifest, Effect
from medra.harness.runs import CURRENT, Child
from medra.providers.base import ModelProvider
from medra.settings import Settings
from medra.tools.ask import ask_tools
from medra.memory.book import MemoryBook
from medra.search.notes import NotesSearch
from medra.tools.notes import notes_tools
from medra.tools.registry import ToolEntry, define
from medra.maker.words import say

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
    design = {key: clean_text(value.get(key) or "", settings.app_maker_limits.plan_design_chars) for key in ("feel", "interaction", "life", "structure")}
    kind = str(value.get("kind") or "")
    design["kind"] = kind if kind in settings.app_kinds else "other"
    return design


def design_text(design: dict[str, str] | None, words: dict[str, str] | None = None) -> str:
    """The design idea as the builder reads it, each line under its name in [words] (prompts.app_maker_texts)."""
    if not design:
        return ""
    names = {k: say(words, f"design_{k}") for k in ("kind", "feel", "interaction", "life", "structure")}
    return "\n".join(f"{names[k]}: {design[k]}" for k in names if design.get(k))


def load_planner(settings: Settings) -> AgentManifest:
    agent = AgentManifest.model_validate_json(settings.app_planner_agent.read_text())
    return with_current(agent.model_copy(update={"model": settings.app_planner_model}), settings)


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
    words, limit = settings.prompts.app_maker_texts, settings.app_maker_limits.history_line_chars
    for message in history:
        text = FENCE.sub(say(words, "history_screen"), message.get("content") or "").strip().replace("\n", " ")
        if text:
            who = say(words, "history_person" if message["role"] == "user" else "history_medra")
            lines.append(f"{who}: {text[:limit]}")
    return "\n".join(lines) or settings.prompts.app_planner_no_history


def planner_tools(settings: Settings, book: AppBook) -> dict[str, ToolEntry]:
    """What the planner may use: read the notes and the apps, ask the person, and write the plan. Nothing that changes anything."""
    words = settings.prompts
    texts, tools_words, titles, limits = words.app_maker_texts, words.app_maker_tools, settings.app_maker_titles, settings.app_maker_limits

    async def apps_list(_: dict[str, Any]) -> str:
        rows = book.listing()
        if not rows:
            return say(texts, "no_apps")
        return "\n".join(say(texts, "app_row", name=r["name"], id=r["id"], template=r["template_name"], description=r["description"]) for r in rows)

    async def plan_write(args: dict[str, Any]) -> str:
        planning = PLANNING.get()
        if planning is None:
            return say(texts, "no_planning")
        if planning.plan is not None or planning.phase != "planning":
            return say(texts, "plan_already")
        text = plan_text(args.get("plan", ""), settings.app_plan_max_chars)
        name = clean_text(args.get("name", ""), limits.plan_name_chars)
        assumed = [clean_text(a, limits.plan_assumed_chars) for a in args.get("assumed", []) if str(a).strip()]
        planning.design = design_of(args.get("design"), settings)
        planning.subject = clean_text(args.get("subject") or name, limits.plan_subject_chars)
        planning.rounds += 1
        if not shows_plan(planning, assumed) or not can_ask():
            planning.plan, planning.name = text, name
            return words.plan_unshown
        body = {"title": name or text.splitlines()[0][: limits.plan_title_chars], "detail": text.splitlines()[0][: limits.plan_detail_chars], "plan": text, "name": name, "assumed": assumed, "design": planning.design, "language": args.get("language", "")}
        answer = await ask("plan", body, settings.run_approval_seconds)
        if not isinstance(answer, dict):
            return words.plan_unanswered
        planning.answered = True
        choice = answer.get("choice") if answer.get("choice") in CHOICES else "build"
        edited = plan_text(answer.get("plan"), settings.app_plan_max_chars) or text
        if choice == "replan":
            return words.plan_again.format(note=clean_text(answer.get("note") or "", limits.replan_note_chars) or "-", plan=edited)
        planning.plan, planning.name, planning.shown, planning.steps = edited, name, True, choice == "build_steps"
        # The conversation may take its name from what the person approved (harness/titles.py).
        await record("plan_approved", {"subject": planning.subject, "name": name})
        return words.plan_approved.format(edited=words.plan_approved_edited if edited != text else "")

    book = MemoryBook.of(settings)
    entries = [*notes_tools(settings.notes_dir, settings.max_note_bytes, memory=book, search=NotesSearch.of(settings, book)), *ask_tools(settings)]
    # The files of the conversation the app is asked in, for an app made from a document (medra/attachments).
    entries += attachment_tools(settings) if settings.attachments.enabled else []
    entries += [
        define("apps_list", titles["apps_list"], tools_words["apps_list"], {}, Effect.READ, apps_list),
        define(
            "plan_write",
            titles["plan_write"],
            tools_words["plan_write"],
            {
                "name": {"type": "string", "maxLength": limits.plan_name_chars, "description": tools_words["plan_write.name"].replace("{short}", str(limits.plan_name_short_chars))},
                "subject": {"type": "string", "maxLength": limits.plan_subject_chars, "description": tools_words["plan_write.subject"]},
                "plan": {"type": "string", "minLength": 10, "maxLength": settings.app_plan_max_chars},
                "assumed": {"type": "array", "maxItems": limits.plan_assumed_items, "items": {"type": "string", "maxLength": limits.plan_assumed_chars}},
                "design": {
                    "type": "object",
                    "description": tools_words["plan_write.design"],
                    "properties": {
                        "kind": {"type": "string", "enum": list(settings.app_kinds), "description": tools_words["plan_write.design.kind"] + "; ".join(f"{k}: {v}" for k, v in settings.app_kinds.items())},
                        **{
                            line: {"type": "string", "minLength": 3, "maxLength": limits.plan_design_chars, "description": tools_words[f"plan_write.design.{line}"]}
                            for line in ("feel", "interaction", "life", "structure")
                        },
                    },
                    "required": ["kind", "feel", "interaction", "life", "structure"],
                    "additionalProperties": False,
                },
                "language": {"type": "string", "maxLength": 8, "description": tools_words["plan_write.language"]},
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
        async for event in run_turn(agent, limited, provider, [], message, None, language, tools, None, role="app_planner", early_status=settings.app_maker_early_status):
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
        report = report or say(settings.prompts.app_maker_texts, "planner_failed")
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
        kind=say(words.app_maker_texts, "plan_change" if app_id else "plan_new"),
        target=target,
        request=request,
        history=conversation_so_far(settings),
        language=language,
        asking=asking,
    )
