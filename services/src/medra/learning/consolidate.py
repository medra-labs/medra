"""The daily consolidation, and what the rest of Medra reads from what was learned.

`Learner.runs` is the one rule for every learner: the person turned it on and allowed every signal it reads. Nothing
learns by itself. Once a day at `learning.consolidate_at` (and on POST /learning/consolidate) the learners that run read
their signals, the facts are brought up to date, old days of signals are deleted, and the note of facts is written again.
Each run is a line in the wake log, like a routine's. With `memory_digest.on`, the same run then sums up each finished
conversation (memory/digest.py), and it is due even when no learner runs.

`morning_lines` gives a routine's sleep read (wake/reads.py) last night's sleep, only when the sleep learner runs; and
`summary` sums up the facts and the signals for the adviser (the learning_read tool), with the day cut into segments (segments.py) and
tomorrow's proposed alarm for its night review, and how the sleep rule and its shadow model (sleep_hmm.py) agree.
`visits_ended`, run when points arrive, says each visit that just ended as a `visit_ended` event (visit_events.py),
which wakes only the routines set to listen to it.
"""

import asyncio
import logging
from collections import Counter
from collections.abc import Awaitable, Callable
from datetime import date, datetime, timedelta
from typing import Any

from medra.learning.coverage import Coverage, Span, overlap
from medra.learning.facts import FactBook, hours_text
from medra.learning.inferred import InferredStore
from medra.learning.kinds import KINDS
from medra.learning.learners import SLEEP_MODEL, app_habits, at, clock, day_shape, last_night, minutes, night_rows, night_window, nights, parse_clock, routines, sleep_window
from medra.learning.naming import NAME_MODEL, build_provider, name_places
from medra.learning.segments import REFINED_MODEL, SEGMENT_MODEL, SOURCES, Labeller, cut, day_span, from_calendar, from_nights, from_screen, from_visits, place_labels, refine_rows
from medra.learning.segments import lines as segment_text
from medra.learning.sleep_hmm import HMM_MODEL, Window, compare, hmm_rows, home_places, visit_spans
from medra.learning.sleep_hmm import lines as sleep_comparison_text
from medra.learning.store import LEARNERS, SignalStore
from medra.learning.visit_events import new_visits, stays_as_rows
from medra.learning.visits import VISIT_MODEL, find, visits_for_routines
from medra.memory.book import MemoryBook
from medra.schedule import latest_slot, missed
from medra.settings import Settings
from medra.wake.gate import Because, Facts, Kind, rules

log = logging.getLogger("medra")

# The signals each learner reads. A learner runs only with every one of them allowed.
LEARNER_SIGNALS: dict[str, tuple[str, ...]] = {"sleep": ("screen",), "routines": ("location",), "apps": ("app_use",), "day": ("screen",)}
WEEKDAYS = ["Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"]


class Learner:
    def __init__(
        self,
        settings: Settings,
        store: SignalStore,
        facts: FactBook,
        memory: MemoryBook,
        now: Callable[[], datetime] | None = None,
        log_wake: Callable[[dict[str, Any]], None] | None = None,
        gate: Any = None,
    ):
        self.settings = settings
        self.store = store
        self.facts = facts
        self.memory = memory
        self.now = now or (lambda: datetime.now().astimezone())
        self.log_wake = log_wake or (lambda row: None)
        self.gate = gate  # wake/gate.py; the server gives the waker's, so the consolidation is decided and logged there
        self.digests: Any = None  # memory/digest.py; the server gives it, and each night sums up the conversations after the learners
        self.proposals: Any = None  # memory/proposals.py; after the summaries, changes to the notes proposed to the person
        self.sycophancy: Any = None  # medra/sycophancy.py; the server gives it, and its last result is in the summary
        self.notifications: Any = None  # wake/router.py; the server gives it, and notifications that arrive become events
        self.form: Any = None  # medra/form.py's FormStore; the server gives it, and `reading` signals move the learned form
        self.form_compare: Any = None  # medra/form_compare.py; the server gives it, and the comparison is in the summary
        self.alarm_clock: Any = None  # medra/alarm_clock.py; the server gives it, and the last night it worked out is in the summary
        self.repeats: Any = None  # wake/repeats.py; the server gives it, and after the learners it looks for repeats to propose
        self.coverage = Coverage(store)
        self.inferred = InferredStore(settings, self.now)
        # Which places provider names new places, by name (naming.py); tests give a fake one so nothing goes out.
        self.places_providers: Callable[[str], Any] | None = None
        self.signals: Any = None  # wake/signals.py; the server gives its hub, where a visit that ended is said
        # The model that labels again the segments the rules are unsure of (learning.segments.refine); the server gives one
        # on the `memory` role, tests a fake.
        self.segment_labeller: Labeller | None = None
        self.lock = asyncio.Lock()

    def runs(self, name: str) -> bool:
        """The one rule for every learner: the server takes signals, the person turned the learner on, and every signal it
        reads is allowed."""
        return self.settings.learning.enabled and self.store.learner_on(name) and all(self.store.kind_on(k) for k in LEARNER_SIGNALS[name])

    def learners(self) -> list[dict[str, Any]]:
        return [{"name": n, "on": self.store.learner_on(n), "signals": list(LEARNER_SIGNALS[n]), "runs": self.runs(n)} for n in LEARNERS]

    def _since(self, days: int) -> date:
        return self.now().date() - timedelta(days=days)

    def candidates(self) -> list[dict[str, Any]]:
        now = self.now()
        lr = self.settings.learning
        found: list[dict[str, Any]] = []
        if self.runs("sleep"):
            fact = sleep_window(self.store.read("screen", self._since(lr.sleep.window_days)), now, lr.sleep)
            found += [fact] if fact else []
        if self.runs("routines"):
            found += routines(self.routine_visits(lr.routines.window_days), now, lr.routines)
        if self.runs("apps"):
            found += app_habits(self.store.read("app_use", self._since(lr.apps.window_days)), now, lr.apps)
        if self.runs("day"):
            fact = day_shape(self.store.read("screen", self._since(lr.day.window_days)), now, lr.day, lr.sleep)
            found += [fact] if fact else []
        return found

    def finds_visits(self) -> bool:
        """Whether the consolidation finds visits and places in the points (visits.py): the server takes signals, keeps
        what is inferred, has it on, and the person allows points."""
        lr = self.settings.learning
        return lr.enabled and lr.inferred.on and lr.visits.on and self.store.kind_on("points")

    def routine_visits(self, days: int) -> list[dict[str, Any]]:
        """The visits the routines learner reads: those found in the points when there are any in its window, or else the
        phone's own visits."""
        since = self._since(days)
        found = visits_for_routines(self.inferred.read("visit", since, self.now().date(), VISIT_MODEL)) if self.finds_visits() else []
        return found or self.store.read("location", since)

    # --- segments and visits as a signal -------------------------------------------------------------------------

    def segment_sources(self) -> dict[str, bool]:
        """The one rule for which sources a segment is made from, each only while something already learns from what it
        reads: sleep is the sleep rule's nights, places the visits found in the points, the calendar while the person
        allows it (it is offered for agents to read), and phone use the screen while a learner that reads it runs (with
        the apps' names when app use is allowed). Nothing is cut from a signal only allowed, with no learner on."""
        on = {
            "sleep": self.runs("sleep"),
            "calendar": self.store.kind_on("calendar"),
            "place": self.finds_visits(),
            "phone": any(self.runs(n) for n, kinds in LEARNER_SIGNALS.items() if "screen" in kinds),
        }
        return {k: self.settings.learning.enabled and v for k, v in on.items() if k in SOURCES}

    def cuts_segments(self) -> bool:
        lr = self.settings.learning
        return lr.enabled and lr.inferred.on and lr.segments.on and any(self.segment_sources().values())

    def day_segments(self, day: date, live: bool = False) -> list[dict[str, Any]]:
        """[day] cut into segments from the sources that are on. [live] reads the stays in today's points as they are,
        since the night has not found its visits yet; nothing is written."""
        lr = self.settings.learning
        now = self.now()
        span = day_span(day, now.tzinfo, now)
        if span[1] <= span[0]:
            return []
        on = self.segment_sources()
        before, after = day - timedelta(days=1), day + timedelta(days=1)
        pieces = []
        if on["sleep"]:
            pieces += from_nights(self.inferred.read("night", before, after, SLEEP_MODEL))
        if on["calendar"]:
            pieces += from_calendar(self.calendar(before, after))
        if on["place"]:
            names = place_labels(self.inferred.read("place_name", now.date() - timedelta(days=lr.inferred.retention_days), now.date(), NAME_MODEL))
            rows = self.inferred.read("visit", before, after, VISIT_MODEL)
            if live:
                last = max((datetime.fromisoformat(r["end"]) for r in rows if r.get("state", "inferred") == "inferred"), default=span[0])
                rows += [r for r in stays_as_rows(self.settings, self.store, self.inferred, max(span[0], last), span[1]) if datetime.fromisoformat(r["start"]) >= last]
            pieces += from_visits(rows, names)
        if on["phone"]:
            uses = self.store.read("app_use", before, after) if self.store.kind_on("app_use") else []
            pieces += from_screen(self.store.read("screen", before, after), uses, lr.segments.screen_merge_minutes)
        return cut(pieces, span, lr.segments)

    def infer_segments(self) -> int:
        """The last `window_days` before today cut again into segments, in place of the rows the rules made before."""
        s = self.settings.learning.segments
        now = self.now()
        days = [now.date() - timedelta(days=n) for n in range(s.window_days, 0, -1)]
        rows = [r for d in days for r in self.day_segments(d)]
        since, until = day_span(days[0], now.tzinfo)[0], day_span(days[-1], now.tzinfo)[1]
        return self.inferred.replace("segment", SEGMENT_MODEL, since, until, rows)

    async def refine_segments(self) -> int:
        """With `refine.on` and a model, the segments of the window the rules are unsure of labelled again, as the
        model's own rows beside the rules'. Returns how many rows were written."""
        s = self.settings.learning.segments
        if not (s.refine.on and self.segment_labeller is not None and self.cuts_segments()):
            return 0
        now = self.now()
        first = now.date() - timedelta(days=s.window_days)
        since, until = day_span(first, now.tzinfo)[0], day_span(now.date(), now.tzinfo)[0]
        rows = [r for r in self.inferred.read("segment", first, now.date(), SEGMENT_MODEL) if since <= datetime.fromisoformat(r["start"]) < until]
        refined = await refine_rows(rows, self.segment_labeller, s.refine)
        return self.inferred.replace("segment", REFINED_MODEL, since, until, refined)

    def visits_ended(self) -> list[dict[str, str]]:
        """Each visit that just ended in the points, said once as a `visit_ended` event to the server's hub. Only while
        visits are found and their events are on; what wakes for it is the routines that listen (wake/routines.py) and
        the gate. Returns the events' details."""
        if self.signals is None or not (self.finds_visits() and self.settings.learning.visits.events):
            return []
        details = [x.detail() for x in new_visits(self.settings, self.store, self.inferred, self.now())]
        for detail in details:
            self.signals.emit("visit_ended", **detail)
        return details

    def infer(self) -> dict[str, int]:
        """The rows the learners that run infer, into the inferred store (inferred.py), each learner's own over its window:
        a run replaces that model's rows there and nothing else. The sleep rule keeps rows night by night, and visits and
        places come from the points while the person allows them."""
        lr = self.settings.learning
        if not lr.inferred.on:
            return {}
        written: dict[str, int] = {}
        if self.runs("sleep"):
            now = self.now()
            oldest = now.date() - timedelta(days=lr.sleep.window_days)
            mornings = [oldest + timedelta(days=i) for i in range(1, lr.sleep.window_days + 1)]
            mornings = [m for m in mornings if night_window(m, lr.sleep, now.tzinfo)[1] <= now]  # nights still open wait
            if mornings:
                screen = self.store.read("screen", oldest - timedelta(days=1), now.date())
                rows = night_rows(screen, mornings, lr.sleep, now.tzinfo, lambda span: self.coverage.state("screen", span))
                since, until = night_window(mornings[0], lr.sleep, now.tzinfo)[0], night_window(mornings[-1], lr.sleep, now.tzinfo)[1]
                written["night"] = self.inferred.replace("night", SLEEP_MODEL, since, until, rows)
                if lr.sleep.hmm.on:
                    shadow = hmm_rows(mornings, lr.sleep, now.tzinfo, lambda span: self.coverage.state("screen", span), self.sleep_window_reader(screen, since, until), lr.coverage.min_fraction)
                    written["night_hmm"] = self.inferred.replace("night", HMM_MODEL, since, until, shadow)
        if self.finds_visits():
            written.update(find(self.settings, self.store, self.coverage, self.inferred, self.now()))
            providers = self.places_providers or (lambda name: build_provider(name, self.settings.learning.places))
            written["place_name"] = name_places(self.settings, self.inferred, providers, self.store.language(), self.now())
        if self.cuts_segments():
            written["segment"] = self.infer_segments()
        return written

    def covered(self, kind: str, span: Span) -> list[Span]:
        """The parts of [span] the phone was collecting [kind] while the person allowed it."""
        return overlap(self.coverage.collected(kind, span), self.coverage.allowed(kind, span))

    def sleep_window_reader(self, screen: list[dict[str, Any]], since: datetime, until: datetime) -> Callable[[Span], Window]:
        """What the sleep model reads for each night's window: the screen and when it was collected, and, while visits are
        found in the points and a place is named as home, the visits at home and elsewhere and when points were collected.
        With no home known, the screen alone."""
        lr = self.settings.learning
        home: set[str] = set()
        visits: list[dict[str, Any]] = []
        if self.finds_visits():
            today = self.now().date()
            home = home_places(self.inferred.read("place_name", today - timedelta(days=lr.inferred.retention_days), today, NAME_MODEL))
            if home:
                visits = self.inferred.read("visit", since.date() - timedelta(days=1), until.date(), VISIT_MODEL)

        def read(window: Span) -> Window:
            w = Window(screen, self.covered("screen", window))
            if home:
                w.home, w.away = visit_spans(visits, home, window)
                w.points_covered = self.covered("points", window)
            return w

        return read

    def sleep_comparison(self) -> dict[str, Any]:
        """The sleep rule's nights and the shadow model's over the sleep learner's window, side by side (sleep_hmm.compare)."""
        s = self.settings.learning.sleep
        today = self.now().date()
        since = today - timedelta(days=s.window_days + 1)
        rows = self.inferred.read("night", since, today)
        result = compare([r for r in rows if r.get("model") == SLEEP_MODEL], [r for r in rows if r.get("model") == HMM_MODEL], s.hmm.agree_minutes)
        return {"on": s.hmm.on and self.runs("sleep"), "rules": SLEEP_MODEL, "model": HMM_MODEL, **result}

    def consolidate(self) -> dict[str, Any]:
        """One consolidation: delete old signals and inferred rows, run the learners, keep what they infer, bring the facts
        up to date, write the note."""
        swept = self.store.sweep()
        self.inferred.sweep()
        inferred = self.infer()
        changed = self.facts.consolidate(self.candidates())
        note = self.facts.sync_note(self.memory, self.store.language())
        return {**changed, "swept_days": swept, "inferred": inferred, "note": note, "learners": [n for n in LEARNERS if self.runs(n)]}

    # --- the schedule ---------------------------------------------------------------------------------------------

    def _made(self) -> str | None:
        found = self.store.switches().get("consolidated")
        return found if isinstance(found, str) else None

    def digesting(self) -> bool:
        return self.digests is not None and self.digests.on

    def slot(self, now: datetime) -> datetime | None:
        """The night's slot that is due at [now] (medra/schedule.py), when there is something to consolidate."""
        if not self.settings.learning.enabled or not (
            any(self.runs(n) for n in LEARNERS) or self.finds_visits() or self.cuts_segments() or self.digesting()
        ):
            return None
        return latest_slot(now, self.settings.learning.consolidate_at, self._made())

    def due(self, now: datetime) -> bool:
        return self.slot(now) is not None

    async def make(self, trigger: str, slot: datetime | None = None) -> dict[str, Any]:
        """Consolidates now. On schedule, [slot] is the night it runs for: one past the catch-up window is marked and skipped."""
        async with self.lock:
            now = self.now()
            switches = self.store.switches()
            switches["consolidated"] = (slot or now).date().isoformat()
            self.store._save_switches(switches)  # marked before it runs: a restart in the middle does not run it twice
            facts = Facts(missed=slot is not None and missed(self.settings, "consolidation", now, slot))
            because = Because.SCHEDULE if trigger == "time" else Because.HAND
            context = {"routine": "learning", "slot": slot.isoformat(timespec="minutes") if slot else None, "learners": [n for n in LEARNERS if self.runs(n)]}
            if self.gate is not None:
                verdict = self.gate.decide(Kind.LEARNING, facts, agent="general", subject="learning", because=because, by_hand=trigger != "time", context=context)
            else:
                verdict = rules(Kind.LEARNING, facts, trigger != "time")
            decision = verdict.id
            row = {"id": f"l{now.strftime('%Y%m%d%H%M%S')}", "agent": "general", "routine": "learning", "name": self.facts.note_name(self.store.language()), "trigger": {"kind": trigger, **({"slot": context["slot"]} if slot else {})},
                   "at": now.isoformat(timespec="seconds"), "conversation": "", "opens": "learning", "outcome": "running",
                   **({"decision": decision} if decision else {})}
            if not verdict.go:
                self.log_wake({**row, "outcome": "skipped", "reason": str(verdict.rule)})
                return {"skipped": str(verdict.rule)}
            self.log_wake(row)
            try:
                result = self.consolidate()
                refined = await self.refine_segments()
                if refined:
                    result["inferred"]["segment_refined"] = refined
                if self.repeats is not None:
                    # After the learners: the same change near the same trigger, proposed as a routine or, in shadow, only
                    # written down (wake/repeats.py). A detector that fails does not fail the night.
                    try:
                        result["repeats"] = self.repeats.night()
                    except Exception as error:
                        log.warning("the repeat detector failed: %s", error)
                        result["repeats"] = []
                if self.digesting():
                    # After the learners: each finished conversation summed up (memory/digest.py), decided by the gate.
                    result["digests"] = await self.digests.night(by_hand=trigger != "time")
                    if self.proposals is not None and self.proposals.on:
                        # From the summaries, changes to the notes proposed to the person (memory/proposals.py).
                        result["proposals"] = await self.proposals.night(by_hand=trigger != "time")
            except Exception as error:
                self.log_wake({"id": row["id"], "outcome": "error", "reason": str(error)[:200], "ended": self.now().isoformat(timespec="seconds")})
                raise
            summary = f"{len(result['added'])} new, {len(result['updated'])} seen again, {len(result['dropped'])} dropped"
            if "digests" in result:
                summary += f", {len(result['digests']['digested'])} conversations summed up"
            if "proposals" in result:
                summary += f", {len(result['proposals']['proposed'])} changes to the notes proposed"
            self.log_wake({"id": row["id"], "outcome": "done", "summary": summary, "ended": self.now().isoformat(timespec="seconds")})
            return result

    async def tick(self) -> dict[str, Any] | None:
        """One look at the clock: consolidates for the night's slot when it is due."""
        slot = self.slot(self.now())
        return None if slot is None else await self.make("time", slot)

    async def run(self, sleep: Callable[[float], Awaitable[None]] = asyncio.sleep) -> None:
        while True:
            try:
                await self.tick()
            except Exception:
                log.exception("learning's consolidation failed")
            await sleep(self.settings.wake_tick_seconds)

    # --- what the rest of Medra reads ---------------------------------------------------------------------------

    def calendar(self, since: date, until: date) -> list[dict[str, Any]]:
        if not self.store.kind_on("calendar"):
            return []
        events = {e["id"]: e for e in self.store.read("calendar", since, until)}
        return sorted((e for e in events.values() if since <= at(e["start"]).date() <= until), key=lambda e: e["start"])

    def morning_lines(self, today: date) -> list[str]:
        """Last night's sleep, as a fact for a routine's sleep read (`sleep_last_night`). Nothing unless the sleep learner
        runs (the person allowed the screen and turned it on). It proposes no alarm: the adviser's night review does
        (alarm_line)."""
        if not self.runs("sleep"):
            return []
        lines: list[str] = []
        screen = self.store.read("screen", today - timedelta(days=2), today)
        night = last_night(screen, today, self.settings.learning.sleep)
        if self.settings.morning.sleep_line and night is not None:
            lines.append(f"Last night's sleep, from the screen: {hours_text(night.hours)}, from {clock(minutes(night.start))} to {clock(minutes(night.end))}. "
                         "Say it in one short line (\"you slept 6 h 40\").")
        return lines

    def segment_lines(self, today: date) -> list[str]:
        """The last `summary_days` days cut into segments, today as it is so far, for an agent reading the day."""
        s = self.settings.learning.segments
        if not s.summary_days or not s.on or not any(self.segment_sources().values()):
            return []
        out: list[str] = []
        for n in range(s.summary_days - 1, -1, -1):
            day = today - timedelta(days=n)
            kept = [r for r in self.inferred.read("segment", day, day, SEGMENT_MODEL) if datetime.fromisoformat(r["start"]).date() == day]
            rows = kept if kept and day < today else self.day_segments(day, live=True)
            refined = {r["id"]: r for r in self.inferred.read("segment", day, day, REFINED_MODEL)}
            if rows:
                out.append(f"- The day {day.isoformat()} in segments, each with what the signals say it was and how likely:")
                out += segment_text(rows, refined)
        return out

    def alarm_line(self, today: date) -> str | None:
        """Tomorrow's proposed alarm, for the adviser's night review: from tomorrow's first event (with the calendar
        allowed) or the usual waking time (with the sleep learned). None when it is off or there is nothing to go on."""
        a = self.settings.learning.alarm
        if not a.on:
            return None
        tomorrow = today + timedelta(days=1)
        sleep = self.facts_value("sleep.window") if self.runs("sleep") else None
        return propose_alarm(self.calendar(tomorrow, tomorrow), sleep, tomorrow, a.lead_minutes, a.earliest)

    def facts_value(self, fact_id: str) -> dict[str, Any] | None:
        try:
            fact = self.facts.get(fact_id)
        except Exception:
            return None
        return {**fact.get("value", {}), **((fact.get("person") or {}).get("value") or {})}

    def summary(self, days: int | None = None, language: str | None = None) -> str:
        """The facts and the signals of the last [days], in a few lines for an agent: what the adviser reads."""
        days = days or self.settings.learning.summary_days
        today = self.now().date()
        since = today - timedelta(days=days)
        listing = self.facts.listing(language or self.store.language())
        lines = ["What Medra learned (Lo que sé de ti):"]
        lines += [f"- {f['text']} ({f['from']}, confidence {f['confidence']}, last seen {str(f['last_seen'])[:10]}{', corrected by the person' if f['corrected'] else ''})" for f in listing["facts"]] or ["- Nothing yet."]
        on = [k for k in KINDS if self.store.kind_on(k)]
        lines.append(f"Signals the person allows: {', '.join(on) if on else 'none'}. Last {days} days:")
        if "screen" in on:
            for n in nights(self.store.read("screen", since, today), self.settings.learning.sleep):
                if n.morning > since:
                    lines.append(f"- Night to {n.morning.isoformat()}: {hours_text(n.hours)}, {clock(minutes(n.start))} to {clock(minutes(n.end))}")
        if "app_use" in on:
            per_day: Counter[str] = Counter()
            per_app: Counter[str] = Counter()
            labels: dict[str, str] = {}
            for i in self.store.read("app_use", since, today):
                if at(i["start"]).date() > since:
                    per_day[at(i["start"]).date().isoformat()] += i["seconds"]
                    per_app[i["app"]] += i["seconds"]
                    labels[i["app"]] = i.get("label") or labels.get(i["app"]) or i["app"]
            lines += [f"- Phone use on {d}: {round(s / 60)} min" for d, s in sorted(per_day.items())]
            lines += [f"- {labels[a]}: {round(s / 60)} min in all" for a, s in per_app.most_common(5)]
        if "notifications" in on:
            count: Counter[str] = Counter()
            for i in self.store.read("notifications", since, today):
                if at(i["at"]).date() > since:
                    count[f"{i.get('label') or i['app']} ({i.get('category') or 'other'})"] += 1
            lines += [f"- Notifications from {k}: {n}" for k, n in count.most_common(8)]
        if "location" in on:
            visits: Counter[str] = Counter()
            for i in self.store.read("location", since, today):
                if at(i["start"]).date() > since:
                    visits[i.get("label") or i["place"]] += 1
            lines += [f"- Visits to {k}: {n}" for k, n in visits.most_common(8)]
        if "points" in on:
            points: Counter[str] = Counter(at(i["at"]).date().isoformat() for i in self.store.read("points", since, today) if at(i["at"]).date() > since)
            lines += [f"- Location points on {d}: {n}" for d, n in sorted(points.items())]
        if "calendar" in on:
            for e in self.calendar(today, today + timedelta(days=2)):
                when = "all day" if e.get("all_day") else clock(minutes(at(e["start"])))
                lines.append(f"- Event {at(e['start']).date().isoformat()} {when}: {e.get('title') or '(no title)'}")
        if self.runs("sleep") and self.settings.learning.sleep.hmm.on:
            lines += sleep_comparison_text(self.sleep_comparison(), self.settings.learning.sleep.hmm.compare_lines)
        lines += self.segment_lines(today)
        if self.gate is not None:
            lines += self.gate.model.lines()
        if self.sycophancy is not None:
            lines += self.sycophancy.lines()
        if self.form_compare is not None:
            lines += self.form_compare.lines()
        if self.alarm_clock is not None:
            lines += self.alarm_clock.lines()
        alarm = self.alarm_line(today)
        if alarm:
            lines.append("For the night review: " + alarm)
        return "\n".join(lines)


def alarm_choice(events: list[dict[str, Any]], sleep: dict[str, Any] | None, tomorrow: date, lead_minutes: int, earliest: str) -> tuple[int, str, str] | None:
    """The one rule for tomorrow's alarm, in minutes from midnight, why, and where it came from (`first_event` or `usual`): [lead_minutes] before the first event with a
    time, or else the usual waking time; never earlier than [earliest]. None when there is nothing to go on. The adviser's
    proposal (propose_alarm) and the Despertador (medra/alarm_clock.py) both go through it."""
    timed = [e for e in events if not e.get("all_day") and at(e["start"]).date() == tomorrow]
    first = min(timed, key=lambda e: e["start"]) if timed else None
    if first is not None:
        alarm = minutes(at(first["start"])) - lead_minutes
        why = f"{lead_minutes} min before the first event ({first.get('title') or 'an event'} at {clock(minutes(at(first['start'])))})"
        source = "first_event"
    elif sleep and sleep.get("end"):
        alarm = parse_clock(sleep["end"])
        why = "the usual waking time; there is no event with a time tomorrow"
        source = "usual"
    else:
        return None
    if alarm < parse_clock(earliest):
        return None
    return alarm, why, source


def propose_alarm(events: list[dict[str, Any]], sleep: dict[str, Any] | None, tomorrow: date, lead_minutes: int, earliest: str) -> str | None:
    """A proposed alarm for [tomorrow], as a fact for the summary (alarm_choice). With the usual hours of sleep it says when
    to go to bed. None when there is nothing to go on."""
    found = alarm_choice(events, sleep, tomorrow, lead_minutes, earliest)
    if found is None:
        return None
    alarm, why, _ = found
    text = f"A proposed alarm for tomorrow, {WEEKDAYS[tomorrow.weekday()]}: {clock(alarm)}, {why}."
    if sleep and sleep.get("hours"):
        text += f" With their usual {hours_text(float(sleep['hours']))} of sleep, that means going to bed around {clock(alarm - float(sleep['hours']) * 60)}."
    return text + " Only propose it; nothing sets an alarm, and the person decides."
