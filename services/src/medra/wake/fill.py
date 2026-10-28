"""When a routine that fills an app runs, which period its fill is about and until when it is current
(docs/plans/agent-filled-apps.md, "When it is filled" and "The greeting at night").

A fill belongs to its routine's window: from the slot that started it until the routine's `fill.until` (the morning
until 14:00) or, without one, its next slot. A wake inside the window writes content for that window. A wake outside it
does not write the window's content: a slot caught up after its window closed is skipped, opening the app does not wake
it, and a wake by hand writes content about now, current until the next slot, only once the person said so. That is
the fix for the morning summary written at night.

`window_of` is the one rule every way of waking a filling routine goes through: the scheduler, opening the app, by hand
and an event. tests/test_fills.py walks every hour of a day against it.
"""

from dataclasses import dataclass
from datetime import datetime, time, timedelta
from typing import Any

from cronsim import CronSim

from medra.apps.fills import period_of
from medra.settings import Settings
from medra.wake.triggers import TRIGGERS, Sources, cron_of, slots_of, triggers_of

LOOK_BACK_DAYS = 8  # a week's routine has a slot within it


@dataclass(frozen=True)
class Window:
    start: datetime  # the slot that opened it
    end: datetime  # when its fill stops being current
    about: str  # the period it is about: "2026-10-28 morning"

    def holds(self, at: datetime) -> bool:
        return self.start <= at < self.end


def _clock(text: str) -> time:
    hours, minutes = text.split(":")
    return time(int(hours), int(minutes))


def slots(routine: Any, start: datetime, end: datetime, sources: Sources | None) -> list[datetime]:
    """Every slot of [routine]'s scheduled triggers from [start] to [end], in order."""
    found: list[datetime] = []
    for trigger in triggers_of(routine):
        if trigger.kind == "time" and trigger.schedule is not None:
            for slot in CronSim(cron_of(trigger.schedule), start - timedelta(seconds=1)):
                if slot > end:
                    break
                found.append(slot)
        elif TRIGGERS[trigger.kind].scheduled and sources is not None:
            found += [slot for slot, _ in slots_of(trigger, sources, start, end)]
    return sorted(set(found))


def about_of(at: datetime, settings: Settings) -> str:
    """The period a fill made at [at] is about, as it is kept: the date and the part of the day."""
    return f"{at.date().isoformat()} {period_of(at, settings)}"


def window_of(routine: Any, at: datetime, settings: Settings, sources: Sources | None = None) -> Window | None:
    """The window [at] falls in: the latest slot of the routine not after [at], until its `fill.until` or its next slot.
    None when [at] is outside every window (before the first slot, or after the window closed) or the routine has no
    scheduled trigger."""
    found = slots(routine, at - timedelta(days=LOOK_BACK_DAYS), at + timedelta(days=LOOK_BACK_DAYS), sources)
    before = [s for s in found if s <= at]
    if not before:
        return None
    start = before[-1]
    after = [s for s in found if s > start]
    end = after[0] if after else start + timedelta(hours=settings.fill.default_valid_hours)
    until = routine.fill.until
    if until:
        closing = datetime.combine(start.date(), _clock(until), tzinfo=start.tzinfo)
        if closing <= start:
            closing += timedelta(days=1)
        end = min(end, closing)
    window = Window(start, end, about_of(start, settings))
    return window if window.holds(at) else None


def next_after(routine: Any, at: datetime, settings: Settings, sources: Sources | None = None) -> datetime | None:
    found = [s for s in slots(routine, at, at + timedelta(days=LOOK_BACK_DAYS), sources) if s > at]
    return found[0] if found else None


def window_for(routine: Any, trigger: dict[str, Any], now: datetime, settings: Settings, sources: Sources | None = None) -> Window | None:
    """The window a wake for [trigger] writes into, or None when it must not write (the one rule for every way in):
    - a slot: the window its slot opened, while it is still open now;
    - opening the app: the window now falls in;
    - an event: from now, for `fill.default_valid_hours` or until the next slot;
    - by hand: the window now falls in, or, outside every window, only with `outside: "now"` (the person said so),
      content about now, current until the next slot."""
    kind = trigger.get("kind")
    if kind == "time":
        try:
            slot = datetime.fromisoformat(str(trigger.get("slot")))
        except ValueError:
            slot = now
        found = window_of(routine, slot, settings, sources)
        return found if found is not None and found.holds(now) else None
    if kind == "event":
        nxt = next_after(routine, now, settings, sources)
        end = now + timedelta(hours=settings.fill.default_valid_hours)
        return Window(now, min(end, nxt) if nxt else end, about_of(now, settings))
    found = window_of(routine, now, settings, sources)
    if found is not None or kind == "opened":
        return found
    if trigger.get("outside") == "now":
        nxt = next_after(routine, now, settings, sources)
        return Window(now, nxt or now + timedelta(hours=settings.fill.default_valid_hours), about_of(now, settings))
    return None
