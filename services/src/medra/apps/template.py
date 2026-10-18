"""What an app is made from: a template that ships with the backend.

A template says what the person may name (its params), what the app reads and keeps, the line format its data
has in a note, and the screen and the widget as OpenUI Lang programs with placeholders. Nothing is made from
nothing: the model chooses a template and fills its params, and the program is the template's own.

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

TEMPLATES = Path(__file__).parents[3] / "apps"
PLACEHOLDER = re.compile(r"\{\{(param|data|text|app)\.(\w+)\}\}")
PIECE = re.compile(r"\{(\w+)\}")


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
    kind: Literal["text", "number", "choice", "date"]
    default: str | float = Field(description="A value. For a date, `+30` means thirty days from the day the app is made.")
    options: list[str] = Field(default_factory=list, description="For a choice: the values it may take.")
    min: float | None = None
    max: float | None = None
    allow_empty: bool = Field(default=False, description="For a text: whether the person may leave it empty on purpose. Left out, the default is used.")
    is_list: bool = Field(default=False, description="For a text: a list written with commas, semicolons or line breaks. It may be longer.")

    @model_validator(mode="after")
    def coherent(self) -> "Param":
        if self.kind == "choice" and str(self.default) not in self.options:
            raise ValueError(f"the default of {self.name} is not one of its options")
        if self.kind == "number" and not isinstance(self.default, int | float):
            raise ValueError(f"the default of {self.name} is not a number")
        return self


class Piece(Strict):
    """One piece of an entry's line."""

    name: str = Field(pattern=r"^[a-z]\w*$")
    kind: Literal["date", "number", "text", "check"]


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


class AppTemplate(Strict):
    id: str = Field(pattern=r"^[a-z][a-z0-9-]*$")
    name: str
    icon: str = Field(description="One of the contract's icons.")
    description: str = Field(description="What the app is, in one line.")
    view: Literal["tracker", "checklist", "counter", "countdown"] = Field(description="How the note's entries become the figures the screen shows (apps/views.py).")
    title: str = Field(description="The app's name, with {param} placeholders: it becomes the app's title and the note's name.")
    params: list[Param]
    reads: list[str] = Field(description="What the app reads, as short chips.")
    keeps: list[str] = Field(description="Where its data lives, as short chips.")
    unlocks: list[str] = Field(description="What the person gets, as short lines.")
    entry: Entry
    inputs: list[Input]
    texts: dict[str, dict[str, str]] = Field(description="The app's fixed words by language. English is required and is the fallback.")
    screen: str
    widget: str

    @field_validator("screen", "widget", mode="before")
    @classmethod
    def joined(cls, value: Any) -> Any:
        return "\n".join(value) if isinstance(value, list) else value

    @model_validator(mode="after")
    def coherent(self) -> "AppTemplate":
        if "en" not in self.texts or "note_intro" not in self.texts["en"]:
            raise ValueError("a template needs its English words, with note_intro: the line after the note's title that tells a person what the note is")
        names = {p.name for p in self.params}
        if len(names) != len(self.params):
            raise ValueError("two params have the same name")
        if not set(PIECE.findall(self.title)) <= names:
            raise ValueError("the title names a param that does not exist")
        for program in (self.screen, self.widget):
            for kind, key in PLACEHOLDER.findall(program):
                if kind == "param" and key not in names:
                    raise ValueError(f"the program uses param.{key}, which is not a param")
                if kind == "text" and key not in self.texts["en"]:
                    raise ValueError(f"the program uses text.{key}, which has no English words")
        for lang, words in self.texts.items():
            if set(words) - set(self.texts["en"]):
                raise ValueError(f"{lang} has words English does not")
        return self

    def words(self, lang: str) -> dict[str, str]:
        """The fixed words in [lang], with English under any that are missing."""
        return {**self.texts["en"], **self.texts.get(lang, {})}

    def listing(self) -> dict[str, object]:
        """What a client shows of a template: everything but its programs and words."""
        return {
            "id": self.id,
            "name": self.name,
            "icon": self.icon,
            "description": self.description,
            "params": [p.model_dump(exclude_none=True) for p in self.params],
            "reads": self.reads,
            "keeps": self.keeps,
            "unlocks": self.unlocks,
            "languages": sorted(self.texts),
        }


def load_templates(folder: Path = TEMPLATES) -> dict[str, AppTemplate]:
    found = [AppTemplate.model_validate_json(f.read_text()) for f in sorted(folder.glob("*.json"))] if folder.exists() else []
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


def resolve_params(template: AppTemplate, given: dict[str, Any] | None, today: date, limit: int, list_limit: int = 600) -> dict[str, str | float]:
    """The params of an app: what the person named, checked, and the template's default for what they did not.

    A name the template does not have is ignored. A value that cannot be what the param is raises AppError."""
    given = given or {}
    out: dict[str, str | float] = {}
    for param in template.params:
        value = given.get(param.name)
        blank = value is None or (isinstance(value, str) and not value.strip())
        if param.kind == "number":
            number = float(param.default) if blank else number_of(value)
            if number is None:
                raise AppError(f"{param.label} must be a number")
            if (param.min is not None and number < param.min) or (param.max is not None and number > param.max):
                raise AppError(f"{param.label} must be between {param.min} and {param.max}")
            out[param.name] = int(number) if number.is_integer() else number
        elif param.kind == "choice":
            chosen = str(param.default) if blank else str(value).strip().lower()
            matches = {o.lower(): o for o in param.options}
            if chosen.lower() not in matches:
                raise AppError(f"{param.label} must be one of: {', '.join(param.options)}")
            out[param.name] = matches[chosen.lower()]
        elif param.kind == "date":
            if blank:
                text = str(param.default)
                days = number_of(text) if text.startswith("+") else None
                out[param.name] = (today + timedelta(days=int(days))).isoformat() if days is not None else text
            else:
                parsed = date_of(value)
                if parsed is None:
                    raise AppError(f"{param.label} must be a date such as 2026-12-24")
                out[param.name] = parsed.isoformat()
        else:
            if value is None:
                text = clean_text(param.default, limit)
            else:
                raw = re.sub(r"[\r\n;]+", ", ", str(value)) if param.is_list else value
                text = clean_text(raw, list_limit if param.is_list else limit)
                if not text and not param.allow_empty:
                    text = clean_text(param.default, limit)
            out[param.name] = text
    return out


def title_of(template: AppTemplate, params: dict[str, str | float]) -> str:
    title = PIECE.sub(lambda m: str(params[m.group(1)]), template.title).strip() or template.name
    return title[:1].upper() + title[1:]


def literal(value: Any) -> str:
    """A value as an OpenUI literal. JSON is one: quoted strings, numbers, lists, objects and null."""
    return json.dumps(value, ensure_ascii=False, allow_nan=False)


def fill(program: str, *, params: dict[str, Any], data: dict[str, Any], words: dict[str, str], app: dict[str, str]) -> str:
    """The program with every placeholder written as a literal. A placeholder with nothing behind it is a mistake in the template."""
    sources = {"param": params, "data": data, "text": words, "app": app}

    def put(match: re.Match[str]) -> str:
        kind, key = match.groups()
        if key not in sources[kind]:
            raise AppError(f"the template uses {kind}.{key}, which has no value", 500)
        return literal(sources[kind][key])

    return PLACEHOLDER.sub(put, program)
