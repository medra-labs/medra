"""The proactive layer: an agent prepares, unasked, the card the person sees when their day starts.

One turn of the configured agent runs with a standing instruction and only the tools that read. It never writes and
never asks for approval: with nobody there to answer, a tool that would ask does not run. The result is kept as one
JSON file per date, so a second request for the same day returns it without calling the model.
"""

import asyncio
import json
import logging
import os
import re
import tempfile
from collections.abc import Awaitable, Callable
from datetime import date, datetime, time, timedelta
from pathlib import Path
from typing import Any

from medra.harness.loop import Check, run_turn
from medra.harness.manifest import AgentManifest, Effect, Permission, decide, effect_of
from medra.providers.base import ModelProvider
from medra.settings import Settings
from medra.tools.registry import ToolEntry

log = logging.getLogger("medra")

FENCE = re.compile(r"```[^\n]*\n(.*?)(?:```|\Z)", re.DOTALL)


class ProactiveError(Exception):
    """A run that produced no card. The message is safe to show."""


def card_path(settings: Settings, day: date) -> Path:
    return settings.proactive_dir / f"{day.isoformat()}.json"


def read_card(settings: Settings, day: date) -> dict[str, Any] | None:
    try:
        card = json.loads(card_path(settings, day).read_text())
    except (OSError, json.JSONDecodeError):
        return None
    return card if isinstance(card, dict) and isinstance(card.get("screen"), str) else None


def write_json(path: Path, value: dict[str, Any]) -> None:
    """Written to a temporary file in the same folder and renamed, so a reader never sees half of it."""
    folder = path.parent
    folder.mkdir(parents=True, exist_ok=True)
    fd, name = tempfile.mkstemp(dir=folder, prefix=".card-", suffix=".tmp")
    try:
        with os.fdopen(fd, "w") as out:
            json.dump(value, out, ensure_ascii=False, indent=2)
            out.flush()
            os.fsync(out.fileno())
        os.replace(name, path)
    except BaseException:
        Path(name).unlink(missing_ok=True)
        raise


def write_card(settings: Settings, day: date, card: dict[str, Any]) -> None:
    write_json(card_path(settings, day), card)


def read_only(agent: AgentManifest, settings: Settings, tools: dict[str, ToolEntry], names: list[str] | None = None) -> dict[str, ToolEntry]:
    """The tools a run with nobody there may use: listed in [names] (the day card's setting by default), the agent's own,
    never a write, and allowed without asking."""
    listed = settings.proactive_tools if names is None else names
    return {
        name: entry
        for name, entry in tools.items()
        if name in listed
        and name in agent.tools
        and effect_of(entry.tool) is not Effect.WRITE
        and decide(agent, entry.tool) is Permission.ALLOW
    }


async def quiet_turn(
    settings: Settings,
    agent: AgentManifest,
    provider: ModelProvider,
    instruction: str,
    tools: dict[str, ToolEntry],
    check: Check | None,
    max_rounds: int,
    timeout: float,
    too_long: str,
    role: str,
) -> tuple[str, list[str]]:
    """One turn with nobody there to answer: only [tools] (already read-only), no approvals, at most [max_rounds] tool
    rounds and [timeout] seconds. Returns the final text and the tools it used, or raises ProactiveError([too_long])."""
    used: list[str] = []

    def recording(entry: ToolEntry) -> ToolEntry:
        async def run(arguments: dict[str, Any]) -> str:
            used.append(entry.tool.name)
            return await entry.run(arguments)

        return ToolEntry(entry.tool, run)

    allowed = {name: recording(entry) for name, entry in tools.items()}
    limited = settings.model_copy(update={"max_tool_rounds": max_rounds})
    text = ""

    async def turn() -> None:
        nonlocal text
        # No approvals object: a tool that would ask does not run, and the model is told.
        async for event in run_turn(agent, limited, provider, [], instruction, check, None, False, allowed, None, role=role):
            if event.type == "done":
                text = event.text

    try:
        async with asyncio.timeout(timeout):
            await turn()
    except TimeoutError as error:
        raise ProactiveError(too_long) from error
    return text, used


def screen_of(text: str) -> str:
    """The OpenUI Lang of the answer: the fenced block when there is one, else the whole text."""
    found = FENCE.search(text)
    return (found.group(1) if found else text).strip()


async def prepare_day_card(
    settings: Settings,
    agent: AgentManifest,
    provider: ModelProvider,
    today: date,
    tools: dict[str, ToolEntry] | None = None,
    check: Check | None = None,
    force: bool = False,
) -> dict[str, Any]:
    """The card for [today]: the one kept if there is one, else a new run. [force] makes a new run and replaces the card only when it succeeds."""
    existing = None if force else read_card(settings, today)
    if existing is not None:
        return existing
    instruction = settings.prompts.proactive_day.format(date=today.isoformat())
    text, used = await quiet_turn(
        settings,
        agent,
        provider,
        instruction,
        read_only(agent, settings, tools or {}),
        check,
        settings.proactive_max_rounds,
        settings.proactive_timeout_seconds,
        "the day card took too long",
        "day_card",
    )
    screen = screen_of(text)
    if not screen:
        raise ProactiveError("the agent wrote no card")
    card = {
        "date": today.isoformat(),
        "agent": agent.id,
        "screen": screen,
        "created_at": datetime.now().astimezone().isoformat(timespec="seconds"),
        "tools_used": used,
    }
    write_card(settings, today, card)
    return card


def next_run(now: datetime, at: str) -> datetime:
    """The next moment the local time of day [at] ("HH:MM") comes, today if it has not passed yet."""
    hour, minute = (int(part) for part in at.split(":"))
    target = datetime.combine(now.date(), time(hour, minute), tzinfo=now.tzinfo)
    return target if target > now else target + timedelta(days=1)


async def run_schedule(
    settings: Settings,
    prepare: Callable[[date], Awaitable[object]],
    now: Callable[[], datetime] = lambda: datetime.now().astimezone(),
    sleep: Callable[[float], Awaitable[None]] = asyncio.sleep,
) -> None:
    """Waits for the configured time every day and prepares the card. A failed run is logged and tried again tomorrow."""
    while True:
        current = now()
        await sleep((next_run(current, settings.proactive_time) - current).total_seconds())
        try:
            await prepare(now().date())
        except Exception:
            log.exception("the scheduled day card failed")
