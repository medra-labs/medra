"""The morning summary: a short card of the day, made at the time the person chose, shown on the home and sent as one
notification (docs/DECISIONS.md, "The morning summary").

It is the day card, made on a schedule and with more to go on. When it is on, today's card is the summary: the scheduler
makes it at the person's time (or when the quiet hours end, if the time falls inside them), keeps it where the day card
is kept, and the home's day card block shows it. Before that time the block shows nothing for today. When it is off, the
day card works as before (proactive.py).

What it is made from: facts the server already has, put in the guidance as data (the weather where the person is, their
apps' goals and reminders for today, what agents did or wait on), and one quiet turn of the configured agent that may
read the connectors given to it (a calendar, for one) under the same grants as any turn. A tool that would ask does not
run, since nobody is there to answer. Without a connector, the guidance says nothing about one.

The person's choice (on, the time, whether it notifies) is kept in `morning.dir`, starts from the settings, and changes
from Notificaciones and from the block. Each run is a line in the wake log, so it is reachable there like a routine's.
"""

import asyncio
import json
import logging
import re
from collections.abc import Awaitable, Callable
from datetime import date, datetime, time, timedelta
from pathlib import Path
from typing import Any

from medra.notify.book import clip
from medra.atomic import write_atomic
from medra.schedule import missed
from medra.settings import Settings
from medra.tools.registry import in_language, language_code
from medra.wake.gate import Because, Facts, Gate, Kind, Verdict, rules
from medra.wake.waker import quiet

log = logging.getLogger("medra")

CLOCK = re.compile(r"^([01]\d|2[0-3]):([0-5]\d)$")
FENCE = re.compile(r"```[^\n]*\n.*?(?:```|\Z)", re.DOTALL)
WEEKDAYS = ["Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"]


class MorningError(Exception):
    def __init__(self, message: str, status: int = 400):
        super().__init__(message)
        self.status = status


def clock_of(text: str) -> time:
    found = CLOCK.match(text or "")
    if not found:
        raise MorningError("at is a time as HH:MM")
    return time(int(found.group(1)), int(found.group(2)))


def slot_of(day: date, at: str, quiet_hours: str | None, zone: Any) -> datetime:
    """The moment of [day] the summary is made: [at], or the end of the quiet hours when [at] falls inside them."""
    slot = datetime.combine(day, clock_of(at), tzinfo=zone)
    if quiet(slot, quiet_hours):
        end = clock_of(str(quiet_hours).split("-")[1])
        moved = datetime.combine(day, end, tzinfo=zone)
        slot = moved if moved > slot else moved + timedelta(days=1)
    return slot


def candidate(now: datetime, choice: dict[str, Any], made: str | None, settings: Settings) -> datetime | None:
    """Today's slot, when the summary is something to decide on now: the person has it on, its time has come and today's is
    not made yet. Whether it is made then is the gate's (wake/gate.py)."""
    if not settings.morning.enabled or not choice.get("on"):
        return None
    slot = slot_of(now.date(), choice["at"], settings.wake_quiet_hours, now.tzinfo)
    if slot > now or made == now.date().isoformat():
        return None
    return slot


def morning_facts(now: datetime, slot: datetime, settings: Settings) -> Facts:
    """What the gate's rules for the summary look at: whether its time is older than `catch_up_hours` (a server that was down
    all morning does not send it at night)."""
    return Facts(missed=missed(settings, "morning", now, slot))


def due(now: datetime, choice: dict[str, Any], made: str | None, settings: Settings) -> datetime | None:
    """The slot to make today's summary for, when it is due now: a candidate the gate's rules let through."""
    slot = candidate(now, choice, made, settings)
    if slot is None or not rules(Kind.MORNING, morning_facts(now, slot, settings)).go:
        return None
    return slot


def split_answer(text: str, limit: int) -> tuple[str, str]:
    """The screen (the fenced block, or the whole answer when it has none) and the plain line after it, for the
    notification. The line is cut to [limit] at a word."""
    found = FENCE.search(text)
    if not found:
        return text.strip(), ""
    inner = found.group(0).split("\n", 1)[1] if "\n" in found.group(0) else ""
    screen = inner.removesuffix("```").strip()
    rest = (text[: found.start()] + "\n" + text[found.end() :]).strip()
    line = next((x.strip() for x in rest.splitlines() if x.strip()), "")
    return screen, clip(line, limit) if line else ""


class MorningBook:
    """The person's choice and the last day a summary was made, in `morning.dir`."""

    def __init__(self, settings: Settings):
        self.settings = settings
        self.folder: Path = settings.morning.dir

    def _read(self, name: str) -> dict[str, Any]:
        try:
            found = json.loads((self.folder / name).read_text())
        except (OSError, json.JSONDecodeError):
            return {}
        return found if isinstance(found, dict) else {}

    def _save(self, name: str, value: dict[str, Any]) -> None:
        write_atomic(self.folder / name, json.dumps(value, indent=2, ensure_ascii=False))

    def choice(self) -> dict[str, Any]:
        """On, the time and whether it notifies: the person's, over the settings' defaults; and the language of the phone
        that last read or set it, which the summary is written in."""
        m = self.settings.morning
        kept = self._read("choice.json")
        out = {"on": m.on, "at": m.at, "notify": m.notify, "language": None}
        for key, kind in (("on", bool), ("notify", bool), ("at", str), ("language", str)):
            if isinstance(kept.get(key), kind):
                out[key] = kept[key]
        if not CLOCK.match(out["at"]):
            out["at"] = m.at
        return out

    def choose(self, change: dict[str, Any]) -> dict[str, Any]:
        """Keeps what the person changed (any of on, at, notify) and answers with the choice as read back."""
        kept = {k: v for k, v in self._read("choice.json").items() if k in ("on", "at", "notify", "language")}
        for key in ("on", "notify"):
            if key in change and change[key] is not None:
                if not isinstance(change[key], bool):
                    raise MorningError(f"{key} is true or false")
                kept[key] = change[key]
        if change.get("at") is not None:
            clock_of(str(change["at"]))
            if kept.get("at") != change["at"]:
                # A new time is a new start: today's summary may be made again at it.
                self._save("state.json", {k: v for k, v in self._read("state.json").items() if k != "made"})
            kept["at"] = change["at"]
        self._save("choice.json", kept)
        return self.choice()

    def heard(self, language: str | None) -> None:
        """The phone that asked speaks [language]: the next summary is written in it."""
        code = language_code(language)
        if code and self._read("choice.json").get("language") != code:
            self._save("choice.json", {**self._read("choice.json"), "language": code})

    def made(self) -> str | None:
        found = self._read("state.json").get("made")
        return found if isinstance(found, str) else None

    def mark_made(self, day: date) -> None:
        self._save("state.json", {**self._read("state.json"), "made": day.isoformat()})


async def weather_facts(place: str | None, forecast: Callable[[str, str], Awaitable[dict[str, Any] | None]] | None) -> list[str]:
    """Today's weather in [place] as a few lines, or none when there is no place or the service fails."""
    if not place or forecast is None:
        return []
    try:
        data = await forecast(place, "celsius")
    except Exception:
        log.warning("the weather for the morning summary failed", exc_info=True)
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


class MorningSummary:
    """Makes the summary at its time, by hand, and on the home's request once its time has passed."""

    def __init__(
        self,
        settings: Settings,
        book: MorningBook,
        now: Callable[[], datetime],
        facts: Callable[[], Awaitable[tuple[list[str], list[str]]]],
        turn: Callable[[str], Awaitable[tuple[str, list[str]]]],
        keep: Callable[[date, dict[str, Any]], None],
        read: Callable[[date], dict[str, Any] | None],
        notify: Callable[[str, str], dict[str, Any] | None],
        log_wake: Callable[[dict[str, Any]], None],
        gate: Gate | None = None,
    ):
        """[facts] gives the lines it knows and the connected services; [turn] runs the agent's quiet turn and gives its text
        and the tools it used; [keep] stores the card as the day's; [notify] sends its notification under every rule (None
        when there is no agent to send it); [log_wake] writes a line of the wake log."""
        self.settings = settings
        self.book = book
        self.now = now
        self.facts = facts
        self.turn = turn
        self.keep = keep
        self.read = read
        self.notify = notify
        self.log_wake = log_wake
        self.gate = gate or Gate(settings, now)
        self.lock = asyncio.Lock()

    def name(self, language: str | None) -> str:
        return in_language(self.settings.morning.names, language) or "Morning summary"

    def state(self, language: str | None = None) -> dict[str, Any]:
        """The choice, when it is made next (after the quiet hours) and whether today's is made."""
        choice = self.book.choice()
        now = self.now()
        slot = slot_of(now.date(), choice["at"], self.settings.wake_quiet_hours, now.tzinfo)
        made = self.book.made()
        if slot <= now or made == now.date().isoformat():
            slot = slot_of(now.date() + timedelta(days=1), choice["at"], self.settings.wake_quiet_hours, now.tzinfo)
        return {
            **{k: choice[k] for k in ("on", "at", "notify")},
            "enabled": self.settings.morning.enabled,
            "name": self.name(language or choice.get("language")),
            "next": slot.isoformat(timespec="minutes") if choice["on"] and self.settings.morning.enabled else None,
            "moved": slot.strftime("%H:%M") != choice["at"],
            "made_today": made == now.date().isoformat(),
            "quiet_hours": self.settings.wake_quiet_hours,
        }

    def waiting_for_time(self) -> bool:
        """Whether today's card is the summary and its time has not come yet: the home shows nothing for today until then."""
        choice = self.book.choice()
        if not self.settings.morning.enabled or not choice["on"]:
            return False
        now = self.now()
        return self.book.made() != now.date().isoformat() and slot_of(now.date(), choice["at"], self.settings.wake_quiet_hours, now.tzinfo) > now

    def past_its_morning(self) -> bool:
        """Whether today's morning is over (`morning.until`): a summary not made by then is not made on the home's request,
        so it is never written at night."""
        now = self.now()
        return now >= datetime.combine(now.date(), clock_of(self.settings.morning.until), tzinfo=now.tzinfo)

    def on(self) -> bool:
        return self.settings.morning.enabled and bool(self.book.choice()["on"])

    async def tick(self) -> dict[str, Any] | None:
        """One look at the clock: makes today's summary when it is due."""
        now = self.now()
        slot = candidate(now, self.book.choice(), self.book.made(), self.settings)
        if slot is None:
            return None
        trigger = {"kind": "time", "slot": slot.isoformat(timespec="minutes")}
        verdict = self.decide(trigger, morning_facts(now, slot, self.settings))
        if not verdict.go:
            return None
        return await self.make(trigger, verdict=verdict)

    def decide(self, trigger: dict[str, Any], facts: Facts) -> Verdict:
        """The gate's decision on making the summary: by its rules on schedule, let through when the person or the home
        asked."""
        by_hand = trigger.get("kind") != "time"
        return self.gate.decide(
            Kind.MORNING,
            facts,
            agent=self.settings.morning.agent,
            subject="morning",
            because=Because.HAND if trigger.get("kind") == "manual" else Because.SCHEDULE,
            by_hand=by_hand,
            occasion=self.now().date().isoformat(),
            context={"routine": "morning", "slot": trigger.get("slot"), "asked": trigger.get("kind") if by_hand else None},
        )

    def today(self) -> dict[str, Any] | None:
        """Today's summary, when it was made."""
        found = self.read(self.now().date())
        return found if found and found.get("kind") == "morning" else None

    async def make(self, trigger: dict[str, Any], again: bool = False, verdict: Verdict | None = None) -> dict[str, Any]:
        """Makes today's summary, keeps it as today's card and sends its notification; one already made today is given back
        unless [again]. Today is marked made before the run starts, so a restart in the middle does not make it twice, and
        two requests at once make it once. Returns the card; raises MorningError when it failed."""
        async with self.lock:
            now = self.now()
            today = now.date()
            if not again and (found := self.today()) is not None:
                return found
            self.book.mark_made(today)
            # Made by the scheduler, the gate decided already; asked by the person or the home, it is decided here.
            verdict = verdict or self.decide(trigger, Facts())
            choice = self.book.choice()
            language = choice.get("language") or self.settings.language or "en"
            row = {"id": f"m{today.strftime('%Y%m%d')}{now.strftime('%H%M%S')}", "agent": self.settings.morning.agent, "routine": "morning", "name": self.name(language),
                   "trigger": trigger, "at": now.isoformat(timespec="seconds"), "conversation": "", "opens": "home", "outcome": "running",
                   **({"decision": verdict.id} if verdict.id else {})}
            self.log_wake(row)
            try:
                lines, services = await self.facts()
                instruction = self.settings.prompts.morning.format(
                    weekday=WEEKDAYS[today.weekday()],
                    date=today.isoformat(),
                    time=now.strftime("%H:%M"),
                    language=language,
                    facts="\n".join(f"- {line}" for line in lines) or "- Nothing yet.",
                    services=self.settings.prompts.morning_services.format(services=", ".join(services)) if services else "",
                    line_chars=self.settings.morning.line_chars,
                )
                text, used = await self.turn(instruction)
                screen, line = split_answer(text, self.settings.morning.line_chars)
                if not screen:
                    raise MorningError("the agent wrote no summary", 503)
            except Exception as error:
                self.log_wake({"id": row["id"], "outcome": "error", "reason": str(error)[:200], "ended": self.now().isoformat(timespec="seconds")})
                raise MorningError(str(error) if isinstance(error, MorningError) else "the morning summary failed", 503) from error
            card = {
                "date": today.isoformat(),
                "agent": self.settings.morning.agent,
                "kind": "morning",
                "screen": screen,
                "line": line,
                "created_at": self.now().isoformat(timespec="seconds"),
                "tools_used": used,
            }
            self.keep(today, card)
            sent = None
            if choice["notify"]:
                title = in_language(self.settings.morning.titles, language) or "Your morning"
                sent = self.notify(title, line or title)
            self.log_wake({"id": row["id"], "outcome": "done", "summary": line, "did": list(dict.fromkeys(used)), "ended": self.now().isoformat(timespec="seconds"),
                           **({"notice": sent.get("outcome"), "notice_reason": sent.get("reason")} if sent else {})})
            return card

    async def run(self, sleep: Callable[[float], Awaitable[None]] = asyncio.sleep) -> None:
        """The scheduler: a look every `wake_tick_seconds`. A failed summary is logged; tomorrow's is made as usual."""
        while True:
            try:
                await self.tick()
            except MorningError:
                pass
            except Exception:
                log.exception("the morning summary failed")
            await sleep(self.settings.wake_tick_seconds)
