"""What an agent does on the phone through Android intents (docs/DECISIONS.md, "An agent acts on the phone through
intents first"): open an app, set an alarm or a timer, put an event in the calendar, show a place or the way there,
share a text, dial a number, write an email or a message, open a link or a page of the settings.

Each action is a tool of its own, so the person gives each its Siempre, Preguntar or Nunca. The loop asks first as for
any tool (harness/loop.py); until the person chose, that question offers Siempre and Nunca, kept for that agent and
tool. Then the call goes to the phone the way a question card does (harness/asking.py): an `ask`
event with `kind: phone`, the action and its fields. The phone builds the intent (apps/android, phone/PhoneActions.kt),
starts it once the conversation is on screen, checks that another screen really came up, and answers with what showed
(`{done, app}`) or why nothing did (`{done: false, why}`). Only an answer that says it showed is told to the model as done.
When the phone does not answer within `phone_actions.answer_seconds`, the action waits in a queue until it can, never
past its time (tools/phone_queue.py). Opening an app finds the person's own apps in Medra first.

Every action declares here what it carries and how its question says it; the phone declares what it needs from Android
(a permission, an app that handles the intent). Nothing is sent or saved behind the person's back: the call opens the
other app's screen, already filled in, and the person presses its last button. Alarms and timers are set by the clock
app, which shows them.

The phone's capabilities that the person turned on (medra/capabilities.py: reading a photo, listening, speaking,
translating) are phone actions too, one per capability, with their permission decided by that module's one rule and the
person's Siempre or Nunca kept under `cap:<id>`. They give something back, so they never wait in the queue.
"""

from collections.abc import Callable
from dataclasses import dataclass
from datetime import date, datetime
from typing import Any
from urllib.parse import urlparse

from medra import capabilities
from medra.harness.asking import NOBODY, QUEUED, ask
from medra.harness.manifest import Effect, Grant, Permission, Runs
from medra.settings import Settings
from medra.tools.phone_queue import PhoneQueue, valid_until
from medra.tools.registry import CALLING, Always, Invalid, Said, ToolEntry, Words, define, in_language, language_code, plain

KIND = "phone"
NUMBER = r"^\+?[0-9 ()*#.-]{3,32}$"
EMAIL = r"^[^@\s,;]+@[^@\s,;]+\.[^@\s,;]+$"


@dataclass(frozen=True)
class Action:
    """One kind of action on the phone: its tool's name and its kind on the wire, the status line, what the model is told
    about it, its fields, what the call does to the world, how its question says it ([said], from the call's fields and
    the language), and whether the person finishes it in the other app ([finish]: they save, send or call)."""

    tool: str
    kind: str
    title: Words
    description: str
    params: dict[str, Any]
    required: list[str]
    effect: Effect
    said: Callable[[Settings, dict[str, Any], str | None], Said]
    finish: bool = False


def clock(hour: int, minute: int) -> str:
    return f"{hour}:{minute:02d}"


def length(seconds: int) -> str:
    """A timer's length as a person says it: 45 s, 10 min, 1 h 30 min."""
    hours, rest = divmod(seconds, 3600)
    minutes, secs = divmod(rest, 60)
    parts = [f"{hours} h" if hours else "", f"{minutes} min" if minutes else "", f"{secs} s" if secs else ""]
    return " ".join(p for p in parts if p)


def moment(text: str) -> datetime | date:
    """An event's start or end: a date and time (2026-10-24T18:00) or a whole day (2026-10-24)."""
    try:
        return datetime.fromisoformat(text) if "T" in text or " " in text.strip() else date.fromisoformat(text)
    except ValueError as error:
        raise Invalid(f"{text!r} is not a date (2026-10-24) or a date and time (2026-10-24T18:00) in the person's time zone") from error


def host_of(url: str) -> str:
    parsed = urlparse(url)
    if parsed.scheme not in ("http", "https") or not parsed.hostname:
        raise Invalid(f"{url!r} is not a web address: only http and https links open")
    return parsed.hostname.removeprefix("www.")


def short(settings: Settings, text: str) -> str:
    text = " ".join(str(text).split())
    limit = settings.phone_actions.detail_chars
    return text if len(text) <= limit else text[: limit - 1].rstrip() + "…"


def words(settings: Settings, key: str, language: str | None, **fields: Any) -> str:
    """One of the actions' words (`tool_questions`), filled in."""
    return (in_language(settings.tool_questions.get(key) or {}, language) or "").format(**fields)


def alarm_said(s: Settings, a: dict[str, Any], language: str | None) -> Said:
    time = clock(a["hour"], a["minute"])
    detail = []
    if a.get("days"):
        names = in_language(s.phone_actions.weekdays, language) or []
        days = ", ".join(names[d - 1] for d in sorted(set(a["days"])) if 0 < d <= len(names))
        detail.append(words(s, "phone_alarm.days", language, days=days))
    if a.get("label"):
        return Said("phone_alarm.label", {"time": time, "label": a["label"]}, detail)
    return Said("phone_alarm", {"time": time}, detail)


def timer_said(s: Settings, a: dict[str, Any], language: str | None) -> Said:
    if a.get("label"):
        return Said("phone_timer.label", {"length": length(a["seconds"]), "label": a["label"]})
    return Said("phone_timer", {"length": length(a["seconds"])})


def event_said(s: Settings, a: dict[str, Any], language: str | None) -> Said:
    start = moment(a["start"])
    if a.get("end"):
        end = moment(a["end"])
        if type(end) is not type(start) or end < start:
            raise Invalid("the event's end must be of the same kind as its start (both days, or both dates with times) and not before it")
    shape = in_language(s.phone_actions.date_formats, language) or "%Y-%m-%d"
    if isinstance(start, datetime):
        when = words(s, "phone_event.at", language, date=start.strftime(shape), time=clock(start.hour, start.minute))
    else:
        when = words(s, "phone_event.day", language, date=start.strftime(shape))
    detail = [a["location"]] if a.get("location") else []
    detail.append(words(s, "phone_event.confirm", language))
    return Said("phone_event", {"title": a["title"], "when": when}, detail)


def settings_said(s: Settings, a: dict[str, Any], language: str | None) -> Said:
    if a["page"] == "all":
        return Said("phone_settings.all")
    page = in_language(s.phone_actions.settings_pages.get(a["page"]) or {}, language) or a["page"]
    return Said("phone_settings", {"page": page})


def home_add_said(s: Settings, a: dict[str, Any], language: str | None) -> Said:
    piece = in_language(s.phone_actions.home_pieces.get(a["piece"]) or {}, language) or a["piece"]
    name = short(s, a.get("name", "")) if a.get("name") else ""
    return Said("phone_home_add.name" if name else "phone_home_add", {"piece": piece, "name": name})


def home_widget_said(s: Settings, a: dict[str, Any], language: str | None) -> Said:
    widget = short(s, a.get("widget", "")) if a.get("widget") else ""
    return Said("phone_home_add_widget.widget" if widget else "phone_home_add_widget", {"app": short(s, a["app"]), "widget": widget})


def actions(settings: Settings) -> list[Action]:
    """Every action the phone can do, one per kind. The phone has the same table (phone/PhoneActions.kt)."""
    p = settings.phone_actions
    name = {"type": "string", "minLength": 1, "maxLength": p.name_chars}
    text = {"type": "string", "minLength": 1, "maxLength": p.text_chars}
    label = {**name, "description": "A few words the clock shows with it, such as Gimnasio."}
    return [
        Action(
            "phone_open_app", "open_app", {"en": "Opening an app", "es": "Abriendo una app"},
            "Open an app by its name: one installed on the person's phone (WhatsApp, Spotify, Cámara), or one of their own apps in Medra (Agua), which opens inside Medra. The phone finds it among its apps.",
            {"name": {**name, "description": "The app's name as the phone shows it."}}, ["name"], Effect.READ,
            lambda s, a, lang: Said("phone_open_app", {"app": a["name"]}),
        ),
        Action(
            "phone_alarm", "alarm", {"en": "Setting an alarm", "es": "Poniendo una alarma"},
            "Set an alarm in the phone's clock app, which shows it. Give the hour in 24 hours.",
            {
                "hour": {"type": "integer", "minimum": 0, "maximum": 23},
                "minute": {"type": "integer", "minimum": 0, "maximum": 59},
                "label": label,
                "days": {"type": "array", "items": {"type": "integer", "minimum": 1, "maximum": 7}, "maxItems": 7, "uniqueItems": True, "description": "For an alarm that repeats: the days, 1 for Monday to 7 for Sunday."},
            },
            ["hour", "minute"], Effect.EXTERNAL, alarm_said,
        ),
        Action(
            "phone_timer", "timer", {"en": "Starting a timer", "es": "Poniendo un temporizador"},
            "Start a timer in the phone's clock app, which shows it counting down.",
            {"seconds": {"type": "integer", "minimum": 1, "maximum": 86_400, "description": "How long, in seconds."}, "label": label},
            ["seconds"], Effect.EXTERNAL, timer_said,
        ),
        Action(
            "phone_event", "event", {"en": "Adding to your calendar", "es": "Añadiendo a tu calendario"},
            "Open the phone's calendar with a new event filled in; the person saves it there. Times are in the person's time zone.",
            {
                "title": name,
                "start": {"type": "string", "maxLength": 32, "description": "2026-10-24T18:00, or 2026-10-24 for a whole day."},
                "end": {"type": "string", "maxLength": 32, "description": "Of the same kind as start. Left out, the calendar picks."},
                "location": name,
                "notes": text,
            },
            ["title", "start"], Effect.EXTERNAL, event_said, finish=True,
        ),
        Action(
            "phone_map", "map", {"en": "Opening the map", "es": "Abriendo el mapa"},
            "Show a place on the phone's map app, or the way there from where the person is.",
            {
                "place": {**name, "description": "An address or a place's name, with its town when it helps."},
                "directions": {"type": "boolean", "description": "True for the way there instead of the place."},
                "mode": {"type": "string", "enum": ["driving", "walking", "bicycling", "transit"], "description": "How the person goes, for directions."},
            },
            ["place"], Effect.EXTERNAL,
            lambda s, a, lang: Said("phone_map.directions" if a.get("directions") else "phone_map", {"place": a["place"]}),
        ),
        Action(
            "phone_share", "share", {"en": "Sharing", "es": "Compartiendo"},
            "Share a text from the phone: the person picks where (a chat, a note, an email) and sends it there. With app, it goes to that app.",
            {"text": text, "app": {**name, "description": "The app to share to, by the name the phone shows. Left out, the person picks."}},
            ["text"], Effect.EXTERNAL,
            lambda s, a, lang: Said("phone_share.app" if a.get("app") else "phone_share", {"app": a.get("app", "")}, [short(s, a["text"])]),
            finish=True,
        ),
        Action(
            "phone_dial", "dial", {"en": "Opening the phone", "es": "Abriendo el teléfono"},
            "Open the phone app with a number ready to call. It never calls: the person does.",
            {"number": {"type": "string", "pattern": NUMBER, "description": "The number, with its country code when it has one."}},
            ["number"], Effect.EXTERNAL,
            lambda s, a, lang: Said("phone_dial", {"number": a["number"]}, [words(s, "phone_dial.confirm", lang)]),
            finish=True,
        ),
        Action(
            "phone_email", "email", {"en": "Writing an email", "es": "Escribiendo un correo"},
            "Open the phone's email app with an email written; the person sends it.",
            {
                "to": {"type": "array", "items": {"type": "string", "pattern": EMAIL}, "minItems": 1, "maxItems": 10},
                "subject": name,
                "body": text,
            },
            ["to"], Effect.EXTERNAL,
            lambda s, a, lang: Said("phone_email", {"to": a["to"]}, [line for line in (a.get("subject"), short(s, a.get("body", "")) if a.get("body") else "") if line] + [words(s, "phone_send.confirm", lang)]),
            finish=True,
        ),
        Action(
            "phone_sms", "sms", {"en": "Writing a message", "es": "Escribiendo un SMS"},
            "Open the phone's messages app with a text message written; the person sends it.",
            {"to": {"type": "string", "pattern": NUMBER, "description": "The phone number."}, "body": text},
            ["to", "body"], Effect.EXTERNAL,
            lambda s, a, lang: Said("phone_sms", {"to": a["to"]}, [short(s, a["body"]), words(s, "phone_send.confirm", lang)]),
            finish=True,
        ),
        Action(
            "phone_open_url", "url", {"en": "Opening a link", "es": "Abriendo un enlace"},
            "Open a web address on the phone, in the app that handles it or the browser. Only http and https.",
            {"url": {"type": "string", "minLength": 8, "maxLength": 2000, "pattern": "^https?://"}},
            ["url"], Effect.EXTERNAL,
            lambda s, a, lang: Said("phone_open_url", {"host": host_of(a["url"])}, [short(s, a["url"])]),
        ),
        Action(
            "phone_home_add", "home_add", {"en": "Adding to your home", "es": "Añadiendo a tu inicio"},
            "Put a piece on the person's home screen, at the first free place of the page. The pieces are the ones that need no file: a clock, a note with words, a counter. The phone says where it went, or that there was no room.",
            {
                "piece": {"type": "string", "enum": list(settings.phone_actions.home_pieces)},
                "name": {**name, "description": "For a note, its words; for a counter, the name shown over the number. A clock has none."},
            },
            ["piece"], Effect.EXTERNAL, home_add_said,
        ),
        Action(
            "phone_home_move", "home_move", {"en": "Moving on your home", "es": "Moviendo en tu inicio"},
            "Move a clock, a note or a counter on the person's home to another page, or to a cell of it. Without a cell it goes to the first free place of that page; the phone says if there is no room.",
            {
                "name": {**name, "description": "The note's words, the counter's name, or the kind (clock)."},
                "page": {"type": "integer", "minimum": 1, "maximum": 20, "description": "The page to go to, counting from 1. Left out, it stays on its page."},
                "row": {"type": "integer", "minimum": 1, "maximum": 12, "description": "The row of the cell, from the top, counting from 1. Give it with col."},
                "col": {"type": "integer", "minimum": 1, "maximum": 12, "description": "The column of the cell, from the left, counting from 1."},
            },
            ["name"], Effect.EXTERNAL,
            lambda s, a, lang: Said("phone_home_move", {"name": short(s, a["name"]), "page": a.get("page", "")}),
        ),
        Action(
            "phone_home_add_image", "home_add_image", {"en": "Adding a picture", "es": "Añadiendo una imagen"},
            "Put a picture on the person's home as a big piece, at the first free place. Give the address of an image (https): one found with the image search, or one the person gave. The phone downloads it, keeps it on the phone and shows it; say where it came from if it is not the person's own.",
            {
                "url": {"type": "string", "minLength": 8, "maxLength": 2000, "pattern": "^https://", "description": "The address of the image itself, not of a page that holds it."},
                "name": {**name, "description": "A short name for it (what it shows), so it can be moved or taken off later."},
            },
            ["url"], Effect.EXTERNAL,
            lambda s, a, lang: Said("phone_home_add_image.name" if a.get("name") else "phone_home_add_image", {"host": host_of(a["url"]), "name": short(s, a.get("name", ""))}, [short(s, a["url"])]),
        ),
        Action(
            "phone_home_widgets", "home_widgets", {"en": "Looking at the widgets", "es": "Mirando los widgets"},
            "List the widgets the person's other apps offer (Spotify, the calendar...), with their size in cells. Give an app's name to see only its widgets. Read this before putting one on the home.",
            {"app": {**name, "description": "An app's name, to list only its widgets. Left out, every app's."}}, [], Effect.READ,
            lambda s, a, lang: Said("phone_home_widgets.app" if a.get("app") else "phone_home_widgets", {"app": short(s, a.get("app", ""))}),
        ),
        Action(
            "phone_home_add_widget", "home_add_widget", {"en": "Adding a widget", "es": "Añadiendo un widget"},
            "Put another app's widget (Spotify's player, a calendar...) on the person's home, at the first free place. Android may ask the person to allow it, or the widget may open its own settings: they finish that on the phone, and the answer says whether they did. Use home_widgets first to know what exists.",
            {"app": {**name, "description": "The app's name as the phone shows it."}, "widget": {**name, "description": "The widget's name, when the app offers more than one."}},
            ["app"], Effect.EXTERNAL, home_widget_said,
        ),
        Action(
            "phone_home_remove", "home_remove", {"en": "Taking off your home", "es": "Quitando de tu inicio"},
            "Take a piece off the person's home screen by the words or name it shows: only a clock, a note or a counter put there, never an app. Nothing is deleted from the phone.",
            {"name": {**name, "description": "The note's words, the counter's name, or the piece's kind (clock) when it has no words."}},
            ["name"], Effect.EXTERNAL,
            lambda s, a, lang: Said("phone_home_remove", {"name": short(s, a["name"])}),
        ),
        Action(
            "phone_settings", "settings", {"en": "Opening the settings", "es": "Abriendo los ajustes"},
            "Open a page of the phone's settings for the person to change something there themselves.",
            {"page": {"type": "string", "enum": list(settings.phone_actions.settings_pages)}},
            ["page"], Effect.EXTERNAL, settings_said,
        ),
    ]


def action_line(settings: Settings, action: Action, args: dict[str, Any], language: str | None) -> str:
    """What the call does, as one line in the person's language with its first letter up: "Poner una alarma a las 7:00
    «Gimnasio»". The phone shows it while it acts and after, and a notification says it while the person is away."""
    return said_line(settings, action.said(settings, args, language), language)


def said_line(settings: Settings, said: Said, language: str | None) -> str:
    """What a call on the phone does, from its words (`tool_questions`), as one line with its first letter up."""
    line = (in_language(settings.tool_questions.get(said.what) or {}, language) or said.what).format(**{k: plain(v) for k, v in said.fields.items()})
    return line[:1].upper() + line[1:]


# What an app to open is, as the phone is told (`target.kind`): one of the person's apps in Medra, or one installed.
OWN = "medra"
INSTALLED = "installed"


def told(settings: Settings, action: Action, line: str, answer: Any, target: dict[str, Any] | None = None, until: datetime | None = None) -> str:
    """What the model is told once the phone answered, from the phone's own report of what showed."""
    t = settings.phone_actions.told
    if answer is NOBODY:
        return t["nobody"]
    if answer is QUEUED:
        return t["queued"].format(action=line, until=clock(until.hour, until.minute) if until else "")
    if not isinstance(answer, dict):
        return t["unanswered"].format(seconds=int(settings.phone_actions.answer_seconds))
    if answer.get("done") is True and action.kind == "home_widgets":
        rows = (answer.get("result") or {}).get("widgets") or []
        if not rows:
            return t["widgets_none"].format(filter="")
        lines = "\n".join(f"- {r.get('app', '')}: {r.get('widget', '')} ({r.get('columns', '?')}x{r.get('rows', '?')})" for r in rows[: settings.phone_actions.widget_rows])
        return t["widgets"].format(list=lines)
    if answer.get("done") is True:
        if target and target.get("kind") == OWN:
            return t["own_app"].format(app=target.get("name") or "", action=line)
        app = str(answer.get("app") or "").strip()
        said = t["done"].format(action=line, app=app) if app else t["done_unnamed"].format(action=line)
        return said + (t["finish"] if action.finish else "")
    why = str(answer.get("why") or "failed")
    candidates = ", ".join(str(c) for c in answer.get("candidates") or []) or "none"
    if action.kind == "home_add_widget" and why in ("no_match", "several", "cancelled"):
        why = {"no_match": "no_widget", "several": "several_widgets", "cancelled": "cancelled_widget"}[why]
    key = why if why in ("no_app", "no_match", "several", "not_shown", "no_widget", "several_widgets", "cancelled_widget") else "failed"
    return t[key].format(action=line, name=answer.get("name") or "", candidates=candidates, error=str(answer.get("error") or why)[:200])


def capability_told(settings: Settings, contract: "capabilities.Contract", answer: Any) -> str:
    """What the model is told of a capability's answer: what came back (`{done: true, result}`), or why nothing did
    (`{done: false, why, error}`, why being one of capabilities.ERRORS)."""
    t, s = settings.capabilities.told, settings.phone_actions.told
    if answer is NOBODY:
        return s["nobody"]
    if not isinstance(answer, dict):
        return s["unanswered"].format(seconds=int(settings.phone_actions.answer_seconds))
    if answer.get("done") is not True:
        why = str(answer.get("why") or "failed")
        key = why if why in capabilities.ERRORS else "failed"
        return t[key].format(error=str(answer.get("error") or why)[:200])
    result = answer.get("result") if isinstance(answer.get("result"), dict) else {}
    text = str(result.get("text") or "").strip()
    if contract.id == "speak":
        return t["speak"]
    if contract.id == "translate":
        return t["translate"].format(source=result.get("from") or "", target=result.get("to") or "", text=text)
    return t[contract.id].format(text=text) if text else t[f"{contract.id}_empty"]


class Queueing:
    """Holds one call's action in the queue (tools/phone_queue.py) while it waits for the phone (harness/asking.Holding)."""

    def __init__(self, queue: PhoneQueue, row: dict[str, Any]):
        self.queue, self.row = queue, row
        self.held: dict[str, Any] | None = None

    def hold(self, question_id: str, conversation: str, run: str) -> None:
        self.held = self.queue.add({**self.row, "id": question_id, "conversation": conversation, "run": run})

    def release(self, question_id: str) -> None:
        self.queue.take(question_id)


def phone_tools(
    settings: Settings,
    own_app: Callable[[str], tuple[str, str] | None] | None = None,
    queue: PhoneQueue | None = None,
    choices: Any = None,
    away: Callable[[dict[str, Any]], Any] | None = None,
) -> list[ToolEntry]:
    """One tool per action. Each sends its fields to the phone and tells the model what the phone says really showed.

    [own_app] finds one of the person's apps in Medra by its whole name, as (id, name): opening an app tries it first.
    [queue] keeps an action the phone could not do at once, until it can (tools/phone_queue.py). [choices] keeps the
    person's Siempre or Nunca for each action and agent (apps/access.AccessBook): until they made one, the action's
    question offers both besides "Solo esta vez". [away] is told of an action left waiting in the queue, to send the
    person a notification (tools/phone_queue.tell_away)."""
    if not settings.phone_actions.enabled:
        return []
    p = settings.phone_actions

    def entry(action: Action) -> ToolEntry:
        def describe(args: dict[str, Any], language: str | None = None) -> Said:
            return action.said(settings, args, language)

        async def run(args: dict[str, Any]) -> str:
            calling = CALLING.get()
            language = language_code(calling.language if calling else None) or language_code(settings.language) or "en"
            try:
                line = action_line(settings, action, args, language)
            except Invalid as error:  # a call that cannot work goes back to the model, which can correct it
                return str(error)
            fields = {k: v for k, v in args.items() if v not in (None, "", [])}
            body: dict[str, Any] = {"action": action.kind, "params": fields, "title": line, "detail": ""}
            target = None
            if action.kind == "open_app":
                found = own_app(str(args.get("name", ""))) if own_app is not None and p.own_apps else None
                target = {"kind": OWN, "id": found[0], "name": found[1]} if found else {"kind": INSTALLED}
                body["target"] = target
            until = None
            holding = None
            if queue is not None:
                now = queue.now()
                until = valid_until(settings, action.kind, fields, now)
                body["until"] = until.isoformat(timespec="seconds")
                agent = getattr(calling.agent, "id", None) if calling else None
                row = {"action": action.kind, "params": fields, "title": line, "target": target, "until": body["until"], "at": now.isoformat(timespec="seconds"), "agent": agent, "language": language}
                holding = Queueing(queue, row)
            answer = await ask(KIND, body, p.answer_seconds, holding)
            if answer is QUEUED and away is not None and holding is not None and holding.held is not None:
                away(holding.held)
            return told(settings, action, line, answer, target, until)

        return define(action.tool, action.title, action.description, action.params, action.effect, run, action.required, describe=describe, runs=Runs.PHONE, always=first_choice(action.tool))

    def first_choice(grant: str) -> Always | None:
        """The first question's Siempre and Nunca for [grant] (an action's tool, or a capability's `cap:<id>`), kept for
        the agent until the person changes it, or None without a place to keep them."""
        if choices is None:
            return None

        def offer(key: str) -> Callable[[Any, dict[str, Any], str | None], str | None]:
            def words(agent: Any, _args: dict[str, Any], language: str | None) -> str | None:
                # Only an agent of the person's (one whose app access is set) keeps choices, and only until they made one.
                agent_id = getattr(agent, "id", None)
                if getattr(agent, "access", None) is None or not agent_id or grant in choices.tool_choices(agent_id):
                    return None
                said = p.first_choice.get(language_code(language)) or p.first_choice.get("en") or {}
                return said.get(key)

            return words

        def keep(choice: Permission) -> Callable[[Any, dict[str, Any]], Any]:
            def kept(agent: Any, _args: dict[str, Any]) -> Any:
                # The person's choice for this agent, read before the agent's own grants (AgentBook._reaching).
                choices.set_tool(agent.id, grant, choice)
                grants = [Grant(tool=grant, permission=choice)] + [g for g in agent.grants if g.tool != grant]
                return agent.model_copy(update={"grants": grants})

            return kept

        return Always(offer("always"), keep(Permission.ALLOW), offer("never"), keep(Permission.DENY))

    def capability(contract: capabilities.Contract) -> ToolEntry:
        """A capability as a phone action (medra/capabilities.py): sent to the phone like the others, never queued, since
        a photo to read or a voice to hear is for now, and allowed by the one rule for capabilities."""
        grant = capabilities.key(contract.id)

        def describe(args: dict[str, Any], language: str | None = None) -> Said:
            return Said(contract.tool, {"target": args.get("to", "")})

        async def run(args: dict[str, Any]) -> str:
            calling = CALLING.get()
            language = language_code(calling.language if calling else None) or language_code(settings.language) or "en"
            line = said_line(settings, describe(args, language), language)
            fields = {k: v for k, v in args.items() if v not in (None, "", [])}
            body = {"action": contract.id, "params": fields, "title": line, "detail": "", "options": capabilities.options(settings, contract.id)}
            return capability_told(settings, contract, await ask(KIND, body, p.answer_seconds))

        def owner(caller: Any, _args: dict[str, Any]) -> Permission | None:
            return capabilities.decide(settings, caller, contract.id, capabilities.Kind.AGENT).permission

        return define(contract.tool, contract.title, contract.description, contract.params, contract.effect, run, contract.required, describe=describe, scope=lambda _a: grant, owner=owner, runs=Runs.PHONE, always=first_choice(grant))

    return [entry(a) for a in actions(settings)] + [capability(c) for c in capabilities.on(settings)]

