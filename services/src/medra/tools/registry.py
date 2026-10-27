"""The tools an agent can use. Each is an MCP tool (a name, a description and a JSON Schema) and a function that runs it."""

import contextvars
import json
import re
from collections.abc import Awaitable, Callable
from dataclasses import dataclass
from typing import Any, NamedTuple

from mcp.types import Tool

from medra.harness.manifest import META_KEY, Effect, Permission, Runs, decide_call

Run = Callable[[dict[str, Any]], Awaitable[str]]


class Said(NamedTuple):
    """What a call would do, in the person's words, for the question card: [what] names its words in the settings
    (`tool_questions`, "app_data.add"), which [fields] fill ("apuntar {what} en {app}"), and [detail] is a few plain lines
    under it (the text of a note, the address it opens). harness/loop.py `question_for` is the one place that words a card
    from it: "{agent} quiere {action}". Never the call's raw arguments."""

    what: str
    fields: dict[str, Any] = {}
    detail: list[str] = []
    # The language the detail is written in, when it is not the conversation's (an app's words are in the app's
    # language): the card then says all of it in that language.
    language: str | None = None


def plain(value: Any) -> str:
    """A value as plain words for a person: a list is its items with commas, an object its values, a yes/no a word-free
    mark, and never brackets, braces or quotes."""
    if isinstance(value, bool):
        return "✓" if value else "✗"
    if isinstance(value, float) and value.is_integer():
        return str(int(value))
    if isinstance(value, dict):
        return ", ".join(plain(v) for v in value.values() if v not in (None, "", [], {}))
    if isinstance(value, (list, tuple)):
        return ", ".join(plain(v) for v in value if v not in (None, "", [], {}))
    return " ".join(str(value).split()) if value is not None else ""


def name_in_words(name: str) -> str:
    """A name as words, for one with no title: `list_events` is "List events"."""
    words = re.sub(r"([a-z])([A-Z])", r"\1 \2", name).replace("_", " ").replace("-", " ").replace(".", " ").split()
    text = " ".join(words).lower()
    return text[:1].upper() + text[1:]


def plain_line(key: str, value: Any) -> str:
    """One detail of a call whose tool has no words of its own: its name in words and its value in plain words."""
    shown = plain(value)
    return f"{name_in_words(key)}: {shown}" if shown else ""


# What a call would do, given the call's arguments and the conversation's language (a code such as "es"). Every tool an
# agent can be asked about has one (tests/test_questions.py).
Describe = Callable[..., Said | None]


def says(what: str, fields: dict[str, str] | None = None, detail: list[str] | None = None) -> Describe:
    """A describe for a tool whose words take the call's arguments as they are: [fields] fills the action's words from
    the arguments they name ({"note": "name"}), and [detail] lists the arguments shown under it, in plain words."""

    def describe(args: dict[str, Any], language: str | None = None) -> Said:
        filled = {key: plain(args.get(name, "")) for key, name in (fields or {}).items()}
        return Said(what, filled, [plain(args[name]) for name in detail or [] if args.get(name) not in (None, "", [], {})])

    return describe


@dataclass(frozen=True)
class Always:
    """For a call whose permission the thing it reaches sets (an app): the words of the answer that keeps a yes for it
    ("Siempre en Agua"), or None when there is none to keep, and what keeping it does. [keep] saves the yes and gives
    back the caller as it is now, so the rest of the turn does not ask again."""

    offer: Callable[[Any, dict[str, Any], str | None], str | None]
    keep: Callable[[Any, dict[str, Any]], Any]
    # For a call whose "no" can be kept too (a phone action's first question: Siempre, Solo esta vez, Nunca): the words of
    # the answer that keeps it, and what keeping it does. None when only a yes can be kept.
    offer_never: Callable[[Any, dict[str, Any], str | None], str | None] | None = None
    keep_never: Callable[[Any, dict[str, Any]], Any] | None = None


# A text in several languages, by code. English is always there and is the fallback.
Words = dict[str, str]
# The grant a call needs beyond the tool's own, from its arguments: "network:api.open-meteo.com" for one host, "app:agua" for one app.
Scope = Callable[[dict[str, Any]], str | None]
# The permission the thing a call reaches sets for it, given the caller and the call's arguments: an app's answer for
# agents and its data. None leaves the call to the caller's grants and autonomy.
Owner = Callable[[Any, dict[str, Any]], Permission | None]
# What happens when the person says no to a call (an app they did not want is remembered as a declined offer).
Refused = Callable[[dict[str, Any]], None]


@dataclass(frozen=True)
class Calling:
    """Who calls the tool that runs now, for a tool whose effect depends on its caller (notify): the agent, and whether the
    person approved this one call when its permission asked."""

    agent: Any
    approved: bool = False
    # The conversation's language as a code ("es"), for a tool that words what it shows the person (a phone action's line).
    language: str | None = None
    # The conversation the call is made in, for a tool that keeps where what it wrote came from (notes_add). None
    # outside a conversation.
    conversation: str | None = None
    # What the person asked in this turn, as their last messages say it, for a tool that checks a step against it (the
    # checker of a step on the phone screen, tools/screen.py). Empty outside a turn.
    request: str = ""


# Set by the turn around each call (harness/loop.run_tool). None outside a turn: an app's call, a test that runs a tool alone.
CALLING: contextvars.ContextVar[Calling | None] = contextvars.ContextVar("medra_calling", default=None)

# True while a turn of an incognito conversation runs (medra/incognito.py): what it calls must not write down that it was used.
INCOGNITO: contextvars.ContextVar[bool] = contextvars.ContextVar("medra_incognito", default=False)


class Invalid(Exception):
    """A call that cannot work, found out before the person is asked about it. The message goes to the model, which can correct the call."""


class Told(str):
    """What a tool says to the model, with an `event` the person should see too (an offer card) and the `facts` of what it
    did, read back from what it changed, which `harness/cards.py` turns into the card the conversation shows. Plain text
    everywhere else."""

    def __new__(cls, text: str, event: dict[str, Any] | None = None, facts: dict[str, Any] | None = None):
        told = super().__new__(cls, text)
        told.event = event
        told.facts = facts
        return told


class Failed(str):
    """What a tool says when its call did not do what was asked (the host refused, the address is not allowed). Plain text
    to the model, which reads why; a routine's step (medra/steps.py) counts it as a failure and retries or falls back."""


@dataclass(frozen=True)
class ToolEntry:
    tool: Tool
    run: Run
    describe: Describe | None = None
    refused: Refused | None = None
    scope: Scope | None = None
    # The tool's title by language: what the status line says while it runs ("Looking at your notes", "Mirando tus notas").
    titles: Words | None = None
    owner: Owner | None = None
    # For a tool that comes in a bundle (a connector's): whether the person gave the bundle to an agent, by its id. The
    # bundle is the call's scope (`mcp:<name>`), so the person can grant a whole connector as they grant a host or an app.
    given_to: Callable[[str], bool] | None = None
    # The service it comes from as the person names it ("Google Calendar"), for a connector's tool.
    service: str | None = None
    always: Always | None = None

    def title_in(self, language: str | None) -> str:
        """The title in [language] (a code such as "es" or "es-ES"), or in English when the tool has none in it."""
        return in_language(self.titles or {}, language) or self.tool.title or self.tool.name


def language_code(language: str | None) -> str:
    """The base code of a language tag: "es-ES" and "es_ES" are "es". Empty for nothing."""
    return (language or "").strip().replace("_", "-").split("-")[0].lower()


def in_language(words: Words, language: str | None) -> str | None:
    """The text in [language], or the English one."""
    return words.get(language_code(language)) or words.get("en")


def define(
    name: str,
    title: Words | str,
    description: str,
    params: dict[str, Any],
    effect: Effect,
    run: Run,
    required: list[str] | None = None,
    connections: list[str] | None = None,
    describe: Describe | None = None,
    refused: Refused | None = None,
    origin: str = "builtin",
    scope: Scope | None = None,
    owner: Owner | None = None,
    always: Always | None = None,
    runs: Runs = Runs.BACKEND,
) -> ToolEntry:
    """A tool that runs on the backend, or whose call the phone performs ([runs] PHONE, medra/tools/phone.py). Its effect says what a call does, which is what its permission is decided by.

    [title] is what the status line says while it runs, by language, in English at least (a plain text is English)."""
    title = {"en": title} if isinstance(title, str) else title
    if "en" not in title:
        raise ValueError(f"the tool {name} needs an English title")
    meta = {"runs": runs.value, "effect": effect.value, "connections": connections or [], "undoable": False, "source": origin}
    schema = {"type": "object", "properties": params, "required": required or [], "additionalProperties": False}
    return ToolEntry(Tool(name=name, title=title["en"], description=description, input_schema=schema, meta={META_KEY: meta}), run, describe, refused, scope, dict(title), owner, always=always)


def scope_of(entry: ToolEntry, arguments: str | dict[str, Any]) -> str | None:
    """The grant a call needs beyond its tool's, from its arguments (JSON text or parsed). None when the tool has none or the arguments do not parse."""
    if entry.scope is None:
        return None
    if isinstance(arguments, str):
        try:
            arguments = json.loads(arguments)
        except ValueError:
            return None
    return entry.scope(arguments) if isinstance(arguments, dict) else None


def decide_entry(caller: Any, entry: ToolEntry, arguments: str | dict[str, Any]) -> Permission:
    """The one rule for the permission a call needs, for every caller (an agent or an app): the caller
    must have the tool; then what the thing it reaches says for it (for an app, apps/reach.py) comes first; then the
    caller's grants and autonomy (decide_call)."""
    key = scope_of(entry, arguments)
    permission = decide_call(caller, entry.tool, key)
    if permission is Permission.DENY or entry.owner is None:
        return permission
    if isinstance(arguments, str):
        try:
            arguments = json.loads(arguments)
        except ValueError:
            return permission
    said = entry.owner(caller, arguments) if isinstance(arguments, dict) else None
    return said if said is not None else permission
def bundle_of(entry: ToolEntry) -> str | None:
    """The bundle a tool comes in (`mcp:<connector>`), or None for a tool that stands alone."""
    return entry.scope({}) if entry.given_to is not None and entry.scope is not None else None


def with_bundles(agent: Any, tools: dict[str, ToolEntry] | None) -> Any:
    """[agent] with the bundles the person gave it among its tools, as `mcp:<connector>`. This is the one place where a
    connector given to an agent becomes something it has, so every call is then decided by decide_call as for any tool."""
    given = [key for e in (tools or {}).values() if (key := bundle_of(e)) and key not in agent.tools and e.given_to(agent.id)]
    return agent.model_copy(update={"tools": [*agent.tools, *dict.fromkeys(given)]}) if given else agent


def available_to(agent: Any, tools: dict[str, ToolEntry] | None) -> dict[str, ToolEntry]:
    """The tools [agent] can call, by name: the ones it lists, in its order, then those of each bundle it has (see with_bundles)."""
    tools = tools or {}
    own = {name: tools[name] for name in agent.tools if name in tools}
    return own | {name: e for name, e in tools.items() if name not in own and bundle_of(e) in agent.tools}


def for_model(entries: list[ToolEntry]) -> list[dict[str, Any]]:
    """The tools in the shape the OpenAI chat format takes them."""
    return [{"type": "function", "function": {"name": e.tool.name, "description": e.tool.description or "", "parameters": e.tool.input_schema}} for e in entries]
