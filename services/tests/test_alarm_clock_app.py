"""The Despertador app (services/apps/alarm-clock.json, apps/alarm.py, Phase 6 P2) and the change by hand it makes
(AlarmClock.set_time, POST /alarm-clock/time, the alarm_clock_set tool). Invented nights and calendar only.

The app reads Medra's own wake plan and says it in the person's language; the only thing it changes is the next
morning's time in that plan, read back before it says it worked. Nothing rings and nothing in the home is called."""

import asyncio
import json
from datetime import date, datetime, timedelta

import pytest
from fastapi.testclient import TestClient

from medra.alarm_clock import AlarmClock, ChangeRefused, alarm_clock_tools
from medra.apps.alarm import alarm_summary
from medra.apps.book import AppBook
from medra.apps.sandbox import sandbox_faults
from medra.apps.template import AppError, load_templates
from medra.server import create_app
from medra.settings import Settings

from tests.test_alarm_clock import MONDAY, SLEEP, ZONE, FakeLearner, event
from tests.test_wake import Model, server_settings

SUNDAY_EVENING = datetime(2026, 10, 25, 22, 1, tzinfo=ZONE)


def planned(tmp_path, events=None, sleep=SLEEP, **change) -> AlarmClock:
    s = Settings()
    s.alarm_clock = s.alarm_clock.model_copy(update={"mode": "shadow", "dir": tmp_path / "alarm_clock", **change})
    return AlarmClock(s, FakeLearner(events if events is not None else [event(MONDAY, "06:40", "Despertar")], sleep), lambda: SUNDAY_EVENING)


def app_of(tmp_path, clock: AlarmClock | None, lang: str = "es") -> tuple[AppBook, str]:
    book = AppBook(Settings(apps_dir=tmp_path / "apps", notes_dir=tmp_path / "notes", agents_dir=tmp_path / "agents"), today=SUNDAY_EVENING.date())
    if clock is not None:
        book.sources["alarm_clock"] = clock.app_view
    return book, book.create("alarm-clock", {}, widget=True, lang=lang)["id"]


def summary(book: AppBook, app: str) -> dict:
    return book.get(app)["data"]["summary"]


# --- the template ------------------------------------------------------------------------------------------------------


def test_the_template_ships_its_part_and_declares_only_the_tool_that_changes_the_time():
    t = load_templates()["alarm-clock"]
    assert t.view == "alarm_clock" and t.kind == "note" and t.tools == ["alarm_clock_set"]
    assert t.locale("es").name == "Despertador" and set(t.texts["es"]) == set(t.texts["en"])
    known = {e.tool.name for e in alarm_clock_tools(planned_clock())} | {"app_data"}
    assert sandbox_faults(t.part_html["clock"], 60_000, t.tools, known=known) == []
    # The part never reaches a host or another tool, so it cannot ring anything or call the home.
    html = t.part_html["clock"]
    assert "medra.fetch" not in html and "medra.send" not in html and "routines.run" not in html
    assert html.count("medra.tools.call(") == 1 and 'medra.tools.call("alarm_clock_set"' in html


def test_the_part_keeps_the_pages_side_margin_and_taking_a_change_back_never_says_it_was_changed():
    import re

    html = load_templates()["alarm-clock"].part_html["clock"]
    # It takes the whole screen, edge to edge (AppPage), so its own padding is the page's 20 dp margin.
    wrap = re.search(r"\.wrap \{[^}]*padding: (\d+)px (\d+)px", html)
    assert wrap and int(wrap.group(2)) >= 16
    # "Como la calcula" and taking a skip back say they went back to the rule, with or without a time worked out yet.
    undo = html[html.index('$("rule")') : html.index('if (medra.onBack)')]
    assert "why_hand" not in undo and undo.count("change({ undo: true }, back)") == 2
    t = load_templates()["alarm-clock"]
    assert all(t.texts[lang]["saved_back_later"] for lang in ("en", "es"))


def planned_clock() -> AlarmClock:
    return AlarmClock(Settings(), FakeLearner([], None))


def test_a_book_without_the_server_says_it_cannot_reach_the_despertador_and_writes_nothing(tmp_path):
    book, app = app_of(tmp_path, None)
    s = summary(book, app)
    assert s["state"] == "unlinked" and s["time_text"] == "—" and "no se llega" in s["why_text"]
    with pytest.raises(AppError):
        book.append(app, {"time": "07:00"})


def test_off_says_so_and_shows_no_time(tmp_path):
    book, app = app_of(tmp_path, planned(tmp_path, mode="off"))
    s = summary(book, app)
    assert s["state"] == "off" and s["steps"] == [] and "apagado" in s["why_text"]


# --- what it shows -----------------------------------------------------------------------------------------------------


def test_the_next_morning_why_the_steps_and_the_week_in_the_persons_language(tmp_path):
    clock = planned(tmp_path)
    asyncio.run(clock.tick())
    clock.compare("2026-10-26", "06:30", "hermes")
    book, app = app_of(tmp_path, clock)
    s = summary(book, app)
    assert s["state"] == "on" and s["quiet_text"].startswith("En prueba")
    assert s["when_text"] == "Mañana, lunes" and s["time_text"] == "06:40" and s["morning"] == "2026-10-26"
    assert s["why_text"] == "Tienes «Despertar» en el calendario a las 06:40." and s["why_short"] == "Despertar a las 06:40"
    # The usual bedtime learned (23:40) to 06:40 is 7 h, the night the rule counts: the top of the scale.
    assert (s["sleep_text"], s["sleep_hours_text"], s["sleep_level"]) == ("Dormirías 7 h", "7 h", 4)
    # The light at the time, the TV ten minutes on, the speech when the routine's model turn writes it; none set up yet.
    assert [(x["kind"], x["at"], x["ready"]) for x in s["steps"]] == [("light", "06:40", False), ("tv", "06:50", False), ("speech", "07:10", False)]
    assert s["steps"][0]["label"] == "Luz del cuarto, se enciende poco a poco" and s["routine_text"].startswith("Aún faltan")
    assert [d["day"] for d in s["week"]] == ["L", "M", "X", "J", "V", "S", "D"]
    monday = s["week"][0]
    assert monday["next"] and monday["time"] == "06:40" and monday["other"] == "06:30" and s["has_other"]
    assert all(d["ahead"] for d in s["week"][1:])  # worked out now from the calendar, not kept yet
    assert [m["title"] for m in s["made"]] == ["Por la tarde"]
    widget = book.get(app)["widget_program"]
    # The widget is the alarms' own part (alarm-clock-widget.html), fed by every alarm (tests/test_alarm_widget_looks.py).
    assert "alarm-clock-widget" not in widget and "Sandbox(" in widget and "data.summary.next" in widget


@pytest.mark.parametrize(
    ("row", "said"),
    [
        ({"source": "first_event", "because": {"title": "Clase", "event_at": "09:00", "lead": 75}, "time": "07:45"}, "Clase a las 09:00, 75 min antes."),
        ({"source": "usual", "because": {}, "time": "07:20"}, "Tu hora de despertar de siempre; esa mañana no hay nada con hora."),
        ({"source": "after_sleep", "because": {"off": "00:10", "hours": 7.0, "capped": None}, "time": "07:10"}, "Dejaste el móvil a las 00:10, y 7 h de sueño dan las 07:10."),
        ({"source": "after_sleep", "because": {"off": "04:30", "hours": 7.0, "capped": "11:00", "holiday": "Navidad"}, "time": "11:00"}, "Navidad es festivo. Dejaste el móvil a las 04:30, y 7 h de sueño dan las 11:00. En fin de semana, nunca después de las 11:00."),
        ({"source": "after_sleep_later", "because": {"plan_at": "06:00"}, "time": None}, "No hay «Despertar» en el calendario, así que se calcula a las 06:00 según cuándo dejaste el móvil."),
        ({"source": "cache", "because": {"from": "2026-10-19", "at": "06:45"}, "time": "06:45"}, "No se pudo leer el calendario; el lunes pasado el «Despertar» era a las 06:45."),
        ({"source": "not_a_day", "because": {}, "time": None, "for": "2026-10-31"}, "El sábado no es uno de sus días."),
        ({"source": "nothing", "because": {}, "time": None}, "Aún no hay de dónde sacarla: nada con hora y ninguna hora de despertar aprendida."),
        ({"source": "hand", "because": {"rule_time": "06:40"}, "time": "07:00"}, "Cambiada a mano para esta mañana. Sin el cambio, 06:40."),
        ({"source": "skipped", "because": {"rule_time": "06:40"}, "time": None}, "Saltada a mano: esta mañana no te despierta. La siguiente vuelve sola."),
    ],
)
def test_why_is_said_from_the_rules_facts_for_every_source(tmp_path, row, said):
    book, app = app_of(tmp_path, None)
    view = {"mode": "shadow", "morning": "2026-10-26", "today": "2026-10-25", "next": {"for": "2026-10-26", "steps": [], **row}, "sleep_hours": 7.0, "routine": {}}
    book.sources["alarm_clock"] = lambda: view
    assert summary(book, app)["why_text"] == said


def test_a_short_night_colours_its_figure_lower_on_the_scale(tmp_path):
    clock = planned(tmp_path, events=[event(MONDAY, "06:00", "Despertar")])
    asyncio.run(clock.tick())
    book, app = app_of(tmp_path, clock)
    s = summary(book, app)
    assert (s["sleep_hours_text"], s["sleep_level"]) == ("6 h 20", 3)


# --- the change by hand ------------------------------------------------------------------------------------------------


def test_a_change_by_hand_is_the_newest_row_survives_working_it_out_again_and_can_be_taken_back(tmp_path):
    clock = planned(tmp_path, fallback_in_shadow=True)
    asyncio.run(clock.tick())
    pings = []
    clock.on_change = lambda: pings.append(1)
    row = clock.set_time(MONDAY, "07:00")
    assert row["time"] == "07:00" and row["source"] == "hand" and row["trigger"] == "change" and row["fired"] is False
    assert row["by_rule"]["time"] == "06:40" and row["steps"][0]["at"] == "07:00"
    assert clock.tonight()["night_id"] == "2026-10-26T07:00" and pings == [1]
    # The evening or the morning plan working the morning out again keeps the person's time.
    assert asyncio.run(clock.evening())["time"] == "07:00"
    skipped = clock.set_time(MONDAY, None)
    assert skipped["time"] is None and skipped["source"] == "skipped" and clock.tonight()["state"] == "off"
    back = clock.set_time(MONDAY, None, undo=True)
    assert back["time"] == "06:40" and back["source"] == "calendar" and "by_rule" not in back
    assert clock.hands() == {}
    book, app = app_of(tmp_path, clock)
    assert [m["title"] for m in summary(book, app)["made"]][:2] == ["Cambiada a mano", "Cambiada a mano"]


def test_the_app_says_the_change_and_the_time_without_it(tmp_path):
    clock = planned(tmp_path)
    asyncio.run(clock.tick())
    clock.set_time(MONDAY, "07:15")
    book, app = app_of(tmp_path, clock)
    s = summary(book, app)
    assert s["time_text"] == "07:15" and s["hand"] == "time" and s["rule_time"] == "06:40"
    assert s["why_text"] == "Cambiada a mano para esta mañana. Sin el cambio, 06:40." and s["base_minutes"] == 7 * 60 + 15
    assert s["steps"][0]["at"] == "07:15" and s["week"][0]["time"] == "07:15"


def test_only_the_next_morning_changes_and_never_while_off(tmp_path):
    clock = planned(tmp_path)
    asyncio.run(clock.tick())
    with pytest.raises(ChangeRefused) as other:
        clock.set_time(MONDAY + timedelta(days=1), "07:00")
    assert other.value.status == 409
    off = planned(tmp_path / "off", mode="off")
    with pytest.raises(ChangeRefused):
        off.set_time(MONDAY, "07:00")
    assert not (tmp_path / "off" / "alarm_clock").exists()


def test_before_any_evening_the_next_morning_is_tomorrow_and_a_change_is_kept_for_it(tmp_path):
    clock = planned(tmp_path)
    assert clock.next_morning() == date(2026, 10, 26)
    assert clock.set_time(MONDAY, "06:55")["time"] == "06:55" and clock.nights()[0]["by_rule"]["time"] == "06:40"



@pytest.mark.parametrize(("hm", "morning"), [("04:51", date(2026, 10, 25)), ("05:59", date(2026, 10, 25)), ("06:00", date(2026, 10, 26)), ("15:00", date(2026, 10, 26))])
def test_before_the_mornings_plan_has_run_the_next_morning_is_today(tmp_path, hm, morning):
    hour, minute = (int(p) for p in hm.split(":"))
    clock = planned(tmp_path)
    clock.now = lambda: datetime(2026, 10, 25, hour, minute, tzinfo=ZONE)
    assert clock.next_morning() == morning

# --- through the server: the endpoint, and the app's tool asked of the person ---------------------------------------


def test_the_endpoint_and_the_apps_tool_change_only_medras_plan_once_allowed(tmp_path):
    s = server_settings(tmp_path)
    s.learning.dir = tmp_path / "learning"
    s.alarm_clock = s.alarm_clock.model_copy(update={"mode": "shadow"})
    tomorrow = datetime.now().astimezone().date() + timedelta(days=1)
    app = AppBook(s).create("alarm-clock", {}, lang="es")["id"]
    with TestClient(create_app(s, provider_of=lambda settings, name: Model())) as c:
        assert c.post("/signals/kinds/calendar", json={"on": True}).status_code == 200
        c.post("/signals", json={"signals": {"calendar": [event(tomorrow, "06:50", "Despertar")]}})
        c.post("/alarm-clock/run")
        shown = c.get(f"/apps/{app}").json()["data"]["summary"]
        assert shown["time_text"] == "06:50" and shown["morning"] == tomorrow.isoformat()

        assert c.post("/alarm-clock/time", json={"for": "mañana", "time": "07:00"}).status_code == 422
        assert c.post("/alarm-clock/time", json={"for": tomorrow.isoformat(), "time": "7:00"}).status_code == 422
        assert c.post("/alarm-clock/time", json={"for": (tomorrow + timedelta(days=3)).isoformat(), "time": "07:00"}).status_code == 409
        done = c.post("/alarm-clock/time", json={"for": tomorrow.isoformat(), "time": "07:05"})
        assert done.status_code == 200, done.text
        assert done.json()["row"]["time"] == "07:05" and c.get("/alarm-clock").json()["nights"][0]["time"] == "07:05"

        listed = {t["name"]: t for t in c.get(f"/apps/{app}/tools").json()}
        assert listed["alarm_clock_set"]["effect"] == "write" and listed["alarm_clock_set"]["permission"] == "ask"
        ask = c.post(f"/apps/{app}/tools/alarm_clock_set", json={"args": {"for": tomorrow.isoformat(), "time": "07:20"}})
        assert ask.status_code == 403 and ask.json()["detail"]["permission"] == "ask"
        # The phone asks with what the call does, not with the line its call shows while it runs ("Cambiando la hora").
        assert ask.json()["detail"]["asks"] == "despertarte a las 07:20 la próxima mañana"
        assert c.get("/alarm-clock").json()["nights"][0]["time"] == "07:05"  # nothing changed before the person said yes
        c.post(f"/apps/{app}/grants", json={"tool": "alarm_clock_set", "permission": "allow"})
        ran = c.post(f"/apps/{app}/tools/alarm_clock_set", json={"args": {"for": tomorrow.isoformat(), "time": "07:20"}})
        assert ran.status_code == 200, ran.text
        assert json.loads(ran.json()["result"])["row"]["time"] == "07:20"
        # The app as it comes back already reads the plan again: what the person will see.
        assert ran.json()["app"]["data"]["summary"]["time_text"] == "07:20"
        refused = c.post(f"/apps/{app}/tools/alarm_clock_set", json={"args": {"for": "2000-01-01", "time": "07:20"}})
        assert "only the next morning" in refused.json()["result"]
        # Nothing fired and nothing went to the home: no row says it fired, and no wake ran.
        assert all(r["fired"] is False for r in c.get("/alarm-clock").json()["nights"])
        assert c.get("/wakes").json() == []
