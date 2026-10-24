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
(`form_max_tokens`), and interrupt may hold a notice in the gate (`holds_notice`). The person's word always wins: their own
value of a dimension, or the profile preference that says the same thing when they set it later. A failed sycophancy check can pause it all
(`learned_form_paused`), and on the days the comparison against a fixed style keeps fixed (form_compare.py) none of it
is used.

The person sees each dimension in "Lo que sé de ti" (memory/view.py) and may set it with a slider: that value is theirs and
wins over anything learned (`form_source`). What learning moves a little is applied; a move larger than
`form.propose_from` from the value in use is kept as a proposal and applied only when the person accepts it.
"""

import json
import logging
import math
import secrets
from collections.abc import Callable
from dataclasses import dataclass
from datetime import datetime, timedelta
from pathlib import Path
from typing import Any

from medra.form_compare import FormCompare, fixed_now
from medra.learning.store import SignalStore, write_atomic
from medra.profile import Profile, profile_prompt
from medra.roles import in_roles
from medra.settings import FormDimension, Settings
from medra.sycophancy import learned_form_paused
from medra.talk_notes import notes_prompt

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


class FormError(Exception):
    def __init__(self, message: str, status: int = 400):
        super().__init__(message)
        self.status = status


# A proposal's states: waiting for the person, accepted, dismissed, or moot (learning came back near the value in use).
PROPOSED, ACCEPTED, DISMISSED, MOOT = "proposed", "accepted", "dismissed", "moot"
EMPTY: dict[str, Any] = {"dimensions": {}, "seen": [], "person": {}, "applied": {}, "proposals": [], "counts": {}}


def newer(a: Any, b: Any) -> bool:
    """Whether time [a] is not older than time [b]; an unreadable [b] is older."""
    first, second = parse(a), parse(b)
    return second is None or (first is not None and first >= second)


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
            found = {}
        if not isinstance(found, dict):
            found = {}
        out: dict[str, Any] = {}
        for name, empty in EMPTY.items():
            value = found.get(name)
            out[name] = value if isinstance(value, type(empty)) else type(empty)()
        out["seen"] = [s for s in out["seen"] if isinstance(s, str)]
        out["proposals"] = [p for p in out["proposals"] if isinstance(p, dict) and p.get("dimension") in self.dimensions and isinstance(p.get("value"), (int, float))]
        return out

    def _write(self, data: dict[str, Any]) -> None:
        data["seen"] = data["seen"][-self.settings.form.keep_seen :]
        # Every proposal waiting stays; of the decided ones, the newest `keep_proposals`.
        decided = [id(p) for p in data["proposals"] if p.get("state") != PROPOSED][-self.settings.form.keep_proposals :]
        data["proposals"] = [p for p in data["proposals"] if p.get("state") == PROPOSED or id(p) in decided]
        write_atomic(self.path, json.dumps(data, indent=1, sort_keys=True) + "\n")

    # --- learning ------------------------------------------------------------------------------------------------------

    def observe(self, signal: str, context: dict[str, str], at: datetime, seen: str | None = None) -> list[str]:
        """Moves every dimension [signal] speaks to, in each key of [context]. Returns the dimensions moved; none when the
        form is off, the signal says nothing, or [seen] was already counted."""
        if not self.settings.form.on:
            return []
        rows = [(e.dimension, e.toward, e.weight) for e in self.settings.form.evidence if e.signal == signal and e.dimension in self.dimensions]
        moved = self._move(signal, rows, context, at, seen)
        if moved:
            self.compare.record(signal, at)
        return moved

    def annotate(self, dimension: str, toward: str, confidence: Any, at: datetime, seen: str) -> list[str]:
        """The model's reading of an ambiguous signal ("cut short: probably too long, 0.6"): moves [dimension] toward
        [toward] by [confidence] times `talk_notes.annotation_weight`, as the signal `annotated`, in no particular context.
        It goes through the same update as any signal, so a large move waits for the person as a proposal; the profile is
        never written. Nothing with the form or the readings off, a confidence under `talk_notes.min_confidence`, or [seen]
        counted already."""
        t = self.settings.talk_notes
        if not self.settings.form.on or not t.annotate or dimension not in self.dimensions or toward not in ("high", "low"):
            return []
        try:
            sure = float(confidence)
        except (TypeError, ValueError):
            return []
        if isinstance(confidence, bool) or math.isnan(sure) or not t.min_confidence <= sure <= 1:
            return []
        return self._move("annotated", [(dimension, toward, sure * t.annotation_weight)], {}, at, seen)

    def _move(self, signal: str, rows: list[tuple[str, str, float]], context: dict[str, str], at: datetime, seen: str | None) -> list[str]:
        """The one update: each (dimension, toward, weight) of [rows] in each key of [context], counted under [signal],
        then settled (applied or proposed). Returns the dimensions moved."""
        if not rows:
            return []
        data = self._read()
        if seen is not None:
            if seen in data["seen"]:
                return []
            data["seen"].append(seen)
        keys = keys_of(self.settings, context)
        stamp = at.isoformat(timespec="seconds")
        for dimension, toward, weight in rows:
            cells = data["dimensions"].setdefault(dimension, {})
            for key in keys:
                kept = cells.get(key) if isinstance(cells.get(key), dict) else {}
                faded = fade(self.settings, kept, at)
                faded[toward] += weight
                faded["n"] += 1
                # A signal older than the cell's last one does not move its time back.
                last = parse(kept.get("at"))
                cells[key] = {**faded, "at": stamp if last is None or at >= last else kept["at"]}
            counts = data["counts"].setdefault(dimension, {})
            counts[signal] = int(counts.get(signal) or 0) + 1
        for dimension in dict.fromkeys(r[0] for r in rows):
            for key in keys:
                self._settle(data, dimension, key, at)
        self._write(data)
        return [r[0] for r in rows]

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
        return self._posterior_in(self._read(), dimension, key, at or self.now())

    def _posterior_in(self, data: dict[str, Any], dimension: str, key: str, at: datetime) -> Posterior:
        dim = self.dimensions[dimension]
        cell = (data["dimensions"].get(dimension) or {}).get(key)
        faded = fade(self.settings, cell if isinstance(cell, dict) else {}, at)
        return Posterior(dim.prior_high + faded["high"], dim.prior_low + faded["low"], faded["n"])

    def prior(self, dimension: str) -> float:
        dim = self.dimensions[dimension]
        return dim.prior_high / (dim.prior_high + dim.prior_low)

    def _settle(self, data: dict[str, Any], dimension: str, key: str, at: datetime) -> None:
        """After a signal: the learned value of [dimension] in [key], once it has enough evidence, is applied when it is
        within `form.propose_from` of the value in use (of the prior, the first time), and otherwise proposed. An open
        proposal follows the learning; one the person turned down is not made again while learning stays near it."""
        found = self._posterior_in(data, dimension, key, at)
        if not self.enough(found):
            return
        mean, limit = round(found.mean, 4), self.settings.form.propose_from
        applied = data["applied"].setdefault(dimension, {})
        kept = applied.get(key)
        base = float(kept) if isinstance(kept, (int, float)) else self.prior(dimension)
        same = [p for p in data["proposals"] if p.get("dimension") == dimension and p.get("key") == key]
        waiting = next((p for p in same if p.get("state") == PROPOSED), None)
        stamp = at.isoformat(timespec="seconds")
        if limit is None or abs(mean - base) <= limit:
            applied[key] = mean
            if waiting is not None:
                waiting.update(state=MOOT, decided=stamp)
            return
        if waiting is not None:
            waiting["value"] = mean
            return
        if any(p.get("state") == DISMISSED and abs(float(p["value"]) - mean) < limit for p in same):
            return
        data["proposals"].append({"id": secrets.token_hex(4), "dimension": dimension, "key": key, "value": mean, "from": round(base, 4), "made": stamp, "state": PROPOSED})

    # --- the person ----------------------------------------------------------------------------------------------------

    def person(self, dimension: str) -> dict[str, Any] | None:
        """The person's own value of [dimension] (`{value, changed}`), or None."""
        kept = self._read()["person"].get(dimension)
        return kept if isinstance(kept, dict) and isinstance(kept.get("value"), (int, float)) else None

    def set_person(self, dimension: str, value: Any) -> dict[str, Any] | None:
        """Keeps the person's [value] (0 to 1) of [dimension]; None forgets it, and what is learned counts again. Returns
        it as read back."""
        if dimension not in self.dimensions:
            raise FormError("no such dimension", 404)
        data = self._read()
        if value is None:
            data["person"].pop(dimension, None)
        else:
            try:
                number = float(value)
            except (TypeError, ValueError):
                raise FormError("a dimension's value is a number from 0 to 1") from None
            if isinstance(value, bool) or math.isnan(number) or not 0 <= number <= 1:
                raise FormError("a dimension's value is a number from 0 to 1")
            data["person"][dimension] = {"value": round(number, 4), "changed": self.now().isoformat(timespec="seconds")}
        self._write(data)
        return self.person(dimension)

    def proposals(self, dimension: str | None = None) -> list[dict[str, Any]]:
        """What learning proposes and the person has not decided, oldest first."""
        return [p for p in self._read()["proposals"] if p.get("state") == PROPOSED and (dimension is None or p.get("dimension") == dimension)]

    def decide(self, proposal_id: str, accept: bool) -> dict[str, Any]:
        """The person's answer to a proposal. Accepted, its value is the one in use in its context; dismissed, nothing
        changes and it is not made again while learning stays near it. Returns the proposal as read back."""
        data = self._read()
        found = next((p for p in data["proposals"] if p.get("id") == proposal_id), None)
        if found is None:
            raise FormError("no such proposal", 404)
        if found.get("state") != PROPOSED:
            raise FormError("that proposal was already decided", 409)
        found.update(state=ACCEPTED if accept else DISMISSED, decided=self.now().isoformat(timespec="seconds"))
        if accept:
            data["applied"].setdefault(found["dimension"], {})[found["key"]] = float(found["value"])
        self._write(data)
        return next(p for p in self._read()["proposals"] if p.get("id") == proposal_id)

    # --- what the person reads -----------------------------------------------------------------------------------------

    def counts(self, dimension: str) -> list[tuple[str, int]]:
        """How many times each kind of signal moved [dimension], the most first."""
        kept = self._read()["counts"].get(dimension) or {}
        return sorted(((str(k), int(v)) for k, v in kept.items() if isinstance(v, (int, float)) and v > 0), key=lambda kv: (-kv[1], kv[0]))

    def contexts(self, dimension: str, at: datetime | None = None) -> list[dict[str, Any]]:
        """Every context key of [dimension] with enough evidence, the most signals first: its value in use (None while a
        proposal waits), what learning says now, how sure, and from how many signals."""
        at = at or self.now()
        data = self._read()
        out = []
        for key in data["dimensions"].get(dimension) or {}:
            found = self._posterior_in(data, dimension, key, at)
            if not self.enough(found):
                continue
            used = (data["applied"].get(dimension) or {}).get(key)
            out.append({"key": key, "value": float(used) if isinstance(used, (int, float)) else None, "learned": round(found.mean, 4), "confidence": round(found.confidence, 4), "signals": round(found.n, 1)})
        return sorted(out, key=lambda c: (-c["signals"], c["key"]))

    def in_use(self, dimension: str, context: dict[str, str], at: datetime | None = None) -> tuple[float, str, Posterior] | None:
        """The learned value of [dimension] that counts in [context]: the applied value of the most specific key with
        enough evidence and a value applied; None when none has one (what was learned may be waiting for the person)."""
        at = at or self.now()
        data = self._read()
        for key in keys_of(self.settings, context):
            found = self._posterior_in(data, dimension, key, at)
            used = (data["applied"].get(dimension) or {}).get(key)
            if self.enough(found) and isinstance(used, (int, float)):
                return float(used), key, found
        return None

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
    return in_roles(settings.form.roles, role)


def learned_values(settings: Settings, context: dict[str, str], now: datetime | None = None) -> dict[str, float]:
    """What of the form counts now, for the prompt, the cap and the gate alike: nothing while it is off; else each
    dimension's value by `form_source`. What was learned does not count while a failed sycophancy check paused it, or on a
    day the comparison keeps fixed (form_compare.py); the person's own value does."""
    if not settings.form.on:
        return {}
    learned = not learned_form_paused(settings) and not fixed_now(settings, now or datetime.now().astimezone())
    said = {r["id"]: r for r in Profile(settings).rows() if r["source"] == "person"}
    store = FormStore(settings)
    out: dict[str, float] = {}
    for dim in settings.form.dimensions:
        _, value = form_source(store, said, dim, context, now, learned)
        if value is not None:
            out[dim.id] = value
    return out


def form_source(store: FormStore, said: dict[str, dict[str, Any]], dim: FormDimension, context: dict[str, str], now: datetime | None = None, learned: bool = True) -> tuple[str | None, float | None]:
    """The one rule for where [dim]'s value comes from now, and the value: the person's slider (`person`), unless the
    profile preference that says the same thing ([said], the person's profile rows by id) was set by them later
    (`profile`, with no value: the profile says it); else what was learned and applied (`learned`, when [learned]);
    else nothing. The prompt, the cap, the gate and "Lo que sé de ti" all go through here."""
    mine = store.person(dim.id)
    profile = said.get(dim.profile) if dim.profile else None
    if mine is not None and (profile is None or newer(mine.get("changed"), profile.get("changed"))):
        return "person", float(mine["value"])
    if profile is not None:
        return "profile", None
    found = store.in_use(dim.id, context, now) if learned else None
    return ("learned", found[0]) if found is not None else (None, None)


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
    """Everything a prompt says about the person: the profile, then the learned form, then the accepted notes on how to
    talk to them (talk_notes.py). Every prompt that says who the person is goes through here."""
    return "\n\n".join(p for p in (profile_prompt(settings, role), form_prompt(settings, role), notes_prompt(settings, role)) if p)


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
