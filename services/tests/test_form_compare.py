"""The learned form against a fixed style (medra/form_compare.py): each day's arm drawn from its date, a fixed day keeps
the learned form out of every way it reaches the person, the same signals counted per arm, and a report per dimension
with its uncertainty, in GET /profile/form/compare and for the adviser. Every signal is synthetic."""

from datetime import date, datetime, timedelta
from zoneinfo import ZoneInfo

import pytest
from fastapi.testclient import TestClient

from medra.form import (
    FormStore,
    form_max_tokens,
    form_prompt,
    holds_notice,
    learned_values,
)
from medra.form_compare import FormCompare, arm_of, compare_running, rate, verdict
from medra.server import create_app
from medra.settings import Form, Settings
from medra.settings import FormCompare as CompareSettings
from medra.wake.gate import Because, Facts, Gate, Kind
from tests.test_wake import server_settings

ZONE = ZoneInfo("Europe/Madrid")
TODAY = datetime(2026, 10, 20, 9, 40, tzinfo=ZONE)


def config(tmp_path, compare: bool = True, **form) -> Settings:
    return server_settings(
        tmp_path,
        form=Form(on=True, dir=tmp_path / "form", contexts=[], cap_tokens=True, interrupt_holds=True, compare=CompareSettings(on=compare), **{"propose_from": None, **form}),
    )


def days_of(s: Settings, arm: str, count: int, before: date | None = None) -> list[date]:
    """The last [count] days of [arm] up to [before], newest first."""
    out, day = [], before or TODAY.date()
    while len(out) < count:
        if arm_of(s, day) == arm:
            out.append(day)
        day -= timedelta(days=1)
    return out


def at(day: date, hour: int = 10) -> datetime:
    return datetime(day.year, day.month, day.day, hour, tzinfo=ZONE)


def feed(store: FormStore, signal: str, times: int, when: datetime, tag: str = "") -> None:
    for i in range(times):
        store.observe(signal, {}, when, seen=f"{tag}{signal}{when.date()}{i}")


# --- the days ------------------------------------------------------------------------------------------------------------


def test_off_by_default(tmp_path):
    s = server_settings(tmp_path)
    assert s.form.compare.on is False and not compare_running(s)


def test_a_days_arm_is_the_same_every_time_and_follows_the_share_and_the_seed(tmp_path):
    s = config(tmp_path)
    days = [date(2026, 1, 1) + timedelta(days=i) for i in range(2000)]
    first = [arm_of(s, d) for d in days]
    assert first == [arm_of(s, d) for d in days]
    assert 0.45 < first.count("fixed") / len(days) < 0.55
    s.form.compare.fixed_share = 0.2
    assert 0.16 < [arm_of(s, d) for d in days].count("fixed") / len(days) < 0.24
    s.form.compare.seed = "another"
    assert [arm_of(s, d) for d in days] != first


def test_it_runs_only_while_the_form_is_on_and_not_paused(tmp_path):
    s = config(tmp_path)
    assert compare_running(s)
    s.form.on = False
    assert not compare_running(s)
    s.form.on = True
    s.sycophancy.dir = tmp_path / "syc"
    s.sycophancy.dir.mkdir()
    (s.sycophancy.dir / "state.json").write_text('{"form_paused": true}')
    assert not compare_running(s)
    assert not FormCompare(s, lambda: TODAY).record("asked_shorter", TODAY)


# Every way the learned form reaches the person, each read on one day: what it gives with the form learned and without.
REACHES = [
    ("prompt", lambda s, now: form_prompt(s, "agent:general", {}, now) != ""),
    ("cap", lambda s, now: form_max_tokens(s, "agent:general", {}, now) is not None),
    ("gate", lambda s, now: holds_notice(s, now, {})),
    ("values", lambda s, now: learned_values(s, {}, now) != {}),
]


@pytest.mark.parametrize(("name", "reaches"), REACHES, ids=[r[0] for r in REACHES])
def test_a_fixed_day_keeps_the_learned_form_out_of_every_way_it_reaches_the_person(tmp_path, name, reaches):
    s = config(tmp_path)
    store = FormStore(s, lambda: TODAY)
    learned, fixed = days_of(s, "learned", 1)[0], days_of(s, "fixed", 1)[0]
    feed(store, "asked_shorter", 25, at(learned))
    feed(store, "notice_muted", 25, at(learned))
    assert reaches(s, at(learned))
    assert not reaches(s, at(fixed))
    s.form.compare.on = False
    assert reaches(s, at(fixed))  # off, every day is learned


# --- the outcomes --------------------------------------------------------------------------------------------------------


def test_the_same_signals_are_counted_per_arm_and_the_learned_form_keeps_learning(tmp_path):
    s = config(tmp_path)
    store = FormStore(s, lambda: TODAY)
    learned, fixed = days_of(s, "learned", 6), days_of(s, "fixed", 6)
    for day in fixed:
        feed(store, "asked_shorter", 3, at(day))
        feed(store, "answer_read", 1, at(day))
    for day in learned:
        feed(store, "asked_shorter", 1, at(day))
        feed(store, "answer_read", 3, at(day))
    found = {d["dimension"]: d for d in FormCompare(s, lambda: TODAY).report()["dimensions"]}
    length = found["length"]
    assert (length["fixed"]["signals"], length["fixed"]["missed"]) == (24, 18)
    assert (length["learned"]["signals"], length["learned"]["missed"]) == (24, 6)
    assert length["says"] == "learned_better" and length["p_learned_better"] > 0.9
    assert found["visual"]["says"] == "unclear" and found["visual"]["why"] == "few_signals"
    assert store.posterior("length", "*").n == 48  # signals on fixed days still move the form


def test_a_notice_counts_on_the_arm_of_the_day_it_went_out(tmp_path):
    s = config(tmp_path)
    fixed = days_of(s, "fixed", 1)[0]
    gate = Gate(s, lambda: at(fixed))
    store = FormStore(s, lambda: TODAY)
    gate.heard = store.heard_notice
    sent = gate.decide(Kind.NOTICE, Facts(), agent="general", subject="notice", because=Because.AGENT)
    assert gate.person(sent.id, "dismissed")
    interrupt = next(d for d in store.compare.report()["dimensions"] if d["dimension"] == "interrupt")
    assert interrupt["fixed"]["missed"] == 1 and interrupt["learned"]["signals"] == 0


def test_nothing_is_counted_while_off_and_old_days_are_dropped(tmp_path):
    s = config(tmp_path, compare=False)
    store = FormStore(s, lambda: TODAY)
    feed(store, "asked_shorter", 3, TODAY)
    assert not store.compare.path.exists()
    s.form.compare.on = True
    s.form.compare.days = 7
    feed(store, "asked_shorter", 2, TODAY - timedelta(days=30))
    feed(store, "asked_shorter", 2, TODAY, tag="on")
    assert sorted(store.compare._read()) == [TODAY.date().isoformat()]


def test_the_numbers():
    found = rate(0, 0, 0.9)
    assert found["mean"] == 0.5 and found["low"] < 0.5 < found["high"]
    many = rate(10, 90, 0.9)
    assert many["mean"] == round(11 / 102, 4) and many["high"] - many["low"] < 0.15
    same = verdict({"signals": 50, "rate": rate(10, 40, 0.9)}, {"signals": 50, "rate": rate(10, 40, 0.9)}, 10, 0.9)
    assert same["says"] == "unclear" and same["why"] == "not_sure" and same["p_learned_better"] == 0.5
    worse = verdict({"signals": 50, "rate": rate(5, 45, 0.9)}, {"signals": 50, "rate": rate(30, 20, 0.9)}, 10, 0.9)
    assert worse["says"] == "fixed_better"


# --- what is shown -------------------------------------------------------------------------------------------------------


def test_the_report_is_in_the_endpoint_and_for_the_adviser(tmp_path):
    s = config(tmp_path)
    now = datetime.now(ZONE)
    store = FormStore(s, lambda: now)
    feed(store, "asked_shorter", 2, now)
    with TestClient(create_app(s)) as client:
        found = client.get("/profile/form/compare").json()
    assert found["on"] and found["running"] and found["today"] in ("fixed", "learned")
    length = next(d for d in found["dimensions"] if d["dimension"] == "length")
    assert length[found["today"]]["missed"] == 2 and {"low", "high", "mean"} <= set(length["fixed"]["rate"])
    lines = FormCompare(s, lambda: now).lines()
    assert lines[0].startswith("Learned form against a fixed style") and any(line.startswith("- length:") for line in lines)
    s.form.compare.on = False
    assert FormCompare(s, lambda: now).lines() == []
