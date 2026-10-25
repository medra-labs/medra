"""What a routine needs before it may run (docs/PLATFORM.md, "Routines for many people", "Permissions at save").

`admit(routine, has)` goes over every trigger of the routine (triggers_of) through its kind's row in TRIGGERS, and gives
one `Problem` for each thing it needs that the person has not turned on, and for each kind Medra cannot start a routine
on yet. Every need is one row of `NEEDS`: where the person turns it on. A routine with problems is kept as a draft
(paused) and cannot be activated; the card shows each problem in the person's words with where to fix it.
tests/test_admit.py walks the whole table of kinds, with and without what each needs.

The steps go through the agent's permissions as before (steps.refusal): a step that would ask is refused at save,
since nobody is there to say yes when it runs.
"""

from collections.abc import Callable
from dataclasses import asdict, dataclass
from typing import Any

from medra.wake.facts import FACTS
from medra.wake.triggers import TRIGGERS, needs_of, triggers_of, words_of

# Each thing a trigger (or a fact) may need, and where the person turns it on.
NEEDS: dict[str, str] = {
    "calendar": "signals",
    "location": "signals",
    "notifications": "signals",
    "alarm_clock": "alarm_clock",
    "sun_place": "settings",
    "weather_place": "settings",
    "home_assistant": "home_assistant",
    "background_location": "android",
    "nearby_devices": "android",
    "notification_access": "android_notifications",
    "notification_text": "settings",
}
# The needs that are a signal of the phone's, by the signal's kind (learning/kinds.py).
SIGNAL_OF: dict[str, str] = {"calendar": "calendar", "location": "location", "notifications": "notifications"}
# The needs that are a permission Android grants on the phone, by the phone's own name for it, as the phone last reported
# them (POST /routines/grants, wake/watch.py).
ANDROID: tuple[str, ...] = ("background_location", "nearby_devices", "notification_access")

NEEDS_ACCESS, NOT_BUILT = "needs", "not_built"


@dataclass(frozen=True)
class Problem:
    """One thing that keeps a routine from being activated: in which part ("when 1"), what kind of problem, what it needs
    and where the person turns it on."""

    part: str
    code: str
    need: str | None = None
    where: str | None = None

    def shown(self, settings: Any, language: str | None) -> dict[str, Any]:
        """The problem as the card shows it: its data and its words in [language]."""
        w = words_of(settings, language)
        text = w.get(f"need.{self.need}", self.need or "") if self.code == NEEDS_ACCESS else w.get(f"problem.{self.code}", self.code)
        return {**asdict(self), "text": text, "fix": w.get(f"where.{self.where}") if self.where else None}


def admit(routine: Any, has: Callable[[str], bool]) -> list[Problem]:
    """Every problem that keeps [routine] from being activated, in order: each trigger, each guard of its `only_if`, and
    each step that reads a fact (a read step, or a step's own `only_if`), through its kind's row (TRIGGERS, FACTS): a kind
    not built yet, then each of its needs [has] says the person has not turned on. Empty when it may run."""
    out: list[Problem] = []

    def through(part: str, built: bool, kind: str, needs: tuple[str, ...]) -> None:
        if not built:
            out.append(Problem(part, NOT_BUILT, kind))
            return
        for need in needs:
            if not has(need):
                out.append(Problem(part, NEEDS_ACCESS, need, NEEDS[need]))

    for i, trigger in enumerate(triggers_of(routine), 1):
        through(f"when {i}", TRIGGERS[trigger.kind].built, trigger.kind, needs_of(trigger))
    only_if = getattr(routine, "only_if", None)
    for i, guard in enumerate(only_if.guards if only_if else [], 1):
        row = FACTS[guard.fact]
        through(f"only_if {i}", row.built, guard.fact, row.needs)
    for name in ("steps", "fallback"):
        for i, step in enumerate(getattr(routine, name, None) or [], 1):
            facts = [step.fact] if step.kind == "read" and step.fact else []
            facts += [g.fact for g in (step.only_if.guards if step.only_if else [])]
            for fact in dict.fromkeys(facts):
                through(f"{name} {i}", FACTS[fact].built, fact, FACTS[fact].needs)
    return out


def access(
    settings: Any,
    kind_on: Callable[[str], bool] | None = None,
    connected: Callable[[], bool] | None = None,
    granted: Callable[[str], bool] | None = None,
) -> Callable[[str], bool]:
    """Whether the person has each need on now, as the server reads it: a signal they allowed ([kind_on]), the Despertador
    not off, where they live for the sun, Home Assistant connected ([connected]), an Android permission the phone last
    reported as given ([granted]), a notification's text shared with what it wakes (`router.share_text`). One function
    for every need, so admit and the card read the same."""

    def has(need: str) -> bool:
        if need in ANDROID:
            return bool(granted and granted(need))
        if need == "notification_text":
            return bool(settings.router.share_text)
        if need in SIGNAL_OF:
            return bool(kind_on and kind_on(SIGNAL_OF[need]))
        if need == "alarm_clock":
            return settings.alarm_clock.mode != "off"
        if need == "sun_place":
            return settings.routines.sun.latitude is not None and settings.routines.sun.longitude is not None
        if need == "weather_place":
            return bool(settings.routines.facts.weather_place.strip())
        if need == "home_assistant":
            return bool(connected and connected())
        return False

    return has
