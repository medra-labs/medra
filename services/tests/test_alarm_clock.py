"""The Despertador in shadow (medra/alarm_clock.py, Phase 6 P1). Invented nights and calendar only.

Each evening it works out tomorrow's wake time: a "Despertar" event in the calendar signal, or else the adviser's rule
over `learning.alarm` (first event minus the lead, or the usual waking time, never before the earliest). It keeps the
evening with why and its steps, and fires nothing in any mode. Its slot and catch-up are tested with every other job in
tests/test_schedule.py, and its off with every other feature in tests/test_features.py."""

import asyncio
from datetime import date, datetime
from typing import Any
from zoneinfo import ZoneInfo

import pytest
from fastapi.testclient import TestClient

from medra.alarm_clock import AlarmClock, work_out
from medra.learning.consolidate import propose_alarm
from medra.server import create_app
from medra.settings import Settings

from tests.test_wake import Model, server_settings

ZONE = ZoneInfo("Europe/Madrid")
SATURDAY = date(2026, 10, 24)
MONDAY = date(2026, 10, 26)
SLEEP = {"start": "23:40", "end": "07:20", "hours": 7.6}


def event(day: date, hm: str, title: str, calendar: str | None = None, all_day: bool = False) -> dict[str, Any]:
    h, m = (int(p) for p in hm.split(":"))
    start = datetime(day.year, day.month, day.day, h, m, tzinfo=ZONE).isoformat()
    return {"id": f"{title}-{hm}", "start": start, "end": start, "title": title, "calendar": calendar, "all_day": all_day}


def shadow(**kw) -> Settings:
    s = Settings()
    s.alarm_clock = s.alarm_clock.model_copy(update={"mode": "shadow", **kw})
    return s


# (what the calendar has tomorrow, the sleep learned, tomorrow, the settings' changes) -> (time, source)
TABLE = [
    ([event(MONDAY, "06:40", "Despertar"), event(MONDAY, "09:00", "Clase")], SLEEP, MONDAY, {}, ("06:40", "calendar")),
    ([event(MONDAY, "06:10", "Levantarse", calendar="despertar ")], SLEEP, MONDAY, {}, ("06:10", "calendar")),
    # A "Despertar" counts on any day, and even before the earliest time: the person put it there.
    ([event(SATURDAY, "05:00", "Despertar")], SLEEP, SATURDAY, {"days": [1, 2, 3, 4, 5]}, ("05:00", "calendar")),
    ([event(MONDAY, "09:00", "Clase"), event(MONDAY, "00:00", "Festivo", all_day=True)], SLEEP, MONDAY, {}, ("07:45", "first_event")),
    ([], SLEEP, MONDAY, {}, ("07:20", "usual")),
    ([], SLEEP, SATURDAY, {"days": [1, 2, 3, 4, 5]}, (None, "not_a_day")),
    ([], None, MONDAY, {}, (None, "nothing")),
    ([event(MONDAY, "06:00", "Tren")], None, MONDAY, {}, (None, "nothing")),  # 04:45 is before the earliest
    ([event(MONDAY, "07:30", "Despertar", all_day=True)], SLEEP, MONDAY, {}, ("07:20", "usual")),  # a whole day is no time
]


@pytest.mark.parametrize(("events", "sleep", "morning", "change", "expected"), TABLE)
def test_the_wake_time_over_every_source(events, sleep, morning, change, expected):
    row = work_out(events, sleep, morning, shadow(**change))
    assert (row["time"], row["source"]) == expected, row
    assert row["for"] == morning.isoformat()
    if row["time"]:
        assert row["text"].startswith("Medra would wake you on") and row["time"] in row["text"] and "because" in row["text"]
    else:
        assert row["text"].startswith("Medra would not wake you on")


def test_the_steps_follow_the_wake_time_and_the_lead_and_earliest_are_learning_alarms():
    s = shadow()
    s.learning.alarm.lead_minutes = 30
    row = work_out([event(MONDAY, "09:00", "Clase")], None, MONDAY, s)
    assert row["time"] == "08:30"
    assert [(x["kind"], x["at"]) for x in row["steps"]] == [("light", "08:30"), ("tv", "08:40")]
    s.learning.alarm.earliest = "08:45"
    assert work_out([event(MONDAY, "09:00", "Clase")], None, MONDAY, s)["time"] is None
    # The adviser's proposal goes through the same rule.
    assert "08:30" in propose_alarm([event(MONDAY, "09:00", "Clase")], None, MONDAY, 30, "05:30")


class Store:
    def __init__(self, calendar: bool):
        self.calendar = calendar

    def kind_on(self, kind: str) -> bool:
        return kind == "calendar" and self.calendar


class FakeLearner:
    """What the Despertador reads of the learner: the calendar signal and the sleep learned."""

    def __init__(self, events: list[dict[str, Any]], sleep: dict[str, Any] | None, calendar: bool = True):
        self.events, self.sleep, self.store = events, sleep, Store(calendar)

    def runs(self, name: str) -> bool:
        return name == "sleep" and self.sleep is not None

    def calendar(self, since: date, until: date) -> list[dict[str, Any]]:
        return [e for e in self.events if since <= datetime.fromisoformat(e["start"]).date() <= until] if self.store.calendar else []

    def facts_value(self, fact_id: str) -> dict[str, Any] | None:
        return self.sleep


def built(tmp_path, mode: str, now: datetime, events=None, sleep=SLEEP) -> AlarmClock:
    s = Settings()
    s.alarm_clock = s.alarm_clock.model_copy(update={"mode": mode, "dir": tmp_path / "alarm_clock"})
    return AlarmClock(s, FakeLearner(events or [], sleep), lambda: now)


def test_off_works_out_nothing_and_says_nothing(tmp_path):
    clock = built(tmp_path, "off", datetime(2026, 10, 25, 22, 5, tzinfo=ZONE), [event(MONDAY, "06:40", "Despertar")])
    assert clock.slot(clock.now()) is None and not clock.runs()
    assert asyncio.run(clock.tick()) is None
    assert clock.lines() == [] and clock.nights() == []
    assert not (tmp_path / "alarm_clock").exists()
    # With nothing to go on (no calendar allowed, no sleep learned) it does not run either.
    s = shadow(dir=tmp_path / "other")
    assert not AlarmClock(s, FakeLearner([], None, calendar=False)).runs()


def test_each_evening_in_shadow_keeps_tomorrows_wake_once_and_fires_nothing(tmp_path):
    now = datetime(2026, 10, 25, 22, 1, tzinfo=ZONE)
    clock = built(tmp_path, "shadow", now, [event(MONDAY, "06:40", "Despertar")])
    assert asyncio.run(clock.tick()) is not None
    assert asyncio.run(clock.tick()) is None  # once per evening
    [row] = clock.nights()
    assert row["for"] == "2026-10-26" and row["time"] == "06:40" and row["mode"] == "shadow" and row["fired"] is False
    assert row["trigger"] == "schedule" and "refused" not in row
    [line] = clock.lines()
    assert "Medra would wake you on Monday 2026-10-26 at 06:40" in line and "Nothing fires" in line
    report = clock.report()
    assert report["shadow"] == {"evenings": 1, "needed": 7, "enough": False}
    assert report["params"]["lead_minutes"] == 75 and report["params"]["earliest"] == "05:30"
    assert [s["kind"] for s in report["params"]["steps"]] == ["light", "tv"]


def test_active_is_refused_and_works_as_shadow(tmp_path):
    clock = built(tmp_path, "active", datetime(2026, 10, 25, 22, 1, tzinfo=ZONE))
    row = asyncio.run(clock.tick())
    assert row["fired"] is False and row["refused"] and row["time"] == "07:20" and row["source"] == "usual"
    assert any("Active was refused" in x for x in clock.lines())


def test_a_week_of_shadow_is_counted_and_old_evenings_are_dropped(tmp_path):
    for day in range(10, 20):
        clock = built(tmp_path, "shadow", datetime(2026, 10, day, 22, 1, tzinfo=ZONE))
        clock.settings.alarm_clock.keep_days = 5
        asyncio.run(clock.tick())
    nights = clock.nights()
    assert [r["for"] for r in nights][:2] == ["2026-10-20", "2026-10-19"]
    assert min(r["for"] for r in nights) >= "2026-10-14"
    assert clock.report()["shadow"] == {"evenings": 7, "needed": 7, "enough": True}
    clock.settings.alarm_clock.shadow_days = 8
    assert clock.report()["shadow"]["enough"] is False


def test_the_adviser_reads_the_last_evening_in_learning_read(tmp_path):
    from medra.learning.consolidate import Learner
    from medra.learning.facts import FactBook
    from medra.learning.store import SignalStore
    from medra.memory.book import MemoryBook

    now = datetime(2026, 10, 25, 22, 1, tzinfo=ZONE)
    s = server_settings(tmp_path)
    s.learning.dir = tmp_path / "learning"
    s.alarm_clock = s.alarm_clock.model_copy(update={"mode": "shadow"})
    learner = Learner(s, SignalStore(s, lambda: now), FactBook(s, lambda: now), MemoryBook.of(s), lambda: now)
    learner.alarm_clock = built(tmp_path, "shadow", now)
    asyncio.run(learner.alarm_clock.tick())
    assert "Despertador (shadow" in learner.summary() and "Medra would wake you on Monday 2026-10-26 at 07:20" in learner.summary()


def test_the_server_reads_the_phones_calendar(tmp_path):
    s = server_settings(tmp_path)
    s.learning.dir = tmp_path / "learning"
    s.alarm_clock = s.alarm_clock.model_copy(update={"mode": "shadow"})
    tomorrow = datetime.now().astimezone().date().fromordinal(datetime.now().astimezone().date().toordinal() + 1)
    with TestClient(create_app(s, provider_of=lambda settings, name: Model())) as client:
        assert client.post("/signals/kinds/calendar", json={"on": True}).status_code == 200
        sent = client.post("/signals", json={"signals": {"calendar": [event(tomorrow, "06:50", "Despertar")]}})
        assert sent.status_code == 200, sent.text
        made = client.post("/alarm-clock/run").json()["row"]
        assert made["time"] == "06:50" and made["source"] == "calendar" and made["trigger"] == "hand" and made["fired"] is False
        report = client.get("/alarm-clock").json()
        assert report["mode"] == "shadow" and report["runs"] and report["nights"][0]["time"] == "06:50"
        # By hand is not an evening of the shadow week.
        assert report["shadow"]["evenings"] == 0


def test_off_on_the_server_answers_and_keeps_nothing(tmp_path):
    with TestClient(create_app(server_settings(tmp_path), provider_of=lambda settings, name: Model())) as client:
        assert client.post("/alarm-clock/run").json() == {"row": None, "reason": "off"}
        assert client.get("/alarm-clock").json()["nights"] == []
    assert not (tmp_path / "alarm_clock").exists()
