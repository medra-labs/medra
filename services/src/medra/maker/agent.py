"""The app maker as a sub-agent: the tools other agents delegate with, and one job run from start to delivery.

`make_app(brief)` and `change_app(app, brief)` are what an agent the person talks to calls, the way Claude Code hands work
to a sub-agent. The job runs the app maker's own turn (harness/loop.py) with its own tools (tools.py), its own model,
step and time limits, with the app-maker skill and the sector guide loaded before it starts. When the calling turn runs on
the server, the job is a run of its own inside it (harness/runs.py, Scope.child): each step goes into the conversation's
log with the job's run id and `parent` set, so the phone shows it as a nested line of work under the call. The calling
agent gets back the finished app, which the conversation shows as the app's card, or a clear failure and the report.
"""

import asyncio
import json
import logging
import secrets
import shutil
import time
from collections.abc import Callable
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

from medra.apps.book import AppBook
from medra.apps.template import AppError, clean_text
from medra.apps.words import app_words
from medra.check import Reader
from medra.harness.loop import run_turn
from medra.harness.manifest import AgentManifest, Effect
from medra.harness.runs import CURRENT, Child
from medra.harness.skills import load_skills
from medra.maker.render import Renderer
from medra.maker.tools import maker_tools
from medra.maker.workspace import Workspace
from medra.providers.base import ModelProvider
from medra.settings import Settings
from medra.tools.registry import Invalid, Told, ToolEntry, define

log = logging.getLogger("medra")

ProviderOf = Callable[[Settings, str], ModelProvider]


@dataclass
class Job:
    """What one job came to: the app delivered (None when it was not), the maker's report, the tools it called in
    order and the pictures it looked at."""

    app: dict[str, Any] | None
    report: str
    calls: list[str] = field(default_factory=list)
    renders: list[Path] = field(default_factory=list)
    folder: Path | None = None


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
) -> Job:
    """One job of the app maker, from the brief to the delivered app or a failure. Never raises for a job that fails."""
    agent = load_maker(settings)
    ref = settings.models[agent.model]
    provider = provider_of(settings, ref.provider)
    folder = settings.app_maker_dir / f"{time.strftime('%Y%m%d-%H%M%S')}-{secrets.token_hex(3)}"
    folder.mkdir(parents=True, exist_ok=True)
    ws = Workspace(settings, book, folder, reader, known, app_id)
    renderer = renderer or Renderer(settings, folder)
    skills = load_skills(settings.skills_dir)
    skill = skills.get(settings.app_maker_skill)
    catalogue = " ".join(t.for_model() for t in book.templates.values())
    tools = maker_tools(ws, renderer, settings, ref.vision, skill, catalogue)
    words = settings.prompts
    if app_id is None:
        target = words.app_maker_new
    else:
        app = book.instance(app_id)
        target = words.app_maker_change.format(name=app.name, id=app.id, template=app.template)
    message = words.app_maker_job.format(kind="change an app" if app_id else "make an app", target=target, brief=brief, language=language)
    if skill is not None:
        message += "\n\n" + words.app_maker_skill.format(skill=skill.read(), sectors=skill.read(settings.app_maker_sector_guide) or "")
    looks = settings.app_maker_look and renderer.available
    if looks and not ref.vision:
        message += "\n\n" + words.app_maker_blind
    limited = settings.model_copy(update={"max_tool_rounds": settings.app_maker_max_steps, "language": None})
    calls: list[str] = []
    report = ""
    names = {e.title_in(language): name for name, e in tools.items()}

    async def emit(text: str) -> None:
        if child is not None:
            await child.emit("status", text)

    async def turn() -> None:
        nonlocal report
        async for event in run_turn(agent, limited, provider, [], message, None, language, False, tools, None):
            if event.type == "status":
                calls.append(names.get(event.text, event.text))
                await emit(event.text)
            elif event.type == "done":
                report = event.text.strip()

    try:
        async with asyncio.timeout(settings.app_maker_timeout_seconds):
            await turn()
    except TimeoutError:
        report = (report + "\n" if report else "") + f"The app maker ran out of time ({settings.app_maker_timeout_seconds:.0f} s)."
    except Exception:  # a job that fails says so to the calling agent; the cause stays in the log
        log.exception("an app maker job failed")
        report = (report + "\n" if report else "") + "The app maker failed on the server."
    prune(settings)
    return Job(ws.delivered, report or "The app maker wrote no report.", calls, list(ws.renders), folder)


def delegate_tools(settings: Settings, book: AppBook, provider_of: ProviderOf, reader: Reader | None, known: set[str]) -> list[ToolEntry]:
    """make_app and change_app: what an agent calls to hand app work to the app maker. They ask the person first, as
    any write does, and the question says what will be made in the person's words."""

    def language_of(args: dict[str, Any], fallback: str | None) -> str:
        return book.language(args.get("language") or fallback)

    def describe_make(args: dict[str, Any], language: str | None = None) -> tuple[str, str]:
        words = app_words(settings, language_of(args, language))
        return words.make_title, clean_text(args.get("brief", ""), 400)

    def target(args: dict[str, Any]):
        try:
            return book.match(clean_text(args.get("app", ""), 80))
        except AppError as error:
            raise Invalid(f"{error}. Nothing was changed; call it again with one of those.") from error

    def describe_change(args: dict[str, Any], language: str | None = None) -> tuple[str, str]:
        app = target(args)
        words = app_words(settings, app.lang)
        return words.update_title, words.separator.join([app.name, clean_text(args.get("brief", ""), 400)])

    async def hand_over(brief: str, language: str, app_id: str | None) -> str:
        scope = CURRENT.get()
        child = scope.child() if scope else None
        job = await run_job(settings, book, provider_of, reader, known, brief, language, app_id, child)
        if child is not None:
            await child.emit("work_end", json.dumps({"ok": job.app is not None, "app": job.app.get("id") if job.app else None}, ensure_ascii=False))
        if job.app is None:
            return (
                "The app maker could not finish, and nothing was saved"
                + (" (the app stays as it was)" if app_id else "")
                + f". Its report: {job.report}\nTell the person plainly, in a sentence or two, and do not say the app exists."
            )
        verb = "Made" if app_id is None else "Changed"
        return Told(
            f"{verb} the app {job.app['name']} (id {job.app['id']}). The app maker's report: {job.report}\n"
            "The person sees the app's card under your answer, which opens it: tell them in a sentence or two what it does, from the report, without pointing to the card.",
            facts={"app": job.app},
        )

    async def make(args: dict[str, Any]) -> str:
        return await hand_over(clean_text(args.get("brief", ""), 4000), language_of(args, None), None)

    async def change(args: dict[str, Any]) -> str:
        try:
            app = target(args)
        except Invalid as error:
            return str(error)
        return await hand_over(clean_text(args.get("brief", ""), 4000), app.lang, app.id)

    brief = {"type": "string", "maxLength": 4000, "description": "The job in full, in the person's words and with every detail they gave: what the app is for, what it shows, their own figures, phrases, sources and look. The app maker sees only this."}
    return [
        define(
            "make_app",
            {"en": "Making an app", "es": "Haciendo una app"},
            "Hand the making of a new app or a widget to the app maker, a sub-agent that writes it, checks it, looks at it, tries it and delivers it. "
            "Use it whenever the person asks for an app or a widget of anything. It returns the finished app or why it could not.",
            {"brief": brief, "language": {"type": "string", "maxLength": 8, "description": "The person's language as a code, such as es."}},
            Effect.WRITE,
            make,
            ["brief", "language"],
            describe=describe_make,
        ),
        define(
            "change_app",
            {"en": "Changing an app", "es": "Cambiando una app"},
            "Hand a change to one of the person's apps to the app maker: its screen, its look, its params, or its widget. It works on a copy and saves it once it is checked. "
            "It returns the changed app or why it could not.",
            {"app": {"type": "string", "maxLength": 80, "description": "The app's name or id."}, "brief": brief},
            Effect.WRITE,
            change,
            ["app", "brief"],
            describe=describe_change,
        ),
    ]
