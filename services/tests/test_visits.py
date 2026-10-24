"""Visits and places from the location points (learning/visits.py), over synthetic traces of a made-up town: home, class,
the gym, a café visited once, and a gap where the phone sent nothing. Every coordinate here is invented."""

from datetime import date, datetime, timedelta

import pytest

from medra.learning.coverage import Coverage
from medra.learning.visits import PLACE_MODEL, VISIT_MODEL, Stay, haversine_m, places, split_by_duration, stays, usable
from medra.settings import Settings
from tests.test_data_layer import Clock
from tests.test_learning import ZONE, iso, learner_for

# A town that does not exist, on a spot of open map.
HOME = (40.1000, -3.5000)
CLASS = (40.1100, -3.5000)  # about 1.1 km north
GYM = (40.1000, -3.4880)  # about 1 km east
CAFE = (40.1050, -3.4950)  # about 700 m from the gym and from home

STEP = timedelta(minutes=5)


def at(day: date, hh: int, mm: int = 0) -> datetime:
    return datetime(day.year, day.month, day.day, hh, mm, tzinfo=ZONE)


def stay_points(where: tuple[float, float], start: datetime, end: datetime, accuracy: float = 20.0) -> list[dict]:
    """A point every five minutes from [start] to [end] included, jittering a few metres around [where]."""
    out, moment, n = [], start, 0
    while moment <= end:
        jitter = 0.00004 * (1 if n % 2 else -1)  # about 4 m
        out.append({"at": iso(moment), "lat": round(where[0] + jitter, 6), "lon": round(where[1] - jitter, 6), "accuracy_m": accuracy})
        moment += STEP
        n += 1
    return out


def travel(a: tuple[float, float], b: tuple[float, float], start: datetime, end: datetime) -> list[dict]:
    """Points every five minutes strictly between [start] and [end], on the straight line from [a] to [b]."""
    out, moment = [], start + STEP
    total = (end - start).total_seconds()
    while moment < end:
        f = (moment - start).total_seconds() / total
        out.append({"at": iso(moment), "lat": round(a[0] + (b[0] - a[0]) * f, 6), "lon": round(a[1] + (b[1] - a[1]) * f, 6), "accuracy_m": 15.0})
        moment += STEP
    return out


def day_trace(day: date, cafe: bool = False, gap: tuple[int, int] | None = None) -> list[dict]:
    """Home until 08:00, class 08:20-14:00, home 14:20-18:00, the gym 18:20-19:30, the café once if [cafe], home from
    20:40 to midnight. With [gap] (hours), the phone sent nothing then."""
    p = stay_points(HOME, at(day, 0), at(day, 8))
    p += travel(HOME, CLASS, at(day, 8), at(day, 8, 20))
    p += stay_points(CLASS, at(day, 8, 20), at(day, 14))
    p += travel(CLASS, HOME, at(day, 14), at(day, 14, 20))
    p += stay_points(HOME, at(day, 14, 20), at(day, 18))
    p += travel(HOME, GYM, at(day, 18), at(day, 18, 20))
    p += stay_points(GYM, at(day, 18, 20), at(day, 19, 30))
    if cafe:
        p += travel(GYM, CAFE, at(day, 19, 30), at(day, 19, 45))
        p += stay_points(CAFE, at(day, 19, 45), at(day, 20, 20))
        p += travel(CAFE, HOME, at(day, 20, 20), at(day, 20, 40))
    else:
        p += travel(GYM, HOME, at(day, 19, 30), at(day, 20, 40))
    p += stay_points(HOME, at(day, 20, 40), at(day, 23, 55))
    if gap:
        p = [x for x in p if not at(day, gap[0]) <= datetime.fromisoformat(x["at"]) < at(day, gap[1])]
    return p


def nearest(stay: Stay) -> str:
    named = {"home": HOME, "class": CLASS, "gym": GYM, "cafe": CAFE}
    return min(named, key=lambda k: haversine_m(named[k], (stay.lat, stay.lon)))


def hm(moment: datetime) -> str:
    return moment.strftime("%H:%M")


def test_haversine_is_metres_on_the_earth():
    assert haversine_m(HOME, HOME) == 0
    assert haversine_m(HOME, CLASS) == pytest.approx(1112, abs=2)  # 0.01 degrees of latitude
    assert haversine_m(HOME, GYM) == pytest.approx(1022, abs=3)  # a degree of longitude is shorter at 40 N


def test_the_stays_of_a_day_are_the_golden_visits():
    s = Settings().learning.visits
    day = date(2026, 10, 20)
    found = stays(usable(day_trace(day, cafe=True), s), s)
    assert [(nearest(x), hm(x.start), hm(x.end)) for x in found] == [
        ("home", "00:00", "08:00"),
        ("class", "08:20", "14:00"),
        ("home", "14:20", "18:00"),
        ("gym", "18:20", "19:30"),
        ("cafe", "19:45", "20:20"),  # a one-off stop is a visit too
        ("home", "20:40", "23:55"),
    ]
    assert all(x.spread_m < 10 for x in found)


def test_a_short_stop_and_inaccurate_points_are_not_visits():
    s = Settings().learning.visits
    day = date(2026, 10, 20)
    brief = stay_points(CAFE, at(day, 10), at(day, 10, 5))  # five minutes, under min_minutes
    assert stays(usable(brief, s), s) == []
    vague = stay_points(CAFE, at(day, 10), at(day, 11), accuracy=900)
    assert usable(vague, s) == [] and stays(usable(vague, s), s) == []


def test_a_gap_splits_a_stay_and_is_never_a_visit():
    s = Settings().learning.visits
    day = date(2026, 10, 20)
    points = usable(day_trace(day, gap=(10, 13)), s)
    found = stays(points, s)
    assert [(nearest(x), hm(x.start), hm(x.end)) for x in found][1:3] == [("class", "08:20", "09:55"), ("class", "13:00", "14:00")]
    assert not any(x.start < at(day, 13) and x.end > at(day, 10) for x in found)


def test_a_cluster_of_short_and_long_visits_is_split_by_duration():
    p = Settings().learning.places
    assert split_by_duration([20, 25, 30, 180, 200, 240], p) == [0, 0, 0, 1, 1, 1]
    assert split_by_duration([60, 70, 80, 90], p) == [0, 0, 0, 0]  # no clear jump
    assert split_by_duration([20, 200], p) == [0, 0]  # too few on each side


def test_places_are_usual_or_one_off():
    s, p = Settings().learning.visits, Settings().learning.places
    points = []
    for d in range(19, 23):
        points += day_trace(date(2026, 10, d), cafe=d == 20)
    found = stays(usable(points, s), s)
    kinds = places(found, p)
    named = {nearest(found[pl.members[0]]): pl for pl in kinds}
    assert sorted(named) == ["cafe", "class", "gym", "home"]
    assert all(len({nearest(found[k]) for k in pl.members}) == 1 for pl in kinds)  # no place mixes two
    assert named["home"].habitual and named["class"].habitual and named["gym"].habitual
    assert not named["cafe"].habitual and len(named["cafe"].members) == 1
    assert haversine_m((named["gym"].lat, named["gym"].lon), GYM) < 20


# --- the nightly run, through the inferred store -------------------------------------------------------------------

def points_learner(tmp_path, clock: Clock):
    learner = learner_for(tmp_path, clock)
    learner.store.set_kind("points", True)
    return learner


def send(learner, points: list[dict], covered: list[tuple[datetime, datetime]]) -> None:
    learner.store.take({"points": points})
    Coverage(learner.store).take({"points": [{"start": iso(a), "end": iso(b)} for a, b in covered]})


def test_the_consolidation_writes_visits_places_and_gaps(tmp_path):
    clock = Clock(datetime(2026, 10, 18, 23, 0, tzinfo=ZONE))
    learner = points_learner(tmp_path, clock)
    points = []
    for d in range(19, 23):
        points += day_trace(date(2026, 10, d), cafe=d == 20, gap=(10, 13) if d == 21 else None)
    clock.at = datetime(2026, 10, 23, 3, 30, tzinfo=ZONE)
    send(learner, points, [(at(date(2026, 10, 19), 0), at(date(2026, 10, 21), 10)), (at(date(2026, 10, 21), 13), clock.at)])
    signals = {f: f.read_bytes() for f in (tmp_path / "learning" / "signals").rglob("*.jsonl")}
    assert learner.due(clock.at)  # no learner on, and the points still bring the consolidation
    result = learner.consolidate()
    assert result["inferred"]["place"] == 4
    visits = learner.inferred.read("visit", date(2026, 10, 1), date(2026, 10, 23), VISIT_MODEL)
    gaps = [r for r in visits if r["state"] == "no_data"]
    assert [(r["start"][:16], r["end"][:16], r["reason"]) for r in gaps if r["start"] >= "2026-10-19"] == [
        ("2026-10-21T09:55", "2026-10-21T13:00", "not_collected"),  # the phone said it was not collecting
        ("2026-10-22T23:55", "2026-10-23T03:30", "no_points"),  # it said it was, and nothing came
    ]
    before = [(r["start"][:16], r["reason"]) for r in gaps if r["start"] < "2026-10-19"]
    assert before == [("2026-10-18T23:00", "not_collected")]  # on from 23:00 with nothing collected; off before it is no row
    found = [r for r in visits if r["state"] == "inferred"]
    assert all(r["confidence"] == Settings().learning.visits.confidence and r["read"]["points"] for r in found)
    places_rows = learner.inferred.read("place", date(2026, 10, 1), date(2026, 10, 23), PLACE_MODEL)
    by_id = {r["value"]["place"]: r for r in places_rows}
    cafe = [r for r in found if haversine_m((r["value"]["lat"], r["value"]["lon"]), CAFE) < 50]
    assert len(cafe) == 1 and by_id[cafe[0]["value"]["place"]]["value"]["habitual"] is False
    assert sum(r["value"]["habitual"] for r in places_rows) == 3
    assert not any(r["start"] < "2026-10-21T13:00" and r["end"] > "2026-10-21T10:00" for r in found)  # the gap is not class, nor home
    assert {f: f.read_bytes() for f in (tmp_path / "learning" / "signals").rglob("*.jsonl")} == signals  # the points stay as they came

    # The next night, with one more day, every place keeps its id and the rows are not doubled.
    ids = {p: round(r["value"]["lat"], 3) for p, r in by_id.items()}
    send(learner, day_trace(date(2026, 10, 23)), [(clock.at, at(date(2026, 10, 23), 23, 59))])
    clock.at = datetime(2026, 10, 24, 3, 30, tzinfo=ZONE)
    learner.consolidate()
    again = learner.inferred.read("place", date(2026, 10, 1), date(2026, 10, 24), PLACE_MODEL)
    assert {r["value"]["place"]: round(r["value"]["lat"], 3) for r in again} == ids
    assert len(learner.inferred.read("visit", date(2026, 10, 23), date(2026, 10, 23), VISIT_MODEL)) == len({r["id"] for r in learner.inferred.read("visit", date(2026, 10, 23), date(2026, 10, 23), VISIT_MODEL)})


def test_a_new_place_gets_the_next_id(tmp_path):
    clock = Clock(datetime(2026, 10, 18, 23, 0, tzinfo=ZONE))
    learner = points_learner(tmp_path, clock)
    clock.at = datetime(2026, 10, 21, 3, 30, tzinfo=ZONE)
    send(learner, day_trace(date(2026, 10, 19)) + day_trace(date(2026, 10, 20)), [(at(date(2026, 10, 19), 0), clock.at)])
    learner.consolidate()
    before = {r["value"]["place"] for r in learner.inferred.read("place", date(2026, 10, 1), date(2026, 10, 21), PLACE_MODEL)}
    send(learner, day_trace(date(2026, 10, 21), cafe=True), [(clock.at, at(date(2026, 10, 21), 23, 59))])
    clock.at = datetime(2026, 10, 22, 3, 30, tzinfo=ZONE)
    learner.consolidate()
    after = {r["value"]["place"] for r in learner.inferred.read("place", date(2026, 10, 1), date(2026, 10, 22), PLACE_MODEL)}
    assert before <= after and after - before == {f"p{len(before) + 1}"}


@pytest.mark.parametrize("case", ["points off", "visits off", "inferred off", "server off"])
def test_nothing_is_found_without_the_persons_points_or_the_settings(tmp_path, case):
    clock = Clock(datetime(2026, 10, 18, 23, 0, tzinfo=ZONE))
    learner = points_learner(tmp_path, clock)
    clock.at = datetime(2026, 10, 21, 3, 30, tzinfo=ZONE)
    send(learner, day_trace(date(2026, 10, 19)), [(at(date(2026, 10, 19), 0), clock.at)])
    lr = learner.settings.learning
    if case == "points off":
        learner.store.set_kind("points", False)
    elif case == "visits off":
        learner.settings.learning = lr.model_copy(update={"visits": lr.visits.model_copy(update={"on": False})})
    elif case == "inferred off":
        learner.settings.learning = lr.model_copy(update={"inferred": lr.inferred.model_copy(update={"on": False})})
    else:
        learner.settings.learning = lr.model_copy(update={"enabled": False})
    assert not learner.finds_visits() and not learner.due(clock.at)
    learner.consolidate()
    assert learner.inferred.kinds() == []


def test_routines_read_the_visits_found_in_the_points(tmp_path):
    clock = Clock(datetime(2026, 9, 20, 23, 0, tzinfo=ZONE))
    learner = points_learner(tmp_path, clock)
    learner.store.set_kind("location", True)
    learner.store.set_learner("routines", True)
    days = [date(2026, 9, 22) + timedelta(weeks=w, days=d) for w in range(4) for d in (0, 2)]  # Tuesdays and Thursdays
    clock.at = datetime(2026, 10, 18, 3, 30, tzinfo=ZONE)
    points = [x for day in days for x in day_trace(day)]
    for n in range(0, len(points), 4000):
        learner.store.take({"points": points[n:n + 4000]})
    learner.consolidate()
    visits = learner.routine_visits(learner.settings.learning.routines.window_days)
    assert visits and all(v["place"].startswith("p") for v in visits)
    facts = {f["id"]: f for f in learner.facts.listing("en")["facts"]}
    gym = next(f for f in facts.values() if f["kind"] == "routine" and "18:20" in f["text"])
    assert "Tuesdays and Thursdays" in gym["text"]
