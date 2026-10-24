"""The morning summary: its time and the quiet hours, when it is due, the person's choice, what it is made from (the weather,
the apps' goals, what agents wait on, the connectors it may read), today's card, its one notification under every rule, and
the wake log (morning.py)."""

import asyncio
from dataclasses import replace
from datetime import date, datetime, timedelta
from zoneinfo import ZoneInfo

import pytest
from fastapi.testclient import TestClient

from medra.harness.manifest import Effect
from medra.morning import MorningBook, MorningError, MorningSummary, due, slot_of, split_answer
from medra.server import create_app
from medra.settings import Settings
from medra.tools.registry import define

from tests.test_wake import Model, server_settings

ZONE = ZoneInfo("Europe/Madrid")


def at(day: int, hour: int, minute: int = 0) -> datetime:
    return datetime(2026, 10, day, hour, minute, tzinfo=ZONE)


@pytest.mark.parametrize(
    ("time", "quiet", "slot"),
    [
        ("07:30", "23:00-07:00", at(22, 7, 30)),
        ("06:30", "23:00-07:00", at(22, 7, 0)),  # inside the quiet hours: when they end
        ("06:30", None, at(22, 6, 30)),
        ("09:00", "08:00-10:00", at(22, 10, 0)),
        ("00:15", "23:00-07:00", at(22, 7, 0)),
    ],
)
def test_the_summary_waits_for_the_quiet_hours_to_end(time, quiet, slot):
    assert slot_of(date(2026, 10, 22), time, quiet, ZONE) == slot


def settings_with(tmp_path, **morning) -> Settings:
    s = server_settings(tmp_path, notify_dir=tmp_path / "notifications", proactive_dir=tmp_path / "proactive")
    s.morning = s.morning.model_copy(update={"on": True, "dir": tmp_path / "morning", **morning})
    return s


@pytest.mark.parametrize(
    ("now", "choice", "made", "expected"),
    [
        (at(22, 7, 0), {"on": True, "at": "07:30"}, None, None),  # not yet
        (at(22, 7, 30), {"on": True, "at": "07:30"}, None, at(22, 7, 30)),
        (at(22, 9, 0), {"on": True, "at": "07:30"}, None, at(22, 7, 30)),  # the server was down: still made
        (at(22, 12, 0), {"on": True, "at": "07:30"}, None, None),  # too late to be a morning summary
        (at(22, 9, 0), {"on": True, "at": "07:30"}, "2026-10-22", None),  # made already
        (at(22, 9, 0), {"on": True, "at": "07:30"}, "2026-10-21", at(22, 7, 30)),
        (at(22, 9, 0), {"on": False, "at": "07:30"}, None, None),
    ],
)
def test_when_it_is_due(tmp_path, now, choice, made, expected):
    s = settings_with(tmp_path).model_copy(update={"wake_quiet_hours": "23:00-07:00"})
    assert due(now, choice, made, s) == expected


def test_it_is_never_due_when_the_server_turned_it_off(tmp_path):
    s = settings_with(tmp_path, enabled=False)
    assert due(at(22, 9), {"on": True, "at": "07:30"}, None, s) is None


@pytest.mark.parametrize(
    ("text", "screen", "line"),
    [
        ("```openui-lang\nroot = Reply([t])\nt = Text(\"Sol\")\n```\nHoy hace sol.", 'root = Reply([t])\nt = Text("Sol")', "Hoy hace sol."),
        ("Buenos días.\n```\nroot = Reply([])\n```", "root = Reply([])", "Buenos días."),
        ("root = Reply([])", "root = Reply([])", ""),
    ],
)
def test_the_answer_is_a_screen_and_a_line_for_the_notification(text, screen, line):
    assert split_answer(text, 140) == (screen, line)


def test_the_persons_choice_is_kept_checked_and_a_new_time_is_a_new_start(tmp_path):
    book = MorningBook(settings_with(tmp_path))
    assert book.choice() == {"on": True, "at": "07:30", "notify": True, "language": None}
    book.mark_made(date(2026, 10, 22))
    assert book.choose({"at": "08:15", "notify": False})["at"] == "08:15"
    assert book.made() is None and book.choice()["notify"] is False
    with pytest.raises(MorningError):
        book.choose({"at": "8:15"})
    with pytest.raises(MorningError):
        book.choose({"on": "yes"})
    book.heard("es-ES")
    assert book.choice()["language"] == "es"


SCREEN = "```openui-lang\nroot = Reply([t])\nt = Text(\"Lluvia por la tarde\")\n```\nLlueve a partir de las 17:00."


async def fake_forecast(place: str, units: str):
    return {
        "place": place,
        "country": "España",
        "current": {"temperature_2m": 14},
        "daily": {"time": [date.today().isoformat()], "temperature_2m_min": [11], "temperature_2m_max": [17], "precipitation_sum": [6], "precipitation_probability_max": [80], "weather_code": [61]},
        "hourly": {"time": [f"{date.today().isoformat()}T17:00", f"{date.today().isoformat()}T18:00"], "precipitation_probability": [70, 80], "temperature_2m": [15, 14]},
    }


def test_made_by_hand_it_is_todays_card_with_the_facts_and_one_notification(tmp_path):
    model = Model(SCREEN)
    settings = settings_with(tmp_path, debug_trigger=True, catch_up_hours=0).model_copy(update={"wake_quiet_hours": None})
    with TestClient(create_app(settings, provider_of=lambda s, name: model, forecast=fake_forecast)) as client:
        client.post("/apps", json={"template": "tracker", "params": {"what": "Agua", "goal": 2, "unit": "L"}, "language": "es"})
        client.post("/apps", json={"template": "weather", "params": {"place": "Vigo"}, "language": "es"})
        client.get("/morning", params={"lang": "es"})
        card = client.post("/debug/morning").json()
        assert card["kind"] == "morning" and card["screen"] == 'root = Reply([t])\nt = Text("Lluvia por la tarde")' and card["line"] == "Llueve a partir de las 17:00."
        # Today's day card is the summary now.
        assert client.get("/proactive/today").json()["created_at"] == card["created_at"]
        told = model.seen[0][-1]["content"]
        assert "Weather in Vigo today: 11 to 17 C" in told and "Rain likely around 17:00 to 18:00" in told
        assert "App Agua: today" in told and "of 2 L" in told
        assert "language with the code es" in told
        # No connector: the guidance says nothing about one.
        assert "You can read" not in told
        [notice] = client.get("/notifications").json()
        assert notice["outcome"] == "sent" and notice["title"] == "Tu mañana" and notice["line"] == card["line"]
        assert notice["opens"] == {"kind": "home", "id": None} and notice["source"] == "morning"
        [wake] = [w for w in client.get("/wakes").json() if w["routine"] == "morning"]
        assert wake["outcome"] == "done" and wake["name"] == "Resumen de la mañana" and wake["summary"] == card["line"]
        state = client.get("/morning").json()
        assert state["made_today"] is True and state["next"] is not None


def test_its_notification_is_held_like_any_agents(tmp_path):
    model = Model(SCREEN, SCREEN)
    settings = settings_with(tmp_path, debug_trigger=True, catch_up_hours=0).model_copy(update={"wake_quiet_hours": None})
    with TestClient(create_app(settings, provider_of=lambda s, name: model, forecast=fake_forecast)) as client:
        client.post("/agents/general/notifications", json={"muted": True})
        client.post("/debug/morning")
        assert [(n["outcome"], n["reason"]) for n in client.get("/notifications").json()] == [("held", "muted")]
        # Without a notification it still makes the card.
        client.post("/morning", json={"notify": False})
        assert client.post("/debug/morning").json()["kind"] == "morning"
        assert len(client.get("/notifications").json()) == 1


def test_the_debug_trigger_is_off_by_default(tmp_path):
    with TestClient(create_app(settings_with(tmp_path), provider_of=lambda s, name: Model(SCREEN))) as client:
        assert client.post("/debug/morning").status_code in (404, 405)


def test_before_its_time_there_is_no_card_for_today_and_turned_off_the_day_card_is_back(tmp_path):
    later = (datetime.now() + timedelta(hours=2)).strftime("%H:%M")
    if later < datetime.now().strftime("%H:%M"):
        pytest.skip("too close to midnight for a time later today")
    model = Model("```\nroot = Reply([])\n```")
    settings = settings_with(tmp_path, at=later).model_copy(update={"wake_quiet_hours": None})
    with TestClient(create_app(settings, provider_of=lambda s, name: model)) as client:
        assert client.get("/proactive/today").status_code == 404 and model.seen == []
        state = client.post("/morning", json={"on": False}).json()
        assert state["on"] is False and state["next"] is None
        card = client.get("/proactive/today").json()
        assert card["agent"] == "planner" and "kind" not in card
        assert client.post("/morning", json={"at": "25:00"}).status_code == 400


def test_the_connectors_given_to_its_agent_are_named_and_only_those_it_may_read_without_asking(tmp_path):
    async def events(args):
        return "09:00 Bases de datos"

    calendar = define("cal_events", "Reading the calendar", "Today's events.", {}, Effect.READ, events)
    calendar = replace(calendar, scope=lambda a: "mcp:cal", given_to=lambda agent: agent == "general", service="Calendario")

    async def write(args):
        return "ok"

    writer = define("cal_add", "Adding an event", "Add an event.", {}, Effect.WRITE, write)
    writer = replace(writer, scope=lambda a: "mcp:cal", given_to=lambda agent: agent == "general", service="Calendario")
    model = Model(SCREEN)
    settings = settings_with(tmp_path, debug_trigger=True, catch_up_hours=0).model_copy(update={"wake_quiet_hours": None})
    with TestClient(create_app(settings, provider_of=lambda s, name: model, tools={"cal_events": calendar, "cal_add": writer})) as client:
        client.post("/debug/morning")
        told = model.seen[0]
        assert "You can read Calendario with your tools" in told[-1]["content"]


def test_the_scheduler_makes_it_once_at_its_time(tmp_path):
    clock = {"now": at(22, 7, 0)}
    made: list[str] = []
    logged: list[dict] = []
    kept: dict = {}
    settings = settings_with(tmp_path).model_copy(update={"wake_quiet_hours": "23:00-07:45"})

    async def facts():
        return ["Weather in Vigo today: sun."], []

    async def turn(instruction):
        made.append(instruction)
        return SCREEN, ["weather_forecast"]

    summary = MorningSummary(
        settings,
        MorningBook(settings),
        lambda: clock["now"],
        facts,
        turn,
        lambda day, card: kept.__setitem__(day, card),
        lambda day: kept.get(day),
        lambda title, line: {"outcome": "sent", "reason": "sent"},
        logged.append,
    )
    assert summary.waiting_for_time() is True
    assert asyncio.run(summary.tick()) is None
    clock["now"] = at(22, 7, 40)  # its time (07:30) is in the quiet hours, until 07:45
    assert asyncio.run(summary.tick()) is None
    clock["now"] = at(22, 7, 46)
    card = asyncio.run(summary.tick())
    assert card["kind"] == "morning" and len(made) == 1 and "Thursday 2026-10-22" in made[0]
    assert asyncio.run(summary.tick()) is None and len(made) == 1
    assert [r.get("outcome") for r in logged] == ["running", "done"] and logged[0]["trigger"] == {"kind": "time", "slot": "2026-10-22T07:45+02:00"}
    clock["now"] = at(23, 7, 50)
    assert asyncio.run(summary.tick())["date"] == "2026-10-23" and len(made) == 2
