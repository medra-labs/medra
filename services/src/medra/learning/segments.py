"""The day cut into segments (docs/plans/phase-2-5-day-and-phone.md, 2.6; docs/DECISIONS.md, 2026-10-24: "The data layer
records what happened and what is inferred").

A segment is a stretch of one day with what each source says it was: a night of sleep (the sleep rule's rows), a calendar
event, a visit (with its place's name and kind from naming.py, as sure as that is) and the screen on (with the apps used
then). The labels are an open vocabulary, whatever the sources call things, never a fixed list. They are not called
episodes: `episodes/` is where memory/digest.py keeps the conversations summed up.

The day is cut at every source's start and end; next stretches that the same sleep, events and visits cover are one
segment, and phone use only adds its labels to the segment it falls in (a stretch with nothing but the phone is a
segment of phone use). Each label scores its source's weight (`learning.segments.weights`) times how sure the source is
times how much of the segment it covers; the scores, with `unknown_weight` for none of them being right, become the
segment's distribution, and its confidence is the best label's probability. A stretch only gaps cover is a `no_data`
row, and a stretch nothing covers is no row at all: nothing is claimed either way.

Segments are rows of the inferred store, kind `segment`, made each night for the last `window_days`. With
`refine.on`, a model labels again the segments below `refine.below` (`refine_rows`), as rows of its own model beside them.
"""

import asyncio
import json
import logging
import math
import re
from collections.abc import Awaitable, Callable, Iterable
from dataclasses import dataclass, field
from datetime import date, datetime, time, timedelta
from typing import Any

from medra.providers.fallback import Restart
from medra.settings import SegmentRefine, SegmentSettings

log = logging.getLogger("medra")

SEGMENT_MODEL = "segments.rules"
SEGMENT_VERSION = "1"
REFINED_MODEL = "segments.refined"
REFINED_VERSION = "1"
# The sources a segment is made from, and the signal each one read (for a row's `read`). `phone` reads app use too when
# the person allows it.
SOURCES: dict[str, tuple[str, ...]] = {"sleep": ("screen",), "calendar": ("calendar",), "place": ("points",), "phone": ("screen", "app_use")}


@dataclass
class Piece:
    """What one source says about a stretch: its labels, each with how likely it is within the source, how sure the
    source is, and whether it is a gap (no data)."""

    start: datetime
    end: datetime
    source: str
    labels: list[tuple[dict[str, Any], float]] = field(default_factory=list)
    sure: float = 1.0
    gap: bool = False


def at(text: str) -> datetime:
    return datetime.fromisoformat(text)


def down(p: float) -> float:
    """[p] to four decimals, rounded down, so rounded probabilities never add up to more than they did."""
    return math.floor(p * 10_000) / 10_000


# --- what each source says -----------------------------------------------------------------------------------------

def from_nights(rows: Iterable[dict[str, Any]]) -> list[Piece]:
    """The sleep rule's nights (learners.night_rows): a night is sleep as sure as its row; a night with no data is a gap."""
    out = []
    for r in rows:
        if r.get("state") == "no_data":
            out.append(Piece(at(r["start"]), at(r["end"]), "sleep", gap=True))
        else:
            out.append(Piece(at(r["start"]), at(r["end"]), "sleep", [({"label": "sleep"}, 1.0)], float(r.get("confidence") or 0)))
    return out


def place_labels(rows: Iterable[dict[str, Any]]) -> dict[tuple[str, int], list[tuple[dict[str, Any], float]]]:
    """What each group of each place is called, from its `place_name` rows (naming.py), as labels with their
    probabilities: the name the person accepted, or every candidate ranked, or a home asked about. The label that is the
    place's name carries `status` (`confirmed` by the person, or `named` by Medra); a candidate it only asks about does not."""
    out: dict[tuple[str, int], list[tuple[dict[str, Any], float]]] = {}
    for r in rows:
        value = r.get("value") or {}
        if r.get("state", "inferred") != "inferred" or not value.get("place"):
            continue
        key = (str(value["place"]), int(value.get("group", 0)))
        if value.get("status") == "confirmed":
            out[key] = [({**_label(value.get("name"), value.get("category"), key[0]), "status": "confirmed"}, 1.0)]
            continue
        options = []
        for a in r.get("alternatives") or []:
            option = a.get("value") or {}
            label = _label(option.get("name"), option.get("category"), key[0])
            if value.get("status") == "named" and option.get("name") == value.get("name") and not options:
                label["status"] = "named"
            options.append((label, float(a.get("p") or 0)))
        out[key] = [o for o in options if o[1] > 0]
    return out


def _label(name: Any, category: Any, place: str) -> dict[str, Any]:
    """A place's label: its name, or else its kind, or else its id; with the kind and the id beside it."""
    label = str(name or category or place)
    return {"label": label, "place": place, **({"category": str(category)} if category else {})}


def from_visits(rows: Iterable[dict[str, Any]], names: dict[tuple[str, int], list[tuple[dict[str, Any], float]]]) -> list[Piece]:
    """The visits (visits.py): each one is at its place as sure as the visit is a stay and belongs to that place, labelled
    by what the place is called (`place_labels`), or by its id while it has no name. A gap is a gap."""
    out = []
    for r in rows:
        if r.get("state") == "no_data":
            out.append(Piece(at(r["start"]), at(r["end"]), "place", gap=True))
            continue
        value = r.get("value") or {}
        place = value.get("place")
        if not place:
            continue
        fallback = {"label": "a new place"} if place == "new" else {"label": str(place), "place": str(place)}
        labels = names.get((str(place), int(value.get("group", 0)))) or [(fallback, 1.0)]
        sure = float(r.get("confidence") or 0) * float(value.get("place_p", 1.0))
        out.append(Piece(at(r["start"]), at(r["end"]), "place", labels, sure))
    return out


def from_calendar(events: Iterable[dict[str, Any]]) -> list[Piece]:
    """The calendar's events with a time, each labelled by its title. An all-day event says nothing about a stretch."""
    out = []
    for e in events:
        if e.get("all_day"):
            continue
        title = str(e.get("title") or "").strip() or "event"
        out.append(Piece(at(e["start"]), at(e["end"]), "calendar", [({"label": title, **({"calendar": e["calendar"]} if e.get("calendar") else {})}, 1.0)]))
    return out


def screen_sessions(screen: Iterable[dict[str, Any]], merge_minutes: float) -> list[tuple[datetime, datetime]]:
    """The stretches with the screen on, from its on and off events, those less than [merge_minutes] apart joined. An on
    with no off after it is left out: when it went off is not known."""
    sessions: list[tuple[datetime, datetime]] = []
    on: datetime | None = None
    for item in sorted(screen, key=lambda i: i["at"]):
        moment = at(item["at"])
        if item.get("state") == "on":
            on = on or moment
        elif on is not None:
            if sessions and (on - sessions[-1][1]) <= timedelta(minutes=merge_minutes):
                sessions[-1] = (sessions[-1][0], moment)
            else:
                sessions.append((on, moment))
            on = None
    return sessions


def from_screen(screen: Iterable[dict[str, Any]], app_use: Iterable[dict[str, Any]], merge_minutes: float) -> list[Piece]:
    """Each stretch of phone use, labelled by the apps used in it, each by its share of the time; what the apps do not
    account for is `phone`."""
    uses = list(app_use)
    out = []
    for start, end in screen_sessions(screen, merge_minutes):
        length = (end - start).total_seconds()
        if length <= 0:
            continue
        seconds: dict[str, float] = {}
        names: dict[str, str] = {}
        for u in uses:
            u_start, u_end = at(u["start"]), at(u["end"])
            span = (u_end - u_start).total_seconds()
            inside = (min(end, u_end) - max(start, u_start)).total_seconds()
            if inside <= 0 or span <= 0:
                continue
            seconds[u["app"]] = seconds.get(u["app"], 0.0) + float(u.get("seconds") or 0) * inside / span
            names[u["app"]] = u.get("label") or names.get(u["app"]) or u["app"]
        total = sum(seconds.values())
        scale = length / total if total > length else 1.0
        labels = [({"label": names[a], "app": a}, s * scale / length) for a, s in sorted(seconds.items(), key=lambda x: -x[1]) if s > 0]
        rest = 1 - sum(p for _, p in labels)
        if rest > 1e-6:
            labels.append(({"label": "phone"}, rest))
        out.append(Piece(start, end, "phone", labels))
    return out


# --- cutting the day ---------------------------------------------------------------------------------------------------

def day_span(day: date, zone: Any, now: datetime | None = None) -> tuple[datetime, datetime]:
    """[day] from midnight to midnight in [zone], up to [now] when it is today."""
    start = datetime.combine(day, time(), zone)
    end = datetime.combine(day + timedelta(days=1), time(), zone)
    return start, min(end, now) if now is not None and now > start else end


def labels_of(start: datetime, end: datetime, pieces: list[Piece], s: SegmentSettings) -> list[tuple[dict[str, Any], float]]:
    """The segment's distribution: each label scores its source's weight times how sure the source is, its probability
    within the source, and how much of the segment the source covers; the scores, with `unknown_weight`, are made into
    probabilities. The same label from one source is added up. Best first, at most `max_labels`."""
    length = (end - start).total_seconds()
    scores: dict[str, tuple[dict[str, Any], float]] = {}
    for piece in pieces:
        if piece.gap:
            continue
        covered = (min(end, piece.end) - max(start, piece.start)).total_seconds() / length if length > 0 else 0.0
        if covered <= 0:
            continue
        weight = s.weights.get(piece.source, 0.0) * piece.sure * covered
        for value, p in piece.labels:
            labelled = {"source": piece.source, **value}
            key = json.dumps(labelled, sort_keys=True, ensure_ascii=False)
            scores[key] = (labelled, scores.get(key, (labelled, 0.0))[1] + weight * p)
    total = sum(v for _, v in scores.values()) + s.unknown_weight
    if total <= 0:
        return []
    ranked = sorted(((value, score / total) for value, score in scores.values() if score > 0), key=lambda x: (-x[1], x[0]["source"], x[0]["label"]))
    return ranked[: s.max_labels]


def cut(pieces: list[Piece], span: tuple[datetime, datetime], s: SegmentSettings) -> list[dict[str, Any]]:
    """The rows of one day ([span]) from what the sources say about it."""
    day_start, day_end = span
    inside = [p for p in pieces if p.end > day_start and p.start < day_end and p.end > p.start]
    marks = sorted({day_start, day_end} | {max(day_start, min(day_end, t)) for p in inside for t in (p.start, p.end)})
    stretches: list[tuple[datetime, datetime, Any]] = []
    for a, b in zip(marks, marks[1:]):
        over = [n for n, p in enumerate(inside) if p.start < b and p.end > a]
        held = frozenset(n for n in over if inside[n].source != "phone")
        key: Any = held or ("phone" if over else None)
        if stretches and stretches[-1][2] == key:
            stretches[-1] = (stretches[-1][0], b, key)
        else:
            stretches.append((a, b, key))
    rows = []
    for a, b, key in stretches:
        if key is None or (b - a) < timedelta(minutes=s.min_minutes):
            continue
        over = [p for p in inside if p.start < b and p.end > a]
        sources = sorted({p.source for p in over if not p.gap})
        read: dict[str, dict[str, str]] = {}
        for p in over:
            for kind in SOURCES.get(p.source, ()):
                read[kind] = {"start": a.isoformat(), "end": b.isoformat()}
        base = {"id": f"segment.{a.isoformat(timespec='minutes')}", "kind": "segment", "model": SEGMENT_MODEL, "version": SEGMENT_VERSION,
                "start": a.isoformat(), "end": b.isoformat(), "read": read}
        labels = labels_of(a, b, over, s)
        if not labels:
            if all(p.gap for p in over):
                rows.append({**base, "state": "no_data", "reason": "gap"})
            continue
        best, p_best = labels[0]
        value = {"label": best["label"], "source": best["source"], "minutes": round((b - a).total_seconds() / 60), "sources": sources}
        rows.append({**base, "value": value, "confidence": down(p_best), "alternatives": [{"value": v, "p": down(p)} for v, p in labels]})
    return rows


# --- a model's second look -------------------------------------------------------------------------------------------

def to_refine(rows: Iterable[dict[str, Any]], r: SegmentRefine) -> list[dict[str, Any]]:
    """The segments a model labels again: those the rules are less sure of than `below`, at most `max_per_night`."""
    return [row for row in rows if row.get("state", "inferred") == "inferred" and float(row.get("confidence") or 0) < r.below][: r.max_per_night]


def described(row: dict[str, Any]) -> str:
    """A segment as the model reads it: its times and what each source said, with how sure."""
    lines = [f"From {row['start']} to {row['end']} ({(row.get('value') or {}).get('minutes', '?')} min)."]
    for a in row.get("alternatives") or []:
        v = a.get("value") or {}
        extra = ", ".join(f"{k} {v[k]}" for k in ("category", "app", "calendar") if v.get(k))
        lines.append(f"- {v.get('source')}: {v.get('label')}{f' ({extra})' if extra else ''}, {round(float(a.get('p') or 0) * 100)} %")
    return "\n".join(lines)


def parse_labels(text: str) -> list[tuple[str, float]]:
    """The labels in a model's answer: a JSON list of {"label", "p"}, maybe inside other text. Probabilities are cut to add
    up to at most 1; anything that cannot be read is no label."""
    found = re.search(r"\[.*\]", text or "", re.S)
    if not found:
        return []
    try:
        items = json.loads(found.group(0))
    except ValueError:
        return []
    out: list[tuple[str, float]] = []
    for item in items if isinstance(items, list) else []:
        if not isinstance(item, dict):
            continue
        label, p = str(item.get("label") or "").strip(), item.get("p")
        if not label or not isinstance(p, int | float) or p <= 0:
            continue
        out.append((label[:80], min(1.0, float(p))))
    total = sum(p for _, p in out)
    return [(label, p / total) for label, p in out] if total > 1 else out


Labeller = Callable[[dict[str, Any]], Awaitable[str | None]]


def model_labeller(settings: Any, provider_of: Callable[[], Any]) -> Labeller:
    """A labeller on the `memory` role's model (the one that sums up conversations at night): the refine prompt and the
    segment as `described` says it; its answer is the text the model wrote."""

    async def label(row: dict[str, Any]) -> str | None:
        ref = settings.models[settings.memory_model]
        messages = [{"role": "system", "content": settings.learning.segments.refine.prompt}, {"role": "user", "content": described(row)}]
        text = ""
        async for item in provider_of().stream(messages, model=ref.model, temperature=ref.temperature):
            if isinstance(item, str):
                text += item
            elif isinstance(item, Restart):
                text = ""
        return text

    return label


async def refine_rows(rows: list[dict[str, Any]], labeller: Labeller, r: SegmentRefine) -> list[dict[str, Any]]:
    """The model's rows for the segments to refine (`to_refine`): the same stretch, its labels and its confidence, by
    REFINED_MODEL. A segment the model fails on, or answers nothing readable for, gets no row."""
    out = []
    for row in to_refine(rows, r):
        try:
            async with asyncio.timeout(r.timeout_seconds):
                answer = await labeller(row)
        except Exception:
            log.warning("labelling the segment %s again failed", row.get("id"), exc_info=True)
            continue
        labels = parse_labels(answer or "")
        if not labels:
            continue
        best, p_best = labels[0]
        out.append({"id": row["id"], "kind": "segment", "model": REFINED_MODEL, "version": REFINED_VERSION, "start": row["start"], "end": row["end"],
                    "read": row.get("read") or {}, "value": {"label": best, "source": "model", "minutes": (row.get("value") or {}).get("minutes"), "of": row["id"]},
                    "confidence": down(p_best), "alternatives": [{"value": {"label": label}, "p": down(p)} for label, p in labels]})
    return out


# --- what an agent reads -------------------------------------------------------------------------------------------

def lines(rows: Iterable[dict[str, Any]], refined: dict[str, dict[str, Any]] | None = None) -> list[str]:
    """The segments in a few words each for an agent: the times, the labels with their probabilities, and the model's
    second look when there is one."""
    out = []
    for row in rows:
        when = f"{row['start'][11:16]}-{row['end'][11:16]}"
        if row.get("state") == "no_data":
            out.append(f"  - {when}: no data")
            continue
        said = "; ".join(f"{(a['value'] or {}).get('source')}: {(a['value'] or {}).get('label')}{_kind(a['value'])} {round(float(a['p']) * 100)} %" for a in row.get("alternatives") or [])
        line = f"  - {when}: {said}"
        again = (refined or {}).get(row["id"])
        if again:
            line += f" (a model's second look: {again['value']['label']} {round(float(again['confidence']) * 100)} %)"
        out.append(line)
    return out


def _kind(value: dict[str, Any]) -> str:
    return f" ({value['category']})" if value.get("category") and value.get("category") != value.get("label") else ""
