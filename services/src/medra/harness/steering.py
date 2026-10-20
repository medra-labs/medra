"""Steering: the person nudges an agent while it works, without starting a new message (Claude Code's input mid-task).

The phone sends a line to the run going on in a conversation (`POST /conversations/{id}/steer`). It is kept in the log as
a `steer` event under the run, and every loop working for that run, the agent the person talks to and any agent it handed
a task to, reads the lines that came since it started at its next step, as a short note from the person. An answer that
was being written when a line came is written again with it (`steering.rewrite_answer`). Stopping stays as it is.

An agent may also offer a few likely nudges with `offer_nudges`: the phone shows them as chips by the working line, and a
tap sends the chip's words as a steering line.
"""

from collections.abc import Callable
from typing import Any

from medra.harness.asking import record
from medra.harness.manifest import Effect
from medra.harness.runs import CURRENT
from medra.providers.base import Message
from medra.settings import Settings
from medra.tools.registry import ToolEntry, define, says


def steer_reader(settings: Settings) -> Callable[[], list[Message]]:
    """What one loop reads of the steering at each step: the lines that came since it started (or since it last read), as
    messages for the model. Outside a run, or with steering off, it never has any."""
    scope = CURRENT.get()
    if scope is None or not settings.steering.enabled:
        return lambda: []
    runs, conversation = scope.runs, scope.conversation
    seen = len(runs.steers(conversation))

    def fresh() -> list[Message]:
        nonlocal seen
        lines = runs.steers(conversation)
        new, seen = lines[seen:], len(lines)
        return [{"role": "user", "content": settings.steering.note.format(text=line)} for line in new]

    return fresh


def clean_line(text: str, settings: Settings) -> str:
    """A steering line as it is kept: one line of plain words, cut to steering.max_chars."""
    return " ".join(str(text).split())[: settings.steering.max_chars]


def nudge_tools(settings: Settings) -> list[ToolEntry]:
    """offer_nudges: an agent offers the person a few directions to steer it while it works."""
    words = settings.steering

    async def offer(args: dict[str, Any]) -> str:
        options: list[str] = []
        for option in args.get("options", []):
            label = " ".join(str(option).split())[: words.nudge_chars]
            if label and label.lower() not in {o.lower() for o in options}:
                options.append(label)
        options = options[: words.nudges_max]
        if not options:
            return "No nudges to show: give a few short options."
        if not await record("nudges", {"options": options}):
            return "Nobody is following this turn, so the nudges are not shown. Go on with the task."
        return "The person sees these by your working line. A tap reaches you as a short note at your next step; go on with the task meanwhile."

    return [
        define(
            "offer_nudges",
            {"en": "Offering directions", "es": "Ofreciendo rumbos"},
            "While a task that takes several steps could go more than one way, offer the person a few short directions to steer you "
            "(\"Mornings first\", \"Leave Sunday free\"). They show by your working line, and a tap reaches you at your next step. "
            "Not for a quick answer, and not instead of asking what you must know.",
            {"options": {"type": "array", "items": {"type": "string", "maxLength": 80}, "minItems": 1, "maxItems": 8}},
            Effect.READ,
            offer,
            ["options"],
            describe=says("offer_nudges", {}, ["options"]),
        )
    ]
