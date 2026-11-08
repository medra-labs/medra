"""What an app is made from: a template that ships with the backend.

A template says what the person may name (its params), what the app reads and keeps, the line format its data
has in a note, and the screen and the widget as OpenUI Lang programs with placeholders. Nothing is made from
nothing: the model chooses a template and fills its params, and the program is the template's own.

A template is `note` (its data is lines in a note the person can read) or `live` (its data comes from a source that is
read again on a schedule: the weather, or a screen the agent makes from an instruction). A live template has no
entries, and its programs are filled from what the source last gave.

Placeholders are `{{param.x}}` (what the person named), `{{data.x}}` (what the note says, worked out by the
template's view), `{{text.x}}` (the app's fixed words, by language) and `{{app.id}}` / `{{app.name}}`. Every
one is written as an OpenUI literal (a quoted string, a number, a list), so a name with quotes in it cannot break
the program.
"""

import json
import re
from datetime import date, timedelta
from pathlib import Path
from typing import Any, Literal

from pydantic import BaseModel, ConfigDict, Field, field_validator, model_validator

from medra.apps.words import natural_name, singular_of
from medra.settings import PANEL_VIEWS

TEMPLATES = Path(__file__).parents[3] / "apps"
PLACEHOLDER = re.compile(r"\{\{(param|data|text|app|part)\.(\w+)\}\}")
PIECE = re.compile(r"\{(\w+)\}")
LIVE_VIEWS = ("weather", "live", "filled", "widget", *PANEL_VIEWS)  # the views whose data comes from a source, not from a note
# The live views nothing refreshes by itself: a filled app is written by the routines that fill it (apps/fills.py), and a
# widget's data is read from its source each time it is drawn (apps/pieces.py).
WRITTEN_VIEWS = ("filled", "widget")


class AppError(Exception):
    """Something the person asked of an app that cannot be done. The message is safe to show; `status` is the HTTP code it maps to."""

    def __init__(self, message: str, status: int = 400):
        super().__init__(message)
        self.status = status


class Strict(BaseModel):
    model_config = ConfigDict(extra="forbid")


class Param(Strict):
    """One thing the person names when the app is made."""

    name: str = Field(pattern=r"^[a-z]\w*$")
    label: str
    kind: Literal["text", "number", "choice", "date", "time"]
    default: str | float = Field(description="A value. For a date, `+30` means thirty days from the day the app is made. For a time, `HH:MM`.")
    options: list[str] = Field(default_factory=list, description="For a choice: the values it may take.")
    min: float | None = None
    max: float | None = None
    required: bool = Field(default=False, description="Whether a call from the model must name it (a live screen's instruction). A client that leaves it out still gets the default.")
    allow_empty: bool = Field(default=False, description="For a text: whether the person may leave it empty on purpose. Left out, the default is used.")
    is_list: bool = Field(default=False, description="For a text: a list written with commas, semicolons or line breaks. It may be longer.")
    is_lines: bool = Field(default=False, description="For a text: lines that may have commas of their own (phrases), kept apart with \" | \". Written with line breaks, semicolons or bars.")
    max_chars: int | None = Field(default=None, ge=1, description="For a text: how long it may be, when it needs more than a name or a list.")
    singular_of: str | None = Field(default=None, description='For a text: left out, it is the singular of this other param (`unit_one` of `unit`: "vaso" of "vasos").')
    hint: str = Field(default="", description="For the model: what to put here, and when to leave it out.")
    option_labels: dict[str, str] = Field(default_factory=dict, description="For a choice: what each option means, in English, for the model and the question card.")
    hide_when: str | float | None = Field(default=None, description="The question card leaves the param out when it has this value (a goal of 0 is no goal).")
    on_card: bool = Field(default=True, description="Whether the question card shows it at all (a singular unit adds nothing to the plural).")

    @model_validator(mode="after")
    def coherent(self) -> "Param":
        if self.kind == "choice" and str(self.default) not in self.options:
            raise ValueError(f"the default of {self.name} is not one of its options")
        if self.kind == "number" and not isinstance(self.default, int | float):
            raise ValueError(f"the default of {self.name} is not a number")
        if set(self.option_labels) - set(self.options):
            raise ValueError(f"{self.name} labels an option it does not have")
        return self


class Piece(Strict):
    """One piece of an entry's line."""

    name: str = Field(pattern=r"^[a-z]\w*$")
    kind: Literal["date", "number", "text", "check", "time"]
    optional: bool = Field(default=False, description="For a text: the line may leave it empty (a mood with no note).")


class Entry(Strict):
    """The line an entry takes in the note, e.g. `- {date}: {value}`. The same pattern writes a line and reads it back."""

    line: str
    fields: list[Piece]

    @model_validator(mode="after")
    def tokens_are_fields(self) -> "Entry":
        if set(PIECE.findall(self.line)) != {f.name for f in self.fields}:
            raise ValueError("the line and the fields must name the same pieces")
        return self


class Input(Strict):
    """What the client asks the person for when they log something. The screen has the same fields; this is for a client that draws its own."""

    name: str
    label: str
    kind: Literal["text", "number", "date"]
    default: str | float | None = None


class Locale(Strict):
    """A template in another language: what the person reads of it outside the screen (its name, the offer's chips, the
    question card, the form) and the defaults that should be in that language. Anything left out is the English one."""

    name: str | None = None
    ask: str | None = Field(default=None, description="The example request, in this language.")
    reads: list[str] | None = None
    keeps: list[str] | None = None
    unlocks: list[str] | None = None
    params: dict[str, str] = Field(default_factory=dict, description="A short label per param, for the question card.")
    options: dict[str, dict[str, str]] = Field(default_factory=dict, description="Per choice param, what each option means.")
    title: str | None = Field(default=None, description="The app's name in this language, with {param} placeholders (\"Tiempo en {place}\").")
    defaults: dict[str, str] = Field(default_factory=dict, description="Per text param, the default in this language.")
    inputs: dict[str, str] = Field(default_factory=dict, description="Per input, its label.")


def joined(value: Any) -> Any:
    return "\n".join(value) if isinstance(value, list) else value


class Programs(Strict):
    """Another screen and widget for the same app, used when the view says so (a tracker with no goal has no ring)."""

    screen: str
    widget: str

    @field_validator("screen", "widget", mode="before")
    @classmethod
    def lines(cls, value: Any) -> Any:
        return joined(value)


class Condition(Strict):
    """A kind of weather the screen names: the WMO codes it covers, what its icon means and its Hero scene. Its words are
    `cond_<key>` in the texts. The icon is never named here: it is the icon of its meaning (app_icon_meanings), so the
    sky shown and the words beside it come from one map."""

    key: str = Field(pattern=r"^[a-z_]+$")
    codes: list[int]
    meaning: str = Field(description="The meaning its icon says (a key of app_icon_meanings.icons): partly_cloudy, rain.")
    night_meaning: str | None = Field(default=None, description="The meaning at night, when it differs (a clear sky is clear_night).")
    dry_meaning: str | None = Field(default=None, description="The meaning a day's row shows instead when rain is not likely that day (a showers code with a 0 % chance is a cloudy day).")
    scene: Literal["rain", "night", ""] = Field(default="", description="The Hero's scene. Left empty, a night gets the night scene.")


class Reminder(Strict):
    """Which params of an app say when to remind the person: a switch, and either every few hours between two times or one time a day."""

    switch: str = Field(description="A choice param, on or off.")
    every: str | None = Field(default=None, description="A number param: every this many hours, from `start` to `end`.")
    start: str | None = Field(default=None, description="A time param: the first reminder of the day.")
    end: str | None = Field(default=None, description="A time param: no reminder after it.")
    at: str | None = Field(default=None, description="A time param: one reminder a day at this time.")
    days: str | None = Field(default=None, description="A text param with the days it is due (1 is Monday); left out, every day.")

    @model_validator(mode="after")
    def one_way(self) -> "Reminder":
        if (self.at is None) == (self.every is None or self.start is None or self.end is None):
            raise ValueError("a reminder is at one time, or every few hours between a start and an end")
        return self

    def params(self) -> list[str]:
        return [p for p in (self.switch, self.every, self.start, self.end, self.at, self.days) if p]


class AppTemplate(Strict):
    id: str = Field(pattern=r"^[a-z][a-z0-9-]*$")
    name: str
    named: bool = Field(default=True, description="Whether the template's name says what kind of app it is to the person, so the phone shows it under the app's name (\"Agua · Seguimiento\"). Off for a blank base such as the canvas, whose name only means something to the builder.")
    icon: str = Field(description="One of the contract's icons.")
    description: str = Field(description="What the app is, in one line.")
    ask: str | None = Field(default=None, description="An example of what a person might ask for to get it, in English, as a whole request with real details (the library's Copy button gives it).")
    fits: list[str] = Field(default_factory=list, description="The kinds of app (app_kinds) this template is a base for; \"*\" fits any. The builder may not start an app of another kind from it (maker/design.py, template_fits).")
    kind: Literal["note", "live"] = Field(default="note", description="note: the data is lines in a note. live: the data comes from a source read again on a schedule, and there are no entries.")
    view: Literal["tracker", "checklist", "counter", "countdown", "weather", "live", "filled", "widget", "hydration", "meditation", "mood", "workout", "canvas", "alarm_clock", "sleep", "workouts", "code", "home", "correlations"] = Field(description="How the data becomes the figures the screen shows (apps/views.py, apps/live.py, apps/panel.py; alarm_clock reads the Despertador's plan, apps/alarm.py).")
    title: str = Field(description="The app's name, with {param} placeholders: it becomes the app's title and the note's name.")
    params: list[Param]
    reads: list[str] = Field(description="What the app reads, as short chips.")
    keeps: list[str] = Field(description="Where its data lives, as short chips.")
    unlocks: list[str] = Field(description="What the person gets, as short lines.")
    entry: Entry | None = Field(default=None, description="A note template's line format. A live template has none.")
    inputs: list[Input] = Field(default_factory=list)
    conditions: list[Condition] = Field(default_factory=list, description="For the weather: how a WMO code becomes words, an icon and a scene. The first one is the fallback.")
    texts: dict[str, dict[str, str]] = Field(description="The app's fixed words by language. English is required and is the fallback.")
    locales: dict[str, Locale] = Field(default_factory=dict, description="The template's own words in other languages, outside the screen.")
    screen: str
    widget: str
    variants: dict[str, Programs] = Field(default_factory=dict, description="Other programs by name. The view's summary picks one with `variant`.")
    parts: dict[str, str] = Field(default_factory=dict, description="Free-form parts by name: an HTML file in apps/parts/ that a program puts in a Sandbox as {{part.name}}.")
    part_html: dict[str, str] = Field(default_factory=dict, exclude=True, description="The parts' HTML, read when the template is loaded.")
    tools: list[str] = Field(default_factory=list, description="The tools its free-form parts use beyond its own data, from the one registry, or network:<host> (network:<host>:<port> for one of the person's own hosts on another port). The person grants each.")
    numbers: dict[str, float] = Field(default_factory=dict, description="The view's tunable figures, by name (millilitres a kilo of weight asks for, the weight a new exercise starts at).")
    reminder: Reminder | None = Field(default=None, description="When the app may remind the person, from its params. The phone schedules it.")
    in_library: bool = Field(default=True, description="Whether the library shows it (the web page and the agent's search). Off for what only makes sense on one person's own system: their wake plan, their home, their nights.")
    listed: bool = Field(default=True, description="Whether an app is made from it by choosing it: the list of templates, the agents' catalogue and the maker's. Off for the widget with no app of its own, which is made as a widget (apps/widgets.py).")
    widget_background: bool = Field(default=True, description="Whether a new app's widget has a background on the home. A part that draws a style of its own for each (the weather: no background, or its sky) reads it as {widget_style}.")
    sections: dict[str, list[str]] = Field(default_factory=dict, description="For a filled app: the kinds of section its screen draws, each with the fields its body takes (a figure: value, unit, note). A routine's fill may use only these.")

    @field_validator("screen", "widget", mode="before")
    @classmethod
    def lines(cls, value: Any) -> Any:
        return joined(value)

    @model_validator(mode="after")
    def coherent(self) -> "AppTemplate":
        if "en" not in self.texts:
            raise ValueError("a template needs its English words")
        if self.kind == "note" and (self.entry is None or "note_intro" not in self.texts["en"]):
            raise ValueError("a note template needs an entry line and note_intro: the line after the note's title that tells a person what the note is")
        if self.kind == "note" and self.view in LIVE_VIEWS:
            raise ValueError("a note template's view reads a note, not a source")
        if self.view == "weather" and not self.conditions:
            raise ValueError("the weather needs its conditions")
        if self.kind == "live" and (self.entry is not None or self.inputs or self.view not in LIVE_VIEWS):
            raise ValueError("a live template has no entries and no inputs, and its view is weather, live, filled, widget or a panel view")
        if self.view == "filled" and not self.sections:
            raise ValueError("a filled app's template says the kinds of section its screen draws")
        if self.sections and self.view != "filled":
            raise ValueError("only a filled app's template has kinds of section")
        if self.view in PANEL_VIEWS and "waiting" not in self.variants:
            raise ValueError("a panel view needs its waiting programs, for a source that cannot answer yet")
        for condition in self.conditions:
            if f"cond_{condition.key}" not in self.texts["en"]:
                raise ValueError(f"the condition {condition.key} has no English words (cond_{condition.key})")
        names = {p.name for p in self.params}
        if len(names) != len(self.params):
            raise ValueError("two params have the same name")
        if not set(PIECE.findall(self.title)) <= names:
            raise ValueError("the title names a param that does not exist")
        for program in self.programs():
            for kind, key in PLACEHOLDER.findall(program):
                if kind == "param" and key not in names:
                    raise ValueError(f"the program uses param.{key}, which is not a param")
                if kind == "text" and key not in self.texts["en"]:
                    raise ValueError(f"the program uses text.{key}, which has no English words")
                if kind == "part" and key not in self.parts:
                    raise ValueError(f"the program uses part.{key}, which is not one of its parts")
        for lang, words in self.texts.items():
            if set(words) - set(self.texts["en"]):
                raise ValueError(f"{lang} has words English does not")
        choices = {p.name: set(p.options) for p in self.params if p.kind == "choice"}
        for lang, locale in self.locales.items():
            if locale.title and not set(PIECE.findall(locale.title)) <= names:
                raise ValueError(f"the {lang} title names a param that does not exist")
            if set(locale.params) - names or set(locale.defaults) - names or set(locale.inputs) - {i.name for i in self.inputs}:
                raise ValueError(f"the {lang} words name a param or an input that does not exist")
            for name, labels in locale.options.items():
                if name not in choices or set(labels) - choices[name]:
                    raise ValueError(f"the {lang} words label an option that does not exist")
        for param in self.params:
            if param.singular_of is not None and param.singular_of not in names:
                raise ValueError(f"{param.name} is the singular of a param that does not exist")
        if self.reminder is not None:
            kinds = {p.name: p.kind for p in self.params}
            r = self.reminder
            wanted = {r.switch: "choice", r.every: "number", r.start: "time", r.end: "time", r.at: "time", r.days: "text"}
            for name, kind in wanted.items():
                if name is not None and kinds.get(name) != kind:
                    raise ValueError(f"the reminder names {name}, which is not a {kind} param")
            if set(self.param(r.switch).options) != {"on", "off"}:
                raise ValueError("the reminder's switch takes on and off")
            if "remind_title" not in self.texts["en"] or "remind_text" not in self.texts["en"]:
                raise ValueError("a reminder needs remind_title and remind_text")
        return self

    def programs(self) -> list[str]:
        return [self.screen, self.widget] + [p for v in self.variants.values() for p in (v.screen, v.widget)]

    def program(self, variant: str | None) -> Programs:
        return self.variants.get(variant or "") or Programs(screen=self.screen, widget=self.widget)

    def words(self, lang: str) -> dict[str, str]:
        """The fixed words in [lang], with English under any that are missing."""
        return {**self.texts["en"], **self.texts.get(lang, {})}

    def locale(self, lang: str) -> Locale:
        return self.locales.get(lang) or Locale()

    def name_in(self, lang: str) -> str:
        return self.locale(lang).name or self.name

    def offer_words(self, lang: str) -> dict[str, list[str]]:
        """The chips and lines of an offer in [lang]."""
        locale = self.locale(lang)
        return {"reads": locale.reads or self.reads, "keeps": locale.keeps or self.keeps, "unlocks": locale.unlocks or self.unlocks}

    def param(self, name: str) -> Param:
        return next(p for p in self.params if p.name == name)

    def param_label(self, name: str, lang: str) -> str:
        return self.locale(lang).params.get(name) or self.param(name).label

    def option_label(self, name: str, option: str, lang: str) -> str:
        return self.locale(lang).options.get(name, {}).get(option) or self.param(name).option_labels.get(option) or option

    def input_label(self, name: str, lang: str) -> str:
        return self.locale(lang).inputs.get(name) or next(i.label for i in self.inputs if i.name == name)

    def for_model(self) -> str:
        """The template as the model is told of it: what it is and every param it takes, with what goes in each."""
        parts = []
        for p in self.params:
            kind = p.kind if p.kind != "choice" else "one of " + ", ".join(f"{o} = {p.option_labels[o]}" if o in p.option_labels else o for o in p.options)
            parts.append(f"{p.name} ({kind}{', required' if p.required else ''}{'; ' + p.hint if p.hint else ''})")
        return f"{self.id}: {self.description.rstrip('.')}. Params: {'; '.join(parts)}."

    def listing(self, lang: str = "en") -> dict[str, object]:
        """What a client shows of a template: everything but its programs and words, in [lang] where it has them."""
        return {
            "id": self.id,
            "name": self.name_in(lang),
            "icon": self.icon,
            "description": self.description,
            "params": [{**p.model_dump(exclude_none=True, exclude={"hint", "option_labels", "hide_when", "on_card"}), "label": self.param_label(p.name, lang)} for p in self.params],
            **self.offer_words(lang),
            "languages": sorted(self.texts),
        }


def load_templates(folder: Path = TEMPLATES) -> dict[str, AppTemplate]:
    found = [AppTemplate.model_validate_json(f.read_text()) for f in sorted(folder.glob("*.json"))] if folder.exists() else []
    for t in found:
        t.part_html = {name: (folder / "parts" / file).read_text(encoding="utf-8") for name, file in t.parts.items()}
    return {t.id: t for t in found}


def clean_text(value: Any, limit: int) -> str:
    """One line, no control characters, cut to [limit]."""
    text = re.sub(r"[\x00-\x1f\x7f]+", " ", str(value)).strip()
    return text[:limit].rstrip()


def number_of(value: Any) -> float | None:
    """A number from a number or from text such as `2,5` or `70 kg`. None when there is none."""
    if isinstance(value, bool):
        return None
    if isinstance(value, int | float):
        return float(value) if abs(value) < float("inf") else None
    found = re.search(r"[-+]?\d+(?:[.,]\d+)?", str(value))
    return float(found.group().replace(",", ".")) if found else None


def date_of(value: Any) -> date | None:
    try:
        return date.fromisoformat(str(value).strip()[:10])
    except ValueError:
        return None


def time_of(value: Any) -> str | None:
    """A time of day as `HH:MM` from what a person or a model writes: 9, 9:30, 21h, 9.30, 21:00h. None when it is not one."""
    found = re.fullmatch(r"\s*(\d{1,2})(?:\s*[:.h]\s*(\d{2}))?\s*h?\s*", str(value).lower())
    if not found:
        return None
    hours, minutes = int(found.group(1)), int(found.group(2) or 0)
    return f"{hours:02d}:{minutes:02d}" if hours < 24 and minutes < 60 else None


def bound(value: float | None) -> str:
    return "" if value is None else (str(int(value)) if float(value).is_integer() else str(value))


def resolve_params(
    template: AppTemplate,
    given: dict[str, Any] | None,
    today: date,
    limit: int,
    list_limit: int = 600,
    lang: str = "en",
    leading_words: list[str] | None = None,
    strict: bool = False,
) -> dict[str, str | float]:
    """The params of an app: what the person named, checked, and the template's default for what they did not.

    A name the template does not have is ignored, or refused when [strict] (the model's calls are strict, so the
    error teaches it the params). A value that cannot be what the param is raises AppError, in words the model can
    correct its call from. The first param is the app's subject and is written as a name: capitalised, without the
    [leading_words] ("la lista de la compra" is "Lista de la compra"). Text defaults come in [lang] when the
    template has them."""
    given = given or {}
    known = [p.name for p in template.params]
    unknown = [k for k in given if k not in known]
    if strict and unknown:
        raise AppError(f"the {template.id} template has no param called {', '.join(unknown)}; its params are {', '.join(known)}. Leave it out or use one of these")
    defaults = template.locale(lang).defaults
    out: dict[str, str | float] = {}
    later = []
    for param in template.params:
        value = given.get(param.name)
        blank = value is None or (isinstance(value, str) and not value.strip())
        if strict and blank and param.required:
            raise AppError(f"the {template.id} template needs {param.name} ({param.label}): {param.hint or 'name it'}")
        if param.kind == "number":
            number = float(param.default) if blank else number_of(value)
            if number is None:
                raise AppError(f"{param.name} ({param.label}) must be a number")
            if (param.min is not None and number < param.min) or (param.max is not None and number > param.max):
                limits = f"at least {bound(param.min)}" if param.max is None else f"between {bound(param.min)} and {bound(param.max)}"
                raise AppError(f"{param.name} ({param.label}) must be {limits}")
            out[param.name] = int(number) if number.is_integer() else number
        elif param.kind == "choice":
            chosen = str(param.default) if blank else str(value).strip().lower()
            matches = {o.lower(): o for o in param.options}
            if chosen.lower() not in matches:
                meanings = ", ".join(f"{o} ({param.option_labels[o]})" if o in param.option_labels else o for o in param.options)
                raise AppError(f"{param.name} cannot be {clean_text(value, 40)!r}: it is one of {meanings}. Use one of these or leave it out")
            out[param.name] = matches[chosen.lower()]
        elif param.kind == "date":
            if blank:
                text = str(param.default)
                days = number_of(text) if text.startswith("+") else None
                out[param.name] = (today + timedelta(days=int(days))).isoformat() if days is not None else text
            else:
                parsed = date_of(value)
                if parsed is None:
                    raise AppError(f"{param.name} ({param.label}) must be a date such as 2026-12-24")
                out[param.name] = parsed.isoformat()
        elif param.kind == "time":
            raw = str(param.default) if blank else str(value)
            parsed = time_of(raw)
            if parsed is None:
                raise AppError(f"{param.name} ({param.label}) must be a time such as 09:00")
            out[param.name] = parsed
        elif param.singular_of and blank:
            later.append(param)
        else:
            default = defaults.get(param.name, param.default)
            if value is None:
                text = clean_text(default, limit)
            elif param.is_lines:
                lines = [clean_text(line, param.max_chars or list_limit) for line in re.split(r"[\r\n;|]+", str(value))]
                text = clean_text(" | ".join(line for line in lines if line), param.max_chars or list_limit)
            else:
                raw = re.sub(r"[\r\n;]+", ", ", str(value)) if param.is_list else value
                text = clean_text(raw, param.max_chars or (list_limit if param.is_list else limit))
                if not text and not param.allow_empty:
                    text = clean_text(default, limit)
            if param is template.params[0] and text:
                text = natural_name(text, leading_words or [])
            out[param.name] = text
    for param in later:
        out[param.name] = singular_of(str(out.get(param.singular_of or "", "")), lang)
    return {name: out[name] for name in known}


def title_of(template: AppTemplate, params: dict[str, str | float], lang: str = "en") -> str:
    pattern = template.locale(lang).title or template.title
    title = PIECE.sub(lambda m: str(params[m.group(1)]), pattern).strip() or template.name
    return title[:1].upper() + title[1:]


def literal(value: Any) -> str:
    """A value as an OpenUI literal. JSON is one: quoted strings, numbers, lists, objects and null."""
    return json.dumps(value, ensure_ascii=False, allow_nan=False)


def fill(program: str, *, params: dict[str, Any], data: dict[str, Any], words: dict[str, str], app: dict[str, str], parts: dict[str, str] | None = None) -> str:
    """The program with every placeholder written as a literal. A placeholder with nothing behind it is a mistake in the template."""
    sources = {"param": params, "data": data, "text": words, "app": app, "part": parts or {}}

    def put(match: re.Match[str]) -> str:
        kind, key = match.groups()
        if key not in sources[kind]:
            raise AppError(f"the template uses {kind}.{key}, which has no value", 500)
        return literal(sources[kind][key])

    return PLACEHOLDER.sub(put, program)
