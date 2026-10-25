"""What starts a routine (wake/triggers.py): every scheduled kind on the one scheduler, old routines read as triggers, and
case 1 of the twenty walked end to end: the Despertador's routine starts at the hour the Despertador worked out, and
again at the new hour when the morning plan changes it."""

from datetime import date, datetime, timedelta
from zoneinfo import ZoneInfo

import pytest

from medra.steps import RunStore, Step
from medra.wake.api import next_slot
from medra.wake.routines import EventRule, RoutineChange, Schedule
from medra.wake.triggers import Sources, Trigger, slots_of, sun_at, triggers_of

from tests.test_routine_steps import LIGHT_ON, SUNRISE, World

ZONE = ZoneInfo("Europe/Madrid")


def at(day: int, hour: int, minute: int = 0) -> datetime:
    return datetime(2026, 10, day, hour, minute, tzinfo=ZONE)


def event(start: datetime, end: datetime, title: str, calendar: str, all_day: bool = False) -> dict:
    return {"id": f"{title}-{start:%d%H%M}", "start": start.isoformat(), "end": end.isoformat(), "title": title, "calendar": calendar, "all_day": all_day}


def calendar_of(events: list[dict]):
    def read(since: date, until: date) -> list[dict]:
        return [e for e in events if since <= datetime.fromisoformat(e["start"]).date() <= until]

    return read


def test_the_sun_is_where_the_almanac_puts_it():
    # Madrid, the summer solstice of 2026: sunrise about 06:45 and sunset about 21:48, summer time.
    rise = sun_at(date(2026, 6, 21), 40.4168, -3.7038, True).astimezone(ZONE)
    down = sun_at(date(2026, 6, 21), 40.4168, -3.7038, False).astimezone(ZONE)
    assert abs((rise - datetime(2026, 6, 21, 6, 45, tzinfo=ZONE)).total_seconds()) < 240, rise
    assert abs((down - datetime(2026, 6, 21, 21, 48, tzinfo=ZONE)).total_seconds()) < 240, down
    # No sunset in Tromsø at midsummer.
    assert sun_at(date(2026, 6, 21), 69.65, 18.96, False) is None


def test_each_scheduled_kind_falls_where_its_source_says():
    shifts = [event(at(27, 7), at(27, 15), "Turno de mañana", "Turnos"), event(at(26, 9), at(26, 10), "Clase", "Clases"), event(at(27, 0), at(28, 0), "Fiesta", "Turnos", all_day=True)]
    sources = Sources(
        nights=lambda: [{"for": "2026-10-27", "time": "07:30", "starts": "07:00"}, {"for": "2026-10-27", "time": "08:00", "starts": "07:30"}, {"for": "2026-10-26", "time": None, "starts": None}],
        calendar=calendar_of(shifts),
        sun=lambda: (43.37, -8.40),
    )
    window = (at(26, 0), at(28, 0))

    def slots(trigger: dict) -> list[tuple[str, dict]]:
        return [(s.strftime("%d %H:%M"), given) for s, given in slots_of(Trigger.model_validate(trigger), sources, *window)]

    assert [s for s, _ in slots({"kind": "time", "schedule": {"kind": "weekdays", "at": "07:00"}})] == ["26 07:00", "27 07:00"]
    # The newest row of a morning holds; a morning with no start gives none.
    [(when, given)] = slots({"kind": "moment", "source": "alarm_clock", "offset_min": -10})
    assert when == "27 06:50" and given["wake"] == "07:30" and given["starts"] == "07:00"
    nurse = slots({"kind": "moment", "source": "calendar", "match": {"calendar": "Turnos"}, "offset_min": -90})
    assert nurse == [("27 05:30", {"slot": "2026-10-27T05:30+01:00", "title": "Turno de mañana", "starts": "07:00", "ends": "15:00"})], "the all-day event is not a time"
    assert [s for s, _ in slots({"kind": "calendar", "match": {"calendar": "Clases"}, "edge": "end"})] == ["26 10:00"]
    [(start, lasting)] = slots({"kind": "calendar", "match": {"title": "clase"}, "while": True})
    assert start == "26 09:00" and lasting["ends"] == "10:00"
    sunrise = slots({"kind": "moment", "source": "sunrise"})
    assert [s[:2] for s, _ in sunrise] == ["26", "27"] and all("08:" in s for s, _ in sunrise), sunrise
    # Without where the person lives, the sun never falls.
    assert slots_of(Trigger(kind="moment", source="sunset"), Sources(), *window) == []


def test_old_routines_are_read_as_triggers(tmp_path):
    w = World(tmp_path)
    r = w.book.create("general", RoutineChange(name="Vieja", prompt="Hola.", schedule=Schedule(kind="day", at="07:00"), events=[EventRule(kind="app_entry", match={"app": "agua"})]))
    assert [t.kind for t in triggers_of(r)] == ["time", "event"]
    assert triggers_of(r)[1].match == {"app": "agua"}
    with pytest.raises(Exception, match="something that starts it"):
        w.book.create("general", RoutineChange(name="Nada", prompt="Hola."))


@pytest.mark.anyio
async def test_case_1_the_alarm_starts_at_the_hour_the_despertador_worked_out(tmp_path):
    """Jose, the alarm: "Despiértame con la luz y la tele según mi primera cita". The routine starts when the Despertador's
    steps start, not at a stand-in cron, and follows the morning plan when it moves the hour."""
    w = World(tmp_path)
    nights = [{"for": "2026-10-26", "time": "07:30", "starts": "07:00"}]
    w.waker.sources.nights = lambda: nights
    w.book.access = lambda need: need != "alarm_clock"
    alarm = {"kind": "moment", "source": "alarm_clock"}
    with pytest.raises(Exception, match="Despertador"):
        w.routine([SUNRISE, LIGHT_ON], schedule=None, when=[alarm], quiet="ignore")
    w.book.access = lambda need: True
    r = w.routine([SUNRISE, LIGHT_ON], schedule=None, when=[alarm], quiet="ignore", catch_up_minutes=10)
    assert next_slot(r, w.clock.now(), None, w.waker.sources) == "2026-10-26T07:00+01:00"
    # The morning plan moves the hour ten minutes later: at 7:00 nothing starts.
    nights.insert(0, {"for": "2026-10-26", "time": "07:40", "starts": "07:10"})
    assert await w.at_seven() == []
    w.clock.t = at(26, 7, 10) + timedelta(seconds=20)
    [woke] = await w.waker.tick()
    await w.settle()
    assert woke["trigger"]["by"] == "moment" and woke["trigger"]["slot"] == "2026-10-26T07:10+01:00"
    assert woke["trigger"]["detail"] == {"wake": "07:40", "starts": "07:10"}
    [run] = RunStore(w.settings).every()
    assert run["state"] == "done" and run["wake_time"] == "07:10"
    assert w.home.scripts() == ["script.sunrise"]
    # The slot is kept: the next tick does not run it again.
    w.clock.t += timedelta(minutes=1)
    assert await w.waker.tick() == []


@pytest.mark.anyio
async def test_a_calendar_event_starts_a_routine_and_a_missed_one_is_not_made_up(tmp_path):
    w = World(tmp_path)
    exams = [event(at(26, 7), at(26, 9), "Examen", "Clases")]
    w.waker.sources.calendar = calendar_of(exams)
    w.routine([SUNRISE], schedule=None, when=[{"kind": "calendar", "match": {"calendar": "Clases"}}], catch_up_minutes=5)
    [woke] = await w.at_seven()
    assert woke["trigger"]["by"] == "calendar" and woke["trigger"]["detail"]["title"] == "Examen"
    # An event whose start the phone sent too late is past the window: it is skipped and said, never run late.
    exams.append(event(at(26, 7, 30), at(26, 8), "Otro", "Clases"))
    w.clock.t = at(26, 7, 50)
    [late] = await w.waker.tick()
    assert late["outcome"] == "skipped" and late["reason"] == "missed"


def test_the_card_says_each_start_in_the_persons_words(tmp_path):
    from medra.settings import Settings
    from medra.wake.triggers import said

    s = Settings()
    assert said(Trigger(kind="moment", source="calendar", match={"calendar": "Turnos"}, offset_min=-90), s, "es") == "A la hora de un evento de «Turnos», 90 min antes"
    assert said(Trigger.model_validate({"kind": "calendar", "match": {"calendar": "Clases"}, "while": True}), s, "es") == "Mientras dure un evento de «Clases»"
    assert said(Trigger(kind="time", schedule=Schedule(kind="weekdays", at="07:00")), s, "es") == "Los días laborables a las 07:00"
    assert said(Trigger(kind="moment", source="alarm_clock"), s, "en") == "When the Despertador starts"
