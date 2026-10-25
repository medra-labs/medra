"""What a routine checks before it runs, and what a `read` step reads (docs/PLATFORM.md, "Guards" and "Passing values").

Facts are one closed table, `FACTS`: each row says its fields and their types, the arguments it takes, what it needs (the
ids of NEEDS in wake/admit.py), where it is read and whether it is built. Guards, the `read` step and the card's "+ dato"
picker all read this one table.

A guard reads one fact and compares one field with `eq`, `ne`, `in`, `gte`, `lte`, `has` or `between`. A routine's
`only_if` (and a step's) is `{"all": [...]}` or `{"any": [...]}`, one level, never nested. `evaluate` reads the facts
once each and says whether the guards hold, do not hold, or could not be read. When a fact cannot be read, Medra does not
guess: the routine does not run and the person is told once (`UnknownBook`), the same way for every routine.
"""

import json
from collections.abc import Awaitable, Callable
from dataclasses import dataclass, field
from datetime import date, datetime, timedelta
from pathlib import Path
from typing import Any, Literal

from pydantic import BaseModel, ConfigDict, Field, model_validator

from medra.atomic import write_atomic

CLOCK_CHARS = 5


class Strict(BaseModel):
    model_config = ConfigDict(extra="forbid")


@dataclass(frozen=True)
class FieldSpec:
    """One field of a fact: its type (`text`, `number`, `bool`, `clock` as HH:MM, `list`) and its unit, said with a value."""

    type: str
    unit: str = ""


@dataclass(frozen=True)
class FactKind:
    """One row of FACTS. [args] are what a guard or a read may name ({"day": "tomorrow"}), with the values each takes (an
    empty tuple takes any text)."""

    fact: str
    where: str
    needs: tuple[str, ...]
    fields: dict[str, FieldSpec]
    args: dict[str, tuple[str, ...]]
    built: bool


TEXT, NUMBER, BOOL, CLOCK, LIST = FieldSpec("text"), FieldSpec("number"), FieldSpec("bool"), FieldSpec("clock"), FieldSpec("list")
DAY = {"day": ("today", "tomorrow")}

FACTS: dict[str, FactKind] = {
    row.fact: row
    for row in (
        FactKind("day", "server", ("calendar",), {"kind": TEXT, "weekday": NUMBER}, DAY, True),
        FactKind("time", "server", (), {"now": CLOCK}, {}, True),
        FactKind("weather", "server", ("weather_place",), {"now": FieldSpec("number", "°C"), "max": FieldSpec("number", "°C"), "min": FieldSpec("number", "°C"), "rain_chance": FieldSpec("number", "%")}, DAY, True),
        FactKind("calendar", "server", ("calendar",), {"has_event": BOOL, "busy_now": BOOL, "next_start": CLOCK, "next_title": TEXT}, {**DAY, "calendar": (), "title": ()}, True),
        FactKind("ran", "server", (), {"today": BOOL}, {}, True),
        FactKind("home", "server", ("home_assistant",), {"someone_home": BOOL, "who": LIST}, {}, True),
        FactKind("entity", "server", ("home_assistant",), {"state": TEXT, "attribute": TEXT}, {"entity": (), "attribute": ()}, True),
        FactKind("place", "phone", ("location",), {"at": TEXT}, {}, False),
        FactKind("phone", "phone", (), {"charging": BOOL, "battery": FieldSpec("number", "%"), "ringer": TEXT}, {}, False),
        FactKind("app", "server", (), {"entries_today": NUMBER, "last": TEXT}, {"app": ()}, False),
        FactKind("sleep", "server", (), {"last_night_hours": FieldSpec("number", "h")}, {}, False),
    )
}
FACT_NAMES = tuple(FACTS)
OPS = ("eq", "ne", "in", "gte", "lte", "has", "between")


class Guard(Strict):
    """One check: a fact's field compared with a value. `in` takes a list, `between` two values (times may cross midnight),
    `gte` and `lte` a number or a time."""

    fact: Literal["day", "time", "weather", "calendar", "ran", "home", "entity", "place", "phone", "app", "sleep"]
    field: str
    op: Literal["eq", "ne", "in", "gte", "lte", "has", "between"]
    value: Any = None
    args: dict[str, str] = Field(default_factory=dict)

    @model_validator(mode="after")
    def _check(self) -> "Guard":
        row = FACTS[self.fact]
        if self.field not in row.fields:
            raise ValueError(f"the {self.fact} fact has the fields {', '.join(row.fields)}")
        check_args(self.fact, self.args)
        if self.op == "in" and not isinstance(self.value, list):
            raise ValueError("an in check takes a list of values")
        if self.op == "between" and not (isinstance(self.value, list) and len(self.value) == 2):
            raise ValueError("a between check takes two values")
        if self.op in ("gte", "lte") and _comparable(self.value) is None:
            raise ValueError(f"a {self.op} check takes a number or a time as HH:MM")
        return self


def check_args(fact: str, args: dict[str, Any]) -> None:
    """Raises ValueError when [args] are not what [fact] takes."""
    allowed = FACTS[fact].args
    for key, value in args.items():
        if key not in allowed:
            raise ValueError(f"the {fact} fact takes {', '.join(allowed) or 'no arguments'}")
        if allowed[key] and value not in allowed[key]:
            raise ValueError(f"{key} is one of {', '.join(allowed[key])}")


class OnlyIf(Strict):
    """"Solo si": every guard of `all` must hold, or one of `any`. One level, never nested."""

    all: list[Guard] | None = None
    any: list[Guard] | None = None

    @model_validator(mode="after")
    def _check(self) -> "OnlyIf":
        if bool(self.all) == bool(self.any):
            raise ValueError("only_if is either all or any, with at least one check")
        return self

    @property
    def guards(self) -> list[Guard]:
        return list(self.all or self.any or [])


# --- comparing -----------------------------------------------------------------------------------------------------------


def _comparable(value: Any) -> float | None:
    """A number, or a time HH:MM as minutes, or None."""
    if isinstance(value, bool):
        return None
    if isinstance(value, int | float):
        return float(value)
    text = str(value)
    if len(text) == CLOCK_CHARS and text[2] == ":" and text[:2].isdigit() and text[3:].isdigit():
        return float(int(text[:2]) * 60 + int(text[3:]))
    try:
        return float(text)
    except ValueError:
        return None


def guard_holds(actual: Any, op: str, value: Any) -> bool:
    """Whether a fact's [actual] value passes [op] against [value]: text ignoring case, numbers as numbers, times as times,
    `between` from the first to the second (a span of times may cross midnight)."""

    def same(a: Any, b: Any) -> bool:
        x, y = _comparable(a), _comparable(b)
        if x is not None and y is not None:
            return x == y
        if isinstance(a, str) and isinstance(b, str):
            return a.strip().casefold() == b.strip().casefold()
        return a == b

    if op == "eq":
        return same(actual, value)
    if op == "ne":
        return not same(actual, value)
    if op == "in":
        return any(same(actual, v) for v in value or [])
    if op == "has":
        return isinstance(actual, list) and any(same(a, value) for a in actual)
    a = _comparable(actual)
    if op == "between":
        low, high = (_comparable(v) for v in value)
        if a is None or low is None or high is None:
            return False
        return low <= a <= high if low <= high else a >= low or a <= high
    b = _comparable(value)
    if a is None or b is None:
        return False
    return a >= b if op == "gte" else a <= b


@dataclass
class Checked:
    """What the guards said: `holds`, `held` (one did not hold: [guard] says which) or `unknown` ([unknown] lists the facts
    that could not be read), and each guard with the value read."""

    state: str
    guard: int | None = None
    unknown: list[str] = field(default_factory=list)
    seen: list[dict[str, Any]] = field(default_factory=list)
    read: list[str] = field(default_factory=list)


Reader = Callable[[str, dict[str, Any]], Awaitable[dict[str, Any] | None]]


def key_of(fact: str, args: dict[str, Any]) -> str:
    return f"{fact}:{json.dumps(args, sort_keys=True)}"


async def evaluate(only_if: OnlyIf | None, read: Reader) -> Checked:
    """Whether [only_if] holds, reading each fact once through [read] (None when it cannot be read). With `all`, one guard
    that does not hold is enough to hold the routine back, whatever could not be read; otherwise any fact not read makes it
    unknown. With `any`, one guard that holds is enough; otherwise any fact not read makes it unknown."""
    if only_if is None:
        return Checked("holds")
    values: dict[str, dict[str, Any] | None] = {}
    seen: list[dict[str, Any]] = []
    results: list[bool | None] = []
    for guard in only_if.guards:
        key = key_of(guard.fact, guard.args)
        if key not in values:
            values[key] = await read(guard.fact, guard.args)
        got = values[key]
        if got is None or guard.field not in got:
            results.append(None)
            seen.append({"fact": guard.fact, "field": guard.field, "value": None, "holds": None})
            continue
        ok = guard_holds(got[guard.field], guard.op, guard.value)
        results.append(ok)
        seen.append({"fact": guard.fact, "field": guard.field, "value": got[guard.field], "holds": ok})
    unknown = list(dict.fromkeys(g.fact for g, r in zip(only_if.guards, results) if r is None))
    read_ok = list(dict.fromkeys(g.fact for g, r in zip(only_if.guards, results) if r is not None and g.fact not in unknown))
    if only_if.all:
        if False in results:
            return Checked("held", results.index(False), unknown, seen, read_ok)
        return Checked("unknown", None, unknown, seen, read_ok) if unknown else Checked("holds", None, [], seen, read_ok)
    if True in results:
        return Checked("holds", None, unknown, seen, read_ok)
    return Checked("unknown", None, unknown, seen, read_ok) if unknown else Checked("held", 0, [], seen, read_ok)


def shown_value(value: Any, spec: FieldSpec) -> str:
    """A fact's value as it goes into a step's text: a number with the unit its fact declares, a list joined."""
    if isinstance(value, bool):
        return "true" if value else "false"
    if isinstance(value, int | float):
        return f"{value:g} {spec.unit}".strip() if spec.unit else f"{value:g}"
    if isinstance(value, list):
        return ", ".join(str(v) for v in value)
    return "" if value is None else str(value)


# --- the one rule for what could not be read ----------------------------------------------------------------------------


class UnknownBook:
    """The one rule for a fact a routine could not read, the same for every routine: the person is told once per routine
    and fact, and again only after that fact was read once more. Kept in `wake_dir/unknown.json`."""

    def __init__(self, folder: Path):
        self.file = folder / "unknown.json"

    def _state(self) -> dict[str, list[str]]:
        try:
            found = json.loads(self.file.read_text())
        except (OSError, json.JSONDecodeError):
            return {}
        return {str(k): [str(x) for x in v] for k, v in found.items() if isinstance(v, list)} if isinstance(found, dict) else {}

    def heard(self, routine: str, unknown: list[str], read: list[str]) -> list[str]:
        """[routine] could not read [unknown] and read [read]: the facts to tell the person about now (not told since they
        last read), and what is kept is written back."""
        state = self._state()
        told = [f for f in state.get(routine, []) if f not in read]
        new = [f for f in unknown if f not in told]
        state[routine] = told + new
        if not state[routine]:
            state.pop(routine, None)
        write_atomic(self.file, json.dumps(state, indent=1))
        return new

    def told(self, routine: str) -> list[str]:
        return self._state().get(routine, [])


# --- reading facts on the server ------------------------------------------------------------------------------------------


@dataclass
class FactReader:
    """Reads the facts that are read on the server. Every source is given by the server; one left unset makes its fact
    unknown, never guessed. [calendar] gives the phone's events between two days and [calendar_fresh] whether it was sent
    recently enough (`routines.facts.max_age_minutes`); [forecast] is the weather (tools/weather.py); [wakes] the wake log,
    newest first; [home] reads Home Assistant's states (wake/home.py)."""

    settings: Any
    now: Callable[[], datetime]
    calendar: Callable[[date, date], list[dict[str, Any]]] | None = None
    calendar_fresh: Callable[[float], bool] | None = None
    forecast: Callable[[str, str], Awaitable[dict[str, Any] | None]] | None = None
    wakes: Callable[[], list[dict[str, Any]]] | None = None
    home: Any = None

    def _day(self, args: dict[str, Any]) -> date:
        today = self.now().date()
        return today + timedelta(days=1) if args.get("day") == "tomorrow" else today

    def _fresh(self) -> bool:
        if self.calendar is None or self.calendar_fresh is None:
            return False
        return self.calendar_fresh(self.settings.routines.facts.max_age_minutes.get("calendar", 2160) / 60)

    def day_of(self, day: date) -> dict[str, Any] | None:
        """The `day` fact of [day]: a holiday, a weekend or a workday, and its weekday. None when the calendar is not fresh
        enough to say whether it is a holiday. The phone's plan works it out ahead with this same function
        (wake/phone_plan.py)."""
        from medra.alarm_clock import holiday_of

        if not self._fresh():
            return None
        after = self.settings.alarm_clock.after_sleep
        holiday = holiday_of(self.calendar(day, day), day, after.holiday_calendars)  # type: ignore[misc]
        kind = "holiday" if holiday else "weekend" if day.isoweekday() in after.weekend_days else "workday"
        return {"kind": kind, "weekday": day.isoweekday()}

    async def read(self, fact: str, args: dict[str, Any], routine: str | None = None) -> dict[str, Any] | None:
        """The fact's fields now, or None when it cannot be read."""
        try:
            return await self._read(fact, args, routine)
        except Exception:  # a source that breaks is a fact not read, never a guess
            return None

    async def _read(self, fact: str, args: dict[str, Any], routine: str | None) -> dict[str, Any] | None:
        from medra.wake.triggers import _matches

        now = self.now()
        if fact == "time":
            return {"now": now.strftime("%H:%M")}
        if fact == "ran":
            if self.wakes is None or routine is None:
                return None
            today = now.date().isoformat()
            ran = any(r.get("routine") == routine and r.get("outcome") not in ("skipped", None) and str(r.get("at", "")).startswith(today) for r in self.wakes())
            return {"today": ran}
        if fact == "day":
            return self.day_of(self._day(args))
        if fact == "calendar":
            if not self._fresh():
                return None
            day = self._day(args)
            match = {k: str(v) for k, v in args.items() if k in ("calendar", "title")}
            events = self.calendar(day, day)  # type: ignore[misc]
            named = [e for e in events if _matches({**e, "all_day": False}, match)]
            timed = [e for e in named if not e.get("all_day")]
            busy = any(datetime.fromisoformat(e["start"]) <= now <= datetime.fromisoformat(e.get("end") or e["start"]) for e in timed)
            later = sorted((e for e in timed if datetime.fromisoformat(e["start"]) > now), key=lambda e: e["start"])
            return {
                "has_event": bool(named),
                "busy_now": busy,
                "next_start": datetime.fromisoformat(later[0]["start"]).astimezone(now.tzinfo).strftime("%H:%M") if later else None,
                "next_title": str(later[0].get("title") or "") if later else None,
            }
        if fact == "weather":
            place = self.settings.routines.facts.weather_place.strip()
            if not place or self.forecast is None:
                return None
            data = await self.forecast(place, "celsius")
            if not data:
                return None
            daily = data.get("daily") or {}
            i = 1 if args.get("day") == "tomorrow" else 0

            def at(name: str) -> Any:
                values = daily.get(name) or []
                return values[i] if i < len(values) else None

            out = {"max": at("temperature_2m_max"), "min": at("temperature_2m_min"), "rain_chance": at("precipitation_probability_max")}
            if i == 0:
                out["now"] = (data.get("current") or {}).get("temperature_2m")
            return {k: v for k, v in out.items() if v is not None} or None
        if fact in ("home", "entity") and self.home is not None:
            return await self.home.fact(fact, args)
        return None


# --- how the card says it ------------------------------------------------------------------------------------------------


def guard_said(guard: Guard, settings: Any, language: str | None) -> str:
    """One check as the card's "Solo si" says it, in [language]: the fact, its field, the comparison and the value."""
    from medra.wake.triggers import words_of

    w = words_of(settings, language)
    value = w["guard.and"].join(str(v) for v in guard.value) if isinstance(guard.value, list) else str(guard.value)
    fact = w.get(f"fact.{guard.fact}", guard.fact)
    field = w.get(f"field.{guard.fact}.{guard.field}", guard.field)
    op = w.get(f"op.{guard.op}", guard.op)
    # A field the fact's name already says ("La hora" and "hora") is said once: "La hora está entre 23:00 y 05:00".
    if field.casefold() in fact.casefold().split():
        return w["guard.line_same"].format(fact=fact, op=op, value=value)
    return w["guard.line"].format(fact=fact, field=field, op=op, value=value)


def only_if_said(only_if: OnlyIf | None, settings: Any, language: str | None) -> dict[str, Any] | None:
    """The card's "Solo si": whether all or any must hold, in words, and each check's line. None without checks."""
    if only_if is None:
        return None
    from medra.wake.triggers import words_of

    w = words_of(settings, language)
    return {"all": bool(only_if.all), "said": w["guard.all" if only_if.all else "guard.any"], "lines": [guard_said(g, settings, language) for g in only_if.guards]}


def catalog(settings: Any, language: str | None) -> list[dict[str, Any]]:
    """Every fact with its fields, their types and units, what it needs and whether it is built, in [language]: what the
    card's "+ dato" picker and "Solo si" offer."""
    from medra.wake.triggers import words_of

    w = words_of(settings, language)
    return [
        {
            "fact": row.fact,
            "title": w.get(f"fact.{row.fact}", row.fact),
            "where": row.where,
            "needs": list(row.needs),
            "built": row.built,
            "args": {k: list(v) for k, v in row.args.items()},
            "fields": [{"name": name, "type": spec.type, "unit": spec.unit, "title": w.get(f"field.{row.fact}.{name}", name)} for name, spec in row.fields.items()],
        }
        for row in FACTS.values()
    ]
