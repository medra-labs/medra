"""A routine as the person reads it: the plan card (docs/PLATFORM.md, "What the person sees").

Every row of the card goes through one function, `row_of`, whatever its kind: a fixed `call`, `check` or `wait`, and the
routine's model turn (`model`). Each row has its line from the tool's own description (`describe`), who does it (`fixed`
or `model`, which the phone draws grey or violet), and the values the person can change in place, each with the path in
the routine's JSON where it lives, so the phone sends the routine's own update and reads it back.

"Cambiará" and "Leerá" come from what each step reaches: a step that changes something (a call whose tool writes or
reaches out) is under "Cambiará", one that reads (a check, a call that only reads) under "Leerá". A step that reaches a
host names the person's connection for it, or the host; any other names its tool.
"""

from collections.abc import Callable
from typing import Any

from medra.harness.manifest import NETWORK, Effect, effect_of
from medra.steps import Step, said_of
from medra.tools.registry import ToolEntry, scope_of
from medra.wake.facts import FACTS, only_if_said
from medra.wake.phone_steps import touched
from medra.wake.routines import Routine
from medra.wake.triggers import gives_of, triggers_of, words_of

FIXED, MODEL = "fixed", "model"
CHANGES, READS = "changes", "reads"


def values_of(step: Step, entry: ToolEntry | None, entity_args: list[str]) -> list[dict[str, Any]]:
    """The values of [step] the person can change in place: a wait's seconds, a number among the call's own arguments
    (as the tool's schema types it), and an entity a step names (`steps.entity_args`), picked by name or typed."""
    if step.kind == "wait":
        return [{"path": ["seconds"], "unit": "seconds", "value": step.seconds, "label": None}]
    if entry is None:
        return []
    out: list[dict[str, Any]] = []
    props = (entry.tool.input_schema or {}).get("properties") or {}
    for name, value in step.args.items():
        kind = (props.get(name) or {}).get("type")
        if kind in ("integer", "number") and not isinstance(value, bool) and isinstance(value, int | float):
            out.append({"path": ["args", name], "unit": "number", "value": value, "label": name})
        elif name in entity_args and isinstance(value, str):
            out.append({"path": ["args", name], "unit": "entity", "value": value, "label": name})
    # An entity inside a JSON body (a Home Assistant service call) is as simple to change as one at the top.
    body = step.args.get("body")
    if isinstance(body, dict):
        for name, value in body.items():
            if name in entity_args and isinstance(value, str):
                out.append({"path": ["args", "body", name], "unit": "entity", "value": value, "label": name})
    return out


def row_of(phase: str, index: int, step: Step | None, entry: ToolEntry | None, line: str, routine: Routine, entity_args: list[str]) -> dict[str, Any]:
    """One row of the plan card, for every kind of row: a fixed call, check or wait, or the model turn ([step] None)."""
    if step is None:
        offset = routine.prepare.at_offset_min if routine.prepare else None
        values = [{"path": ["prepare", "at_offset_min"], "unit": "minutes", "value": offset or 0, "label": None}] if routine.prepare else []
        return {"phase": phase, "index": index, "kind": "model", "by": MODEL, "describe": line, "values": values, "expect": None}
    expect = {"pointer": step.pointer, "op": step.op, "value": step.value} if step.kind == "check" else None
    return {
        "phase": phase,
        "index": index,
        "kind": step.kind,
        "by": FIXED,
        "describe": line,
        "values": values_of(step, entry, entity_args),
        "expect": expect,
        "on_fail": step.on_fail,
    }


def touch_of(step: Step, entry: ToolEntry | None, connection_of: Callable[[str], str | None], settings: Any = None, language: str | None = None) -> tuple[str, str] | None:
    """What [step] reaches and whether it changes it or reads it, or None for a wait. A phone step changes what its
    action names on the phone ("No molestar")."""
    if step.kind == "phone":
        return CHANGES, touched(step.action, settings, language) if settings is not None else str(step.action)
    if step.kind == "wait" or entry is None:
        return None
    side = READS if step.kind == "check" or effect_of(entry.tool) is Effect.READ else CHANGES
    scope = scope_of(entry, step.args) or ""
    if scope.startswith(NETWORK):
        host = scope[len(NETWORK) :].removesuffix(":write")
        url = str(step.args.get("url", ""))
        return side, connection_of(url) or host
    return side, entry.tool.title or entry.tool.name


def first_line(text: str | None, limit: int) -> str:
    line = (text or "").strip().splitlines()[0] if (text or "").strip() else ""
    return line if len(line) <= limit else line[: limit - 1].rsplit(" ", 1)[0] + "…"


def plan_of(
    routine: Routine,
    tools: dict[str, ToolEntry],
    line: Callable[[ToolEntry, dict[str, Any]], str],
    connection_of: Callable[[str], str | None],
    entity_args: list[str],
    model_chars: int,
    settings: Any = None,
    language: str | None = None,
) -> dict[str, Any] | None:
    """The plan card of a routine with steps, or None for one with only a prompt (it shows as before)."""
    if not routine.steps:
        return None
    rows: list[dict[str, Any]] = []
    prompt = (routine.prepare.prompt if routine.prepare else None) or routine.prompt
    if prompt:
        rows.append(row_of("model", 0, None, None, first_line(prompt, model_chars), routine, entity_args))
    changes: list[str] = []
    reads: list[str] = []
    # A value a text carries is shown by its name, as the "+ dato" chip put it: nobody reads braces on the card.
    fields = data_fields(routine, settings, language) if settings is not None else []
    for phase, steps in (("steps", routine.steps), ("fallback", routine.fallback)):
        for i, step in enumerate(steps):
            entry = tools.get(step.tool or "") if step.tool else None
            said = shown_tokens(said_of(step, entry, line, language, settings), fields)
            row = row_of(phase, i, step, entry, said, routine, entity_args)
            if step.only_if is not None and settings is not None:
                # The step's own "solo si", in the person's words.
                row["only_if"] = only_if_said(step.only_if, settings, language)
            rows.append(row)
            touch = touch_of(step, entry, connection_of, settings, language)
            if touch is not None:
                side, name = touch
                bucket = changes if side == CHANGES else reads
                if name not in bucket:
                    bucket.append(name)
    out = {"rows": rows, "changes": changes, "reads": [r for r in reads if r not in changes]}
    if routine.restore and settings is not None:
        # "Al terminar": the phone's settings go back as they were when the trigger that lasts ends.
        out["restore"] = words_of(settings, language)["restore.back"]
    return out


def shown_tokens(text: str, fields: list[dict[str, Any]]) -> str:
    """[text] with each token of [fields] (`{{trigger.slot}}`) shown as its title in brackets ("[hora prevista]"), the
    way the phone's text field shows it. A token that is not among them stays as written."""
    for f in fields:
        text = text.replace(f["token"], "[" + f["title"] + "]")
    return text


def data_fields(routine: Any, settings: Any, language: str | None = None) -> list[dict[str, Any]]:
    """What a text of [routine] may use, by name, for the card's "+ dato" chip: each field its triggers give
    (`{{trigger.<field>}}`), then each field of the fact a `read` step keeps (`{{read.<keep>.<field>}}`), each with its
    title in [language]. The person picks the title; the text keeps the token, so nobody types braces."""
    w = words_of(settings, language)
    out: list[dict[str, Any]] = []
    seen: set[str] = set()

    def add(token: str, title: str, source: str) -> None:
        if token not in seen:
            seen.add(token)
            out.append({"token": token, "title": title, "from": source})

    for trigger in triggers_of(routine):
        for field in gives_of(trigger):
            add("{{trigger.%s}}" % field, w.get(f"gives.{field}", field), "trigger")
    for step in [*routine.steps, *routine.fallback]:
        if step.kind == "read" and step.fact in FACTS and step.keep:
            for name in FACTS[step.fact].fields:
                add("{{read.%s.%s}}" % (step.keep, name), w.get(f"field.{step.fact}.{name}", name), "read")
    return out


def worded(run: dict[str, Any], routine: Routine, line: Callable[[Step], str], fields: list[dict[str, Any]] | None = None) -> dict[str, Any]:
    """[run] with each step's line said again from the routine's step ([line], in the reader's language): a run keeps the
    words it was written in, and the person reads it in theirs. A step the routine no longer has keeps its line. Each
    value of [fields] (`data_fields`) is shown by its name, as on the card."""
    steps = {"steps": routine.steps, "fallback": routine.fallback}
    out = []
    for record in run.get("steps", []):
        own = steps.get(str(record.get("phase")), [])
        index = record.get("index")
        if isinstance(index, int) and 0 <= index < len(own) and own[index].tool == record.get("tool"):
            record = {**record, "line": line(own[index])}
        if fields and isinstance(record.get("line"), str):
            record = {**record, "line": shown_tokens(record["line"], fields)}
        out.append(record)
    return {**run, "steps": out}


def last_run_of(run: dict[str, Any] | None) -> dict[str, Any] | None:
    """The routine's one line after it runs, as data the phone words ("Hoy 7:12 · bien", "Ayer · falló la tele"): when its
    last run started, how it ended, and the first step that failed."""
    if run is None:
        return None
    failed = next((r for r in run.get("steps", []) if r.get("status") in ("failed", "interrupted")), None)
    return {"id": run.get("id"), "at": run.get("started"), "state": run.get("state"), "failed": failed.get("line") if failed else None}
