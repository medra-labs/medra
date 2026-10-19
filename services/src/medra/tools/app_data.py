"""An app's own data as tools: read it, log an entry, undo the latest, change a param, set the reminder.

They are tools like any other, in the one registry: an agent can use them ("apunta un vaso de agua") with the person's
approval for writes, and an app's free-form part uses them through `window.medra`, where the backend fixes `app` to the
app itself, so an app only ever touches its own data. Each answers with the app's figures as JSON, which is what the
model reads and what the part redraws from.
"""

import json
from typing import Any

from medra.apps.book import AppBook
from medra.apps.template import AppError
from medra.harness.manifest import Effect
from medra.tools.registry import ToolEntry, define

OWN_TOOLS = ["app_data", "app_add", "app_undo", "app_params", "app_reminder"]


def figures(app: dict[str, Any]) -> str:
    """What a call answers: the app's name, params, figures and latest entries, as compact JSON."""
    data = app.get("data") or {}
    keep = {"id": app["id"], "name": app["name"], "params": app.get("params"), "summary": data.get("summary"), "entries": (data.get("entries") or [])[-20:], "reminder": app.get("reminder")}
    return json.dumps(keep, ensure_ascii=False, default=str)


def app_data_tools(book: AppBook) -> list[ToolEntry]:
    app_schema = {"type": "string", "maxLength": 80, "description": "The app's name or id."}

    def target(args: dict[str, Any]) -> str:
        return book.match(str(args.get("app", ""))[:80]).id

    async def read(args: dict[str, Any]) -> str:
        try:
            return figures(book.get(target(args)))
        except AppError as error:
            return f"{error}."

    async def add(args: dict[str, Any]) -> str:
        values = args.get("values")
        if not isinstance(values, dict):
            return "values must be an object with the entry's fields, such as {\"value\": 250}."
        try:
            return figures(book.append(target(args), values))
        except AppError as error:
            return f"{error}. Nothing was logged."

    async def undo(args: dict[str, Any]) -> str:
        try:
            return figures(book.append(target(args), {"undo": True}))
        except AppError as error:
            return f"{error}."

    async def params(args: dict[str, Any]) -> str:
        given = args.get("params")
        if not isinstance(given, dict) or not given:
            return "params must name at least one param to change."
        try:
            return figures(book.update(target(args), given, strict=True))
        except AppError as error:
            return f"{error}. Nothing was changed."

    async def reminder(args: dict[str, Any]) -> str:
        try:
            return figures(book.set_reminder(target(args), args))
        except AppError as error:
            return f"{error}. The reminder stays as it was."

    def describe_add(args: dict[str, Any]) -> tuple[str, str]:
        return ("Log in an app", f"{args.get('app', '')}: {json.dumps(args.get('values', {}), ensure_ascii=False)}")

    return [
        define("app_data", "Reading an app", "Read an app's figures, params and latest entries.", {"app": app_schema}, Effect.READ, read, ["app"]),
        define(
            "app_add",
            "Logging in an app",
            "Log an entry in one of the person's apps, with the fields its line takes (water: {\"value\": 250}; a mood: {\"mood\": \"Bien\", \"activities\": [\"Deporte\"]}).",
            {"app": app_schema, "values": {"type": "object", "description": "The entry's fields."}},
            Effect.WRITE,
            add,
            ["app", "values"],
            describe=describe_add,
        ),
        define("app_undo", "Undoing in an app", "Take the latest entry out of an app's note.", {"app": app_schema}, Effect.WRITE, undo, ["app"]),
        define(
            "app_params",
            "Changing an app",
            "Change some params of an app (a goal, the cups, the phrases).",
            {"app": app_schema, "params": {"type": "object", "description": "Only the params that change."}},
            Effect.WRITE,
            params,
            ["app", "params"],
        ),
        define(
            "app_reminder",
            "Setting an app's reminder",
            "Turn an app's reminder on or off, or move it: one time a day (at) or every few hours between two times (every, start, end).",
            {
                "app": app_schema,
                "on": {"type": "boolean"},
                "at": {"type": "string", "maxLength": 8, "description": "HH:MM"},
                "every": {"type": "number", "minimum": 0.25, "maximum": 24, "description": "Hours between reminders."},
                "start": {"type": "string", "maxLength": 8, "description": "HH:MM"},
                "end": {"type": "string", "maxLength": 8, "description": "HH:MM"},
            },
            Effect.WRITE,
            reminder,
            ["app"],
        ),
    ]
