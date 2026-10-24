"""The wake model in shadow (wake/model.py): no fit below the minimum data, a fit on a synthetic log that beats always
waking on held-out days, a score that only goes in the log and never changes what the rules decide, and its report."""

import json
import random
from dataclasses import fields
from datetime import date, datetime, timedelta
from itertools import combinations
from zoneinfo import ZoneInfo

import pytest
from fastapi.testclient import TestClient

from medra.server import create_app
from medra.settings import Settings
from medra.wake.gate import RULES, Because, DecisionLog, Facts, Gate, Kind, rules
from medra.wake.model import label

ZONE = ZoneInfo("Europe/Madrid")
NOW = datetime(2026, 10, 24, 5, 0, tzinfo=ZONE)
FIRST = date(2026, 9, 1)


def settings_of(tmp_path, mode: str = "shadow", **model) -> Settings:
    return Settings(gate={"dir": tmp_path / "gate", "model": {"mode": mode, **model}})


def write_log(folder, days: int, per_day: int, seed: int = 7, good_share: float | None = None, kind: str = "routine_time") -> None:
    """A synthetic log: decisions of [kind] that went, settled. Mornings (8 to 12) are mostly acted on, the rest mostly
    ignored, so the hour is what a model can learn; [good_share] instead makes every decision worth it with that chance."""
    log = DecisionLog(folder)
    chance = random.Random(seed)
    for d in range(days):
        day = FIRST + timedelta(days=d)
        for n in range(per_day):
            hour = chance.randrange(7, 23)
            when = datetime(day.year, day.month, day.day, hour, chance.randrange(60), tzinfo=ZONE)
            likely = good_share if good_share is not None else (0.85 if 8 <= hour <= 12 else 0.15)
            good = chance.random() < likely
            decision_id = f"g{day.strftime('%Y%m%d')}-{n:010x}"
            log.append(day.isoformat(), {
                "id": decision_id, "v": 1, "at": when.isoformat(timespec="seconds"), "kind": kind, "agent": "general",
                "subject": "r1", "because": "schedule", "layer": "rules", "rule": "allowed", "decision": "go", "facts": {}, "context": {},
                "features": {"hour": hour, "weekday": day.weekday(), "minutes_since_wake": chance.randrange(30, 600), "wakes_today": n,
                             "minutes_since_notice": None, "notices_today": 0, "screen": None, "screen_minutes": None, "place": None,
                             "place_minutes": None, "history": []},
            })
            log.append(day.isoformat(), {"id": decision_id, "outcome": {"label": "acted" if good else "nothing", "produced": [], "person": [], "settled": True}})


def gate_of(settings: Settings, now: datetime = NOW) -> Gate:
    return Gate(settings, lambda: now)


@pytest.mark.parametrize(
    ("days", "per_day", "good_share", "missing"),
    [
        (35, 5, None, "labels"),  # 175 decisions, under 300
        (35, 12, 0.97, "negative"),  # enough decisions, too few that were not worth it
        (20, 20, None, "days"),  # enough decisions over too few days
    ],
)
def test_no_fit_below_the_minimum_data(tmp_path, days, per_day, good_share, missing):
    settings = settings_of(tmp_path)
    write_log(settings.gate.dir, days, per_day, good_share=good_share)
    gate = gate_of(settings)
    report = gate.fit_model(force=True)
    assert report["status"] == "waiting"
    have, need = report["data"]["have"], report["data"]["need"]
    assert have[missing] < need[missing]
    assert json.loads((settings.gate.dir / "model.json").read_text())["model"] is None
    verdict = gate.decide(Kind.ROUTINE_TIME, Facts(), agent="general", subject="r1", because=Because.SCHEDULE)
    assert "shadow_p" not in gate.log.get(verdict.id)
    assert "not fitted yet" in gate.model.lines()[0] and missing in gate.model.lines()[0]


def test_the_minimums_are_settings(tmp_path):
    settings = settings_of(tmp_path, min_labels=100, min_per_class=20, min_days=10)
    write_log(settings.gate.dir, 20, 8)
    assert gate_of(settings).fit_model(force=True)["status"] == "fitted"


def test_a_fit_beats_always_waking_on_held_out_days(tmp_path):
    settings = settings_of(tmp_path)
    write_log(settings.gate.dir, 42, 12)
    gate = gate_of(settings)
    report = gate.fit_model(force=True)
    assert report["status"] == "fitted" and report["data"]["ready"]
    held = report["held_out"]
    assert held["from"] == "2026-10-06" and held["to"] == "2026-10-12"
    assert held["always_wake"]["auc"] == 0.5 and held["always_wake"]["recall"] == 1.0
    assert held["model"]["auc"] >= held["always_wake"]["auc"] + 0.1
    assert held["model"]["brier"] < held["always_wake"]["brier"]
    # Readable: every feature has its weight, largest first, and the hour is what it learned.
    weights = report["coefficients"]
    assert len(weights) == len(json.loads((settings.gate.dir / "model.json").read_text())["model"]["features"])
    assert [abs(w["weight"]) for w in weights] == sorted((abs(w["weight"]) for w in weights), reverse=True)
    assert weights[0]["feature"] in ("hour_sin", "hour_cos")
    # Plain numbers on disk, no pickle.
    saved = json.loads((settings.gate.dir / "model.json").read_text())["model"]
    assert set(saved) == {"features", "mean", "scale", "weights", "intercept"}
    lines = gate.model.lines()
    assert lines[0].startswith("Wake model (in shadow") and "AUC" in lines[1] and "hour_" in lines[2]


def test_a_score_goes_in_the_log_and_the_rules_still_decide(tmp_path):
    """Over every kind, with every fact the rules read flipped alone and in pairs: the same verdict with the model in
    shadow as without it, and `shadow_p` only on the kinds the model scores."""
    shadow = settings_of(tmp_path / "on")
    write_log(shadow.gate.dir, 42, 12)
    on = gate_of(shadow)
    on.fit_model(force=True)
    off = gate_of(settings_of(tmp_path / "off", mode="off"))
    flags = [f.name for f in fields(Facts) if f.type in (bool, "bool")]
    for kind in RULES:
        for flipped in [(), *combinations(flags, 1), *combinations(flags, 2)]:
            defaults = Facts()
            facts = Facts(**{f: not getattr(defaults, f) for f in flipped}, cap=2, count_today=3 if "running" in flipped else 0)
            with_model = on.decide(kind, facts, agent="general", subject="s", because=Because.SCHEDULE)
            without = off.decide(kind, facts, agent="general", subject="s", because=Because.SCHEDULE)
            expected = rules(kind, facts)
            assert (with_model.go, with_model.rule, with_model.then) == (without.go, without.rule, without.then) == (expected.go, expected.rule, expected.then)
            row = on.log.get(with_model.id)
            if str(kind) in shadow.gate.model.kinds:
                assert 0 <= row["shadow_p"] <= 1
            else:
                assert "shadow_p" not in row
            assert "shadow_p" not in off.log.get(without.id)


def test_what_it_learns_from(tmp_path):
    m = settings_of(tmp_path).gate.model
    settled = {"settled": True}
    table = [
        ({"kind": "routine_time", "decision": "go", "outcome": {**settled, "label": "acted"}}, 1),
        ({"kind": "notice", "decision": "go", "outcome": {**settled, "label": "opened"}}, 1),
        ({"kind": "routine_event", "decision": "go", "outcome": {**settled, "label": "dismissed"}}, 0),
        ({"kind": "notice", "decision": "go", "outcome": {**settled, "label": "muted"}}, 0),
        ({"kind": "routine_time", "decision": "go", "outcome": {**settled, "label": "nothing"}}, 0),
        ({"kind": "routine_time", "decision": "go", "outcome": {**settled, "label": "seen"}}, None),  # Jose decides
        ({"kind": "routine_time", "decision": "go", "outcome": {**settled, "label": "produced"}}, None),
        ({"kind": "routine_time", "decision": "go", "outcome": {"settled": False, "label": "pending"}}, None),
        ({"kind": "routine_time", "decision": "go"}, None),
        ({"kind": "routine_time", "decision": "skip", "outcome": {**settled, "label": "not_run"}}, None),
        ({"kind": "routine_manual", "decision": "go", "outcome": {**settled, "label": "acted"}}, None),
        ({"kind": "morning", "decision": "go", "outcome": {**settled, "label": "acted"}}, None),
    ]
    for row, expected in table:
        assert label({"v": 1, **row}, m) == expected, row
    assert label({"v": 2, **table[0][0]}, m) is None
    assert label({"v": 1, **table[5][0]}, settings_of(tmp_path, positive=["acted", "opened", "seen"]).gate.model) == 1


def test_off_fits_nothing_and_says_nothing(tmp_path):
    settings = settings_of(tmp_path, mode="off")
    write_log(settings.gate.dir, 42, 12)
    gate = gate_of(settings)
    assert gate.fit_model(force=True) is None
    assert not (settings.gate.dir / "model.json").exists()
    assert gate.model.lines() == []


def test_it_fits_once_a_night_at_its_time(tmp_path):
    settings = settings_of(tmp_path, fit_at="04:00", min_labels=10, min_per_class=2, min_days=1)
    write_log(settings.gate.dir, 3, 10)
    clock = [datetime(2026, 10, 24, 3, 59, tzinfo=ZONE)]
    gate = Gate(settings, lambda: clock[0])
    assert gate.fit_model() is None
    clock[0] = datetime(2026, 10, 24, 4, 0, tzinfo=ZONE)
    assert gate.fit_model()["status"] == "fitted"
    clock[0] = datetime(2026, 10, 24, 23, 0, tzinfo=ZONE)
    assert gate.fit_model() is None
    clock[0] = datetime(2026, 10, 25, 4, 5, tzinfo=ZONE)
    assert gate.fit_model() is not None


def test_the_endpoint_reports_the_model(tmp_path):
    settings = settings_of(tmp_path)
    settings = settings.model_copy(update={"conversations_dir": tmp_path / "conversations", "check_enabled": False})
    write_log(settings.gate.dir, 42, 12)
    with TestClient(create_app(settings)) as client:
        gate_of(settings).fit_model(force=True)
        found = client.get("/decisions/model").json()
        assert found["mode"] == "shadow" and found["data"]["ready"] and found["data"]["have"]["labels"] == 504
        assert found["last"]["status"] == "fitted" and found["last"]["held_out"]["model"]["auc"] > 0.6
