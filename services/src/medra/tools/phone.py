"""What an agent does on the phone through Android intents (docs/DECISIONS.md, "An agent acts on the phone through
intents first"): open an app, set an alarm or a timer, put an event in the calendar, show a place or the way there,
share a text, dial a number, write an email or a message, open a link or a page of the settings.

Each action is a tool of its own, so the person gives each its Siempre, Preguntar or Nunca. The loop asks first as for
any tool (harness/loop.py). Then the call goes to the phone the way a question card does (harness/asking.py): an `ask`
event with `kind: phone`, the action and its fields. The phone builds the intent (apps/android, phone/PhoneActions.kt),
starts it once the conversation is on screen, checks that another screen really came up, and answers with what showed
(`{done, app}`) or why nothing did (`{done: false, why}`). Only an answer that says it showed is told to the model as done.

Every action declares here what it carries and how its question says it; the phone declares what it needs from Android
(a permission, an app that handles the intent). Nothing is sent or saved behind the person's back: the call opens the
other app's screen, already filled in, and the person presses its last button. Alarms and timers are set by the clock
app, which shows them.
"""

from collections.abc import Callable
from dataclasses import dataclass
from datetime import date, datetime
from typing import Any
from urllib.parse import urlparse

from medra.harness.asking import NOBODY, ask
from medra.harness.manifest import Effect, Runs
from medra.settings import Settings
from medra.tools.registry import CALLING, Invalid, Said, ToolEntry, Words, define, in_language, language_code, plain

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


def actions(settings: Settings) -> list[Action]:
    """Every action the phone can do, one per kind. The phone has the same table (phone/PhoneActions.kt)."""
    p = settings.phone_actions
    name = {"type": "string", "minLength": 1, "maxLength": p.name_chars}
    text = {"type": "string", "minLength": 1, "maxLength": p.text_chars}
    label = {**name, "description": "A few words the clock shows with it, such as Gimnasio."}
    return [
        Action(
            "phone_open_app", "open_app", {"en": "Opening an app", "es": "Abriendo una app"},
            "Open an app installed on the person's phone, by the name it has there (WhatsApp, Spotify, Cámara). The phone finds it among its apps.",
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
            "phone_settings", "settings", {"en": "Opening the settings", "es": "Abriendo los ajustes"},
            "Open a page of the phone's settings for the person to change something there themselves.",
            {"page": {"type": "string", "enum": list(settings.phone_actions.settings_pages)}},
            ["page"], Effect.EXTERNAL, settings_said,
        ),
    ]


def action_line(settings: Settings, action: Action, args: dict[str, Any], language: str | None) -> str:
    """What the call does, as one line in the person's language with its first letter up: "Poner una alarma a las 7:00
    «Gimnasio»". The phone shows it while it acts and after, and a notification says it while the person is away."""
    said = action.said(settings, args, language)
    words_for = settings.tool_questions.get(said.what) or {}
    line = (in_language(words_for, language) or said.what).format(**{k: plain(v) for k, v in said.fields.items()})
    return line[:1].upper() + line[1:]


def told(settings: Settings, action: Action, line: str, answer: Any) -> str:
    """What the model is told once the phone answered, from the phone's own report of what showed."""
    t = settings.phone_actions.told
    if answer is NOBODY:
        return t["nobody"]
    if not isinstance(answer, dict):
        return t["unanswered"].format(seconds=int(settings.phone_actions.wait_seconds))
    if answer.get("done") is True:
        app = str(answer.get("app") or "").strip()
        said = t["done"].format(action=line, app=app) if app else t["done_unnamed"].format(action=line)
        return said + (t["finish"] if action.finish else "")
    why = str(answer.get("why") or "failed")
    candidates = ", ".join(str(c) for c in answer.get("candidates") or []) or "none"
    key = why if why in ("no_app", "no_match", "several", "not_shown") else "failed"
    return t[key].format(action=line, name=answer.get("name") or "", candidates=candidates, error=str(answer.get("error") or why)[:200])


def phone_tools(settings: Settings) -> list[ToolEntry]:
    """One tool per action. Each sends its fields to the phone and tells the model what the phone says really showed."""
    if not settings.phone_actions.enabled:
        return []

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
            answer = await ask(KIND, {"action": action.kind, "params": fields, "title": line, "detail": ""}, settings.phone_actions.wait_seconds)
            return told(settings, action, line, answer)

        return define(action.tool, action.title, action.description, action.params, action.effect, run, action.required, describe=describe, runs=Runs.PHONE)

    return [entry(a) for a in actions(settings)]

