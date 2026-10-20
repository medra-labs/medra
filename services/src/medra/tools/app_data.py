"""One tool for the data of the person's apps: read it, log an entry, undo the latest, change a param, set the reminder.

Apps are not tools: an app is something the person has, and this one tool reaches its data through the app book (the
one data API). Whether an agent may use it on an app is the person's answer for that app (allow, ask each time or
never), which comes before the agent's own autonomy (`owner`, decided in `registry.decide_entry`). An app's own
free-form part uses it through `window.medra`, where the backend fixes `app` to the app itself, so an app only ever
touches its own data. An app's own agent gets [bound_app_data]: the same tool with the app fixed and no `app` to name,
so it cannot reach another app. Every answer is the app's figures as JSON, which the model reads and the part redraws from.
"""

import json
from typing import Any

from medra.apps.book import AppBook
from medra.apps.template import AppError
from medra.harness.manifest import AppCaller, Effect, Permission
from medra.tools.registry import Told, ToolEntry, define, in_language

ACTIONS = ["read", "add", "undo", "params", "reminder"]
NAME = "app_data"

# The question card's title for each action, by language: what the person is asked to allow.
ACTION_TITLES = {
    "en": {"read": "Read an app's data", "add": "Log in an app", "undo": "Undo an app's last entry", "params": "Change an app", "reminder": "Set an app's reminder"},
    "es": {"read": "Leer los datos de una app", "add": "Apuntar en una app", "undo": "Deshacer lo último de una app", "params": "Cambiar una app", "reminder": "Poner el recordatorio de una app"},
}

TITLE = {"en": "Using an app's data", "es": "Usando los datos de una app"}
DESCRIPTION = (
    "Read or change the data of {which}. action read gives its figures, params, fields and latest entries; add logs an entry with "
    "the fields its entries take (water {{\"value\": 250}}, a mood {{\"mood\": \"Bien\", \"activities\": [\"Deporte\"]}}, a set {{\"exercise\": \"Sentadilla\", \"weight\": 60, \"reps\": 8}}, "
    "a run {{\"value\": 5, \"date\": \"2026-10-19\"}}); undo takes the latest out; params changes some params; reminder turns its reminder on or off or moves it "
    "({{\"on\": true, \"at\": \"08:00\"}} or every, start, end)."
)


def figures(app: dict[str, Any], entries: int) -> str:
    """What a call answers: the app's name, params, fields, figures and latest entries, as compact JSON."""
    data = app.get("data") or {}
    keep = {
        "id": app["id"],
        "name": app["name"],
        "params": app.get("params"),
        "fields": app.get("fields"),
        "summary": data.get("summary"),
        "entries": (data.get("entries") or [])[-entries:] if entries else [],
        "reminder": app.get("reminder"),
    }
    return json.dumps(keep, ensure_ascii=False, default=str)


def runner(book: AppBook, fixed: str | None = None):
    """The tool's body: for the app the call names, or always [fixed] (an app's own agent)."""

    def told(app_id: str, now: dict[str, Any]) -> Told:
        """The app's figures for the model, and for the conversation's card the app and its reminder as they are now."""
        return Told(figures(now, book.settings.app_data_entries_told), facts={"app": book.row(app_id), "reminder": now.get("reminder")})

    async def run(args: dict[str, Any]) -> str:
        action = args.get("action", "read")
        try:
            app = fixed or book.match(str(args.get("app", ""))[:80]).id
            if action == "read":
                return told(app, book.get(app))
            if action == "add":
                values = args.get("values")
                if not isinstance(values, dict) or not values:
                    return "values must be an object with the entry's fields, such as {\"value\": 250}. Nothing was logged."
                return told(app, book.append(app, values))
            if action == "undo":
                return told(app, book.append(app, {"undo": True}))
            if action == "params":
                given = args.get("params")
                if not isinstance(given, dict) or not given:
                    return "params must name at least one param to change. Nothing was changed."
                return told(app, book.update(app, given, strict=True))
            if action == "reminder":
                return told(app, book.set_reminder(app, args.get("reminder") or {}))
        except AppError as error:
            return f"{error}. Nothing was changed."
        return "action is one of " + ", ".join(ACTIONS) + "."

    return run


def describe_for(fixed: str | None = None):
    def describe(args: dict[str, Any], language: str | None = None) -> tuple[str, str]:
        action = args.get("action", "read")
        detail = {"add": args.get("values"), "params": args.get("params"), "reminder": args.get("reminder")}.get(action)
        titles = {lang: words.get(action, words["read"]) for lang, words in ACTION_TITLES.items()}
        return (in_language(titles, language) or str(action), f"{fixed or args.get('app', '')}" + (f": {json.dumps(detail, ensure_ascii=False)}" if detail else ""))

    return describe


SCHEMA = {
    "action": {"type": "string", "enum": ACTIONS},
    "values": {"type": "object"},
    "params": {"type": "object"},
    "reminder": {"type": "object"},
}


def app_data_tools(book: AppBook) -> list[ToolEntry]:
    def matched(args: dict[str, Any]) -> str | None:
        try:
            return book.match(str(args.get("app", ""))[:80]).id
        except AppError:
            return None

    def scope(args: dict[str, Any]) -> str | None:
        """The grant a call needs: the app it names, as app:<id>. An app that does not exist needs none; the call says so."""
        found = matched(args)
        return "app:" + found if found else None

    def owner(caller: Any, args: dict[str, Any]) -> Permission | None:
        """The person's answer for agents and this app's data. The app itself (its parts, through the bridge) is not an agent."""
        found = matched(args)
        if found is None or (isinstance(caller, AppCaller) and caller.id == found):
            return None
        return book.agent_access(found)

    return [
        define(
            NAME,
            TITLE,
            DESCRIPTION.format(which="one of the person's apps"),
            {"app": {"type": "string", "maxLength": 80, "description": "The app's name or id."}, **SCHEMA},
            Effect.WRITE,
            runner(book),
            ["app", "action"],
            describe=describe_for(),
            scope=scope,
            owner=owner,
        ),
    ]


def bound_app_data(book: AppBook, app_id: str) -> ToolEntry:
    """app_data for one app only, for that app's own agent: it takes no app, so a call cannot name another one."""
    return define(NAME, TITLE, DESCRIPTION.format(which="this app"), SCHEMA, Effect.WRITE, runner(book, app_id), ["action"], describe=describe_for(app_id))
