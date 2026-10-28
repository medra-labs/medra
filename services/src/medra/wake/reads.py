"""What a routine reads before its turn (`Routine.reads`): named sources of context, each one function in one table.

The morning summary had a fixed list of facts written for it; any routine can now list any of these (the routine that
fills Tu día lists most of them), and what they give reaches its turn quoted, as data (wake/turn.py, `run_data`), never as instructions. A source that cannot be read gives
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


# --- what the server's world reads them from -------------------------------------------------------------------------



async def weather_facts(place: str | None, forecast: Callable[[str, str], Awaitable[dict[str, Any] | None]] | None) -> list[str]:
    """Today's weather in [place] as a few lines, or none when there is no place or the service fails."""
    if not place or forecast is None:
        return []
    try:
        data = await forecast(place, "celsius")
    except Exception:
        log.warning("the weather for a routine's read failed", exc_info=True)
        return []
    if not data:
        return []
    daily, current = data.get("daily") or {}, data.get("current") or {}

    def first(key: str) -> Any:
        values = daily.get(key) or []
        return values[0] if values else None

    lines = [f"Weather in {data.get('place') or place} today: {first('temperature_2m_min')} to {first('temperature_2m_max')} C, "
             f"{first('precipitation_sum')} mm of rain, {first('precipitation_probability_max')}% chance at most, weather code {first('weather_code')}."]
    if current.get("temperature_2m") is not None:
        lines.append(f"Now: {current['temperature_2m']} C.")
    hourly = data.get("hourly") or {}
    today = (daily.get("time") or [""])[0]
    rainy = [t[-5:] for t, p in zip(hourly.get("time", []), hourly.get("precipitation_probability", []), strict=False) if t[:10] == today and (p or 0) >= 50]
    if rainy:
        lines.append(f"Rain likely around {rainy[0]} to {rainy[-1]}.")
    return lines


def app_facts(apps: Any) -> list[str]:
    """The person's apps that have a goal or a reminder today, as one line each: where they are and when it reminds."""
    lines = []
    for row in apps.listing():
        if row.get("state") != "active" or row.get("template_kind") == "live":
            continue
        try:
            shown = apps.get(str(row["id"]))
        except Exception:
            continue
        summary = (shown.get("data") or {}).get("summary") or {}
        parts = []
        if summary.get("goal_text"):
            parts.append(f"today {summary.get('current_text') or summary.get('today_text') or '0'} of {summary['goal_text']}")
        elif summary.get("today_text"):
            parts.append(f"today {summary['today_text']}")
        reminder = shown.get("reminder") or {}
        if reminder.get("on") and reminder.get("times"):
            parts.append("reminds at " + ", ".join(reminder["times"]))
        if parts:
            lines.append(f"App {row['name']}: " + "; ".join(parts) + ".")
    return lines


def agent_facts(entries: list[dict[str, Any]]) -> list[str]:
    """What agents did or wait on, from the home's block (wake/away.py), as one line each."""
    labels = {"approval": "waits for their yes", "failed": "did not work out", "done": "done", "info": "for their information"}
    return [f"{e.get('agent_name')} · {e.get('title')}: {e.get('line')} ({labels.get(e.get('status', ''), e.get('status'))})" for e in entries]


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
