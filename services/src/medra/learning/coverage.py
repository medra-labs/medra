"""When the phone was collecting each kind of signal, and the one answer for any span of time.

A batch may carry, per kind, the intervals the phone was collecting it (`coverage`). They are kept beside the signals in
`learning.dir/coverage/<kind>/<day>.jsonl`, merged, under the same rule (`kinds.admit`) and the same retention as the
kind's signals, and deleted with them. `Coverage.state(kind, span)` is the one function every reader goes through:

- `off`: the person had the kind off for the whole span (its switch history in `switches.json`), or the server takes no
  signals.
- `data`: the phone was collecting it for at least `learning.coverage.min_fraction` of the part of the span it was on.
- `no_data`: anything else. A gap is never read as nothing happening: no screen events is not a night of sleep, and no
  points is not a day at home.
"""

from datetime import datetime, time, timedelta
from typing import Any, Literal

from pydantic import AwareDatetime, ValidationError

from medra.learning.kinds import KINDS, Interval, ItemError, admit, is_on
from medra.learning.store import COVERAGE, SignalError, SignalStore

State = Literal["data", "no_data", "off"]
Span = tuple[datetime, datetime]


class CoverageItem(Interval):
    start: AwareDatetime
    end: AwareDatetime


def merge(spans: list[Span]) -> list[Span]:
    """Spans that overlap or touch, joined; oldest first."""
    out: list[Span] = []
    for start, end in sorted(spans):
        if out and start <= out[-1][1]:
            out[-1] = (out[-1][0], max(out[-1][1], end))
        else:
            out.append((start, end))
    return out


def overlap(a: list[Span], b: list[Span]) -> list[Span]:
    """Where two sets of merged spans meet."""
    out: list[Span] = []
    for s1, e1 in a:
        for s2, e2 in b:
            start, end = max(s1, s2), min(e1, e2)
            if start < end:
                out.append((start, end))
    return merge(out)


def length(spans: list[Span]) -> float:
    return sum((e - s).total_seconds() for s, e in spans)


class Coverage:
    def __init__(self, store: SignalStore):
        self.store = store
        self.settings = store.settings

    def take(self, batches: Any) -> dict[str, dict[str, Any]]:
        """Keeps the intervals the phone says it was collecting, per kind, through the same rule as the signals: a kind
        that is off is refused whole."""
        if not isinstance(batches, dict):
            raise SignalError("coverage is an object of lists, by kind")
        total = sum(len(v) for v in batches.values() if isinstance(v, list))
        if total > self.settings.learning.max_batch_items:
            raise SignalError(f"at most {self.settings.learning.max_batch_items} coverage intervals in one request", 413)
        switches = self.store.switches()["kinds"]
        out: dict[str, dict[str, Any]] = {}
        for kind, items in batches.items():
            refused = admit(self.settings, switches, kind)
            if not isinstance(items, list):
                out[kind] = {"stored": 0, "refused": 0, "reason": "not_a_list"}
                continue
            if refused is not None:
                out[kind] = {"stored": 0, "refused": len(items), "reason": refused}
                continue
            spans: list[Span] = []
            errors: list[str] = []
            for raw in items:
                try:
                    spans.append(self._clean(raw))
                except ItemError as error:
                    errors.append(str(error))
            self._add(kind, spans)
            out[kind] = {"stored": len(spans), "refused": len(errors), "reason": "invalid" if errors else None, **({"errors": errors[:5]} if errors else {})}
        self.store.sweep([k for k in out if k in KINDS])
        return out

    @staticmethod
    def _clean(raw: Any) -> Span:
        if not isinstance(raw, dict):
            raise ItemError("an interval is an object with start and end")
        try:
            item = CoverageItem.model_validate(raw)
        except ValidationError as error:
            first = error.errors()[0]
            where = ".".join(str(p) for p in first.get("loc", ()))
            raise ItemError(f"{where}: {first.get('msg')}" if where else str(first.get("msg"))) from None
        return item.start, item.end

    def _add(self, kind: str, spans: list[Span]) -> None:
        by_day: dict[str, list[Span]] = {}
        for start, end in spans:  # cut at local midnight, so each day's file holds that day
            while start.date() < end.date():
                midnight = datetime.combine(start.date() + timedelta(days=1), time(), start.tzinfo)
                by_day.setdefault(start.date().isoformat(), []).append((start, midnight))
                start = midnight
            if start < end:
                by_day.setdefault(start.date().isoformat(), []).append((start, end))
        for day, fresh in by_day.items():
            kept = [(datetime.fromisoformat(r["start"]), datetime.fromisoformat(r["end"])) for r in self.store._read_day(kind, day, COVERAGE)]
            rows = [{"start": s.isoformat(), "end": e.isoformat()} for s, e in merge(kept + fresh)]
            self.store.write_day(kind, day, rows, COVERAGE)

    def collected(self, kind: str, span: Span) -> list[Span]:
        """The intervals the phone was collecting [kind] within [span], merged."""
        first = (span[0] - timedelta(days=1)).date().isoformat()
        last = span[1].date().isoformat()
        found: list[Span] = []
        for day in self.store.days(kind, COVERAGE):
            if first <= day <= last:
                for r in self.store._read_day(kind, day, COVERAGE):
                    try:
                        found.append((datetime.fromisoformat(r["start"]), datetime.fromisoformat(r["end"])))
                    except (KeyError, TypeError, ValueError):
                        continue
        return overlap(merge(found), [span])

    def allowed(self, kind: str, span: Span) -> list[Span]:
        """The parts of [span] the person had [kind] on, from its switch history. Before its first change it was the
        opposite of that change; with no history, it was as it is now."""
        history = self.store.switched(kind)
        if not history:
            return [span] if is_on(self.settings, self.store.switches()["kinds"], kind) else []
        state, since = not history[0][1], span[0]
        on: list[Span] = []
        for moment, value in history:
            if moment <= span[0]:
                state = value
                continue
            if moment >= span[1]:
                break
            if state and since < moment:
                on.append((since, moment))
            state, since = value, moment
        if state and since < span[1]:
            on.append((since, span[1]))
        return merge(on)

    def gaps(self, kind: str, span: Span) -> list[Span]:
        """The parts of [span] the kind was on and the phone was not collecting it."""
        allowed = self.allowed(kind, span)
        covered = overlap(self.collected(kind, span), allowed)
        out: list[Span] = []
        for start, end in allowed:
            cursor = start
            for s, e in covered:
                if e <= cursor or s >= end:
                    continue
                if s > cursor:
                    out.append((cursor, s))
                cursor = max(cursor, e)
            if cursor < end:
                out.append((cursor, end))
        return out

    def state(self, kind: str, span: Span) -> State:
        """The one answer for [kind] over [span]: `data`, `no_data` or `off` (see the module's docstring). A span of no
        length asks about one moment."""
        if kind not in KINDS:
            raise SignalError("there is no such kind of signal", 404)
        start, end = span
        if end < start:
            raise SignalError("a span ends after it starts")
        if not self.settings.learning.enabled:
            return "off"
        if start == end:
            moment = (start, start + timedelta(seconds=1))
            if not self.allowed(kind, moment):
                return "off"
            return "data" if self.collected(kind, moment) else "no_data"
        allowed = self.allowed(kind, span)
        if not allowed:
            return "off"
        covered = overlap(self.collected(kind, span), allowed)
        return "data" if length(covered) >= self.settings.learning.coverage.min_fraction * length(allowed) else "no_data"
