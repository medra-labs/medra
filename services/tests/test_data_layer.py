"""The data layer (docs/DECISIONS.md, 2026-10-24): what happened (signals) apart from what is inferred, each inferred row
with its model, version, confidence and alternatives, and gaps recorded as no data. Coverage answers `data`, `no_data`
or `off` for every kind through one function, run here over the whole table of kinds. Every fixture is invented."""

import asyncio
from datetime import date, datetime, timedelta

import pytest
from fastapi.testclient import TestClient

from medra.learning.coverage import Coverage
from medra.learning.inferred import InferredError, InferredStore
from medra.learning.kinds import KINDS
from medra.learning.learners import SLEEP_MODEL, night_rows
from medra.learning.store import SignalStore
from medra.server import create_app
from medra.settings import Settings

from tests.test_learning import NOW, ZONE, day_of_screen, iso, learner_for, sample, settings_for, week_of_screen


class Clock:
    def __init__(self, at: datetime):
        self.at = at

    def __call__(self) -> datetime:
        return self.at


def span(hours_ago: float, hours: float) -> tuple[datetime, datetime]:
    start = NOW - timedelta(hours=hours_ago)
    return start, start + timedelta(hours=hours)


def collected(start: datetime, end: datetime) -> dict:
    return {"start": iso(start), "end": iso(end)}


# --- coverage: one answer for every kind ---------------------------------------------------------------------------

CASES = {
    # case: (kind on, coverage sent for the span, the answer)
    "on, collected": (True, True, "data"),
    "on, no batch": (True, False, "no_data"),
    "off": (False, False, "off"),
}


@pytest.mark.parametrize("case", list(CASES))
@pytest.mark.parametrize("kind", list(KINDS))
def test_coverage_answers_for_every_kind(tmp_path, kind, case):
    on, sent, answer = CASES[case]
    clock = Clock(NOW - timedelta(days=2))
    store = SignalStore(settings_for(tmp_path), clock)
    coverage = Coverage(store)
    if on:
        store.set_kind(kind, True)
    clock.at = NOW
    asked = span(6, 4)
    if sent:
        assert coverage.take({kind: [collected(*asked)]})[kind] == {"stored": 1, "refused": 0, "reason": None}
    assert coverage.state(kind, asked) == answer
    # One moment inside the span answers the same.
    assert coverage.state(kind, (asked[0] + timedelta(hours=1), asked[0] + timedelta(hours=1))) == answer


@pytest.mark.parametrize("kind", list(KINDS))
def test_coverage_of_a_kind_that_is_off_is_refused_and_a_server_off_is_off(tmp_path, kind):
    store = SignalStore(settings_for(tmp_path), lambda: NOW)
    coverage = Coverage(store)
    assert coverage.take({kind: [collected(*span(6, 4))]})[kind] == {"stored": 0, "refused": 1, "reason": "off"}
    assert not (tmp_path / "learning" / "coverage").exists()
    off = SignalStore(settings_for(tmp_path, enabled=False), lambda: NOW)
    assert Coverage(off).state(kind, span(6, 4)) == "off"


def test_a_partly_collected_span_is_no_data_below_the_setting(tmp_path):
    clock = Clock(NOW - timedelta(days=2))
    store = SignalStore(settings_for(tmp_path), clock)
    store.set_kind("screen", True)
    clock.at = NOW
    coverage = Coverage(store)
    asked = span(10, 10)
    coverage.take({"screen": [collected(asked[0], asked[0] + timedelta(hours=8)), collected(asked[0] + timedelta(hours=7), asked[0] + timedelta(hours=8, minutes=30))]})
    assert coverage.state("screen", asked) == "no_data"  # 8.5 of 10 hours, under 0.9
    assert coverage.gaps("screen", asked) == [(asked[0] + timedelta(hours=8, minutes=30), asked[1])]
    lenient = Coverage(SignalStore(settings_for(tmp_path, coverage=Settings().learning.coverage.model_copy(update={"min_fraction": 0.8})), clock))
    assert lenient.state("screen", asked) == "data"


def test_a_span_the_person_had_off_is_off_and_not_no_data(tmp_path):
    clock = Clock(NOW - timedelta(days=3))
    store = SignalStore(settings_for(tmp_path), clock)
    coverage = Coverage(store)
    store.set_kind("calendar", True)
    clock.at = NOW - timedelta(days=2)
    coverage.take({"calendar": [collected(NOW - timedelta(days=3), NOW - timedelta(days=2))]})
    store.set_kind("calendar", False)
    clock.at = NOW - timedelta(days=1)
    store.set_kind("calendar", True)
    clock.at = NOW
    assert coverage.state("calendar", (NOW - timedelta(days=3), NOW - timedelta(days=2))) == "data"
    assert coverage.state("calendar", (NOW - timedelta(days=2), NOW - timedelta(days=1))) == "off"
    assert coverage.state("calendar", (NOW - timedelta(hours=20), NOW - timedelta(hours=10))) == "no_data"
    # Half on and uncollected: no data. Before anything was turned on: off.
    assert coverage.state("calendar", (NOW - timedelta(days=1, hours=12), NOW - timedelta(hours=12))) == "no_data"
    assert coverage.state("calendar", (NOW - timedelta(days=5), NOW - timedelta(days=4))) == "off"
    store.set_kind("calendar", True)  # the same again is no change
    assert len(store.switched("calendar")) == 3


def test_coverage_across_midnight_is_kept_by_day_and_goes_with_the_kind(tmp_path):
    clock = Clock(NOW - timedelta(days=3))
    store = SignalStore(settings_for(tmp_path), clock)
    store.set_kind("screen", True)
    clock.at = NOW
    coverage = Coverage(store)
    night = (datetime(2026, 10, 21, 22, 0, tzinfo=ZONE), datetime(2026, 10, 22, 8, 0, tzinfo=ZONE))
    coverage.take({"screen": [collected(*night)]})
    assert store.days("screen", "coverage") == ["2026-10-21", "2026-10-22"]
    assert coverage.state("screen", night) == "data"
    assert store.delete("screen") == 0 and store.days("screen", "coverage") == []
    assert coverage.state("screen", night) == "no_data"


def test_coverage_keeps_its_kinds_retention(tmp_path):
    clock = Clock(NOW - timedelta(days=100))
    store = SignalStore(settings_for(tmp_path), clock)
    store.set_kind("notifications", True)
    coverage = Coverage(store)
    coverage.take({"notifications": [collected(clock.at, clock.at + timedelta(hours=1))]})
    clock.at = NOW
    store.sweep()
    assert store.days("notifications", "coverage") == []


def test_signals_and_coverage_over_http(tmp_path):
    s = settings_for(tmp_path)
    with TestClient(create_app(s)) as client:
        client.post("/signals/kinds/screen", json={"on": True})
        asked = span(5, 4)
        out = client.post("/signals", json={"signals": {"screen": [sample("screen", asked[0] + timedelta(hours=1))]}, "coverage": {"screen": [collected(*asked)], "calendar": [collected(*asked)]}}).json()
        assert out["kinds"]["screen"]["stored"] == 1
        assert out["coverage"]["screen"]["stored"] == 1 and out["coverage"]["calendar"]["reason"] == "off"
        # Collected and nothing happened: only coverage.
        quiet = client.post("/signals", json={"coverage": {"screen": [collected(asked[1], asked[1] + timedelta(minutes=30))]}}).json()
        assert quiet == {"kinds": {}, "coverage": {"screen": {"stored": 1, "refused": 0, "reason": None}}}
        bad = client.post("/signals", json={"coverage": {"screen": [{"start": iso(asked[1]), "end": iso(asked[0])}]}}).json()
        assert bad["coverage"]["screen"]["reason"] == "invalid"


# --- the inferred store ----------------------------------------------------------------------------------------------

def row(model: str, start: datetime, hours: float = 1, **kw) -> dict:
    return {"id": f"x.{start.isoformat()}", "kind": "visit", "model": model, "version": "1", "start": iso(start), "end": iso(start + timedelta(hours=hours)),
            "value": {"label": "place-a"}, "confidence": 0.85, "alternatives": [{"value": {"label": "place-a"}, "p": 0.85}, {"value": {"label": "place-b"}, "p": 0.1}],
            "read": {"points": {"start": iso(start), "end": iso(start + timedelta(hours=hours))}}, **kw}


@pytest.mark.parametrize("bad", [
    {"state": "no_data"},  # a gap has no value
    {"confidence": None},  # an inference says how sure it is
    {"value": None},
    {"alternatives": [{"value": {"label": "a"}, "p": 0.7}, {"value": {"label": "b"}, "p": 0.6}]},  # more than certain
    {"confidence": 1.2},
])
def test_an_inferred_row_is_never_more_certain_than_it_is(tmp_path, bad):
    inferred = InferredStore(settings_for(tmp_path), lambda: NOW)
    with pytest.raises(InferredError):
        inferred.replace("visit", "m1", NOW - timedelta(days=1), NOW, [row("m1", NOW - timedelta(hours=5), **bad)])
    assert inferred.kinds() == []


def test_a_gap_is_a_row_with_no_value(tmp_path):
    inferred = InferredStore(settings_for(tmp_path), lambda: NOW)
    gap = {"id": "x.gap", "kind": "visit", "model": "m1", "version": "1", "state": "no_data", "start": iso(NOW - timedelta(hours=4)), "end": iso(NOW), "reason": "not_collected"}
    assert inferred.replace("visit", "m1", NOW - timedelta(days=1), NOW, [gap]) == 1
    kept = inferred.read("visit", NOW.date(), NOW.date())
    assert kept[0]["state"] == "no_data" and "value" not in kept[0] and "confidence" not in kept[0] and kept[0]["at"]


def test_re_inference_replaces_a_models_rows_and_touches_nothing_else(tmp_path):
    s = settings_for(tmp_path)
    store = SignalStore(s, lambda: NOW)
    store.set_kind("screen", True)
    store.take({"screen": week_of_screen(3)})
    signal_files = {p: p.read_bytes() for p in (tmp_path / "learning" / "signals").rglob("*.jsonl")}
    inferred = InferredStore(s, lambda: NOW)
    day = datetime(2026, 10, 20, 0, 0, tzinfo=ZONE)
    window = (day, day + timedelta(days=2))
    inferred.replace("visit", "m1", *window, [row("m1", day + timedelta(hours=9)), row("m1", day + timedelta(days=1, hours=9))])
    inferred.replace("visit", "m2", *window, [row("m2", day + timedelta(hours=9), confidence=0.5, alternatives=[])])
    outside = day + timedelta(days=3, hours=9)
    inferred.replace("visit", "m1", outside - timedelta(hours=1), outside + timedelta(hours=1), [row("m1", outside)])
    # A better m1 infers again over the window: its old rows there go, m2's and m1's outside stay.
    assert inferred.replace("visit", "m1", *window, [row("m1", day + timedelta(hours=10), version="2")]) == 1
    kept = inferred.read("visit", date(2026, 10, 19), date(2026, 10, 25))
    assert [(r["model"], r["version"], r["start"][:16]) for r in kept] == [
        ("m2", "1", "2026-10-20T09:00"), ("m1", "2", "2026-10-20T10:00"), ("m1", "1", "2026-10-23T09:00")]
    assert {p: p.read_bytes() for p in (tmp_path / "learning" / "signals").rglob("*.jsonl")} == signal_files
    # A row of another model, kind or outside the window is refused and nothing changes.
    for wrong in (row("m2", day), {**row("m1", day), "kind": "place"}, row("m1", day + timedelta(days=5))):
        with pytest.raises(InferredError):
            inferred.replace("visit", "m1", *window, [row("m1", day + timedelta(hours=11)), wrong])
    assert inferred.read("visit", date(2026, 10, 19), date(2026, 10, 25)) == kept
    # Nothing new over the window deletes what m1 had there, and only that.
    inferred.replace("visit", "m1", *window, [])
    assert [r["model"] for r in inferred.read("visit", date(2026, 10, 19), date(2026, 10, 25))] == ["m2", "m1"]


def test_inferred_days_keep_their_retention(tmp_path):
    clock = Clock(NOW - timedelta(days=200))
    inferred = InferredStore(settings_for(tmp_path), clock)
    inferred.replace("visit", "m1", clock.at - timedelta(days=1), clock.at, [row("m1", clock.at - timedelta(hours=3))])
    clock.at = NOW
    assert inferred.sweep() == 1 and inferred.days("visit") == []


# --- the sleep rule's nights, and its gaps as no data -------------------------------------------------------------------

def test_the_sleep_rule_keeps_each_night_and_its_gaps(tmp_path):
    s = Settings().learning.sleep
    hole = [{"at": iso(datetime(2026, 10, 16, 21, 0, tzinfo=ZONE)), "state": "off"}, {"at": iso(datetime(2026, 10, 18, 9, 0, tzinfo=ZONE)), "state": "on"}]
    screen = hole + day_of_screen(date(2026, 10, 20)) + day_of_screen(date(2026, 10, 21))
    mornings = [date(2026, 10, d) for d in range(17, 22)]
    answers = {date(2026, 10, 19): "no_data", date(2026, 10, 18): "no_data"}
    rows = night_rows(screen, mornings, s, ZONE, lambda window: answers.get((window[1] - timedelta(hours=18)).date(), "off"))
    by_id = {r["id"]: r for r in rows}
    assert sorted(by_id) == ["night.2026-10-17", "night.2026-10-18", "night.2026-10-19", "night.2026-10-20", "night.2026-10-21"]
    assert by_id["night.2026-10-17"]["state"] == "no_data" and by_id["night.2026-10-17"]["reason"] == "longer_than_max_hours"
    assert by_id["night.2026-10-19"] == {**by_id["night.2026-10-19"], "state": "no_data", "reason": "not_collected"}
    night = by_id["night.2026-10-20"]
    assert night["model"] == SLEEP_MODEL and night["confidence"] == s.night_confidence and night["value"]["label"] == "sleep"
    assert sum(a["p"] for a in night["alternatives"]) == pytest.approx(1) and night["read"]["screen"]["start"].startswith("2026-10-19T18:00")
    # A night the person had the screen off says nothing.
    quiet = night_rows([], [date(2026, 10, 19)], s, ZONE, lambda window: "off")
    assert quiet == []


def test_the_consolidation_keeps_the_nights_only_for_a_learner_that_runs(tmp_path):
    clock = Clock(NOW - timedelta(days=20))
    learner = learner_for(tmp_path, clock)
    learner.store.set_kind("screen", True)
    clock.at = NOW
    learner.store.take({"screen": week_of_screen(6)})
    learner.consolidate()
    assert learner.inferred.kinds() == []  # the learner is not on
    learner.store.set_learner("sleep", True)
    assert learner.consolidate()["inferred"]["night"] == 13
    rows = learner.inferred.read("night", date(2026, 10, 1), NOW.date(), SLEEP_MODEL)
    states = {r["id"]: r["state"] for r in rows}
    assert [states[f"night.2026-10-{d}"] for d in range(18, 23)] == ["inferred"] * 5
    assert {states[f"night.2026-10-{d:02d}"] for d in range(10, 18)} == {"no_data"}  # on, and nothing came
    assert "night.2026-10-23" not in states and "night.2026-10-09" not in states  # tonight is still open
    signals = {p: p.read_bytes() for p in (tmp_path / "learning" / "signals").rglob("*.jsonl")}
    assert learner.consolidate()["inferred"]["night"] == 13  # again: the same rows, not twice
    assert len(learner.inferred.read("night", date(2026, 10, 1), NOW.date(), SLEEP_MODEL)) == 13
    assert {p: p.read_bytes() for p in (tmp_path / "learning" / "signals").rglob("*.jsonl")} == signals
    off = learner_for(tmp_path, clock)
    off.settings.learning = off.settings.learning.model_copy(update={"inferred": off.settings.learning.inferred.model_copy(update={"on": False})})
    assert off.consolidate()["inferred"] == {}


def test_the_consolidation_runs_once_a_day(tmp_path):
    clock = Clock(datetime(2026, 10, 23, 4, 0, tzinfo=ZONE))
    learner = learner_for(tmp_path, clock)
    learner.store.set_kind("screen", True)
    learner.store.set_learner("sleep", True)
    assert learner.due(clock.at)
    asyncio.run(learner.make("time"))
    assert not learner.due(clock.at)
    learner.store.set_kind("app_use", True)  # a change to the switches keeps the mark
    assert not learner.due(clock.at)
    clock.at += timedelta(days=1)
    assert learner.due(clock.at)
