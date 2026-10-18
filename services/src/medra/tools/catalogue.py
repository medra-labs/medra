from medra.apps.book import AppBook
from medra.settings import Settings
from medra.tools.apps import apps_tools
from medra.tools.notes import notes_tools
from medra.tools.registry import ToolEntry
from medra.tools.weather import weather_tools
from medra.tools.web import web_tools


def build_tools(settings: Settings, apps: AppBook | None = None) -> dict[str, ToolEntry]:
    """Every tool this backend can run, by name. An agent has only the ones its manifest lists."""
    entries = [*notes_tools(settings.notes_dir, settings.max_note_bytes), *weather_tools(settings.tool_timeout_seconds)]
    if settings.web_enabled:
        entries += web_tools(settings)
    if settings.apps_enabled:
        entries += apps_tools(apps or AppBook(settings))
    return {e.tool.name: e for e in entries}
