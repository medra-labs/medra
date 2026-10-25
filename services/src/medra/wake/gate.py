"""The gate: the one place that decides whether an agent wakes or a notice goes out (docs/DECISIONS.md, "The gate").

Every kind of decision goes through `Gate.decide`: a routine's slot, an event on the server, a routine's fixed steps, a routine woken by hand, the
morning summary, learning's consolidation, each conversation digest, the note proposals made from it, the sycophancy check and every notice. Today the gate has one layer, the rules that were spread over
the waker and the notice book (`RULES`, in the order they always ran), so what it decides is what was decided before.

Each decision is written to a log, one JSON line per decision in one file per day, with the features known at that moment
(`FEATURES_VERSION`, a fixed schema that no setting changes). What came of it is added later to the same file as lines with
the same id: what the run produced, what the person did, and finally a settled label. A model trained on these rows comes
later; this step only keeps them.
"""

import json
import secrets
from collections.abc import Callable
from dataclasses import dataclass, field
from datetime import datetime, timedelta
from enum import StrEnum
from pathlib import Path
from typing import Any

from medra.plural import plural
from medra.atomic import append_line, write_atomic
from medra.schedule import missed
from medra.settings import Settings
from medra.wake.model import WakeModel

# The schema of the features each decision keeps. A change to what is computed, or how, is a new version.
FEATURES_VERSION = 1
# How many of the agent's earlier outcomes a decision keeps as `history` (part of the schema, not a setting).
HISTORY = 5


class Kind(StrEnum):
    """What is being decided."""

    ROUTINE_TIME = "routine_time"  # a routine's slot came
    ROUTINE_EVENT = "routine_event"  # an event on the server reached a routine that listens to it
    ROUTINE_MANUAL = "routine_manual"  # the person woke a routine by hand
    ROUTINE_STEPS = "routine_steps"  # a slot or an event of a routine with fixed steps (medra/steps.py): no daily cap
    MORNING = "morning"  # the morning summary, an offer the person took
    LEARNING = "learning"  # learning's nightly consolidation, an offer the person took
    NOTICE = "notice"  # a notification to the person's phone
    DIGEST = "digest"  # a conversation summed up at night (memory/digest.py), an offer the person took
    PROPOSAL = "proposal"  # changes to the notes proposed from a summary at night (memory/proposals.py)
    SYCOPHANCY = "sycophancy"  # the sycophancy check, due every few weeks or asked by hand (medra/sycophancy.py)


class Because(StrEnum):
    """Why it was considered at all."""

    SCHEDULE = "schedule"
    EVENT = "event"
    SIGNAL = "signal"  # something the phone sent (no kind uses it yet)
    HAND = "hand"
    APP = "app"  # an app's part ran a routine by hand (medra.routines.run): the person tapped it there
    AGENT = "agent"  # an agent called notify
    QUESTION = "question"  # a question or a phone action waits for the person


# The wake triggers that are the person asking (a tap on the routine, or on an app's button that runs it,
# medra.routines.run): they never count towards an agent's wakes of the day.
BY_PERSON = ("manual", "app")


class Rule(StrEnum):
    """Which rule decided. `allowed` and `by_hand` let it through; every other one holds it."""

    ALLOWED = "allowed"
    BY_HAND = "by_hand"
    OFF = "off"
    NO_AGENT = "no_agent"
    NOT_GRANTED = "not_granted"
    MUTED = "muted"
    QUIET = "quiet"
    COOLDOWN = "cooldown"
    MISSED = "missed"
    AGENT_PAUSED = "agent_paused"
    CAP = "cap"
    STILL_RUNNING = "still_running"
    INTERRUPT = "interrupt"  # the learned form says the person prefers fewer interruptions now (medra/form.py)
    GUARD = "guard"  # one of the routine's checks (only_if, wake/facts.py) did not hold
    UNKNOWN = "unknown"  # a fact the routine checks could not be read: it does not guess
    MISSING = "missing"  # something the routine needs went missing (wake/admit.py): it waits, then pauses itself


class Then(StrEnum):
    """What happens after the decision, as each place always did it."""

    GO = "go"  # it wakes, or the notice is sent
    SKIP = "skip"  # it does not, and the wake log or the notice log says why
    HOLD = "hold"  # a slot left due: it is decided again when it can run (quiet hours)
    DROP = "drop"  # it does not, and only the decision log says so (an event in a cooldown, an old morning slot)


@dataclass(frozen=True)
class Facts:
    """What the rules look at. Each place fills what its kind needs; the rest keeps its default."""

    enabled: bool = True
    quiet: bool = False
    quiet_hours: str | None = None
    cooling: bool = False
    missed: bool = False
    active: bool = True
    count_today: int = 0
    cap: int = 0
    running: bool = False
    has_agent: bool = True
    granted: bool = True
    muted: bool = False
    # The learned form's interrupt dimension says to hold a notice now (form.holds_notice). Only notices read it.
    interrupt: bool = False
    # What the routine's checks said, read only once every other rule let it through (wake/facts.py): None when they
    # hold or it has none, `held` or `unknown` otherwise. Last, so a check never costs a read the rules would not need.
    guard: str | None = None
    # Something the routine needs (wake/admit.py, NEEDS) is not there now. Before its checks: a check is not read for it.
    missing: bool = False


@dataclass(frozen=True)
class Verdict:
    go: bool
    rule: Rule
    then: Then
    id: str | None = None  # the decision's id in the log, when it was written


Check = Callable[[Facts], bool]
# The rules of each kind, in order: the first whose check holds decides, with what happens then. None of them holding is
# `allowed` (or `by_hand` for a routine woken by hand).
RULES: dict[Kind, list[tuple[Rule, Check, Then]]] = {
    Kind.ROUTINE_TIME: [
        (Rule.QUIET, lambda f: f.quiet, Then.HOLD),
        (Rule.MISSED, lambda f: f.missed, Then.SKIP),
        (Rule.OFF, lambda f: not f.enabled, Then.SKIP),
        (Rule.AGENT_PAUSED, lambda f: not f.active, Then.SKIP),
        (Rule.CAP, lambda f: bool(f.cap) and f.count_today >= f.cap, Then.SKIP),
        (Rule.STILL_RUNNING, lambda f: f.running, Then.SKIP),
        (Rule.MISSING, lambda f: f.missing, Then.SKIP),
        (Rule.GUARD, lambda f: f.guard == "held", Then.SKIP),
        (Rule.UNKNOWN, lambda f: f.guard == "unknown", Then.SKIP),
    ],
    Kind.ROUTINE_EVENT: [
        (Rule.OFF, lambda f: not f.enabled, Then.DROP),
        (Rule.COOLDOWN, lambda f: f.cooling, Then.DROP),
        (Rule.QUIET, lambda f: f.quiet, Then.SKIP),
        (Rule.AGENT_PAUSED, lambda f: not f.active, Then.SKIP),
        (Rule.CAP, lambda f: bool(f.cap) and f.count_today >= f.cap, Then.SKIP),
        (Rule.STILL_RUNNING, lambda f: f.running, Then.SKIP),
        (Rule.MISSING, lambda f: f.missing, Then.SKIP),
        (Rule.GUARD, lambda f: f.guard == "held", Then.SKIP),
        (Rule.UNKNOWN, lambda f: f.guard == "unknown", Then.SKIP),
    ],
    # Fixed steps keep no daily cap: an alarm is not one wake too many. Quiet hours hold its slot unless the routine says
    # `quiet: ignore` (the waker then says the facts are not quiet), and its catch-up window is short (medra/schedule.py).
    Kind.ROUTINE_STEPS: [
        (Rule.OFF, lambda f: not f.enabled, Then.SKIP),
        (Rule.COOLDOWN, lambda f: f.cooling, Then.DROP),
        (Rule.QUIET, lambda f: f.quiet, Then.HOLD),
        (Rule.MISSED, lambda f: f.missed, Then.SKIP),
        (Rule.AGENT_PAUSED, lambda f: not f.active, Then.SKIP),
        (Rule.STILL_RUNNING, lambda f: f.running, Then.SKIP),
        (Rule.MISSING, lambda f: f.missing, Then.SKIP),
        (Rule.GUARD, lambda f: f.guard == "held", Then.SKIP),
        (Rule.UNKNOWN, lambda f: f.guard == "unknown", Then.SKIP),
    ],
    Kind.ROUTINE_MANUAL: [
        (Rule.AGENT_PAUSED, lambda f: not f.active, Then.SKIP),
        (Rule.STILL_RUNNING, lambda f: f.running, Then.SKIP),
    ],
    Kind.MORNING: [
        (Rule.MISSED, lambda f: f.missed, Then.DROP),
    ],
    Kind.LEARNING: [
        (Rule.MISSED, lambda f: f.missed, Then.SKIP),
    ],
    Kind.DIGEST: [
        (Rule.OFF, lambda f: not f.enabled, Then.SKIP),
        (Rule.CAP, lambda f: bool(f.cap) and f.count_today >= f.cap, Then.SKIP),
    ],
    Kind.PROPOSAL: [
        (Rule.OFF, lambda f: not f.enabled, Then.SKIP),
        (Rule.CAP, lambda f: bool(f.cap) and f.count_today >= f.cap, Then.SKIP),
    ],
    Kind.SYCOPHANCY: [
        (Rule.MISSED, lambda f: f.missed, Then.SKIP),
        (Rule.OFF, lambda f: not f.enabled, Then.SKIP),
    ],
    Kind.NOTICE: [
        (Rule.OFF, lambda f: not f.enabled, Then.SKIP),
        (Rule.NO_AGENT, lambda f: not f.has_agent, Then.SKIP),
        (Rule.NOT_GRANTED, lambda f: not f.granted, Then.SKIP),
        (Rule.MUTED, lambda f: f.muted, Then.SKIP),
        (Rule.QUIET, lambda f: f.quiet, Then.SKIP),
        (Rule.CAP, lambda f: bool(f.cap) and f.count_today >= f.cap, Then.SKIP),
        # Last: the learned form can only hold a notice every other rule let through, never send one.
        (Rule.INTERRUPT, lambda f: f.interrupt, Then.SKIP),
    ],
}


def rules(kind: Kind, facts: Facts, by_hand: bool = False) -> Verdict:
    """The first layer: today's rules for [kind], in their order. [by_hand] is the person asking (a routine woken by hand,
    the morning summary or learning made from the phone): what lets it through is then `by_hand`."""
    for rule, check, then in RULES[kind]:
        if check(facts):
            return Verdict(False, rule, then)
    return Verdict(True, Rule.BY_HAND if by_hand or kind is Kind.ROUTINE_MANUAL else Rule.ALLOWED, Then.GO)


# --- outcomes ------------------------------------------------------------------------------------------------------------

# What a run produced, and what the person did about it.
PRODUCED = ("changed", "note", "proposal", "notice", "card")
PERSON = ("accepted", "replied", "opened", "seen", "dismissed", "muted", "shown")
# The label a settled decision gets, from best to worst for "it was worth waking for".
LABELS = ("acted", "opened", "seen", "dismissed", "muted", "produced", "nothing", "pending", "not_run")


def label_of(went: bool, ran: bool, produced: list[str], person: list[str], settled: bool) -> str:
    """One label for a decision: what the person did wins, then what the run produced, then nothing (once the outcome
    window is over). A decision that did not go, or a wake whose run never started, is `not_run`."""
    if not went or not ran:
        return "not_run"
    if "accepted" in person or "replied" in person:
        return "acted"
    for what in ("opened", "seen", "dismissed", "muted"):
        if what in person:
            return what
    if not settled:
        return "pending"
    return "produced" if produced else "nothing"


# --- the log -------------------------------------------------------------------------------------------------------------


def day_of(decision_id: str) -> str | None:
    """The day a decision was made, from its id (`g<YYYYMMDD>-<hex>`)."""
    if len(decision_id) < 10 or not decision_id.startswith("g") or not decision_id[1:9].isdigit():
        return None
    return f"{decision_id[1:5]}-{decision_id[5:7]}-{decision_id[7:9]}"


class DecisionLog:
    """`gate.dir/decisions-<day>.jsonl`, append-only. A later line with the same id adds to the decision: `produced` and
    `person` lines add to their lists, an `outcome` line settles it."""

    def __init__(self, folder: Path):
        self.folder = folder

    def file(self, day: str) -> Path:
        return self.folder / f"decisions-{day}.jsonl"

    def days(self) -> list[str]:
        if not self.folder.exists():
            return []
        return sorted(f.stem.removeprefix("decisions-") for f in self.folder.glob("decisions-*.jsonl"))

    def append(self, day: str, row: dict[str, Any]) -> None:
        append_line(self.file(day), json.dumps(row, ensure_ascii=False))

    def day(self, day: str) -> dict[str, dict[str, Any]]:
        """Every decision of [day] by id, merged, in the order they were made."""
        out: dict[str, dict[str, Any]] = {}
        path = self.file(day)
        if not path.exists():
            return out
        for line in path.read_text().splitlines():
            try:
                row = json.loads(line)
            except json.JSONDecodeError:
                continue
            if not isinstance(row, dict) or not isinstance(row.get("id"), str):
                continue
            kept = out.setdefault(row["id"], {"produced": [], "person": []})
            for key in ("produced", "person"):
                for item in row.pop(key, None) or []:
                    if item not in kept[key]:
                        kept[key].append(item)
            kept.update(row)
        return {k: v for k, v in out.items() if "at" in v}

    def get(self, decision_id: str) -> dict[str, Any] | None:
        day = day_of(decision_id)
        return self.day(day).get(decision_id) if day else None

    def many(self, ids: list[str]) -> dict[str, dict[str, Any]]:
        """The decisions with [ids], reading each day's file once."""
        out: dict[str, dict[str, Any]] = {}
        by_day: dict[str, set[str]] = {}
        for decision_id in ids:
            day = day_of(decision_id)
            if day:
                by_day.setdefault(day, set()).add(decision_id)
        for day, wanted in by_day.items():
            out.update({k: v for k, v in self.day(day).items() if k in wanted})
        return out

    def since(self, first: str) -> list[dict[str, Any]]:
        """Every decision from the day [first] on, oldest first."""
        return [row for day in self.days() if day >= first for row in self.day(day).values()]

    def add(self, decision_id: str, **lines: Any) -> bool:
        day = day_of(decision_id)
        if not day or not self.file(day).exists():
            return False
        self.append(day, {"id": decision_id, **lines})
        return True

    def sweep(self, before: str) -> int:
        gone = 0
        for day in self.days():
            if day < before:
                self.file(day).unlink(missing_ok=True)
                gone += 1
        return gone


@dataclass
class Gate:
    """Decides through the rules and logs each decision with its features. What it reads to compute features and outcomes
    is given by whoever has it (the server wires them); missing ones leave their features empty."""

    settings: Settings
    now: Callable[[], datetime]
    wakes: Callable[[], list[dict[str, Any]]] | None = None  # the wake log, newest first
    notices: Callable[[], list[dict[str, Any]]] | None = None  # the notice log, newest first
    signals: Any = None  # learning's SignalStore
    runs: Any = None  # the runs, for what a woken run did and what the person answered
    seen: Any = None  # the home's away block's Seen, for what the person opened
    writes: Callable[[str], bool] = lambda tool: False  # whether a tool changes something
    # Told what the person did about a decision (its row and what), for the learned form (form.FormStore.heard_notice).
    heard: Callable[[dict[str, Any], str], Any] | None = None
    _quiet_for: dict[tuple[str, str], tuple[str, str]] = field(default_factory=dict)
    _settled_at: datetime | None = None

    def __post_init__(self) -> None:
        self.log = DecisionLog(self.settings.gate.dir)
        self.model = WakeModel(self.settings, lambda: self.log.since(""))

    # --- deciding --------------------------------------------------------------------------------------------------------

    def decide(
        self,
        kind: Kind,
        facts: Facts,
        *,
        agent: str | None,
        subject: str,
        because: Because,
        by_hand: bool = False,
        occasion: str | None = None,
        context: dict[str, Any] | None = None,
    ) -> Verdict:
        """Decides [kind] for [agent] by the rules and writes the decision to the log. [subject] is what it is about (a
        routine's id, `morning`, `learning`, `notice`). A decision that holds or drops for the same [occasion] (a slot in
        quiet hours, an event inside a cooldown) as the last one of its subject is logged once, not every time it is looked
        at again."""
        verdict = rules(kind, facts, by_hand)
        if not self.settings.gate.log:
            return verdict
        if occasion is not None and verdict.then in (Then.HOLD, Then.DROP):
            key = (str(kind), subject)
            if self._quiet_for.get(key) == (occasion, str(verdict.rule)):
                return verdict
            self._quiet_for[key] = (occasion, str(verdict.rule))
        now = self.now()
        decision_id = f"g{now.strftime('%Y%m%d')}-{secrets.token_hex(5)}"
        row = {
            "id": decision_id,
            "v": FEATURES_VERSION,
            "at": now.isoformat(timespec="seconds"),
            "kind": str(kind),
            "agent": agent,
            "subject": subject,
            "because": str(because),
            "layer": "rules",
            "rule": str(verdict.rule),
            "decision": str(verdict.then),
            "facts": {"quiet_hours": facts.quiet_hours, "cap": facts.cap, "count_today": facts.count_today},
            "context": {k: v for k, v in (context or {}).items() if v is not None},
            "features": self.features(agent, now),
        }
        try:
            # The wake model in shadow (wake/model.py): its guess goes in the log and nowhere else.
            shadow = self.model.shadow(str(kind), row["features"])
        except Exception:
            shadow = None
        if shadow is not None:
            row["shadow_p"] = shadow
        try:
            self.log.append(now.date().isoformat(), row)
        except OSError:
            return verdict  # the log must never stop a wake or a notice
        return Verdict(verdict.go, verdict.rule, verdict.then, decision_id)

    # --- features (schema version 1) -------------------------------------------------------------------------------------

    def features(self, agent: str | None, now: datetime) -> dict[str, Any]:
        """What is known at [now], cheap to compute. Missing is null. See services/README.md, "The gate", for the schema."""
        wakes = self._rows(self.wakes)
        mine = [r for r in wakes if r.get("agent") == agent and r.get("outcome") != "skipped"]
        last = next((parse(r.get("at")) for r in mine if parse(r.get("at"))), None)
        today = now.date().isoformat()
        notices = [r for r in self._rows(self.notices) if r.get("agent") == agent and r.get("outcome") == "sent"]
        last_notice = next((parse(r.get("at")) for r in notices if parse(r.get("at"))), None)
        out: dict[str, Any] = {
            "hour": now.hour,
            "weekday": now.weekday(),
            "minutes_since_wake": minutes_between(last, now),
            "wakes_today": sum(1 for r in mine if str(r.get("at", "")).startswith(today) and (r.get("trigger") or {}).get("kind") not in BY_PERSON),
            "minutes_since_notice": minutes_between(last_notice, now),
            "notices_today": sum(1 for r in notices if str(r.get("at", "")).startswith(today)),
            "screen": None,
            "screen_minutes": None,
            "place": None,
            "place_minutes": None,
            "history": self.history(agent, now),
        }
        out.update(self._signals(now))
        return out

    def _rows(self, source: Callable[[], list[dict[str, Any]]] | None) -> list[dict[str, Any]]:
        if source is None:
            return []
        try:
            return source()
        except Exception:
            return []

    def _signals(self, now: datetime) -> dict[str, Any]:
        """The person's last screen state and place, only while the learning signals they come from are on."""
        out: dict[str, Any] = {}
        store = self.signals
        if store is None or not self.settings.learning.enabled:
            return out
        since = now.date() - timedelta(days=1)
        try:
            if store.kind_on("screen"):
                screens = [s for s in store.read("screen", since) if parse(s.get("at")) and parse(s.get("at")) <= now]
                if screens:
                    out["screen"] = screens[-1].get("state")
                    out["screen_minutes"] = minutes_between(parse(screens[-1].get("at")), now)
            if store.kind_on("location"):
                visits = [v for v in store.read("location", since) if parse(v.get("start")) and parse(v.get("start")) <= now]
                if visits:
                    out["place"] = visits[-1].get("label") or visits[-1].get("place")
                    out["place_minutes"] = minutes_between(parse(visits[-1].get("end")), now)
        except Exception:
            return {}
        return out

    def history(self, agent: str | None, now: datetime) -> list[str]:
        """The labels of [agent]'s last decisions that went, newest first: settled ones as settled, the rest `pending`."""
        out: list[str] = []
        first = (now.date() - timedelta(days=self.settings.gate.keep_days)).isoformat()
        for day in reversed(self.log.days()):
            if day < first or len(out) >= HISTORY:
                break
            for row in reversed(list(self.log.day(day).values())):
                if row.get("agent") == agent and row.get("decision") == Then.GO:
                    out.append((row.get("outcome") or {}).get("label") or "pending")
                    if len(out) >= HISTORY:
                        break
        return out

    # --- outcomes --------------------------------------------------------------------------------------------------------

    def produced(self, decision_id: str | None, what: str) -> None:
        """A woken run produced [what] (`PRODUCED`) while it ran."""
        if decision_id and what in PRODUCED and self.settings.gate.log:
            try:
                self.log.add(decision_id, produced=[what])
            except OSError:
                pass

    def person(self, decision_id: str | None, what: str, at: str | None = None, via: str | None = None) -> bool:
        """The person did [what] (`PERSON`) about a decision's wake or notice."""
        if not decision_id or what not in PERSON or not self.settings.gate.log:
            return False
        try:
            added = self.log.add(decision_id, person=[what], **({"person_at": {what: at}} if at else {}), **({"via": via} if via else {}))
        except OSError:
            return False
        if added and self.heard is not None:
            try:
                row = self.log.get(decision_id)
                if row is not None:
                    self.heard(row, what)
            except Exception:
                pass  # what learns from it must never lose what the person did
        return added

    def outcome(self, decision: dict[str, Any], wake: dict[str, Any] | None = None, notice: dict[str, Any] | None = None, now: datetime | None = None) -> dict[str, Any]:
        """What came of [decision] as far as the server can tell now: what it produced, what the person did and a label.
        [wake] is its row in the wake log, [notice] its row in the notice log."""
        if decision.get("outcome"):
            return decision["outcome"]
        now = now or self.now()
        at = parse(decision.get("at"))
        settled = bool(at) and now - at >= timedelta(hours=self.settings.gate.outcome_hours)
        produced = list(decision.get("produced") or [])
        person = list(decision.get("person") or [])
        went = decision.get("decision") == Then.GO
        ran = went
        if went and decision.get("kind") == Kind.NOTICE:
            produced = add(produced, "notice")
            if notice and notice.get("delivered"):
                person = add(person, "shown")
        elif went and wake is not None:
            ran = wake.get("outcome") != "skipped"
            if wake.get("routine") == "morning":
                produced = add(produced, "card") if wake.get("outcome") == "done" else produced
                produced = add(produced, "notice") if wake.get("notice") == "sent" else produced
            elif wake.get("routine") == "learning":
                produced = add(produced, "note") if wake.get("outcome") == "done" else produced
            else:
                did, said = self._run(wake)
                produced = merge(produced, did)
                person = merge(person, said)
        return {"label": label_of(went, ran, produced, person, settled), "produced": produced, "person": person, "settled": settled}

    def _run(self, wake: dict[str, Any]) -> tuple[list[str], list[str]]:
        """What a woken run produced and what the person did in its conversation, from the run's events and what they
        opened."""
        produced: list[str] = []
        person: list[str] = []
        conversation, run = wake.get("conversation") or "", wake.get("run")
        if self.runs is not None and conversation and run:
            try:
                events = self.runs.events(conversation)
            except Exception:
                events = []
            woken_runs = {r.get("run") for r in self._rows(self.wakes) if r.get("conversation") == conversation and r.get("run")}
            for e in events:
                kind = e.get("type")
                if e.get("run") == run:
                    data = loads(e.get("text"))
                    if kind == "step" and data.get("tool") and data.get("tool") != "notify" and self.writes(str(data["tool"])):
                        produced = add(produced, "changed")
                    elif kind in ("app", "card") and data.get("action") in ("made", "changed", "logged"):
                        produced = add(produced, "changed")
                    elif kind in ("ask", "offer"):
                        produced = add(produced, "proposal")
                    elif kind == "answered" and not data.get("expired"):
                        person = add(person, "accepted" if data.get("allow") else "dismissed")
                elif kind == "message" and e.get("run") not in woken_runs and str(e.get("at", "")) > str(wake.get("at", "")):
                    person = add(person, "replied")
        for notice in self._rows(self.notices):
            if run and notice.get("run") == run and notice.get("outcome") == "sent":
                produced = add(produced, "notice")
                found = self.log.get(str(notice.get("decision") or ""))
                for what in (found or {}).get("person") or []:
                    if what in ("opened", "dismissed", "muted"):
                        person = add(person, what)
        if self.seen is not None:
            try:
                data = self.seen._read()
            except Exception:
                data = {"ids": [], "conversations": {}}
            if conversation and str(data["conversations"].get(conversation, "")) >= str(wake.get("at", "~")):
                person = add(person, "opened")
            if wake.get("id") in data["ids"]:
                person = add(person, "seen")
        return produced, person

    def settle(self, force: bool = False) -> int:
        """Writes the settled outcome of every decision past `gate.outcome_hours`, at most every `gate.settle_every_minutes`
        (or now, with [force]), and deletes the days older than `gate.keep_days`. Returns how many it settled."""
        now = self.now()
        g = self.settings.gate
        if not g.log:
            return 0
        if not force and self._settled_at is not None and now - self._settled_at < timedelta(minutes=g.settle_every_minutes):
            return 0
        self._settled_at = now
        self.log.sweep((now.date() - timedelta(days=g.keep_days)).isoformat())
        state = self._state()
        through = state.get("settled_through") or ""
        wakes = {r.get("decision"): r for r in self._rows(self.wakes) if r.get("decision")}
        notices = {r.get("decision"): r for r in self._rows(self.notices) if r.get("decision")}
        count = 0
        last_full = through
        contiguous = True
        for day in self.log.days():
            if day <= through:
                continue
            open_left = False
            for row in self.log.day(day).values():
                if row.get("outcome"):
                    continue
                result = self.outcome(row, wakes.get(row["id"]), notices.get(row["id"]), now)
                if not result["settled"]:
                    open_left = True
                    continue
                self.log.append(day, {"id": row["id"], "outcome": {**result, "at": now.isoformat(timespec="seconds")}})
                count += 1
            # A day is settled through once it and every day before it have nothing left open: it is not read again.
            contiguous = contiguous and not open_left and day < now.date().isoformat()
            if contiguous:
                last_full = day
        if last_full != through:
            self._save_state({**state, "settled_through": last_full})
        return count

    def fit_model(self, force: bool = False) -> dict[str, Any] | None:
        """Fits the wake model once a day at `gate.model.fit_at` (or now, with [force]) while it is not off. Returns its
        report, or None when it was not its time."""
        now = self.now()
        state = self._state()
        slot = None if force else self.model.slot(now, state.get("model_fitted"))
        if self.settings.gate.model.mode == "off" or not (force or slot is not None):
            return None
        # Marked before it runs: a fit that fails, or a restart in the middle, does not fit again for the same night.
        self._save_state({**state, "model_fitted": (slot or now).date().isoformat()})
        if slot is not None and missed(self.settings, "wake_model", now, slot):
            # The server was down past the catch-up window (medra/schedule.py): tonight's fit comes as usual.
            return None
        return self.model.fit(now)

    def _state(self) -> dict[str, Any]:
        try:
            found = json.loads((self.settings.gate.dir / "state.json").read_text())
        except (OSError, json.JSONDecodeError):
            return {}
        return found if isinstance(found, dict) else {}

    def _save_state(self, state: dict[str, Any]) -> None:
        write_atomic(self.settings.gate.dir / "state.json", json.dumps(state, indent=2))

    # --- reading ---------------------------------------------------------------------------------------------------------

    def rows(self, days: int, agent: str | None = None, kind: str | None = None) -> list[dict[str, Any]]:
        """The decisions of the last [days] days, newest first, each with its outcome as far as it is known."""
        first = (self.now().date() - timedelta(days=max(days, 1) - 1)).isoformat()
        wakes = {r.get("decision"): r for r in self._rows(self.wakes) if r.get("decision")}
        notices = {r.get("decision"): r for r in self._rows(self.notices) if r.get("decision")}
        out = []
        for row in reversed(self.log.since(first)):
            if (agent and row.get("agent") != agent) or (kind and row.get("kind") != kind):
                continue
            out.append({**row, "outcome": self.outcome(row, wakes.get(row["id"]), notices.get(row["id"]))})
        return out

    def stats(self, days: int, bucket: int) -> dict[str, Any]:
        """Counts for learning later: by agent, by hour bucket, by kind, by rule, and by outcome. Outcomes are the settled
        labels; a decision not settled yet counts as `pending`."""
        first = (self.now().date() - timedelta(days=max(days, 1) - 1)).isoformat()
        rows = self.log.since(first)
        bucket = max(1, min(bucket, 24))

        def empty() -> dict[str, Any]:
            return {"considered": 0, "went": 0, "rules": {}, "outcomes": {}}

        def count(into: dict[str, Any], row: dict[str, Any], label: str | None) -> None:
            into["considered"] += 1
            into["went"] += 1 if row.get("decision") == Then.GO else 0
            into["rules"][row.get("rule")] = into["rules"].get(row.get("rule"), 0) + 1
            if label:
                into["outcomes"][label] = into["outcomes"].get(label, 0) + 1

        total = empty()
        by_agent: dict[str, dict[str, Any]] = {}
        by_kind: dict[str, dict[str, Any]] = {}
        by_hour: dict[str, dict[str, Any]] = {}
        for row in rows:
            label = (row.get("outcome") or {}).get("label") or ("pending" if row.get("decision") == Then.GO else "not_run")
            hour = (row.get("features") or {}).get("hour")
            start = (int(hour) // bucket) * bucket if isinstance(hour, int) else None
            name = f"{start:02d}-{min(start + bucket, 24):02d}" if start is not None else "unknown"
            count(total, row, label)
            count(by_agent.setdefault(str(row.get("agent")), empty()), row, label)
            count(by_kind.setdefault(str(row.get("kind")), empty()), row, label)
            count(by_hour.setdefault(name, empty()), row, label)
        return {
            "schema": FEATURES_VERSION,
            "days": days,
            "since": first,
            "hour_bucket": bucket,
            "total": total,
            "by_agent": by_agent,
            "by_kind": by_kind,
            "by_hour": dict(sorted(by_hour.items())),
        }

    # --- saying why ------------------------------------------------------------------------------------------------------

    def explain(self, decision: dict[str, Any], language: str | None, wake: dict[str, Any] | None = None, notice: dict[str, Any] | None = None) -> dict[str, Any]:
        """Why it woke (or did not), as data and in the person's words in [language]: what made it be considered, the rule
        that decided, and what was known then."""
        code = (language or self.settings.language or "en").split("-")[0].lower()
        words = {**self.settings.gate.words.get("en", {}), **self.settings.gate.words.get(code, {})}
        features = decision.get("features") or {}
        context = decision.get("context") or {}
        facts = decision.get("facts") or {}
        because = str(decision.get("because"))
        event = words.get(f"event.{context.get('event')}", str(context.get("event") or ""))
        slot = str(context.get("slot") or "")[11:16]
        considered = words.get(f"because.{because}", because).format(slot=slot, event=event)
        rule = str(decision.get("rule"))
        ruled = words.get(f"rule.{rule}", rule).format(quiet_hours=facts.get("quiet_hours") or "", cap=facts.get("cap") or "")
        known: list[str] = []
        at = parse(decision.get("at"))
        if at is not None:
            weekdays = words.get("weekdays", "").split(",")
            weekday = weekdays[at.weekday()] if len(weekdays) == 7 else str(at.weekday())
            known.append(words["feature.when"].format(weekday=weekday, time=at.strftime("%H:%M")))
        since = features.get("minutes_since_wake")
        if since is None:
            known.append(words["feature.first"])
        elif since < 120:
            known.append(words["feature.since_minutes"].format(minutes=since))
        else:
            known.append(words["feature.since_hours"].format(hours=round(since / 60)))
        if features.get("wakes_today"):
            known.append(plural(words["feature.today"], {"count": features["wakes_today"]}).format(count=features["wakes_today"]))
        if features.get("screen") in ("on", "off") and features.get("screen_minutes") is not None:
            known.append(words[f"feature.screen.{features['screen']}"].format(minutes=features["screen_minutes"]))
        if features.get("place"):
            known.append(words["feature.place"].format(place=features["place"]))
        if features.get("history"):
            labels = words.get("and", ", ").join(words.get(f"label.{h}", h) for h in features["history"])
            known.append(words["feature.history"].format(labels=labels))
        outcome = self.outcome(decision, wake, notice)
        return {
            "decision": decision.get("id"),
            "kind": decision.get("kind"),
            "because": because,
            "layer": decision.get("layer"),
            "rule": rule,
            "went": decision.get("decision") == Then.GO,
            "features": features,
            "outcome": outcome,
            "says": {
                "because": considered,
                "rule": ruled,
                "decision": words.get(f"decision.{decision.get('decision')}", ""),
                "known": known,
                "outcome": words.get(f"label.{outcome['label']}", outcome["label"]),
            },
        }


def parse(text: Any) -> datetime | None:
    try:
        return datetime.fromisoformat(str(text)) if text else None
    except ValueError:
        return None


def minutes_between(earlier: datetime | None, now: datetime) -> int | None:
    if earlier is None:
        return None
    try:
        return max(0, int((now - earlier).total_seconds() // 60))
    except TypeError:  # one of them has no time zone
        return None


def loads(text: Any) -> dict[str, Any]:
    try:
        found = json.loads(text) if isinstance(text, str) else {}
    except json.JSONDecodeError:
        return {}
    return found if isinstance(found, dict) else {}


def add(items: list[str], what: str) -> list[str]:
    return items if what in items else [*items, what]


def merge(items: list[str], more: list[str]) -> list[str]:
    for what in more:
        items = add(items, what)
    return items
