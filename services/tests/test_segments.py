"""The day cut into segments (learning/segments.py) and a visit that ended as an event (learning/visit_events.py), over
synthetic days in the made-up town of tests/test_visits.py. Every name, title and coordinate here is invented."""

from datetime import date, datetime, timedelta

import pytest

from medra.learning.inferred import Row
from medra.learning.segments import (
    REFINED_MODEL,
    SEGMENT_MODEL,
    cut,
    day_span,
    from_calendar,
    from_nights,
    from_screen,
    from_visits,
    parse_labels,
    place_labels,
    refine_rows,
    screen_sessions,
)
from medra.learning.visit_events import Ended, ended, new_visits
from medra.learning.visits import Stay, usable
from medra.notify.sources import routine_when
from medra.settings import SegmentRefine, SegmentSettings, Settings, VisitSettings
from medra.wake.routines import MATCH_KEYS, EventKind, EventRule, Routine
from tests.test_data_layer import Clock
from tests.test_learning import ZONE, iso, learner_for
from tests.test_visits import CLASS, GYM, HOME, at, day_trace, points_learner, send, stay_points, travel
from tests.test_wake import World

DAY = date(2026, 10, 20)


def t(hh: int, mm: int = 0, day: date = DAY) -> datetime:
    return at(day, hh, mm)


# --- what each source says, and the cut -----------------------------------------------------------------------------

NIGHT = {"start": iso(t(0, 30)), "end": iso(t(7, 30)), "confidence": 0.6, "value": {"label": "sleep"}}
NAMES = [{"value": {"place": "p2", "group": 0, "status": "ask", "why": "unsure", "name": "Facultad Inventada"}, "confidence": 0.7,
          "alternatives": [{"value": {"name": "Facultad Inventada", "category": "education"}, "p": 0.7}, {"value": {"name": "Cafetería Ficticia", "category": "cafe"}, "p": 0.2}]}]
VISITS = [
    {"start": iso(t(8, 50)), "end": iso(t(11, 10)), "confidence": 0.8, "value": {"place": "p2", "group": 0, "place_p": 0.9}},
    {"state": "no_data", "start": iso(t(15)), "end": iso(t(17))},
]
EVENTS = [
    {"id": "e1", "start": iso(t(9)), "end": iso(t(11)), "title": "Seminario de grafos"},
    {"id": "e2", "start": iso(t(0)), "end": iso(t(0, day=DAY + timedelta(days=1))), "all_day": True, "title": "Fiesta inventada"},
]
SCREEN = [{"at": iso(t(12)), "state": "on"}, {"at": iso(t(12, 20)), "state": "off"}, {"at": iso(t(12, 25)), "state": "on"}, {"at": iso(t(12, 30)), "state": "off"}]
APPS = [{"app": "com.example.chat", "label": "Charla", "start": iso(t(12)), "end": iso(t(12, 30)), "seconds": 600}]


def the_day(s: SegmentSettings | None = None) -> list[dict]:
    s = s or SegmentSettings()
    pieces = from_nights([NIGHT]) + from_visits(VISITS, place_labels(NAMES)) + from_calendar(EVENTS) + from_screen(SCREEN, APPS, s.screen_merge_minutes)
    return cut(pieces, day_span(DAY, ZONE), s)


def by_time(rows: list[dict]) -> dict[str, dict]:
    return {f"{r['start'][11:16]}-{r['end'][11:16]}": r for r in rows}


def test_a_day_is_cut_where_its_sources_start_and_end():
    rows = by_time(the_day())
    # Nothing covers 00:00-00:30, 07:30-08:50, 11:10-12:00 or after 17:00: no row claims anything there.
    assert list(rows) == ["00:30-07:30", "08:50-09:00", "09:00-11:00", "11:00-11:10", "12:00-12:30", "15:00-17:00"]
    for row in rows.values():
        Row.model_validate({**row, "model": SEGMENT_MODEL})  # every row is one the inferred store takes


def test_each_segment_has_a_distribution_of_open_labels_and_a_confidence():
    rows = by_time(the_day())
    night = rows["00:30-07:30"]
    assert night["value"]["label"] == "sleep" and night["confidence"] == pytest.approx(0.6 / 0.8, abs=1e-3)  # sleep's own 0.6, and the unknown
    seminar = rows["09:00-11:00"]
    labels = [(a["value"]["source"], a["value"]["label"]) for a in seminar["alternatives"]]
    assert labels == [("calendar", "Seminario de grafos"), ("place", "Facultad Inventada"), ("place", "Cafetería Ficticia")]
    assert seminar["value"]["sources"] == ["calendar", "place"]
    assert seminar["alternatives"][1]["value"]["category"] == "education"
    assert sum(a["p"] for a in seminar["alternatives"]) < 1  # the unknown keeps its share: never surer than the signals
    assert seminar["confidence"] == seminar["alternatives"][0]["p"] < 0.6
    # Phone use: the app by its share of the time, and the rest as plain phone; the two glances 5 min apart are one.
    phone = rows["12:00-12:30"]
    assert [(a["value"]["label"], a["p"]) for a in phone["alternatives"]] == [("phone", pytest.approx(0.476, abs=1e-3)), ("Charla", pytest.approx(0.238, abs=1e-3))]
    # The all-day event says nothing about any stretch.
    assert not any(a["value"]["label"] == "Fiesta inventada" for r in rows.values() for a in r.get("alternatives", []))


def test_a_stretch_only_a_gap_covers_is_no_data_never_a_guess():
    gap = by_time(the_day())["15:00-17:00"]
    assert gap["state"] == "no_data" and "value" not in gap and "confidence" not in gap


def test_the_weights_and_the_shortest_segment_are_settings():
    rows = by_time(the_day(SegmentSettings(weights={"sleep": 1.0, "calendar": 0.1, "place": 1.0, "phone": 0.5}, min_minutes=15)))
    assert rows["09:00-11:00"]["value"]["label"] == "Facultad Inventada"  # the calendar counts less now
    assert "08:50-09:00" not in rows and "11:00-11:10" not in rows


def test_screen_sessions_join_close_glances_and_leave_an_open_one_out():
    screen = SCREEN + [{"at": iso(t(22)), "state": "on"}]
    assert screen_sessions(screen, 10) == [(t(12), t(12, 30))]
    assert screen_sessions(screen, 1) == [(t(12), t(12, 20)), (t(12, 25), t(12, 30))]


# --- which sources: one rule, the whole table -----------------------------------------------------------------------

SOURCE_CASES = [
    ({}, {"sleep": False, "calendar": False, "place": False, "phone": False}),
    ({"kinds": ["screen"]}, {"sleep": False, "calendar": False, "place": False, "phone": False}),  # allowed, and no learner reads it
    ({"kinds": ["screen"], "learners": ["day"]}, {"sleep": False, "calendar": False, "place": False, "phone": True}),
    ({"kinds": ["screen"], "learners": ["sleep"]}, {"sleep": True, "calendar": False, "place": False, "phone": True}),
    ({"kinds": ["calendar"]}, {"sleep": False, "calendar": True, "place": False, "phone": False}),
    ({"kinds": ["points"]}, {"sleep": False, "calendar": False, "place": True, "phone": False}),
    ({"kinds": ["app_use"]}, {"sleep": False, "calendar": False, "place": False, "phone": False}),  # app names only add to the screen's stretches
    ({"kinds": ["screen", "calendar", "points"], "learners": ["sleep"]}, {"sleep": True, "calendar": True, "place": True, "phone": True}),
]


@pytest.mark.parametrize(("on", "expected"), SOURCE_CASES)
def test_a_segment_is_made_only_from_what_the_person_allows(tmp_path, on, expected):
    learner = learner_for(tmp_path)
    for kind in on.get("kinds", []):
        learner.store.set_kind(kind, True)
    for name in on.get("learners", []):
        learner.store.set_learner(name, True)
    assert learner.segment_sources() == expected
    assert learner.cuts_segments() == any(expected.values())
    learner.settings.learning = learner.settings.learning.model_copy(update={"enabled": False})
    assert not any(learner.segment_sources().values()) and not learner.cuts_segments()


def test_the_night_cuts_the_last_days_and_learning_read_reads_them(tmp_path):
    clock = Clock(datetime(2026, 10, 21, 3, 30, tzinfo=ZONE))
    learner = learner_for(tmp_path, clock)
    for kind in ("screen", "app_use", "calendar"):
        learner.store.set_kind(kind, True)
    learner.store.set_learner("day", True)
    learner.store.take({"screen": SCREEN, "app_use": APPS, "calendar": [EVENTS[0]]})
    written = learner.consolidate()["inferred"]
    assert written["segment"] == 2
    rows = learner.inferred.read("segment", DAY, DAY, SEGMENT_MODEL)
    assert [r["value"]["label"] for r in rows] == ["Seminario de grafos", "phone"]
    assert rows[0]["read"] == {"calendar": {"start": iso(t(9)), "end": iso(t(11))}}
    clock.at = datetime(2026, 10, 21, 21, 0, tzinfo=ZONE)
    text = learner.summary()
    assert "The day 2026-10-20 in segments" in text and "09:00-11:00: calendar: Seminario de grafos" in text
    # With nothing allowed, nothing is cut and nothing is said.
    for kind in ("screen", "app_use", "calendar"):
        learner.store.set_kind(kind, False)
    assert learner.segment_lines(clock.at.date()) == []


# --- a model's second look, off by default --------------------------------------------------------------------------

@pytest.mark.parametrize(
    ("text", "expected"),
    [
        ('[{"label": "clase", "p": 0.6}, {"label": "café", "p": 0.3}]', [("clase", 0.6), ("café", 0.3)]),
        ('Here: [{"label": "clase", "p": 0.9}, {"label": "café", "p": 0.6}] done', [("clase", 0.6), ("café", 0.4)]),
        ('[{"label": "", "p": 0.5}, {"label": "gym", "p": "high"}, {"label": "gym", "p": 0.5}]', [("gym", 0.5)]),
        ("I do not know", []),
        ("[not json]", []),
    ],
)
def test_a_models_labels_are_read_or_dropped(text, expected):
    assert [(label, pytest.approx(p)) for label, p in parse_labels(text)] == expected


@pytest.mark.anyio
async def test_only_unsure_segments_are_labelled_again_and_a_failure_writes_nothing():
    rows = the_day()
    asked: list[str] = []

    async def labeller(row):
        asked.append(row["id"])
        if row["id"] == "segment.2026-10-20T08:50+02:00":
            raise TimeoutError
        return '[{"label": "clase", "p": 0.7}]'

    refine = SegmentRefine(on=True, below=0.6)
    out = await refine_rows(rows, labeller, refine)
    unsure = [r["id"] for r in rows if r.get("state", "inferred") == "inferred" and r["confidence"] < 0.6]
    assert asked == unsure and "segment.2026-10-20T00:30+02:00" not in asked  # the night is surer than 0.6
    assert {r["id"] for r in out} == set(unsure) - {"segment.2026-10-20T08:50+02:00"}
    for r in out:
        Row.model_validate(r)
        assert r["model"] == REFINED_MODEL and r["value"]["label"] == "clase" and r["value"]["of"] == r["id"]


@pytest.mark.anyio
async def test_the_model_never_labels_unless_the_person_turns_it_on(tmp_path):
    clock = Clock(datetime(2026, 10, 21, 3, 30, tzinfo=ZONE))
    learner = learner_for(tmp_path, clock)
    learner.store.set_kind("calendar", True)
    learner.store.take({"calendar": [EVENTS[0]]})
    calls: list[dict] = []

    async def labeller(row):
        calls.append(row)
        return '[{"label": "clase", "p": 0.8}]'

    learner.segment_labeller = labeller
    assert not learner.settings.learning.segments.refine.on
    await learner.make("time")
    assert calls == [] and learner.inferred.read("segment", DAY, DAY, REFINED_MODEL) == []
    lr = learner.settings.learning
    learner.settings.learning = lr.model_copy(update={"segments": lr.segments.model_copy(update={"refine": SegmentRefine(on=True, below=0.9)})})
    assert await learner.refine_segments() == 1
    assert learner.inferred.read("segment", DAY, DAY, REFINED_MODEL)[0]["value"]["label"] == "clase"
    assert "a model's second look: clase 80 %" in learner.summary()


# --- a visit that ended ---------------------------------------------------------------------------------------------

def test_a_stay_has_ended_only_when_a_point_came_after_it():
    v = VisitSettings()
    left = usable(stay_points(HOME, t(7), t(8)) + travel(HOME, CLASS, t(8), t(8, 20)), v)
    assert [(x.start, x.end) for x in ended(left, v)] == [(t(7), t(8))]
    quiet = usable(stay_points(HOME, t(7), t(8)) + stay_points(CLASS, t(9), t(9, 30)), v)  # an hour with no points: a gap
    assert [(x.start, x.end) for x in ended(quiet, v)] == []
    still = usable(stay_points(HOME, t(7), t(8)), v)
    assert ended(still, v) == []


@pytest.mark.parametrize(
    ("labels", "expected"),
    [
        ([], {"place": "p1", "where": "p1"}),
        ([({"label": "Gimnasio Inventado", "category": "gym", "status": "named"}, 0.8)], {"place": "p1", "name": "Gimnasio Inventado", "category": "gym", "where": "Gimnasio Inventado"}),
        ([({"label": "Casa", "status": "confirmed"}, 1.0)], {"place": "p1", "name": "Casa", "where": "Casa"}),
        ([({"label": "Gimnasio Inventado", "category": "gym"}, 0.4), ({"label": "Cafetería Ficticia"}, 0.3)], {"place": "p1", "guess": "Gimnasio Inventado", "guess_p": "0.4", "where": "Gimnasio Inventado?"}),
    ],
)
def test_an_event_names_a_place_only_when_it_is_named(labels, expected):
    detail = Ended(Stay(t(18, 20), t(19, 30), *GYM, 15, 4.0), "p1", labels).detail()
    assert {k: v for k, v in detail.items() if k not in ("minutes", "start", "end")} == expected
    assert detail["minutes"] == "70"


class Hub:
    def __init__(self):
        self.said: list[tuple[str, dict]] = []

    def emit(self, kind, **detail):
        self.said.append((kind, detail))


def known_town(tmp_path, clock):
    """Four days of the town found and kept as places, the way the night does it, with no provider."""
    learner = points_learner(tmp_path, clock)
    lr = learner.settings.learning
    learner.settings.learning = lr.model_copy(update={"places": lr.places.model_copy(update={"provider": "off"})})
    clock.at = datetime(2026, 10, 15, 0, 0, tzinfo=ZONE)
    points = [x for d in range(15, 19) for x in day_trace(date(2026, 10, d))]
    clock.at = datetime(2026, 10, 19, 3, 30, tzinfo=ZONE)
    send(learner, points, [(at(date(2026, 10, 15), 0), clock.at)])
    learner.consolidate()
    learner.signals = Hub()
    return learner


def test_a_visit_that_ended_is_said_once_with_its_place(tmp_path):
    clock = Clock(datetime(2026, 10, 19, 3, 30, tzinfo=ZONE))
    learner = known_town(tmp_path, clock)
    day = date(2026, 10, 19)
    clock.at = at(day, 18, 40)
    learner.store.take({"points": stay_points(HOME, at(day, 14, 20), at(day, 18)) + travel(HOME, GYM, at(day, 18), at(day, 18, 20)) + stay_points(GYM, at(day, 18, 20), at(day, 18, 40))})
    said = learner.visits_ended()
    assert len(said) == 1 and said[0]["start"] == "2026-10-19T14:20+02:00" and said[0]["minutes"] == "220"
    home = said[0]["place"]
    assert learner.signals.said == [("visit_ended", said[0])]
    assert learner.visits_ended() == []  # once
    # Still at the gym: nothing ended. Then the person walks home and the gym visit ends.
    clock.at = at(day, 20, 45)
    learner.store.take({"points": stay_points(GYM, at(day, 18, 45), at(day, 19, 30)) + travel(GYM, HOME, at(day, 19, 30), at(day, 20, 40)) + stay_points(HOME, at(day, 20, 40), at(day, 20, 45))})
    gym = learner.visits_ended()
    assert [d["start"] for d in gym] == ["2026-10-19T18:20+02:00"] and gym[0]["place"] != home


def test_an_old_visit_or_visits_off_say_nothing(tmp_path):
    clock = Clock(datetime(2026, 10, 19, 3, 30, tzinfo=ZONE))
    learner = known_town(tmp_path, clock)
    day = date(2026, 10, 19)
    learner.store.take({"points": stay_points(HOME, at(day, 7), at(day, 8)) + travel(HOME, CLASS, at(day, 8), at(day, 8, 20))})
    clock.at = at(day, 11)  # the points came three hours late: the night keeps the visit, no event
    assert learner.visits_ended() == []
    clock.at = at(day, 8, 30)
    lr = learner.settings.learning
    learner.settings.learning = lr.model_copy(update={"visits": lr.visits.model_copy(update={"events": False})})
    assert learner.visits_ended() == []
    learner.settings.learning = lr
    learner.store.set_kind("points", False)
    assert learner.visits_ended() == []
    learner.store.set_kind("points", True)
    assert len(learner.visits_ended()) == 1 and len(new_visits(learner.settings, learner.store, learner.inferred, clock.at)) == 0


def test_points_sent_to_the_server_say_the_visit_that_ended(tmp_path):
    from fastapi.testclient import TestClient

    from medra.server import create_app
    from tests.test_learning import settings_for

    s = settings_for(tmp_path)
    with TestClient(create_app(s)) as client:
        assert client.post("/signals/kinds/points", json={"on": True}).status_code == 200
        now = datetime.now(ZONE).replace(second=0, microsecond=0)
        points = stay_points(HOME, now - timedelta(minutes=70), now - timedelta(minutes=20)) + travel(HOME, CLASS, now - timedelta(minutes=20), now)
        answer = client.post("/signals", json={"signals": {"points": points}}).json()
        assert answer["visits_ended"] == 1


# --- the gate: only a routine set to listen wakes ---------------------------------------------------------------------

NAMED = {"place": "p3", "name": "Gimnasio Inventado", "category": "gym", "where": "Gimnasio Inventado", "minutes": "70"}
GUESS = {"place": "p3", "guess": "Gimnasio Inventado", "guess_p": "0.4", "where": "Gimnasio Inventado?", "minutes": "70"}

GATE_CASES = [
    # (what the routine listens to, the visit, how the world is, woken, the gate's rule or None for no decision at all)
    (None, NAMED, {}, False, None),
    ([EventRule(kind=EventKind.NOTE_WRITTEN)], NAMED, {}, False, None),
    ([EventRule(kind=EventKind.VISIT_ENDED)], NAMED, {}, True, "allowed"),
    ([EventRule(kind=EventKind.VISIT_ENDED)], GUESS, {}, True, "allowed"),
    ([EventRule(kind=EventKind.VISIT_ENDED, match={"name": "gimnasio inventado"})], NAMED, {}, True, "allowed"),
    ([EventRule(kind=EventKind.VISIT_ENDED, match={"name": "Gimnasio Inventado"})], GUESS, {}, False, None),  # never on a guess
    ([EventRule(kind=EventKind.VISIT_ENDED, match={"category": "gym"})], NAMED, {}, True, "allowed"),
    ([EventRule(kind=EventKind.VISIT_ENDED, match={"place": "p9"})], NAMED, {}, False, None),
    ([EventRule(kind=EventKind.VISIT_ENDED)], NAMED, {"paused": True}, True, "agent_paused"),
    ([EventRule(kind=EventKind.VISIT_ENDED)], NAMED, {"quiet": "18:00-20:00"}, True, "quiet"),
    ([EventRule(kind=EventKind.VISIT_ENDED)], NAMED, {"wake_enabled": False}, False, "off"),
]


@pytest.mark.anyio
@pytest.mark.parametrize(("events", "detail", "world", "woken", "rule"), GATE_CASES)
async def test_a_visit_wakes_only_a_routine_set_to_listen_and_goes_through_the_gate(tmp_path, events, detail, world, woken, rule):
    w = World(tmp_path, datetime(2026, 10, 19, 19, 0, tzinfo=ZONE), **{k: v for k, v in world.items() if k != "paused"})
    if world.get("paused"):
        w.paused.add("general")
    if events:
        w.routine(events=events)
    got = w.waker.emit("visit_ended", **detail)
    assert bool(got) == woken
    decisions = w.waker.gate.rows(1)
    if rule is None:
        assert decisions == []
    else:
        assert [(d["kind"], d["rule"], d["context"]["event"]) for d in decisions] == [("routine_event", rule, "visit_ended")]
    assert w.began == []  # nothing ran outside a loop; what would run is the gate's GO


def test_the_routine_is_told_why_it_woke_and_the_phone_says_what_it_listens_to(tmp_path):
    w = World(tmp_path, datetime(2026, 10, 19, 19, 0, tzinfo=ZONE))
    assert w.waker.why({"kind": "event", "event": "visit_ended", "detail": NAMED}) == "because the person left a place (Gimnasio Inventado) after 70 min"
    words = w.settings.notify_sources.words
    named = w.routine(events=[EventRule(kind=EventKind.VISIT_ENDED, match={"category": "gym"})])
    assert routine_when(named, words["es"]) == "Cuando te vas de gym"
    assert routine_when(named, words["en"]) == "When you leave gym"
    assert routine_when(w.routine(events=[EventRule(kind=EventKind.VISIT_ENDED)]), words["es"]) == "Cuando te vas de un sitio"


@pytest.mark.parametrize("kind", list(EventKind))
def test_every_event_kind_has_its_words(kind):
    s = Settings()
    assert kind.value in s.prompts.wake_by_event
    for code in ("en", "es"):
        assert kind.value in s.notify_sources.words[code]["events"]
        assert f"event.{kind.value}" in s.gate.words[code]
    rule = EventRule(kind=kind, match={MATCH_KEYS[kind][0]: "x"})
    assert routine_when(Routine(id="r", agent="a", name="n", prompt="p", events=[rule], conversation="w", created=datetime.now(ZONE), since=datetime.now(ZONE)), s.notify_sources.words["en"])


@pytest.mark.anyio
async def test_the_model_labeller_asks_the_memory_role_with_the_refine_prompt():
    from medra.learning.segments import model_labeller
    from medra.providers.fallback import Restart

    class Fake:
        def __init__(self):
            self.asked = []

        async def stream(self, messages, *, model, temperature=None, tools=None):
            self.asked.append((messages, model))
            for item in ("[{\"label\": \"cl", Restart(), "[{\"label\": \"clase\", \"p\": 0.7}]"):
                yield item

    s, fake = Settings(), Fake()
    answer = await model_labeller(s, lambda: fake)(by_time(the_day())["09:00-11:00"])
    assert parse_labels(answer) == [("clase", 0.7)]
    messages, model = fake.asked[0]
    assert messages[0]["content"] == s.learning.segments.refine.prompt and model == s.models[s.memory_model].model
    assert "calendar: Seminario de grafos" in messages[1]["content"] and "place: Facultad Inventada (category education), 27 %" in messages[1]["content"]
