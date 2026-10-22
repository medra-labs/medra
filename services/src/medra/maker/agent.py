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
import json
import logging
import secrets
import shutil
import time
from collections.abc import Awaitable, Callable
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

from medra.apps.book import AppBook
from medra.apps.reach import AppAction, app_permission
from medra.apps.template import AppError, clean_text
from medra.check import Reader
from medra.harness.asking import PLANNING, SPEAKER, Planning
from medra.harness.loop import run_turn
from medra.harness.manifest import AgentManifest, Effect, Permission
from medra.harness.runs import CURRENT, Child
from medra.harness.skills import load_skills
from medra.maker.pictures import Pictures
from medra.maker.planner import design_text, load_planner, planner_message, run_planner
from medra.maker.render import Renderer
from medra.maker.tools import maker_tools
from medra.maker.workspace import Workspace
from medra.providers.base import ModelProvider
from medra.providers.failures import cause_of
from medra.providers.fallback import route_for
from medra.settings import Settings, provider_secrets
from medra.tools.registry import Invalid, Said, Told, ToolEntry, define, in_language

log = logging.getLogger("medra")

ProviderOf = Callable[[Settings, str], ModelProvider]
Doubt = Callable[[str], Awaitable[str]]

# What the person reads while make_app or change_app runs: the call's status line, and the title its roles' work carries.
MAKE_TITLES = {"en": "Making an app", "es": "Haciendo una app"}
CHANGE_TITLES = {"en": "Changing an app", "es": "Cambiando una app"}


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


def load_maker(settings: Settings) -> AgentManifest:
    agent = AgentManifest.model_validate_json(settings.app_maker_agent.read_text())
    return agent.model_copy(update={"model": settings.app_maker_model})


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

    async def run(args: dict[str, Any]) -> str:
        nonlocal sent
        if doubt is None:
            return "There is no planner for this job: decide by the guide and say what you chose in your report."
        if sent >= settings.app_builder_max_doubts:
            return f"You have sent all the doubts you may ({settings.app_builder_max_doubts}). Decide by the plan and the guide, and say what you chose in your report."
        sent += 1
        return await doubt(clean_text(args.get("doubt", ""), 1000))

    return define(
        "ask_planner",
        {"en": "Asking the planner", "es": "Consultando al planificador"},
        "Send a doubt about the approved plan back to the planner, when settling it would change the app (what it shows, what it keeps, how it is used). "
        "The planner decides it, or asks the person when it is theirs to decide. Not for what the guide or the plan already answers.",
        {"doubt": {"type": "string", "minLength": 5, "maxLength": 1000}},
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
) -> Job:
    """One job of the builder, from the brief (and the approved [plan]) to the delivered app or a failure. [doubt] settles
    a doubt with the planner; without it the builder has no one to ask. Never raises for a job that fails."""
    agent = load_maker(settings)
    ref = settings.models[agent.model]
    provider = route_for(settings, provider_of, "app_builder", agent.model)
    folder = settings.app_maker_dir / f"{time.strftime('%Y%m%d-%H%M%S')}-{secrets.token_hex(3)}"
    folder.mkdir(parents=True, exist_ok=True)
    ws = Workspace(settings, book, folder, reader, known, app_id, (design or {}).get("kind"))
    pictures = pictures or Pictures(settings)
    renderer = renderer or Renderer(settings, folder)
    renderer.pictures = pictures
    skills = load_skills(settings.skills_dir)
    skill = skills.get(settings.app_maker_skill)
    catalogue = " ".join(t.for_model() for t in book.templates.values())
    tools = maker_tools(ws, renderer, settings, ref.vision, skill, catalogue, pictures)
    tools["ask_planner"] = doubt_tool(settings, doubt)
    words = settings.prompts
    if app_id is None:
        target = words.app_maker_new
    else:
        app = book.instance(app_id)
        target = words.app_maker_change.format(name=app.name, id=app.id, template=app.template)
    message = words.app_maker_job.format(kind="change an app" if app_id else "make an app", target=target, brief=brief, language=language)
    if plan:
        message += "\n\n" + words.app_builder_plan.format(plan=plan)
    if design:
        message += "\n\n" + words.app_builder_design.format(design=design_text(design))
    if skill is not None:
        message += "\n\n" + words.app_maker_skill.format(
            skill=skill.read(), sectors=skill.read(settings.app_maker_sector_guide) or "", layouts=skill.read(settings.app_maker_layout_guide) or ""
        )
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
        async for event in run_turn(agent, limited, provider, [], message, None, language, False, tools, None, role="app_builder"):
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
    prune(settings)
    return Job(ws.delivered, report or "The app maker wrote no report.", calls, list(ws.renders), folder, why, cause)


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
            return settled.report or "The planner did not answer: decide by the plan and the guide."

    child = await role_started(scope.child() if scope else None, "builder", title)
    planning.phase = "building"
    speaker = SPEAKER.set(child)
    current = PLANNING.set(planning)
    try:
        job = await run_job(settings, book, provider_of, reader, known, request, language, app_id, child, renderer, plan=plan, doubt=doubt, design=planning.design)
    finally:
        PLANNING.reset(current)
        SPEAKER.reset(speaker)
    if child is not None:
        await child.emit("work_end", json.dumps({"ok": job.app is not None, "role": "builder", "app": job.app.get("id") if job.app else None, "steps": planning.steps, "why": job.why}, ensure_ascii=False))
    return planning, job, said


def delegate_tools(settings: Settings, book: AppBook, provider_of: ProviderOf, reader: Reader | None, known: set[str]) -> list[ToolEntry]:
    """make_app and change_app: what an agent calls to have an app made or changed. Their permission is the agent's to
    set; the general agent has them allowed, because the person asked in words and the plan card is where they decide."""

    def language_of(args: dict[str, Any], fallback: str | None) -> str:
        return book.language(args.get("language") or fallback)

    def describe_make(args: dict[str, Any], language: str | None = None) -> Said:
        return Said("make_app", {}, [clean_text(args.get("request", ""), 400)], language_of(args, language))

    def target(args: dict[str, Any]):
        try:
            return book.match(clean_text(args.get("app", ""), 80))
        except AppError as error:
            raise Invalid(f"{error}. Nothing was changed; call it again with one of those.") from error

    def describe_change(args: dict[str, Any], language: str | None = None) -> Said:
        app = target(args)
        return Said("change_app", {"app": app.name}, [clean_text(args.get("request", ""), 400)], app.lang)

    async def hand_over(request: str, language: str, app_id: str | None) -> str:
        title = in_language(CHANGE_TITLES if app_id else MAKE_TITLES, language) or ""
        planning, job, said = await make_with_roles(settings, book, provider_of, reader, known, request, language, app_id, title=title)
        if job is None:
            why = "the person did not approve a plan" if planning.answered else "the planner did not finish a plan"
            return (
                f"Nothing was built{' and the app stays as it was' if app_id else ''}: {why}. The planner's last words: {said or '-'}\n"
                "Tell the person plainly in a sentence, and do not say the app exists."
            )
        if job.app is None:
            words = settings.prompts
            why = words.app_maker_failed.get(job.why or "not_delivered", "").format(
                steps=settings.app_maker_max_steps, seconds=f"{settings.app_maker_timeout_seconds:.0f}", cause=job.cause or "-"
            )
            return words.app_maker_failed_tell.format(kept=" and the app stays as it was" if app_id else "", why=why, report=job.report)
        verb = "Made" if app_id is None else "Changed"
        approved = f"\nThe plan it built: {planning.plan}" if planning.plan else ""
        return Told(
            f"{verb} the app {job.app['name']} (id {job.app['id']}). The app maker's report: {job.report}{approved}\n"
            "The person sees the app's card under your answer, which opens it: tell them in a sentence or two what it does, from the report, without pointing to the card.",
            facts={"app": job.app},
        )

    async def make(args: dict[str, Any]) -> str:
        return await hand_over(clean_text(args.get("request", ""), 4000), language_of(args, None), None)

    def owner(caller: Any, args: dict[str, Any]) -> Permission | None:
        """The one rule for a caller and an app (apps/reach.py): an app never rebuilds another; for an agent, its own
        grants decide, since the plan card is where the person sees what will be built."""
        try:
            found = book.match(clean_text(args.get("app", ""), 80)).id
        except AppError:
            return None
        return app_permission(caller, found, AppAction.REBUILD)

    async def change(args: dict[str, Any]) -> str:
        try:
            app = target(args)
        except Invalid as error:
            return str(error)
        return await hand_over(clean_text(args.get("request", ""), 4000), app.lang, app.id)

    request = {
        "type": "string",
        "maxLength": 4000,
        "description": "What the person asked, in full and in their words, with every detail they gave: what it is for, their own figures, phrases, sources and look. "
        "The planner and the builder see only this and what Medra already knows.",
    }
    return [
        define(
            "make_app",
            MAKE_TITLES,
            "Make a new app or widget of anything the person asks for. Call it straight away with their request, and do not ask them anything first: "
            "a planner works out what they want. It reads their notes, their apps and this conversation, asks them only what is theirs to decide "
            "(never what it can find out, what has one sensible answer, or whether to continue) and shows them the plan when it asked or decided something big. "
            "Then a builder makes it, checks it, looks at it and delivers it. It returns the finished app or why there is none.",
            {"request": request, "language": {"type": "string", "maxLength": 8, "description": "The person's language as a code, such as es."}},
            Effect.WRITE,
            make,
            ["request", "language"],
            describe=describe_make,
        ),
        define(
            "change_app",
            CHANGE_TITLES,
            "Build something new into one of the person's apps: a section, a chart, a way to use it, a look its settings cannot give. "
            "A setting (a param such as the goal or the reminder, its name, icon, colour or widget) is not built: app_data set changes it in a second. "
            "Call it straight away with their request. "
            "The planner rarely asks about a small change; one that turns the app into something else is planned like a new app. "
            "The builder works on a copy and saves it once it is checked. It returns the changed app or why it could not.",
            {"app": {"type": "string", "maxLength": 80, "description": "The app's name or id."}, "request": request},
            Effect.WRITE,
            change,
            ["app", "request"],
            describe=describe_change,
            owner=owner,
        ),
    ]
