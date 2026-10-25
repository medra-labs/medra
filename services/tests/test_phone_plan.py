"""Phone-only routines (wake/phone_plan.py): the one function that says where each kind of trigger, fact and step is, over
the whole table; which routines run on the phone; the plan the phone keeps (slots as epochs, moved out of quiet hours as
the server would, `once`, the day facts worked out ahead); a routine the phone holds never running on the server too; and
the runs the phone sends back, taken once."""

import asyncio
from datetime import date, datetime, timedelta
from zoneinfo import ZoneInfo

import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient

from medra.steps import Step
from medra.wake.facts import FACTS
from medra.wake.phone_plan import (
    PHONE,
    SERVER,
    TIME,
    PhonePlan,
    add_phone_plan_routes,
    fact_where,
    kept_on_server,
    plan_of,
    quiet_end,
    runs_on_phone,
    step_where,
    trigger_where,
)
from medra.wake.routines import RoutineBook, RoutineChange
from medra.wake.triggers import TRIGGERS, Sources, Trigger
from medra.wake.watch import PhoneTriggers
from medra.wake.waker import Waker

from tests.test_wake import FakeRuns, server_settings

ZONE = ZoneInfo("Europe/Madrid")
T0 = datetime(2026, 10, 26, 18, 0, tzinfo=ZONE)  # a Monday

DND = {"kind": "phone", "action": "dnd", "args": {"on": True}}
NOTICE = {"kind": "phone", "action": "notice", "args": {"text": "La pastilla"}}
CHARGING = {"kind": "phone", "match": {"state": "charging"}}


def daily(at: str, **kw) -> dict:
    return {"kind": "time", "schedule": {"kind": "day", "at": at}, **kw}


# Every kind of trigger, with where it is for a routine on the phone.
TRIGGER_TABLE = [
    (daily("07:00"), TIME),
    (daily("07:00", once=True), TIME),
    ({"kind": "moment", "source": "alarm_clock"}, TIME),
    ({"kind": "moment", "source": "sunrise", "offset_min": -10}, TIME),
    ({"kind": "moment", "source": "calendar", "offset_min": -90, "match": {"calendar": "Turnos"}}, TIME),
    ({"kind": "calendar", "match": {"calendar": "Clases"}, "edge": "start"}, TIME),
    ({"kind": "calendar", "match": {"calendar": "Clases"}, "while": True}, SERVER),
    ({"kind": "place", "match": {"place": "Gimnasio"}}, PHONE),
    ({"kind": "place", "match": {"place": "Gimnasio"}, "while": True}, PHONE),
    (CHARGING, PHONE),
    ({"kind": "phone", "match": {"bluetooth": "Coche"}}, PHONE),
    ({"kind": "phone", "match": {"wifi": "Casa"}, "while": True}, PHONE),
    ({"kind": "notification", "match": {"app": "Renfe", "contains": "retraso"}}, PHONE),
    ({"kind": "home", "entity": "binary_sensor.door", "to": "on"}, SERVER),
    ({"kind": "event", "event": "app_entry", "match": {"app": "agua"}}, SERVER),
]

# Every fact, with where a guard or a read of it is.
FACT_TABLE = {
    "day": PHONE,
    "time": PHONE,
    "ran": PHONE,
    "weather": SERVER,
    "calendar": SERVER,
    "home": SERVER,
    "entity": SERVER,
    # Not built yet: nothing reads them, on the phone or anywhere.
    "place": SERVER,
    "phone": SERVER,
    "app": SERVER,
    "sleep": SERVER,
}

DAY_GUARD = {"all": [{"fact": "day", "field": "kind", "op": "eq", "value": "workday"}]}
RAIN_GUARD = {"all": [{"fact": "weather", "field": "rain_chance", "op": "gte", "value": 50}]}

# Every kind of step, with where it runs.
STEP_TABLE = [
    (DND, PHONE),
    (NOTICE, PHONE),
    ({"kind": "wait", "seconds": 30}, PHONE),
    ({"kind": "read", "fact": "day", "keep": "hoy"}, PHONE),
    ({"kind": "read", "fact": "time", "keep": "ahora"}, PHONE),
    ({"kind": "read", "fact": "weather", "keep": "tiempo"}, SERVER),
    ({**DND, "only_if": DAY_GUARD}, PHONE),
    ({**DND, "only_if": RAIN_GUARD}, SERVER),
    ({"kind": "call", "tool": "home_assistant_call"}, SERVER),
    ({"kind": "check", "tool": "net_fetch", "pointer": "/on", "op": "eq", "value": True}, SERVER),
]


def test_the_tables_cover_every_kind():
    assert {Trigger.model_validate(t).kind for t, _ in TRIGGER_TABLE} == set(TRIGGERS)
    assert set(FACT_TABLE) == set(FACTS)
    assert {Step.model_validate(s).kind for s, _ in STEP_TABLE} == set(Step.model_fields["kind"].annotation.__args__)


@pytest.mark.parametrize("trigger, where", TRIGGER_TABLE)
def test_where_each_trigger_is(trigger, where):
    assert trigger_where(Trigger.model_validate(trigger)) == where


@pytest.mark.parametrize("fact, where", FACT_TABLE.items())
def test_where_each_fact_is(fact, where):
    assert fact_where(fact) == where


@pytest.mark.parametrize("step, where", STEP_TABLE)
def test_where_each_step_is(step, where):
    assert step_where(Step.model_validate(step)) == where


def book_of(tmp_path, **kw):
    settings = server_settings(tmp_path, wake_timezone="Europe/Madrid", **kw)
    clock = Clock()
    return settings, clock, RoutineBook(settings, now=clock.now)


class Clock:
    def __init__(self):
        self.t = T0

    def now(self):
        return self.t


def test_a_routine_runs_on_the_phone_only_when_every_part_does(tmp_path):
    s, clock, book = book_of(tmp_path)
    make = lambda **kw: book.create("general", RoutineChange(name="R", **kw))  # noqa: E731
    # Case 5 and case 18 without a light: a phone trigger or a time, phone steps, a day check.
    assert runs_on_phone(make(when=[CHARGING], steps=[DND]))
    assert runs_on_phone(make(when=[daily("21:00")], only_if=DAY_GUARD, steps=[{"kind": "read", "fact": "day", "keep": "hoy"}, NOTICE]))
    # Each part that is the server's keeps it there, and says which.
    assert kept_on_server(make(when=[CHARGING], steps=[DND], prompt="Dime algo")) == ["prompt"]
    assert kept_on_server(make(when=[{"kind": "home", "entity": "binary_sensor.door", "to": "on"}], steps=[DND])) == ["when 1"]
    assert kept_on_server(make(when=[CHARGING], only_if=RAIN_GUARD, steps=[DND])) == ["only_if 1"]
    assert kept_on_server(make(when=[CHARGING], steps=[DND, {"kind": "call", "tool": "home_assistant_call"}])) == ["steps 2"]
    assert kept_on_server(make(when=[CHARGING], prompt="Solo un prompt")) == ["prompt", "steps"]


def plan(settings, routines, now=T0, day=lambda d: {"kind": "workday", "weekday": d.isoweekday()}, after=None):
    return plan_of(routines, settings, now, Sources(), [], day, after or (lambda r: r.since), lambda r: None)


def test_the_plan_gives_each_slot_as_an_epoch_for_the_next_days(tmp_path):
    s, clock, book = book_of(tmp_path)
    pill = book.create("general", RoutineChange(name="Pastilla", when=[daily("21:00")], steps=[NOTICE]))
    book.create("general", RoutineChange(name="Mixta", when=[daily("21:00")], steps=[NOTICE], prompt="Dime"))
    book.create("general", RoutineChange(name="Parada", when=[daily("21:00")], steps=[NOTICE], paused=True))
    got = plan(s, book.every())
    [r] = got["routines"]
    assert r["id"] == pill.id and r["version"] and r["steps"][0]["line"]
    days = [datetime(2026, 10, d, 21, 0, tzinfo=ZONE) for d in (26, 27, 28)]
    assert [x["at"] for x in r["slots"]] == [int(d.timestamp()) for d in days]
    assert r["slots"][0]["detail"] == {"slot": "21:00"}
    assert got["zone"] == "Europe/Madrid" and got["until"] == int(datetime(2026, 10, 29, tzinfo=ZONE).timestamp())
    # No routine reads the day: no day facts are sent.
    assert got["days"] == {}
    # The version holds through the day and moves when a routine changes.
    assert plan(s, book.every(), now=T0 + timedelta(hours=2))["version"] == got["version"]
    book.update("general", pill.id, RoutineChange(when=[daily("21:30")]))
    assert plan(s, book.every())["version"] != got["version"]


def test_slots_follow_since_once_quiet_hours_and_the_cap(tmp_path):
    s, clock, book = book_of(tmp_path)
    s.wake_quiet_hours = "22:00-07:00"
    s.routines.phone_plan.slots_max = 2
    early = book.create("general", RoutineChange(name="Temprano", when=[daily("06:50")], steps=[NOTICE]))
    late = book.create("general", RoutineChange(name="Noche", when=[daily("23:00")], steps=[NOTICE]))
    loud = book.create("general", RoutineChange(name="Alarma", when=[daily("23:00")], steps=[NOTICE], quiet="ignore"))
    once = book.create("general", RoutineChange(name="Una vez", when=[daily("20:00", once=True)], steps=[NOTICE]))
    got = {r["id"]: r for r in plan(s, book.every())["routines"]}
    # 06:50 is in quiet hours: it runs when they end, 10 minutes late, within its catch-up window.
    assert [x["slot"][11:16] for x in got[early.id]["slots"]] == ["06:50", "06:50"]
    assert got[early.id]["slots"][0]["at"] == int(datetime(2026, 10, 27, 7, 0, tzinfo=ZONE).timestamp())
    # 23:00 would be eight hours late: the server would skip it, and so does the plan; one that ignores quiet hours rings.
    assert got[late.id]["slots"] == []
    assert len(got[loud.id]["slots"]) == 2 and got[loud.id]["quiet_hours"] is None
    assert [x["once"] for x in got[once.id]["slots"]] == [True]
    # Slots already run (or before the routine was set) are not given again.
    cut = plan(s, book.every(), after=lambda r: datetime(2026, 10, 27, 12, 0, tzinfo=ZONE) if r.id == loud.id else r.since)
    assert [x["slot"][:10] for x in {r["id"]: r for r in cut["routines"]}[loud.id]["slots"]] == ["2026-10-27", "2026-10-28"]
    assert quiet_end(datetime(2026, 10, 26, 23, 0, tzinfo=ZONE), "22:00-07:00") == datetime(2026, 10, 27, 7, 0, tzinfo=ZONE)
    assert quiet_end(datetime(2026, 10, 26, 12, 0, tzinfo=ZONE), "22:00-07:00") is None


def test_the_day_facts_are_worked_out_ahead_when_a_routine_reads_them(tmp_path):
    s, clock, book = book_of(tmp_path)
    book.create("general", RoutineChange(name="Lectivo", when=[CHARGING], only_if=DAY_GUARD, steps=[DND]))
    holidays = {date(2026, 10, 27)}
    got = plan(s, book.every(), day=lambda d: None if d == date(2026, 10, 29) else {"kind": "holiday" if d in holidays else "workday", "weekday": d.isoweekday()})
    assert got["days"] == {
        "2026-10-26": {"kind": "workday", "weekday": 1},
        "2026-10-27": {"kind": "holiday", "weekday": 2},
        "2026-10-28": {"kind": "workday", "weekday": 3},
        # Not known: the phone does not guess, and the routine does not run that day.
        "2026-10-29": None,
    }
    [r] = got["routines"]
    assert r["slots"] == [] and r["when"][0]["where"] == PHONE and r["only_if"]["all"][0] == {**DAY_GUARD["all"][0], "args": {}}


def waker_of(tmp_path, **kw):
    settings, clock, book = book_of(tmp_path, **kw)

    async def begin(routine, message, ended):
        return "r1"

    waker = Waker(settings, book, FakeRuns(), begin, lambda a: True, now=clock.now)
    phone_plan = PhonePlan(settings, waker, book.every, lambda: [])
    waker.on_phone = phone_plan.owns
    return settings, clock, book, waker, phone_plan


async def settle(waker):
    while waker._tasks:
        await asyncio.gather(*list(waker._tasks), return_exceptions=True)


@pytest.mark.anyio
async def test_a_routine_the_phone_holds_never_runs_on_the_server_too(tmp_path):
    s, clock, book, waker, phone_plan = waker_of(tmp_path)
    a = book.create("general", RoutineChange(name="A", when=[daily("18:30")], steps=[DND]))
    b = book.create("general", RoutineChange(name="B", when=[daily("18:30")], steps=[DND]))
    # Before the phone read the plan, the server runs them, as before.
    clock.t = T0 + timedelta(minutes=31)
    assert {w["routine"] for w in await waker.tick()} == {a.id, b.id}
    await settle(waker)
    # The phone reads the plan: from now on they are the phone's.
    assert {r["id"] for r in phone_plan.fetched()["routines"]} == {a.id, b.id}
    assert phone_plan.owns(a.id) and phone_plan.owns(b.id)
    clock.t += timedelta(days=1)
    assert await waker.tick() == []
    # B becomes mixed: still the phone's until the phone reads the plan again, then the server's.
    book.update("general", b.id, RoutineChange(prompt="Dime algo"))
    clock.t += timedelta(days=1)
    assert await waker.tick() == []
    phone_plan.fetched()
    clock.t += timedelta(days=1)
    assert [w["routine"] for w in await waker.tick()] == [b.id]
    await settle(waker)
    # A change the phone heard does not start a routine the phone holds either.
    car = book.create("general", RoutineChange(name="Coche", when=[{"kind": "phone", "match": {"bluetooth": "Coche"}}], steps=[NOTICE]))
    fired: list = []
    triggers = PhoneTriggers(s, book.every, lambda: [], lambda r, d, e: fired.append(r.id) or True, clock.now)
    triggers.owned = phone_plan.owns
    heard = {"id": "c1", "kind": "phone", "bluetooth": "Coche", "edge": "start", "at": clock.t.isoformat()}
    assert triggers.take(heard)["woke"] == [car.id]
    phone_plan.fetched()
    assert triggers.take({**heard, "id": "c2"})["woke"] == [] and fired == [car.id]
    assert waker.fire(car, {"bluetooth": "Coche"}, "phone.start") is False


def ran(routine_id: str, **kw) -> dict:
    return {
        "id": "f1",
        "routine": routine_id,
        "version": "v1",
        "at": T0.isoformat(),
        "ended": (T0 + timedelta(seconds=3)).isoformat(),
        "trigger": {"kind": "event", "event": "phone.start", "detail": {"state": "charging", "edge": "start"}},
        "outcome": "done",
        "steps": [{"line": "No molestar: activado", "status": "done"}],
        **kw,
    }


def test_a_run_on_the_phone_goes_to_the_wake_log_once(tmp_path):
    s, clock, book, waker, phone_plan = waker_of(tmp_path)
    told: list = []
    waker.tell = lambda routine, facts: told.append((routine.name, facts))
    charge = book.create("general", RoutineChange(name="Cargar", when=[CHARGING], steps=[DND]))
    assert phone_plan.take(ran(charge.id)) == {"taken": True}
    assert phone_plan.take(ran(charge.id)) == {"taken": False, "why": "seen"}
    [row] = waker.log.rows()
    assert row["where"] == "phone" and row["outcome"] == "done" and row["did"] == ["No molestar: activado"] and row["trigger"]["event"] == "phone.start"
    assert phone_plan.take(ran("nope", id="f2")) == {"taken": False, "why": "no_routine"}
    # A day fact the phone could not read: told once, the same way as on the server.
    phone_plan.take(ran(charge.id, id="f3", outcome="skipped", reason="unknown", unknown=["day"], steps=[]))
    phone_plan.take(ran(charge.id, id="f4", outcome="skipped", reason="unknown", unknown=["day"], steps=[]))
    assert told == [("Cargar", ["day"])]
    # A notification's words do not reach the log without the share-text switch.
    renfe = book.create("general", RoutineChange(name="Renfe", when=[{"kind": "notification", "match": {"app": "Renfe"}}], steps=[NOTICE]))
    phone_plan.take(ran(renfe.id, id="f5", trigger={"kind": "event", "event": "phone_notification.text", "detail": {"app": "Renfe", "text": "Retraso"}}))
    assert next(r for r in waker.log.rows() if r["id"] == "f5")["trigger"]["detail"] == {"app": "Renfe"}


def test_a_once_slot_run_on_the_phone_ends_the_routine(tmp_path):
    s, clock, book, waker, phone_plan = waker_of(tmp_path)
    once = book.create("general", RoutineChange(name="Una vez", when=[daily("20:00", once=True)], steps=[NOTICE]))
    slot = datetime(2026, 10, 26, 20, 0, tzinfo=ZONE).isoformat()
    phone_plan.take(ran(once.id, trigger={"kind": "time", "slot": slot, "by": "time", "detail": {"slot": "20:00"}}))
    assert book.get("general", once.id).finished is not None


def test_the_routes(tmp_path):
    s, clock, book, waker, phone_plan = waker_of(tmp_path)
    charge = book.create("general", RoutineChange(name="Cargar", when=[CHARGING], steps=[DND]))
    app = FastAPI()
    add_phone_plan_routes(app, phone_plan, lambda: None)
    with TestClient(app) as client:
        got = client.get("/routines/phone-plan").json()
        assert [r["id"] for r in got["routines"]] == [charge.id] and phone_plan.owns(charge.id)
        assert client.post("/routines/phone-runs", json=ran(charge.id)).json() == {"taken": True}
        assert client.post("/routines/phone-runs", json=ran(charge.id, id="bad id")).status_code == 400
        assert client.post("/routines/phone-runs", json=ran(charge.id, id="f9", trigger={"kind": "app"})).status_code == 400


def test_the_card_says_a_routine_runs_on_the_phone(tmp_path):
    s, clock, book = book_of(tmp_path)
    from medra.wake.triggers import words_of

    assert words_of(s, "es")["runs.phone"] == "Se hace en el móvil, también sin conexión"
    assert words_of(s, "en")["runs.phone"]


def test_the_phone_reads_its_plan_in_its_own_language(tmp_path):
    """The lines the phone runs from, and so the ones its runs bring back to the log, are in the language the phone asks
    for, whatever the server's own setting says."""
    s, clock, book, waker, phone_plan = waker_of(tmp_path)
    book.create("general", RoutineChange(name="A", when=[daily("18:30")], steps=[DND]))
    line = lambda plan: plan["routines"][0]["steps"][0]["line"]  # noqa: E731
    assert line(phone_plan.fetched("es")) == "No molestar: activado"
    assert line(phone_plan.fetched("en")) == "Do not disturb: on"
