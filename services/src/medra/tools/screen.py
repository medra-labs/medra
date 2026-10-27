"""An agent that uses an app on the phone screen (docs/plans/phone-control.md, batches 2 and 3): it reads the screen, taps,
types, swipes and goes back, one tool each, off by default under `phone_control.on`.

Each step goes to the phone the way an intent action does (tools/phone.py): an `ask` event with `kind: phone`, the action
and its fields, answered on POST /approve. A step is never queued: it waits `phone_control.step_timeout_seconds` for the
phone, which does it through Shizuku, reads the screen again and answers with it. The wire:

- read `{}`, tap `{screen_id, index}`, type `{screen_id, index, text}`, swipe `{direction}`, back `{}`, each with an
  optional `shot: true` (`phone_control.shot_every_step`).
- The answer: `{done: true, screen: {id, package, elements: [{i, role, text, hint, enabled, focused, checked?, bounds}]},
  shot?}`, a fresh read after every step, or `{done: false, why}`. Indices refer to the screen whose id they carry;
  `checked` comes only on an element that can be checked (a switch, a box, a radio button).

Who may drive which app is one rule, `may_drive`, for every tool and every way of starting (a conversation, a routine, an
agent another agent handed a task to): the person gives an agent each app (`screen:<package>`) with Siempre, Preguntar or
Nunca, kept like any grant (apps/access.AccessBook). A screen from an app the agent was not given stops the run and says
which app came up, and `phone_control.excluded_packages` is never driven.

A step that commits (the model says `commits: true`, or the tapped element's text is one of `phone_control.commit_words`)
first goes to a separate model, the `checker` role, with what the person asked and the screen now; `stop` ends the run
and the agent tells the person why. With `phone_control.confirm_commits: ask` such a step also asks the person, even in an
app on Siempre. After every step the agent is told what changed between the screen before and the fresh one, and a step
is reported done only when the change shows.

What the person sees of a run (batch 4): each step's `ask` also carries `line`, the step in a few words without the app
(`phone_control.step_lines`), for the phone's block in the conversation and its notification, and the answer's `shot`
gives the block its thumbnail. When the run on the screen stops on its own (the checker, an app it may not use, its steps
used up) a `screen_stop` event says why, as a code the phone words: `{why: checker|not_granted|excluded|never|steps,
package?, field?}`. The person's own Parar stops the whole run (POST /conversations/{id}/stop).
"""

import json
import re
import unicodedata
from collections import Counter, OrderedDict
from collections.abc import Awaitable, Callable
from dataclasses import dataclass
from enum import StrEnum
from typing import Any, NamedTuple

from medra.harness.asking import NOBODY, ask, record, where_run
from medra.harness.manifest import Effect, Permission, Runs
from medra.settings import Settings
from medra.tools.phone import KIND, said_line
from medra.tools.registry import CALLING, Said, ToolEntry, define, in_language, language_code

KEY = "screen:"  # `screen:<package>`: the grant an agent keeps for one app


class Action(StrEnum):
    """What one step does on the screen, as the wire names it."""

    READ = "read"
    TAP = "tap"
    TYPE = "type"
    SWIPE = "swipe"
    BACK = "back"


class Origin(StrEnum):
    """How the run that drives was started."""

    CONVERSATION = "conversation"
    ROUTINE = "routine"
    DELEGATED = "delegated"


class Why(StrEnum):
    """Why a step gets the permission it gets."""

    ALLOWED = "allowed"
    ASK = "ask"  # the app is on Preguntar
    COMMIT = "commit"  # a step that commits, with confirm_commits: ask
    FIRST_READ = "first_read"  # the first read of a run: its app is decided once the screen comes back
    OFF = "off"  # phone_control is off
    ORIGIN = "origin"  # this way of starting may not drive (phone_control.origins)
    NOT_GIVEN = "not_given"  # the agent does not have the tool, or the person said Nunca to the tool
    NO_SCREEN = "no_screen"  # a step other than a read with no screen read yet
    EXCLUDED = "excluded"  # an app no agent drives
    OWN = "own"  # Medra itself is in front: nothing is done in it, and the run goes on once an app is opened
    PASSING = "passing"  # a system screen over the app (the notification shade): nothing is done in it, and the run waits
    NOT_GRANTED = "not_granted"  # the agent was not given this app
    NEVER = "never"  # the person said Nunca to this agent in this app


class Verdict(NamedTuple):
    permission: Permission
    why: Why


TOOLS: dict[Action, str] = {Action.READ: "screen_read", Action.TAP: "screen_tap", Action.TYPE: "screen_type", Action.SWIPE: "screen_swipe", Action.BACK: "screen_back"}


def key(package: str) -> str:
    return KEY + package


def granted(agent: Any, name: str) -> Permission | None:
    """The agent's grant for [name] (a tool, or `screen:<package>`), the person's own choice first (AgentBook._reaching)."""
    return next((g.permission for g in getattr(agent, "grants", None) or [] if g.tool == name), None)


def may_drive(settings: Settings, agent: Any, package: str | None, action: Action, origin: Origin, commits: bool = False) -> Verdict:
    """The one rule for whether [agent] may take a step of [action] in the app [package], for every tool and every way of
    starting ([origin]). Off, a way of starting the person did not allow, a tool the agent does not have (or the person's
    Nunca for it), an excluded app, an app not given and an app on Nunca are denied. With no screen read yet only a read
    goes, and its app is decided when the screen comes back. A read of a given app goes; another step follows the app's
    Siempre or Preguntar, except a step that commits, which asks with `confirm_commits: ask`."""
    p = settings.phone_control
    if not p.on:
        return Verdict(Permission.DENY, Why.OFF)
    if origin.value not in p.origins:
        return Verdict(Permission.DENY, Why.ORIGIN)
    tool = TOOLS[action]
    if tool not in (getattr(agent, "tools", None) or []) or granted(agent, tool) is Permission.DENY:
        return Verdict(Permission.DENY, Why.NOT_GIVEN)
    if not package:
        return Verdict(Permission.ALLOW, Why.FIRST_READ) if action is Action.READ else Verdict(Permission.DENY, Why.NO_SCREEN)
    if is_own(settings, package):
        # Medra's own screen (the conversation the run started from) is where a run begins, not an app to use: a read
        # there is fine and tells the agent to open the app; nothing else is done in it.
        return Verdict(Permission.ALLOW if action is Action.READ else Permission.DENY, Why.OWN)
    if package in p.passing_packages:
        # The person pulled down the shade (to see the run, or to answer it): the app is still there under it.
        return Verdict(Permission.ALLOW if action is Action.READ else Permission.DENY, Why.PASSING)
    if package in p.excluded_packages:
        return Verdict(Permission.DENY, Why.EXCLUDED)
    given = granted(agent, key(package))
    if given is None:
        return Verdict(Permission.DENY, Why.NOT_GRANTED)
    if given is Permission.DENY:
        return Verdict(Permission.DENY, Why.NEVER)
    if action is Action.READ:
        return Verdict(Permission.ALLOW, Why.ALLOWED)
    if commits and p.confirm_commits == "ask":
        return Verdict(Permission.ASK, Why.COMMIT)
    return Verdict(given, Why.ALLOWED if given is Permission.ALLOW else Why.ASK)


def is_own(settings: Settings, package: str) -> bool:
    """Whether [package] is Medra itself on the phone: one of `phone_control.own_packages`, or a copy of it (`.q`)."""
    return any(package == own or package.startswith(own + ".") for own in settings.phone_control.own_packages)


def origin_now() -> Origin:
    """How the work that runs now was started: a hand-off from another agent, a routine's turn, or a conversation."""
    from medra.harness.delegation import CHAIN
    from medra.wake.turn import TURN

    if CHAIN.get():
        return Origin.DELEGATED
    if TURN.get() is not None:
        return Origin.ROUTINE
    return Origin.CONVERSATION


def fold(text: str) -> str:
    """[text] for matching: lower case, without accents, spaces as one."""
    plain = "".join(c for c in unicodedata.normalize("NFKD", text) if not unicodedata.combining(c))
    return " ".join(plain.casefold().split())


def commit_word(settings: Settings, text: str) -> str | None:
    """The word of `phone_control.commit_words` that [text] has as a whole word, in any language, or None."""
    folded = fold(text)
    for words in settings.phone_control.commit_words.values():
        for word in words:
            if re.search(rf"(?<!\w){re.escape(fold(word))}(?!\w)", folded):
                return word
    return None


@dataclass(frozen=True)
class Element:
    i: int
    role: str
    text: str
    hint: str
    enabled: bool
    focused: bool
    checked: bool | None = None  # None: an element that cannot be checked

    def mark(self) -> tuple[str, str, str, bool, bool, bool | None]:
        """What the element is, whatever its index: two screens differ when these differ, a switch turned on included."""
        return (self.role, self.text, self.hint, self.enabled, self.focused, self.checked)


@dataclass(frozen=True)
class Screen:
    id: str
    package: str
    elements: tuple[Element, ...]

    def element(self, index: int) -> Element | None:
        return next((e for e in self.elements if e.i == index), None)


def screen_of(raw: Any) -> Screen | None:
    """The screen as the phone sent it, or None when it is not one."""
    if not isinstance(raw, dict) or not raw.get("id") or not raw.get("package"):
        return None
    elements = []
    for n, e in enumerate(raw.get("elements") or []):
        if not isinstance(e, dict):
            continue
        index = e.get("i")
        elements.append(
            Element(
                index if isinstance(index, int) else n,
                str(e.get("role") or "item"),
                " ".join(str(e.get("text") or "").split()),
                " ".join(str(e.get("hint") or "").split()),
                e.get("enabled") is not False,
                e.get("focused") is True,
                e["checked"] if isinstance(e.get("checked"), bool) else None,
            )
        )
    return Screen(str(raw["id"]), str(raw["package"]), tuple(elements))


def clip(settings: Settings, text: str) -> str:
    limit = settings.phone_control.element_chars
    return text if len(text) <= limit else text[: limit - 1].rstrip() + "…"


def element_line(settings: Settings, e: Element, index: bool = True) -> str:
    """One element as one line: `3 button "Enviar" disabled`, `5 switch "Wi-Fi" checked`, its hint when it says more than
    its text. An element that can be checked says `checked` or `not checked`; one that cannot says neither."""
    parts = [str(e.i)] if index else []
    parts.append(e.role)
    if e.text:
        parts.append(f'"{clip(settings, e.text)}"')
    if e.hint and e.hint != e.text:
        parts.append(f'hint "{clip(settings, e.hint)}"')
    if not e.enabled:
        parts.append("disabled")
    if e.focused:
        parts.append("focused")
    if e.checked is not None:
        parts.append("checked" if e.checked else "not checked")
    return " ".join(parts)


def listing(settings: Settings, screen: Screen) -> str:
    """The screen as the model is given it: a header, then one line per element."""
    p = settings.phone_control
    shown = screen.elements[: p.max_elements]
    more = p.told["more"].format(shown=len(shown)) if len(shown) < len(screen.elements) else ""
    lines = "\n".join(element_line(settings, e) for e in shown)
    return p.told["screen"].format(id=screen.id, package=screen.package, count=len(screen.elements), more=more, elements=lines)


def changes(settings: Settings, before: Screen | None, after: Screen) -> list[str]:
    """What changed from [before] to [after], in words: another app in front, the elements that came and went. Empty
    when nothing did, or when there was no screen before."""
    if before is None:
        return []
    p = settings.phone_control
    out = []
    if before.package != after.package:
        out.append(p.told["app_changed"].format(package=after.package, before=before.package))
    had = Counter(e.mark() for e in before.elements)
    has = Counter(e.mark() for e in after.elements)
    for name, marks in (("came", has - had), ("went", had - has)):
        seen = [e for e in (after if name == "came" else before).elements if marks.get(e.mark())]
        if seen:
            out.append(p.told[name].format(items="; ".join(element_line(settings, e, index=False) for e in seen[: p.changes_shown])))
    return out


def typed_in(screen: Screen, index: int, text: str) -> bool:
    """Whether [text] shows in the field it was typed into: the element at [index], or the focused one."""
    wanted = fold(text)
    candidates = [e for e in screen.elements if e.i == index or e.focused]
    return bool(wanted) and any(wanted in fold(e.text) for e in candidates)


def step_words(action: Action, args: dict[str, Any], element: Element | None) -> str:
    """The step as the checker reads it, in English."""
    target = f'element {args.get("index")}' + (f' "{element.text or element.hint}"' if element and (element.text or element.hint) else "")
    if action is Action.TAP:
        return f"tap {target}"
    if action is Action.TYPE:
        return f'type "{args.get("text", "")}" into {target}'
    if action is Action.SWIPE:
        return f"swipe {args.get('direction')}"
    return "go back" if action is Action.BACK else "read the screen"


def short_line(settings: Settings, action: Action, said: Said, language: str | None) -> str:
    """The step in a few words without the app, for the person's block and notification: «Pulsa «Guardar»»."""
    words = in_language(settings.phone_control.step_lines.get(action.value) or {}, language) or action.value
    try:
        return words.format(**{k: str(v) for k, v in said.fields.items()})
    except (KeyError, IndexError, ValueError):  # a line the person rewrote with a blank this step does not fill
        return words


async def stop_said(why: str, **fields: Any) -> None:
    """Tells the person's phone why the run on the screen stopped on its own (`screen_stop`), as a code it words."""
    await record("screen_stop", {"why": why, **{k: v for k, v in fields.items() if v}})


# Sends the checker's prompt to the `checker` role's model and gives back all it said.
Checker = Callable[[str], Awaitable[str]]


class Checked(NamedTuple):
    ok: bool
    field: str
    why: str


def verdict_of(text: str) -> dict[str, Any] | None:
    found = re.search(r"\{.*\}", text or "", re.S)
    if not found:
        return None
    try:
        said = json.loads(found.group(0))
    except ValueError:
        return None
    return said if isinstance(said, dict) and said.get("verdict") in ("ok", "stop") else None


async def check_step(settings: Settings, checker: Checker | None, request: str, screen: Screen, step: str) -> Checked:
    """The checker's word on a step that commits. A checker that cannot be reached, or whose answer cannot be read, stops
    the step: a step that cannot be undone is never taken unchecked."""
    p = settings.phone_control
    if checker is None:
        return Checked(False, "", p.told["checker_failed"])
    prompt = p.checker_prompt.format(request=request or "(not known)", package=screen.package, screen="\n".join(element_line(settings, e) for e in screen.elements[: p.max_elements]), step=step)
    try:
        said = verdict_of(await checker(prompt))
    except Exception:  # a checker that fails stops the step; the cause is not the person's to read
        return Checked(False, "", p.told["checker_failed"])
    if said is None:
        return Checked(False, "", p.told["checker_unread"])
    if said["verdict"] == "ok":
        return Checked(True, "", "")
    return Checked(False, str(said.get("field") or "a field")[:120], str(said.get("why") or "")[:300])


@dataclass
class Drive:
    """One run on the screen: the last screen read, the steps taken, and why it stopped, once it did."""

    screen: Screen | None = None
    steps: int = 0
    stopped: str | None = None


class Drives:
    """The runs on the screen, by the run they belong to (harness/asking.where_run). Only the newest are kept: a run that
    ended is never driven again, and a new turn starts with a read."""

    def __init__(self, keep: int = 64):
        self.keep = keep
        self.rows: OrderedDict[tuple[str, str], Drive] = OrderedDict()

    @staticmethod
    def place() -> tuple[str, str]:
        return where_run() or ("", "")

    def peek(self) -> Drive | None:
        return self.rows.get(self.place())

    def of(self) -> Drive:
        place = self.place()
        drive = self.rows.pop(place, None) or Drive()
        self.rows[place] = drive
        while len(self.rows) > self.keep:
            self.rows.popitem(last=False)
        return drive


def committing(settings: Settings, action: Action, args: dict[str, Any], screen: Screen | None) -> bool:
    """Whether a step commits: the model says so, or it taps an element whose text or hint is one of the commit words."""
    if args.get("commits") is True:
        return True
    if action is not Action.TAP or screen is None:
        return False
    element = screen.element(int(args.get("index", -1)))
    return element is not None and commit_word(settings, f"{element.text} {element.hint}") is not None


TITLES: dict[Action, dict[str, str]] = {
    Action.READ: {"en": "Looking at the screen", "es": "Mirando la pantalla"},
    Action.TAP: {"en": "Tapping", "es": "Pulsando"},
    Action.TYPE: {"en": "Writing", "es": "Escribiendo"},
    Action.SWIPE: {"en": "Swiping", "es": "Deslizando"},
    Action.BACK: {"en": "Going back", "es": "Volviendo atrás"},
}

DESCRIPTIONS: dict[Action, str] = {
    Action.READ: "Read what the phone's screen shows now: the app in front and its elements, one line each with its index. Every other screen step needs a read first, and each step gives back the screen as it is after it.",
    Action.TAP: "Tap one element of the last screen read, by that screen's id and the element's index. Set commits when the tap sends, pays, confirms or deletes something.",
    Action.TYPE: "Type a text into a field of the last screen read, by that screen's id and the field's index. Set commits when typing alone sends something.",
    Action.SWIPE: "Swipe the screen to see more: up shows what is below.",
    Action.BACK: "Go back, as the phone's back gesture does.",
}


def screen_tools(settings: Settings, checker: Checker | None = None, drives: Drives | None = None) -> list[ToolEntry]:
    """One tool per step on the screen, when `phone_control.on`. [checker] asks the `checker` role's model (wake/router.asker)."""
    p = settings.phone_control
    if not p.on:
        return []
    drives = drives or Drives()
    t = p.told
    screen_id = {"type": "string", "minLength": 1, "maxLength": 64, "description": "The id of the last screen read."}
    index = {"type": "integer", "minimum": 0, "description": "The element's index on that screen."}
    commits = {"type": "boolean", "description": "True when this step sends, pays, confirms or deletes something."}
    params: dict[Action, tuple[dict[str, Any], list[str]]] = {
        Action.READ: ({}, []),
        Action.TAP: ({"screen_id": screen_id, "index": index, "commits": commits}, ["screen_id", "index"]),
        Action.TYPE: ({"screen_id": screen_id, "index": index, "text": {"type": "string", "minLength": 1, "maxLength": p.text_chars}, "commits": commits}, ["screen_id", "index", "text"]),
        Action.SWIPE: ({"direction": {"type": "string", "enum": list(p.directions)}}, ["direction"]),
        Action.BACK: ({}, []),
    }
    effects = {Action.READ: Effect.READ, Action.TAP: Effect.EXTERNAL, Action.TYPE: Effect.EXTERNAL, Action.SWIPE: Effect.READ, Action.BACK: Effect.READ}

    def entry(action: Action) -> ToolEntry:
        def describe(args: dict[str, Any], language: str | None = None) -> Said:
            drive = drives.peek()
            screen = drive.screen if drive else None
            app = screen.package if screen else ""
            detail = [in_language(settings.tool_questions.get("screen.commits") or {}, language) or ""] if committing(settings, action, args, screen) else []
            if action is Action.TAP:
                element = screen.element(int(args.get("index", -1))) if screen else None
                name = (element.text or element.hint) if element else ""
                return Said("screen_tap", {"element": name or f"#{args.get('index')}", "app": app}, detail)
            if action is Action.TYPE:
                return Said("screen_type", {"text": clip(settings, str(args.get("text", ""))), "app": app}, detail)
            if action is Action.SWIPE:
                way = in_language(p.directions.get(str(args.get("direction"))) or {}, language) or str(args.get("direction"))
                return Said("screen_swipe", {"direction": way, "app": app})
            if action is Action.BACK:
                return Said("screen_back", {"app": app})
            return Said("screen_read")

        def owner(caller: Any, args: dict[str, Any]) -> Permission:
            drive = drives.peek()
            screen = drive.screen if drive else None
            return may_drive(settings, caller, screen.package if screen else None, action, origin_now(), committing(settings, action, args, screen)).permission

        async def run(args: dict[str, Any]) -> str:
            calling = CALLING.get()
            agent = calling.agent if calling else None
            name = getattr(agent, "name", None) or "Medra"
            language = language_code(calling.language if calling else None) or language_code(settings.language) or "en"
            drive = drives.of()
            if drive.stopped:
                return t["stopped"].format(why=drive.stopped)
            if drive.steps >= p.max_steps:
                drive.stopped = t["steps"].format(steps=p.max_steps)
                await stop_said("steps", package=drive.screen.package if drive.screen else None)
                return drive.stopped
            before = drive.screen
            fields: dict[str, Any] = {}
            element = None
            if action in (Action.TAP, Action.TYPE):
                if before is None or args.get("screen_id") != before.id:
                    return t["read_first"].format(screen_id=args.get("screen_id"))
                element = before.element(int(args["index"]))
                if element is None:
                    return t["no_element"].format(index=args["index"])
                fields = {"screen_id": before.id, "index": element.i}
                if action is Action.TYPE:
                    fields["text"] = str(args["text"])
            elif action is not Action.READ and before is None:
                return t["read_first"].format(screen_id="none")
            if action is Action.SWIPE:
                fields = {"direction": args["direction"]}
            step = step_words(action, args, element)
            if p.checker and before is not None and committing(settings, action, args, before):
                checked = await check_step(settings, checker, calling.request if calling else "", before, step)
                if not checked.ok:
                    drive.stopped = t["checker_stop"].format(step=step, field=checked.field or "something", why=checked.why or "the checker gave no reason")
                    await stop_said("checker", package=before.package, field=checked.field)
                    return drive.stopped
            if p.shot_every_step:
                fields["shot"] = True
            phrase = describe(args, language)
            line = said_line(settings, phrase, language)
            drive.steps += 1
            answer = await ask(KIND, {"action": f"screen_{action.value}", "params": fields, "title": line, "line": short_line(settings, action, phrase, language), "detail": ""}, p.step_timeout_seconds)
            if answer is NOBODY:
                return t["nobody"]
            if not isinstance(answer, dict):
                return t["unanswered"].format(seconds=int(p.step_timeout_seconds))
            fresh = screen_of(answer.get("screen")) if answer.get("done") is True else None
            if fresh is None:
                return t["failed"].format(action=step, why=str(answer.get("why") or "no screen came back")[:200])
            allowed = may_drive(settings, agent, fresh.package, Action.READ, origin_now())
            if allowed.why in (Why.OWN, Why.PASSING):
                # Medra, or a system screen over the app, is in front: the run goes on, but there is nothing to act on
                # there, and the agent is never told what it shows.
                drive.screen = None
                return t["own" if allowed.why is Why.OWN else "passing"]
            if allowed.permission is Permission.DENY:
                # The run stops at an app the agent may not use; the model is told which app, never what it shows.
                drive.screen = None
                said = {Why.NOT_GRANTED: "not_granted", Why.EXCLUDED: "excluded", Why.NEVER: "never"}.get(allowed.why)
                drive.stopped = t[said].format(package=fresh.package, agent=name) if said else t["stopped"].format(why=allowed.why.value + ".")
                await stop_said(said or allowed.why.value, package=fresh.package)
                return drive.stopped
            drive.screen = fresh
            changed = changes(settings, before, fresh)
            told = [t["changed"].format(changes="; ".join(changed))] if changed else []
            if action is Action.TYPE:
                told.insert(0, t["typed" if typed_in(fresh, element.i, str(args["text"])) else "not_typed"].format(index=element.i))
            elif action is not Action.READ:
                told.insert(0, t["done"].format(action=step) if changed else t["unchanged"].format(action=step))
            return "\n".join([*told, listing(settings, fresh)])

        return define(TOOLS[action], TITLES[action], DESCRIPTIONS[action], params[action][0], effects[action], run, params[action][1], describe=describe, owner=owner, runs=Runs.PHONE)

    return [entry(a) for a in Action]
