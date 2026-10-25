"""The Despertador ready to act, in shadow (medra/alarm_clock.py, Phase 6 P3). Invented nights, calendar and hosts only.

The after_sleep rule is the one Jose's old alarm planner follows: a "Despertar" event wins; when the calendar cannot be
read, the time kept for that weekday; else, at the morning plan, the last time the screen went off plus a night's sleep,
capped on weekends, with holidays as weekends; the steps start a lead before the wake time. The routine of fixed steps is
a template the person fills; it is always paused and never installed here. Nothing reaches a network."""

import asyncio
import json
from datetime import date, datetime, timedelta
from typing import Any

import pytest
from fastapi.testclient import TestClient

from medra.alarm_clock import AlarmClock, filled_routine, holiday_of, slotted, work_out
from medra.server import create_app
from medra.settings import Settings
from medra.wake.routines import RoutineChange

from tests.test_alarm_clock import MONDAY, SATURDAY, SLEEP, ZONE, FakeLearner, event
from tests.test_wake import Model, server_settings

SUNDAY = date(2026, 10, 25)


def after(**kw) -> Settings:
    s = Settings()
    rule = s.alarm_clock.after_sleep.model_copy(update=kw.pop("after_sleep", {}))
    s.alarm_clock = s.alarm_clock.model_copy(update={"mode": "shadow", "rule": "after_sleep", "after_sleep": rule, **kw})
    return s


def at(day: date, hm: str) -> datetime:
    h, m = (int(p) for p in hm.split(":"))
    return datetime(day.year, day.month, day.day, h, m, tzinfo=ZONE)


def holiday(day: date) -> dict[str, Any]:
    return event(day, "00:00", "Día de todos los santos", calendar="Festivos en España", all_day=True)


SIX = 6 * 60
# (events, screen off, cached, calendar fresh, planning minute, morning, changes) -> (time, starts, source)
TABLE = [
    # A "Despertar" wins, in the evening and at the plan, and the steps start the lead before it.
    ([event(MONDAY, "07:15", "Despertar")], None, None, True, None, MONDAY, {}, ("07:15", "06:45", "calendar")),
    ([event(MONDAY, "07:15", "Despertar")], at(SUNDAY, "23:40"), None, True, SIX, MONDAY, {}, ("07:15", "06:45", "calendar")),
    # No "Despertar": the evening leaves it to the morning plan.
    ([], None, None, True, None, MONDAY, {}, (None, None, "after_sleep_later")),
    # The plan: the last screen off plus 7 h, rounded up to 5 minutes.
    ([], at(SUNDAY, "23:40"), None, True, SIX, MONDAY, {}, ("06:40", "06:10", "after_sleep")),
    # Saturday 24/10/2026 as the old planner did it: screen off 03:19, wake 10:20, sunrise from 09:50.
    ([], at(SATURDAY, "03:19"), None, True, SIX, SATURDAY, {}, ("10:20", "09:50", "after_sleep")),
    # Capped on a weekend day, not on a weekday.
    ([], at(SATURDAY, "05:00"), None, True, SIX, SATURDAY, {}, ("11:00", "10:30", "after_sleep")),
    ([], at(MONDAY, "05:00"), None, True, SIX, MONDAY, {}, ("12:00", "11:30", "after_sleep")),
    ([], at(SATURDAY, "05:00"), None, True, SIX, SATURDAY, {"after_sleep": {"weekend_latest": "10:00"}}, ("10:00", "09:30", "after_sleep")),
    # A holiday is a weekend day and its "Despertar" does not count, unless the person says keep.
    ([holiday(MONDAY), event(MONDAY, "07:15", "Despertar")], at(MONDAY, "05:00"), None, True, SIX, MONDAY, {}, ("11:00", "10:30", "after_sleep")),
    ([holiday(MONDAY), event(MONDAY, "07:15", "Despertar")], None, None, True, SIX, MONDAY, {"after_sleep": {"holidays": "keep"}}, ("07:15", "06:45", "calendar")),
    # The calendar cannot be read: the "Despertar" kept for that weekday, even in the evening.
    ([], None, {"for": "2026-10-19", "time": "07:15"}, False, None, MONDAY, {}, ("07:15", "06:45", "cache")),
    # Read, an empty calendar means no "Despertar": what was kept is not used.
    ([], None, {"for": "2026-10-19", "time": "07:15"}, True, None, MONDAY, {}, (None, None, "after_sleep_later")),
    # A start already past when it is planned is not armed; no screen off is nothing to go on.
    ([], at(SUNDAY, "22:30"), None, True, SIX, MONDAY, {}, (None, None, "passed")),
    ([], None, None, True, SIX, MONDAY, {}, (None, None, "nothing")),
    # Its days still hold, unless a "Despertar" says otherwise.
    ([], at(SATURDAY, "03:19"), None, True, SIX, SATURDAY, {"days": [1, 2, 3, 4, 5]}, (None, None, "not_a_day")),
    # The lead and the hours of sleep are values.
    ([], at(SUNDAY, "23:40"), None, True, SIX, MONDAY, {"after_sleep": {"sleep_hours": 7.5, "start_lead_minutes": 20}}, ("07:10", "06:50", "after_sleep")),
]


@pytest.mark.parametrize(("events", "off", "cached", "fresh", "planning", "morning", "change", "expected"), TABLE)
def test_the_after_sleep_rule_over_every_source(events, off, cached, fresh, planning, morning, change, expected):
    row = work_out(events, SLEEP, morning, after(**change), screen_off=off, cached=cached, calendar_fresh=fresh, planning=planning)
    assert (row["time"], row["starts"], row["source"]) == expected, row
    assert row["rule"] == "after_sleep" and row["why"] in row["text"]
    if row["time"]:
        assert [x["at"] for x in row["steps"]] == [row["starts"], (datetime.strptime(row["starts"], "%H:%M") + timedelta(minutes=10)).strftime("%H:%M")]


def test_the_first_event_rule_is_still_the_default_and_starts_at_the_wake_time():
    s = Settings()
    assert s.alarm_clock.rule == "first_event"
    row = work_out([event(MONDAY, "07:15", "Despertar")], SLEEP, MONDAY, s)
    assert row["time"] == row["starts"] == "07:15" and row["rule"] == "first_event"


def test_a_holiday_is_an_all_day_event_in_a_holiday_calendar_or_titled_so():
    names = ["Festivos en España"]
    assert holiday_of([holiday(MONDAY)], MONDAY, names) == "Día de todos los santos"
    assert holiday_of([event(MONDAY, "00:00", "Festivos en España", all_day=True)], MONDAY, names)
    assert holiday_of([event(MONDAY, "09:00", "Clase", calendar="Festivos en España")], MONDAY, names) is None
    assert holiday_of([holiday(SUNDAY)], MONDAY, names) is None


class Screen:
    """The learner's store with the calendar and the screen allowed and the screen signal of a few nights."""

    calendar = True

    def __init__(self, screen: list[dict[str, Any]]):
        self.screen = screen

    def kind_on(self, kind: str) -> bool:
        return kind in ("calendar", "screen")

    def read(self, kind: str, since: date, until: date | None = None) -> list[dict[str, Any]]:
        return self.screen if kind == "screen" else []


def planner(tmp_path, now: list[datetime], screen: list[dict[str, Any]], events=None) -> AlarmClock:
    s = after(dir=tmp_path / "alarm_clock")
    learner = FakeLearner(events or [], SLEEP)
    learner.store = Screen(screen)
    return AlarmClock(s, learner, lambda: now[0])


def screen_off(moment: datetime) -> list[dict[str, Any]]:
    return [{"at": (moment - timedelta(hours=1)).isoformat(), "state": "on"}, {"at": moment.isoformat(), "state": "off"}]


def test_the_morning_plan_works_the_morning_out_again_once_and_the_phone_reads_it(tmp_path):
    now = [at(SATURDAY, "06:00") + timedelta(seconds=30)]
    clock = planner(tmp_path, now, screen_off(at(SATURDAY, "03:19")))
    row = asyncio.run(clock.tick())
    assert row is None  # the evening is not due; the plan is kept
    [plan] = clock.nights()
    assert plan["trigger"] == "plan" and plan["for"] == "2026-10-24" and plan["time"] == "10:20" and plan["starts"] == "09:50"
    assert plan["fired"] is False and plan["mode"] == "shadow"
    # What the routine would do, from when the steps start: the first step at the start, the speech at its offset.
    assert plan["would"][0]["at"] == "09:50" and plan["would"][0]["kind"] == "call"
    assert any(w["kind"] == "model" and w["at"] == "10:20" for w in plan["would"])
    asyncio.run(clock.tick())
    assert len(clock.nights()) == 1, "the morning was planned twice"
    # In shadow the phone stays silent: the old alarm still wakes the person.
    assert clock.tonight()["state"] == "off"
    clock.settings.alarm_clock.fallback_in_shadow = True
    tonight = clock.tonight()
    assert tonight["state"] == "armed" and tonight["night_id"] == "2026-10-24T10:20"
    # The evening after leaves Sunday to Sunday's plan.
    now[0] = at(SATURDAY, "22:00") + timedelta(seconds=30)
    evening = asyncio.run(clock.tick())
    assert evening["for"] == "2026-10-25" and evening["source"] == "after_sleep_later" and evening["would"] == []


def test_the_first_event_rule_never_plans_in_the_morning(tmp_path):
    now = [at(SATURDAY, "06:00") + timedelta(seconds=30)]
    clock = planner(tmp_path, now, screen_off(at(SATURDAY, "03:19")))
    clock.settings.alarm_clock.rule = "first_event"
    assert clock.plan_slot(now[0]) is None
    asyncio.run(clock.tick())
    assert clock.nights() == []


def test_what_the_calendar_said_last_is_kept_for_the_same_weekday(tmp_path):
    now = [at(date(2026, 10, 18), "22:00") + timedelta(seconds=30)]
    clock = planner(tmp_path, now, [], [event(date(2026, 10, 19), "07:15", "Despertar")])
    asyncio.run(clock.tick())
    assert clock.cached(MONDAY, 7) == {"for": "2026-10-19", "time": "07:15"}
    assert clock.cached(MONDAY, 6) is None and clock.cached(date(2026, 10, 27), 7) is None
    # The calendar stops coming: next Monday's evening uses it.
    clock.learner.events = []
    clock.calendar_fresh = lambda hours: False
    now[0] = at(SUNDAY, "22:00") + timedelta(seconds=30)
    row = asyncio.run(clock.tick())
    assert (row["time"], row["source"]) == ("07:15", "cache")


def test_the_calendar_is_fresh_when_the_phone_sent_it_lately(tmp_path):
    from medra.learning.store import SignalStore

    s = server_settings(tmp_path)
    s.learning.dir = tmp_path / "learning"
    now = datetime.now().astimezone()
    store = SignalStore(s, lambda: now)
    learner = FakeLearner([], SLEEP)
    learner.store = store
    clock = AlarmClock(s, learner, lambda: now)
    assert clock.calendar_fresh(36) is False  # not allowed
    store.set_kind("calendar", True)
    assert clock.calendar_fresh(36) is False  # allowed, never sent
    store.take({"calendar": [event(now.date(), "09:00", "Clase")]})
    assert clock.calendar_fresh(36) is True
    later = now + timedelta(hours=40)
    assert AlarmClock(s, learner, lambda: later).calendar_fresh(36) is False


# --- the routine's template ----------------------------------------------------------------------------------------------

HOSTS = {
    "home_assistant_url": "http://ha.example:8123",
    "sunrise_script": "script.sunrise",
    "tv_remote": "remote.bedroom_tv",
    "tv_media_player": "media_player.bedroom_tv",
    "tv_adb_entity": "media_player.bedroom_tv_adb",
    "tv_app_package": "org.example.tv",
    "tv_app_activity": "org.example.tv/.Main",
    "tv_bridge_url": "http://bridge.example:8090",
    "tv_device": "bedroom",
    "person_name": "Ana",
}


def test_slots_fill_whole_values_and_text_and_say_what_is_missing():
    missing: set[str] = set()
    out = slotted({"a": "${n}", "b": "x ${n} ${o}", "c": ["${m}"], "d": "${gone}"}, {"n": 3, "o": "y", "m": {"k": 1}}, missing)
    assert out == {"a": 3, "b": "x 3 y", "c": [{"k": 1}], "d": "${gone}"} and missing == {"gone"}


def test_the_template_is_a_valid_paused_routine_once_filled_and_never_ready_before(tmp_path):
    s = Settings()
    empty = filled_routine(s)
    assert not empty["ready"] and "home_assistant_url" in empty["missing"] and empty["routine"]["paused"] is True
    s.alarm_clock.routine.slots = HOSTS
    done = filled_routine(s)
    assert done["ready"] and done["missing"] == [] and done["error"] is None, done
    routine = done["routine"]
    assert routine["paused"] is True and routine["quiet"] == "ignore" and done["agent"] == "alarm-clock"
    change = RoutineChange.model_validate(routine)
    assert change.prepare is not None and change.prepare.key == "speech" and change.prepare.at_offset_min == 30
    assert "Ana" in change.prepare.prompt and "${" not in json.dumps(routine)
    urls = [step.args.get("url") for step in change.steps if step.args]
    assert urls[0] == "http://ha.example:8123/api/services/script/turn_on"
    assert "http://bridge.example:8090/api/tv/bedroom/command" in urls
    # The TV is checked among the bridge's connected devices, and the page is opened after.
    has = [step for step in change.steps if step.op == "has"]
    assert has and has[0].value == "bedroom" and has[0].pointer == "/connected" and has[0].on_fail == "fallback"
    # The speech is delivered with its default when it is late; the phone's alarm is the fallback, not a step.
    speech = change.steps[-1]
    assert speech.args["body"]["text"] == "{{prepared.speech}}" and speech.default and change.fallback == []
    # Paused even when a template says otherwise.
    loose = json.loads(s.alarm_clock.routine.template.read_text())
    loose["routine"]["paused"] = False
    (tmp_path / "loose.json").write_text(json.dumps(loose))
    s.alarm_clock.routine.template = tmp_path / "loose.json"
    assert filled_routine(s)["routine"]["paused"] is True


def test_a_template_that_is_not_valid_says_why(tmp_path):
    s = Settings()
    bad = json.loads(s.alarm_clock.routine.template.read_text())
    bad["routine"]["steps"][0]["kind"] = "jump"
    (tmp_path / "t.json").write_text(json.dumps(bad))
    s.alarm_clock.routine.template = tmp_path / "t.json"
    s.alarm_clock.routine.slots = HOSTS
    out = filled_routine(s)
    assert not out["ready"] and out["error"]
    s.alarm_clock.routine.template = tmp_path / "none.json"
    assert filled_routine(s)["error"]


def test_the_server_shows_the_routine_and_keeps_another_alarms_time_beside_medras(tmp_path):
    s = server_settings(tmp_path)
    s.learning.dir = tmp_path / "learning"
    s.alarm_clock = s.alarm_clock.model_copy(update={"mode": "shadow"})
    tomorrow = datetime.now().astimezone().date() + timedelta(days=1)
    with TestClient(create_app(s, provider_of=lambda settings, name: Model())) as client:
        shown = client.get("/alarm-clock/routine").json()
        assert shown["routine"]["paused"] is True and shown["ready"] is False
        assert client.post("/signals/kinds/calendar", json={"on": True}).status_code == 200
        client.post("/signals", json={"signals": {"calendar": [event(tomorrow, "07:15", "Despertar")]}})
        client.post("/alarm-clock/run")
        given = client.post("/alarm-clock/compare", json={"for": tomorrow.isoformat(), "time": "07:00"})
        assert given.status_code == 200, given.text
        assert given.json() == {"for": tomorrow.isoformat(), "medra": "07:15", "medra_source": "calendar", "other": "07:00", "other_source": "hermes", "minutes": 15}
        assert client.get("/alarm-clock").json()["compared"][0]["minutes"] == 15
        assert client.post("/alarm-clock/compare", json={"for": "mañana", "time": "07:00"}).status_code == 422
        assert client.post("/alarm-clock/compare", json={"for": tomorrow.isoformat(), "time": "25:00"}).status_code == 422
