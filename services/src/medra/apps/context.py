"""Medra opened from inside an app: an ordinary conversation, with the app in context.

The face in an app's top bar opens the person's own agent (Medra), not an agent of the app's. It keeps everything it has
anywhere else (the person's profile, memory, connectors and grants); the one thing added is a few lines about the app,
made here from the app as it is now (`with_app`), so it knows the app, its figures and what it can do there. What it
may do follows the one rule for apps (apps/reach.py), as from any other conversation.

The conversation is marked with the app (`mark`, kept as `app.json` in its folder), so every later turn of it, from the
app or from Conversaciones, gets the app in context again, and the list can say which app it was opened from.
"""

import json
from pathlib import Path

from medra.apps.book import AppBook
from medra.apps.reach import level_of
from medra.apps.template import AppError
from medra.harness.manifest import AgentManifest, AppLevel
from medra.tools.app_data import NAME as APP_DATA
from medra.tools.app_data import figures

CHANGE_APP = "change_app"


def _file(folder: Path, conversation: str) -> Path:
    return folder / Path(conversation).name / "app.json"


def mark(folder: Path, conversation: str, app_id: str) -> None:
    """Marks [conversation] as opened from inside [app_id]."""
    file = _file(folder, conversation)
    file.parent.mkdir(parents=True, exist_ok=True)
    fresh = file.with_suffix(".tmp")
    fresh.write_text(json.dumps({"app": app_id}))
    fresh.replace(file)


def marked(folder: Path, conversation: str | None) -> str | None:
    """The app [conversation] was opened from, or None."""
    if not conversation:
        return None
    try:
        kept = json.loads(_file(folder, conversation).read_text())
    except (OSError, ValueError):
        return None
    app = kept.get("app") if isinstance(kept, dict) else None
    return app if isinstance(app, str) and app else None


def app_context(agent: AgentManifest, book: AppBook, app_id: str) -> str:
    """The lines [agent] is told about the app it was opened from: what it is, how it is now, and what it can do there."""
    s = book.settings
    app = book.instance(app_id)
    template = book.template(app.template)
    can = s.app_context_can
    level = level_of(agent, app.id)
    data = APP_DATA in agent.tools
    if level is AppLevel.NONE:
        # It does not see the app: no figures, and reading or logging asks the person first.
        told, ways = "-", [can.get("none", "") if data else ""]
    else:
        told = figures(book.get(app.id), s.app_data_entries_told)
        reading = level is AppLevel.READ
        ways = [can.get("read" if reading else "data", "") if data else ""]
    ways.append(can.get("change", "") if CHANGE_APP in agent.tools else "")
    return s.app_context.format(name=app.name, id=app.id, description=template.description, figures=told, can=" ".join(w for w in ways if w)).strip()


def with_app(agent: AgentManifest, book: AppBook, app_id: str | None) -> AgentManifest:
    """[agent] as it works in a conversation opened from inside [app_id]: its instructions end with the app's context.
    Every turn of such a conversation goes through here. An app that is gone adds nothing."""
    if not app_id:
        return agent
    try:
        told = app_context(agent, book, app_id)
    except AppError:
        return agent
    return agent.model_copy(update={"instructions": (agent.instructions.strip() + "\n\n" + told).strip()})
