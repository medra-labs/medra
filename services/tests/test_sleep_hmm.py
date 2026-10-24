"""Sleep as a small hidden Markov model in shadow beside the sleep rule (learning/sleep_hmm.py): synthetic nights with a
glance, a night away, a dead phone and no home known, the one emission rule over every channel, the settings' checks,
and the comparison with the rule. Every night here is invented."""

from datetime import date, datetime, timedelta

import numpy as np
import pytest
from fastapi.testclient import TestClient
from pydantic import ValidationError

from medra.learning.coverage import Coverage
from medra.learning.inferred import Row
from medra.learning.learners import SLEEP_MODEL, night_window
from medra.learning.naming import NAME_MODEL
from medra.learning.sleep_hmm import CHANNELS, HMM_MODEL, NO_DATA, Window, compare, emissions, home_places, lines, night_row, posterior, states, viterbi
from medra.learning.visits import VISIT_MODEL
from medra.server import create_app
from medra.settings import SleepHmm, SleepLearner
from tests.test_data_layer import Clock
from tests.test_learning import NOW, ZONE, iso, learner_for, settings_for, week_of_screen

MORNING = date(2026, 10, 20)
S = SleepLearner()
WINDOW = night_window(MORNING, S, ZONE)  # 18:00 the evening before to 18:00


def t(hh: int, mm: int = 0, day: date = MORNING) -> datetime:
    return datetime(day.year, day.month, day.day, hh, mm, tzinfo=ZONE)


EVE = MORNING - timedelta(days=1)


def evening_and_night(bed=(23, 30), wake=(7, 15), glance=True) -> list[dict]:
    """An evening with the phone in use every half hour, the screen off at [bed], a two-minute glance at 3:00, and the
    morning's use from [wake]."""
    events = []
    moment = t(18, 0, EVE)
    while moment < t(*bed, EVE):
        events += [{"at": iso(moment), "state": "on"}, {"at": iso(moment + timedelta(minutes=8)), "state": "off"}]
        moment += timedelta(minutes=30)
    if glance:
        events += [{"at": iso(t(3)), "state": "on"}, {"at": iso(t(3, 2)), "state": "off"}]
    events += [{"at": iso(t(*wake)), "state": "on"}, {"at": iso(t(8, 30)), "state": "off"}, {"at": iso(t(12)), "state": "on"}, {"at": iso(t(12, 30)), "state": "off"}]
    return events


ALL = [WINDOW]


def row_for(w: Window, s: SleepLearner = S) -> dict | None:
    row = night_row(MORNING, WINDOW, w, s, 0.9)
    if row is not None:
        Row.model_validate(row)  # every row is one the inferred store takes
    return row


def minutes_off(a: str, b: datetime) -> float:
    return abs((datetime.fromisoformat(a) - b).total_seconds()) / 60


# --- synthetic nights -------------------------------------------------------------------------------------------------

def test_a_night_with_a_glance_is_one_sleep():
    row = row_for(Window(evening_and_night(), ALL))
    assert row["model"] == HMM_MODEL and row["id"] == "night.2026-10-20" and row["value"]["label"] == "sleep"
    assert minutes_off(row["start"], t(23, 8, EVE)) <= 5 and minutes_off(row["end"], t(7, 15)) <= 10
    assert row["value"]["glances"] == 1 and "at_home" not in row["value"] and set(row["read"]) == {"screen"}
    assert 0.9 < row["confidence"] <= 1 and sum(a["p"] for a in row["alternatives"]) <= 1


def test_a_long_look_at_the_phone_in_the_night_splits_it_and_the_longest_part_counts():
    events = evening_and_night(glance=False) + [{"at": iso(t(2)), "state": "on"}, {"at": iso(t(2, 40)), "state": "off"}]
    row = row_for(Window(events, ALL))
    assert minutes_off(row["start"], t(2, 40)) <= 10 and minutes_off(row["end"], t(7, 15)) <= 10


def test_being_at_home_makes_a_night_surer_and_away_less_sure():
    events = evening_and_night()
    alone = row_for(Window(events, ALL))
    home = row_for(Window(events, ALL, home=[WINDOW], away=[], points_covered=ALL))
    away = row_for(Window(events, ALL, home=[(t(18, 0, EVE), t(19, 0, EVE))], away=[(t(19, 0, EVE), t(18))], points_covered=ALL))
    assert home["value"]["at_home"] == 1.0 and away["value"]["at_home"] == 0.0 and home["read"]["points"] == home["read"]["screen"]
    # A night away is still sleep with the screen off all night; it is less sure than one at home.
    assert away["value"]["label"] == "sleep" and away["confidence"] < alone["confidence"] <= home["confidence"]
    assert minutes_off(away["start"], t(23, 8, EVE)) <= 20


def test_a_dead_phone_is_no_data_never_sleep():
    # The phone died at 22:00 and came back at 9:00: no screen events and nothing collected in between.
    events = [e for e in evening_and_night(glance=False) if not t(22, 0, EVE) <= datetime.fromisoformat(e["at"]) < t(9)]
    covered = [(WINDOW[0], t(22, 0, EVE)), (t(9), WINDOW[1])]
    row = row_for(Window(events, covered))
    assert row is not None and row["state"] == "no_data" and row["reason"] == "not_collected" and "value" not in row
    # Nothing collected all day long: no data too.
    assert row_for(Window([], []))["state"] == "no_data"


def test_a_day_with_data_and_no_sleep_says_nothing():
    events = []
    moment = WINDOW[0]
    while moment < WINDOW[1]:
        events += [{"at": iso(moment), "state": "on"}, {"at": iso(moment + timedelta(minutes=10)), "state": "off"}]
        moment += timedelta(minutes=20)
    assert row_for(Window(events, ALL)) is None


# --- the one emission rule over every channel -------------------------------------------------------------------------

@pytest.mark.parametrize("channel", list(CHANNELS))
def test_every_channel_and_value_goes_through_one_emission_rule(channel):
    h = SleepHmm()
    names = states(h)
    for code, value in enumerate(CHANNELS[channel]):
        got = emissions({channel: np.array([code, NO_DATA])}, h)
        assert got[0] == pytest.approx([np.log(getattr(h, channel)[s][value]) for s in names])
        assert list(got[1]) == [0.0] * len(names)  # no data says nothing in any state
    both = emissions({"screen": np.array([0]), "place": np.array([1])}, h)
    assert both[0] == pytest.approx([np.log(h.screen[s]["on"]) + np.log(h.place[s]["away"]) for s in names])


def test_forward_backward_and_viterbi_on_a_tiny_chain():
    log = np.log
    start = log(np.array([0.5, 0.5]))
    trans = np.repeat(log(np.array([[0.9, 0.1], [0.1, 0.9]]))[None], 3, axis=0)
    emit = log(np.array([[0.9, 0.1], [0.9, 0.1], [0.1, 0.9], [0.1, 0.9]]))
    gamma = posterior(start, trans, emit)
    assert gamma.sum(axis=1) == pytest.approx(np.ones(4)) and list(viterbi(start, trans, emit)) == [0, 0, 1, 1]
    # Brute force over the 16 paths for the first slot's posterior.
    paths = np.array(np.meshgrid(*[[0, 1]] * 4)).reshape(4, -1).T
    p = np.exp([start[x[0]] + sum(trans[i][x[i], x[i + 1]] for i in range(3)) + sum(emit[i][x[i]] for i in range(4)) for x in paths])
    assert gamma[0][0] == pytest.approx(p[paths[:, 0] == 0].sum() / p.sum())


@pytest.mark.parametrize("change", [
    {"start": {"awake": 0.5, "sleep": 0.6}},
    {"sleep_state": "nap"},
    {"screen": {"awake": {"on": 0.4, "off": 0.6}, "sleep": {"on": 0.5, "dark": 0.5}}},
    {"night": {"awake": {"awake": 1.0}, "sleep": {"awake": 0.5, "sleep": 0.5}}},
    {"place": {"awake": {"home": 0.5, "away": 0.5}}},
])
def test_the_model_settings_refuse_tables_that_do_not_fit(change):
    with pytest.raises(ValidationError):
        SleepHmm(**change)


def test_home_is_a_place_named_or_asked_about_as_home():
    rows = [{"value": {"place": "p1", "group": 0, "status": "ask", "why": "home", "category": "home"}},
            {"value": {"place": "p2", "status": "confirmed", "name": "Casa Inventada", "category": "home"}},
            {"value": {"place": "p3", "status": "named", "name": "Gimnasio Ficticio", "category": "gym"}}]
    assert home_places(rows) == {"p1", "p2"}


# --- side by side with the rule -------------------------------------------------------------------------------------

def night(model: str, morning: str, start: str, end: str, state: str = "inferred") -> dict:
    base = {"id": f"night.{morning}", "model": model, "start": f"{start}+02:00", "end": f"{end}+02:00", "state": state}
    return base if state == "no_data" else {**base, "value": {"hours": 7.0}, "confidence": 0.6}


def test_the_comparison_counts_agreement_and_lists_where_they_differ():
    rules = [night(SLEEP_MODEL, "2026-10-18", "2026-10-17T23:30", "2026-10-18T07:10"), night(SLEEP_MODEL, "2026-10-19", "2026-10-18T23:30", "2026-10-19T07:10"),
             night(SLEEP_MODEL, "2026-10-20", "2026-10-19T21:00", "2026-10-20T07:10"), night(SLEEP_MODEL, "2026-10-21", "2026-10-20T18:00", "2026-10-21T18:00", "no_data")]
    hmm = [night(HMM_MODEL, "2026-10-18", "2026-10-17T23:40", "2026-10-18T07:10"), night(HMM_MODEL, "2026-10-20", "2026-10-19T23:30", "2026-10-20T07:10"),
           night(HMM_MODEL, "2026-10-17", "2026-10-16T23:30", "2026-10-17T07:00")]
    result = compare(rules, hmm, 30)
    assert result["nights"] == 4 and result["agree"] == 1 and result["agreement"] == 0.25
    differ = {d["morning"]: d for d in result["differ"]}
    assert set(differ) == {"2026-10-17", "2026-10-19", "2026-10-20"}
    assert differ["2026-10-19"]["hmm"] is None and differ["2026-10-17"]["rules"] is None and differ["2026-10-20"]["start_minutes"] == 150
    said = lines(result, 2)
    assert "agree on 1 of 4 nights (25 %)" in said[0] and len(said) == 3 and "rule no sleep" in said[1] and "model no sleep" in said[2]
    assert compare([], [], 30)["agreement"] is None and lines(compare([], [], 30), 5) == []


def test_the_consolidation_keeps_both_and_the_adviser_reads_the_comparison(tmp_path):
    clock = Clock(NOW - timedelta(days=20))
    learner = learner_for(tmp_path, clock)
    learner.store.set_kind("screen", True)
    learner.store.set_learner("sleep", True)
    clock.at = NOW
    learner.store.take({"screen": week_of_screen(6, glance=True)})
    Coverage(learner.store).take({"screen": [{"start": iso(datetime(2026, 10, 17, 23, 30, tzinfo=ZONE)), "end": iso(NOW)}]})  # from the first event
    written = learner.consolidate()["inferred"]
    assert written["night"] == written["night_hmm"] == 13
    rows = learner.inferred.read("night", date(2026, 10, 1), NOW.date())
    shadow = {r["id"]: r for r in rows if r["model"] == HMM_MODEL}
    assert [shadow[f"night.2026-10-{d}"]["state"] for d in range(18, 23)] == ["inferred"] * 5
    assert {shadow[f"night.2026-10-{d:02d}"]["state"] for d in range(10, 17)} == {"no_data"}  # nothing came then
    result = learner.sleep_comparison()
    assert result["on"] and result["agree"] == result["nights"] == 5
    assert "they agree on 5 of 5 nights (100 %)" in learner.summary()
    assert learner.consolidate()["inferred"]["night_hmm"] == 13  # again: the same rows, not twice
    # Off, the model writes nothing and the adviser is not told.
    learner.settings.learning.sleep = learner.settings.learning.sleep.model_copy(update={"hmm": SleepHmm(on=False)})
    assert "night_hmm" not in learner.consolidate()["inferred"] and "agree on" not in learner.summary()


def test_the_model_reads_home_only_when_a_place_is_named_as_home(tmp_path):
    learner = learner_for(tmp_path)
    learner.store.set_kind("screen", True)
    since, until = WINDOW[0] - timedelta(days=1), WINDOW[1]
    assert learner.sleep_window_reader([], since, until)(WINDOW).home is None  # no points: the screen alone
    learner.store.set_kind("points", True)
    visit = {"id": "visit.x", "kind": "visit", "model": VISIT_MODEL, "version": "1", "start": iso(t(22, 0, EVE)), "end": iso(t(8)),
             "value": {"label": "stay", "place": "p1", "group": 0}, "confidence": 0.8}
    learner.inferred.replace("visit", VISIT_MODEL, since, until, [visit])
    assert learner.sleep_window_reader([], since, until)(WINDOW).home is None  # no home known yet
    name = {"id": "place_name.p1.0", "kind": "place_name", "model": NAME_MODEL, "version": "1", "start": iso(t(22, 0, EVE)), "end": iso(t(8)),
            "value": {"place": "p1", "group": 0, "status": "ask", "why": "home", "category": "home"}, "confidence": 0.9}
    learner.inferred.replace("place_name", NAME_MODEL, since, until, [name])
    w = learner.sleep_window_reader([], since, until)(WINDOW)
    assert w.home == [(t(22, 0, EVE), t(8))] and w.away == []


def test_the_comparison_is_an_endpoint(tmp_path):
    with TestClient(create_app(settings_for(tmp_path))) as client:
        got = client.get("/learning/sleep/compare").json()
    assert got == {"on": False, "rules": SLEEP_MODEL, "model": HMM_MODEL, "nights": 0, "agree": 0, "agreement": None, "differ": []}
