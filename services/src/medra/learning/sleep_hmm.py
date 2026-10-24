"""Sleep as a small hidden Markov model, in shadow beside the sleep rule (docs/plans/phase-2-5-day-and-phone.md, 2.7).

Each night's window (`learners.night_window`) is cut into slots of `learning.sleep.hmm.slot_minutes`. Every slot is
observed through channels (`CHANNELS`): the screen (on, off) and, when a home place is known (a place named as home,
naming.py) and points are allowed, the place (home, away). A slot the phone was not collecting a channel is `no_data`
for it and says nothing either way (coverage.py): its emission is 1 in every state. The hidden states, the start, the
transitions (one table for `night_hours`, another for the rest) and the emissions are settings (`SleepHmm`); there is no
learned parameter yet. Forward-backward gives each slot's probability of sleep and Viterbi the most likely path, in
plain numpy (hmmlearn is in limited maintenance, and two states take a few lines).

The night is the longest run of sleep on the path, cut to the slots where the screen was seen at its edges, and its
confidence the mean probability of sleep over it. A run
whose slots, or a window with no run whose slots, have the screen observed less than `min_observed` of the time is
`no_data`, never a guess. Rows are of model `sleep.hmm`, beside the rule's `sleep.rules`, and nothing reads them but
`compare`, which says on how many nights the two agree and lists those where they differ.
"""

from collections.abc import Callable, Iterable
from dataclasses import dataclass
from datetime import date, datetime, timedelta
from typing import Any

import numpy as np

from medra.learning.coverage import Span, merge, overlap
from medra.learning.learners import night_window, parse_clock
from medra.learning.segments import down, screen_sessions
from medra.settings import SleepHmm, SleepLearner

HMM_MODEL = "sleep.hmm"
HMM_VERSION = "1"
NO_DATA = -1
# Each channel a slot is observed through, with the values it can take (their index is the code in an observation).
CHANNELS: dict[str, tuple[str, ...]] = {"screen": ("on", "off"), "place": ("home", "away")}


@dataclass
class Night:
    """What the model read and found in one window: the slots' starts, each channel's codes, the path and P(sleep)."""

    slots: list[datetime]
    observed: dict[str, np.ndarray]
    path: np.ndarray
    p_sleep: np.ndarray


# --- the observations ----------------------------------------------------------------------------------------------

def slot_starts(window: Span, minutes: int) -> list[datetime]:
    out, cursor, step = [], window[0], timedelta(minutes=minutes)
    while cursor + step <= window[1]:
        out.append(cursor)
        cursor += step
    return out


def share(spans: list[Span], start: datetime, end: datetime) -> float:
    """How much of [start, end) the merged [spans] cover, from 0 to 1."""
    inside = sum((min(e, end) - max(s, start)).total_seconds() for s, e in spans if s < end and e > start)
    return inside / (end - start).total_seconds()


def screen_codes(slots: list[datetime], minutes: int, screen: list[dict[str, Any]], covered: list[Span], min_fraction: float) -> np.ndarray:
    """Per slot, `on` when the screen was on in it, else `off` when the phone was collecting the screen for at least
    [min_fraction] of it, else no data. An event is evidence by itself: a slot with the screen on is on."""
    on = merge(screen_sessions(screen, 0))
    step = timedelta(minutes=minutes)
    codes = np.full(len(slots), NO_DATA, dtype=int)
    for n, start in enumerate(slots):
        if share(on, start, start + step) > 0:
            codes[n] = CHANNELS["screen"].index("on")
        elif share(covered, start, start + step) >= min_fraction:
            codes[n] = CHANNELS["screen"].index("off")
    return codes


def place_codes(slots: list[datetime], minutes: int, home: list[Span], away: list[Span], covered: list[Span], min_fraction: float) -> np.ndarray:
    """Per slot, `home` when visits at a home place cover half of it or more, `away` when other visits do or the points
    were collected with no home visit (moving), else no data."""
    step = timedelta(minutes=minutes)
    codes = np.full(len(slots), NO_DATA, dtype=int)
    for n, start in enumerate(slots):
        end = start + step
        if share(home, start, end) >= 0.5:
            codes[n] = CHANNELS["place"].index("home")
        elif share(away, start, end) >= 0.5 or share(covered, start, end) >= min_fraction:
            codes[n] = CHANNELS["place"].index("away")
    return codes


# --- the model -------------------------------------------------------------------------------------------------------

def states(h: SleepHmm) -> list[str]:
    return sorted(h.start)


def emissions(observed: dict[str, np.ndarray], h: SleepHmm) -> np.ndarray:
    """The one rule for every channel: each slot's log-likelihood in each state is the sum over the channels it was
    observed through of log P(value | state) from that channel's table; a no-data slot adds 0. Shape (slots, states)."""
    names = states(h)
    length = len(next(iter(observed.values()))) if observed else 0
    out = np.zeros((length, len(names)))
    for channel, codes in observed.items():
        table = getattr(h, channel)
        values = CHANNELS[channel]
        with np.errstate(divide="ignore"):
            logs = np.log(np.array([[table[s][v] for v in values] for s in names]))  # (states, values)
        seen = codes != NO_DATA
        out[seen] += logs[:, codes[seen]].T
    return out


def in_stretch(moment: datetime, stretch: str) -> bool:
    a, b = (parse_clock(x) for x in stretch.split("-"))
    m = moment.hour * 60 + moment.minute
    return a <= m < b if a <= b else m >= a or m < b


def transitions(slots: list[datetime], h: SleepHmm) -> np.ndarray:
    """The log transition into each slot after the first, from the `night` table within `night_hours` and `day` outside.
    Shape (slots - 1, states, states), [from, to]."""
    names = states(h)
    with np.errstate(divide="ignore"):
        night = np.log(np.array([[h.night[a][b] for b in names] for a in names]))
        day = np.log(np.array([[h.day[a][b] for b in names] for a in names]))
    return np.array([night if in_stretch(t, h.night_hours) else day for t in slots[1:]]).reshape(max(0, len(slots) - 1), len(names), len(names))


def logsumexp(x: np.ndarray, axis: int) -> np.ndarray:
    top = np.max(x, axis=axis, keepdims=True)
    top = np.where(np.isfinite(top), top, 0.0)
    with np.errstate(divide="ignore"):
        return np.squeeze(top, axis=axis) + np.log(np.sum(np.exp(x - top), axis=axis))


def posterior(log_start: np.ndarray, log_trans: np.ndarray, log_emit: np.ndarray) -> np.ndarray:
    """Forward-backward in log space: each slot's probability of each state given every slot. Shape (slots, states)."""
    T, K = log_emit.shape
    alpha = np.empty((T, K))
    beta = np.zeros((T, K))
    alpha[0] = log_start + log_emit[0]
    for t in range(1, T):
        alpha[t] = logsumexp(alpha[t - 1][:, None] + log_trans[t - 1], axis=0) + log_emit[t]
    for t in range(T - 2, -1, -1):
        beta[t] = logsumexp(log_trans[t] + (log_emit[t + 1] + beta[t + 1])[None, :], axis=1)
    gamma = alpha + beta
    return np.exp(gamma - logsumexp(gamma, axis=1)[:, None])


def viterbi(log_start: np.ndarray, log_trans: np.ndarray, log_emit: np.ndarray) -> np.ndarray:
    """The most likely sequence of states, as indexes."""
    T, K = log_emit.shape
    score = log_start + log_emit[0]
    back = np.zeros((T, K), dtype=int)
    for t in range(1, T):
        options = score[:, None] + log_trans[t - 1]
        back[t] = np.argmax(options, axis=0)
        score = options[back[t], np.arange(K)] + log_emit[t]
    path = np.empty(T, dtype=int)
    path[-1] = int(np.argmax(score))
    for t in range(T - 1, 0, -1):
        path[t - 1] = back[t][path[t]]
    return path


def decode(slots: list[datetime], observed: dict[str, np.ndarray], h: SleepHmm) -> Night:
    names = states(h)
    with np.errstate(divide="ignore"):
        log_start = np.log(np.array([h.start[s] for s in names]))
    log_trans, log_emit = transitions(slots, h), emissions(observed, h)
    sleep = names.index(h.sleep_state)
    return Night(slots, observed, viterbi(log_start, log_trans, log_emit), posterior(log_start, log_trans, log_emit)[:, sleep])


def longest_sleep(night: Night, h: SleepHmm) -> tuple[int, int] | None:
    """The longest run of sleep on the path, as [first slot, slot after the last]."""
    sleep = states(h).index(h.sleep_state)
    best: tuple[int, int] | None = None
    n = 0
    path = night.path
    while n < len(path):
        if path[n] != sleep:
            n += 1
            continue
        end = n
        while end < len(path) and path[end] == sleep:
            end += 1
        if best is None or end - n > best[1] - best[0]:
            best = (n, end)
        n = end
    return best


# --- one row per night -----------------------------------------------------------------------------------------------

@dataclass
class Window:
    """What the model reads for one night: the screen's events, the spans the screen was collected, and, with a home
    place known, the visits at home, the other visits and the spans the points were collected (None without one)."""

    screen: list[dict[str, Any]]
    screen_covered: list[Span]
    home: list[Span] | None = None
    away: list[Span] | None = None
    points_covered: list[Span] | None = None


def observe(window: Span, w: Window, s: SleepLearner, min_fraction: float) -> tuple[list[datetime], dict[str, np.ndarray]]:
    h = s.hmm
    slots = slot_starts(window, h.slot_minutes)
    observed = {"screen": screen_codes(slots, h.slot_minutes, w.screen, w.screen_covered, min_fraction)}
    if w.home:
        observed["place"] = place_codes(slots, h.slot_minutes, w.home, w.away or [], w.points_covered or [], min_fraction)
    return slots, observed


def night_row(morning: date, window: Span, w: Window, s: SleepLearner, min_fraction: float) -> dict[str, Any] | None:
    """The model's row for the night that ends on [morning], or None when it finds no sleep in a window with data."""
    h = s.hmm
    slots, observed = observe(window, w, s, min_fraction)
    read = {"screen": {"start": window[0].isoformat(), "end": window[1].isoformat()}}
    if "place" in observed:
        read["points"] = dict(read["screen"])
    base = {"id": f"night.{morning.isoformat()}", "kind": "night", "model": HMM_MODEL, "version": HMM_VERSION, "read": read}
    if not slots:
        return None
    night = decode(slots, observed, h)
    seen = observed["screen"] != NO_DATA
    run = longest_sleep(night, h)
    step = timedelta(minutes=h.slot_minutes)
    if run is not None:
        first, after = run
        while first < after - 1 and not seen[first]:  # the run's edges with no data claim nothing: it starts and ends where it was seen
            first += 1
        while after - 1 > first and not seen[after - 1]:
            after -= 1
        start, end = slots[first], slots[after - 1] + step
        hours = (end - start).total_seconds() / 3600
        if hours >= s.min_hours:
            if seen[first:after].mean() < h.min_observed:
                return {**base, "state": "no_data", "start": start.isoformat(), "end": end.isoformat(), "reason": "not_collected"}
            if hours > s.max_hours:
                return {**base, "state": "no_data", "start": start.isoformat(), "end": end.isoformat(), "reason": "longer_than_max_hours"}
            c = down(float(night.p_sleep[first:after].mean()))
            value: dict[str, Any] = {"label": "sleep", "morning": morning.isoformat(), "hours": round(hours, 2),
                                     "glances": int((observed["screen"][first:after] == CHANNELS["screen"].index("on")).sum())}
            if "place" in observed:
                place = observed["place"][first:after]
                known = place != NO_DATA
                value["at_home"] = round(float((place[known] == CHANNELS["place"].index("home")).mean()), 3) if known.any() else None
            return {**base, "start": start.isoformat(), "end": end.isoformat(), "value": value, "confidence": c,
                    "alternatives": [{"value": {"label": "sleep"}, "p": c}, {"value": {"label": "awake"}, "p": down(1 - c)}]}
    if seen.mean() < h.min_observed:
        return {**base, "state": "no_data", "start": window[0].isoformat(), "end": window[1].isoformat(), "reason": "not_collected"}
    return None


def hmm_rows(mornings: list[date], s: SleepLearner, zone: Any, state: Callable[[Span], str], window_of: Callable[[Span], Window], min_fraction: float) -> list[dict[str, Any]]:
    """One row per morning, as `night_row` says; a night the person had the screen off ([state] says `off`) gives none."""
    rows = []
    for morning in mornings:
        window = night_window(morning, s, zone)
        if state(window) == "off":
            continue
        row = night_row(morning, window, window_of(window), s, min_fraction)
        if row is not None:
            rows.append(row)
    return rows


def home_places(name_rows: Iterable[dict[str, Any]]) -> set[str]:
    """The places named as home (naming.py): the kind the person confirmed or Medra asks about as a home."""
    out = set()
    for r in name_rows:
        value = r.get("value") or {}
        if r.get("state", "inferred") == "inferred" and value.get("place") and (value.get("category") == "home" or value.get("why") == "home"):
            out.add(str(value["place"]))
    return out


def visit_spans(visit_rows: Iterable[dict[str, Any]], home: set[str], window: Span) -> tuple[list[Span], list[Span]]:
    """The visits within [window], at a home place and elsewhere, merged."""
    at_home: list[Span] = []
    away: list[Span] = []
    for r in visit_rows:
        value = r.get("value") or {}
        if r.get("state", "inferred") != "inferred" or not value.get("place"):
            continue
        span = (datetime.fromisoformat(r["start"]), datetime.fromisoformat(r["end"]))
        (at_home if str(value["place"]) in home else away).append(span)
    return overlap(merge(at_home), [window]), overlap(merge(away), [window])


# --- the rule and the model side by side ---------------------------------------------------------------------------

def compare(rules: Iterable[dict[str, Any]], hmm: Iterable[dict[str, Any]], agree_minutes: int) -> dict[str, Any]:
    """Night by night, whether the rule and the model agree: both found sleep starting and ending at most [agree_minutes]
    apart. A night where either found sleep counts; a night neither did (no row or no data in both) does not."""
    def slept(rows: Iterable[dict[str, Any]]) -> dict[str, dict[str, Any]]:
        return {r["id"]: r for r in rows if r.get("state", "inferred") == "inferred"}

    a, b = slept(rules), slept(hmm)
    nights, differ = [], []
    for night in sorted(set(a) | set(b)):
        r, m = a.get(night), b.get(night)
        entry: dict[str, Any] = {"morning": night.removeprefix("night."), "rules": _span(r), "hmm": _span(m)}
        if r is not None and m is not None:
            entry["start_minutes"] = round((datetime.fromisoformat(m["start"]) - datetime.fromisoformat(r["start"])).total_seconds() / 60)
            entry["end_minutes"] = round((datetime.fromisoformat(m["end"]) - datetime.fromisoformat(r["end"])).total_seconds() / 60)
            entry["agree"] = abs(entry["start_minutes"]) <= agree_minutes and abs(entry["end_minutes"]) <= agree_minutes
        else:
            entry["agree"] = False
        nights.append(entry)
        if not entry["agree"]:
            differ.append(entry)
    agree = len(nights) - len(differ)
    return {"nights": len(nights), "agree": agree, "agreement": round(agree / len(nights), 3) if nights else None, "differ": differ}


def _span(row: dict[str, Any] | None) -> dict[str, Any] | None:
    if row is None:
        return None
    return {"start": row["start"], "end": row["end"], "hours": (row.get("value") or {}).get("hours"), "confidence": row.get("confidence")}


def lines(result: dict[str, Any], most: int) -> list[str]:
    """The comparison in a few lines for an agent."""
    if not result["nights"]:
        return []
    out = [f"- Sleep found by the rule and, in shadow, by a model that also reads being at home: they agree on {result['agree']} of "
           f"{result['nights']} nights ({round(result['agreement'] * 100)} %). Everything else reads the rule."]
    for d in result["differ"][:most]:
        out.append(f"  - Night to {d['morning']}: rule {_said(d['rules'])}; model {_said(d['hmm'])}")
    return out


def _said(span: dict[str, Any] | None) -> str:
    if span is None:
        return "no sleep"
    return f"{span['start'][11:16]}-{span['end'][11:16]} ({span['hours']} h, {round(float(span['confidence'] or 0) * 100)} %)"
