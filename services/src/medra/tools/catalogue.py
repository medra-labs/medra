from medra.apps.book import AppBook
from medra.check import library_check
from medra.harness.skills import load_skills
from medra.settings import Settings
from medra.tools.app_data import app_data_tools
from medra.tools.apps import apps_tools
from medra.tools.net import net_tools
from medra.tools.notes import notes_tools
from medra.tools.registry import ToolEntry
from medra.tools.skills import skill_tools
from medra.tools.weather import weather_tools
from medra.tools.web import web_tools
from medra.wake.signals import Signals


def build_tools(settings: Settings, apps: AppBook | None = None, signals: Signals | None = None) -> dict[str, ToolEntry]:
    """Every tool this backend can run, by name: one registry for agents and apps. Each has only the ones it lists, as the person grants them.
    [signals] is told what the tools change that can wake an agent (a note written)."""
    wrote = (lambda name: signals.emit("note_written", note=name)) if signals is not None else None
    entries = [*notes_tools(settings.notes_dir, settings.max_note_bytes, wrote), *weather_tools(settings.tool_timeout_seconds)]
    entries += skill_tools(load_skills(settings.skills_dir))
    entries += net_tools(settings.sandbox_fetch_timeout_seconds, settings.sandbox_fetch_max_bytes, secrets=settings.network_secrets)
    if settings.web_enabled:
        entries += web_tools(settings)
    if settings.apps_enabled:
        book = apps or AppBook(settings)
        known = {e.tool.name for e in entries} | {"app_data", "net_fetch"}
        entries += apps_tools(book, library_check(settings), known) + app_data_tools(book)
    return {e.tool.name: e for e in entries}
