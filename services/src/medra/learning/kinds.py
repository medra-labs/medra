"""The kinds of signal the phone can send, as one table, and the one rule every signal goes through.

Each kind has the shape of one item (what the phone sends), the field that says when it happened (its day is the local
date of that time, in the offset the phone sent), the key that makes a resent item the same item, the fields kept only
when a setting allows them, and the phone permission it needs. `admit` decides, for every kind, whether a batch is taken:
the server takes signals, the kind is known, and it is on (the person's switch, over the setting's default). `clean`
validates one item and drops what may not be kept. tests/test_learning.py runs the whole table.
"""

from collections.abc import Callable
from dataclasses import dataclass
from datetime import datetime
from typing import Any, Literal

from pydantic import AwareDatetime, BaseModel, ConfigDict, Field, ValidationError, model_validator

from medra.settings import Settings, SignalKind


class Item(BaseModel):
    model_config = ConfigDict(extra="forbid")

    source: str | None = Field(default=None, max_length=40, description="Where the item came from when not the phone, such as an import (learning/importer.py), so it can be deleted by it.")


class Interval(Item):
    @model_validator(mode="after")
    def _ordered(self) -> "Interval":
        if self.end < self.start:  # type: ignore[attr-defined]
            raise ValueError("end comes before start")
        return self


class ScreenItem(Item):
    at: AwareDatetime
    state: Literal["on", "off"]


class AppUseItem(Interval):
    app: str = Field(min_length=1, max_length=200, description="The package name, such as com.whatsapp.")
    label: str | None = Field(default=None, max_length=80, description="The app's name as the phone shows it.")
    start: AwareDatetime
    end: AwareDatetime
    seconds: int = Field(ge=0, description="Time in the foreground within the interval.")
    opens: int | None = Field(default=None, ge=0, description="How many times it came to the foreground, when known.")

    @model_validator(mode="after")
    def _fits(self) -> "AppUseItem":
        if self.seconds > (self.end - self.start).total_seconds() + 60:
            raise ValueError("seconds is longer than the interval")
        return self


class NotificationItem(Item):
    at: AwareDatetime
    app: str = Field(min_length=1, max_length=200)
    label: str | None = Field(default=None, max_length=80)
    category: str | None = Field(default=None, max_length=40, description="Android's Notification.category: msg, email, event, reminder...")
    title: str | None = Field(default=None, max_length=200, description="Kept only with learning.notifications.text on.")
    text: str | None = Field(default=None, max_length=1000, description="Kept only with learning.notifications.text on.")


class CalendarItem(Interval):
    id: str = Field(min_length=1, max_length=200, description="The event's id on the phone: an event sent again replaces the one kept.")
    start: AwareDatetime
    end: AwareDatetime
    all_day: bool = False
    title: str | None = Field(default=None, max_length=200)
    calendar: str | None = Field(default=None, max_length=80)


class LocationItem(Interval):
    place: str = Field(min_length=1, max_length=80, description="The place's cluster id on the phone, stable from visit to visit.")
    label: str | None = Field(default=None, max_length=80, description="Its name, when the person gave one (gym, home).")
    start: AwareDatetime
    end: AwareDatetime
    lat: float | None = Field(default=None, ge=-90, le=90, description="Kept only with learning.location.raw on.")
    lon: float | None = Field(default=None, ge=-180, le=180, description="Kept only with learning.location.raw on.")
    accuracy_m: float | None = Field(default=None, ge=0, description="Kept only with learning.location.raw on.")


class PointItem(Item):
    at: AwareDatetime
    lat: float = Field(ge=-90, le=90)
    lon: float = Field(ge=-180, le=180)
    accuracy_m: float | None = Field(default=None, ge=0, description="How far the true position may be, in metres, as the phone's fix says.")


class ReadingItem(Item):
    """How the person read something in Medra (the learned form, medra/form.py). One of three events:
    `answer` (how far down an answer was read, `depth`, and for how long), `screen` (a screen opened and used, or skipped
    to read the text: `opened`) and `asked` (the person asked for shorter, longer, more visual or plain text: `asked`)."""

    at: AwareDatetime
    event: Literal["answer", "screen", "asked"]
    ref: str | None = Field(default=None, max_length=200, description="The answer's or screen's id on the phone (conversation and turn), so an item sent again is the same item.")
    depth: float | None = Field(default=None, ge=0, le=1, description="answer: how far down it was read, 0 to 1.")
    seconds: float | None = Field(default=None, ge=0, le=86_400, description="How long it was in view.")
    opened: bool | None = Field(default=None, description="screen: true when opened and used, false when skipped to the text.")
    asked: Literal["shorter", "longer", "visual", "text"] | None = Field(default=None, description="asked: what the person asked for.")
    device: Literal["phone", "computer"] | None = Field(default=None, description="Where it was read. Unset, form.default_device.")

    @model_validator(mode="after")
    def _complete(self) -> "ReadingItem":
        needed = {"answer": self.depth, "screen": self.opened, "asked": self.asked}[self.event]
        if needed is None:
            raise ValueError({"answer": "an answer needs depth", "screen": "a screen needs opened", "asked": "asked needs what was asked"}[self.event])
        return self


@dataclass(frozen=True)
class Kind:
    name: str
    shape: type[Item]
    when: str  # the field whose local date is the item's day
    key: Callable[[dict[str, Any]], str]
    guarded: tuple[str, ...]  # fields kept only when [allows] says so
    allows: Callable[[SignalKind], bool]
    permission: str  # what the phone must be granted to collect it


KINDS: dict[str, Kind] = {
    "screen": Kind("screen", ScreenItem, "at", lambda i: f"{i['at']}|{i['state']}", (), lambda s: True, "usage_access"),
    "app_use": Kind("app_use", AppUseItem, "start", lambda i: f"{i['app']}|{i['start']}", (), lambda s: True, "usage_access"),
    "notifications": Kind("notifications", NotificationItem, "at", lambda i: f"{i['app']}|{i['at']}", ("title", "text"), lambda s: bool(getattr(s, "text", False)), "notification_access"),
    "calendar": Kind("calendar", CalendarItem, "start", lambda i: str(i["id"]), (), lambda s: True, "read_calendar"),
    "location": Kind("location", LocationItem, "start", lambda i: f"{i['place']}|{i['start']}", ("lat", "lon", "accuracy_m"), lambda s: bool(getattr(s, "raw", False)), "background_location"),
    "points": Kind("points", PointItem, "at", lambda i: str(i["at"]), (), lambda s: True, "background_location"),
    # Collected inside Medra's own screens: no phone permission, only its switch.
    "reading": Kind("reading", ReadingItem, "at", lambda i: f"{i['event']}|{i.get('ref') or ''}|{i.get('asked') or ''}|{i['at']}", (), lambda s: True, "none"),
}

Refusal = Literal["unknown", "server_off", "off"]


def kind_settings(settings: Settings, kind: str) -> SignalKind:
    return getattr(settings.learning, kind)


def is_on(settings: Settings, switches: dict[str, Any], kind: str) -> bool:
    """Whether [kind] is on: the person's switch when they gave one, or else the setting's default (off)."""
    kept = switches.get(kind)
    return kept if isinstance(kept, bool) else kind_settings(settings, kind).on


def admit(settings: Settings, switches: dict[str, Any], kind: str) -> Refusal | None:
    """The one rule for every kind: None when a batch of [kind] is taken, or why it is refused."""
    if kind not in KINDS:
        return "unknown"
    if not settings.learning.enabled:
        return "server_off"
    if not is_on(settings, switches, kind):
        return "off"
    return None


class ItemError(ValueError):
    pass


def clean(settings: Settings, kind: str, raw: Any) -> tuple[dict[str, Any], list[str]]:
    """One item of [kind] as it is kept, and the guarded fields dropped from it. Raises ItemError when it does not fit."""
    spec = KINDS[kind]
    if not isinstance(raw, dict):
        raise ItemError("an item is an object")
    allowed = spec.allows(kind_settings(settings, kind))
    dropped = [f for f in spec.guarded if raw.get(f) is not None and not allowed]
    given = {k: v for k, v in raw.items() if allowed or k not in spec.guarded}
    try:
        item = spec.shape.model_validate(given)
    except ValidationError as error:
        first = error.errors()[0]
        where = ".".join(str(p) for p in first.get("loc", ()))
        raise ItemError(f"{where}: {first.get('msg')}" if where else str(first.get("msg"))) from None
    return item.model_dump(mode="json", exclude_none=True), dropped


def when_of(kind: str, item: dict[str, Any]) -> datetime:
    return datetime.fromisoformat(item[KINDS[kind].when])


def day_of(kind: str, item: dict[str, Any]) -> str:
    """The item's day: the local date of its time, in the offset the phone sent."""
    return when_of(kind, item).date().isoformat()
