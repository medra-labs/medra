"""One tool for the data of the person's apps: read it, log an entry, undo the latest, change a param, set the reminder.

Apps are not tools: an app is something the person has, and this one tool reaches its data through the app book (the
one data API). Whether a caller may use it on an app is decided by the one rule in apps/reach.py (`owner`, called from
`registry.decide_entry`): with the level a call needs in that app, the agent acts without asking; without it, the call
asks, and the person can keep the yes for that app (`always`), which raises the agent's level there (apps/access.py). An app's own free-form part uses it through `window.medra`, where the backend fixes `app`
to the app itself, so an app only ever touches its own data. Every answer is the app's figures as JSON, which the model
reads and the part redraws from.
"""

import json
import re
from datetime import datetime
from typing import Any

from medra.apps.access import AccessBook
from medra.apps.book import AppBook, Instance
from medra.apps.reach import AppAction, access_of, app_permission, raised, scope_key
from medra.apps.settle import OWN, NeedsBuild, settle
from medra.apps.template import AppError
from medra.harness.manifest import AppCaller, Effect, Permission
from medra.tools.registry import Always, Said, Told, ToolEntry, define, in_language, plain
from medra.wake.turn import TURN

ACTIONS = ["read", "add", "undo", "set", "params", "reminder", "fill"]
NAME = "app_data"

TITLE = {"en": "Using an app's data", "es": "Usando los datos de una app"}
DESCRIPTION = (
    "Read or change the data of {which}. action read gives its figures, params, fields and latest entries; add logs an entry with "
    "the fields its entries take (water {{\"value\": 250}}, a mood {{\"mood\": \"Bien\", \"activities\": [\"Deporte\"]}}, a set {{\"exercise\": \"Sentadilla\", \"weight\": 60, \"reps\": 8}}, "
    "a run {{\"value\": 5, \"date\": \"2026-10-19\"}}; an amount in another unit than the app's params.unit goes with its unit, "
    "{{\"value\": 330, \"unit\": \"ml\"}}, and is converted); undo takes the latest out; reminder turns its reminder on or off or moves it "
    "({{\"on\": true, \"at\": \"08:00\"}} or every, start, end). set changes its settings at once: any of its params, name, icon (any Lucide icon name that says what the app is about, such as glass-water or dumbbell), "
    "widget (true or false) and color ({colors}), such as {{\"goal\": 2500, \"color\": \"green\"}}. For a setting use set, which takes a second; "
    "change_app is only for building something it does not have (a section, a chart, a way to use it). fill writes the "
    "content of an app a routine fills, only in that routine's own run, as its guidance says."
)


def figures(app: dict[str, Any], entries: int) -> str:
    """What a call answers: the app's name, params, fields, figures and latest entries, as compact JSON."""
    data = app.get("data") or {}
    keep = {
        "id": app["id"],
        "name": app["name"],
        "icon": app.get("icon"),
        "color": (app.get("color") or {}).get("name"),
        "widget": app.get("widget"),
        "params": app.get("params"),
        "fields": app.get("fields"),
        "summary": data.get("summary"),
        "entries": (data.get("entries") or [])[-entries:] if entries else [],
        "reminder": app.get("reminder"),
    }
    return json.dumps(keep, ensure_ascii=False, default=str)


def runner(book: AppBook):
    """The tool's body, for the app the call names."""

    def told(app_id: str, now: dict[str, Any]) -> Told:
        """The app's figures for the model, and for the conversation's card the app and its reminder as they are now."""
        return Told(figures(now, book.settings.app_data_entries_told), facts={"app": book.row(app_id), "reminder": now.get("reminder")})

    def set_told(app_id: str, now: dict[str, Any], given: dict[str, Any]) -> Told:
        """A setting changed: what the person sees now, read back from the app, then its figures."""
        seen = []
        for key in given:
            if key == "color":
                seen.append(f"its colour is {now['color']['name']}")
            elif key == "widget":
                seen.append("its widget is on: they add it to their home screen from the app's menu (Add widget to home)" if now.get("widget") else "its widget is off")
            elif key in ("name", "icon"):
                seen.append(f"its {key} is {now[key]}")
            else:
                seen.append(f"{key} is {now['params'].get(key)}")
        said = f"Changed {now['name']}, and the app shows it now: {'; '.join(seen)}. Its data stays. The person sees the app's card under your answer; say it in a short sentence. "
        return Told(said + figures(now, book.settings.app_data_entries_told), facts={"app": book.row(app_id), "reminder": now.get("reminder")})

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
            if action in ("set", "params"):
                given = args.get(action)
                if not isinstance(given, dict) or not given:
                    return f"{action} must name at least one setting to change. Nothing was changed."
                try:
                    now = settle(book, app, given)
                except NeedsBuild as error:
                    return f"That is not a setting of {book.instance(app).name}: {error}. Nothing was changed. Call change_app with the person's words to have it built."
                return set_told(app, now, given)
            if action == "reminder":
                return told(app, book.set_reminder(app, args.get("reminder") or {}))
            if action == "fill":
                # Only the turn of a routine that fills this app writes its content, into the window it woke for (wake/fill.py).
                scope = TURN.get()
                if scope is None or not scope.fill or scope.fill.get("app") != app:
                    return "fill is written only by a routine that fills this app, in its own run. Nothing was kept."
                window = scope.fill
                now = book.add_fill(app, args.get("fill"), scope.routine, scope.agent, str(window["about"]), datetime.fromisoformat(str(window["valid_until"])))
                window["written"] = True
                return told(app, now)
        except AppError as error:
            return f"{error}. Nothing was changed."
        return "action is one of " + ", ".join(ACTIONS) + "."

    return run


TOKEN = re.compile(r"\{(\w+)\}")


def entry_words(book: AppBook, app: Instance, values: dict[str, Any]) -> str:
    """An entry as the person would say it, from the line its template writes: "250 ml", "Sentadilla · 60 x 8",
    "Bien · Deporte". A bare number takes the app's unit. Fields the line does not name follow it."""
    try:
        template = book.template(app.template)
        line = template.entry.line if template.entry else ""
    except AppError:
        line = ""
    # What follows the date and time of the line is the entry itself.
    shown = line.split(": ", 1)[1] if ": " in line else line.lstrip("- ")
    used = set(TOKEN.findall(shown))
    text = TOKEN.sub(lambda m: plain(values.get(m.group(1), "")), shown)
    text = re.sub(r"\s*\|\s*", " · ", text)
    text = re.sub(r"\[\s*✓?\s*\]|\[|\]", "", text)
    rest = [plain(v) for k, v in values.items() if k not in used and k not in ("date", "time", "undo")]
    parts = [p.strip(" ·") for p in [text, *rest] if p and p.strip(" ·")]
    said = " · ".join(parts)
    unit = str(app.params.get("unit") or "").strip()
    if unit and re.fullmatch(r"[+-]?[\d.,]+", said):
        said = f"{said} {unit}"
    return said


def describe_for(book: AppBook, settings: Any):
    def words(key: str, language: str | None, **fields: Any) -> str:
        return (in_language(settings.tool_questions.get(key) or {}, language) or "").format(**fields)

    def describe(args: dict[str, Any], language: str | None = None) -> Said:
        action = args.get("action", "read")
        try:
            app = book.match(str(args.get("app", ""))[:80])
            name = app.name
        except AppError:
            app, name = None, str(args.get("app", ""))
        if action == "add" and app is not None:
            values = args.get("values") or {}
            day = values.get("date")
            return Said("app_data.add", {"what": entry_words(book, app, values), "app": name}, [words("app_data.on", language, date=day)] if day else [])
        if action in ("set", "params") and app is not None:
            given = args.get(action) or {}
            labels = settings.app_setting_labels
            lines = []
            for k, v in given.items():
                if k in OWN:
                    shown = in_language(labels.get("on" if v else "off") or {}, language) if k == "widget" else plain(v)
                    if k == "color":
                        try:
                            shown = in_language(settings.app_colors[book.color_named(v)].names, language) or shown
                        except Exception:
                            pass
                    lines.append(f"{in_language(labels.get(k) or {}, language) or k}: {shown}")
                    continue
                try:
                    lines.append(f"{book.template(app.template).param_label(k, app.lang)}: {plain(v)}")
                except Exception:
                    lines.append(f"{k}: {plain(v)}")
            return Said(f"app_data.{action}", {"app": name}, lines)
        if action == "reminder":
            given = args.get("reminder") or {}
            if given.get("on") is False:
                return Said("app_data.reminder_off", {"app": name})
            lines = []
            if given.get("at"):
                lines.append(words("app_data.at", language, at=given["at"]))
            if given.get("every"):
                lines.append(words("app_data.every", language, every=plain(given["every"])))
            if given.get("start") and given.get("end"):
                lines.append(words("app_data.between", language, start=given["start"], end=given["end"]))
            return Said("app_data.reminder", {"app": name}, [" · ".join(lines)] if lines else [])
        if action == "undo":
            return Said("app_data.undo", {"app": name})
        if action == "fill":
            lines = [str(s.get("title") or s.get("key")) for s in ((args.get("fill") or {}).get("sections") or []) if isinstance(s, dict)]
            return Said("app_data.fill", {"app": name}, [", ".join(lines)] if lines else [])
        return Said("app_data.read", {"app": name})

    return describe


def action_of(args: dict[str, Any]) -> AppAction:
    return AppAction.READ if args.get("action", "read") == "read" else AppAction.CHANGE


SCHEMA = {
    "action": {"type": "string", "enum": ACTIONS},
    "values": {"type": "object"},
    "set": {"type": "object", "description": "The settings that change, by name: its params, name, icon, widget, color."},
    "params": {"type": "object"},
    "reminder": {"type": "object"},
    "fill": {"type": "object", "description": "For action fill: {sections: [{key, title, kind, ...its fields}], line}."},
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
        return scope_key(found, action_of(args)) if found else None

    def owner(caller: Any, args: dict[str, Any]) -> Permission | None:
        """The one rule for a caller and an app (apps/reach.py): the agent's level there against what the call needs."""
        found = matched(args)
        if found is None:
            return None
        return app_permission(caller, found, action_of(args))

    def offer(caller: Any, args: dict[str, Any], language: str | None) -> str | None:
        """"Siempre en Agua": offered to one of the person's agents for an app it has not got the level for."""
        found = matched(args)
        if found is None or isinstance(caller, AppCaller) or access_of(caller) is None:
            return None
        if app_permission(caller, found, action_of(args)) is not Permission.ASK:
            return None
        return (in_language(book.settings.ask_always, language) or "{app}").format(app=book.instance(found).name)

    def keep(caller: Any, args: dict[str, Any]) -> Any:
        """Raises the agent's level in the app to what the call needs, kept for every later call, and gives it back."""
        found = matched(args)
        access = access_of(caller)
        if found is None or access is None:
            return caller
        now = raised(access, found, action_of(args))
        if now is not access:
            AccessBook(book.settings).set_level(caller.id, found, now.level(found))
        return caller.model_copy(update={"access": now})

    return [
        define(
            NAME,
            TITLE,
            DESCRIPTION.format(which="one of the person's apps", colors=", ".join(book.settings.app_colors)),
            {"app": {"type": "string", "maxLength": 80, "description": "The app's name or id."}, **SCHEMA},
            Effect.WRITE,
            runner(book),
            ["app", "action"],
            describe=describe_for(book, book.settings),
            scope=scope,
            owner=owner,
            always=Always(offer, keep),
        ),
    ]

