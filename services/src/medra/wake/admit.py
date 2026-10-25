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

from medra.wake.triggers import TRIGGERS, needs_of, triggers_of, words_of

# Each thing a trigger (or a fact) may need, and where the person turns it on.
NEEDS: dict[str, str] = {
    "calendar": "signals",
    "location": "signals",
    "notifications": "signals",
    "alarm_clock": "alarm_clock",
    "sun_place": "settings",
    "home_assistant": "home_assistant",
}
# The needs that are a signal of the phone's, by the signal's kind (learning/kinds.py).
SIGNAL_OF: dict[str, str] = {"calendar": "calendar", "location": "location", "notifications": "notifications"}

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
    """Every problem that keeps [routine] from being activated, in order: for each trigger, a kind not built yet, then each
    of its needs [has] says the person has not turned on. Empty when it may run."""
    out: list[Problem] = []
    for i, trigger in enumerate(triggers_of(routine), 1):
        part = f"when {i}"
        if not TRIGGERS[trigger.kind].built:
            out.append(Problem(part, NOT_BUILT, trigger.kind))
            continue
        for need in needs_of(trigger):
            if not has(need):
                out.append(Problem(part, NEEDS_ACCESS, need, NEEDS[need]))
    return out


def access(settings: Any, kind_on: Callable[[str], bool] | None = None, connected: Callable[[], bool] | None = None) -> Callable[[str], bool]:
    """Whether the person has each need on now, as the server reads it: a signal they allowed ([kind_on]), the Despertador
    not off, where they live for the sun, Home Assistant connected ([connected]). One function for every need, so admit
    and the card read the same."""

    def has(need: str) -> bool:
        if need in SIGNAL_OF:
            return bool(kind_on and kind_on(SIGNAL_OF[need]))
        if need == "alarm_clock":
            return settings.alarm_clock.mode != "off"
        if need == "sun_place":
            return settings.routines.sun.latitude is not None and settings.routines.sun.longitude is not None
        if need == "home_assistant":
            return bool(connected and connected())
        return False

    return has
