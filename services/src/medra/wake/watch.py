"""What the phone watches for the routines, and what it hears (docs/PLATFORM.md, "Routines for many people", "The phone
watches only what is asked").

The `place`, `phone` and `notification` triggers are noticed on the phone. `watched` works out from the active routines
what it should watch: the places (with their centre and the radius of `routines.place.radius_m`), the Wi-Fi networks and
Bluetooth devices by name, the states of the phone, and the apps whose notifications go at once. The phone registers that
and nothing else (`GET /routines/watch`), reads it again when it changes and after a restart, and sends each change it
hears at once (`POST /routines/fired`), outside the signals' batch.

`PhoneTriggers.take` checks a change against what was asked, drops one already heard (the phone sends again when it was
not sure the server heard) or heard too long ago, and starts each routine whose trigger it fits through the one wake path
(Waker.fire: the gate, the cooldown, the checks). A held trigger ("Mientras") starts its routine when its state begins and
ends when it ends, and then its phone settings go back as they were (`on_end`, wake/phone_steps.py).

The Android permissions a trigger needs are the phone's to report (`POST /routines/grants`); `PhoneGrants` keeps the last
report, and `admit` reads it through `access` (wake/admit.py).
"""

import asyncio
import hashlib
import json
import logging
from collections import OrderedDict
from collections.abc import Awaitable, Callable
from datetime import date, datetime, timedelta
from pathlib import Path
from typing import Any, Literal

from pydantic import BaseModel, ConfigDict, Field, ValidationError, model_validator

from medra.wake.admit import ANDROID
from medra.wake.triggers import BEGINS, MOMENTS, PHONE_STATES, PHONE_WATCHES, Trigger, triggers_of

log = logging.getLogger("medra")

# The trigger kinds the phone notices.
PHONE_KINDS: tuple[str, ...] = ("place", "phone", "notification")


class WatchError(Exception):
    """What the phone sent cannot be read. The message is safe to show."""


def _fold(value: str | None) -> str:
    return (value or "").strip().casefold()


def resolve(name: str, places: list[dict[str, Any]]) -> dict[str, Any] | None:
    """The known place [name] stands for: one whose id is it, or else whose name is it, ignoring case."""
    wanted = _fold(name)
    return next((p for p in places if _fold(p.get("id")) == wanted), None) or next((p for p in places if _fold(p.get("name")) == wanted), None)


def _active(routines: list[Any]) -> list[Any]:
    from medra.wake.routines import held

    return [r for r in routines if held(r, "event") is None]


def watched(routines: list[Any], settings: Any, places: list[dict[str, Any]]) -> dict[str, Any]:
    """What the phone should watch for [routines], from the active ones only: each place some trigger names, with its centre
    and radius ([places] are the person's known places, `known_places`), the Wi-Fi networks, the Bluetooth devices, the
    phone's states, the apps whose notifications go at once, and whether a notification's text may be sent. A place not
    known is listed in `unknown_places`; what goes over a limit (`routines.watch`) is left out and counted in `left_out`.
    `version` changes whenever any of it does."""
    limits = settings.routines.watch
    found: dict[str, dict[str, Any]] = {}
    wifi: dict[str, str] = {}
    bluetooth: dict[str, str] = {}
    states: set[str] = set()
    apps: dict[str, str] = {}
    unknown: set[str] = set()
    for routine in _active(routines):
        for trigger in triggers_of(routine):
            if trigger.kind == "place":
                place = resolve(trigger.match["place"], places)
                if place is None:
                    unknown.add(trigger.match["place"].strip())
                else:
                    found[str(place["id"])] = {"id": str(place["id"]), "name": str(place.get("name") or place["id"]), "lat": float(place["lat"]), "lon": float(place["lon"]), "radius_m": settings.routines.place.radius_m}
            elif trigger.kind == "phone":
                if trigger.match.get("state"):
                    states.add(trigger.match["state"])
                if trigger.match.get("wifi"):
                    wifi.setdefault(_fold(trigger.match["wifi"]), trigger.match["wifi"].strip())
                if trigger.match.get("bluetooth"):
                    bluetooth.setdefault(_fold(trigger.match["bluetooth"]), trigger.match["bluetooth"].strip())
            elif trigger.kind == "notification":
                apps.setdefault(_fold(trigger.match["app"]), trigger.match["app"].strip())

    def capped(name: str, values: list[Any], most: int) -> list[Any]:
        if len(values) > most:
            left_out[name] = len(values) - most
        return values[:most]

    left_out: dict[str, int] = {}
    out: dict[str, Any] = {
        "places": capped("places", [found[k] for k in sorted(found)], limits.places_max),
        "wifi": capped("wifi", [wifi[k] for k in sorted(wifi)], limits.wifi_max),
        "bluetooth": capped("bluetooth", [bluetooth[k] for k in sorted(bluetooth)], limits.bluetooth_max),
        "states": [s for s in PHONE_STATES if s in states],
        "apps": capped("apps", [apps[k] for k in sorted(apps)], limits.notification_apps_max),
        "text": bool(settings.router.share_text),
        "unknown_places": sorted(unknown),
        "left_out": left_out,
    }
    out["version"] = hashlib.sha256(json.dumps(out, sort_keys=True).encode()).hexdigest()[:16]
    return out


def known_places(inferred: Any, settings: Any, today: date) -> list[dict[str, Any]]:
    """The person's places as "Lugares" knows them (learning/visits.py): each with its id, the name the person confirmed
    or Medra gave it, and its centre. A place with no name yet is named by its id."""
    from medra.learning.segments import place_labels
    from medra.learning.visits import PLACE_MODEL

    oldest = today - timedelta(days=settings.learning.inferred.retention_days)
    names = place_labels(inferred.read("place_name", oldest, today))
    out: dict[str, dict[str, Any]] = {}
    for row in inferred.read("place", oldest, today, PLACE_MODEL):
        value = row.get("value") or {}
        place = str(value.get("place") or "")
        if not place or value.get("lat") is None or value.get("lon") is None:
            continue
        named = next((label["label"] for (p, _), labels in sorted(names.items()) if p == place for label, _ in labels if label.get("status")), None)
        out[place] = {"id": place, "name": named or place, "lat": float(value["lat"]), "lon": float(value["lon"])}
    return list(out.values())


class Fired(BaseModel):
    """One change the phone heard of something it was asked to watch: [id] is the phone's own, the same when it sends one
    again; [at] when it heard it; [edge] whether a state began or ended (a place's arrive or leave, a phone state's start
    or end; a notification has none)."""

    model_config = ConfigDict(extra="forbid")

    id: str = Field(min_length=1, max_length=64)
    kind: Literal["place", "phone", "notification"]
    at: datetime
    edge: Literal["arrive", "leave", "start", "end"] | None = None
    place: str | None = Field(default=None, max_length=64)
    state: str | None = Field(default=None, max_length=32)
    wifi: str | None = Field(default=None, max_length=64)
    bluetooth: str | None = Field(default=None, max_length=248)
    app: str | None = Field(default=None, max_length=255)
    label: str | None = Field(default=None, max_length=200)
    title: str | None = Field(default=None, max_length=200)
    text: str | None = Field(default=None, max_length=5000)

    @model_validator(mode="after")
    def _check(self) -> "Fired":
        if self.kind == "place" and (not self.place or self.edge not in ("arrive", "leave")):
            raise ValueError("a place says which, and whether the phone arrived or left")
        if self.kind == "phone":
            named = [k for k in PHONE_WATCHES if getattr(self, k)]
            if len(named) != 1 or self.edge not in ("start", "end"):
                raise ValueError("a change of the phone says one thing (state, wifi or bluetooth) and whether it started or ended")
            if self.state is not None and self.state not in PHONE_STATES:
                raise ValueError(f"a phone state is one of {', '.join(PHONE_STATES)}")
            if self.state in MOMENTS and self.edge != "start":
                raise ValueError(f"{self.state} is a moment: it only starts")
        if self.kind == "notification" and (not self.app or self.edge is not None):
            raise ValueError("a notification says its app, and has no edge")
        if self.kind != "notification" and (self.app or self.label or self.title or self.text):
            raise ValueError("only a notification has an app and a text")
        return self


def asked(fired: Fired, watch: dict[str, Any]) -> bool:
    """Whether [fired] is of something the phone was asked to watch (`watched`): a phone sends nothing else, and the server
    takes nothing else."""
    if fired.kind == "place":
        return any(p["id"] == fired.place for p in watch["places"])
    if fired.kind == "phone":
        if fired.state is not None:
            return fired.state in watch["states"]
        what, value = ("wifi", fired.wifi) if fired.wifi else ("bluetooth", fired.bluetooth)
        return _fold(value) in {_fold(v) for v in watch[what]}
    return bool({_fold(fired.app), _fold(fired.label)} & {_fold(a) for a in watch["apps"]})


def fits(trigger: Trigger, fired: Fired, places: list[dict[str, Any]]) -> Literal["start", "end"] | None:
    """Whether [fired] is what [trigger] waits for: "start" when it starts the routine, "end" when it ends a held trigger's
    state, None when it is not this trigger's. One function over every kind the phone notices; tests/test_watch.py walks
    the table."""
    if trigger.kind != fired.kind:
        return None
    if fired.kind == "notification":
        if _fold(trigger.match.get("app")) not in {_fold(fired.app), _fold(fired.label)}:
            return None
        words = _fold(trigger.match.get("contains"))
        if words and words not in _fold(f"{fired.title or ''}\n{fired.text or ''}"):
            return None
        return "start"
    if fired.kind == "place":
        place = resolve(trigger.match.get("place", ""), places)
        if place is None or str(place["id"]) != fired.place:
            return None
    else:
        what = next(k for k in PHONE_WATCHES if trigger.match.get(k))
        if _fold(getattr(fired, what)) != _fold(trigger.match[what]) or not getattr(fired, what):
            return None
    begins = fired.edge in BEGINS
    if trigger.held:
        return "start" if begins else "end"
    wanted = trigger.edge or ("arrive" if fired.kind == "place" else "start")
    return "start" if fired.edge == wanted else None


def event_of(fired: Fired) -> str:
    """The wake's event name (`prompts.wake_by_event`, the gate's `event.*` words) for [fired]."""
    if fired.kind == "place":
        return f"place.{fired.edge}"
    if fired.kind == "phone":
        return "phone.start" if fired.edge in BEGINS else "phone.end"
    return "phone_notification.text" if fired.text or fired.title else "phone_notification"


def detail_of(fired: Fired, trigger: Trigger, places: list[dict[str, Any]], text_max: int) -> dict[str, str]:
    """What [fired] gives a step (`{{trigger.<field>}}`, its row's `gives`): the place by name, the state, network or
    device, the app; a notification's title and text only when they came (the share-text switch), clipped."""
    if fired.kind == "place":
        place = resolve(trigger.match["place"], places) or {}
        return {"place": str(place.get("name") or trigger.match["place"]), "edge": str(fired.edge)}
    if fired.kind == "phone":
        what = next(k for k in PHONE_WATCHES if getattr(fired, k))
        return {what: str(getattr(fired, what)), "edge": "start" if fired.edge in BEGINS else "end"}
    out = {"app": str(fired.app), "label": str(fired.label or fired.app)}
    if fired.title:
        out["title"] = fired.title[:text_max]
    if fired.text:
        out["text"] = fired.text[:text_max]
    return out


class PhoneGrants:
    """The Android permissions the phone last reported as given (`POST /routines/grants`), kept in the wake folder so a
    restart of the server keeps them. Only the names admit asks about (`admit.ANDROID`) are kept."""

    def __init__(self, folder: Path, now: Callable[[], datetime]):
        self.file = folder / "phone_grants.json"
        self.now = now

    def reported(self) -> dict[str, Any]:
        try:
            data = json.loads(self.file.read_text())
        except (OSError, ValueError):
            return {"granted": [], "at": None}
        return data if isinstance(data, dict) else {"granted": [], "at": None}

    def report(self, granted: Any) -> dict[str, Any]:
        if not isinstance(granted, list) or not all(isinstance(g, str) for g in granted) or len(granted) > 50:
            raise WatchError("granted is a list of the permissions the phone has")
        data = {"granted": [g for g in ANDROID if g in granted], "at": self.now().isoformat(timespec="seconds")}
        self.file.parent.mkdir(parents=True, exist_ok=True)
        temporary = self.file.with_suffix(".tmp")
        temporary.write_text(json.dumps(data) + "\n")
        temporary.replace(self.file)
        return data

    def has(self, need: str) -> bool:
        return need in (self.reported().get("granted") or [])


class PhoneTriggers:
    """The server's side of the triggers the phone notices. [routines] gives every routine now; [places] the person's known
    places; [fire] starts one through the waker (Waker.fire, with the event's name)."""

    def __init__(
        self,
        settings: Any,
        routines: Callable[[], list[Any]],
        places: Callable[[], list[dict[str, Any]]],
        fire: Callable[[Any, dict[str, str], str], bool],
        now: Callable[[], datetime],
    ):
        self.settings = settings
        self.routines = routines
        self.places = places
        self.fire = fire
        self.now = now
        self.grants = PhoneGrants(settings.wake_dir, now)
        self._seen: OrderedDict[str, None] = OrderedDict()
        # The held triggers whose state began and has not ended yet, as (routine, index of the trigger).
        self.holding: set[tuple[str, int]] = set()
        self.last: dict[str, tuple[datetime, dict[str, Any]]] = {}
        self._version: str | None = None
        # Told a routine's id when the last of its held states ends (PhoneSteps.ended).
        self.on_end: Callable[[str], Any] | None = None
        # Whether the phone holds a routine and runs it by itself (wake/phone_plan.py): such a routine is not started here.
        self.owned: Callable[[str], bool] = lambda routine_id: False

    def holds(self, routine: str) -> bool:
        """Whether a held trigger of [routine] the phone notices lasts now."""
        return any(r == routine for r, _ in self.holding)

    def watch(self) -> dict[str, Any]:
        return watched(self.routines(), self.settings, self.places())

    def _new(self, key: str) -> bool:
        if key in self._seen:
            return False
        self._seen[key] = None
        while len(self._seen) > self.settings.routines.watch.seen_keep:
            self._seen.popitem(last=False)
        return True

    def take(self, body: Any) -> dict[str, Any]:
        """One change the phone heard: read, checked against what was asked, dropped when heard before or too long ago, and
        each routine whose trigger it fits started (or its held state ended). What happened, for the phone's log."""
        try:
            fired = Fired.model_validate(body)
        except ValidationError as error:
            first = error.errors()[0]
            raise WatchError(str(first.get("msg", "not valid")).removeprefix("Value error, ")) from error
        if not self.settings.router.share_text:
            # The text never goes past here without the share-text switch: not to a check, not to a step, not to a model.
            fired = fired.model_copy(update={"title": None, "text": None})
        if not self._new(fired.id):
            return {"taken": False, "why": "seen"}
        places = self.places()
        if not asked(fired, watched(self.routines(), self.settings, places)):
            return {"taken": False, "why": "not_watched"}
        now = self.now()
        at = fired.at if fired.at.tzinfo is not None else fired.at.replace(tzinfo=now.tzinfo)
        age = now - min(at, now)
        woke: list[str] = []
        ended: list[str] = []
        late: list[str] = []
        for routine in _active(self.routines()):
            if self.owned(routine.id):
                continue
            for index, trigger in enumerate(triggers_of(routine)):
                way = fits(trigger, fired, places)
                if way is None:
                    continue
                key = (routine.id, index)
                if way == "end":
                    if key in self.holding:
                        self.holding.discard(key)
                        ended.append(routine.id)
                        if self.on_end is not None and not self.holds(routine.id):
                            # Its last held state ended: "Al terminar" puts its settings back (wake/phone_steps.py).
                            try:
                                self.on_end(routine.id)
                            except Exception:
                                log.exception("putting a routine's settings back failed")
                    continue
                window = routine.catch_up_minutes if routine.catch_up_minutes is not None else self.settings.routines.watch.max_age_minutes
                if age > timedelta(minutes=window):
                    late.append(routine.id)
                    break
                if trigger.held:
                    if key in self.holding:
                        break  # its state already began: a start heard again starts nothing
                    self.holding.add(key)
                detail = detail_of(fired, trigger, places, self.settings.routines.watch.text_max_chars)
                event = event_of(fired)
                self.last[routine.id] = (at, {"kind": "event", "event": event, "detail": detail})
                if self.fire(routine, detail, event):
                    woke.append(routine.id)
                break  # one start per routine for one change
        return {"taken": True, "woke": woke, "ended": ended, "late": late}

    def last_for(self, routine: Any) -> tuple[datetime, dict[str, Any]] | None:
        """The last change the phone heard that started [routine], for "Probar con lo último"."""
        return self.last.get(routine.id)

    async def run(self, ping: Callable[[], Any], sleep: Callable[[float], Awaitable[None]] = asyncio.sleep) -> None:
        """Tells the phone (a push's "check now", [ping]) whenever what it should watch changes, so it reads it again."""
        while True:
            try:
                version = self.watch()["version"]
                if self._version is not None and version != self._version:
                    ping()
                self._version = version
            except Exception:
                log.exception("working out what the phone watches failed")
            await sleep(self.settings.routines.watch.check_seconds)


def add_watch_routes(app: Any, triggers: PhoneTriggers, authorize: Callable[..., Any]) -> None:
    """GET /routines/watch, POST /routines/fired and POST /routines/grants (services/README.md, "Routines")."""
    from fastapi import Body, Depends, HTTPException

    @app.get("/routines/watch", dependencies=[Depends(authorize)])
    async def routines_watch() -> dict[str, Any]:
        """What the phone watches for the routines: places, Wi-Fi networks, Bluetooth devices, phone states and apps."""
        return triggers.watch()

    @app.post("/routines/fired", dependencies=[Depends(authorize)])
    async def routines_fired(body: dict[str, Any] = Body(...)) -> dict[str, Any]:
        """A change the phone heard of something it watches, sent at once."""
        try:
            return triggers.take(body)
        except WatchError as error:
            raise HTTPException(400, str(error)) from error

    @app.post("/routines/grants", dependencies=[Depends(authorize)])
    async def routines_grants(body: dict[str, Any] = Body(...)) -> dict[str, Any]:
        """`{"granted": [...]}`: the Android permissions the phone has now, by its names for them."""
        try:
            return triggers.grants.report(body.get("granted"))
        except WatchError as error:
            raise HTTPException(400, str(error)) from error
