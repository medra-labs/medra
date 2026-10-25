"""Routines of fixed steps (docs/PLATFORM.md, "Engineering"): what a routine does on the server with no model deciding.

A step is strict data from a closed catalogue:
- `call`: a tool from the registry that runs on the server, with `args`. Never a question to the person, never a phone
  action, never a tool that wakes a model (`steps.never_tools`).
- `check`: a tool that only reads, a JSON pointer into its answer, `eq|in|has|gte|lte` and a value, read every `every_s`
  until `timeout_s`.
- `wait`: `seconds`, at most `steps.max_wait_seconds`.
- `read`: a fact (wake/facts.py) read and kept under `keep` for this run. It changes nothing.
- `phone`: an `action` of PHONE_STEPS (wake/phone_steps.py) with its `args`, done by the phone and read back there:
  Do not disturb, the ringer, a volume, a notice, ringing, speaking.
Each may carry its own `only_if` (wake/facts.py): when it does not hold the step is skipped; when its fact cannot be read
the step is skipped too and the person is told once. Each has `retries`, `backoff_s`, `timeout_s`, `idempotent` and
`on_fail` (`stop`, `continue` or `fallback`); what a step leaves out comes from the settings. A routine's `fallback` is a
list of steps run once when a step fails that way.

Not supported, on purpose: loops, else blocks, expressions, code, nesting, jumps. Templates in a step's arguments are
only `{{wake.time}}`, `{{prepared.<key>}}`, `{{trigger.<field>}}` (what started the run) and `{{read.<keep>.<field>}}` (a
read step before it), and never in an argument that decides where the call goes (`chosen_by_template`). A value that was
not read gives the step's `default`.

The model is kept off the critical path: the routine's model turn runs beside the steps and keeps its text with the tool
`routine_prepare(key, text)`; the step that delivers it waits for it up to its own timeout, then uses its `default`.

`StepRunner` runs them and writes each run to `steps/runs/<run>.json` atomically before and after every step, so after a
restart an idempotent step goes on inside the routine's window and any other closes as `interrupted` and the fallback runs.
"""

import asyncio
import contextvars
import json
import re
import secrets
from collections.abc import Awaitable, Callable
from datetime import datetime, timedelta
from pathlib import Path
from typing import TYPE_CHECKING, Any, Literal

from pydantic import BaseModel, ConfigDict, Field, model_validator

from medra.atomic import write_atomic
from medra.harness.manifest import Effect, Permission, Runs, effect_of, tool_meta
from medra.settings import Settings
from medra.tools.registry import Failed, Said, ToolEntry, define, scope_of
from medra.wake.facts import FACTS, OnlyIf, check_args, evaluate, shown_value
from medra.wake.phone_steps import PHONE_STEPS, check_limits, check_phone, phone_line

if TYPE_CHECKING:
    from medra.wake.routines import Routine

TEMPLATE = re.compile(r"\{\{\s*([^{}]*?)\s*\}\}")
KEY = r"^[a-z][a-z0-9_]{0,31}$"
PREPARED = re.compile(r"^prepared\.([a-z][a-z0-9_]{0,31})$")
TRIGGER_FIELD = re.compile(r"^trigger\.([a-z][a-z0-9_]{0,31})$")
READ_FIELD = re.compile(r"^read\.([a-z][a-z0-9_]{0,31})\.([a-z][a-z0-9_]{0,31})$")
WAKE_TIME = "wake.time"

# How a run of steps ended, or that it is still going.
RUNNING, DONE, FAILED, INTERRUPTED = "running", "done", "failed", "interrupted"

# The routine's run whose model turn runs now (routine id, steps run id, key): set by the waker around the turn, read by
# routine_prepare, so the tool writes only where a step waits.
PREPARING: contextvars.ContextVar[tuple[str, str, str] | None] = contextvars.ContextVar("medra_preparing", default=None)


class Strict(BaseModel):
    model_config = ConfigDict(extra="forbid")


class Step(Strict):
    """One step. The fields a kind does not take must be left out; a number left out comes from `steps.*`."""

    kind: Literal["call", "check", "wait", "read", "phone"]
    tool: str | None = Field(default=None, max_length=120)
    # A phone step: what the phone does (wake/phone_steps.py, PHONE_STEPS), with its args.
    action: str | None = None
    # A read step: the fact it reads (wake/facts.py) and the name its fields are kept under for this run.
    fact: str | None = None
    keep: str | None = Field(default=None, pattern=KEY)
    # "Solo si" for this step alone: when it does not hold, the step is skipped.
    only_if: OnlyIf | None = None
    args: dict[str, Any] = Field(default_factory=dict)
    pointer: str | None = Field(default=None, max_length=300)
    op: Literal["eq", "in", "has", "gte", "lte"] | None = None
    value: Any = None
    every_s: float | None = Field(default=None, gt=0)
    seconds: float | None = Field(default=None, ge=0)
    retries: int | None = Field(default=None, ge=0)
    backoff_s: float | None = Field(default=None, ge=0)
    timeout_s: float | None = Field(default=None, gt=0)
    idempotent: bool = False
    on_fail: Literal["stop", "continue", "fallback"] | None = None
    # The text that stands for a `{{prepared.<key>}}` the model turn did not keep in time. It may hold `{{wake.time}}`.
    default: str | None = Field(default=None, max_length=4000)

    @model_validator(mode="after")
    def _check(self) -> "Step":
        if self.kind == "phone":
            if self.tool or self.fact is not None or self.keep is not None or self.pointer is not None or self.op is not None or self.value is not None or self.seconds is not None or self.every_s is not None:
                raise ValueError("a phone step takes only action and args")
            check_phone(self.action, self.args)
            return self
        if self.action is not None:
            raise ValueError("only a phone step takes an action")
        if self.kind == "read":
            if not self.fact or self.fact not in FACTS or not self.keep:
                raise ValueError(f"a read step names its fact ({', '.join(FACTS)}) and keep, the name its fields are kept under")
            if self.tool or self.pointer is not None or self.op is not None or self.seconds is not None:
                raise ValueError("a read step takes only fact, args and keep")
            check_args(self.fact, self.args)
            return self
        if self.fact is not None or self.keep is not None:
            raise ValueError("only a read step takes fact and keep")
        if self.kind in ("call", "check") and not self.tool:
            raise ValueError(f"a {self.kind} step names its tool")
        if self.kind == "wait":
            if self.seconds is None:
                raise ValueError("a wait step says how many seconds")
            if self.tool or self.args or self.pointer is not None or self.op is not None:
                raise ValueError("a wait step takes only seconds")
        elif self.seconds is not None:
            raise ValueError("only a wait step takes seconds")
        if self.kind == "check":
            if self.pointer is None or self.op is None:
                raise ValueError("a check step says a pointer and an op (eq, in, has, gte or lte)")
            if self.pointer and not self.pointer.startswith("/"):
                raise ValueError("a pointer is a JSON pointer: empty, or starting with /")
            if self.op == "in" and not isinstance(self.value, list):
                raise ValueError("an in check takes a list of values")
            if self.op in ("gte", "lte") and number(self.value) is None:
                raise ValueError(f"a {self.op} check takes a number")
        elif self.pointer is not None or self.op is not None or self.value is not None or self.every_s is not None:
            raise ValueError("only a check step takes a pointer, an op, a value and every_s")
        return self


class Prepare(Strict):
    """The routine's model turn beside its steps: it keeps a text under [key] with routine_prepare. [prompt] is what it is
    told, the routine's own prompt when left out; [at_offset_min] is minutes after the steps start (`steps.prepare_offset_minutes`)."""

    key: str = Field(pattern=KEY)
    prompt: str | None = Field(default=None, max_length=8000)
    at_offset_min: int | None = Field(default=None, ge=0, le=1440)


# --- the pure parts ---------------------------------------------------------------------------------------------------


def number(value: Any) -> float | None:
    if isinstance(value, bool):
        return None
    try:
        return float(value)
    except (TypeError, ValueError):
        return None


MISSING = object()


def pointed(document: Any, pointer: str) -> Any:
    """The value at [pointer] (RFC 6901) in [document], or MISSING."""
    if pointer == "":
        return document
    at = document
    for raw in pointer.split("/")[1:]:
        part = raw.replace("~1", "/").replace("~0", "~")
        if isinstance(at, dict):
            if part not in at:
                return MISSING
            at = at[part]
        elif isinstance(at, list):
            if not part.isdigit() or int(part) >= len(at):
                return MISSING
            at = at[int(part)]
        else:
            return MISSING
    return at


def holds(actual: Any, op: str, value: Any) -> bool:
    """Whether [actual] passes a check: `eq` the same (numbers as numbers), `in` one of them, `has` a list that holds it
    (a device among the connected ones), `gte`/`lte` as numbers."""
    if actual is MISSING:
        return False
    if op == "eq":
        a, b = number(actual), number(value)
        return a == b if a is not None and b is not None else actual == value
    if op == "in":
        return any(holds(actual, "eq", v) for v in value or [])
    if op == "has":
        return isinstance(actual, list) and any(holds(a, "eq", value) for a in actual)
    a, b = number(actual), number(value)
    if a is None or b is None:
        return False
    return a >= b if op == "gte" else a <= b


def templates(value: Any) -> list[str]:
    """Every template named in [value], its strings at any depth."""
    if isinstance(value, str):
        return TEMPLATE.findall(value)
    if isinstance(value, dict):
        return [t for v in value.values() for t in templates(v)]
    if isinstance(value, list):
        return [t for v in value for t in templates(v)]
    return []


def fill(value: Any, wake_time: str, prepared: dict[str, str], values: dict[str, str] | None = None) -> Any:
    """[value] with its templates filled: the wake's time, each prepared text (which the caller has already given its
    default when it was not kept in time), and each `trigger.*` and `read.*` value by its whole name in [values] (the
    caller has given a value not read its default)."""
    if isinstance(value, str):

        def one(found: re.Match) -> str:
            name = found.group(1)
            if name == WAKE_TIME:
                return wake_time
            key = PREPARED.match(name)
            if key:
                return prepared.get(key.group(1), "")
            if values is not None and (TRIGGER_FIELD.match(name) or READ_FIELD.match(name)):
                return values.get(name, "")
            return found.group(0)

        return TEMPLATE.sub(one, value)
    if isinstance(value, dict):
        return {k: fill(v, wake_time, prepared, values) for k, v in value.items()}
    if isinstance(value, list):
        return [fill(v, wake_time, prepared, values) for v in value]
    return value


def wanted_keys(step: Step) -> list[str]:
    return list(dict.fromkeys(m.group(1) for t in templates(step.args) if (m := PREPARED.match(t))))


def validate(routine: "Routine", settings: Settings) -> None:
    """What a routine's steps must be whatever tools there are. Raises ValueError with what is wrong."""
    from medra.wake.triggers import gives_of, triggers_of

    s = settings.steps
    key = routine.prepare.key if routine.prepare else None
    gives = {g for trigger in triggers_of(routine) for g in gives_of(trigger)}
    for name, steps in (("steps", routine.steps), ("fallback", routine.fallback)):
        if len(steps) > s.max_steps:
            raise ValueError(f"{name}: at most {s.max_steps} steps")
        kept: dict[str, str] = {}
        for i, step in enumerate(steps, 1):
            where = f"{name} {i}"
            for t in templates(step.args):
                found = PREPARED.match(t)
                given, read = TRIGGER_FIELD.match(t), READ_FIELD.match(t)
                if t != WAKE_TIME and not found and not given and not read:
                    raise ValueError(f"{where}: the only templates are {{{{wake.time}}}}, {{{{prepared.<key>}}}}, {{{{trigger.<field>}}}} and {{{{read.<name>.<field>}}}}")
                if given and given.group(1) not in gives:
                    raise ValueError(f"{where}: what starts this routine gives {', '.join(sorted(gives)) or 'nothing'}, not {given.group(1)}")
                if read and (read.group(1) not in kept or read.group(2) not in FACTS[kept[read.group(1)]].fields):
                    raise ValueError(f"{where}: no read step before it keeps {read.group(1)}.{read.group(2)}")
                if found and found.group(1) != key:
                    raise ValueError(f"{where}: no model turn prepares {found.group(1)}; set prepare with that key")
                if found and step.default is None:
                    raise ValueError(f"{where}: a step that delivers a prepared text needs a default for when it is late")
            if templates(step.default or "") and any(t != WAKE_TIME for t in templates(step.default or "")):
                raise ValueError(f"{where}: a default may hold only {{{{wake.time}}}}")
            if step.kind == "phone":
                row = PHONE_STEPS[str(step.action)]
                if any(templates(v) for k, v in step.args.items() if k not in row.texts):
                    raise ValueError(f"{where}: only {', '.join(row.texts) or 'nothing'} of a {step.action} step may hold a value; write the rest out")
                try:
                    check_limits(step.action, step.args, settings.routines.phone)
                except ValueError as error:
                    raise ValueError(f"{where}: {error}") from error
            if step.kind == "wait" and (step.seconds or 0) > s.max_wait_seconds:
                raise ValueError(f"{where}: a wait is at most {s.max_wait_seconds:g} seconds")
            if step.timeout_s is not None and step.timeout_s > s.max_timeout_seconds:
                raise ValueError(f"{where}: a timeout is at most {s.max_timeout_seconds:g} seconds")
            if step.retries is not None and step.retries > s.max_retries:
                raise ValueError(f"{where}: at most {s.max_retries} retries")
            if name == "fallback" and step.on_fail == "fallback":
                raise ValueError(f"{where}: the fallback runs once; a step in it stops or continues")
            if step.kind == "read" and step.keep and step.fact:
                kept[step.keep] = step.fact


# What a template could become when the step runs: an argument whose call reaches somewhere else for one of them is one
# whose template would choose where the call goes.
PROBES = ("", "probe", "probe.invalid/x", "https://probe.invalid/x", "general/probe")


def chosen_by_template(entry: ToolEntry, args: dict[str, Any], literal: list[str]) -> list[str]:
    """The one rule for where a step's templates may stand, for every tool: the arguments of [args] that hold a template
    and form where the call goes. One named in [literal] (`steps.literal_args`, the url: a host's grant does not cover
    which path or service of it is called), or one whose filled text changes the call's scope (registry.scope_of). Text
    the model turn keeps goes only in what a call carries."""
    out = []
    for name, value in args.items():
        found = templates(value)
        if not found:
            continue
        if name in literal:
            out.append(name)
            continue
        reached = {scope_of(entry, {**args, name: fill(value, probe, {t[len("prepared.") :]: probe for t in found}, {t: probe for t in found})}) for probe in PROBES}
        if len(reached) > 1:
            out.append(name)
    return out


def refusal(routine: "Routine", settings: Settings, tools: dict[str, ToolEntry], permission: Callable[[str, ToolEntry, dict[str, Any]], Permission]) -> str | None:
    """Why the routine's steps cannot be saved with the tools there are and the agent's permissions now, or None. Every
    step goes through [permission] (the agent's `decide_entry`): a step that would ask is refused, since nobody is there to
    say yes when it runs, and so is one the agent may not make."""
    for name, steps in (("steps", routine.steps), ("fallback", routine.fallback)):
        for i, step in enumerate(steps, 1):
            if step.tool is None:
                continue
            where = f"{name} {i} ({step.tool})"
            entry = tools.get(step.tool)
            meta = tool_meta(entry.tool) if entry else None
            if entry is None:
                return f"{where}: there is no such tool"
            if step.tool in settings.steps.never_tools or meta is None or meta.runs is not Runs.BACKEND:
                return f"{where}: a step calls only tools that run on the server, never a question or a phone action"
            if step.kind == "check" and effect_of(entry.tool) is not Effect.READ and step.tool not in settings.steps.check_tools:
                return f"{where}: a check reads with a tool that changes nothing"
            if chosen := chosen_by_template(entry, step.args, settings.steps.literal_args):
                return f"{where}: {', '.join(chosen)} decides where the call goes, so it cannot hold a template; write it out"
            args = fill(step.args, "00:00", {k: step.default or "" for k in wanted_keys(step)}, {t: step.default or "" for t in templates(step.args)})
            said = permission(routine.agent, entry, args)
            if said is Permission.ASK:
                return f"{where}: it would ask the person, and nobody is there to say yes when it runs. Allow it for this agent first"
            if said is not Permission.ALLOW:
                return f"{where}: this agent may not use it"
    return None


# --- the store ----------------------------------------------------------------------------------------------------------


def folder(settings: Settings) -> Path:
    return settings.steps.dir or settings.wake_dir / "steps"


class RunStore:
    """`steps/runs/<run>.json`, one file per run, and `<run>.prepared.json` beside it for what the model turn kept."""

    def __init__(self, settings: Settings):
        self.settings = settings

    @property
    def dir(self) -> Path:
        return folder(self.settings) / "runs"

    def save(self, run: dict[str, Any]) -> None:
        write_atomic(self.dir / f"{run['id']}.json", json.dumps(run, indent=1, ensure_ascii=False))

    def get(self, run_id: str) -> dict[str, Any] | None:
        try:
            found = json.loads((self.dir / f"{Path(run_id).name}.json").read_text())
        except (OSError, json.JSONDecodeError):
            return None
        return found if isinstance(found, dict) else None

    def every(self) -> list[dict[str, Any]]:
        """Every run, newest first."""
        out = []
        for file in self.dir.glob("*.json") if self.dir.exists() else []:
            if file.name.endswith((".prepared.json", ".taps.json")):
                continue
            found = self.get(file.stem)
            if found is not None and isinstance(found.get("started"), str):
                out.append(found)
        return sorted(out, key=lambda r: r["started"], reverse=True)

    def sweep(self) -> None:
        for old in self.every()[self.settings.steps.keep_runs :]:
            if old.get("state") != RUNNING:
                (self.dir / f"{old['id']}.json").unlink(missing_ok=True)
                (self.dir / f"{old['id']}.prepared.json").unlink(missing_ok=True)
                (self.dir / f"{old['id']}.taps.json").unlink(missing_ok=True)

    def _prepared_file(self, run_id: str) -> Path:
        return self.dir / f"{Path(run_id).name}.prepared.json"

    def prepared(self, run_id: str) -> dict[str, Any]:
        try:
            found = json.loads(self._prepared_file(run_id).read_text())
        except (OSError, json.JSONDecodeError):
            return {"texts": {}, "ended": False}
        return found if isinstance(found, dict) else {"texts": {}, "ended": False}

    def taps(self, run_id: str) -> list[dict[str, Any]]:
        """The «Hecho» the person tapped on the run's notices: each with the step's index and when."""
        try:
            found = json.loads((self.dir / f"{Path(run_id).name}.taps.json").read_text())
        except (OSError, json.JSONDecodeError):
            return []
        return found if isinstance(found, list) else []

    def keep_tap(self, run_id: str, index: int, at: str) -> None:
        """Keeps a «Hecho» beside the run, in a file of its own so the run's own writes never lose it."""
        write_atomic(self.dir / f"{Path(run_id).name}.taps.json", json.dumps([*self.taps(run_id), {"index": index, "at": at}]))

    def keep_prepared(self, run_id: str, key: str | None = None, text: str | None = None, ended: bool = False) -> dict[str, Any]:
        found = self.prepared(run_id)
        texts = dict(found.get("texts") or {})
        if key is not None and text is not None:
            texts[key] = text
        out = {"texts": texts, "ended": bool(found.get("ended")) or ended}
        write_atomic(self._prepared_file(run_id), json.dumps(out, ensure_ascii=False))
        return out


def prepare_tools(settings: Settings) -> list[ToolEntry]:
    """routine_prepare: the routine's model turn keeps the text its steps deliver. It works only inside that turn."""
    store = RunStore(settings)

    async def run(args: dict[str, Any]) -> str:
        at = PREPARING.get()
        if at is None:
            return Failed("routine_prepare works only in a routine's turn that prepares a text for its steps.")
        _, run_id, key = at
        if str(args.get("key", "")) != key:
            return Failed(f"This routine's steps wait for the key \"{key}\".")
        text = str(args.get("text", "")).strip()
        if not text:
            return Failed("The text is empty.")
        text = text[: settings.steps.prepare_max_chars]
        store.keep_prepared(run_id, key, text)
        # Read back: what the step will deliver is what was kept.
        if store.prepared(run_id).get("texts", {}).get(key) != text:
            return Failed("The text could not be kept.")
        return "Kept. The routine's step delivers it now."

    return [
        define(
            "routine_prepare",
            {"en": "Preparing the routine's text", "es": "Preparando el texto de la rutina"},
            "Keep the text a routine's fixed step delivers (the morning speech), under the key the routine names. Only in a "
            "routine's turn that prepares it; call it once, when the text is ready.",
            {"key": {"type": "string", "maxLength": 32}, "text": {"type": "string", "maxLength": settings.steps.prepare_max_chars}},
            Effect.WRITE,
            run,
            ["key", "text"],
            describe=lambda args, language=None: Said("routine_prepare", {}, [str(args.get("text", ""))]),
        )
    ]


# --- running ------------------------------------------------------------------------------------------------------------


def said_of(step: Step, entry: ToolEntry | None, line: Callable[[ToolEntry, dict[str, Any]], str], language: str | None = None, settings: Settings | None = None) -> str:
    """The one line a step is shown with, on the plan card and in its runs: a wait's seconds, a read in the routines' words
    (with [settings]), a call or a check in its tool's own words ([line], in the person's language), or the tool's name
    when the registry has no such tool."""
    if step.kind == "wait":
        return f"{step.seconds:g} s"
    if step.kind == "read":
        return read_line(step, settings, language) if settings is not None else str(step.fact)
    if step.kind == "phone":
        return phone_line(step.action, step.args, settings, language) if settings is not None else str(step.action)
    if entry is None:
        return step.tool or step.kind
    try:
        return line(entry, step.args)
    except Exception:
        return entry.title_in(language)


def read_line(step: Step, settings: Settings, language: str | None) -> str:
    """The line a read step is shown with: the fact it reads, in the person's words (`routines.words`)."""
    from medra.wake.triggers import words_of

    return words_of(settings, language).get(f"read.{step.fact}", str(step.fact))


class StepRunner:
    """Runs a routine's steps. [tools] gives the registry now; [permission] says what the agent may call now (a step the
    agent may no longer make fails rather than ask); [line] words one call for the log. [sleep] and [now] are the clock."""

    def __init__(
        self,
        settings: Settings,
        tools: Callable[[], dict[str, ToolEntry]],
        permission: Callable[[str, ToolEntry, dict[str, Any]], Permission] | None = None,
        now: Callable[[], datetime] | None = None,
        sleep: Callable[[float], Awaitable[None]] = asyncio.sleep,
        line: Callable[[ToolEntry, dict[str, Any]], str] | None = None,
    ):
        self.settings = settings
        self.tools = tools
        self.permission = permission
        self.now = now or (lambda: datetime.now().astimezone())
        self.sleep = sleep
        self.line = line or (lambda entry, args: entry.title_in(settings.language))
        self.store = RunStore(settings)
        # Reads a fact for a read step or a step's own guards (wake/facts.py, FactReader.read: fact, args, routine id),
        # and the one rule for a fact that could not be read (the waker's: routine, facts not read, facts read). Unset, a
        # fact is never read and a step that needs one is skipped as unknown.
        self.facts: Callable[[str, dict[str, Any], str | None], Awaitable[dict[str, Any] | None]] | None = None
        self.unknown: Callable[["Routine", list[str], list[str]], None] | None = None
        # Does a phone step on the phone and waits for it to be read back (wake/phone_steps.py, PhoneSteps.run: routine,
        # run, index, action, args, timeout -> done, why not, what was read). Unset, a phone step fails.
        self.phone: Callable[["Routine", dict[str, Any], int, str, dict[str, Any], float | None], Awaitable[tuple[bool, str | None, dict[str, Any] | None]]] | None = None

    # --- one run -------------------------------------------------------------------------------------------------------

    def open(self, routine: "Routine", wake: str | None, wake_time: datetime, slot: datetime | None = None, trigger: dict[str, str] | None = None) -> dict[str, Any]:
        """A new run of [routine], written before anything runs. [trigger] is what started it, for `{{trigger.*}}`; the
        values read steps keep go in the run too, so a resumed run has them and two runs never share them."""
        now = self.now()
        run = {
            "id": f"s{now.strftime('%Y%m%d%H%M')}-{secrets.token_hex(4)}",
            "agent": routine.agent,
            "routine": routine.id,
            "name": routine.name,
            "wake": wake,
            "wake_time": wake_time.strftime("%H:%M"),
            "slot": (slot or now).isoformat(timespec="seconds"),
            "started": now.isoformat(timespec="seconds"),
            "state": RUNNING,
            "phase": "steps",
            "index": 0,
            "prepare": "waiting" if routine.prepare is not None else None,
            "steps": [self._record("steps", i, s) for i, s in enumerate(routine.steps)] + [self._record("fallback", i, s) for i, s in enumerate(routine.fallback)],
            "ended": None,
            "trigger": {str(k): str(v) for k, v in (trigger or {}).items()},
            "read": {},
        }
        self.store.save(run)
        return run

    def _record(self, phase: str, index: int, step: Step) -> dict[str, Any]:
        entry = self.tools().get(step.tool or "") if step.tool else None
        line = read_line(step, self.settings, self.settings.language) if step.kind == "read" else said_of(step, entry, self.line, self.settings.language, self.settings if step.kind == "phone" else None)
        return {"phase": phase, "index": index, "kind": step.kind, "tool": step.tool, **({"action": step.action} if step.kind == "phone" else {}), "line": line, "status": "pending", "tries": 0, "polls": 0, "started": None, "ended": None, "error": None}

    def _rec(self, run: dict[str, Any], phase: str, index: int) -> dict[str, Any]:
        return next(r for r in run["steps"] if r["phase"] == phase and r["index"] == index)

    async def run(self, routine: "Routine", run: dict[str, Any], told: Callable[[dict[str, Any]], None] | None = None) -> dict[str, Any]:
        """Runs [run] from where it stands to its end; [told] hears the run after each step."""
        while run["state"] == RUNNING:
            phase, index = run["phase"], run["index"]
            steps = routine.steps if phase == "steps" else routine.fallback
            if index >= len(steps):
                self._finish(run, run.get("end_as") or DONE)
                self.store.save(run)
                break
            step = steps[index]
            rec = self._rec(run, phase, index)
            resuming = rec["status"] == RUNNING
            if not resuming:
                rec.update(status=RUNNING, started=self.now().isoformat(timespec="seconds"))
            self.store.save(run)  # before the step
            if step.only_if is not None:
                # Its own "solo si": a step that does not hold, or whose fact cannot be read, is skipped and the run goes on.
                checked = await evaluate(step.only_if, lambda fact, args: self._read(fact, args, routine))
                self._heard(routine, checked.unknown, checked.read)
                if checked.state != "holds":
                    why = "guard" if checked.state == "held" else "unknown: " + ", ".join(checked.unknown)
                    rec.update(status="skipped", ended=self.now().isoformat(timespec="seconds"), error=why, guards=checked.seen)
                    run["index"] = index + 1
                    self.store.save(run)
                    continue
            ok, error = await self._step(routine, run, step, rec, resuming)
            rec.update(status=DONE if ok else FAILED, ended=self.now().isoformat(timespec="seconds"), error=error)
            on_fail = step.on_fail or self.settings.steps.on_fail
            if ok or on_fail == "continue" or (phase == "fallback" and on_fail != "stop"):
                run["index"] = index + 1
            elif on_fail == "stop":
                self._finish(run, run.get("end_as") or FAILED)
            else:
                self._fall_back(routine, run, FAILED)
            self.store.save(run)  # after the step
            if told is not None:
                try:
                    told(run)
                except Exception:
                    pass
        self.store.sweep()
        return run

    def _fall_back(self, routine: "Routine", run: dict[str, Any], end_as: str) -> None:
        """The main steps end here; the fallback runs once, and the run then ends as [end_as]."""
        for rec in run["steps"]:
            if rec["phase"] == "steps" and rec["status"] == "pending":
                rec["status"] = "skipped"
        run["end_as"] = end_as
        if run["phase"] == "fallback" or not routine.fallback:
            self._finish(run, end_as)
            return
        run["phase"], run["index"] = "fallback", 0

    def _finish(self, run: dict[str, Any], state: str) -> None:
        for rec in run["steps"]:
            if rec["status"] == "pending":
                rec["status"] = "skipped"
        run["state"] = state
        run["ended"] = self.now().isoformat(timespec="seconds")

    def _number(self, given: float | int | None, default: float | int) -> Any:
        return default if given is None else given

    async def _step(self, routine: "Routine", run: dict[str, Any], step: Step, rec: dict[str, Any], resuming: bool) -> tuple[bool, str | None]:
        s = self.settings.steps
        if step.kind == "wait":
            seconds = min(float(step.seconds or 0), s.max_wait_seconds)
            if resuming and rec.get("started"):
                gone = (self.now() - datetime.fromisoformat(rec["started"])).total_seconds()
                seconds = max(0.0, seconds - gone)
            rec["tries"] = 1
            await self.sleep(seconds)
            return True, None
        if step.kind == "read":
            rec["tries"] = 1
            got = await self._read(str(step.fact), step.args, routine)
            self._heard(routine, [str(step.fact)] if got is None else [], [] if got is None else [str(step.fact)])
            if got is None:
                return False, f"unknown: {step.fact}"
            run.setdefault("read", {})[str(step.keep)] = {"fact": step.fact, "fields": got}
            return True, None
        if step.kind == "phone":
            return await self._phone(routine, run, step, rec)
        entry = self.tools().get(step.tool or "")
        if entry is None:
            return False, "the tool is not there now"
        timeout = min(float(self._number(step.timeout_s, s.timeout_seconds)), s.max_timeout_seconds)
        args = fill(step.args, run["wake_time"], await self._prepared(run, step, timeout), self._values(run, step))
        if self.permission is not None and self.permission(routine.agent, entry, args) is not Permission.ALLOW:
            return False, "the agent may not make this call now without asking"
        retries = min(int(self._number(step.retries, s.retries)), s.max_retries)
        backoff = float(self._number(step.backoff_s, s.backoff_seconds))
        error: str | None = None
        for attempt in range(retries + 1):
            if attempt:
                await self.sleep(backoff * 2 ** (attempt - 1))
            rec["tries"] = attempt + 1
            self.store.save(run)
            if step.kind == "call":
                ok, error = await self._call(entry, args, timeout)
            else:
                ok, error = await self._check(entry, step, args, timeout, rec)
            if ok:
                return True, None
        return False, error

    async def _phone(self, routine: "Routine", run: dict[str, Any], step: Step, rec: dict[str, Any]) -> tuple[bool, str | None]:
        """A phone step: its texts filled, sent to the phone, and done only when the phone read back what was asked. It is
        tried again as any step, and waits for the phone as long as PhoneSteps says unless it has its own timeout."""
        if self.phone is None:
            return False, "nothing sends steps to the phone"
        s = self.settings.steps
        timeout = min(float(step.timeout_s), s.max_timeout_seconds) if step.timeout_s is not None else None
        args = fill(step.args, run["wake_time"], await self._prepared(run, step, timeout or s.timeout_seconds), self._values(run, step))
        retries = min(int(self._number(step.retries, s.retries)), s.max_retries)
        backoff = float(self._number(step.backoff_s, s.backoff_seconds))
        error: str | None = None
        for attempt in range(retries + 1):
            if attempt:
                await self.sleep(backoff * 2 ** (attempt - 1))
            rec["tries"] = attempt + 1
            self.store.save(run)
            ok, error, read = await self.phone(routine, run, int(rec["index"]), str(step.action), args, timeout)
            if read is not None:
                rec["read"] = read
            if ok:
                return True, None
        return False, error

    async def _read(self, fact: str, args: dict[str, Any], routine: "Routine") -> dict[str, Any] | None:
        if self.facts is None:
            return None
        return await self.facts(fact, args, routine.id)

    def _heard(self, routine: "Routine", unknown: list[str], read: list[str]) -> None:
        if self.unknown is not None and (unknown or read):
            try:
                self.unknown(routine, unknown, read)
            except Exception:  # telling the person never breaks a run
                pass

    def _values(self, run: dict[str, Any], step: Step) -> dict[str, str]:
        """What `{{trigger.*}}` and `{{read.*}}` stand for in [step]: what started the run and what its read steps kept, a
        number with its unit. A value that is not there takes the step's default."""
        out = {f"trigger.{k}": str(v) for k, v in (run.get("trigger") or {}).items()}
        for name, kept in (run.get("read") or {}).items():
            row = FACTS.get(str(kept.get("fact")))
            for field, value in (kept.get("fields") or {}).items():
                if row is not None and field in row.fields and value is not None:
                    out[f"read.{name}.{field}"] = shown_value(value, row.fields[field])
        default = fill(step.default or "", run["wake_time"], {})
        for t in templates(step.args):
            if (TRIGGER_FIELD.match(t) or READ_FIELD.match(t)) and t not in out:
                out[t] = default
        return out

    async def _call(self, entry: ToolEntry, args: dict[str, Any], timeout: float) -> tuple[bool, str | None]:
        try:
            said = await asyncio.wait_for(entry.run(args), timeout)
        except TimeoutError:
            return False, f"no answer in {timeout:g} s"
        except Exception as error:  # a tool that breaks is a failed step, never a broken run
            return False, f"{type(error).__name__}: {error}"[:300]
        if isinstance(said, Failed):
            return False, str(said)[:300]
        return True, None

    async def _check(self, entry: ToolEntry, step: Step, args: dict[str, Any], timeout: float, rec: dict[str, Any]) -> tuple[bool, str | None]:
        every = float(self._number(step.every_s, self.settings.steps.check_every_seconds))
        end = self.now() + timedelta(seconds=timeout)
        error = None
        while True:
            left = max(0.001, (end - self.now()).total_seconds())
            rec["polls"] = int(rec.get("polls") or 0) + 1
            try:
                said = await asyncio.wait_for(entry.run(args), left)
            except TimeoutError:
                said = Failed(f"no answer in {left:g} s")
            except Exception as failure:
                said = Failed(f"{type(failure).__name__}: {failure}")
            if isinstance(said, Failed):
                error = str(said)[:300]
            else:
                try:
                    actual = pointed(json.loads(str(said)), step.pointer or "")
                except json.JSONDecodeError:
                    actual = MISSING
                    error = "the answer is not JSON"
                if holds(actual, str(step.op), step.value):
                    return True, None
                if actual is not MISSING:
                    error = f"{step.pointer} is {json.dumps(actual, ensure_ascii=False)[:80]}, not {step.op} {json.dumps(step.value, ensure_ascii=False)[:80]}"
                elif error is None or not error.startswith("the answer"):
                    error = f"nothing at {step.pointer}"
            if self.now() + timedelta(seconds=every) > end:
                return False, error
            await self.sleep(every)

    async def _prepared(self, run: dict[str, Any], step: Step, timeout: float) -> dict[str, str]:
        """The prepared texts [step] delivers: waited for up to [timeout] while the model turn is still on, then its default."""
        keys = wanted_keys(step)
        if not keys:
            return {}
        default = fill(step.default or "", run["wake_time"], {})
        end = self.now() + timedelta(seconds=timeout)
        while True:
            found = self.store.prepared(run["id"])
            texts = found.get("texts") or {}
            if all(k in texts for k in keys):
                return {k: str(texts[k]) for k in keys}
            if found.get("ended") or run.get("prepare") is None or self.now() >= end:
                run["prepared_default"] = True
                return {k: str(texts.get(k, default)) for k in keys}
            await self.sleep(min(self.settings.steps.prepare_poll_seconds, max(0.0, (end - self.now()).total_seconds())))

    # --- after a restart -------------------------------------------------------------------------------------------------

    def cut(self) -> list[dict[str, Any]]:
        """The runs a stop left running."""
        return [r for r in self.store.every() if r.get("state") == RUNNING]

    def after_cut(self, routine: "Routine | None", run: dict[str, Any], inside: bool) -> bool:
        """Decides how a cut [run] goes on, and writes it: True when it goes on from where it stood (an idempotent step,
        or one not started, inside the routine's window), False when it is closed. A step that may not be done twice
        closes as `interrupted` and the fallback runs once; the fallback is never started twice."""
        if routine is None:
            self._finish(run, INTERRUPTED)
            self.store.save(run)
            return False
        steps = routine.steps if run["phase"] == "steps" else routine.fallback
        index = run["index"]
        rec = self._rec(run, run["phase"], index) if index < len(steps) else None
        started = rec is not None and rec["status"] == RUNNING
        # A wait and a read change nothing, so they may always be done again.
        safe = not started or steps[index].idempotent or steps[index].kind in ("wait", "read") or (steps[index].kind == "phone" and PHONE_STEPS[str(steps[index].action)].idempotent)
        if inside and safe:
            run["resumed"] = int(run.get("resumed") or 0) + 1
            self.store.save(run)
            return True
        if rec is not None and started:
            rec.update(status=INTERRUPTED, ended=self.now().isoformat(timespec="seconds"))
        if run["phase"] == "fallback":
            self._finish(run, INTERRUPTED)
            self.store.save(run)
            return False
        self._fall_back(routine, run, INTERRUPTED)
        self.store.save(run)
        return run["state"] == RUNNING

    # --- reading ---------------------------------------------------------------------------------------------------------

    def of(self, agent: str, routine_id: str, limit: int) -> list[dict[str, Any]]:
        return [r for r in self.store.every() if r.get("agent") == agent and r.get("routine") == routine_id][:limit]
