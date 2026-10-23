"""Going on after a restart from where a run waited for the person.

A run lives in the server's process, so a restart (every deploy) cuts it. What it waited for must not be lost: when the
loop asks a permission it keeps a checkpoint next to the conversation's log (Runs.checkpoint) with everything it needs to
go on: the model's messages so far, the call that waits and the calls after it in the same round, and who the turn is
for. When the server starts again, each run that was waiting goes on under its own id (Runs.resume): the question it put
in the log waits again under the same id, so the card on the phone, the notification and the home's block still answer
it, and the turn goes on as if nothing had happened. Whatever else was running is closed by Runs.recover and says so.
"""

from typing import Any

from medra.providers.base import Message, ToolCall

# Bumped when what a checkpoint holds changes, so an older one is closed as interrupted rather than read wrong.
VERSION = 1


def snapshot(
    *,
    run: str,
    question: str,
    always: str | None,
    messages: list[Message],
    calls: list[ToolCall],
    tool_rounds: int,
    offers: list[dict],
    turn: dict[str, Any],
) -> dict[str, Any]:
    """A checkpoint of a loop that waits on [question] for the first of [calls]. [turn] says whose turn it is (agent,
    locale, app, kind), for the server to make it again."""
    return {
        "version": VERSION,
        "run": run,
        "question": question,
        "always": always,
        "messages": messages,
        "calls": [{"id": c.id, "name": c.name, "arguments": c.arguments} for c in calls],
        "tool_rounds": tool_rounds,
        "offers": offers,
        "turn": turn,
    }


def calls_of(saved: dict[str, Any]) -> list[ToolCall]:
    return [ToolCall(c["id"], c["name"], c["arguments"]) for c in saved.get("calls", []) if isinstance(c, dict)]


def usable(saved: dict[str, Any]) -> bool:
    """Whether a checkpoint can be gone on from: this version, and something to go on with."""
    return saved.get("version") == VERSION and bool(saved.get("messages")) and bool(calls_of(saved)) and isinstance(saved.get("turn"), dict)
