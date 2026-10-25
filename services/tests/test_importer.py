"""The brain-tracker import (learning/importer.py) over a made-up SQLite file with brain-tracker's tables: every kind it
brings in, skips, finds a duplicate of and deletes by source. Every row here is invented."""

import sqlite3
from datetime import datetime, timedelta

import pytest

from medra.learning.importer import delete_source, main, model_of, run
from medra.learning.inferred import InferredStore
from medra.learning.learners import SLEEP_MODEL
from medra.learning.naming import NAME_MODEL
from medra.learning.store import SignalStore
from medra.learning.visits import VISIT_MODEL
from medra.settings import BrainTrackerImport
from tests.test_learning import NOW, ZONE, iso, on_all, settings_for

SCHEMA = """
CREATE TABLE location (id INTEGER PRIMARY KEY AUTOINCREMENT, lat REAL NOT NULL, lon REAL NOT NULL, accuracy REAL, timestamp TEXT NOT NULL, battery REAL, received_at TEXT NOT NULL);
CREATE TABLE screentime (id INTEGER PRIMARY KEY AUTOINCREMENT, package TEXT NOT NULL, duration_ms INTEGER NOT NULL, period_start TEXT NOT NULL, period_end TEXT NOT NULL, received_at TEXT NOT NULL);
CREATE TABLE screen_events (id INTEGER PRIMARY KEY AUTOINCREMENT, event TEXT NOT NULL, timestamp TEXT NOT NULL, received_at TEXT NOT NULL);
CREATE TABLE entrenos (id INTEGER PRIMARY KEY AUTOINCREMENT, fecha TEXT NOT NULL, hora_inicio TEXT, duracion_min INTEGER, tipo TEXT DEFAULT 'boxeo', fuente TEXT DEFAULT 'auto', created_at TEXT);
CREATE TABLE sueno (id INTEGER PRIMARY KEY AUTOINCREMENT, fecha TEXT NOT NULL, hora_dormir TEXT, hora_despertar TEXT, duracion_min INTEGER, fuente TEXT DEFAULT 'auto', created_at TEXT);
CREATE TABLE sesiones (id INTEGER PRIMARY KEY AUTOINCREMENT, fecha TEXT NOT NULL, tipo TEXT NOT NULL, hora_inicio TEXT, hora_fin TEXT, duracion_min INTEGER, intensidad TEXT DEFAULT 'media', notas TEXT DEFAULT '', fuente TEXT DEFAULT 'manual', created_at TEXT);
CREATE TABLE codigo (fecha TEXT, repo TEXT, num_commits INTEGER, descripcion TEXT);
CREATE TABLE diario (archivo TEXT PRIMARY KEY, fecha TEXT, estado TEXT, nivel INTEGER, esencia TEXT, generado TEXT);
"""


def ms(moment: datetime) -> str:
    return str(int(moment.timestamp() * 1000))


def at(day: int, hh: int, mm: int = 0, month: int = 10) -> datetime:
    return datetime(2026, month, day, hh, mm, tzinfo=ZONE)


SCREEN_ON = at(20, 9)
PHONE_SCREEN = at(20, 10)  # the phone already sent this one


def make_db(path) -> None:
    con = sqlite3.connect(path)
    con.executescript(SCHEMA)
    point = at(20, 12)
    con.executemany("insert into location (lat, lon, accuracy, timestamp, received_at) values (?, ?, ?, ?, '')", [
        (40.1, -3.5, 20.0, ms(point), ),
        (40.1, -3.5, 20.0, ms(point), ),  # sent twice to brain-tracker
        (40.1, -3.5, 20.0, "0", ),
        (40.1, -3.5, 20.0, ms(at(1, 12, month=8)), ),  # beyond the points' retention
        (40.2, -3.4, 15.0, "2026-10-21T10:00:00Z", ),
    ])
    con.executemany("insert into screen_events (event, timestamp, received_at) values (?, ?, '')", [
        ("screen_on", ms(SCREEN_ON)),
        ("screen_off", ms(SCREEN_ON + timedelta(minutes=5))),
        ("screen_dim", ms(SCREEN_ON + timedelta(minutes=6))),
        ("screen_on", ms(at(1, 9, month=7))),
        ("screen_on", ms(PHONE_SCREEN)),
    ])
    con.executemany("insert into screentime (package, duration_ms, period_start, period_end, received_at) values (?, ?, ?, ?, '')", [
        ("org.example.notes", 600_000, "2026-10-20T08:00:00Z", "2026-10-20T09:00:00Z"),
        ("org.example.chat", 7_200_000, "2026-10-20T08:00:00Z", "2026-10-20T09:00:00Z"),  # longer than its hour
    ])
    con.executemany("insert into sueno (fecha, hora_dormir, hora_despertar, duracion_min, fuente) values (?, ?, ?, ?, ?)", [
        ("2026-10-21", "23:30", "07:30", 480, "manual"),
        ("2026-10-20", "00:30", "08:00", 450, "screen_events"),
        ("2026-10-19", None, None, 400, "manual"),
        ("2026-10-18", "23:00", "07:00", 480, "screen_events"),  # Medra's own rule already has this night
    ])
    con.executemany("insert into sesiones (fecha, tipo, hora_inicio, hora_fin, duracion_min, fuente) values (?, ?, ?, ?, ?, ?)", [
        ("2026-10-21", "yoga", "18:30", None, 60, "manual"),
        ("2026-10-22", "yoga", None, None, 60, "manual"),
        ("2026-10-15", "yoga", "18:00", "19:00", None, "auto"),  # Medra found this visit itself
    ])
    con.execute("insert into entrenos (fecha, hora_inicio, duracion_min, tipo, fuente) values ('2026-10-21', '18:40', 50, 'yoga', 'auto')")
    con.execute("insert into codigo values ('2026-10-21', 'example/repo', 3, 'made up')")
    con.commit()
    con.close()


def gym_row(place: str, start: datetime) -> dict:
    return {"id": f"place_name.{place}.0", "kind": "place_name", "model": NAME_MODEL, "version": "1", "start": start.isoformat(),
            "end": (start + timedelta(hours=1)).isoformat(), "value": {"place": place, "group": 0, "status": "confirmed", "name": "Made-up Gym", "category": "gym"},
            "confidence": 1.0}


@pytest.fixture
def world(tmp_path):
    db = tmp_path / "bt.db"
    make_db(db)
    s = settings_for(tmp_path, brain_tracker=BrainTrackerImport(db=db, timezone="Europe/Madrid"))
    store, inferred = SignalStore(s, lambda: NOW), InferredStore(s, lambda: NOW)
    on_all(store)
    store.take({"screen": [{"at": iso(PHONE_SCREEN), "state": "on"}]})
    inferred.replace("place_name", NAME_MODEL, at(1, 0), NOW, [gym_row("p1", at(10, 18))])
    inferred.replace("night", SLEEP_MODEL, at(17, 0), NOW, [{"id": "night.2026-10-18", "kind": "night", "model": SLEEP_MODEL, "version": "1",
                     "start": at(17, 23, 10).isoformat(), "end": at(18, 7).isoformat(), "value": {"label": "sleep", "morning": "2026-10-18", "hours": 7.8}, "confidence": 0.6}])
    inferred.replace("visit", VISIT_MODEL, at(15, 0), NOW, [{"id": "visit.x", "kind": "visit", "model": VISIT_MODEL, "version": "1",
                     "start": at(15, 17, 55).isoformat(), "end": at(15, 19, 5).isoformat(), "value": {"label": "stay", "lat": 40.1, "lon": -3.49, "place": "p1", "group": 0}, "confidence": 0.8}])
    return s, store, inferred


# kind: (rows, would_import, skipped, duplicates)
TABLE = {
    "points": (5, 2, {"bad_time": 1, "older_than_retention": 1}, {"import": 1}),
    "screen": (5, 2, {"unknown_event": 1, "older_than_retention": 1}, {"medra": 1}),
    "app_use": (2, 1, {"invalid": 1}, {}),
    "night": (4, 2, {"no_time": 1}, {"medra": 1}),
    "workout": (4, 1, {"no_time": 1}, {"import": 1, "medra": 1}),
}


@pytest.mark.parametrize("kind", list(TABLE))
def test_a_dry_run_counts_each_kind_and_writes_nothing(world, kind):
    s, store, inferred = world
    before = [store.days(k) for k in TABLE if k in ("points", "screen", "app_use")]
    report = run(s, now=NOW)
    rows, would, skipped, duplicates = TABLE[kind]
    got = report["kinds"][kind]
    assert report["mode"] == "dry_run"
    assert (got["rows"], got["would_import"], got["skipped"], got["duplicates"]) == (rows, would, skipped, duplicates)
    assert "refused" not in got
    assert [store.days(k) for k in TABLE if k in ("points", "screen", "app_use")] == before
    assert inferred.read("night", at(1, 0).date(), NOW.date(), model_of("brain-tracker")) == []


def test_tables_say_what_they_become_and_why_one_is_left_out(world):
    s, *_ = world
    tables = run(s, now=NOW)["tables"]
    assert tables["codigo"] == {"rows": 1, "skipped": "github_connector"}
    assert tables["diario"]["skipped"] == "not_a_signal"
    assert tables["sesiones"]["kind"] == tables["entrenos"]["kind"] == "workout"
    assert tables["sueno"]["kind"] == "night"


@pytest.mark.parametrize("kind", list(TABLE))
def test_import_then_again_then_delete_by_source(world, kind):
    s, store, inferred = world
    report = run(s, apply=True, now=NOW)
    assert report["written"][kind] == TABLE[kind][1]
    again = run(s, now=NOW)["kinds"][kind]
    assert again["would_import"] == 0
    assert again["duplicates"].get("already_imported") == TABLE[kind][1] + TABLE[kind][3].get("import", 0)  # a copy of an imported item is one too
    gone = delete_source(s)
    where = "signals" if kind in ("points", "screen", "app_use") else "inferred"
    stored = {"night": "night", "workout": "visit"}.get(kind, kind)
    assert gone[where][stored] == TABLE[kind][1]
    assert run(s, now=NOW)["kinds"][kind]["would_import"] == TABLE[kind][1]


def test_what_medra_had_stays_through_import_and_delete(world):
    s, store, inferred = world
    run(s, apply=True, now=NOW)
    delete_source(s)
    assert [i for i in store.read("screen", at(20, 0).date(), NOW.date())] == [{"at": iso(PHONE_SCREEN), "state": "on"}]
    assert [r["model"] for r in inferred.read("night", at(17, 0).date(), NOW.date())] == [SLEEP_MODEL]
    assert [r["model"] for r in inferred.read("visit", at(15, 0).date(), NOW.date())] == [VISIT_MODEL]


def test_an_imported_workout_is_a_visit_to_the_gym(world):
    s, store, inferred = world
    run(s, apply=True, now=NOW)
    [row] = inferred.read("visit", at(21, 0).date(), at(21, 0).date(), model_of("brain-tracker"))
    assert row["value"]["place"] == "p1" and row["value"]["activity"] == "yoga" and row["value"]["minutes"] == 60
    assert row["source"] == "brain-tracker" and row["confidence"] == 1.0
    assert row["start"] == at(21, 18, 30).isoformat()


def test_a_night_before_midnight_starts_the_day_before(world):
    s, store, inferred = world
    run(s, apply=True, now=NOW)
    night = next(r for r in inferred.read("night", at(20, 0).date(), at(21, 0).date(), model_of("brain-tracker")) if r["id"] == "night.2026-10-21")
    assert night["start"] == at(20, 23, 30).isoformat() and night["value"]["hours"] == 8.0


def test_workouts_need_exactly_one_gym(world):
    s, store, inferred = world
    inferred.replace("place_name", NAME_MODEL, at(1, 0), NOW, [])
    assert run(s, now=NOW)["kinds"]["workout"]["skipped"] == {"no_time": 1, "no_named_gym": 3}
    inferred.replace("place_name", NAME_MODEL, at(1, 0), NOW, [gym_row("p1", at(10, 18)), gym_row("p2", at(11, 18))])
    assert run(s, now=NOW)["kinds"]["workout"]["skipped"] == {"no_time": 1, "several_gyms": 3}
    s.learning.brain_tracker.workout_place = "p2"
    assert run(s, now=NOW)["kinds"]["workout"]["would_import"] == 2  # p2 has no visit Medra found, and one is the same session


def test_a_kind_that_is_off_is_counted_but_not_written(world):
    s, store, inferred = world
    store.set_kind("points", False)
    report = run(s, apply=True, now=NOW)
    assert report["kinds"]["points"]["refused"] == "off"
    assert report["kinds"]["points"]["would_import"] == 2
    assert "points" not in report["written"]
    assert store.days("points") == []


def test_the_command_only_reports(world, tmp_path, monkeypatch, capsys):
    s, store, *_ = world
    monkeypatch.setattr("medra.settings.load_settings", lambda: s)
    assert main(["--db", str(s.learning.brain_tracker.db)]) == 0
    assert '"mode": "dry_run"' in capsys.readouterr().out
    assert store.days("points") == []
    assert main(["--db", str(tmp_path / "none.db")]) == 1
