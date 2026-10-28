"""What a routine reads before its turn (`Routine.reads`): named sources of context, each one function in one table.

The morning summary had a fixed list of facts written for it. Any routine can now list any of these, and what they give
reaches its turn quoted, as data (wake/turn.py, `run_data`), never as instructions. A source that cannot be read gives
nothing and is named in `unread`, so the turn is told what it does not know instead of guessing.

The server gives each source what it reads (`ReadWorld`); a world that lacks one leaves that source unread. Every source
goes through `read`, and tests/test_fills.py walks the whole table.
"""

import logging
from collections.abc import Awaitable, Callable
from dataclasses import dataclass, field
from typing import Any

log = logging.getLogger("medra")

Lines = Callable[[], Awaitable[list[str]]]


@dataclass
class ReadWorld:
    """Where each source reads, by the source's name; the server fills it. A missing one is a source it cannot read."""

    sources: dict[str, Lines] = field(default_factory=dict)


@dataclass(frozen=True)
class Read:
    about: str  # what it gives, for the agent's guidance and the routine's card


READS: dict[str, Read] = {
    "weather_here": Read("today's weather where the person is"),
    "apps_today": Read("the person's apps with a goal or a reminder today"),
    "away_block": Read("what agents did or wait on since the person last looked"),
    "calendar_today": Read("the connected services the turn may read for today's events"),
    "sleep_last_night": Read("how long the person slept last night, when they turned on learning their sleep"),
}


async def read(name: str, world: ReadWorld) -> list[str] | None:
    """What source [name] gives now, as lines, or None when it cannot be read (not in the world, or it failed)."""
    if name not in READS:
        return None
    source = world.sources.get(name)
    if source is None:
        return None
    try:
        return list(await source())
    except Exception:
        log.warning("the routine source %s could not be read", name, exc_info=True)
        return None


async def read_all(names: list[str], world: ReadWorld) -> dict[str, Any]:
    """What a routine's [names] give, as `{source: lines}`, and `unread` with the ones that gave nothing readable."""
    out: dict[str, Any] = {}
    unread: list[str] = []
    for name in dict.fromkeys(names):
        found = await read(name, world)
        if found is None:
            unread.append(name)
        else:
            out[name] = found
    if unread:
        out["unread"] = unread
    return out
