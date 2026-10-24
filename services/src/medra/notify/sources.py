"""Everything that can notify the person, in one list (docs/DECISIONS.md, "One place for everything that notifies the person").

Three kinds of source send notifications: an app's reminder (params of the app that the phone schedules), a routine of an
agent that may notify, and an agent itself through the `notify` tool in a conversation. Each is one entry: its kind, its
name, when it fires (in words and as data), why it exists, and whether it is on.

One function, `sources`, reads every kind through the table `READERS`, and one, `set_source`, turns any of them off or on
through `WRITERS` and answers with the entry as read back. A kind missing from either table fails the test that walks
every kind (tests/test_notify_sources.py), so a new kind of source cannot be left out of the list.

Turning a source off means: an app's reminder switch goes off; a routine's notifications are held (the routine still runs);
an agent is muted, which holds every notification it sends, from a routine or a conversation.
"""

from collections.abc import Callable
from dataclasses import dataclass
from enum import StrEnum
from typing import Any

from medra.apps.book import AppBook, AppError
from medra.harness.agents import AgentBook
from medra.harness.manifest import AgentManifest, Permission
from medra.notify.book import NoticeBook, clip
from medra.settings import Settings
from medra.tools.registry import language_code
from medra.wake.api import next_slot
from medra.wake.routines import Routine, RoutineBook, cron_of

NOTIFY = "notify"


class SourceKind(StrEnum):
    """What can send the person a notification. The list shows them in this order."""

    APP = "app"  # an app's reminder, scheduled on the phone
    ROUTINE = "routine"  # a routine of an agent that may notify
    AGENT = "agent"  # an agent, with the notify tool, in any of its turns
    MORNING = "morning"  # the morning summary (morning.py): off means no summary and no notification


class SourceError(Exception):
    def __init__(self, message: str, status: int = 400):
        super().__init__(message)
        self.status = status


@dataclass(frozen=True)
class Sources:
    """Where every kind of source is kept."""

    settings: Settings
    apps: AppBook
    routines: RoutineBook
    agents: AgentBook
    notices: NoticeBook
    # The morning summary (morning.MorningSummary), when the server has one.
    morning: Any = None


def source_id(kind: SourceKind, *keys: str) -> str:
    return ":".join([kind.value, *keys])


def parse(given: str) -> tuple[SourceKind, list[str]]:
    kind, _, rest = str(given).partition(":")
    try:
        return SourceKind(kind), rest.split(":") if rest else []
    except ValueError:
        raise SourceError(f"there is no source {given}", 404) from None


def source_of_notice(row: dict[str, Any]) -> str | None:
    """The source a notification in the log came from: its routine when a routine sent it, else its agent."""
    if row.get("from") == SourceKind.MORNING.value:
        return SourceKind.MORNING.value
    agent = row.get("agent")
    if not agent:
        return None
    if row.get("routine"):
        return source_id(SourceKind.ROUTINE, str(agent), str(row["routine"]))
    return source_id(SourceKind.AGENT, str(agent))


def words_in(settings: Settings, language: str | None) -> dict[str, Any]:
    table = settings.notify_sources.words
    return {**table.get("en", {}), **table.get(language_code(language), {})}


def number(value: Any) -> str:
    try:
        return f"{float(value):g}"
    except (TypeError, ValueError):
        return str(value)


def day_words(days: list[int], words: dict[str, Any]) -> str | None:
    """"only Mon, Wed" for a reminder that is not every day; None when it is."""
    shown = sorted({d for d in days if 1 <= d <= 7})
    if not shown or len(shown) == 7:
        return None
    names = words["day_names"]
    return words["days"].format(days=", ".join(names[d - 1] for d in shown))


def may_notify(agent: AgentManifest) -> bool:
    """Whether an agent can send a notification at all: it has the tool and the person did not deny it."""
    return NOTIFY in agent.tools and not any(g.tool == NOTIFY and g.permission is Permission.DENY for g in agent.grants)


def notifying_agents(world: Sources) -> list[AgentManifest]:
    found = []
    for row in world.agents.listing():
        agent = world.agents.get(str(row["id"])) if row["hired"] else None
        if agent is not None and may_notify(agent):
            found.append(agent)
    return found


def entry(kind: SourceKind, keys: list[str], name: str, icon: str, owner: dict[str, Any], when: str, schedule: dict[str, Any], why: str | None, on: bool, note: str | None = None, **more: Any) -> dict[str, Any]:
    return {"id": source_id(kind, *keys), "kind": kind.value, "name": name, "icon": icon, "owner": owner, "when": when, "schedule": schedule, "why": why, "on": on, "note": note, **more}


# --- each kind ---------------------------------------------------------------------------------------------------------


def app_sources(world: Sources, words: dict[str, Any]) -> list[dict[str, Any]]:
    out = []
    for row in world.apps.listing():
        app_id = str(row["id"])
        try:
            reminder = world.apps.reminder(app_id)
        except AppError:
            continue
        if reminder is None:
            continue
        when = words["at"].format(at=reminder["at"]) if reminder.get("at") else words["every"].format(every=number(reminder.get("every")), start=reminder.get("start"), end=reminder.get("end"))
        days = day_words(reminder.get("days") or [], words)
        schedule = {k: reminder.get(k) for k in ("times", "days", "every", "start", "end", "at")}
        out.append(
            entry(
                SourceKind.APP,
                [app_id],
                str(row["name"]),
                str(row["icon"]),
                {"kind": "app", "id": app_id, "name": row["name"], "icon": row["icon"]},
                words["join"].join([when, days] if days else [when]),
                schedule,
                words["app_why"].format(app=row["name"]),
                bool(reminder.get("on")),
                created=row.get("created"),
                reminder=reminder,
            )
        )
    return out


def routine_when(routine: Routine, words: dict[str, Any]) -> str:
    parts = []
    s = routine.schedule
    if s is not None:
        if s.kind == "day":
            parts.append(words["at"].format(at=s.at))
        elif s.kind == "weekdays":
            parts.append(words["weekdays"].format(at=s.at))
        elif s.kind == "hours":
            parts.append(words["every"].format(every=s.every, start=s.start, end=s.end))
        else:
            parts.append(words["cron"].format(cron=cron_of(s)))
    events = words["events"]
    for rule in routine.events:
        named = next(iter(rule.match.values()), None)
        what = events[f"{rule.kind.value}_named"].format(**rule.match, value=named) if named and f"{rule.kind.value}_named" in events else events[rule.kind.value]
        if rule.routed and not named and f"{rule.kind.value}_routed" in events:
            what = events[f"{rule.kind.value}_routed"]
        parts.append(words["event"].format(what=what))
    return words["join"].join(parts)


def routine_sources(world: Sources, words: dict[str, Any]) -> list[dict[str, Any]]:
    out = []
    now = world.notices.now()
    for agent in notifying_agents(world):
        agent_on = not world.notices.muted(agent.id)
        for routine in world.routines.of(agent.id):
            schedule = {
                "schedule": routine.schedule.model_dump(exclude_none=True) if routine.schedule else None,
                "cron": cron_of(routine.schedule) if routine.schedule else None,
                "events": [r.model_dump(mode="json") for r in routine.events],
                "next": next_slot(routine, now, world.settings.wake_quiet_hours),
                "paused": routine.paused,
            }
            out.append(
                entry(
                    SourceKind.ROUTINE,
                    [agent.id, routine.id],
                    routine.name,
                    agent.icon,
                    {"kind": "agent", "id": agent.id, "name": agent.name, "icon": agent.icon},
                    routine_when(routine, words),
                    schedule,
                    words["routine_why"].format(agent=agent.name, prompt=clip(routine.prompt, world.settings.notify_sources.why_chars)),
                    not world.notices.routine_muted(agent.id, routine.id),
                    None if agent_on else words["agent_muted"].format(agent=agent.name),
                    agent_on=agent_on,
                )
            )
    return out


def agent_sources(world: Sources, words: dict[str, Any]) -> list[dict[str, Any]]:
    out = []
    quiet = world.settings.wake_quiet_hours
    for agent in notifying_agents(world):
        cap = world.notices.cap(agent.id)
        parts = [words["agent"]]
        if cap:
            parts.append(words["cap"].format(cap=cap))
        if quiet:
            start, end = quiet.split("-")
            parts.append(words["quiet"].format(start=start, end=end))
        out.append(
            entry(
                SourceKind.AGENT,
                [agent.id],
                agent.name,
                agent.icon,
                {"kind": "agent", "id": agent.id, "name": agent.name, "icon": agent.icon},
                words["join"].join(parts),
                {"cap": cap, "quiet_hours": quiet, "sent_today": world.notices.sent_today(agent.id)},
                world.agents.role(agent, words.get("_language")) or None,
                not world.notices.muted(agent.id),
            )
        )
    return out


def morning_sources(world: Sources, words: dict[str, Any]) -> list[dict[str, Any]]:
    """The morning summary, while the server can make one. Its switch is the summary itself: off, it is neither made nor sent."""
    if world.morning is None or not world.settings.morning.enabled:
        return []
    state = world.morning.state(words.get("_language"))
    agent = world.agents.get(world.settings.morning.agent)
    owner = {"kind": "agent", "id": world.settings.morning.agent, "name": agent.name if agent else world.settings.morning.agent, "icon": agent.icon if agent else "bot"}
    parts = [words["at"].format(at=state["at"])]
    if state["moved"] and state["on"]:
        parts.append(words["morning_quiet"])
    if not state["notify"]:
        parts.append(words["morning_no_notice"])
    schedule = {k: state[k] for k in ("at", "next", "notify", "quiet_hours")}
    return [entry(SourceKind.MORNING, [], state["name"], "sunrise", owner, words["join"].join(parts), schedule, words["morning_why"], bool(state["on"]), morning={k: state[k] for k in ("on", "at", "notify")})]


READERS: dict[SourceKind, Callable[[Sources, dict[str, Any]], list[dict[str, Any]]]] = {
    SourceKind.APP: app_sources,
    SourceKind.ROUTINE: routine_sources,
    SourceKind.AGENT: agent_sources,
    SourceKind.MORNING: morning_sources,
}


def _app_write(world: Sources, keys: list[str], on: bool) -> None:
    try:
        world.apps.set_reminder(keys[0], {"on": on})
    except AppError as error:
        raise SourceError(str(error), error.status) from error


def _routine_write(world: Sources, keys: list[str], on: bool) -> None:
    world.notices.mute_routine(keys[0], keys[1], not on)


def _agent_write(world: Sources, keys: list[str], on: bool) -> None:
    world.notices.mute(keys[0], not on)


def _morning_write(world: Sources, keys: list[str], on: bool) -> None:
    world.morning.book.choose({"on": on})


WRITERS: dict[SourceKind, Callable[[Sources, list[str], bool], None]] = {
    SourceKind.APP: _app_write,
    SourceKind.ROUTINE: _routine_write,
    SourceKind.AGENT: _agent_write,
    SourceKind.MORNING: _morning_write,
}

# How many keys an id of each kind has after its kind: an app's id; an agent and its routine; an agent; none.
KEYS = {SourceKind.APP: 1, SourceKind.ROUTINE: 2, SourceKind.AGENT: 1, SourceKind.MORNING: 0}


# --- the list and the switch -------------------------------------------------------------------------------------------


def sources(world: Sources, language: str | None = None) -> list[dict[str, Any]]:
    """Every source that can notify the person, every kind in its order. Each kind is read through READERS."""
    words = {**words_in(world.settings, language), "_language": language}
    out: list[dict[str, Any]] = []
    for kind in SourceKind:
        out += sorted(READERS[kind](world, words), key=lambda e: (str(e["owner"].get("name", "")).casefold(), str(e["name"]).casefold()))
    return out


def set_source(world: Sources, given: str, on: bool, language: str | None = None) -> dict[str, Any]:
    """Turns one source off or on and answers with it as the list reads it now. Only a source the list has can be switched,
    so an id for something that cannot notify (an agent without the tool, a deleted app) is refused before anything changes."""
    kind, keys = parse(given)
    if len(keys) != KEYS[kind] or not all(keys):
        raise SourceError(f"there is no source {given}", 404)
    wanted = source_id(kind, *keys)
    if not any(e["id"] == wanted for e in sources(world, language)):
        raise SourceError(f"there is no source {given}", 404)
    WRITERS[kind](world, keys, on)
    found = next((e for e in sources(world, language) if e["id"] == wanted), None)
    if found is None:
        raise SourceError(f"{given} is gone after the change", 409)
    return found
