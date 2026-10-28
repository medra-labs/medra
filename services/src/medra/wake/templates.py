"""Routine templates with typed slots (docs/PLATFORM.md, "Routines for many people", "Setting up without a terminal").

A template is a file in `routines.templates.dir` (services/routines/*.json): a routine as data, with `${name}` where a
value of the person goes, and each of those names a typed slot. Every type of slot is one row of `SLOT_TYPES`, a closed
table: the arguments a slot of the type takes, where the card picks its value (a device by its name from Home Assistant,
a place from "Lugares", an app from the person's apps), what that picker needs, and the one check its value goes through
on the server (`check_value`). Nobody types `light.bedroom`; the server still checks it.

`fill` checks each value through its type, fills the routine and gives what POST /agents/{agent}/routines takes, with
`TemplateRef`: the template's id and version and the values given. A routine made from a template keeps its own copy and
that reference; a newer version of the template is offered on the card (`newer`) and never applied by itself.

`ideas` lists every template with whether its needs are met, through the one function that says what a routine needs
(wake/admit.py, `admit`), so the list and the card never disagree: what works now first, then what is one place to turn
something on away (and what turning it on unlocks), then the rest.

A file without `version` (the Despertador's) is not a typed template: it is listed by its `idea` and set up where that
says (`opens`).
"""

import json
import re
from collections.abc import Callable
from dataclasses import dataclass
from datetime import datetime
from pathlib import Path
from typing import Any

from pydantic import BaseModel, ConfigDict, Field, ValidationError, model_validator

from medra.wake.phone_steps import PACKAGE
from medra.wake.triggers import CLOCK

SLOT = re.compile(r"\$\{([a-z][a-z0-9_]{0,63})\}")
ENTITY = re.compile(r"^([a-z_]+)\.[a-z0-9_]+$")
TEMPLATE_ID = re.compile(r"^[a-z][a-z0-9_]{0,40}$")


class TemplateError(Exception):
    """A template or a value given for it that cannot be used. The message is safe to show."""


def slotted(value: Any, values: dict[str, Any], missing: set[str]) -> Any:
    """[value] with each ${name} filled from [values]: a string that is one slot alone takes the value as it is (a number,
    an object), one inside a text takes it as text. A slot with no value stays and is added to [missing]."""
    if isinstance(value, str):
        alone = SLOT.fullmatch(value)
        if alone:
            if values.get(alone.group(1)) is None:
                missing.add(alone.group(1))
                return value
            return values[alone.group(1)]

        def one(found: re.Match) -> str:
            got = values.get(found.group(1))
            if got is None:
                missing.add(found.group(1))
                return found.group(0)
            return got if isinstance(got, str) else json.dumps(got, ensure_ascii=False)

        return SLOT.sub(one, value)
    if isinstance(value, dict):
        return {k: slotted(v, values, missing) for k, v in value.items()}
    if isinstance(value, list):
        return [slotted(v, values, missing) for v in value]
    return value


# --- the table of slot types ------------------------------------------------------------------------------------------


class SlotSpec(BaseModel):
    """One slot of a template: its type, its label, its default, and what its type takes (a device's domain and class, a
    number's bounds, a text's length)."""

    model_config = ConfigDict(extra="forbid")

    type: str
    label: str = ""
    default: Any = None
    optional: bool = False
    domain: list[str] = Field(default_factory=list)
    device_class: str | None = None
    min: int | None = None
    max: int | None = None
    max_chars: int | None = Field(default=None, ge=1)

    @model_validator(mode="after")
    def _check(self) -> "SlotSpec":
        if self.type not in SLOT_TYPES:
            raise ValueError(f"a slot's type is one of {', '.join(SLOT_TYPES)}")
        row = SLOT_TYPES[self.type]
        given = {k for k in ("domain", "device_class", "min", "max", "max_chars") if getattr(self, k) not in (None, [])}
        wrong = sorted(given - set(row.args))
        if wrong:
            raise ValueError(f"a {self.type} slot does not take {', '.join(wrong)}")
        if self.type == "device" and not self.domain:
            raise ValueError("a device slot names its domain")
        return self


def _text(value: Any, most: int, what: str) -> str:
    if not isinstance(value, str) or not value.strip():
        raise ValueError(f"{what} is a text")
    text = value.strip()
    if len(text) > most:
        raise ValueError(f"{what} is at most {most} characters")
    if "\n" in text or "${" in text or "{{" in text:
        raise ValueError(f"{what} is written out on one line")
    return text


def _device(spec: SlotSpec, value: Any, known: list[dict[str, Any]] | None) -> str:
    found = ENTITY.match(value) if isinstance(value, str) else None
    if not found:
        raise ValueError("a device is one of your devices in Home Assistant")
    if found.group(1) not in spec.domain:
        raise ValueError(f"this device is a {' or '.join(spec.domain)}")
    if known is not None:
        row = next((r for r in known if r.get("entity_id") == value), None)
        if row is None:
            raise ValueError("this device is not in your Home Assistant")
        if spec.device_class and row.get("device_class") != spec.device_class:
            raise ValueError(f"this device does not measure {spec.device_class}")
    return value


def _place(spec: SlotSpec, value: Any, known: list[str] | None) -> str:
    text = _text(value, 80, "a place")
    if known is not None and text.casefold() not in {k.casefold() for k in known}:
        raise ValueError("this place is not one of your places")
    return text


def _app(spec: SlotSpec, value: Any, known: Any) -> str:
    if not isinstance(value, str) or not PACKAGE.match(value):
        raise ValueError("an app is named by its package, such as com.google.android.apps.maps")
    return value


def _filled_app(spec: SlotSpec, value: Any, known: Any) -> str:
    """An app a routine fills: one of the person's filled apps by its id, `home:day` (the home's Tu día, made when it is
    not there) or `new:<name>` (a new one). The routine book turns the last two into an id when it saves the routine."""
    if not isinstance(value, str) or not value.strip():
        raise ValueError("an app to fill is one of the person's, home:day, or new: and its name")
    value = value.strip()
    if value.startswith("new:"):
        if not 0 < len(value[4:].strip()) <= 60:
            raise ValueError("a new app to fill has a name of at most 60 characters")
        return value
    if value == "home:day":
        return value
    if known is not None and value not in known:
        raise ValueError(f"there is no app {value} that a routine fills")
    return value


def _time(spec: SlotSpec, value: Any, known: Any) -> str:
    if not isinstance(value, str) or not CLOCK.match(value):
        raise ValueError("a time is HH:MM")
    return value


def _minutes(spec: SlotSpec, value: Any, known: Any) -> int:
    low, high = spec.min if spec.min is not None else 0, spec.max if spec.max is not None else 1440
    if isinstance(value, bool) or not isinstance(value, int) or not low <= value <= high:
        raise ValueError(f"minutes are a whole number from {low} to {high}")
    return value


def _free_text(spec: SlotSpec, value: Any, known: Any) -> str:
    most = spec.max_chars or 500
    if not isinstance(value, str) or not value.strip():
        raise ValueError("a text is not empty")
    if len(value) > most:
        raise ValueError(f"the text is at most {most} characters")
    if "${" in value:
        raise ValueError("a text holds no slot")
    return value.strip()


@dataclass(frozen=True)
class SlotType:
    """One row of SLOT_TYPES. [args] are what a slot of the type takes besides its label and default; [picker] where the
    card picks a value; [needs] what that picker needs (the ids of NEEDS in wake/admit.py); [check] the one check a value
    goes through, given what the server knows of that type (or None, when it cannot be read now); [sample] a value of the
    shape, used only to read what a template needs."""

    type: str
    args: tuple[str, ...]
    picker: str
    needs: tuple[str, ...]
    check: Callable[[SlotSpec, Any, Any], Any]
    sample: Callable[[SlotSpec], Any]


SLOT_TYPES: dict[str, SlotType] = {
    row.type: row
    for row in (
        SlotType("device", ("domain", "device_class"), "home_assistant", ("home_assistant",), _device, lambda s: f"{s.domain[0]}.sample"),
        SlotType("place", (), "places", (), _place, lambda s: "Sample place"),
        SlotType("app", (), "apps", (), _app, lambda s: "com.example.app"),
        SlotType("filled_app", (), "filled_apps", (), _filled_app, lambda s: "home:day"),
        SlotType("contact", (), "contacts", (), lambda s, v, k: _text(v, 200, "a contact"), lambda s: "someone"),
        SlotType("calendar", (), "calendars", ("calendar",), lambda s, v, k: _text(v, 80, "a calendar"), lambda s: "Sample"),
        SlotType("wifi", (), "wifi", (), lambda s, v, k: _text(v, 32, "a Wi-Fi network"), lambda s: "Sample"),
        SlotType("bluetooth", (), "bluetooth", (), lambda s, v, k: _text(v, 80, "a Bluetooth device"), lambda s: "Sample"),
        SlotType("time", (), "clock", (), _time, lambda s: "07:00"),
        SlotType("minutes", ("min", "max"), "number", (), _minutes, lambda s: s.min if s.min is not None else 0),
        SlotType("text", ("max_chars",), "text", (), _free_text, lambda s: "Sample"),
    )
}

# Values a template takes from the server, never from the person: where their Home Assistant is.
CONTEXT: tuple[str, ...] = ("home_assistant_url",)


def check_value(spec: SlotSpec, value: Any, known: dict[str, Any] | None = None) -> Any:
    """[value] as a slot of [spec] keeps it, through its type's one check. [known] is what the server knows of each type now
    (`device`: Home Assistant's entities, `place`: the names of the person's places); a type it does not hold is checked
    by its shape only. Raises ValueError with what is wrong."""
    return SLOT_TYPES[spec.type].check(spec, value, (known or {}).get(spec.type))


# --- templates ---------------------------------------------------------------------------------------------------------


class RepeatSpec(BaseModel):
    """What a repeat the detector finds (wake/repeats.py) fills: its pattern, and which slot each value it found goes to."""

    model_config = ConfigDict(extra="forbid")

    pattern: str
    slots: dict[str, str]


class Template(BaseModel):
    model_config = ConfigDict(extra="forbid")

    id: str = Field(pattern=TEMPLATE_ID.pattern)
    version: int = Field(ge=1)
    name: str = Field(min_length=1, max_length=80)
    about: str = ""
    cases: list[int] = Field(default_factory=list)
    slots: dict[str, SlotSpec] = Field(default_factory=dict)
    context: list[str] = Field(default_factory=list)
    repeat: RepeatSpec | None = None
    routine: dict[str, Any]

    @model_validator(mode="after")
    def _check(self) -> "Template":
        wrong = [c for c in self.context if c not in CONTEXT]
        if wrong:
            raise ValueError(f"a template takes from the server only {', '.join(CONTEXT)}")
        used: set[str] = set()
        slotted(self.routine, {}, used)
        unknown = sorted(used - set(self.slots) - set(self.context))
        if unknown:
            raise ValueError(f"the routine names slots the template does not have: {', '.join(unknown)}")
        if self.repeat is not None and any(s not in self.slots for s in self.repeat.slots):
            raise ValueError("a repeat fills only the template's own slots")
        for name in ("paused", "proposed", "template", "origin"):
            if name in self.routine:
                raise ValueError(f"a template's routine does not say {name}")
        return self


class TemplateRef(BaseModel):
    """What a routine made from a template keeps of it: which one, its version, and the values it was filled with."""

    model_config = ConfigDict(extra="forbid")

    id: str = Field(pattern=TEMPLATE_ID.pattern)
    version: int = Field(ge=1)
    values: dict[str, Any] = Field(default_factory=dict)


@dataclass(frozen=True)
class Idea:
    """A file that is not a typed template, listed among the ideas by its `idea` (the Despertador's)."""

    id: str
    name: str
    about: str
    needs: tuple[str, ...]
    opens: str


class Templates:
    """The templates in `routines.templates.dir`, read again each time (they are a handful of small files)."""

    def __init__(self, settings: Any):
        self.settings = settings
        # What the server knows of each slot type now (Home Assistant's entities, the person's places), for check_value. The
        # server sets it; unset, a value is checked by its shape only.
        self.known: Callable[[], Any] | None = None
        # Where the person's Home Assistant is, for a template's `home_assistant_url`. The server sets it.
        self.context: Callable[[], dict[str, Any]] = lambda: {}

    def _files(self) -> list[Path]:
        folder = Path(self.settings.routines.templates.dir)
        return sorted(folder.glob("*.json")) if folder.exists() else []

    def every(self) -> list[Template]:
        out = []
        for file in self._files():
            raw = _read(file)
            if raw is None or "version" not in raw:
                continue
            raw.pop("$schema", None)
            try:
                out.append(Template.model_validate(raw))
            except ValidationError:
                continue
        return out

    def others(self) -> list[Idea]:
        out = []
        for file in self._files():
            raw = _read(file)
            idea = (raw or {}).get("idea") if raw and "version" not in raw else None
            if isinstance(idea, dict) and idea.get("id") and idea.get("opens"):
                out.append(Idea(str(idea["id"]), str(idea.get("name") or file.stem), str(idea.get("about") or ""), tuple(str(n) for n in idea.get("needs") or []), str(idea["opens"])))
        return out

    def get(self, template_id: str) -> Template:
        found = next((t for t in self.every() if t.id == template_id), None)
        if found is None:
            raise TemplateError(f"there is no template named {template_id}")
        return found

    def for_pattern(self, pattern: str) -> Template | None:
        """The template a repeat of [pattern] fills, or None: then the repeat is never proposed."""
        return next((t for t in self.every() if t.repeat is not None and t.repeat.pattern == pattern), None)


def _read(file: Path) -> dict[str, Any] | None:
    try:
        found = json.loads(file.read_text())
    except (OSError, json.JSONDecodeError):
        return None
    return found if isinstance(found, dict) else None


def words_for(template: Template, settings: Any, language: str | None) -> dict[str, Any]:
    """[template]'s name, about, and each slot's label and default in [language] (`routines.words`, keys
    `template.<id>.name`, `.about`, `.slot.<name>` and `.default.<name>`), the template's own English filling what they lack."""
    from medra.wake.triggers import words_of

    w = words_of(settings, language)
    key = f"template.{template.id}"
    return {
        "name": w.get(f"{key}.name", template.name),
        "about": w.get(f"{key}.about", template.about),
        "slots": {n: w.get(f"{key}.slot.{n}", s.label or w.get(f"slot.{s.type}", n)) for n, s in template.slots.items()},
        "defaults": {n: w.get(f"{key}.default.{n}", s.default) for n, s in template.slots.items()},
    }


def fill(template: Template, values: dict[str, Any], settings: Any, language: str | None = None, known: dict[str, Any] | None = None, context: dict[str, Any] | None = None) -> tuple[dict[str, Any], TemplateRef]:
    """[template] filled with [values]: what POST /agents/{agent}/routines takes (its name in [language]), and the
    reference the routine keeps. Each value goes through its slot's type (check_value); a slot left out takes its default
    in [language]. Raises TemplateError naming the slot, for a value that is wrong, a slot the template does not have, or
    one with no value; the routine itself is checked when it is saved, as any routine is (RoutineBook)."""
    said = words_for(template, settings, language)
    wrong = sorted(set(values) - set(template.slots))
    if wrong:
        raise TemplateError(f"the template {template.id} has no slot {', '.join(wrong)}")
    kept: dict[str, Any] = {}
    for name, spec in template.slots.items():
        value = values.get(name, said["defaults"][name])
        if value is None:
            if spec.optional:
                continue
            raise TemplateError(f"{name}: {said['slots'][name]} needs a value")
        try:
            kept[name] = check_value(spec, value, known)
        except ValueError as error:
            raise TemplateError(f"{name}: {error}") from error
    given = {k: v for k, v in (context or {}).items() if k in template.context}
    missing: set[str] = set()
    body = slotted(template.routine, {**given, **kept}, missing)
    if missing:
        raise TemplateError(f"the template needs {', '.join(sorted(missing))}, which Medra does not have yet")
    body = {"name": said["name"], **body} if "name" not in body else body
    return body, TemplateRef(id=template.id, version=template.version, values={k: v for k, v in kept.items() if k in values})


def sample(template: Template, settings: Any) -> Any:
    """[template] filled with a value of each slot's shape, as a routine: only to read what it needs (`ideas`) and, in the
    table test, that every template makes a valid routine."""
    from medra.wake.routines import Routine, RoutineChange

    values = {n: s.default if s.default is not None else SLOT_TYPES[s.type].sample(s) for n, s in template.slots.items()}
    body, _ = fill(template, values, settings, "en", None, {c: "http://homeassistant.local:8123" for c in template.context})
    change = RoutineChange.model_validate(body)
    now = datetime.now().astimezone()
    return Routine(id="template", agent="template", conversation="template", created=now, since=now, paused=True, **change.model_dump(exclude_none=True, exclude={"paused"}))


def needs_of_template(template: Template, settings: Any) -> list[str]:
    """Everything [template] needs before a routine made from it may run: what admit asks of its routine, then what its
    slots' pickers need. Unknown needs (a kind not built) are named by their kind."""
    from medra.wake.admit import admit

    routine = sample(template, settings)
    found = [p.need or p.code for p in admit(routine, lambda need: False)]
    found += [n for s in template.slots.values() for n in SLOT_TYPES[s.type].needs]
    return list(dict.fromkeys(found))


def ideas(templates: Templates, has: Callable[[str], bool], settings: Any, language: str | None = None) -> list[dict[str, Any]]:
    """Every template with whether its needs are met: the ones that work now first, then the ones one place to turn
    something on away, each with what turning it on unlocks (how many ideas, and which), then the rest. Within each, the
    order of the files."""
    from medra.wake.admit import NEEDS
    from medra.wake.triggers import words_of

    w = words_of(settings, language)
    rows: list[dict[str, Any]] = []
    for t in templates.every():
        said = words_for(t, settings, language)
        try:
            needs = needs_of_template(t, settings)
        except Exception as error:  # a template that makes no valid routine is listed as broken, not hidden
            rows.append({"id": t.id, "version": t.version, "name": said["name"], "about": said["about"], "state": "broken", "error": str(error)[:200]})
            continue
        slots = [
            {"name": n, "type": s.type, "label": said["slots"][n], "default": said["defaults"][n], "optional": s.optional, "picker": SLOT_TYPES[s.type].picker, **({"domain": s.domain} if s.domain else {}), **({"device_class": s.device_class} if s.device_class else {}), **{k: getattr(s, k) for k in ("min", "max", "max_chars") if getattr(s, k) is not None}}
            for n, s in t.slots.items()
        ]
        # What a text slot may use, by name, for the "+ dato" chip (wake/plan.py, `data_fields`).
        from medra.wake.plan import data_fields

        data = data_fields(sample(t, settings), settings, language)
        rows.append({"id": t.id, "version": t.version, "name": said["name"], "about": said["about"], "cases": t.cases, "slots": slots, "needs": needs, "missing": [n for n in needs if not has(n)], "data": data})
    for idea in templates.others():
        rows.append({"id": idea.id, "name": w.get(f"template.{idea.id}.name", idea.name), "about": w.get(f"template.{idea.id}.about", idea.about), "opens": idea.opens, "needs": list(idea.needs), "missing": [n for n in idea.needs if not has(n)]})

    def places(row: dict[str, Any]) -> set[str]:
        return {NEEDS.get(n, n) for n in row["missing"]}

    for row in rows:
        if row.get("state") == "broken":
            continue
        where = places(row)
        row["state"] = "works" if not row["missing"] else "one_away" if len(where) == 1 else "more"
        row["missing_said"] = [{"need": n, "text": w.get(f"need.{n}", n), "where": NEEDS.get(n), "fix": w.get(f"where.{NEEDS[n]}") if n in NEEDS else None} for n in row["missing"]]
    for row in rows:
        if row["state"] == "one_away":
            where = next(iter(places(row)))
            unlocks = [r["id"] for r in rows if r.get("state") in ("one_away",) and places(r) == {where}]
            row["unlocks"] = {"where": where, "fix": w.get(f"where.{where}"), "ideas": unlocks, "count": len(unlocks)}
    order = {"works": 0, "one_away": 1, "more": 2, "broken": 3}
    return sorted(rows, key=lambda r: order[r["state"]])


def newer(ref: TemplateRef | None, templates: Templates) -> int | None:
    """The version of [ref]'s template the card offers, when there is a newer one than the routine was made from; never
    applied by itself."""
    if ref is None:
        return None
    try:
        current = templates.get(ref.id)
    except TemplateError:
        return None
    return current.version if current.version > ref.version else None
