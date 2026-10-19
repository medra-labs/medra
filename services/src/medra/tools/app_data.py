"""One tool for the data of the person's apps: read it, log an entry, undo the latest, change a param, set the reminder.

Apps are not tools: an app is something the person has, and this one tool reaches its data, with a grant per app
(`app:<id>`). An agent uses it ("apunta un vaso de agua") and is asked first unless the person granted that app; an app's
own free-form part uses it through `window.medra`, where the backend fixes `app` to the app itself and grants it, so an
app only ever touches its own data. Every answer is the app's figures as JSON, which the model reads and the part
redraws from.
"""

import json
from typing import Any

from medra.apps.book import AppBook
from medra.apps.template import AppError
from medra.harness.manifest import Effect
from medra.tools.registry import Told, ToolEntry, define, in_language

ACTIONS = ["read", "add", "undo", "params", "reminder"]

# The question card's title for each action, by language: what the person is asked to allow.
ACTION_TITLES = {
    "en": {"read": "Read an app's data", "add": "Log in an app", "undo": "Undo an app's last entry", "params": "Change an app", "reminder": "Set an app's reminder"},
    "es": {"read": "Leer los datos de una app", "add": "Apuntar en una app", "undo": "Deshacer lo último de una app", "params": "Cambiar una app", "reminder": "Poner el recordatorio de una app"},
}


def figures(app: dict[str, Any]) -> str:
    """What a call answers: the app's name, params, figures and latest entries, as compact JSON."""
    data = app.get("data") or {}
    keep = {"id": app["id"], "name": app["name"], "params": app.get("params"), "summary": data.get("summary"), "entries": (data.get("entries") or [])[-20:], "reminder": app.get("reminder")}
    return json.dumps(keep, ensure_ascii=False, default=str)


def app_data_tools(book: AppBook) -> list[ToolEntry]:
    def scope(args: dict[str, Any]) -> str | None:
        """The grant a call needs: the app it names, as app:<id>. An app that does not exist needs none; the call says so."""
        try:
            return "app:" + book.match(str(args.get("app", ""))[:80]).id
        except AppError:
            return None

    def told(app_id: str, now: dict[str, Any]) -> Told:
        """The app's figures for the model, and for the conversation's card the app and its reminder as they are now."""
        return Told(figures(now), facts={"app": book.row(app_id), "reminder": now.get("reminder")})

    async def run(args: dict[str, Any]) -> str:
        action = args.get("action", "read")
        try:
            app = book.match(str(args.get("app", ""))[:80]).id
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

    def describe(args: dict[str, Any], language: str | None = None) -> tuple[str, str]:
        action = args.get("action", "read")
        detail = {"add": args.get("values"), "params": args.get("params"), "reminder": args.get("reminder")}.get(action)
        titles = {lang: words.get(action, words["read"]) for lang, words in ACTION_TITLES.items()}
        return (in_language(titles, language) or str(action), f"{args.get('app', '')}" + (f": {json.dumps(detail, ensure_ascii=False)}" if detail else ""))

    return [
        define(
            "app_data",
            {"en": "Using an app's data", "es": "Usando los datos de una app"},
            "Read or change the data of one of the person's apps. action read gives its figures, params and latest entries; add logs an entry with "
            "the fields its line takes (water {\"value\": 250}, a mood {\"mood\": \"Bien\", \"activities\": [\"Deporte\"]}, a set {\"exercise\": \"Sentadilla\", \"weight\": 60, \"reps\": 8}); "
            "undo takes the latest out; params changes some params; reminder turns its reminder on or off or moves it ({\"on\": true, \"at\": \"08:00\"} or every, start, end).",
            {
                "app": {"type": "string", "maxLength": 80, "description": "The app's name or id."},
                "action": {"type": "string", "enum": ACTIONS},
                "values": {"type": "object"},
                "params": {"type": "object"},
                "reminder": {"type": "object"},
            },
            Effect.WRITE,
            run,
            ["app", "action"],
            describe=describe,
            scope=scope,
        ),
    ]
