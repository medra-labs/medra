"""A routine's model turn (docs/PLATFORM.md, "Routines for many people", "What we take from AI agent tools").

The turn is sent its prompt and this run's data, not the routine's whole conversation; the conversation stays as the record
the person reads. What started the run and what its read steps read reach the model quoted, as data, never as
instructions. Only a routine whose agent has a thinking role (`routines.turn.thinking_roles`: a coach, the reflection) is
also sent its last runs that said something and its notes, which it may rewrite with `routine_notes`. A turn may notify at
most `routines.turn.notify_max_per_run` times, never has the routine tools (`routines.turn.never_tools`), and has one
answer that sends nothing (`routines.turn.silent`): such a run is logged and shows nowhere.

Every rule here is one function the waker, the server and the tools go through; tests/test_routine_turn.py walks them.
"""

import contextvars
import json
from dataclasses import dataclass
from typing import Any

from medra.harness.manifest import Effect
from medra.settings import Settings
from medra.tools.registry import Failed, Said, ToolEntry, define


@dataclass
class TurnScope:
    """The routine whose model turn runs in this task: whose it is, whether its agent thinks about the person (and so may
    keep notes), and how many notifications it has sent. Set by the waker around the turn; the run's task inherits it."""

    agent: str
    routine: str
    thinks: bool
    notified: int = 0
    # For a routine that fills an app (apps/fills.py): the app, the period its fill is about and until when it is
    # current (wake/fill.py). app_data's `fill` writes only inside such a turn, and only into that app.
    fill: dict[str, Any] | None = None


TURN: contextvars.ContextVar[TurnScope | None] = contextvars.ContextVar("medra_routine_turn", default=None)


def thinks(agent: str, settings: Settings) -> bool:
    """Whether [agent]'s role is to think about the person, so its routines keep their last runs and notes."""
    return agent in settings.routines.turn.thinking_roles


def turn_tools(tools: list[str], settings: Settings) -> list[str]:
    """The tools a routine's model turn has: its agent's, without the routine tools. A run does not propose, run or read
    routines, so a routine cannot start runs of itself or of others."""
    never = set(settings.routines.turn.never_tools)
    return [t for t in tools if t not in never]


def is_silent(text: str | None, settings: Settings) -> bool:
    """Whether a turn's answer is the one that sends nothing: exactly `routines.turn.silent`, spaces aside."""
    return (text or "").strip() == settings.routines.turn.silent


def quoted(data: Any) -> str:
    """[data] as JSON that cannot close the block it is quoted in."""
    return json.dumps(data, ensure_ascii=False, indent=1, sort_keys=True).replace("<", "\\u003c")


def earlier(rows: list[dict[str, Any]], settings: Settings) -> list[dict[str, Any]]:
    """The last `routines.turn.previous_runs` runs that said something, oldest first, from a routine's wake rows (newest
    first): ended well, not silent, with a text."""
    n = settings.routines.turn.previous_runs
    found = [r for r in rows if r.get("outcome") == "done" and not r.get("silent") and r.get("text")][:n] if n else []
    return [{"at": str(r.get("ended") or r.get("at") or ""), "said": str(r["text"])} for r in reversed(found)]


def message(settings: Settings, base: str, data: dict[str, Any], agent: str, rows: list[dict[str, Any]], notes: str, silent: bool = True) -> str:
    """What a routine's model turn is told: [base] (the routine's prompt and why it woke), then this run's [data] quoted,
    then, for an agent that thinks about the person, its last runs ([rows], the routine's wake rows) and its [notes], and
    last, unless [silent] is false, the answer that sends nothing."""
    words = settings.prompts
    parts = [base]
    if data:
        parts.append(words.wake_data.format(data=quoted(data)))
    if thinks(agent, settings):
        runs = earlier(rows, settings)
        if runs:
            parts.append(words.wake_previous.format(runs=quoted(runs)))
        parts.append(words.wake_notes.format(notes=notes.replace("</notes>", "") or "(none)"))
    if silent:
        parts.append(words.wake_silent.format(silent=settings.routines.turn.silent))
    return "\n\n".join(parts)


def run_data(trigger: dict[str, Any], read: dict[str, Any] | None = None) -> dict[str, Any]:
    """What came with a run, as the model is sent it: what started it (its kind, its slot or event, and the detail it
    gave), and what the run's read steps read."""
    out: dict[str, Any] = {}
    started = {k: trigger[k] for k in ("kind", "slot", "event", "by") if trigger.get(k)}
    if trigger.get("detail"):
        started["detail"] = trigger["detail"]
    if started and started != {"kind": "manual"}:
        out["trigger"] = started
    if read:
        out["read"] = read
    return out


def streak(rows: list[dict[str, Any]]) -> tuple[int, str]:
    """How many of a routine's runs failed in a row, newest first in [rows] (its wake rows), and what the newest failure
    said. A skipped wake or one still going does not count either way."""
    count, error = 0, ""
    for row in rows:
        outcome = row.get("outcome")
        if outcome in ("skipped", "running", "waiting"):
            continue
        if outcome not in ("error", "interrupted"):
            break
        if count == 0:
            error = str(row.get("error") or row.get("summary") or outcome)
        count += 1
    return count, error


def notes_tools(settings: Settings, keep: Any) -> list[ToolEntry]:
    """routine_notes: the turn of a routine whose agent thinks about the person rewrites its notes. [keep] is the routine
    book's `keep_notes(agent, routine, text)`; it works only inside such a turn."""

    async def run(args: dict[str, Any]) -> str:
        scope = TURN.get()
        if scope is None or not scope.thinks:
            return Failed("routine_notes works only in the turn of a routine whose agent keeps notes.")
        text = str(args.get("notes", ""))
        limit = settings.routines.turn.notes_max_chars
        if len(text.strip()) > limit:
            return Failed(f"The notes are longer than {limit} characters; write them shorter.")
        kept = keep(scope.agent, scope.routine, text)
        # Read back: what the next run is sent is what was kept.
        if kept.notes != text.strip():
            return Failed("The notes could not be kept.")
        return "Kept. The next run of this routine is sent them, and the person sees them on its card."

    return [
        define(
            "routine_notes",
            {"en": "Keeping the routine's notes", "es": "Guardando las notas de la rutina"},
            "Rewrite this routine's notes: a short text kept between its runs, sent to the next run and shown to the person, "
            "who can edit or clear it. Write the whole text again, not a change. Only in a routine's turn whose agent keeps notes.",
            {"notes": {"type": "string", "maxLength": settings.routines.turn.notes_max_chars}},
            Effect.WRITE,
            run,
            ["notes"],
            describe=lambda args, language=None: Said("routine_notes", {}, [str(args.get("notes", ""))[:120]]),
        )
    ]
