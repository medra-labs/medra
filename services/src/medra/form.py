"""The learned form (docs/USER_MODEL.md, "Learned form: dimensions, not sentences"; docs/plans/phase-3-4-decide-and-know.md,
4.1 and 4.2).

Each dimension (`form.dimensions`: length, visual, interrupt to start) is a number between 0 and 1, the chance the person
wants its high side, kept as a Beta posterior per context. A context is the moment of the day, the kind of place when it
is known and the device (`form.contexts`). Every signal moves the dimensions the evidence table (`form.evidence`) names, a
little, by Bayesian updating: a weight toward the high side adds to its count, toward the low side to the other. Older
signals fade with `form.half_life_days`. A signal updates the posterior of its whole context, of each part of it alone and
of no context at all, so a value can be read where the data is thick enough.

A dimension is used in a context only with `form.min_signals` signals and a posterior standard deviation under
`form.max_sd`. A value is looked up for the whole context first, then for each part alone (in `form.contexts` order), then
for no context; with none that has enough evidence, the dimension is left to the model.

Signals come from the `reading` kind the phone sends (learning/kinds.py: an answer read to the end or cut short, a screen
opened or skipped, shorter or longer asked) and from what the person did about a notice (the gate's outcomes).

What reaches the agents goes through `form_prompt`: code turns the numbers into a short block by fixed rules (each band
of a value has its words in the settings), so the same numbers always give the same words. `person_prompt` puts it beside
the profile, and every prompt that says who the person is goes through it. Length may also cap the final answer's tokens
(`form_max_tokens`), and interrupt may hold a notice in the gate (`holds_notice`). The person's word always wins: a
dimension whose profile preference the person set is not used. A failed sycophancy check can pause it all
(`learned_form_paused`), and on the days the comparison against a fixed style keeps fixed (form_compare.py) none of it
is used.
"""

import json
import logging
import math
from collections.abc import Callable
from dataclasses import dataclass
from datetime import datetime, timedelta
from pathlib import Path
from typing import Any

from medra.form_compare import FormCompare, fixed_now
from medra.learning.store import SignalStore, write_atomic
from medra.profile import Profile, profile_prompt
from medra.roles import kind_of
from medra.settings import FormDimension, Settings
from medra.sycophancy import learned_form_paused

log = logging.getLogger("medra")

GLOBAL = "*"  # the key of no context at all
# The order the context is said in the block's first line: "phone, in class, weekday morning".
SAID_ORDER = ("device", "place", "moment")


@dataclass(frozen=True)
class Posterior:
    """Beta(high, low), the prior included, and how many signals (faded) it holds."""

    high: float
    low: float
    n: float

    @property
    def mean(self) -> float:
        return self.high / (self.high + self.low)

    @property
    def sd(self) -> float:
        total = self.high + self.low
        return math.sqrt(self.high * self.low / (total * total * (total + 1)))

    @property
    def confidence(self) -> float:
        """0 to 1, from the standard deviation: a Beta's is at most 0.5."""
        return max(0.0, 1.0 - self.sd / 0.5)


# --- contexts ------------------------------------------------------------------------------------------------------------


def minutes(hhmm: str) -> int:
    hour, minute = (int(p) for p in hhmm.split(":"))
    return hour * 60 + minute


def moment_of(settings: Settings, at: datetime) -> str | None:
    """The first moment of `form.moments` that holds at [at], in [at]'s own offset."""
    now = at.hour * 60 + at.minute
    day = at.weekday()
    for moment in settings.form.moments:
        start, end = minutes(moment.start), minutes(moment.end)
        if start < end:
            holds = day in moment.days and start <= now < end
        else:  # past midnight: the hours after midnight belong to the day it started
            holds = (day in moment.days and now >= start) or ((day - 1) % 7 in moment.days and now < end)
        if holds:
            return moment.id
    return None


def place_kind(settings: Settings, label: str | None) -> str | None:
    """The kind of a place by the name the person gave it (`form.place_kinds`), or None when it has none."""
    return settings.form.place_kinds.get(label.strip().lower()) if label else None


def parse(value: Any) -> datetime | None:
    try:
        return datetime.fromisoformat(str(value))
    except (TypeError, ValueError):
        return None


def place_at(settings: Settings, store: SignalStore | None, at: datetime) -> str | None:
    """The kind of place the person was at [at], from the visits, only while that signal is on."""
    if store is None or not settings.learning.enabled:
        return None
    try:
        if not store.kind_on("location"):
            return None
        fresh = timedelta(minutes=settings.form.place_fresh_minutes)
        for visit in reversed(store.read("location", at.date() - timedelta(days=1), at.date())):
            start, end = parse(visit.get("start")), parse(visit.get("end"))
            if start and end and start <= at <= end + fresh:
                return place_kind(settings, visit.get("label") or visit.get("place"))
    except Exception:
        log.warning("the place for the learned form could not be read", exc_info=True)
    return None


def context_at(settings: Settings, at: datetime, device: str | None = None, store: SignalStore | None = None, place_label: str | None = None) -> dict[str, str]:
    """The context at [at]: the moment, the kind of place when known (from [place_label] when given, else the visits in
    [store]) and the device (or `form.default_device`), only those `form.contexts` counts."""
    out: dict[str, str] = {}
    for axis in settings.form.contexts:
        if axis == "moment":
            value = moment_of(settings, at)
        elif axis == "place":
            value = place_kind(settings, place_label) if place_label is not None else place_at(settings, store, at)
        else:
            value = device or settings.form.default_device
        if value:
            out[axis] = value
    return out


def current_context(settings: Settings, now: datetime | None = None, device: str | None = None) -> dict[str, str]:
    now = now or datetime.now().astimezone()
    return context_at(settings, now, device, SignalStore(settings))


def keys_of(settings: Settings, context: dict[str, str]) -> list[str]:
    """Where a context's posteriors are kept, most specific first: every part together, each part alone in
    `form.contexts` order, then no context."""
    axes = [a for a in settings.form.contexts if context.get(a)]
    out = ["|".join(f"{a}={context[a]}" for a in axes)] if len(axes) > 1 else []
    out += [f"{a}={context[a]}" for a in axes]
    return [*out, GLOBAL]


# --- signals -------------------------------------------------------------------------------------------------------------


def signal_of_reading(settings: Settings, item: dict[str, Any]) -> str | None:
    """The form's signal one `reading` item is, or None when it says nothing (a scroll is not always reading)."""
    f = settings.form
    event = item.get("event")
    if event == "asked":
        return f"asked_{item.get('asked')}" if item.get("asked") else None
    if event == "screen":
        return "screen_opened" if item.get("opened") else "screen_skipped"
    if event == "answer":
        depth = item.get("depth")
        if not isinstance(depth, (int, float)):
            return None
        seconds = item.get("seconds")
        if depth >= f.read_depth:
            # Scrolled to the end too fast to have read it: skimmed, which says nothing either way.
            return None if isinstance(seconds, (int, float)) and seconds < f.min_read_seconds else "answer_read"
        return "answer_cut" if depth < f.cut_depth else None
    return None


def fade(settings: Settings, cell: dict[str, Any], at: datetime) -> dict[str, float]:
    """A kept cell's evidence as it counts at [at]: halved every `form.half_life_days`."""
    life = settings.form.half_life_days
    then = parse(cell.get("at"))
    factor = 1.0
    if life and then is not None and at > then:
        factor = 0.5 ** ((at - then).total_seconds() / 86_400 / life)
    return {k: float(cell.get(k) or 0.0) * factor for k in ("high", "low", "n")}


class FormStore:
    """The posteriors on disk (`form.dir/form.json`): per dimension, per context key, the faded evidence toward each side,
    how many signals, and when it last moved; and the signals already counted, so one sent again counts once."""

    def __init__(self, settings: Settings, now: Callable[[], datetime] | None = None, signals: SignalStore | None = None):
        self.settings = settings
        self.now = now or (lambda: datetime.now().astimezone())
        self.signals = signals
        self.dimensions: dict[str, FormDimension] = {d.id: d for d in settings.form.dimensions}
        # The same signals, counted per day for the comparison against a fixed style (form_compare.py), while it runs.
        self.compare = FormCompare(settings, self.now)

    @property
    def path(self) -> Path:
        return self.settings.form.dir / "form.json"

    def _read(self) -> dict[str, Any]:
        try:
            found = json.loads(self.path.read_text())
        except (OSError, ValueError):
            return {"dimensions": {}, "seen": []}
        if not isinstance(found, dict):
            return {"dimensions": {}, "seen": []}
        dims = found.get("dimensions") if isinstance(found.get("dimensions"), dict) else {}
        seen = [s for s in found.get("seen", []) if isinstance(s, str)] if isinstance(found.get("seen"), list) else []
        return {"dimensions": dims, "seen": seen}

    def _write(self, data: dict[str, Any]) -> None:
        data["seen"] = data["seen"][-self.settings.form.keep_seen :]
        write_atomic(self.path, json.dumps(data, indent=1, sort_keys=True) + "\n")

    # --- learning ------------------------------------------------------------------------------------------------------

    def observe(self, signal: str, context: dict[str, str], at: datetime, seen: str | None = None) -> list[str]:
        """Moves every dimension [signal] speaks to, in each key of [context]. Returns the dimensions moved; none when the
        form is off, the signal says nothing, or [seen] was already counted."""
        if not self.settings.form.on:
            return []
        rows = [e for e in self.settings.form.evidence if e.signal == signal and e.dimension in self.dimensions]
        if not rows:
            return []
        data = self._read()
        if seen is not None:
            if seen in data["seen"]:
                return []
            data["seen"].append(seen)
        keys = keys_of(self.settings, context)
        stamp = at.isoformat(timespec="seconds")
        for row in rows:
            cells = data["dimensions"].setdefault(row.dimension, {})
            for key in keys:
                kept = cells.get(key) if isinstance(cells.get(key), dict) else {}
                faded = fade(self.settings, kept, at)
                faded[row.toward] += row.weight
                faded["n"] += 1
                # A signal older than the cell's last one does not move its time back.
                last = parse(kept.get("at"))
                cells[key] = {**faded, "at": stamp if last is None or at >= last else kept["at"]}
        self._write(data)
        self.compare.record(signal, at)
        return [r.dimension for r in rows]

    def take_reading(self, items: list[dict[str, Any]]) -> int:
        """Counts the `reading` items (as kept by the signal store): each in its own context. Returns how many moved
        something."""
        counted = 0
        for item in items:
            at = parse(item.get("at"))
            signal = signal_of_reading(self.settings, item)
            if at is None or signal is None:
                continue
            context = context_at(self.settings, at, item.get("device"), self.signals)
            key = f"reading|{item.get('event')}|{item.get('ref') or ''}|{item.get('asked') or ''}|{item.get('at')}"
            if self.observe(signal, context, at, seen=key):
                counted += 1
        return counted

    def heard_notice(self, row: dict[str, Any], what: str) -> list[str]:
        """What the person did about a notice (the gate's `person`), as a signal in the context the notice went out in."""
        if row.get("kind") != "notice":
            return []
        signal = self.settings.form.notice_signals.get(what)
        at = parse(row.get("at"))
        if signal is None or at is None:
            return []
        features = row.get("features") if isinstance(row.get("features"), dict) else {}
        context = context_at(self.settings, at, None, None, place_label=features.get("place") or "")
        return self.observe(signal, context, at, seen=f"notice|{row.get('id')}|{what}")

    # --- reading -------------------------------------------------------------------------------------------------------

    def posterior(self, dimension: str, key: str, at: datetime | None = None) -> Posterior:
        dim = self.dimensions[dimension]
        cell = (self._read()["dimensions"].get(dimension) or {}).get(key)
        faded = fade(self.settings, cell if isinstance(cell, dict) else {}, at or self.now())
        return Posterior(dim.prior_high + faded["high"], dim.prior_low + faded["low"], faded["n"])

    def enough(self, posterior: Posterior) -> bool:
        return posterior.n >= self.settings.form.min_signals and posterior.sd < self.settings.form.max_sd

    def value(self, dimension: str, context: dict[str, str], at: datetime | None = None) -> tuple[Posterior, str] | None:
        """The posterior of [dimension] for [context] with enough evidence, from the most specific key that has it, and
        that key; None when no key has enough."""
        for key in keys_of(self.settings, context):
            found = self.posterior(dimension, key, at)
            if self.enough(found):
                return found, key
        return None


# --- what reaches the agents ---------------------------------------------------------------------------------------------


def takes_form(settings: Settings, role: str) -> bool:
    """Whether [role]'s prompt takes the block, by its id and then its kind (`form.roles`)."""
    if role in settings.form.roles:
        return True
    kind = kind_of(role)
    return kind is not None and kind.kind in settings.form.roles


def learned_values(settings: Settings, context: dict[str, str], now: datetime | None = None) -> dict[str, float]:
    """The one rule for what of the form counts now, for the prompt, the cap and the gate alike: nothing while it is off
    or paused by a failed sycophancy check; a dimension only with enough evidence in this context; none whose profile
    preference the person set, since their word wins; nothing on a day the comparison keeps fixed (form_compare.py)."""
    if not settings.form.on or learned_form_paused(settings):
        return {}
    if fixed_now(settings, now or datetime.now().astimezone()):
        return {}
    said = {r["id"] for r in Profile(settings).rows() if r["source"] == "person"}
    store = FormStore(settings)
    out: dict[str, float] = {}
    for dim in settings.form.dimensions:
        if dim.profile and dim.profile in said:
            continue
        found = store.value(dim.id, context, now)
        if found is not None:
            out[dim.id] = found[0].mean
    return out


def band_words(dim: FormDimension, value: float) -> str:
    """The words of the band [value] falls in; a value of 1 falls in the last."""
    for band in dim.bands:
        if value < band.upto:
            return band.words
    return dim.bands[-1].words if dim.bands else ""


def form_block(settings: Settings, values: dict[str, float], context: dict[str, str]) -> str:
    """The fixed block from the numbers: the header with the context in words, then one line per dimension whose band
    says something. The same numbers and context always give the same words; nothing to say is ""."""
    lines = [f"- {words}" for dim in settings.form.dimensions if dim.in_prompt and dim.id in values and (words := band_words(dim, values[dim.id]))]
    if not lines:
        return ""
    said = [settings.form.words.get(f"{axis}.{context[axis]}") for axis in SAID_ORDER if context.get(axis)]
    where = ", ".join(w for w in said if w)
    header = settings.form.header.replace("{where}", f" ({where})" if where else "")
    return "\n".join([header, *lines])


def form_prompt(settings: Settings, role: str, context: dict[str, str] | None = None, now: datetime | None = None) -> str:
    """The learned form's part of [role]'s prompt: the fixed block for the context now, or "" when the role does not take
    it, the form is off or paused, or nothing has enough evidence."""
    if not settings.form.on or not takes_form(settings, role):
        return ""
    now = now or datetime.now().astimezone()
    context = current_context(settings, now) if context is None else context
    return form_block(settings, learned_values(settings, context, now), context)


def person_prompt(settings: Settings, role: str) -> str:
    """Everything a prompt says about the person: the profile, then the learned form. Every prompt that says who the
    person is goes through here."""
    return "\n\n".join(p for p in (profile_prompt(settings, role), form_prompt(settings, role)) if p)


def form_max_tokens(settings: Settings, role: str, context: dict[str, str] | None = None, now: datetime | None = None) -> int | None:
    """The cap on [role]'s final answer from the length dimension (`form.length_caps`), or None: off, a role that does not
    take the form, or a length without enough evidence."""
    f = settings.form
    if not f.on or not f.cap_tokens or not takes_form(settings, role):
        return None
    now = now or datetime.now().astimezone()
    context = current_context(settings, now) if context is None else context
    value = learned_values(settings, context, now).get(f.cap_dimension)
    if value is None:
        return None
    return next((c.tokens for c in f.length_caps if value >= c.from_value), None)


def holds_notice(settings: Settings, now: datetime | None = None, context: dict[str, str] | None = None) -> bool:
    """Whether the interrupt dimension says to hold a notice now (`form.interrupt_holds`, from `interrupt_hold_from`)."""
    f = settings.form
    if not f.on or not f.interrupt_holds:
        return False
    now = now or datetime.now().astimezone()
    context = current_context(settings, now) if context is None else context
    value = learned_values(settings, context, now).get(f.interrupt_dimension)
    return value is not None and value >= f.interrupt_hold_from
