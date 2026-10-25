"""Bringing in brain-tracker's history once, from a copy of its SQLite file (docs/plans/v1-and-phase-6.md, P5).

Nothing here is a store of its own. Location points, screen events and app use go into the signal store (store.py) as
the kinds the phone sends; nights and workouts go into the inferred store (inferred.py) as `night` and `visit` rows of
their own model, `import.<source>`, so the learners' rows and the import never replace each other. A workout becomes a
visit to the one place the person confirmed, or Medra named, as a gym; with none or several, it is skipped. Every item
and row written carries `source` (`learning.brain_tracker.source`), and `delete_source` takes them all out again.

`run` reports by default: per kind, how many rows it read, how many it would bring in, what it would skip and why, the
duplicates of what Medra already has (and of the import itself, and of an earlier import), and the dates. It writes only
with `apply=True`, which no command or endpoint passes. Commits are left to the GitHub connector; summaries, the diary
and the agenda are not signals (`skip_tables`).

    python -m medra.learning.importer [--db PATH]
"""

import argparse
import json
import sqlite3
import sys
from collections import Counter
from collections.abc import Callable, Iterable, Iterator
from dataclasses import dataclass, field
from datetime import date, datetime, timedelta, timezone, tzinfo
from pathlib import Path
from typing import Any
from zoneinfo import ZoneInfo

from medra.learning.inferred import InferredStore, Row
from medra.learning.kinds import KINDS, ItemError, admit, clean, day_of, kind_settings
from medra.learning.naming import CONFIRMED, NAME_MODEL
from medra.learning.store import SignalStore
from medra.learning.visits import VISIT_MODEL
from medra.settings import BrainTrackerImport, Settings

VERSION = "1"
SIGNAL_KINDS = ("points", "screen", "app_use")
ROW_KINDS = {"night": "night", "workout": "visit"}  # the import's kind, and the inferred kind it is kept as
ORDER = SIGNAL_KINDS + tuple(ROW_KINDS)


def model_of(source: str) -> str:
    return f"import.{source}"


# --- reading brain-tracker's values --------------------------------------------------------------------------------

def zone_of(c: BrainTrackerImport) -> tzinfo | None:
    """The zone local times are read in; None is the server's own, with its rules on each date."""
    return ZoneInfo(c.timezone) if c.timezone else None


def placed(moment: datetime, zone: tzinfo | None) -> datetime:
    return moment.astimezone(zone) if zone else moment.astimezone()


def instant(raw: Any, zone: tzinfo | None) -> datetime | None:
    """A moment brain-tracker kept: epoch milliseconds (or seconds), or ISO 8601 with or without an offset. A naive time
    is local. Zero, empty or unreadable is None."""
    if raw is None:
        return None
    text = str(raw).strip()
    try:
        if text.isdigit():
            n = int(text)
            if n <= 0:
                return None
            return placed(datetime.fromtimestamp(n / 1000 if n > 10**11 else n, timezone.utc), zone)
        moment = datetime.fromisoformat(text.replace("Z", "+00:00"))
    except (ValueError, OverflowError, OSError):
        return None
    if moment.tzinfo is None:
        return moment.replace(tzinfo=zone) if zone else moment.astimezone()
    return placed(moment, zone)


def local(day: Any, clock: Any, zone: tzinfo | None) -> datetime | None:
    """A local date (YYYY-MM-DD) and time (HH:MM) as a moment, or None when either is missing or unreadable."""
    if not day or not clock:
        return None
    try:
        moment = datetime.fromisoformat(f"{str(day).strip()}T{str(clock).strip()}")
    except ValueError:
        return None
    return moment.replace(tzinfo=zone) if zone else moment.astimezone()


def number(raw: Any) -> float | None:
    try:
        return float(raw) if raw is not None else None
    except (TypeError, ValueError):
        return None


@dataclass
class Found:
    """One row of the file as Medra would keep it (`item`), or why it cannot be (`reason`)."""

    kind: str
    item: dict[str, Any] | None = None
    reason: str | None = None
    when: datetime | None = None


# Each table brain-tracker has, in the order read (a workout's sessions before its older table, so a session wins).
def read_location(rows: list[sqlite3.Row], c: BrainTrackerImport, zone: tzinfo | None) -> Iterator[Found]:
    for r in rows:
        at = instant(r["timestamp"], zone)
        if at is None:
            yield Found("points", reason="bad_time")
            continue
        item = {"at": at.isoformat(), "lat": r["lat"], "lon": r["lon"], "source": c.source}
        if number(r["accuracy"]) is not None:
            item["accuracy_m"] = number(r["accuracy"])
        yield Found("points", item, when=at)


def read_screen_events(rows: list[sqlite3.Row], c: BrainTrackerImport, zone: tzinfo | None) -> Iterator[Found]:
    states = {"screen_on": "on", "screen_off": "off"}
    for r in rows:
        at = instant(r["timestamp"], zone)
        if at is None:
            yield Found("screen", reason="bad_time")
        elif r["event"] not in states:
            yield Found("screen", reason="unknown_event", when=at)
        else:
            yield Found("screen", {"at": at.isoformat(), "state": states[r["event"]], "source": c.source}, when=at)


def read_screentime(rows: list[sqlite3.Row], c: BrainTrackerImport, zone: tzinfo | None) -> Iterator[Found]:
    for r in rows:
        start, end = instant(r["period_start"], zone), instant(r["period_end"], zone)
        ms = number(r["duration_ms"])
        if start is None or end is None or ms is None:
            yield Found("app_use", reason="bad_time")
            continue
        yield Found("app_use", {"app": r["package"], "start": start.isoformat(), "end": end.isoformat(), "seconds": int(ms // 1000), "source": c.source}, when=start)


def sure(c: BrainTrackerImport, fuente: Any) -> float:
    return 1.0 if fuente in c.person_sources else c.estimated_confidence


def read_sueno(rows: list[sqlite3.Row], c: BrainTrackerImport, zone: tzinfo | None, max_hours: float) -> Iterator[Found]:
    for r in rows:
        morning = str(r["fecha"] or "")
        end = local(morning, r["hora_despertar"], zone)
        start = local(morning, r["hora_dormir"], zone)
        if start is None or end is None:
            yield Found("night", reason="no_time")
            continue
        if start >= end:  # went to sleep the evening before the morning it is kept under
            start = local((date.fromisoformat(morning) - timedelta(days=1)).isoformat(), r["hora_dormir"], zone)
        hours = (end - start).total_seconds() / 3600
        if not 0 < hours <= max_hours:
            yield Found("night", reason="invalid", when=start)
            continue
        p = sure(c, r["fuente"])
        alternatives = [{"value": {"label": "sleep"}, "p": p}] + ([{"value": {"label": "phone_aside"}, "p": round(1 - p, 6)}] if p < 1 else [])
        row = {"id": f"night.{morning}", "kind": "night", "model": model_of(c.source), "version": VERSION, "source": c.source,
               "start": start.isoformat(), "end": end.isoformat(), "value": {"label": "sleep", "morning": morning, "hours": round(hours, 2)},
               "confidence": p, "alternatives": alternatives}
        yield Found("night", row, when=start)


def workout(r: sqlite3.Row, c: BrainTrackerImport, zone: tzinfo | None) -> Found:
    """A session or a workout as a visit row with no place yet: `plan` puts it at the gym."""
    start = local(r["fecha"], r["hora_inicio"], zone)
    if start is None:
        return Found("workout", reason="no_time")
    keys = r.keys()
    end = local(r["fecha"], r["hora_fin"], zone) if "hora_fin" in keys else None
    minutes = number(r["duracion_min"])
    if end is None or end <= start:
        if not minutes or minutes <= 0:
            return Found("workout", reason="no_duration", when=start)
        end = start + timedelta(minutes=minutes)
    value: dict[str, Any] = {"label": "workout", "minutes": round((end - start).total_seconds() / 60)}
    if r["tipo"]:
        value["activity"] = str(r["tipo"])
    if "intensidad" in keys and r["intensidad"]:
        value["intensity"] = str(r["intensidad"])
    p = sure(c, r["fuente"])
    row = {"id": f"visit.{model_of(c.source)}.{start.isoformat(timespec='minutes')}", "kind": "visit", "model": model_of(c.source), "version": VERSION,
           "source": c.source, "start": start.isoformat(), "end": end.isoformat(), "value": value, "confidence": p}
    return Found("workout", row, when=start)


READERS: dict[str, Callable[..., Iterator[Found]]] = {
    "location": read_location,
    "screen_events": read_screen_events,
    "screentime": read_screentime,
    "sueno": read_sueno,
    "sesiones": lambda rows, c, zone: (workout(r, c, zone) for r in rows),
    "entrenos": lambda rows, c, zone: (workout(r, c, zone) for r in rows),
}


# --- the plan -------------------------------------------------------------------------------------------------------

@dataclass
class Tally:
    rows: int = 0
    skipped: Counter[str] = field(default_factory=Counter)
    duplicates: Counter[str] = field(default_factory=Counter)  # medra, import, already_imported
    keep: list[dict[str, Any]] = field(default_factory=list)
    seen: list[datetime] = field(default_factory=list)
    refused: str | None = None  # why the store would refuse the kind now (kinds.admit): nothing of it is written then

    def report(self, kind: str) -> dict[str, Any]:
        days = sorted(day_of_row(kind, i) for i in self.keep)
        seen = sorted(m.date().isoformat() for m in self.seen)
        return {"rows": self.rows, **({"refused": self.refused} if self.refused else {}), "would_import": len(self.keep), "skipped": dict(self.skipped), "duplicates": dict(self.duplicates),
                "range": [seen[0], seen[-1]] if seen else None, "import_range": [days[0], days[-1]] if days else None}


def day_of_row(kind: str, item: dict[str, Any]) -> str:
    return day_of(kind, item) if kind in KINDS else datetime.fromisoformat(item["start"]).date().isoformat()


@dataclass
class Plan:
    source: str
    db: str
    kinds: dict[str, Tally]
    tables: dict[str, dict[str, Any]]
    notes: list[str]

    def report(self, applied: dict[str, int] | None = None) -> dict[str, Any]:
        out = {"source": self.source, "db": self.db, "mode": "import" if applied is not None else "dry_run",
               "kinds": {k: t.report(k) for k, t in self.kinds.items()}, "tables": self.tables, "notes": self.notes}
        if applied is not None:
            out["written"] = applied
        return out


def gyms(c: BrainTrackerImport, inferred: InferredStore, since: date, until: date) -> set[tuple[str, int]]:
    """The places (and group) the person confirmed, or Medra named, as `workout_category`; or `workout_place` when set."""
    rows = inferred.read("place_name", since, until, NAME_MODEL)
    if c.workout_place:
        found = {(c.workout_place, int((r.get("value") or {}).get("group", 0))) for r in rows if (r.get("value") or {}).get("place") == c.workout_place}
        return found or {(c.workout_place, 0)}
    out = set()
    for r in rows:
        v = r.get("value") or {}
        if r.get("state", "inferred") == "inferred" and v.get("status") in (CONFIRMED, "named") and v.get("category") == c.workout_category and v.get("place"):
            out.add((str(v["place"]), int(v.get("group", 0))))
    return out


def overlap_minutes(a: dict[str, Any], b: dict[str, Any]) -> float:
    start = max(datetime.fromisoformat(a["start"]), datetime.fromisoformat(b["start"]))
    end = min(datetime.fromisoformat(a["end"]), datetime.fromisoformat(b["end"]))
    return (end - start).total_seconds() / 60


def near(row: dict[str, Any], rows: Iterable[dict[str, Any]], minutes: int) -> bool:
    """Whether one of [rows] starts at most [minutes] from [row]: the same workout kept twice."""
    start = datetime.fromisoformat(row["start"])
    return any(abs((datetime.fromisoformat(r["start"]) - start).total_seconds()) <= minutes * 60 for r in rows)


def plan_signals(settings: Settings, store: SignalStore, kind: str, found: list[Found], tally: Tally, today: date) -> None:
    source = settings.learning.brain_tracker.source
    tally.refused = admit(settings, store.switches()["kinds"], kind)
    oldest = (today - timedelta(days=kind_settings(settings, kind).retention_days)).isoformat()
    key = KINDS[kind].key
    existing: dict[str, dict[str, dict[str, Any]]] = {}
    taken: set[str] = set()
    for f in found:
        if f.item is None:
            tally.skipped[f.reason or "invalid"] += 1
            continue
        try:
            item, _ = clean(settings, kind, f.item)
        except ItemError:
            tally.skipped["invalid"] += 1
            continue
        day = day_of(kind, item)
        if day < oldest:
            tally.skipped["older_than_retention"] += 1
            continue
        if day not in existing:
            existing[day] = {key(i): i for i in store._read_day(kind, day)}
        k = key(item)
        if k in existing[day]:
            tally.duplicates["already_imported" if existing[day][k].get("source") == source else "medra"] += 1
        elif k in taken:
            tally.duplicates["import"] += 1
        else:
            taken.add(k)
            tally.keep.append(item)


def plan_rows(settings: Settings, inferred: InferredStore, kind: str, found: list[Found], tally: Tally, today: date) -> None:
    lr, c = settings.learning, settings.learning.brain_tracker
    model = model_of(c.source)
    oldest = today - timedelta(days=lr.inferred.retention_days)
    stored = ROW_KINDS[kind]
    before = inferred.read(stored, oldest - timedelta(days=1), today + timedelta(days=1))
    mine = {r["id"]: r for r in before if r.get("model") == model}
    theirs = [r for r in before if r.get("model") != model and r.get("state", "inferred") == "inferred"]
    tally.refused = None if lr.enabled else "server_off"
    places = gyms(c, inferred, oldest, today) if kind == "workout" else set()
    kept: list[dict[str, Any]] = []
    for f in found:
        if f.item is None:
            tally.skipped[f.reason or "invalid"] += 1
            continue
        row = dict(f.item)
        if datetime.fromisoformat(row["start"]).date() < oldest:
            tally.skipped["older_than_retention"] += 1
            continue
        if kind == "workout":
            if len(places) != 1:
                tally.skipped["no_named_gym" if not places else "several_gyms"] += 1
                continue
            place, group = next(iter(places))
            row["value"] = {**row["value"], "place": place, "group": group}
        try:
            row = Row.model_validate(row).model_dump(mode="json", exclude_none=True)
        except ValueError:
            tally.skipped["invalid"] += 1
            continue
        if row["id"] in mine:
            tally.duplicates["already_imported"] += 1
        elif kind == "night" and any((r.get("value") or {}).get("morning") == row["value"]["morning"] for r in theirs):
            tally.duplicates["medra"] += 1
        elif kind == "night" and any(r["id"] == row["id"] for r in kept):
            tally.duplicates["import"] += 1
        elif kind == "workout" and any(r.get("model") == VISIT_MODEL and (r.get("value") or {}).get("place") == row["value"]["place"]
                                       and overlap_minutes(r, row) >= min(c.duplicate_minutes, row["value"]["minutes"]) for r in theirs):
            tally.duplicates["medra"] += 1
        elif kind == "workout" and near(row, mine.values(), c.duplicate_minutes):
            tally.duplicates["already_imported"] += 1
        elif kind == "workout" and near(row, kept, c.duplicate_minutes):
            tally.duplicates["import"] += 1
        else:
            kept.append(row)
    tally.keep = kept


def plan(settings: Settings, store: SignalStore, inferred: InferredStore, db: Path, now: datetime) -> Plan:
    """What importing [db] would do, with nothing written. The file is opened read-only."""
    c = settings.learning.brain_tracker
    zone = zone_of(c)
    found: dict[str, list[Found]] = {k: [] for k in ORDER}
    tables: dict[str, dict[str, Any]] = {}
    con = sqlite3.connect(f"file:{db}?mode=ro", uri=True)
    con.row_factory = sqlite3.Row
    try:
        names = [r[0] for r in con.execute("select name from sqlite_master where type = 'table' and name not like 'sqlite_%' order by name")]
        for name in sorted(names, key=lambda n: (list(READERS).index(n) if n in READERS else len(READERS), n)):
            rows = con.execute(f'select * from "{name}"').fetchall()
            if name in c.skip_tables:
                tables[name] = {"rows": len(rows), "skipped": c.skip_tables[name]}
            elif name not in READERS:
                tables[name] = {"rows": len(rows), "skipped": "not_mapped"}
            else:
                reader = READERS[name]
                got = list(reader(rows, c, zone, settings.learning.sleep.max_hours) if name == "sueno" else reader(rows, c, zone))
                tables[name] = {"rows": len(rows), "kind": got[0].kind if got else None}
                for f in got:
                    found[f.kind].append(f)
    finally:
        con.close()
    today = now.date()
    kinds: dict[str, Tally] = {}
    for kind in ORDER:
        tally = Tally(rows=len(found[kind]), seen=[f.when for f in found[kind] if f.when is not None])
        if kind in SIGNAL_KINDS:
            plan_signals(settings, store, kind, found[kind], tally, today)
        else:
            plan_rows(settings, inferred, kind, found[kind], tally, today)
        kinds[kind] = tally
    notes = [f"{t}: left to the GitHub connector" for t, why in c.skip_tables.items() if why == "github_connector" and t in tables]
    off = [k for k, t in kinds.items() if t.refused]
    if off:
        notes.append(f"refused now ({', '.join(off)}): counted as they would come in once on, and not written while refused")
    notes.append(f"nights and workouts are kept as rows of {model_of(c.source)}; the learners and the day's segments read only their own models")
    return Plan(c.source, str(db), kinds, tables, notes)


def write(settings: Settings, store: SignalStore, inferred: InferredStore, p: Plan) -> dict[str, int]:
    """Writes what [p] would bring in. Signals go through the store's own batch, in batches of `max_batch_items`; rows are
    added beside what the import wrote before, never in place of the learners' rows."""
    out: dict[str, int] = {}
    size = settings.learning.max_batch_items
    model = model_of(p.source)
    for kind, tally in p.kinds.items():
        if not tally.keep or tally.refused:
            continue
        if kind in SIGNAL_KINDS:
            stored = 0
            for i in range(0, len(tally.keep), size):
                stored += store.take({kind: tally.keep[i:i + size]})[kind]["stored"]
            out[kind] = stored
            continue
        stored_kind = ROW_KINDS[kind]
        starts = [datetime.fromisoformat(r["start"]) for r in tally.keep]
        since, until = min(starts), max(starts) + timedelta(seconds=1)
        before = [r for r in inferred.read(stored_kind, since.date() - timedelta(days=1), until.date() + timedelta(days=1), model)
                  if since <= datetime.fromisoformat(r["start"]) < until]
        out[kind] = inferred.replace(stored_kind, model, since, until, before + tally.keep) - len(before)
    return out


def run(settings: Settings, db: Path | None = None, apply: bool = False, now: datetime | None = None) -> dict[str, Any]:
    """The import's report. Dry-run unless [apply]: then it also writes, and says how much went in."""
    moment = now or datetime.now().astimezone()
    store = SignalStore(settings, lambda: moment)
    inferred = InferredStore(settings, lambda: moment)
    path = db or settings.learning.brain_tracker.db
    if not path.exists():
        raise FileNotFoundError(f"no file at {path}")
    p = plan(settings, store, inferred, path, moment)
    return p.report(write(settings, store, inferred, p) if apply else None)


def delete_source(settings: Settings, source: str | None = None) -> dict[str, dict[str, int]]:
    """Takes out everything an import tagged with [source] (`learning.brain_tracker.source` by default): its signals and
    its rows. What the phone sent and the learners inferred stays."""
    tag = source or settings.learning.brain_tracker.source
    return {"signals": SignalStore(settings).delete_source(tag), "inferred": InferredStore(settings).delete_source(tag)}


def main(argv: list[str] | None = None) -> int:
    from medra.settings import load_settings

    parser = argparse.ArgumentParser(prog="python -m medra.learning.importer", description="What importing brain-tracker's history would bring in. It writes nothing.")
    parser.add_argument("--db", type=Path, help="the copy of brain-tracker's SQLite file (default: learning.brain_tracker.db)")
    args = parser.parse_args(argv)
    try:
        print(json.dumps(run(load_settings(), args.db), indent=2, ensure_ascii=False))
    except (FileNotFoundError, sqlite3.Error) as error:
        print(error, file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
