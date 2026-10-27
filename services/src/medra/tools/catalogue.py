from collections.abc import Callable
from typing import Any

from medra.apps.access import AccessBook
from medra.apps.book import AppBook
from medra.attachments.store import attachment_tools
from medra.check import library_check, library_reader
from medra.connector_auth import Vault
from medra.harness.skills import skills_of
from medra.harness.steering import nudge_tools
from medra.memory.book import MemoryBook
from medra.net_rule import HostBook, hosts_line
from medra.notify.book import NoticeBook
from medra.notify.push import Pusher
from medra.search.notes import NotesSearch
from medra.settings import Settings
from medra.steps import prepare_tools
from medra.tools.app_data import app_data_tools
from medra.tools.app_history import app_history_tools
from medra.tools.ask import ask_tools
from medra.tools.apps import apps_tools
from medra.tools.net import net_tools
from medra.tools.notes import notes_tools
from medra.tools.notify import notify_tools
from medra.tools.phone import phone_tools
from medra.tools.phone_queue import WAITS, PhoneQueue, tell_away
from medra.tools.registry import ToolEntry
from medra.tools.screen import Checker, screen_tools
from medra.maker.widget_templates import widget_fills
from medra.tools.skills import skill_tools
from medra.tools.weather import weather_tools
from medra.tools.web import web_tools
from medra.wake.signals import Signals
from medra.wake.routines import RoutineBook
from medra.wake.turn import notes_tools as routine_notes_tools


def build_tools(
    settings: Settings,
    apps: AppBook | None = None,
    signals: Signals | None = None,
    provider_of: Callable[[Settings, str], Any] | None = None,
    notices: NoticeBook | None = None,
    pusher: Pusher | None = None,
    conversation_exists: Callable[[str], bool] | None = None,
    memory: MemoryBook | None = None,
    heard: Callable[[str, str], None] | None = None,
) -> dict[str, ToolEntry]:
    """Every tool this backend can run, by name: one registry for agents and apps. Each has only the ones it lists, as the person grants them.
    [signals] is told what the tools change that can wake an agent (a note written). With [provider_of], agents can also
    hand app work to the app maker (make_app, change_app), which runs on a model of its own. [notices] keeps what the
    notify tool sends, and [pusher] tells the phones at once when the person set up a push server. [memory] keeps who read
    and changed each note (GET /memory shows it)."""
    wrote = (lambda name: signals.emit("note_written", note=name)) if signals is not None else None
    memory = memory or MemoryBook.of(settings)
    entries = [*notes_tools(settings.notes_dir, settings.max_note_bytes, wrote, memory, settings.prompts.note_kept_out, NotesSearch.of(settings, memory)), *weather_tools(settings.tool_timeout_seconds)]
    entries += skill_tools(lambda: skills_of(settings), lambda: hosts_line(HostBook(settings.connectors_dir).all()), fills=lambda: widget_fills(settings))
    vault = Vault(settings)
    entries += net_tools(
        settings.sandbox_fetch_timeout_seconds,
        settings.sandbox_fetch_max_bytes,
        secrets=settings.network_secrets,
        hosts=HostBook(settings.connectors_dir),
        vault=vault.host_headers,
        max_body_bytes=settings.net_send_max_body_bytes,
        mask_min_chars=settings.net_mask_min_chars,
        # Told what each change sent brought back: the server's own changes in Home Assistant (wake/home.py).
        heard=heard,
    )
    if settings.web_enabled:
        entries += web_tools(settings)
    book: AppBook | None = None
    if settings.apps_enabled:
        book = apps or AppBook(settings)
        known = {e.tool.name for e in entries} | {"app_data", "net_fetch"}
        entries += apps_tools(book, library_check(settings), known) + app_data_tools(book) + app_history_tools(book)
        if settings.app_maker_enabled and provider_of is not None:
            from medra.maker.agent import delegate_tools

            entries += delegate_tools(settings, book, provider_of, library_reader(settings), known)
    # Asking the person and notifying them are for agents, never for an app's parts, so they are not among the tools a part may declare.
    entries += ask_tools(settings)
    # The model turn beside a routine's fixed steps keeps its text with it; only that turn is given it (medra/steps.py).
    entries += prepare_tools(settings)
    # A thinking agent's routine rewrites its own notes (wake/turn.py); only inside such a turn.
    entries += routine_notes_tools(settings, lambda agent, routine, text: RoutineBook(settings).keep_notes(agent, routine, text))
    entries += nudge_tools(settings)
    # What an agent does on the phone through its intents: for agents only, like asking and notifying.
    # Opening an app finds the person's own apps too; an action the phone cannot do at once waits in its queue; the first
    # question for each action keeps the person's Siempre or Nunca for that agent, where its levels in apps are kept.
    own_app = (lambda name: (found.id, found.name) if (found := book.named(name)) else None) if book is not None else None
    queued = lambda row: tell_away(settings, notices, pusher, WAITS, row.get("conversation"), row.get("run"), row.get("agent"), row.get("title", ""), row.get("until"), row.get("language"))  # noqa: E731
    entries += phone_tools(settings, own_app, PhoneQueue(settings), AccessBook(settings), queued)
    # Using an app on the phone screen (tools/screen.py): a step that commits is first read by the `checker` role's model.
    entries += screen_tools(settings, checker_of(settings, provider_of))
    if settings.attachments.enabled:
        entries += attachment_tools(settings)
    shelf = book
    entries += notify_tools(settings, notices or NoticeBook(settings), pusher, conversation_exists, (lambda app_id: app_known(shelf, app_id)) if shelf else None)
    return {e.tool.name: e for e in entries}


def checker_of(settings: Settings, provider_of: Callable[[Settings, str], Any] | None) -> Checker | None:
    """What sends a prompt to the `checker` role's model, which follows the person's choice of model (roles.py writes it
    into `checker_model`). None without models to call, or with the screen tools off."""
    if provider_of is None or not settings.phone_control.on:
        return None
    from medra.providers.fallback import route_for
    from medra.wake.router import asker

    return asker(lambda: route_for(settings, provider_of, "checker", settings.checker_model))


def app_known(apps: AppBook, app_id: str) -> bool:
    try:
        apps.instance(app_id)
    except Exception:
        return False
    return True
