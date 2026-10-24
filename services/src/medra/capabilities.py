"""What the phone can do with a small model of its own, as resources an app or an agent is given (docs/DECISIONS.md,
"Small on-device models are a resource"): reading the text in a photo (ocr), listening (listen), reading aloud
(speak) and translating (translate).

This module is the contract the phone fills (batches 5.2 and 5.3): each capability's id, the bridge call an app's part
makes, the phone action an agent calls, their arguments, what comes back and how a call fails. The person's settings
(`capabilities.<id>`) say which are on and how each works; nothing here runs a model.

Who may use one is decided by one rule, `decide`, for every kind of caller:

- An app's part on the phone declares `cap:<id>` among its tools, as it declares `network:<host>` and `app:<id>`, and
  the person's answer for that app and that key decides (Siempre or Nunca kept with the app, Solo esta vez asked again).
- An agent has the phone action (`phone_ocr`) or the key among its tools; the person's Siempre or Nunca for it is kept
  under `cap:<id>` for that agent, and until then its autonomy asks.
- The web demo runs a part without a phone, so every call there fails as unavailable.

A capability that is off fails for everyone, the same way a missing grant does, so a part cannot tell the two apart.
"""

from dataclasses import dataclass
from enum import StrEnum
from typing import Any, NamedTuple

from mcp.types import Tool

from medra.harness.manifest import META_KEY, AppCaller, Effect, Permission, Runs, decide_call
from medra.settings import Settings

KEY = "cap:"  # `cap:<id>` among an app's tools, and the grant an app or an agent keeps for it


class Kind(StrEnum):
    """Who calls a capability: an app's part on the phone, an agent, or an app's part in the web demo."""

    APP = "app"
    AGENT = "agent"
    WEB = "web"


class Why(StrEnum):
    """Why a call gets the permission it gets. The bridge only says `denied` or `unavailable` (bridge_error)."""

    ALLOWED = "allowed"
    ASK = "ask"
    DENIED = "denied"  # the person said Nunca for this caller
    OFF = "off"  # the person has not turned the capability on
    UNKNOWN = "unknown"  # no capability has this id
    NOT_DECLARED = "not_declared"  # the app's parts do not declare cap:<id>, or the agent does not have it
    UNAVAILABLE = "unavailable"  # the host cannot do it (the web demo)


class Verdict(NamedTuple):
    permission: Permission
    why: Why


# How a call fails, as the bridge rejects it (`error.code`) and the phone answers an agent's call (`why`).
ERRORS: dict[str, str] = {
    "denied": "The capability is off, the app does not declare it, or the person has not allowed it (yet, or said Nunca). A part cannot tell which.",
    "unavailable": "This host cannot do it: the web demo, a phone without the model or Play services, or a language it cannot get now (with wifi_only, off Wi-Fi).",
    "cancelled": "The person closed the photo picker or the speech dialog, or a newer call interrupted this one.",
    "invalid": "The arguments are wrong: no text, a text past max_chars, a picture that is not an image, a language code the phone does not know.",
    "failed": "Anything else; `error.message` says what.",
}

LANGUAGE = {"type": "string", "maxLength": 16, "pattern": "^[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8})*$"}


@dataclass(frozen=True)
class Contract:
    """One capability: its id (the settings group and the key `cap:<id>`), the bridge call ([method], [bridge] as the
    builder and bridge.md show it), the agent's phone action ([tool], its [title] by language, [description], [params]
    and [required]), what a call gives back ([result], a JSON Schema) and what a call does to the world ([effect])."""

    id: str
    method: str
    bridge: str
    tool: str
    title: dict[str, str]
    description: str
    params: dict[str, Any]
    required: list[str]
    result: dict[str, Any]
    effect: Effect


def text_param(description: str) -> dict[str, Any]:
    return {"type": "string", "minLength": 1, "description": description}


CONTRACTS: tuple[Contract, ...] = (
    Contract(
        "ocr",
        "ocr",
        "medra.ocr(image?) → { text, blocks: [{ text, box: { x, y, width, height } }] }. image is a data: URL of a picture; left out, the phone opens its photo picker.",
        "phone_ocr",
        {"en": "Reading a photo", "es": "Leyendo una foto"},
        "Read the text in a photo on the person's phone: the phone opens its photo picker, the person picks one, and the text in it comes back. Nothing leaves the phone but the text.",
        {"prompt": {"type": "string", "maxLength": 200, "description": "A few words the phone shows while the person picks, such as El tique de la compra."}},
        [],
        {
            "type": "object",
            "properties": {
                "text": {"type": "string"},
                "blocks": {
                    "type": "array",
                    "items": {
                        "type": "object",
                        "properties": {"text": {"type": "string"}, "box": {"type": "object", "properties": {k: {"type": "number"} for k in ("x", "y", "width", "height")}}},
                        "required": ["text"],
                    },
                },
            },
            "required": ["text", "blocks"],
        },
        Effect.EXTERNAL,
    ),
    Contract(
        "listen",
        "listen",
        "medra.listen(opts?) → { text, alternatives: [string], language }. opts: { language, prompt }.",
        "phone_listen",
        {"en": "Listening", "es": "Escuchando"},
        "Listen to the person on the phone and get what they said as text. The phone shows that it is listening.",
        {"prompt": {"type": "string", "maxLength": 200, "description": "A few words the phone shows while it listens."}, "language": {**LANGUAGE, "description": "The language to listen for (es-ES). Left out, the person's."}},
        [],
        {"type": "object", "properties": {"text": {"type": "string"}, "alternatives": {"type": "array", "items": {"type": "string"}}, "language": {"type": "string"}}, "required": ["text"]},
        Effect.EXTERNAL,
    ),
    Contract(
        "speak",
        "speak",
        "medra.speak(text, opts?) → { spoken: true }, once it has finished. opts: { language, rate, pitch }. A new call stops the one before, which fails as cancelled.",
        "phone_speak",
        {"en": "Reading aloud", "es": "Leyendo en voz alta"},
        "Read a text aloud with the phone's voice.",
        {"text": text_param("What to read aloud."), "language": {**LANGUAGE, "description": "The voice's language (es-ES). Left out, the person's."}},
        ["text"],
        {"type": "object", "properties": {"spoken": {"type": "boolean"}}, "required": ["spoken"]},
        Effect.EXTERNAL,
    ),
    Contract(
        "translate",
        "translate",
        "medra.translate(text, { to, from? }) → { text, from, to }. Codes such as es and en; from left out, the phone finds it.",
        "phone_translate",
        {"en": "Translating", "es": "Traduciendo"},
        "Translate a text on the person's phone, without sending it anywhere.",
        {"text": text_param("The text to translate."), "to": {**LANGUAGE, "description": "The language to translate into (en)."}, "from": {**LANGUAGE, "description": "The text's language. Left out, the phone finds it."}},
        ["text", "to"],
        {"type": "object", "properties": {"text": {"type": "string"}, "from": {"type": "string"}, "to": {"type": "string"}}, "required": ["text", "from", "to"]},
        Effect.EXTERNAL,
    ),
)

BY_ID: dict[str, Contract] = {c.id: c for c in CONTRACTS}
BY_TOOL: dict[str, Contract] = {c.tool: c for c in CONTRACTS}


def key(cap_id: str) -> str:
    return KEY + cap_id


def declared(tools: list[str]) -> list[str]:
    """The capabilities among an app's tools: `cap:ocr` is ocr."""
    return [t[len(KEY) :] for t in tools if t.startswith(KEY)]


def settings_of(settings: Settings, cap_id: str) -> Any:
    return getattr(settings.capabilities, cap_id, None) if cap_id in BY_ID else None


def is_on(settings: Settings, cap_id: str) -> bool:
    group = settings_of(settings, cap_id)
    return bool(group is not None and group.on)


def on(settings: Settings) -> list[Contract]:
    """The capabilities the person turned on, in the contract's order."""
    return [c for c in CONTRACTS if is_on(settings, c.id)]


def options(settings: Settings, cap_id: str) -> dict[str, Any]:
    """How the capability works, as the person set it: every setting of its group but `on`."""
    group = settings_of(settings, cap_id)
    return group.model_dump(mode="json", exclude={"on"}) if group is not None else {}


def tool_of(contract: Contract) -> Tool:
    """The capability as a tool the permission rule reads: the agent's phone action, whose call the phone performs."""
    meta = {"runs": Runs.PHONE.value, "effect": contract.effect.value, "connections": [], "undoable": False, "source": "builtin"}
    schema = {"type": "object", "properties": contract.params, "required": contract.required, "additionalProperties": False}
    return Tool(name=contract.tool, title=contract.title["en"], description=contract.description, input_schema=schema, meta={META_KEY: meta})


def kind_of(caller: Any, web: bool = False) -> Kind:
    if isinstance(caller, AppCaller):
        return Kind.WEB if web else Kind.APP
    return Kind.AGENT


def decide(settings: Settings, caller: Any, cap_id: str, kind: Kind | None = None) -> Verdict:
    """The one rule for whether [caller] may use capability [cap_id], for every kind of caller ([kind], from the caller
    when left out): an id no capability has, or one that is off, is denied for everyone; the web demo cannot do any;
    then the caller must have it (an app declares `cap:<id>`, an agent has the phone action or the key), and the
    person's answer kept under `cap:<id>` (or the tool's name), then the caller's autonomy, decide (decide_call)."""
    contract = BY_ID.get(cap_id)
    if contract is None:
        return Verdict(Permission.DENY, Why.UNKNOWN)
    if not is_on(settings, cap_id):
        return Verdict(Permission.DENY, Why.OFF)
    kind = kind or kind_of(caller)
    if kind is Kind.WEB:
        return Verdict(Permission.DENY, Why.UNAVAILABLE)
    wanted = key(cap_id)
    tools = list(getattr(caller, "tools", []) or [])
    if wanted not in tools and (kind is Kind.APP or contract.tool not in tools):
        return Verdict(Permission.DENY, Why.NOT_DECLARED)
    # An app has the capability only through its key; the tool's name in its list is no declaration.
    tool = tool_of(contract) if kind is Kind.AGENT else tool_of(contract).model_copy(update={"name": wanted})
    permission = decide_call(caller, tool, wanted)
    why = {Permission.ALLOW: Why.ALLOWED, Permission.ASK: Why.ASK, Permission.DENY: Why.DENIED}[permission]
    return Verdict(permission, why)


def bridge_error(verdict: Verdict) -> str | None:
    """The code a bridge call fails with for [verdict], or None when it may go on (allowed, or asked first). Off, not
    declared and Nunca all read as denied, so a part cannot tell a capability that is off from a missing grant."""
    if verdict.permission is not Permission.DENY:
        return None
    return "unavailable" if verdict.why is Why.UNAVAILABLE else "denied"


def listing(settings: Settings, language: str | None = None) -> list[dict[str, Any]]:
    """Every capability as the phone reads it (GET /capabilities): id, the bridge call, the agent's action, whether it is
    on, its options and its title in [language]."""
    code = (language or "").split("-")[0].lower()
    return [
        {"id": c.id, "method": c.method, "tool": c.tool, "key": key(c.id), "on": is_on(settings, c.id), "options": options(settings, c.id), "title": c.title.get(code) or c.title["en"]}
        for c in CONTRACTS
    ]


def for_builder(settings: Settings) -> str:
    """What the app builder is told of the capabilities that are on, or nothing when none is."""
    lines = [f"- cap:{c.id}: {c.bridge}" for c in on(settings)]
    return settings.prompts.app_maker_capabilities.format(capabilities="\n".join(lines)) if lines else ""
