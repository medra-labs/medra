"""Making an app, as roles: the tools other agents call, and the pipeline that runs the roles in order.

`make_app(request)` and `change_app(app, request)` are what an agent the person talks to calls, the way Claude Code hands
work to a sub-agent. What happens then is fixed here in code, not left to any model's choice:

1. The planner (planner.py) works out what the person wants, asks what is theirs to decide and writes a plan, which the
   person approves when it is shown (the rule is planner.shows_plan). `app_plan = "never"` leaves the planner out.
2. The builder (the app maker: tools.py) builds the approved plan on a scratch copy, checks it, looks at it, tries it and
   delivers it, with the app-maker skill and the sector guide loaded before it starts. It never asks the person; a doubt
   that would change the app goes back up to the planner (ask_planner), which may ask.
3. The calling agent gets the finished app, which the conversation shows as the app's card, or a clear failure.

Each role is its own agent, with its own manifest, model, steps and limits. When the calling turn runs on the server,
each role's work is a run of its own inside it (harness/runs.py, Scope.child): its steps and questions go into the
conversation's log with `parent` set to the calling run, so the phone shows them nested under the call.
"""

import asyncio
import dataclasses
import json
import logging
import secrets
import shutil
import time
from collections.abc import Awaitable, Callable
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

from medra import capabilities
from medra.apps.book import AppBook
from medra.apps.reach import AppAction, app_permission
from medra.apps.template import AppError, clean_text
from medra.attachments.store import attachment_tools, with_current
from medra.check import Reader
from medra.harness.asking import PLANNING, SPEAKER, Planning
from medra.harness.loop import run_turn
from medra.harness.manifest import AgentManifest, Effect, Permission
from medra.harness.runs import CURRENT, Child
from medra.harness.skills import skills_of
from medra.icons import drawable, icon_lines
from medra.maker.pictures import Pictures
from medra.maker.planner import design_text, load_planner, planner_message, run_planner
from medra.maker.render import Renderer
from medra.maker.tools import maker_tools
from medra.maker.words import say
from medra.maker.workspace import Workspace
from medra.providers.base import ModelProvider
from medra.providers.failures import cause_of
from medra.providers.fallback import route_for
from medra.settings import Settings, provider_secrets
from medra.tools.registry import Invalid, Said, Told, ToolEntry, define, in_language
from medra.tools.routines import for_builder as routines_for_builder
from medra.wake.routines import RoutineBook

log = logging.getLogger("medra")

ProviderOf = Callable[[Settings, str], ModelProvider]
Doubt = Callable[[str], Awaitable[str]]

async def role_started(child: Child | None, role: str, title: str) -> Child | None:
    """The first event of a role's run (planner or builder), before any of its steps: `work_start` with the role and the
    title of the call it works for, under the calling run. A client reading the log from any point hangs the role's
    steps, questions and end on it by its run id, so a conversation opened again shows the call as it showed live."""
    if child is not None:
        await child.emit("work_start", json.dumps({"role": role, "title": title}, ensure_ascii=False))
    return child


@dataclass
class Job:
    """What one job came to: the app delivered (None when it was not), the maker's report, the tools it called in
    order and the pictures it looked at."""

    app: dict[str, Any] | None
    report: str
    calls: list[str] = field(default_factory=list)
    renders: list[Path] = field(default_factory=list)
    folder: Path | None = None
    # Why nothing was delivered (prompts.app_maker_failed): "steps", "timeout", "error" or "not_delivered". None when it was.
    why: str | None = None
    cause: str = ""
    # Where the job's time went (Clock.report): the whole, the tools by name and the rest, which is the model.
    timings: dict[str, Any] = field(default_factory=dict)


class Clock:
    """Where a builder's job spends its time: each tool's runs, and the rest, which is the model thinking and writing.
    Kept with the job (timings.json) and logged, so a slow job says what was slow."""

    def __init__(self) -> None:
        self.start = time.monotonic()
        self.tools: dict[str, list[float]] = {}

    def add(self, tool: str, seconds: float) -> None:
        self.tools.setdefault(tool, []).append(seconds)

    def report(self) -> dict[str, Any]:
        total = time.monotonic() - self.start
        in_tools = sum(sum(v) for v in self.tools.values())
        tools = {name: {"calls": len(v), "seconds": round(sum(v), 2)} for name, v in sorted(self.tools.items(), key=lambda kv: -sum(kv[1]))}
        parts = ", ".join(f"{n} {t['calls']}x {t['seconds']:.0f}s" for n, t in tools.items())
        line = f"{total:.0f}s in all, the model {total - in_tools:.0f}s, the tools {in_tools:.0f}s ({parts or 'none'})"
        return {"seconds": round(total, 2), "model_seconds": round(total - in_tools, 2), "tool_seconds": round(in_tools, 2), "tools": tools, "line": line}


def timed(entry: ToolEntry, clock: Clock) -> ToolEntry:
    """[entry], with the time each run takes added to [clock]."""

    async def run(args: dict[str, Any]) -> str:
        start = time.monotonic()
        try:
            return await entry.run(args)
        finally:
            clock.add(entry.tool.name, time.monotonic() - start)

    return dataclasses.replace(entry, run=run)


def load_maker(settings: Settings) -> AgentManifest:
    agent = AgentManifest.model_validate_json(settings.app_maker_agent.read_text())
    # The files of the conversation the app is asked in, for an app made from a document (medra/attachments).
    return with_current(agent.model_copy(update={"model": settings.app_maker_model}), settings)


def prune(settings: Settings) -> None:
    """Keeps the newest app_maker_keep_jobs job folders."""
    keep = settings.app_maker_keep_jobs
    folder = settings.app_maker_dir
    if not keep or not folder.is_dir():
        return
    jobs = sorted((p for p in folder.iterdir() if p.is_dir()), key=lambda p: p.stat().st_mtime, reverse=True)
    for old in jobs[keep:]:
        shutil.rmtree(old, ignore_errors=True)


def doubt_tool(settings: Settings, doubt: Doubt | None) -> ToolEntry:
    """ask_planner: the builder's one way to a decision it should not take alone. It goes to the planner, never to the person."""
    sent = 0
    words, limit = settings.prompts.app_maker_texts, settings.app_maker_limits.doubt_chars

    async def run(args: dict[str, Any]) -> str:
        nonlocal sent
        if doubt is None:
            return say(words, "doubt_no_planner")
        if sent >= settings.app_builder_max_doubts:
            return say(words, "doubt_spent", doubts=settings.app_builder_max_doubts)
        sent += 1
        return await doubt(clean_text(args.get("doubt", ""), limit))

    return define(
        "ask_planner",
        settings.app_maker_titles["ask_planner"],
        settings.prompts.app_maker_tools["ask_planner"],
        {"doubt": {"type": "string", "minLength": 5, "maxLength": limit}},
        Effect.READ,
        run,
        ["doubt"],
    )


async def run_job(
    settings: Settings,
    book: AppBook,
    provider_of: ProviderOf,
    reader: Reader | None,
    known: set[str],
    brief: str,
    language: str,
    app_id: str | None = None,
    child: Child | None = None,
    renderer: Renderer | None = None,
    plan: str | None = None,
    doubt: Doubt | None = None,
    design: dict[str, str] | None = None,
    pictures: Pictures | None = None,
    subject: str = "",
) -> Job:
    """One job of the builder, from the brief (and the approved [plan]) to the delivered app or a failure. [doubt] settles
    a doubt with the planner; without it the builder has no one to ask. Never raises for a job that fails."""
    agent = load_maker(settings)
    ref = settings.models[agent.model]
    provider = route_for(settings, provider_of, "app_builder", agent.model)
    folder = settings.app_maker_dir / f"{time.strftime('%Y%m%d-%H%M%S')}-{secrets.token_hex(3)}"
    folder.mkdir(parents=True, exist_ok=True)
    ws = Workspace(settings, book, folder, reader, known, app_id, (design or {}).get("kind"), subject)
    # A change is summed up in its version by what was asked; a new app's first version says it was made.
    ws.summary = next((line.strip() for line in brief.splitlines() if line.strip()), None) if app_id else None
    pictures = pictures or Pictures(settings)
    renderer = renderer or Renderer(settings, folder)
    renderer.pictures = pictures
    skills = skills_of(settings)
    skill = skills.get(settings.app_maker_skill)
    catalogue = " ".join(t.for_model() for t in book.templates.values() if t.listed)
    tools = maker_tools(ws, renderer, settings, ref.vision, skill, catalogue, pictures)
    tools["ask_planner"] = doubt_tool(settings, doubt)
    if settings.attachments.enabled:
        tools |= {e.tool.name: e for e in attachment_tools(settings)}
    clock = Clock()
    tools = {name: timed(entry, clock) for name, entry in tools.items()}
    words = settings.prompts
    if app_id is None:
        target = words.app_maker_new
    else:
        app = book.instance(app_id)
        target = words.app_maker_change.format(name=app.name, id=app.id, template=app.template)
    message = words.app_maker_job.format(kind=say(words.app_maker_texts, "job_change" if app_id else "job_make"), target=target, brief=brief, language=language)
    if plan:
        message += "\n\n" + words.app_builder_plan.format(plan=plan)
    if design:
        message += "\n\n" + words.app_builder_design.format(design=design_text(design, words.app_maker_texts))
    if skill is not None:
        message += "\n\n" + words.app_maker_skill.format(
            skill=skill.read(), sectors=skill.read(settings.app_maker_sector_guide) or "", layouts=skill.read(settings.app_maker_layout_guide) or ""
        )
    if told := capabilities.for_builder(settings):
        message += "\n\n" + told
    if told := routines_for_builder(settings, RoutineBook(settings)):
        message += "\n\n" + told
    message += "\n\n" + words.app_maker_icons.format(icons=icon_lines(settings.app_icon_meanings, drawable()))
    looks = settings.app_maker_look and renderer.available
    if looks and not ref.vision:
        message += "\n\n" + words.app_maker_blind
    limited = settings.model_copy(update={"max_tool_rounds": settings.app_maker_max_steps, "steps_left_warning": settings.app_maker_steps_warning, "language": None})
    calls: list[str] = []
    report = ""
    why: str | None = None
    cause = ""
    names = {e.title_in(language): name for name, e in tools.items()}

    async def emit(text: str) -> None:
        if child is not None:
            await child.emit("status", text)

    async def turn() -> None:
        nonlocal report, why
        async for event in run_turn(agent, limited, provider, [], message, None, language, tools, None, role="app_builder", early_status=settings.app_maker_early_status):
            if event.type == "status":
                calls.append(names.get(event.text, event.text))
                await emit(event.text)
            elif event.type == "done":
                report = event.text.strip()
                why = "steps" if event.cause == "steps" else None

    try:
        async with asyncio.timeout(settings.app_maker_timeout_seconds):
            await turn()
    except TimeoutError:
        why = "timeout"
    except Exception as error:  # a job that fails says so to the calling agent, with its cause; the trace stays in the log
        log.exception("an app maker job failed")
        why, cause = "error", cause_of(error, provider_secrets(settings))
    if ws.delivered is not None:
        why = None
    elif why is None:
        why = "not_delivered"
    if why:
        log.warning("an app maker job delivered nothing: %s%s (%d tool calls)", why, f", {cause}" if cause else "", len(calls))
    spent = clock.report()
    log.info("app maker job %s: %s", folder.name, spent["line"])
    try:
        (folder / "timings.json").write_text(json.dumps(spent, ensure_ascii=False, indent=1))
    except OSError:
        pass
    prune(settings)
    return Job(ws.delivered, report or say(words.app_maker_texts, "no_report"), calls, list(ws.renders), folder, why, cause, spent)


async def make_with_roles(
    settings: Settings,
    book: AppBook,
    provider_of: ProviderOf,
    reader: Reader | None,
    known: set[str],
    request: str,
    language: str,
    app_id: str | None = None,
    renderer: Renderer | None = None,
    title: str = "",
) -> tuple[Planning, Job | None, str]:
    """The pipeline: the planner, then the builder with the plan the person approved. Returns the planning, the builder's
    job (None when nothing was built) and the planner's last words. [title] is the calling tool's status line, which
    each role's `work_start` carries (role_started)."""
    scope = CURRENT.get()
    planning = Planning(settings.app_plan, settings.app_plan_max_questions)
    plan: str | None = None
    doubt: Doubt | None = None
    said = ""
    if planning.mode != "never":
        planner = load_planner(settings)
        provider = route_for(settings, provider_of, "app_planner", planner.model)
        child = await role_started(scope.child() if scope else None, "planner", title)
        planned = await run_planner(settings, book, provider, planner, planning, planner_message(settings, book, request, language, app_id, planning), language, child)
        said = planned.report
        if child is not None:
            await child.emit("work_end", json.dumps({"ok": planning.plan is not None, "role": "planner", "shown": planning.shown, "asked": planning.asked}, ensure_ascii=False))
        if planning.plan is None:
            return planning, None, said
        plan = planning.plan

        async def doubt(question: str) -> str:
            # The doubt goes back up to the planner, which may ask the person; its steps nest like its first turn's.
            planning.phase = "planning"
            try:
                message = settings.prompts.app_planner_doubt.format(doubt=question, plan=plan)
                again = await role_started(scope.child() if scope else None, "planner", title)
                settled = await run_planner(settings, book, provider, planner, planning, message, language, again)
            finally:
                planning.phase = "building"
            return settled.report or say(settings.prompts.app_maker_texts, "planner_silent")

    child = await role_started(scope.child() if scope else None, "builder", title)
    planning.phase = "building"
    speaker = SPEAKER.set(child)
    current = PLANNING.set(planning)
    try:
        job = await run_job(settings, book, provider_of, reader, known, request, language, app_id, child, renderer, plan=plan, doubt=doubt, design=planning.design, subject=planning.subject)
    finally:
        PLANNING.reset(current)
        SPEAKER.reset(speaker)
    if child is not None:
        await child.emit("work_end", json.dumps({"ok": job.app is not None, "role": "builder", "app": job.app.get("id") if job.app else None, "steps": planning.steps, "why": job.why}, ensure_ascii=False))
    return planning, job, said


def delegate_tools(settings: Settings, book: AppBook, provider_of: ProviderOf, reader: Reader | None, known: set[str]) -> list[ToolEntry]:
    """make_app and change_app: what an agent calls to have an app made or changed. Their permission is the agent's to
    set; the general agent has them allowed, because the person asked in words and the plan card is where they decide."""

    texts, tools_words, titles, limits = settings.prompts.app_maker_texts, settings.prompts.app_maker_tools, settings.app_maker_titles, settings.app_maker_limits

    def language_of(args: dict[str, Any], fallback: str | None) -> str:
        return book.language(args.get("language") or fallback)

    def describe_make(args: dict[str, Any], language: str | None = None) -> Said:
        return Said("make_app", {}, [clean_text(args.get("request", ""), limits.request_shown_chars)], language_of(args, language))

    def target(args: dict[str, Any]):
        try:
            return book.match(clean_text(args.get("app", ""), limits.app_name_chars))
        except AppError as error:
            raise Invalid(f"{error}. Nothing was changed; call it again with one of those.") from error

    def describe_change(args: dict[str, Any], language: str | None = None) -> Said:
        app = target(args)
        return Said("change_app", {"app": app.name}, [clean_text(args.get("request", ""), limits.request_shown_chars)], app.lang)

    async def hand_over(request: str, language: str, app_id: str | None) -> str:
        title = in_language(titles["change_app" if app_id else "make_app"], language) or ""
        planning, job, said = await make_with_roles(settings, book, provider_of, reader, known, request, language, app_id, title=title)
        if job is None:
            why = say(texts, "not_approved" if planning.answered else "not_planned")
            return say(texts, "not_built", kept=say(texts, "kept") if app_id else "", why=why, said=said or "-")
        if job.app is None:
            words = settings.prompts
            why = words.app_maker_failed.get(job.why or "not_delivered", "").format(
                steps=settings.app_maker_max_steps, seconds=f"{settings.app_maker_timeout_seconds:.0f}", cause=job.cause or "-"
            )
            return words.app_maker_failed_tell.format(kept=say(texts, "kept") if app_id else "", why=why, report=job.report)
        verb = say(texts, "made_verb" if app_id is None else "changed_verb")
        approved = say(texts, "plan_built", plan=planning.plan) if planning.plan else ""
        return Told(say(texts, "made", verb=verb, name=job.app["name"], id=job.app["id"], report=job.report, approved=approved), facts={"app": job.app})

    async def make(args: dict[str, Any]) -> str:
        return await hand_over(clean_text(args.get("request", ""), limits.request_chars), language_of(args, None), None)

    def owner(caller: Any, args: dict[str, Any]) -> Permission | None:
        """The one rule for a caller and an app (apps/reach.py): an app never rebuilds another; for an agent, its own
        grants decide, since the plan card is where the person sees what will be built."""
        try:
            found = book.match(clean_text(args.get("app", ""), limits.app_name_chars)).id
        except AppError:
            return None
        return app_permission(caller, found, AppAction.REBUILD)

    async def change(args: dict[str, Any]) -> str:
        try:
            app = target(args)
        except Invalid as error:
            return str(error)
        return await hand_over(clean_text(args.get("request", ""), limits.request_chars), app.lang, app.id)

    request = {"type": "string", "maxLength": limits.request_chars, "description": tools_words["make_app.request"]}
    return [
        define(
            "make_app",
            titles["make_app"],
            tools_words["make_app"],
            {"request": request, "language": {"type": "string", "maxLength": 8, "description": tools_words["make_app.language"]}},
            Effect.WRITE,
            make,
            ["request", "language"],
            describe=describe_make,
        ),
        define(
            "change_app",
            titles["change_app"],
            tools_words["change_app"],
            {"app": {"type": "string", "maxLength": limits.app_name_chars, "description": tools_words["change_app.app"]}, "request": request},
            Effect.WRITE,
            change,
            ["app", "request"],
            describe=describe_change,
            owner=owner,
        ),
    ]
