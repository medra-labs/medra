import asyncio
import hashlib
import hmac
import json
import logging
import time
from contextlib import asynccontextmanager, nullcontext
from datetime import date, timedelta
from collections.abc import Callable
from typing import Any, Literal

from fastapi import Body, Depends, FastAPI, HTTPException, Request
from fastapi.responses import FileResponse, Response, StreamingResponse
from pydantic import BaseModel, Field
from starlette.routing import Route

from medra.adapt.api import add_change_routes
from medra.adapt.book import ChangeBook, ChangeError
from medra import capabilities, features
from medra.apps.access import AccessError
from medra.adapt.tools import change_tools
from medra.apps.context import mark, marked, with_app
from medra.attachments.api import add_attachment_routes
from medra.attachments.store import with_attachments
from medra.apps.book import AppBook
from medra.apps.migrate import clean_old_notes, migrate_all
from medra.apps.live import LiveApps, run_live_schedule
from medra.apps.filling import Filling, FillingError
from medra.apps.home import HomeDefaults
from medra.apps.migrate_morning import MorningMove
from medra.wake.reads import ReadWorld
from medra.apps.panel import PanelSources, add_panel_routes
from medra.apps.template import AppError as AppsError
from medra.apps.reach import declared_app
from medra.apps.versions import authored
from medra.check import library_check, library_reader
from medra.connectors import SUGGEST, Connectors
from medra.connectors_api import add_connector_routes
from medra.home_assistant import Home, add_home_assistant_routes, the_connection
from medra.home_assistant import _host as home_host
from medra.net_api import add_network_routes
from medra.harness.agents import SCREEN_KEY, AgentBook, AgentError, load_templates
from medra.harness.approvals import ALWAYS, NEVER, Approvals
from medra.tools.phone_queue import ASKS, PhoneQueue, tell_away
from medra.harness.delegation import TOOL as DELEGATE, delegation_tools, with_team
from medra.harness.steering import clean_line
from medra.harness.manifest import NETWORK, AgentState, Grant, Permission, decide, decide_call, effect_of, network_tool, tool_meta
from medra.harness.manifest import Runs as ToolRuns
from medra.harness.loop import Check, run_turn, step_line
from medra.net_rule import HostBook, grant_moves, same_place, shown_place
from medra.wake.plan import plan_of
from medra.wake.propose import propose_tools
from medra.wake.repeats import RepeatDetector
from medra.wake.templates import Templates
from medra.harness.resume import snapshot, usable
from medra.harness.runs import CURRENT, ID, RunError, Runs
from medra.harness.titles import Source, Titles
from medra.learning.api import add_learning_routes, learning_tools
from medra.learning.consolidate import Learner
from medra.learning.facts import FactBook
from medra.learning.offers import World as OfferWorld
from medra.learning.segments import model_labeller
from medra.learning.store import SignalStore
from medra.memory.api import add_memory_routes, add_memory_view_routes, add_proposal_routes
from medra.memory.view import MemoryView
from medra.memory.book import MemoryBook
from medra.memory.digest import Digests
from medra.memory.proposals import NoteProposals
from medra.notify.api import add_notify_routes
from medra.notify.book import NoticeBook
from medra.notify.push import Pusher, accepted
from medra.pages import Pages, add_page_routes
from medra.explain import add_explain_routes
from medra.examples import add_example_routes
from medra.incognito import INCOGNITO, forget as forget_incognito, is_incognito, mark_incognito, sweep as sweep_incognito, with_incognito
from medra.images import RATIOS, ImageFinder, ImageFindError, RateLimited
from medra.schedule import close_cut
from medra.proactive import ProactiveError, prepare_day_card, quiet_turn, read_card, run_schedule, write_card
from medra.devices import PHONE, PairingRefused
from medra.mcp_server import McpServer
from medra.pair import devices_of
from medra.release import ReleaseMissing, Releases, notes_image
from medra.providers.base import Message, ModelProvider
from medra.providers.openai_compatible import provider_for
from medra.overrides import OverrideError, Overrides
from medra.form import FormStore, form_prompt
from medra.form_compare import add_form_compare_routes
from medra.profile import Profile, ProfileError, profile_prompt
from medra.roles import ModelRoles
from medra.search.embed import local_embedder
from medra.sycophancy import Answerer, SycophancyCheck, add_sycophancy_routes
from medra.talk_notes import notes_prompt
from medra.alarm_clock import AlarmClock, add_alarm_clock_routes, alarm_clock_tools
from medra.backup import Backups, add_data_routes, data_epoch
from medra.settings import Settings, auth_token, load_settings, provider_secrets
from medra.tools.catalogue import build_tools
from medra.tools.registry import ToolEntry, decide_entry, scope_of
from medra.tools.routines import declared_routine, routine_tools
from medra.net_rule import WRITE_GRANT
from medra.tools.weather import Forecast, forecaster
from medra.wake.api import add_away_routes, add_router_routes, add_wake_routes
from medra.wake.corrections import RouterMemory
from medra.wake.away import Seen, World as AwayWorld, assemble as assemble_away, gather as gather_away, words_in as away_words
from medra.morning import MorningBook, MorningError, MorningSummary, agent_facts, app_facts, weather_facts
from medra.notify.book import clip
from medra.harness.manifest import Effect
from medra.tools.registry import available_to, bundle_of, with_bundles
from medra.wake.admit import access
from medra.wake.facts import FactReader
from medra.wake.home import EchoBook, HomeFacts, HomeWatch, connector
from medra.wake.phone_steps import PhoneSteps, add_phone_step_routes, calendar_ongoing
from medra.wake.phone_plan import PhonePlan, add_phone_plan_routes
from medra.wake.watch import PhoneTriggers, add_watch_routes, known_places
from medra.wake.triggers import words_of
from medra.wake.routines import Routine, RoutineBook, RoutineError, change_of as routine_change
from medra.wake.router import Notifications, Router, asker, candidates_of
from medra.wake.signals import Signals
from medra.wake.gate import Because, Gate
from medra.wake.waker import Waker
from medra.wake.turn import TURN, is_silent, turn_tools
from medra.steps import PREPARING, Step, StepRunner, said_of

log = logging.getLogger("medra")


class ApproveRequest(BaseModel):
    id: str
    allow: bool = True
    # A yes kept for what the call reaches ("Siempre en Agua"), when the question offered it.
    always: bool = False
    # A no kept for the call's tool ("Nunca" on a phone action's first question), when the question offered it.
    never: bool = False
    # The answer to a question with answers of its own (an ask_person card, a plan): see harness/asking.py.
    answer: dict[str, Any] | None = None


class RunRequest(BaseModel):
    message: str
    agent: str = "general"
    # The conversation to continue, or none for a new one: the server names it.
    conversation: str | None = None
    locale: str | None = None
    # Only for a conversation the server does not have yet (kept on the phone before turns ran here): its earlier exchanges.
    history: list[Message] = []
    # The app the conversation is opened from (the face in its top bar): the agent gets it in context, and the
    # conversation is marked with it. A conversation already marked keeps its app.
    app: str | None = None
    # A new conversation that keeps nothing (medra/incognito.py). One that started so stays so.
    incognito: bool = False


class RecordRequest(BaseModel):
    # `edited` (a screen the model patched in place) is no longer written: a tap that asks the agent is a new message.
    type: Literal["offer_made", "offer_declined", "chose"]
    data: dict[str, Any] = {}


class SteerRequest(BaseModel):
    text: str


class TitleRequest(BaseModel):
    title: str


class ChatRequest(BaseModel):
    message: str
    agent: str = "general"
    history: list[Message] = []
    locale: str | None = None


class PairRequest(BaseModel):
    code: str
    device_name: str = "Phone"


class AgentClientRequest(BaseModel):
    name: str = Field(min_length=1, max_length=80)
    grants: list[Literal["apps", "widgets"]] | None = None


class HireRequest(BaseModel):
    template: str
    days: int | None = None
    # The apps given to it as it is hired: by id with a level (none, read or change), or a list of ids that start at
    # hired_agent_given_level. Every other app takes hired_agent_apps.
    apps: dict[str, Literal["none", "read", "change"]] | list[str] | None = None
    # Its level in every other app, apps made later included; hired_agent_apps when not given.
    others: Literal["none", "read", "change"] | None = None


class AgentAppRequest(BaseModel):
    # The app, and the agent's level in it: none (it does not see it), read, or read and change. A null level takes the
    # person's level in that app away, so it follows [others] again. [others] alone sets the level in every other app.
    app: str | None = None
    level: Literal["none", "read", "change"] | None = None
    others: Literal["none", "read", "change"] | None = None


class AgentToolRequest(BaseModel):
    # One tool the agent has, and the person's Siempre (allow), Preguntar (ask) or Nunca (deny) for it; null gives it back
    # to the agent's own grants and autonomy.
    tool: str
    permission: Literal["allow", "ask", "deny"] | None = None


class AgentGiveRequest(BaseModel):
    # One thing given one by one (a skill by its name, a connector by its name): on gives it, off takes it away, null
    # leaves it to the agent's choice for every other one. [others] alone sets that choice.
    name: str | None = None
    on: bool | None = None
    others: bool | None = None


class AppRequest(BaseModel):
    template: str
    params: dict[str, Any] = {}
    widget: bool = False
    language: str | None = None


class EntryRequest(BaseModel):
    values: dict[str, Any]


class ParamsRequest(BaseModel):
    params: dict[str, Any]


class ToolCallRequest(BaseModel):
    args: dict[str, Any] = {}


class GrantRequest(BaseModel):
    tool: str
    permission: str | None = None  # allow or deny; None forgets the answer


class CopyRequest(BaseModel):
    data: bool | None = None  # whether its records come too; None follows app_copy_data
    language: str | None = None  # the language of the copy's name; None, the app's


class AppStateRequest(BaseModel):
    paused: bool | None = None
    widget: bool | None = None


class DeclineRequest(BaseModel):
    template: str
    params: dict[str, Any] = {}


class TermsRequest(BaseModel):
    # Present with `days: null` means no end; left out means the term stays as it is.
    days: int | None = None
    autonomy: str | None = None


class SettingChange(BaseModel):
    # null gives the setting back to the server's own value (medra.toml, or its default).
    value: Any = None


class PreferenceChange(BaseModel):
    # null or empty forgets the person's value: what was learned, or the default, counts again.
    value: str | None = None


class ModelChoice(BaseModel):
    # null goes back to the role's default.
    model: str | None = None


# Kept for the evals and scripts that read the shipped agents.
load_agents = load_templates


def create_app(
    settings: Settings | None = None,
    provider_of: Callable[[Settings, str], ModelProvider] = provider_for,
    check: Check | None = None,
    tools: dict[str, ToolEntry] | None = None,
    finder: ImageFinder | None = None,
    forecast: Forecast | None = None,
) -> FastAPI:
    settings = settings or load_settings()
    # What the person changed from the phone's Advanced section goes over medra.toml before anything reads the settings.
    overrides = Overrides(settings)
    for name in overrides.apply_stored():
        log.info("setting changed from the phone: %s", name)
    check = check if check is not None else library_check(settings)
    apps = AppBook(settings)
    if settings.apps_enabled and settings.app_migrate_notes:
        # Apps made before each kept its own store had their data in a note: it is moved now, once (apps/migrate.py).
        for moved in migrate_all(apps):
            log.info("app data moved into its store: %s", moved)
        # The notes left behind from before the stores go, once, where their app's store holds them or the app is gone.
        for cleaned in clean_old_notes(apps):
            log.info("old app note: %s", cleaned)
    # What happens on the server that can wake an agent: the waker listens once it exists (medra/wake).
    signals = Signals()
    apps.signals = signals
    approvals = Approvals(settings.max_pending_approvals)
    runs = Runs(settings.conversations_dir, settings.prompts.server_error, settings.run_ping_seconds, approvals, provider_secrets(settings))
    # What agents send to the phone, and the optional push that tells it at once (medra/notify).
    notices = NoticeBook(settings)
    pusher = Pusher(settings)

    def conversation_exists(conversation: str) -> bool:
        try:
            return runs.exists(conversation)
        except RunError:
            return False

    # What Medra knows about the person: the notes, with their groups, readers and log (medra/memory). An app's own note is
    # its data, not memory, unless memory_show_app_notes.
    hidden = (lambda: set()) if settings.memory_show_app_notes else (lambda: {str(r["note"]) for r in apps.listing() if r.get("note")})
    memory = MemoryBook.of(settings, hidden)
    # Once: every note's lines take their origin and validity, after a copy of the memory folder goes to `before-v2/`.
    try:
        if touched := memory.upgrade():
            log.error("bringing the notes' memory up to version 2 changed the text of: %s", ", ".join(touched))
    except OSError:
        log.exception("the notes' memory could not be brought up to version 2; each note is when it is next read")

    # The changes the server itself causes in Home Assistant, so a routine's own call never starts a routine (wake/home.py).
    home_echo = EchoBook(settings.routines.home.echo_keep, lambda url: same_place(the_connection(settings), url))
    if tools is None:
        tools = build_tools(settings, apps, signals, provider_of=provider_of, notices=notices, pusher=pusher, conversation_exists=conversation_exists, memory=memory, heard=home_echo.heard)
    book = AgentBook(settings, tools=tools)
    if settings.apps_enabled:
        # Reach and the apps' answers for changes from before levels become each agent's level in each app, once.
        if book.access.migrate(book.mine(), apps):
            log.info("moved access to apps into levels per agent")
    # A grant for one of the person's hosts names its port now (net_rule.place_of): an agent's grant from before moves to
    # the one connection on that host, once. An app's grants stay: it only ever declared https hosts on 443.
    for moved in book.move_grants(lambda names: grant_moves(names, HostBook(settings.connectors_dir).all())):
        log.info("a grant now names its port: %s", moved)
    # Outside services that bring tools over MCP: they join the same registry once they connect (medra/connectors.py).
    connectors = Connectors(settings, tools)
    connectors.mine = book.mine
    if SUGGEST not in tools:
        # An agent can offer a connector from the catalog with a card; the person adds it (or not) on the phone.
        tools[SUGGEST] = connectors.suggest_tool()
    # Which model each role uses: the person's choice, or the role's default (roles.py). A turn gets a route of models.
    roles = ModelRoles(settings, book.get, lambda: [a for a in book.templates if book.get(a) is not None])
    if DELEGATE not in tools:
        # Agents hand tasks to each other through the same registry, so an agent asked for help works with its own tools,
        # grants, connectors, profile and model route, as when the person talks to it (harness/delegation.py).
        tools.update({e.tool.name: e for e in delegation_tools(settings, book, tools, lambda agent: roles.route(provider_of, f"agent:{agent.id}", agent))})
    # The system changing its own pieces under the person's setting: agents, their instructions, skills (medra/adapt).
    changes = ChangeBook(settings, book)
    for entry in change_tools(changes):
        tools.setdefault(entry.tool.name, entry)
    finder = finder or (ImageFinder(settings) if settings.image_find_enabled else None)
    # Every conversation gets a title in the background from its first message (harness/titles.py).
    titles = Titles(settings, runs, lambda model: roles.route(provider_of, "titler"))
    releases = Releases(settings.app_release_apk, settings.app_release_info, settings.app_release_notes_dir, settings.app_release_notes_items)
    token = auth_token(settings)
    devices = devices_of(settings)
    open_server = not settings.auth_required and token is None
    # Medra's own MCP server, where a paired coding agent builds apps with the app maker's tools (medra/mcp_server.py).
    outside = McpServer(settings, apps, devices, library_reader(settings), set(tools)) if settings.apps_enabled else None
    running = 0
    proactive_lock = asyncio.Lock()
    last_refresh: float | None = None
    last_app_refresh: dict[str, float] = {}
    forecast = forecast or forecaster(settings.tool_timeout_seconds)
    live = LiveApps(
        settings,
        apps,
        forecast,
        lambda: book.get(settings.app_live_agent),
        lambda agent: roles.route(provider_of, "app_live", agent),
        tools,
        check,
        signals,
    )

    routines = RoutineBook(settings)
    # A routine edit (what a routine that fills an app writes) is a change like any other (adapt/).
    changes.routines = routines
    changes.apps = apps

    def step_permission(agent_id: str, entry: ToolEntry, args: dict[str, Any]) -> Permission:
        """What a routine's step may do for [agent_id] now, by the one rule for every call (decide_entry)."""
        agent = book.get(agent_id)
        if agent is None:
            return Permission.DENY
        return decide_entry(with_bundles(agent, tools), entry, args)

    # A routine's steps are checked against the registry and the agent's permissions when it is saved (medra/steps.py).
    routines.tools = lambda: tools
    routines.permission = step_permission
    # An agent proposes a routine of steps; only the person turns it on (wake/propose.py).
    # The templates a routine is set up from, with typed slots (wake/templates.py): from the ideas, from words, and from a
    # repeat Medra noticed.
    templates = Templates(settings)
    for entry in propose_tools(routines, templates):
        tools.setdefault(entry.tool.name, entry)
    hosts = HostBook(settings.connectors_dir)

    def routine_plan(routine: Routine, language: str | None) -> dict[str, Any] | None:
        """The plan card of a routine with steps (wake/plan.py), each step in its tool's own words in [language]."""
        lang = language or settings.language

        def connection_of(url: str) -> str | None:
            # The person's name for it ("Home Assistant"), or its host's name: never a bare address (net_rule.shown_place).
            found = hosts.find(url)
            return shown_place(url, found) if found else None

        return plan_of(routine, tools, lambda entry, args: step_line(entry, json.dumps(args), settings, lang), connection_of, settings.steps.entity_args, settings.steps.plan_model_chars, settings, lang)
    step_runner = StepRunner(
        settings,
        lambda: tools,
        step_permission,
        # Nobody sends a language with a wake: a run's lines are in the phone's, as the last phone told the server.
        line=lambda entry, args: step_line(entry, json.dumps(args), settings, settings.language or morning_book.choice().get("language")),
    )

    def keeper(turn: dict[str, Any]) -> Callable[..., None]:
        """What a turn tells each time it waits for a permission: kept next to its log, so a restart goes on from there
        (harness/resume.py). [turn] says whose turn it is, to make it again."""

        def keep(question: str | None = None, **state: Any) -> None:
            scope = CURRENT.get()
            if scope is None:
                return
            try:
                if question is None:
                    runs.clear_checkpoint(scope.conversation)
                else:
                    runs.checkpoint(scope.conversation, snapshot(run=scope.run, question=question, turn=turn, **state))
            except Exception:  # keeping a checkpoint must never break the turn
                log.exception("keeping where the run waits failed")

        return keep

    async def go_on(conversation: str, saved: dict[str, Any]) -> None:
        """Goes on with a run a restart cut while it waited for the person: the same run, the same question waiting again."""
        if not usable(saved):
            raise RunError("the checkpoint cannot be read")
        turn = saved["turn"]
        agent = book.get(turn.get("agent") or "")
        if agent is None:
            raise RunError("that agent is not the person's", 404)
        agent = with_team(agent, book, settings)
        routine = turn.get("kind") == "routine"
        if not routine and turn.get("app"):
            agent = with_app(agent, apps, turn["app"])
        agent = with_attachments(agent, settings, runs.folder, conversation)
        provider = roles.route(provider_of, "routines" if routine else f"agent:{agent.id}", agent)
        patient = settings.model_copy(update={"approval_seconds": settings.run_approval_seconds})
        keep = keeper(turn)

        async def events():
            async for event in run_turn(agent, patient, provider, [], "", check, turn.get("locale"), tools, approvals, role="routines" if routine else None, resume=saved, checkpoint=keep):
                if event.type == "done":
                    book.remember(agent.id, event.text)
                yield event.type, event.text

        def ended() -> None:
            book.finished(agent.id)
            if routine:
                waker.resumed_end(conversation, saved["run"])
            else:
                signals.emit("conversation_ended", agent=agent.id, conversation=conversation)

        book.started(agent.id)
        try:
            await runs.resume(conversation, saved["run"], events, on_end=ended)
        except RunError:
            book.finished(agent.id)
            raise

    def active(agent_id: str) -> bool:
        agent = book.get(agent_id)
        return agent is not None and agent.state is not AgentState.PAUSED

    async def begin(routine: Routine, message: str, ended: Callable[[], None]) -> str:
        """A routine's turn: the same run as one the person starts (POST /runs), in the routine's own conversation, with
        the agent's autonomy, so a question waits for the person as any turn's does."""
        agent = book.get(routine.agent)
        if agent is None:
            raise RunError("that agent is not the person's", 404)
        agent = with_team(agent, book, settings)
        if settings.max_concurrent_turns and running + runs.count() >= settings.max_concurrent_turns:
            raise RunError("too many conversations at once", 429)
        provider = roles.route(provider_of, "routines", agent)
        patient = settings.model_copy(update={"approval_seconds": settings.run_approval_seconds})
        # A routine that fills an app runs within the fill's own limits (apps/fills.py).
        limit = settings.fill.timeout_seconds if routine.fills else None
        if routine.fills:
            patient = patient.model_copy(update={"max_tool_rounds": settings.fill.max_rounds})
        # A routine's turn never has the routine tools: a run does not propose, run or read routines (wake/turn.py).
        agent = agent.model_copy(update={"tools": turn_tools(agent.tools, settings)})
        if PREPARING.get() is not None and "routine_prepare" in tools:
            # The model turn beside a routine's steps keeps its text for them (medra/steps.py), and only here.
            agent = agent.model_copy(update={"tools": [*agent.tools, "routine_prepare"], "grants": [*agent.grants, Grant(tool="routine_prepare", permission=Permission.ALLOW)]})
        scope = TURN.get()
        if scope is not None and scope.thinks and "routine_notes" in tools:
            # An agent that thinks about the person rewrites its routine's notes, and only in that routine's turn.
            agent = agent.model_copy(update={"tools": [*agent.tools, "routine_notes"], "grants": [*agent.grants, Grant(tool="routine_notes", permission=Permission.ALLOW)]})

        # Nobody sends a locale with a wake: the phone's language, as the last phone told the server, words its questions.
        locale = settings.language or morning_book.choice().get("language")
        keep = keeper({"kind": "routine", "agent": agent.id, "locale": locale})

        async def turn(history: list[Message], _: str):
            # The model is told why it woke, with this run's data; the log keeps the routine's own words, which the person
            # sees as the message. It is not sent the conversation's earlier turns: what it keeps between runs is in
            # [message] (wake/turn.py), so a routine that wakes often does not grow its cost with every run.
            async with asyncio.timeout(limit):
                async for event in run_turn(agent, patient, provider, [], message, check, locale, tools, approvals, role="routines", checkpoint=keep):
                    if event.type == "done" and not is_silent(event.text, settings):
                        book.remember(agent.id, event.text)
                    yield event.type, event.text

        def end() -> None:
            book.finished(agent.id)
            ended()

        book.started(agent.id)
        try:
            run, _ = await runs.start(routine.conversation, routine.prompt or "", turn, on_end=end, agent=agent.id)
        except RunError:
            book.finished(agent.id)
            raise
        return run.id

    waker = Waker(settings, routines, runs, begin, active, steps=step_runner)
    step_runner.now = waker.now
    # An app's part runs a routine by hand and reads its runs (medra.routines.run and .runs, tools/routines.py).
    tools.update({e.tool.name: e for e in routine_tools(settings, routines, waker)})
    # One gate decides every wake and every notice and logs each decision (wake/gate.py); the notices share the waker's.
    gate = waker.gate
    notices.gate = gate
    gate.notices = notices.rows

    def tool_writes(name: str) -> bool:
        entry = tools.get(name)
        return entry is not None and effect_of(entry.tool) is Effect.WRITE

    gate.writes = tool_writes
    # What each agent's runs wait on or ended in, for its state on the list (harness/agents.py).
    runs.listeners.append(book.heard)

    # Phone actions that wait for the phone (tools/phone_queue.py), and the notification while the person is away.
    phone_queue = PhoneQueue(settings, waker.now)

    async def phone_close(row: dict[str, Any], answer: dict[str, Any] | None, expired: bool) -> None:
        """Closes a queued action's question in its conversation's log: what the phone said, or that its time passed."""
        conversation, question = row.get("conversation"), row.get("id")
        if not conversation or not question or not conversation_exists(str(conversation)):
            return
        body = {"id": question, "kind": "phone", "allow": answer is not None, "answer": answer, "late": True, **({"expired": "expired"} if expired else {})}
        await runs.append(str(conversation), "answered", json.dumps(body, ensure_ascii=False), row.get("run"))

    async def phone_sweep() -> None:
        for row in phone_queue.sweep():
            await phone_close(row, None, True)

    async def phone_late(question_id: str, answer: dict[str, Any] | None) -> bool:
        """The phone's report on an action it did from the queue. False when no action waits under that id."""
        row = phone_queue.take(question_id)
        if row is None:
            return False
        expired = bool(row.get("expired"))
        await phone_close(row, None if expired else answer, expired)
        return not expired

    def phone_asked(conversation: str, event: dict) -> None:
        """A phone action's question (Preguntar) still unanswered after `phone_actions.answer_seconds` means the person is
        not looking: they get a notification that opens the conversation, where the question waits."""
        if event.get("type") != "ask":
            return
        try:
            data = json.loads(event.get("text") or "{}")
        except ValueError:
            return
        if not isinstance(data, dict) or data.get("runs") != "phone" or not data.get("id"):
            return

        def later() -> None:
            if approvals.waits(str(data["id"])):
                tell_away(settings, notices, pusher, ASKS, conversation, event.get("run"), book.whose(conversation), str(data.get("title") or ""), None, settings.language)

        try:
            asyncio.get_running_loop().call_later(settings.phone_actions.answer_seconds, later)
        except RuntimeError:
            return

    runs.listeners.append(phone_asked)
    signals.listener = waker.emit

    # What agents did while the person was away, for the home's block (wake/away.py).
    away_seen = Seen(settings, waker.now)
    gate.seen = away_seen

    def away_world(language: str | None) -> AwayWorld:
        # The home asks in the phone's language: what runs with nobody there (routines, the summary) is written in it.
        morning_book.heard(language)
        return AwayWorld(settings, waker, runs, routines, book, lambda c: titles.row(c).get("title"), away_words(settings, language), changes, language, learner.proposals, memory_view)

    # The morning summary (morning.py): today's card, made at the person's time, and one notification.
    morning_book = MorningBook(settings)

    def morning_agent():
        return book.get(settings.morning.agent) or book.templates.get(settings.morning.agent)

    def morning_tools(agent) -> dict[str, ToolEntry]:
        """What the summary may read: its listed tools and the connectors given to its agent, never a write, and only what
        the agent may use without asking (nobody is there to answer)."""
        given = with_bundles(agent, tools)
        out = {}
        for name, entry in available_to(given, tools).items():
            listed = name in settings.morning.tools or (settings.morning.connectors and bundle_of(entry) is not None)
            if listed and effect_of(entry.tool) is not Effect.WRITE and decide_entry(given, entry, {}) is Permission.ALLOW:
                out[name] = entry
        return out

    def weather_place() -> str | None:
        if settings.morning.place:
            return settings.morning.place
        for row in apps.listing() if settings.apps_enabled else []:
            if row.get("template") == "weather" and row.get("state") == "active":
                try:
                    place = apps.get(str(row["id"])).get("params", {}).get("place")
                except Exception:
                    continue
                if place:
                    return str(place)
        return None

    async def morning_facts() -> tuple[list[str], list[str]]:
        lines = await weather_facts(weather_place(), forecast)
        if settings.apps_enabled:
            lines += app_facts(apps)
        # Last night's sleep and a proposed alarm, only when the person turned on learning their sleep.
        lines += learner.morning_lines(waker.now().date())
        world = away_world(None)
        lines += agent_facts(assemble_away(gather_away(world), lambda e: False, settings.wake_away_max))
        agent = morning_agent()
        services = sorted({e.service for e in morning_tools(agent).values() if e.service}) if agent else []
        return lines, services

    async def morning_turn(instruction: str) -> tuple[str, list[str]]:
        agent = morning_agent()
        if agent is None:
            raise MorningError(f"no agent named {settings.morning.agent}", 404)
        # The summary is today's card when it is on, so it takes the day card's model.
        provider = roles.route(provider_of, "day_card", agent)
        return await quiet_turn(settings, agent, provider, instruction, morning_tools(agent), check, settings.morning.max_rounds, settings.morning.timeout_seconds, "the morning summary took too long", "day_card")

    def server_notify(agent_id: str, title: str, line: str, source: str, routine: str | None = None, opens: dict[str, Any] | None = None) -> dict[str, Any] | None:
        """One notification the server sends as [agent_id] (the morning summary, a failed sycophancy check), decided as any
        agent's (notify/book.py): the agent's grant for notify, the person's mute, the quiet hours and the daily cap.
        [source] says where it came from in the logs."""
        agent = book.get(agent_id)
        entry = tools.get("notify")
        if agent is None or entry is None:
            return None
        verdict = notices.decide(
            agent=agent.id,
            because=Because.SCHEDULE,
            enabled=settings.notify_enabled,
            has_agent=True,
            permission=decide(agent, entry.tool),
            approved=False,
            muted=notices.muted(agent.id),
            sent_today=notices.sent_today(agent.id),
            cap=notices.cap(agent.id),
            context={"routine": routine or source, "from": source},
        )
        row = notices.record(
            {
                "agent": agent.id,
                "title": clip(title, settings.notify_title_max_chars),
                "line": clip(line, settings.notify_line_max_chars),
                "opens": opens or {"kind": "home", "id": None},
                "importance": "normal",
                "conversation": None,
                "run": None,
                "routine": routine,
                "from": source,
                "outcome": "sent" if verdict.send else "held",
                "reason": str(verdict.reason),
                "decision": verdict.decision,
            }
        )
        if verdict.send:
            pusher.ping(notices.endpoints())
        return row

    def morning_notify(title: str, line: str) -> dict[str, Any] | None:
        return server_notify(settings.morning.agent, title, line, "morning")

    morning = MorningSummary(settings, morning_book, waker.now, morning_facts, morning_turn, lambda day, card: write_card(settings, day, card), lambda day: read_card(settings, day), morning_notify, waker.log.write, gate)

    # Apps that routines fill (apps/filling.py): the link, the guidance, the notification and opening the app.
    filling = Filling(settings, apps, routines, waker).attach()
    filling.notify = lambda routine, title, line, app_id: server_notify(routine.agent, title, line, "routine", routine.id, {"kind": "app", "id": app_id})

    async def weather_here() -> list[str]:
        return await weather_facts(weather_place(), forecast)

    async def apps_today() -> list[str]:
        return app_facts(apps) if settings.apps_enabled else []

    async def away_block() -> list[str]:
        return agent_facts(assemble_away(gather_away(away_world(None)), lambda e: False, settings.wake_away_max))

    async def calendar_today() -> list[str]:
        agent = morning_agent()
        return sorted({e.service for e in morning_tools(agent).values() if e.service}) if agent else []

    async def sleep_last_night() -> list[str]:
        return learner.morning_lines(waker.now().date())

    # What the home's default widgets read (apps/pieces.py): the person's agents and their latest conversations.
    apps.sources["agents"] = lambda: [
        {"id": r["id"], "name": r["name"], "icon": r["icon"], "state": r.get("state"), "state_text": r.get("role") or ""}
        for r in book.listing(settings.language or morning_book.choice().get("language"))
        if r.get("hired")
    ]
    apps.sources["recent"] = lambda: titles.listing(settings.home.recent_max)
    home_defaults = HomeDefaults(settings, apps, routines)
    # The morning summary moved to a routine that fills "Tu día", once (apps/migrate_morning.py); until it is, the home's
    # defaults make no second "Tu día".
    morning_move = MorningMove(settings, apps, routines, home_defaults, morning_book)
    home_defaults.hold_day = lambda: morning.on() and not morning_move.done().get("finished")
    # A routine made from an idea names the app it fills as home:day or new:<name> (wake/templates.py, filled_app).
    routines.resolve_fills = lambda said: home_defaults.fills_for(said, settings.language or morning_book.choice().get("language"))

    # What a routine's `reads` read (wake/reads.py): the morning summary's facts, now any routine's.
    waker.reads = lambda: ReadWorld({"weather_here": weather_here, "apps_today": apps_today, "away_block": away_block, "calendar_today": calendar_today, "sleep_last_night": sleep_last_night})

    # Learning from the person through permissions (medra/learning): signals in, learners, "Lo que sé de ti", offers.
    learner = Learner(settings, SignalStore(settings, waker.now), FactBook(settings, waker.now), memory, waker.now, waker.log.write, gate)
    gate.signals = learner.store
    # The learned form (medra/form.py): `reading` signals and what the person does about a notice move it, while form.on.
    learner.form = FormStore(settings, waker.now, learner.store)
    gate.heard = learner.form.heard_notice
    # With form.compare on, some days use a fixed style instead, and the same signals are compared per arm (form_compare.py).
    learner.form_compare = learner.form.compare
    # Each finished conversation summed up at night, after the learners (memory/digest.py), on the `memory` role.
    learner.digests = Digests(settings, runs, settings.memory_digest.dir or memory.meta_dir / "episodes", lambda: roles.route(provider_of, "memory"), waker.now, gate)
    # A visit that just ended is said on the events hub, which wakes only the routines set to listen to it (visit_events.py).
    learner.signals = signals
    # With router.enabled, each notification kept is an event, sent to the agents it concerns (wake/router.py).
    # What the person's corrections taught it (wake/corrections.py) counts on the next event.
    router_memory = RouterMemory(settings, waker.now)
    router = Router(
        settings,
        lambda: candidates_of(settings, [a for a in (book.get(i) for i in book.mine()) if a is not None], router_memory),
        local_embedder(settings),
        asker(lambda: roles.route(provider_of, "router")),
        router_memory.used,
    )
    learner.notifications = Notifications(settings, router, routines.every, signals.emit, waker.now)
    # With learning.segments.refine on, the `memory` role labels again the segments the rules are unsure of.
    learner.segment_labeller = model_labeller(settings, lambda: roles.route(provider_of, "memory"))
    # From each summary, changes to the notes proposed to the person (memory/proposals.py), never written until accepted.
    learner.proposals = NoteProposals(
        settings,
        memory,
        learner.digests,
        lambda: roles.route(provider_of, "memory"),
        waker.now,
        gate,
        left_out=lambda: {learner.facts.note_name(learner.store.language())},
        note_written=lambda name: signals.emit("note_written", note=name),
        annotate=learner.form.annotate,
    )

    def sycophancy_answerer(agent_id: str) -> Answerer | None:
        agent = book.get(agent_id)
        if agent is None:
            return None
        role = f"agent:{agent.id}"
        return Answerer(agent.instructions, roles.route(provider_of, role, agent), roles.model_for(role, agent) or "default")

    # From time to time, fixed questions with and without what the agents read about the person (medra/sycophancy.py).
    sycophancy = SycophancyCheck(
        settings,
        sycophancy_answerer,
        lambda: roles.route(provider_of, "memory"),
        waker.now,
        blocks={"profile": lambda role: profile_prompt(settings, role), "form": lambda role: form_prompt(settings, role), "notes": lambda role: notes_prompt(settings, role)},
        gate=gate,
        notify=lambda agent_id, title, line: server_notify(agent_id, title, line, "sycophancy"),
        language=learner.store.language,
    )
    learner.sycophancy = sycophancy
    # The Despertador (medra/alarm_clock.py): each evening tomorrow's wake time, kept; in this batch it never fires.
    alarm_clock = AlarmClock(settings, learner, waker.now)
    learner.alarm_clock = alarm_clock

    def repeat_allowed(kind: str) -> bool:
        """Whether the repeat detector may read [kind]: the server takes signals and the person allowed it; visits also
        come from the points when Medra finds places in them."""
        if not settings.learning.enabled:
            return False
        if kind == "location":
            return learner.store.kind_on("location") or learner.finds_visits()
        return learner.store.kind_on(kind)

    # Medra notices a repeat (wake/repeats.py) each night after the learners, over the signals the person allowed.
    repeats = RepeatDetector(settings, routines, templates, lambda since: learner.store.read("app_use", since), learner.routine_visits, repeat_allowed, waker.now)
    learner.repeats = repeats
    # A routine may start at the Despertador's hour or on the phone's calendar (wake/triggers.py), and what each trigger
    # needs is asked when it is activated (wake/admit.py).
    waker.sources.nights = alarm_clock.nights
    waker.sources.calendar = learner.calendar
    # The triggers the phone notices (wake/watch.py): what it watches, what it sends at once, and the Android permissions it
    # last reported, which admit reads.
    phone_triggers = PhoneTriggers(settings, routines.every, lambda: known_places(learner.inferred, settings, waker.now().date()), waker.fire, waker.now)
    # A routine's steps on the phone (wake/phone_steps.py): sent with a push, fetched, done and read back by the phone, and
    # the settings they changed put back when a trigger that lasts ends.
    def pushed() -> bool:
        return any(accepted(e, settings.notify_push_server) for e in notices.endpoints().values())

    def calendar_now(routine: Routine) -> bool:
        """Whether an event a held calendar trigger of [routine] names is on now (one that began yesterday too)."""
        now = waker.now()
        return calendar_ongoing(routine, learner.calendar(now.date() - timedelta(days=1), now.date()), now)

    phone_steps = PhoneSteps(
        settings,
        waker.now,
        ping=lambda: pusher.ping(notices.endpoints()),
        pushed=pushed,
        holding=lambda rid: phone_triggers.holds(rid) or any(r.id == rid and calendar_now(r) for r in routines.every()),
        tapped=waker.steps.store.keep_tap,
    )
    waker.steps.phone = phone_steps.run
    phone_triggers.on_end = phone_steps.ended
    # The routines whose parts are all on the phone or a time run there by themselves, from a copy (wake/phone_plan.py):
    # the server runs none the phone holds, and writes the runs the phone sends back to the wake log.
    phone_plan = PhonePlan(settings, waker, routines.every, lambda: known_places(learner.inferred, settings, waker.now().date()), active)
    waker.on_phone = phone_plan.owns
    phone_triggers.owned = phone_plan.owns
    routines.access = access(settings, learner.store.kind_on, lambda: the_connection(settings) is not None, phone_triggers.grants.has, pushed)
    # What a routine checks before it runs and what its read steps read (wake/facts.py), from what the server has.
    waker.facts = FactReader(settings, waker.now, calendar=learner.calendar, calendar_fresh=alarm_clock.calendar_fresh, forecast=forecast, wakes=waker.log.rows)

    def tell_unknown(routine: Routine, facts: list[str]) -> None:
        """The one way a person hears that a routine could not read a fact: one notice, as the routine's agent."""
        w = words_of(settings, settings.language or morning_book.choice().get("language"))
        named = w["guard.and"].join(w.get(f"fact.{f}", f) for f in facts)
        server_notify(routine.agent, w["unknown.title"].format(name=routine.name), w["unknown.line"].format(facts=named), "routine")

    waker.tell = tell_unknown

    def tell_failing(routine: Routine, count: int, error: str) -> None:
        """A routine that failed `routines.fail_streak` times in a row: one notice, as the routine's agent."""
        w = words_of(settings, settings.language or morning_book.choice().get("language"))
        server_notify(routine.agent, w["failing.title"].format(name=routine.name, count=count), w["failing.line"].format(error=error), "routine")

    def tell_missing(routine: Routine, needs: list[str]) -> None:
        """A routine that paused itself because what it needs stayed missing: one notice, saying what."""
        w = words_of(settings, settings.language or morning_book.choice().get("language"))
        named = "; ".join(w.get(f"need.{n}", n) for n in needs)
        line = w["missing.paused"].format(hours=f"{settings.routines.missing_hold_hours:g}", needs=named)
        server_notify(routine.agent, w["missing.title"].format(name=routine.name), line, "routine")

    waker.tell_failing = tell_failing
    waker.tell_missing = tell_missing
    # When tonight's alarm changes (a new evening, a check marking it), the phone is told to read it again.
    alarm_clock.on_change = lambda: pusher.ping(notices.endpoints())
    # The Despertador app reads the plan through its view (apps/alarm.py) and changes the next morning with alarm_clock_set.
    apps.sources["alarm_clock"] = alarm_clock.app_view
    tools.update({e.tool.name: e for e in alarm_clock_tools(alarm_clock)})
    # A copy of the data folder each night, kept on the server (medra/backup.py).
    backups = Backups(settings, waker.now)

    def forget_conversation(conversation: str) -> dict[str, int]:
        """The one place a deleted conversation takes with it what memory made of it: its summaries and the note proposals
        made from them."""
        return {"digests": learner.digests.forget(conversation), "proposals": learner.proposals.forget(conversation)}
    for entry in learning_tools(learner):
        tools.setdefault(entry.tool.name, entry)

    def hire_agent(template: str, days: int | None = None, apps_given: dict[str, str] | None = None, others: str | None = None):
        """Hires a template and gives it the routines it comes with (its manifest's `routines`)."""
        hired = book.hire(template, days, apps_given, others)
        for seed in hired.routines:
            try:
                routines.create(hired.id, routine_change(seed))
            except RoutineError:
                log.exception("a routine %s comes with could not be made", hired.id)
        return hired

    offer_world = OfferWorld(
        settings,
        learner,
        # The morning offer: Tu día filled by a morning routine (apps/home.py), or the summary while it is on.
        lambda: morning.on() or home_defaults.has_day_routine(),
        lambda: home_defaults.add_day_routine(settings.language or morning_book.choice().get("language")),
        lambda: book.get(settings.learning.adviser) is not None,
        lambda: settings.learning.adviser in book.templates,
        lambda: hire_agent(settings.learning.adviser),
        lambda: settings.memory_digest.on,
        lambda: overrides.set("memory_digest.on", True),
    )

    async def prepare(day: date, fresh: bool = False) -> dict[str, object]:
        """The day card for [day], made if it is missing. Only one run at a time, so two requests do not pay twice. While the
        morning summary is on, today's card is the summary: nothing before its time, and made at once if its time passed
        and the scheduler has not made it yet. Once the summary was moved to "Tu día" (apps/migrate_morning.py), a phone that
        still asks for the day card gets today's fill of it as the card, and nothing before it is written."""
        if not morning.on() and morning_move.done().get("finished"):
            card = morning_move.today_card(day)
            if card is None:
                raise HTTPException(404, "today's Tu día is not written yet")
            return card
        if morning.on():
            found = morning.today()
            if found is not None and not fresh:
                return found
            if not fresh and (morning.waiting_for_time() or morning_book.made() == day.isoformat()):
                # Before its time there is no card for today; after a failed one, a new one waits for the person's refresh.
                raise HTTPException(404, "today's morning summary is not made yet")
            if not fresh and morning.past_its_morning():
                # Past `morning.until` the home's request never writes a morning summary: it would be one at night.
                raise HTTPException(404, "today's morning is over: its summary was not made in its time")
            try:
                return await morning.make({"kind": "manual" if fresh else "asked"}, again=fresh)
            except MorningError as error:
                raise HTTPException(error.status, str(error)) from error
        agent = book.get(settings.proactive_agent) or book.templates.get(settings.proactive_agent)
        if agent is None:
            raise HTTPException(404, f"no agent named {settings.proactive_agent}")
        async with proactive_lock:
            provider = roles.route(provider_of, "day_card", agent)
            try:
                return await prepare_day_card(settings, agent, provider, day, tools, check, force=fresh)
            except ProactiveError as error:
                raise HTTPException(503, str(error)) from error
            except Exception:
                log.exception("the day card failed")
                raise HTTPException(503, settings.prompts.server_error) from None

    @asynccontextmanager
    async def lifespan(_: FastAPI):
        tasks = []
        # The morning summary becomes a routine that fills "Tu día", once (apps/migrate_morning.py).
        if settings.apps_enabled:
            try:
                moved = morning_move.run(waker.now())
                if moved:
                    log.info("moved the morning summary to %s, filled by the routine %s, with %s past cards", moved["app"], moved["routine"], moved["cards"])
            except Exception:
                log.exception("moving the morning summary failed; it stays as it was and is tried again at the next start")
        # The home's default widgets, each made once (apps/home.py).
        if settings.apps_enabled and settings.home.defaults:
            try:
                home_defaults.ensure(settings.language or morning_book.choice().get("language"))
            except Exception:
                log.exception("making the home's default widgets failed")
        # Incognito conversations a phone could not delete when it closed them are deleted now (medra/incognito.py).
        try:
            swept = sweep_incognito(runs)
            if swept:
                log.info("deleted %d incognito conversations left from before", len(swept))
        except Exception:
            log.exception("deleting the incognito conversations left from before failed")
        # A run that waited for the person's yes when the server stopped goes on waiting (harness/resume.py); any other run
        # a restart cut, or a question it waited on, is closed and says why, so nothing waits forever unseen.
        for conversation, saved in runs.waiting():
            try:
                await go_on(conversation, saved)
                log.info("went on with the run of %s, which waits for the person", conversation)
            except Exception:
                log.exception("going on with the run of %s failed; it is closed instead", conversation)
        try:
            closed = await runs.recover(settings.prompts.run_interrupted)
            if closed:
                log.info("closed %d runs a restart cut: %s", len(closed), ", ".join(closed))
        except Exception:
            log.exception("closing the runs a restart cut failed")
        # The morning summary or the consolidation a restart cut is closed as interrupted, not run again (medra/schedule.py).
        try:
            cut = close_cut(waker.log.rows(), waker.log.write, waker.now())
            if cut:
                log.info("closed %d scheduled jobs a restart cut: %s", len(cut), ", ".join(cut))
        except Exception:
            log.exception("closing the scheduled jobs a restart cut failed")
        # A routine's steps a restart cut go on inside their window, or close and run their fallback (medra/steps.py).
        try:
            going = await waker.recover_steps()
            if going:
                log.info("went on with %d runs of steps a restart cut: %s", len(going), ", ".join(going))
        except Exception:
            log.exception("going on with the routines' steps a restart cut failed")
        if settings.morning.enabled:
            tasks.append(asyncio.create_task(morning.run()))
        if settings.learning.enabled:
            tasks.append(asyncio.create_task(learner.run()))
        if settings.proactive_enabled and settings.proactive_schedule:
            tasks.append(asyncio.create_task(run_schedule(settings, prepare)))
        if settings.apps_enabled and settings.app_refresh_schedule:
            tasks.append(asyncio.create_task(run_live_schedule(settings, live)))
        if settings.apps_enabled:
            tasks.append(asyncio.create_task(filling.run()))
        if settings.wake_enabled:
            tasks.append(asyncio.create_task(waker.run()))
        # It looks each tick whether it is due, so turning it on from the phone needs no restart.
        tasks.append(asyncio.create_task(sycophancy.loop()))
        tasks.append(asyncio.create_task(alarm_clock.loop()))
        if settings.wake_enabled:
            # Listens to Home Assistant only while some active routine starts on a change at home (wake/home.py).
            tasks.append(asyncio.create_task(home_watch.run()))
            # Tells the phone through push when what it watches for the routines changes (wake/watch.py).
            tasks.append(asyncio.create_task(phone_triggers.run(lambda: pusher.ping(notices.endpoints()))))
            # A routine that lasts while a calendar event does puts its phone settings back when the event ends.
            tasks.append(asyncio.create_task(phone_steps.follow_calendar(routines.every, calendar_now)))
            # Tells the phone through push when its plan of phone-only routines changes (wake/phone_plan.py).
            tasks.append(asyncio.create_task(phone_plan.run(lambda: pusher.ping(notices.endpoints()))))
        tasks.append(asyncio.create_task(backups.loop()))
        # Conversations from before titles existed are named once, in the background, so startup never waits for the titler.
        tasks.append(asyncio.create_task(titles.backfill()))
        await connectors.start()
        # The MCP registry, the catalog's long tail, is read in the background and kept fresh (connector_registry.py).
        if settings.connector_registry_url:
            tasks.append(asyncio.create_task(connectors.directory.run()))
        try:
            async with outside.running() if outside is not None else nullcontext():
                yield
        finally:
            # The server is stopping (a deploy): a run cut now was not stopped by the person, so its log is left open for the
            # next start to go on with it or close it and say why.
            runs.closing = True
            for task in tasks:
                task.cancel()
            await connectors.stop()

    app = FastAPI(title="Medra", lifespan=lifespan)
    app.state.runs = runs
    app.state.titles = titles
    app.state.notices = notices
    app.state.pusher = pusher
    app.state.connectors = connectors
    if outside is not None:
        app.state.mcp = outside
        app.router.routes.append(Route(settings.mcp_server.path, endpoint=outside, methods=["GET", "POST", "DELETE"]))

    async def authorize(request: Request) -> None:
        """A paired device's token, or the admin token, lets a request in. Only a development server is open."""
        request.state.device = None
        given = request.headers.get("authorization", "")
        scheme, _, value = given.partition(" ")
        value = value.strip() if scheme.lower() == "bearer" else ""
        if value and token is not None and hmac.compare_digest(value.encode(), token.encode()):
            return
        if value:
            device = devices.find(value)
            # An outside agent's token is let in only at the MCP endpoint (medra/mcp_server.py), never here.
            if device is not None and device.kind == PHONE:
                request.state.device = device
                return
        if open_server:
            return
        raise HTTPException(401, "missing or wrong token", headers={"WWW-Authenticate": "Bearer"})

    def check_size(request: ChatRequest) -> None:
        history_chars = sum(len(m.get("content") or "") for m in request.history)
        if (
            len(request.message) > settings.max_message_chars
            or len(request.history) > settings.max_history_messages
            or history_chars > settings.max_history_chars
        ):
            raise HTTPException(413, "the request is too large")

    def refuse(error: AgentError, status: int = 409) -> HTTPException:
        return HTTPException(status, str(error))

    def routine_step_line(step: Step, lang: str | None) -> str:
        """One step of a routine in its tool's own words, in [lang] or the phone's language (steps.said_of)."""
        language = lang or settings.language or morning_book.choice().get("language")
        return said_of(step, tools.get(step.tool or "") if step.tool else None, lambda entry, args: step_line(entry, json.dumps(args), settings, language), language, settings)

    add_watch_routes(app, phone_triggers, authorize)
    add_phone_step_routes(app, phone_steps, authorize)
    add_phone_plan_routes(app, phone_plan, authorize)
    add_wake_routes(app, waker, routines, book, authorize, plan=routine_plan, step_line=routine_step_line, templates=templates, repeats=repeats)
    add_router_routes(app, waker, router, router_memory, book, authorize)
    add_away_routes(app, away_world, away_seen, authorize)
    add_change_routes(app, changes, authorize)
    add_learning_routes(app, learner, offer_world, authorize, overrides)
    add_sycophancy_routes(app, sycophancy, authorize)
    add_alarm_clock_routes(app, alarm_clock, authorize)
    add_data_routes(app, settings, backups, authorize)
    add_form_compare_routes(app, learner.form_compare, authorize)
    add_notify_routes(app, notices, book, routines, waker, apps, authorize, morning)

    @app.get("/morning", dependencies=[Depends(authorize)])
    async def morning_state(lang: str | None = None) -> dict[str, Any]:
        """The morning summary: on, its time, whether it notifies, when it is made next (after the quiet hours) and whether
        today's is made. The phone's language is kept, so the summary is written in it."""
        morning_book.heard(lang)
        return morning.state(lang)

    @app.post("/morning", dependencies=[Depends(authorize)])
    async def morning_choose(body: dict[str, Any] = Body(...), lang: str | None = None) -> dict[str, Any]:
        """`{"on", "at", "notify"}`, any of them: the person's choice, answered as read back."""
        if not settings.morning.enabled:
            raise HTTPException(404, "the morning summary is turned off on this server")
        try:
            morning_book.choose({k: body.get(k) for k in ("on", "at", "notify")})
        except MorningError as error:
            raise HTTPException(error.status, str(error)) from error
        return morning.state(lang)

    if settings.morning.debug_trigger:

        @app.post("/debug/morning", dependencies=[Depends(authorize)])
        async def morning_now() -> dict[str, Any]:
            """Makes today's summary now, whatever the time, for trying it out (`morning.debug_trigger`)."""
            try:
                return await morning.make({"kind": "manual"}, again=True)
            except MorningError as error:
                raise HTTPException(error.status, str(error)) from error
    add_connector_routes(app, connectors, book, authorize)
    add_network_routes(app, settings, authorize)
    home = Home(settings)
    add_home_assistant_routes(app, home, authorize, connectors)

    def template_context() -> dict[str, Any]:
        """Where the person's Home Assistant is, for a template that calls it (wake/templates.py)."""
        c = the_connection(settings)
        return {"home_assistant_url": f"{c.scheme}://{home_host(c.host)}:{c.port}"} if c is not None else {}

    async def template_known() -> dict[str, Any]:
        """What a template's slot is checked against now: Home Assistant's entities when it is connected, and the person's
        places when Medra knows any."""
        out: dict[str, Any] = {}
        if the_connection(settings) is not None:
            try:
                out["device"] = await home.entities([])
            except Exception:
                pass
        places = [p["name"] for p in known_places(learner.inferred, settings, waker.now().date())]
        if places:
            out["place"] = places
        if settings.apps_enabled:
            out["filled_app"] = [a.id for a in apps.filled_apps()]
        return out

    templates.context = template_context
    templates.known = template_known
    # A routine may start on a change at home and check the home's facts (wake/home.py), through the same connection.
    home_watch = HomeWatch(settings, routines.every, waker.fire, waker.now, home_echo, connect=connector(settings), connected=lambda: the_connection(settings) is not None)
    # "Probar con lo último" finds the last change at home or on the phone that started a routine, whichever came later.
    waker.heard_last = lambda routine: max((x for x in (home_watch.last_for(routine), phone_triggers.last_for(routine)) if x is not None), key=lambda x: x[0], default=None)
    if waker.facts is not None:
        waker.facts.home = HomeFacts(home_watch, home.states)
    # The person's own figures as apps (apps/panel.py): the panel apps and GET /panel/{view} read through the same sources.
    live.panel = PanelSources(settings, learner.inferred, home, connectors, tools, waker.now)
    add_panel_routes(app, live.panel, lambda: apps.templates, authorize)
    add_memory_routes(app, memory, book, settings, signals, authorize)

    @app.get("/health")
    async def health() -> dict[str, bool]:
        """A cheap answer for the app to tell whether the server is there. It says nothing else, so it needs no token."""
        return {"ok": True}

    @app.post("/pair")
    async def pair(request: PairRequest) -> dict[str, object]:
        """Trades a one-time code from `python -m medra.pair` for this device's own token. The code works once."""
        try:
            device, device_token = devices.pair(request.code, request.device_name)
        except PairingRefused as error:
            raise HTTPException(403, str(error)) from error
        return {"token": device_token, "device": device.public()}

    @app.get("/devices", dependencies=[Depends(authorize)])
    async def list_devices() -> list[dict[str, object]]:
        return [d.public() for d in devices.all()]

    @app.get("/devices/me", dependencies=[Depends(authorize)])
    async def this_device(request: Request) -> dict[str, object]:
        """The device the token belongs to, and the data epoch. The app asks this to tell whether its token is still let in,
        and whether the server forgot everything since it last asked (the epoch changed)."""
        device = request.state.device
        return {**(device.public() if device is not None else {"id": None}), "data_epoch": data_epoch(settings)}

    @app.delete("/devices/me", dependencies=[Depends(authorize)])
    async def unpair(request: Request) -> dict[str, bool]:
        """The device forgets this server: its token stops working."""
        device = request.state.device
        return {"ok": device is not None and devices.revoke(device.id)}

    @app.post("/devices/agents", dependencies=[Depends(authorize)])
    async def add_agent_client(body: AgentClientRequest) -> dict[str, object]:
        """Pairs an outside coding agent for the MCP endpoint: its own token, shown once, and its grants (by default
        mcp_server.grants). It is listed and removed with the phones."""
        agent, agent_token = devices.add_agent(body.name, list(body.grants if body.grants is not None else settings.mcp_server.grants))
        return {"token": agent_token, "device": agent.public(), "path": settings.mcp_server.path, "on": settings.mcp_server.on}

    @app.delete("/devices/{device_id}", dependencies=[Depends(authorize)])
    async def revoke_device(device_id: str) -> dict[str, bool]:
        if not devices.revoke(device_id):
            raise HTTPException(404, "no such device")
        return {"ok": True}

    @app.get("/models", dependencies=[Depends(authorize)])
    async def list_models() -> dict[str, object]:
        """The models configured here (never a key) and each role with the model it uses, its default and its fallbacks."""
        return {"models": roles.models(), "roles": roles.rows()}

    @app.post("/models/roles/{role}", dependencies=[Depends(authorize)])
    async def choose_model(role: str, request: ModelChoice) -> dict[str, object]:
        """The person's model for one role, or null to go back to its default. Answers with the role as the server now reads it."""
        try:
            return roles.choose(role, request.model)
        except KeyError:
            raise HTTPException(404, "no such role") from None
        except ValueError:
            raise HTTPException(400, "no such model") from None

    @app.get("/settings", dependencies=[Depends(authorize)])
    async def get_settings(lang: str | None = None) -> dict[str, object]:
        """Every server setting with its description, kind and value, and whether the phone may change it (`editable`) or
        why not (`reason`). A secret is listed without its value, and secrets inside a value are masked."""
        return {"settings": overrides.rows(lang)}

    @app.post("/settings/{name}", dependencies=[Depends(authorize)])
    async def change_setting(name: str, request: SettingChange, lang: str | None = None) -> dict[str, object]:
        """The person's value for one setting the phone may change, or null to give it back to the server's own. Applied at
        once and kept over medra.toml; answers with the setting as read back from the file and the live settings."""
        try:
            return {"setting": overrides.set(name, request.value, lang)}
        except OverrideError as error:
            raise HTTPException(error.status, str(error)) from None

    profile = Profile(settings)

    def told(lang: str | None = None) -> str:
        """What the agents read of the profile now: the core agent's part of the prompt, from the one function, in the
        language of the phone that asks."""
        return profile_prompt(settings, f"agent:{settings.core_agent}", lang)

    def profile_failed(error: ProfileError) -> HTTPException:
        return HTTPException(error.status, str(error))

    @app.get("/profile", dependencies=[Depends(authorize)])
    async def get_profile(lang: str | None = None) -> dict[str, object]:
        """The person's profile: each preference with its value, where it came from (`person`, `learned`, `default`), how
        sure and when it changed; what is proposed to them; and `prompt`, what the agents read of it."""
        return {"preferences": profile.rows(), "proposals": profile.proposals(), "prompt": told(lang)}

    @app.post("/profile/preferences/{pref_id}", dependencies=[Depends(authorize)])
    async def set_preference(pref_id: str, request: PreferenceChange, lang: str | None = None) -> dict[str, object]:
        """The person's value for one preference, or null to forget it. Answers with it as the server read it back."""
        try:
            row = profile.set(pref_id, request.value)
        except ProfileError as error:
            raise profile_failed(error) from None
        return {"preference": row, "prompt": told(lang)}

    @app.post("/profile/proposals/{proposal_id}/{answer}", dependencies=[Depends(authorize)])
    async def decide_proposal(proposal_id: str, answer: str, lang: str | None = None) -> dict[str, object]:
        """The person accepts or dismisses something learned about them before it applies."""
        if answer not in ("accept", "dismiss"):
            raise HTTPException(404, "no such answer")
        try:
            decided = profile.decide(proposal_id, answer == "accept")
        except ProfileError as error:
            raise profile_failed(error) from None
        return {**decided, "prompt": told(lang)}

    # One view of everything Medra knows about the person: facts, preferences, note lines and proposals, with origins.
    def facts_changed(lang: str | None) -> None:
        learner.store.heard(lang)
        learner.facts.sync_note(memory, learner.store.language())

    memory_view = MemoryView(
        settings,
        memory,
        learner.facts,
        profile,
        language=lambda lang: lang or learner.store.language(),
        facts_changed=facts_changed,
        note_written=lambda name: signals.emit("note_written", note=name),
        proposals=learner.proposals,
        inferred=learner.inferred,
        form=learner.form,
    )
    add_memory_view_routes(app, memory_view, settings, authorize)
    add_proposal_routes(app, memory_view, learner.proposals, authorize)

    @app.get("/agents", dependencies=[Depends(authorize)])
    async def list_agents(lang: str | None = None) -> list[dict[str, object]]:
        """The agents the person has, and the ones they could hire, each with whether the person muted its notifications.
        `lang` is the phone's language, for the words of each role."""
        muted = notices.muted_agents()
        return [{**row, "muted": row["id"] in muted, "connections": connectors.of_agent(str(row["id"])) if row["hired"] else None} for row in book.listing(lang)]

    @app.post("/agents/hire", dependencies=[Depends(authorize)])
    async def hire(request: HireRequest) -> dict[str, object]:
        try:
            hired = hire_agent(request.template, request.days, known_apps(request.apps), request.others)
        except AgentError as error:
            raise refuse(error) from error
        return {"id": hired.id, "ends": hired.ends.isoformat() if hired.ends else None}

    @app.post("/agents/{agent_id}/terms", dependencies=[Depends(authorize)])
    async def change_terms(agent_id: str, request: TermsRequest) -> dict[str, object]:
        """Changes a hire's term and autonomy in place. A term counts again from today. (A POST, because the phone's HTTP client has no PATCH.)"""
        try:
            changed = book.terms(agent_id, request.days, request.autonomy, change_term="days" in request.model_fields_set)
        except AgentError as error:
            raise refuse(error) from error
        return {"id": changed.id, "ends": changed.ends.isoformat() if changed.ends else None, "autonomy": book.mode(changed)}

    def known_apps(wanted: dict[str, str] | list[str] | None) -> dict[str, str] | None:
        """[wanted] as levels by app id, each app one the person has; a list of ids starts at hired_agent_given_level.
        An unknown app is a 404."""
        if wanted is None:
            return None
        given = {a: settings.hired_agent_given_level for a in wanted} if isinstance(wanted, list) else dict(wanted)
        try:
            return {apps.instance(a).id: level for a, level in given.items()}
        except AppsError as error:
            raise app_failed(error) from error

    @app.post("/agents/{agent_id}/apps", dependencies=[Depends(authorize)])
    async def agent_app(agent_id: str, request: AgentAppRequest) -> dict[str, object]:
        """The agent's level in one app, its level taken away (a null level), or its level in every other app
        (`others`). Answers with the agent's levels as they are read back, so the phone shows what the server will use."""
        if request.app is None:
            if request.others is None:
                raise HTTPException(422, "say an app, or others")
            try:
                agent = book.set_others(agent_id, request.others)
            except AgentError as error:
                raise refuse(error) from error
            assert agent.access is not None
            return {"id": agent_id, "app": None, "level": agent.access.others.value, "access": agent.access.model_dump(mode="json")}
        known = known_apps([request.app])
        assert known is not None
        app_id = next(iter(known))
        try:
            agent = book.set_level(agent_id, app_id, request.level)
        except AgentError as error:
            raise refuse(error) from error
        access = agent.access
        if access is None or (request.level is not None and access.level(app_id).value != request.level) or (request.level is None and app_id in access.levels):
            raise HTTPException(500, "the level was saved but the agent does not show it")
        return {"id": agent_id, "app": app_id, "level": access.level(app_id).value, "access": access.model_dump(mode="json")}

    @app.post("/agents/{agent_id}/skills", dependencies=[Depends(authorize)])
    async def agent_skill(agent_id: str, request: AgentGiveRequest) -> dict[str, object]:
        """Gives a skill to the agent, takes it away or leaves it to its choice for every other skill, or sets that
        choice. Kept in the agent's history like a change an agent makes; answers with its skills as read back."""
        try:
            if request.name is None:
                if request.others is None:
                    raise HTTPException(422, "say a skill, or others")
                skills = changes.set_skill_others(agent_id, request.others)
            else:
                skills = changes.set_skill(agent_id, request.name, request.on)
        except ChangeError as error:
            raise HTTPException(error.status, str(error)) from None
        return {"id": agent_id, "skills": skills}

    @app.post("/agents/{agent_id}/connections", dependencies=[Depends(authorize)])
    async def agent_connection(agent_id: str, request: AgentGiveRequest) -> dict[str, object]:
        """Gives a connector to the agent, takes it away or leaves it to its choice for every other connector, or sets
        that choice. Answers with the agent's connections as read back."""
        if book.get(agent_id) is None:
            raise HTTPException(404, "that agent is not yours")
        if request.name is None:
            if request.others is None:
                raise HTTPException(422, "say a connector, or others")
            try:
                connectors.access.set_other_connections(agent_id, request.others)
            except AccessError as error:
                raise HTTPException(500, str(error)) from None
        else:
            if request.name not in connectors.live:
                raise HTTPException(404, f"there is no connector called {request.name}")
            if not connectors.give(request.name, agent_id, request.on):
                raise HTTPException(500, "the choice was kept but the agent does not show it")
        return {"id": agent_id, "connections": connectors.of_agent(agent_id)}

    def tool_rows(agent_id: str) -> list[dict[str, object]]:
        """Each tool of the agent's that runs on the phone, with the permission a call of it gets now and whether that is
        the person's own choice (`chosen`) or comes from the agent's grants and autonomy."""
        agent = book.get(agent_id)
        if agent is None:
            raise HTTPException(404, "that agent is not yours")
        chosen = book.access.tool_choices(agent_id)
        rows: list[dict[str, object]] = []
        for name in agent.tools:
            entry = tools.get(name)
            meta = tool_meta(entry.tool) if entry else None
            if entry is None or meta is None or meta.runs is not ToolRuns.PHONE:
                continue
            rows.append({"tool": name, "title": entry.title_in(None), "titles": entry.titles or {}, "permission": decide_call(agent, entry.tool).value, "chosen": name in chosen})
        # Each app on the phone screen the person gave the agent (tools/screen.py), with their Siempre, Preguntar or Nunca.
        for name, permission in chosen.items():
            if name.startswith(SCREEN_KEY):
                rows.append({"tool": name, "app": name[len(SCREEN_KEY) :], "title": name[len(SCREEN_KEY) :], "titles": {}, "permission": permission.value, "chosen": True})
        return rows

    @app.get("/agents/{agent_id}/tools", dependencies=[Depends(authorize)])
    async def agent_tools(agent_id: str) -> dict[str, object]:
        """The agent's phone actions, each with Siempre, Preguntar or Nunca as a call of it gets it now."""
        return {"id": agent_id, "tools": tool_rows(agent_id)}

    @app.post("/agents/{agent_id}/tools", dependencies=[Depends(authorize)])
    async def agent_tool(agent_id: str, request: AgentToolRequest) -> dict[str, object]:
        """The person's Siempre, Preguntar or Nunca for one tool of the agent, or null to give it back. Answers with the
        tools as read back, and fails unless the tool now gets what was chosen."""
        try:
            agent = book.set_tool(agent_id, request.tool, request.permission)
        except AgentError as error:
            raise refuse(error) from error
        entry = tools.get(request.tool)
        if request.permission is not None and entry is not None and decide_call(agent, entry.tool).value != request.permission:
            raise HTTPException(500, "the choice was saved but the agent does not show it")
        if request.tool.startswith(SCREEN_KEY) and next((g.permission.value for g in agent.grants if g.tool == request.tool), None) != request.permission:
            raise HTTPException(500, "the choice was saved but the agent does not show it")
        return {"id": agent_id, "tools": tool_rows(agent_id)}

    @app.post("/agents/{agent_id}/{action}", dependencies=[Depends(authorize)])
    async def change_agent(agent_id: str, action: str) -> dict[str, bool]:
        """Pause, resume or let go of an agent the person hired."""
        if action not in ("pause", "resume", "release"):
            raise HTTPException(404, "no such action")
        try:
            {"pause": book.pause, "resume": book.resume, "release": book.release}[action](agent_id)
        except AgentError as error:
            raise refuse(error) from error
        if action == "release":
            routines.forget(agent_id)  # its routines go with the hire
        return {"ok": True}

    @app.get("/agents/{agent_id}", dependencies=[Depends(authorize)])
    async def agent_card(agent_id: str, lang: str | None = None) -> dict[str, str | None]:
        """What a client shows of an agent: its name, icon and role. Never its instructions."""
        agent = book.get(agent_id)
        if agent is None:
            raise HTTPException(404, f"no agent named {agent_id}")
        return {"id": agent.id, "name": agent.name, "icon": agent.icon, "role": book.role(agent, lang), "state": agent.state.value, "ends": agent.ends.isoformat() if agent.ends else None}

    def require_apps() -> None:
        if not settings.apps_enabled:
            raise HTTPException(404, "apps are turned off")

    def app_failed(error: AppsError) -> HTTPException:
        return HTTPException(error.status, str(error))

    @app.get("/app-templates", dependencies=[Depends(authorize)])
    async def app_templates(language: str | None = None) -> list[dict[str, object]]:
        """The templates an app can be made from, with the params each one takes and what it reads, keeps and unlocks, in `language` where they have it."""
        require_apps()
        return [t.listing(apps.language(language)) for t in apps.templates.values() if t.listed]

    @app.get("/apps", dependencies=[Depends(authorize)])
    async def list_apps() -> list[dict[str, object]]:
        """The person's apps, each with `kind: "app"` so a client can put them in one list with agents and skills."""
        require_apps()
        return apps.listing()

    @app.post("/apps", dependencies=[Depends(authorize)])
    async def make_app(request: AppRequest) -> dict[str, Any]:
        require_apps()
        try:
            return apps.create(request.template, request.params, request.widget, request.language)
        except AppsError as error:
            raise app_failed(error) from error

    @app.post("/apps/offers/decline", dependencies=[Depends(authorize)])
    async def decline_offer(request: DeclineRequest) -> dict[str, str]:
        """The person said Not now to an offer: it is remembered and not made again unless they ask for the app."""
        require_apps()
        try:
            return {"id": apps.decline(request.template, request.params)}
        except AppsError as error:
            raise app_failed(error) from error

    @app.get("/features", dependencies=[Depends(authorize)])
    async def get_features(lang: str | None = None) -> dict[str, Any]:
        """Every optional piece of Medra (medra/features.py): whether it is on now, the settings that turn it on with their
        words in the phone's language, the person's own switch, what it needs and what it sends outside while on."""
        now = features.Now(settings, learner.store.switches(), morning_book.choice()["on"])
        return {"features": features.listing(now, lambda name: overrides.row(name, lang))}

    @app.get("/capabilities", dependencies=[Depends(authorize)])
    async def get_capabilities(lang: str | None = None) -> dict[str, Any]:
        """What the phone can do with a small model of its own (medra/capabilities.py): each one's bridge call, agent
        action and grant key, whether the person turned it on and how it works, and how a call fails."""
        return {"capabilities": capabilities.listing(settings, lang), "errors": sorted(capabilities.ERRORS)}

    @app.get("/apps/{app_id}", dependencies=[Depends(authorize)])
    async def get_app(app_id: str, seen: str | None = None) -> dict[str, Any]:
        """The app: its screen as a filled program, its widget's program if it has a widget, and its data as the note says it now.
        For an app routines fill, opening it counts as using it and may wake a routine set to fill it on open; with
        `seen=widget` (its widget was drawn) it only counts as used."""
        require_apps()
        try:
            filling.opened(app_id, wake=seen != "widget")
            return await live.get(app_id)
        except AppsError as error:
            raise app_failed(error) from error

    # --- widgets: every piece of the home, with an app behind it or not (apps/widgets.py, apps/home.py) -------------

    LOOK_KEYS = ("name", "columns", "rows", "background", "tap", "said")

    @app.get("/widgets", dependencies=[Depends(authorize)])
    async def list_widgets() -> dict[str, Any]:
        """Every widget the home can place, each as one row (`key` app/widget, its filled `program`, size, `background`,
        `tap`), the ones with no app of their own included; and `home`, the default widgets still there, in order and at
        their size, for a new home."""
        require_apps()
        return {"widgets": apps.every_widget(), "home": home_defaults.home()}

    @app.get("/widgets/{app_id}/{widget_id}", dependencies=[Depends(authorize)])
    async def get_widget(app_id: str, widget_id: str) -> dict[str, Any]:
        """One widget as it is now. Drawing it counts as the person seeing its app (`fill.pause_unopened_days`)."""
        require_apps()
        try:
            filling.opened(app_id, wake=False)
            found = next((w for w in apps.get(app_id)["widgets"] if w["id"] == widget_id), None)
        except AppsError as error:
            raise app_failed(error) from error
        if found is None:
            raise HTTPException(404, "there is no such widget")
        return found

    @app.post("/widgets", dependencies=[Depends(authorize)])
    async def make_widget(body: dict[str, Any] = Body(...)) -> dict[str, Any]:
        """A widget with no app of its own: `name`, `source` (none, greeting, ask, agents, recent), optionally `program`
        and its look (`columns`, `rows`, `background`, `tap`, `said`). Answers with it as an app, its widget in `widgets`."""
        require_apps()
        try:
            return apps.make_widget(str(body.get("source") or "none"), str(body.get("name") or "Widget"), body.get("lang"), {k: body[k] for k in LOOK_KEYS if k in body and k != "name"}, body.get("program"))
        except AppsError as error:
            raise app_failed(error) from error

    @app.post("/apps/{app_id}/widgets", dependencies=[Depends(authorize)])
    async def add_widget(app_id: str, body: dict[str, Any] = Body(...)) -> dict[str, Any]:
        """One more widget for an app: its `program` and look. Answers with the app as it is now."""
        require_apps()
        try:
            return apps.add_widget(app_id, str(body.get("program") or ""), {k: body[k] for k in LOOK_KEYS if k in body}, body.get("id"))
        except AppsError as error:
            raise app_failed(error) from error

    @app.post("/apps/{app_id}/widgets/{widget_id}", dependencies=[Depends(authorize)])
    async def change_widget(app_id: str, widget_id: str, body: dict[str, Any] = Body(...)) -> dict[str, Any]:
        """Changes one widget's look and, for any but the first (`main`), its program. Read back before it answers."""
        require_apps()
        try:
            return apps.change_widget(app_id, widget_id, {k: body[k] for k in LOOK_KEYS if k in body}, body.get("program"))
        except AppsError as error:
            raise app_failed(error) from error

    @app.delete("/apps/{app_id}/widgets/{widget_id}", dependencies=[Depends(authorize)])
    async def remove_widget(app_id: str, widget_id: str) -> dict[str, Any]:
        """Takes one widget away: `main` is turned off, any other goes. A widget with no app of its own goes whole."""
        require_apps()
        try:
            if apps.instance(app_id).standalone and widget_id == "main":
                apps.delete(app_id)
                return {"ok": True}
            return apps.remove_widget(app_id, widget_id)
        except AppsError as error:
            raise app_failed(error) from error

    @app.post("/apps/{app_id}/refresh", dependencies=[Depends(authorize)])
    async def refresh_app(app_id: str, outside: bool = False) -> dict[str, Any]:
        """Makes a live app's screen again now. A note app is returned as it is. Too soon after the last forced one is a 429.
        An app routines fill wakes the routine whose time is on now (apps/filling.py); past every one's time it answers
        409 with `reason: outside_window` and when it is written next, and with `outside=true` (the person said to write
        it about now) it wakes it anyway. The answer is the app, with `wake` the routine's wake row."""
        require_apps()
        try:
            if apps.is_filled(apps.instance(app_id)):
                try:
                    woke = await filling.by_hand(app_id, outside)
                except FillingError as error:
                    headers = {"Retry-After": str(error.facts["retry_after"])} if "retry_after" in error.facts else None
                    raise HTTPException(error.status, {"message": str(error), **error.facts}, headers=headers) from error
                return {**apps.get(app_id), "wake": woke}
        except AppsError as error:
            raise app_failed(error) from error
        now = time.monotonic()
        last = last_app_refresh.get(app_id)
        if last is not None and now - last < settings.app_refresh_min_seconds:
            wait = int(settings.app_refresh_min_seconds - (now - last)) + 1
            raise HTTPException(429, "the app was refreshed a moment ago", headers={"Retry-After": str(wait)})
        try:
            made = await live.refresh(app_id, force=True)
        except AppsError as error:
            raise app_failed(error) from error
        last_app_refresh[app_id] = now
        return made

    @app.post("/apps/{app_id}/entries", dependencies=[Depends(authorize)])
    async def add_entry(app_id: str, request: EntryRequest) -> dict[str, Any]:
        """Writes what the person logged as lines in the app's note, and returns the app as it is now."""
        require_apps()
        try:
            return apps.append(app_id, request.values)
        except AppsError as error:
            raise app_failed(error) from error

    @app.post("/apps/{app_id}/params", dependencies=[Depends(authorize)])
    async def app_params(app_id: str, request: ParamsRequest) -> dict[str, Any]:
        """Changes some params of an app (a goal, a unit), checked as when it is made. Its id, its note and its data stay."""
        require_apps()
        try:
            return apps.update(app_id, request.params, strict=True)
        except AppsError as error:
            raise app_failed(error) from error

    def reached(app_id: str, named: Any) -> str:
        """The app an app's call to app_data reaches: itself, unless the call names another of the person's apps by its
        id. Whether it may is the one rule's (apps/reach.py): only as its parts declare that app (app:<id> to read,
        app:<id>:write to change), and only once the person allowed that pair. A name that is no app's id reaches the
        app itself, as before."""
        if isinstance(named, str) and named and named != app_id:
            try:
                return apps.instance(named).id
            except AppsError:
                pass
        return app_id

    def app_tool(app_id: str, name: str, args: dict[str, Any]):
        """The tool an app's call names, the permission it needs, and the args it runs with. A call to net_fetch is decided
        by the host it reaches (network:<host>), so one Allow covers a direct request and one through the server; net_send
        by its write grant (network:<host>:write); routine_run and routine_runs by the routine (routine:<agent>/<id>)."""
        entry = tools.get(name)
        if entry is None or name.startswith(NETWORK):
            raise HTTPException(404, f"there is no tool called {name}")
        caller = apps.caller(app_id)
        if name == "app_data":
            args = {**args, "app": reached(app_id, args.get("app"))}
        if name == "routine_run":
            # The wake log says which app ran it; the part cannot say another.
            args = {**args, "app": app_id}
        key = scope_of(entry, args)
        if entry.scope is not None and key is None:
            raise HTTPException(400, f"{name} cannot tell what this call reaches; check its arguments")
        asked = network_tool(host_in(key)) if key and key.startswith(NETWORK) and not key.endswith(WRITE_GRANT) else entry.tool
        return entry, asked, key or name, decide_entry(caller, entry, args), args

    def host_in(key: str) -> str:
        """The host a network grant names: network:<host> and network:<host>:write are both <host>."""
        return key[len(NETWORK) :].removesuffix(WRITE_GRANT)

    def asked_title(wanted: str, entry: ToolEntry | None, asked: Any, language: str | None) -> str:
        """What a question about [wanted] names, for every kind of grant an app's part needs: the host for a host (read or
        write, the phone says which), the routine's name for a routine, the tool's own title for anything else."""
        if wanted.startswith(NETWORK):
            return host_in(wanted)
        ref = declared_routine(wanted)
        if ref is not None:
            agent_id, _, routine_id = ref.partition("/")
            try:
                return routines.get(agent_id, routine_id).name
            except RoutineError:
                return ref
        if entry is not None and asked is entry.tool:
            return entry.title_in(language)
        return asked.title or asked.name

    def asks_of(entry: ToolEntry, asked: Any, args: dict[str, Any], language: str | None) -> str | None:
        """What a call of a tool does, in the words of its question (`tool_questions`, "despertarte a las 07:20 la próxima
        mañana"), for the phone to ask "Esta app quiere ..." with. None when the call is not the tool's own (a host, a
        routine, another app's data: the phone names those itself) or the tool has no such words: its title, a line
        that says what runs ("Cambiando la hora"), does not fit after "quiere"."""
        if asked is not entry.tool:
            return None
        line = step_line(entry, json.dumps(args), settings, language)
        if not line or line == entry.title_in(language):
            return None
        return line[:1].lower() + line[1:]

    @app.get("/apps/{app_id}/tools", dependencies=[Depends(authorize)])
    async def app_tools(app_id: str) -> list[dict[str, Any]]:
        """The tools an app may use, with the permission each call gets now: its own data, then what its parts declare."""
        require_apps()
        try:
            caller = apps.caller(app_id)
        except AppsError as error:
            raise app_failed(error) from error
        out = []
        language = apps.instance(app_id).lang
        for name in caller.tools:
            if name.startswith(capabilities.KEY):
                # A capability of the phone: the part calls it on the phone, which asks with this permission (capabilities.decide).
                contract = capabilities.BY_ID.get(name[len(capabilities.KEY) :])
                if contract is not None:
                    verdict = capabilities.decide(settings, caller, contract.id, capabilities.Kind.APP)
                    title = contract.title.get((language or "").split("-")[0].lower()) or contract.title["en"]
                    out.append({"name": name, "title": title, "effect": contract.effect.value, "permission": verdict.permission.value, "capability": contract.id, "error": capabilities.bridge_error(verdict)})
                continue
            other_app = declared_app(name)
            if other_app is not None and "app_data" in tools:
                other, write = other_app
                try:
                    title = apps.instance(other).name
                except AppsError:
                    continue
                effect, action = (Effect.WRITE, "add") if write else (Effect.READ, "read")
                out.append({"name": name, "title": title, "effect": effect.value, "permission": decide_entry(caller, tools["app_data"], {"app": other, "action": action}).value})
                continue
            ref = declared_routine(name)
            if ref is not None and "routine_run" in tools:
                # A routine: one answer covers running it and reading its runs (tools/routines.py).
                entry = tools["routine_run"]
                out.append({"name": name, "title": asked_title(name, None, None, language), "effect": effect_of(entry.tool).value, "permission": decide_entry(caller, entry, {"routine": ref}).value})
                continue
            if name.startswith(NETWORK) and name.endswith(WRITE_GRANT) and "net_send" in tools:
                # Changing something on a host goes through net_send, under the host's write grant.
                out.append({"name": name, "title": host_in(name), "effect": effect_of(tools["net_send"].tool).value, "permission": decide_call(caller, tools["net_send"].tool, name).value})
                continue
            tool = network_tool(name[len(NETWORK) :]) if name.startswith(NETWORK) else (tools[name].tool if name in tools else None)
            if tool is not None:
                title = tools[name].title_in(language) if name in tools else tool.title or name
                out.append({"name": name, "title": title, "effect": effect_of(tool).value, "permission": decide_call(caller, tool, f"app:{app_id}" if name == "app_data" else None).value})
        return out

    @app.post("/apps/{app_id}/tools/{name}", dependencies=[Depends(authorize)])
    async def call_app_tool(app_id: str, name: str, request: ToolCallRequest) -> dict[str, Any]:
        """Runs a tool for an app's free-form part. Allowed: the tool's answer, and the app as it is now. Not yet allowed: a
        403 that says what to ask the person (`permission: ask`); refused: a 403 with `permission: deny`."""
        require_apps()
        try:
            entry, asked, wanted, permission, args = app_tool(app_id, name, request.args)
        except AppsError as error:
            raise app_failed(error) from error
        if permission is not Permission.ALLOW:
            language = apps.instance(app_id).lang
            detail = entry.describe(args, language) if entry.describe and permission is Permission.ASK else None
            title = asked_title(wanted, entry, asked, language)
            raise HTTPException(403, {"permission": permission.value, "tool": wanted, "title": title, "effect": effect_of(asked).value, "detail": detail[1] if detail else None, "asks": asks_of(entry, asked, args, language) if permission is Permission.ASK else None})
        result = await entry.run(args)
        try:
            now = apps.get(app_id)
        except AppsError as error:
            raise app_failed(error) from error
        return {"result": str(result), "app": now}

    @app.post("/apps/{app_id}/grants", dependencies=[Depends(authorize)])
    async def app_grant(app_id: str, request: GrantRequest) -> dict[str, Any]:
        """The person's answer for one tool of an app (allow or deny), or none to forget it and be asked again."""
        require_apps()
        if request.permission not in (None, "allow", "deny"):
            raise HTTPException(400, "permission is allow, deny or null")
        try:
            return apps.grant(app_id, request.tool, request.permission)
        except AppsError as error:
            raise app_failed(error) from error

    @app.get("/apps/{app_id}/versions", dependencies=[Depends(authorize)])
    async def app_versions(app_id: str) -> dict[str, Any]:
        """The app's versions, newest first: when each was made, by whom (maker, person or agent), what changed, and
        which one it shows now. They keep its look and manifest, never its data."""
        require_apps()
        try:
            return {"versions": apps.versions_of(app_id), "keep": settings.app_versions_keep}
        except AppsError as error:
            raise app_failed(error) from error

    @app.post("/apps/{app_id}/versions/{n}/restore", dependencies=[Depends(authorize)])
    async def restore_app_version(app_id: str, n: int) -> dict[str, Any]:
        """Takes the app back to version n's look and gives the app as it is now. Its data stays. The rollback is a new
        version, so it can be undone."""
        require_apps()
        try:
            with authored("person"):
                return apps.restore(app_id, n)
        except AppsError as error:
            raise app_failed(error) from error

    @app.post("/apps/{app_id}/copy", dependencies=[Depends(authorize)])
    async def copy_app(app_id: str, request: CopyRequest) -> dict[str, Any]:
        """Makes a copy of the app with a new id and a copy's name ("Agua (copia)"), and gives the copy. Its records come
        too only when `data` is true (or app_copy_data when it is left out)."""
        require_apps()
        try:
            with authored("person"):
                return apps.duplicate(app_id, request.data, request.language)
        except AppsError as error:
            raise app_failed(error) from error

    @app.post("/apps/{app_id}/state", dependencies=[Depends(authorize)])
    async def app_state(app_id: str, request: AppStateRequest) -> dict[str, Any]:
        """Pauses or resumes an app (`paused`), or adds or removes its widget (`widget`). A POST, because the phone's HTTP client has no PATCH."""
        require_apps()
        try:
            return apps.set_state(app_id, request.paused, request.widget)
        except AppsError as error:
            raise app_failed(error) from error

    @app.delete("/apps/{app_id}", dependencies=[Depends(authorize)])
    async def delete_app(app_id: str) -> dict[str, bool]:
        """Deletes the app. Its note stays: it is the person's."""
        require_apps()
        try:
            apps.delete(app_id)
        except AppsError as error:
            raise app_failed(error) from error
        return {"ok": True}

    @app.post("/approve", dependencies=[Depends(authorize)])
    async def approve(request: ApproveRequest) -> dict[str, bool]:
        """The person's answer to a question a turn is waiting on: a yes or no, or the answer to a question card or a plan."""
        said: bool | str | dict[str, Any] = request.answer if request.answer is not None else ALWAYS if request.allow and request.always else NEVER if not request.allow and request.never else request.allow
        if approvals.answer(request.id, said):
            return {"accepted": True}
        # A phone action the call stopped waiting for: the phone did it later, from the queue (tools/phone_queue.py).
        return {"accepted": await phone_late(request.id, request.answer)}

    @app.get("/approve/{question_id}", dependencies=[Depends(authorize)])
    async def still_waiting(question_id: str) -> dict[str, bool]:
        """Whether a turn still waits on [question_id]. The phone asks before it performs a phone action (tools/phone.py),
        so an action read again from the log, already answered or given up, is never done a second time."""
        return {"waiting": approvals.waits(question_id) or phone_queue.get(question_id) is not None}

    @app.get("/phone/actions", dependencies=[Depends(authorize)])
    async def phone_actions() -> dict[str, object]:
        """The phone actions that wait for the phone, oldest first, each with its question id, conversation, kind, fields,
        line and `until`. The phone does each as soon as it can and reports on POST /approve. Those past their time are
        closed in their logs as expired first."""
        await phone_sweep()
        return {"actions": phone_queue.pending()}

    @app.post("/chat", dependencies=[Depends(authorize)])
    async def chat(request: ChatRequest) -> StreamingResponse:
        agent = book.get(request.agent)
        if agent is None:
            raise HTTPException(404, f"no agent named {request.agent}")
        if agent.state is AgentState.PAUSED:
            raise HTTPException(409, "that agent is paused")
        agent = with_team(agent, book, settings)
        check_size(request)
        nonlocal running
        if settings.max_concurrent_turns and running >= settings.max_concurrent_turns:
            raise HTTPException(429, "too many conversations at once")
        provider = roles.route(provider_of, f"agent:{agent.id}", agent)
        running += 1
        book.started(agent.id)

        async def events():
            nonlocal running
            try:
                async for event in run_turn(agent, settings, provider, request.history, request.message, check, request.locale, tools, approvals):
                    if event.type == "done":
                        book.remember(agent.id, event.text)
                    yield event.sse()
            except Exception:  # a stream that fails says so, rather than going quiet; the cause stays in the log
                log.exception("a turn failed")
                yield f"data: {json.dumps({'type': 'error', 'text': settings.prompts.server_error})}\n\n"
            finally:
                running -= 1
                book.finished(agent.id)
                signals.emit("conversation_ended", agent=agent.id)

        return StreamingResponse(events(), media_type="text/event-stream")

    def agent_for_turn(name: str):
        agent = book.get(name)
        if agent is None:
            raise HTTPException(404, f"no agent named {name}")
        if agent.state is AgentState.PAUSED:
            raise HTTPException(409, "that agent is paused")
        # Every turn's agent is told who else it can hand a task to (harness/delegation.py).
        return with_team(agent, book, settings)

    # Pages opened by tapping something that carries @Open in an answer (medra/pages.py), written by the `page` role.
    pages = Pages(settings, runs)
    app.state.pages = pages
    add_page_routes(app, settings, pages, agent_for_turn, lambda agent: roles.route(provider_of, "page", agent), check, tools, authorize, library_reader(settings))
    # A glance at a word or passage selected or tapped in Medra, and its fuller answer (medra/explain.py), by the `explainer` role.
    app.state.explanations = add_explain_routes(app, settings, agent_for_turn, lambda agent: roles.route(provider_of, "explainer", agent), check, authorize)
    # What an empty conversation offers to ask, from what the person has (medra/examples.py).
    add_example_routes(app, settings, book, apps, connectors, authorize)
    # Files attached to a conversation for its agent to read (medra/attachments).
    add_attachment_routes(app, settings, runs, authorize)

    @app.post("/runs", dependencies=[Depends(authorize)])
    async def start_run(request: RunRequest) -> dict[str, object]:
        """Starts a turn that runs here, whether or not anyone watches it, and says where to follow it: the conversation
        and the number of the event before the message (docs/DECISIONS.md, turns run on the server)."""
        agent = agent_for_turn(request.agent)
        check_size(request)  # type: ignore[arg-type]
        if settings.max_concurrent_turns and running + runs.count() >= settings.max_concurrent_turns:
            raise HTTPException(429, "too many conversations at once")
        conversation = request.conversation or runs.new_id()
        # Incognito is chosen when a conversation starts, and kept for every turn of it (medra/incognito.py).
        secret = is_incognito(runs.folder, request.conversation)
        if request.incognito and not secret:
            if not settings.incognito.enabled:
                raise HTTPException(403, "incognito conversations are turned off")
            if request.conversation and runs.exists(request.conversation):
                raise HTTPException(409, "only a new conversation can be incognito")
            secret = True
        if secret:
            agent = with_incognito(agent, settings, tools)
        # The person's language, as the last phone that started a turn speaks it: a routine's turn is worded in it.
        morning_book.heard(request.locale)
        # Opened from inside an app, or a conversation that was: the app is in context for every turn of it.
        opened_in = marked(runs.folder, request.conversation) or (request.app if settings.apps_enabled else None)
        if opened_in:
            try:
                opened_in = apps.instance(opened_in).id
            except AppsError as error:
                raise app_failed(error) from error
            agent = with_app(agent, apps, opened_in)
        # The files attached to the conversation, given whole when short, read with attachment_read when not.
        agent = with_attachments(agent, settings, runs.folder, conversation)
        provider = roles.route(provider_of, f"agent:{agent.id}", agent)
        # The person may be away when the turn asks: it waits for them far longer than a turn tied to a request.
        patient = settings.model_copy(update={"approval_seconds": settings.run_approval_seconds})

        keep = keeper({"kind": "run", "agent": agent.id, "locale": request.locale, "app": opened_in})

        async def turn(history: list[Message], message: str):
            if secret:
                INCOGNITO.set(True)
            async for event in run_turn(agent, patient, provider, history, message, check, request.locale, tools, approvals, checkpoint=keep):
                # An incognito turn leaves no last words on the agent's card.
                if event.type == "done" and not secret:
                    book.remember(agent.id, event.text)
                yield event.type, event.text

        if secret:
            mark_incognito(runs.folder, conversation)
        book.started(agent.id)
        try:
            def ended() -> None:
                book.finished(agent.id)
                # An incognito conversation wakes no routine: nothing of it is passed on.
                if not secret:
                    signals.emit("conversation_ended", agent=agent.id, conversation=conversation)

            run, before = await runs.start(conversation, request.message, turn, seed=request.history, on_end=ended, agent=agent.id)
        except RunError as error:
            book.finished(agent.id)
            if secret and not runs.exists(conversation):
                forget_incognito(runs, conversation)
            raise HTTPException(error.status, str(error)) from error
        if opened_in:
            mark(runs.folder, conversation, opened_in)
            apps.set_conversation(opened_in, conversation)
        return {"conversation": conversation, "run": run.id, "after": before, "app": opened_in, "incognito": secret}

    @app.delete("/conversations/{conversation}", dependencies=[Depends(authorize)])
    async def delete_conversation(conversation: str) -> dict[str, bool]:
        """Deletes an incognito conversation, as the phone does when it closes one: its run stops and its log goes. Other
        conversations are kept here (the phone only takes them off its own list)."""
        try:
            if not is_incognito(runs.folder, conversation):
                raise HTTPException(409, "only an incognito conversation is deleted here")
        except RunError as error:
            raise HTTPException(error.status, str(error)) from error
        await runs.stop(conversation)
        forget_conversation(conversation)
        return {"ok": forget_incognito(runs, conversation)}

    @app.delete("/conversations/{conversation}/memory", dependencies=[Depends(authorize)])
    async def forget_conversation_memory(conversation: str) -> dict[str, Any]:
        """The person deleted the conversation: what memory made of it goes (its summaries and the note proposals made from
        them, waiting or decided; a line they accepted stays in their note), and it is never summed up again. The log is
        kept, as for any conversation that is not incognito. Answers with how many of each went."""
        if not ID.match(conversation):
            raise HTTPException(400, "that is not a conversation id")
        return {"ok": True, **forget_conversation(conversation)}

    @app.get("/conversations/{conversation}/events", dependencies=[Depends(authorize)])
    async def conversation_events(conversation: str, after: int = 0, follow: bool = True) -> StreamingResponse:
        """The conversation's events after number `after`, as server-sent events with their `seq`, and then each new one
        while a turn runs. Reading again from the last number seen catches up on what was missed, once."""
        try:
            runs.exists(conversation)
        except RunError as error:
            raise HTTPException(error.status, str(error)) from error

        async def stream():
            async for event in runs.follow(conversation, max(after, 0), follow):
                yield f"data: {json.dumps(event, ensure_ascii=False)}\n\n"

        return StreamingResponse(stream(), media_type="text/event-stream")

    @app.post("/conversations/{conversation}/events", dependencies=[Depends(authorize)])
    async def record_event(conversation: str, request: RecordRequest) -> dict[str, int]:
        """What the person decided on the phone about something a turn showed (an offer made or turned down), kept in the
        log so the conversation is drawn the same when it opens again."""
        try:
            if not runs.exists(conversation):
                raise HTTPException(404, "no such conversation")
            event = await runs.append(conversation, request.type, json.dumps(request.data, ensure_ascii=False))
        except RunError as error:
            raise HTTPException(error.status, str(error)) from error
        return {"seq": event["seq"]}

    @app.get("/conversations", dependencies=[Depends(authorize)])
    async def conversations(limit: int | None = None) -> dict[str, list[dict[str, Any]]]:
        """The conversations kept here, the latest first, each with its title and who set it (docs/DECISIONS.md, titles)."""
        top = settings.conversations_list_max if limit is None else max(1, min(limit, settings.conversations_list_max))
        return {"conversations": [{**row, "app": marked(runs.folder, row["id"])} for row in titles.listing(top)]}

    @app.get("/conversations/{conversation}", dependencies=[Depends(authorize)])
    async def conversation(conversation: str) -> dict[str, Any]:
        """One conversation: its title, who set it, when it last changed and the number of its last event."""
        try:
            if not runs.exists(conversation):
                raise HTTPException(404, "no such conversation")
        except RunError as error:
            raise HTTPException(error.status, str(error)) from error
        return {**titles.row(conversation), "last": runs.events(conversation)[-1]["seq"], "running": runs.running(conversation) is not None}

    @app.post("/conversations/{conversation}/title", dependencies=[Depends(authorize)])
    async def rename(conversation: str, request: TitleRequest) -> dict[str, Any]:
        """The person names the conversation. Their name wins: nothing generated replaces it later."""
        try:
            if not runs.exists(conversation):
                raise HTTPException(404, "no such conversation")
        except RunError as error:
            raise HTTPException(error.status, str(error)) from error
        kept = await titles.offer(conversation, request.title, Source.PERSON)
        if kept is None:
            raise HTTPException(422, "a name needs some words")
        return {"id": conversation, "title": kept["title"], "by": kept["by"]}

    @app.post("/conversations/{conversation}/steer", dependencies=[Depends(authorize)])
    async def steer_run(conversation: str, request: SteerRequest) -> dict[str, Any]:
        """The person nudges the turn running in the conversation without a new message (harness/steering.py). The line is
        kept in the log and reaches the agent at its next step. Nothing running is a 409."""
        if not settings.steering.enabled:
            raise HTTPException(404, "steering is turned off")
        text = clean_line(request.text, settings)
        if not text:
            raise HTTPException(422, "a steering line needs some words")
        try:
            if runs.running(conversation) is not None and len(runs.steers(conversation)) >= settings.steering.max_per_run:
                raise HTTPException(429, "this turn has been steered as often as it may")
            event = await runs.steer(conversation, text)
        except RunError as error:
            raise HTTPException(error.status, str(error)) from error
        return {"seq": event["seq"], "id": event["id"]}

    @app.delete("/conversations/{conversation}/steer/{steer_id}", dependencies=[Depends(authorize)])
    async def unsteer_run(conversation: str, steer_id: str) -> dict[str, bool]:
        """Takes back a steering line the agent has not read yet. One it already read is a 409."""
        try:
            await runs.unsteer(conversation, steer_id)
        except RunError as error:
            raise HTTPException(error.status, str(error)) from error
        return {"removed": True}

    @app.post("/conversations/{conversation}/stop", dependencies=[Depends(authorize)])
    async def stop_run(conversation: str) -> dict[str, bool]:
        """Stops the turn running in the conversation. Leaving the screen does not: only this does."""
        try:
            return {"stopped": await runs.stop(conversation)}
        except RunError as error:
            raise HTTPException(error.status, str(error)) from error

    @app.get("/image", dependencies=[Depends(authorize)])
    async def image(q: str = "", ratio: str | None = None) -> dict[str, str]:
        """The picture for what a screen asks to see (`find`). A read the person asked for by seeing the answer, so it needs no approval."""
        if finder is None:
            raise HTTPException(404, "finding pictures is turned off")
        if ratio is not None and ratio not in RATIOS:
            raise HTTPException(400, "ratio must be wide, square or cover")
        query = finder.normalise(q)
        if len(query) < 2:
            raise HTTPException(400, "q must be at least 2 characters")
        try:
            found = await finder.find(query, ratio)
        except RateLimited as error:
            raise HTTPException(429, str(error), headers={"Retry-After": str(error.wait)}) from error
        except ImageFindError as error:
            raise HTTPException(error.status, "the picture search is unavailable") from error
        if found is None:
            raise HTTPException(404, "no picture found")
        return found

    def latest_release():
        if not settings.app_release_enabled:
            raise HTTPException(404, "app updates are turned off")
        try:
            return releases.latest()
        except ReleaseMissing as error:
            raise HTTPException(404, str(error)) from error

    @app.get("/app/latest", dependencies=[Depends(authorize)])
    async def app_latest() -> dict[str, object]:
        """The Android app's latest build: its version, size, SHA-256 and notes. 404 when there is none."""
        return latest_release().as_json()

    @app.get("/app/latest.apk", dependencies=[Depends(authorize)])
    async def app_latest_apk() -> FileResponse:
        """The APK itself, for the phone to check against the SHA-256 above and hand to the system installer."""
        release = latest_release()
        return FileResponse(
            settings.app_release_apk,
            media_type="application/vnd.android.package-archive",
            filename=f"medra-{release.version_code}.apk",
        )

    @app.get("/app/notes/{name}", dependencies=[Depends(authorize)])
    async def app_notes_image(name: str) -> FileResponse:
        """A picture of the latest build's release notes, by the name `whats_new.images` gives it."""
        if not settings.app_release_enabled:
            raise HTTPException(404, "app updates are turned off")
        path = notes_image(settings.app_release_notes_dir, name)
        if path is None:
            raise HTTPException(404, "no such picture")
        return FileResponse(path)

    @app.get("/sandbox/medra.css", dependencies=[Depends(authorize)])
    async def sandbox_stylesheet(request: Request) -> Response:
        """The parts' stylesheet (tokens, colours, motion) every free-form part and generated app reads. The phone keeps
        the last copy it got, and the one built into it when it has none (docs/DECISIONS.md, 2026-10-23). Its ETag lets
        the phone ask again without downloading it when nothing changed."""
        try:
            text = settings.sandbox_stylesheet.read_text()
        except OSError as error:
            raise HTTPException(404, "the stylesheet is missing on this server") from error
        tag = '"' + hashlib.sha256(text.encode()).hexdigest()[:20] + '"'
        if request.headers.get("if-none-match") == tag:
            return Response(status_code=304, headers={"ETag": tag})
        return Response(text, media_type="text/css; charset=utf-8", headers={"ETag": tag, "Cache-Control": "no-cache"})

    def require_proactive() -> None:
        if not settings.proactive_enabled:
            raise HTTPException(404, "the day card is turned off")

    @app.get("/proactive/today", dependencies=[Depends(authorize)])
    async def proactive_today() -> dict[str, object]:
        """The card for the start of the person's day. It is prepared the first time it is asked for."""
        require_proactive()
        return await prepare(date.today())

    @app.post("/proactive/refresh", dependencies=[Depends(authorize)])
    async def proactive_refresh() -> dict[str, object]:
        """Forces a new card for today. Refused when the last forced one was too recent: each costs model calls."""
        require_proactive()
        nonlocal last_refresh
        now = time.monotonic()
        if last_refresh is not None and now - last_refresh < settings.proactive_refresh_seconds:
            wait = int(settings.proactive_refresh_seconds - (now - last_refresh)) + 1
            raise HTTPException(429, "the card was refreshed a moment ago", headers={"Retry-After": str(wait)})
        last_refresh = now
        return await prepare(date.today(), fresh=True)

    return app
