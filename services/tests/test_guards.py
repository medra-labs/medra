"""What a routine checks before it runs, and what it passes from one step to the next (wake/facts.py): the comparisons as a
table, all or any with facts that cannot be read, the checks read before any model turn, the one rule for what could not
be read, the read step and its values in a step's text, "Probar con lo último", and case 7 of the twenty walked end to
end: a parent's school-day announcement that does not speak on a holiday."""

from datetime import date, datetime, timedelta
from zoneinfo import ZoneInfo

import pytest

from medra.steps import RunStore, Step, StepRunner
from medra.wake.facts import FactReader, OnlyIf, evaluate, guard_holds
from medra.wake.routines import RoutineChange, RoutineError, Schedule

from tests.test_routine_steps import World

ZONE = ZoneInfo("Europe/Madrid")


@pytest.mark.parametrize(
    "actual, op, value, holds",
    [
        ("workday", "eq", "Workday", True),
        ("workday", "ne", "holiday", True),
        (3, "in", [1, 3, 5], True),
        (70, "gte", 50, True),
        (40, "gte", 50, False),
        ("21:30", "gte", "21:00", True),
        ("23:30", "between", ["22:00", "06:00"], True),
        ("05:00", "between", ["22:00", "06:00"], True),
        ("12:00", "between", ["22:00", "06:00"], False),
        ("12:00", "between", ["09:00", "18:00"], True),
        (["Ana", "Luis"], "has", "luis", True),
        (None, "eq", "on", False),
        (True, "eq", True, True),
        (True, "eq", False, False),
    ],
)
def test_each_comparison(actual, op, value, holds):
    assert guard_holds(actual, op, value) is holds


def reader(values: dict):
    async def read(fact, args):
        return values.get(fact)

    return read


@pytest.mark.anyio
async def test_all_and_any_with_facts_that_cannot_be_read():
    rain = {"fact": "weather", "field": "rain_chance", "op": "gte", "value": 50}
    work = {"fact": "day", "field": "kind", "op": "eq", "value": "workday"}
    both = OnlyIf.model_validate({"all": [rain, work]})
    either = OnlyIf.model_validate({"any": [rain, work]})
    assert (await evaluate(both, reader({"weather": {"rain_chance": 80}, "day": {"kind": "workday"}}))).state == "holds"
    held = await evaluate(both, reader({"weather": {"rain_chance": 10}, "day": None}))
    assert held.state == "held" and held.guard == 0, "one that does not hold is enough, whatever was not read"
    unknown = await evaluate(both, reader({"weather": None, "day": {"kind": "workday"}}))
    assert unknown.state == "unknown" and unknown.unknown == ["weather"] and unknown.read == ["day"]
    assert (await evaluate(either, reader({"weather": None, "day": {"kind": "workday"}}))).state == "holds"
    assert (await evaluate(either, reader({"weather": None, "day": {"kind": "weekend"}}))).state == "unknown"
    assert (await evaluate(either, reader({"weather": {"rain_chance": 0}, "day": {"kind": "weekend"}}))).state == "held"
    with pytest.raises(ValueError):
        OnlyIf.model_validate({"all": [rain], "any": [work]})
    with pytest.raises(ValueError, match="fields"):
        OnlyIf.model_validate({"all": [{"fact": "day", "field": "rain", "op": "eq", "value": 1}]})


def event(day: date, hm: str, title: str, calendar: str, all_day: bool = False) -> dict:
    h, m = (int(p) for p in hm.split(":"))
    start = datetime(day.year, day.month, day.day, h, m, tzinfo=ZONE)
    return {"id": f"{title}-{day}", "start": start.isoformat(), "end": (start + timedelta(hours=1)).isoformat(), "title": title, "calendar": calendar, "all_day": all_day}


class School(World):
    """The fake home, with a calendar and a forecast the facts read, and the notices a person would get."""

    def __init__(self, tmp_path, **kw):
        self.events: list[dict] = []
        self.fresh = True
        self.weather: dict | None = {"daily": {"temperature_2m_max": [19.5, 17], "temperature_2m_min": [11, 10], "precipitation_probability_max": [80, 5]}, "current": {"temperature_2m": 14}}
        self.told: list[tuple[str, list[str]]] = []
        super().__init__(tmp_path, **kw)
        self.settings.routines.facts.weather_place = "A Coruña"

    def start(self) -> None:
        super().start()

        async def forecast(place, units):
            return self.weather

        self.waker.facts = FactReader(
            self.settings,
            self.clock.now,
            calendar=lambda since, until: [e for e in self.events if since <= datetime.fromisoformat(e["start"]).date() <= until],
            calendar_fresh=lambda hours: self.fresh,
            forecast=forecast,
            wakes=self.waker.log.rows,
        )
        self.waker.tell = lambda routine, facts: self.told.append((routine.id, facts))


SAY = {
    "kind": "call",
    "tool": "net_send",
    "args": {"url": "http://ha.example:8123/api/services/script/turn_on", "method": "POST", "body": {"entity_id": "script.say_kitchen", "variables": {"message": "Salimos en diez minutos. Hoy, hasta {{read.tiempo.max}}."}}},
    "default": "lo de siempre",
}
WORKDAY = {"all": [{"fact": "day", "field": "kind", "op": "eq", "value": "workday"}]}


@pytest.mark.anyio
async def test_case_7_the_school_day_announcement_speaks_on_school_days_only(tmp_path):
    """A parent on school days: "Los días de cole, a las 8:05 di en el altavoz de la cocina que salimos en diez minutos"."""
    w = School(tmp_path)
    w.clock.t = datetime(2026, 10, 26, 8, 0, tzinfo=ZONE)
    w.routine([{"kind": "read", "fact": "weather", "args": {"day": "today"}, "keep": "tiempo"}, SAY], schedule=Schedule(kind="weekdays", at="08:05"), only_if=WORKDAY)
    # Monday: a school day. The light's script says the text with the day's high, read by the read step.
    w.clock.t = datetime(2026, 10, 26, 8, 5, 20, tzinfo=ZONE)
    [woke] = await w.waker.tick()
    await w.settle()
    assert woke["guards"] == [{"fact": "day", "field": "kind", "value": "workday", "holds": True}]
    [run] = RunStore(w.settings).every()
    assert run["state"] == "done" and run["read"]["tiempo"]["fields"]["max"] == 19.5
    said = [c[3] for c in w.home.calls if c[1] == "POST"]
    assert said == [{"entity_id": "script.say_kitchen", "variables": {"message": "Salimos en diez minutos. Hoy, hasta 19.5 °C."}}]
    # Tuesday is a holiday in the calendar: it does not speak, and the log says the check held it.
    w.events.append(event(date(2026, 10, 27), "00:00", "Festivo local", "Festivos en España", all_day=True))
    w.clock.t = datetime(2026, 10, 27, 8, 5, 20, tzinfo=ZONE)
    [held] = await w.waker.tick()
    await w.settle()
    assert held["outcome"] == "skipped" and held["reason"] == "guard"
    assert len([c for c in w.home.calls if c[1] == "POST"]) == 1 and len(RunStore(w.settings).every()) == 1


@pytest.mark.anyio
async def test_checks_are_read_before_any_model_turn_and_what_cannot_be_read_is_told_once(tmp_path):
    w = School(tmp_path)
    w.clock.t = datetime(2026, 10, 25, 20, 0, tzinfo=ZONE)
    exam = {"all": [{"fact": "calendar", "field": "has_event", "op": "eq", "value": True, "args": {"day": "tomorrow", "title": "examen"}}]}
    r = w.book.create("general", RoutineChange(name="Repasar", prompt="Recuérdame repasar.", schedule=Schedule(kind="day", at="21:00"), only_if=exam))
    # No exam tomorrow: no model turn at all.
    w.clock.t = datetime(2026, 10, 25, 21, 0, 10, tzinfo=ZONE)
    [held] = await w.waker.tick()
    assert held["reason"] == "guard" and w.began == []
    # The calendar has not been sent for too long: Medra does not guess, does not run, and tells the person once.
    w.fresh = False
    for day in (26, 27):
        w.clock.t = datetime(2026, 10, day, 21, 0, 10, tzinfo=ZONE)
        [unknown] = await w.waker.tick()
        assert unknown["reason"] == "unknown" and w.began == []
    assert w.told == [(r.id, ["calendar"])], "told once, not every night"
    # Read again, and an exam tomorrow: it wakes the model.
    w.fresh = True
    w.events.append(event(date(2026, 10, 29), "09:00", "Examen de Física", "Clases"))
    w.clock.t = datetime(2026, 10, 28, 21, 0, 10, tzinfo=ZONE)
    [ran] = await w.waker.tick()
    assert ran.get("run") == "r1" and len(w.began) == 1
    # A later failure to read is told again, since it was read in between.
    w.fresh = False
    w.clock.t = datetime(2026, 10, 29, 21, 0, 10, tzinfo=ZONE)
    await w.waker.tick()
    assert w.told == [(r.id, ["calendar"]), (r.id, ["calendar"])]
    # By hand the person asked: its checks do not hold it back.
    assert (await w.waker.wake(r, {"kind": "manual"})).get("run") == "r1"


@pytest.mark.anyio
async def test_a_steps_own_check_skips_it_and_a_value_not_read_takes_the_default(tmp_path):
    w = School(tmp_path)
    w.weather = None
    rainy = {"any": [{"fact": "weather", "field": "rain_chance", "op": "gte", "value": 50}]}
    w.routine(
        [
            {"kind": "read", "fact": "weather", "keep": "tiempo", "on_fail": "continue"},
            {**SAY, "only_if": rainy},
            {**SAY, "args": {**SAY["args"], "body": {"entity_id": "script.say_kitchen", "variables": {"message": "Máxima: {{read.tiempo.max}}"}}}},
        ]
    )
    await w.at_seven()
    [run] = RunStore(w.settings).every()
    statuses = [(s["status"], s["error"]) for s in run["steps"]]
    assert statuses == [("failed", "unknown: weather"), ("skipped", "unknown: weather"), ("done", None)]
    assert [c[3]["variables"]["message"] for c in w.home.calls if c[1] == "POST"] == ["Máxima: lo de siempre"]
    assert w.told == [(run["routine"], ["weather"])], "the read and the check that could not read are told once"


def test_values_never_decide_where_a_call_goes_and_name_only_what_starts_it(tmp_path):
    w = School(tmp_path)
    where = {"kind": "call", "tool": "net_send", "args": {"url": "http://ha.example:8123/api/services/script/{{read.x.now}}", "method": "POST"}}
    with pytest.raises(RoutineError, match="decides where the call goes"):
        w.routine([{"kind": "read", "fact": "time", "keep": "x"}, where])
    with pytest.raises(RoutineError, match="no read step before it"):
        w.routine([{**SAY, "args": {**SAY["args"], "body": {"m": "{{read.nada.max}}"}}}])
    with pytest.raises(RoutineError, match="gives slot"):
        w.routine([{**SAY, "args": {**SAY["args"], "body": {"m": "{{trigger.title}}"}}}])
    ok = w.routine([{**SAY, "args": {**SAY["args"], "body": {"m": "Son las {{trigger.slot}}"}}}])
    assert ok.steps[0].args["body"]["m"].endswith("{{trigger.slot}}")
    with pytest.raises(ValueError, match="read step"):
        Step(kind="read", fact="weather")
    with pytest.raises(ValueError, match="day is one of"):
        Step(kind="read", fact="weather", keep="t", args={"day": "ayer"})


def test_the_api_shows_the_checks_and_tries_with_the_last_in_the_persons_words(tmp_path):
    from fastapi.testclient import TestClient

    from medra.server import create_app
    from tests.test_wake import Model, server_settings

    s = server_settings(tmp_path)
    with TestClient(create_app(s, provider_of=lambda st, name: Model())) as client:
        facts = client.get("/routines/facts", params={"lang": "es"}).json()["facts"]
        weather = next(f for f in facts if f["fact"] == "weather")
        assert weather["title"] == "El tiempo" and {"name": "rain_chance", "type": "number", "unit": "%", "title": "probabilidad de lluvia"} in weather["fields"]
        late = {"all": [{"fact": "time", "field": "now", "op": "between", "value": ["22:00", "06:00"]}]}
        made = client.post("/agents/general/routines", params={"lang": "es"}, json={"name": "Noche", "prompt": "Hola.", "schedule": {"kind": "day", "at": "23:00"}, "only_if": late})
        assert made.status_code == 200, made.text
        shown = made.json()
        assert shown["only_if_said"] == {"all": True, "said": "Todo esto", "lines": ["La hora: hora está entre 22:00 y 06:00"]}
        assert shown["when_said"] == ["Cada día a las 23:00"] and shown["problems"] == []
        tried = client.post(f"/routines/general/{shown['id']}/try-last", params={"lang": "es"}).json()
        assert tried["would"] in ("holds", "held", "none") and tried["said"]
        assert client.get("/wakes").json() == []


@pytest.mark.anyio
async def test_try_with_the_last_runs_nothing(tmp_path):
    w = School(tmp_path)
    w.clock.t = datetime(2026, 10, 26, 7, 30, tzinfo=ZONE)
    plain = {**SAY, "args": {**SAY["args"], "body": {"entity_id": "script.say_kitchen"}}}
    r = w.routine([{**plain, "only_if": {"all": [{"fact": "weather", "field": "rain_chance", "op": "gte", "value": 50}]}}], only_if=WORKDAY)
    out = await w.waker.try_last(r)
    assert out["trigger"]["slot"] == "2026-10-26T07:00+01:00" and out["would"] == "holds"
    assert out["steps"] == [{"index": 0, "kind": "call", "would": "run", "guards": [{"fact": "weather", "field": "rain_chance", "value": 80, "holds": True}]}]
    assert w.home.calls == [] and w.began == [] and w.waker.log.rows() == [] and RunStore(w.settings).every() == []
    w.fresh = False
    out = await w.waker.try_last(r)
    assert out["would"] == "unknown" and out["unknown"] == ["day"] and w.told == [], "a dry try tells nobody"
