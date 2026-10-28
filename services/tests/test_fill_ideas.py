"""Ideas for apps a routine fills (services/routines: day_morning, day_evening, before_training, week): each makes a routine
and fills the home's Tu día or a new app, through the one place a routine's app is resolved (RoutineBook.resolve_fills,
apps/home.py `fills_for`); and the morning offer makes Tu día's routine instead of turning the summary on."""

import pytest
from fastapi.testclient import TestClient

from medra.apps.book import AppBook
from medra.apps.home import HomeDefaults
from medra.server import create_app
from medra.settings import Settings
from medra.wake.routines import RoutineBook, RoutineChange, Schedule
from medra.wake.templates import Templates, check_value, SLOT_TYPES

from tests.test_wake import server_settings

IDEAS = {"day_morning": {}, "day_evening": {}, "week": {}, "before_training": {"calendar": "Personal"}}


@pytest.mark.parametrize(
    ("value", "known", "ok"),
    [("home:day", None, True), ("new:Tu semana", None, True), ("new:", None, False), ("tu-dia", ["tu-dia"], True), ("otra", ["tu-dia"], False), ("otra", None, True), (3, None, False)],
)
def test_an_app_to_fill_is_one_of_the_person_s_the_home_s_day_or_a_new_one(value, known, ok):
    spec = Templates(Settings()).get("week").slots["app"]
    if ok:
        assert check_value(spec, value, {"filled_app": known} if known is not None else None) == value
    else:
        with pytest.raises(ValueError):
            check_value(spec, value, {"filled_app": known} if known is not None else None)
    assert SLOT_TYPES["filled_app"].picker == "filled_apps"


def test_every_idea_makes_a_routine_that_fills_tu_dia_or_a_new_app(tmp_path):
    with TestClient(create_app(server_settings(tmp_path, language="es"))) as client:
        ideas = {i["id"]: i for i in client.get("/routines/ideas", params={"lang": "es"}).json()["ideas"]}
        assert {"day_morning", "day_evening", "before_training", "week"} <= set(ideas)
        assert ideas["day_evening"]["name"] == "Tu día por la noche"
        made = {}
        for idea, values in IDEAS.items():
            answer = client.post("/routines/from-template", json={"template": idea, "values": values}, params={"lang": "es"})
            assert answer.status_code == 200, answer.text
            made[idea] = answer.json()
        apps = {a["id"]: a["name"] for a in client.get("/apps").json()}
    # Morning and evening fill the same Tu día; the week and training get their own app.
    assert made["day_morning"]["fills"] == made["day_evening"]["fills"] and apps[made["day_morning"]["fills"]] == "Tu día"
    assert apps[made["week"]["fills"]] == "Tu semana" and apps[made["before_training"]["fills"]] == "Antes de entrenar"
    assert made["day_morning"]["fill"]["until"] == "14:00" and made["before_training"]["when"][0]["offset_min"] == -60
    assert all(r["paused"] for r in made.values())  # drafts until the person turns them on


def test_new_with_the_name_of_a_filled_app_takes_that_app(tmp_path):
    s = Settings(apps_dir=tmp_path / "apps", agents_dir=tmp_path / "agents", wake_dir=tmp_path / "wakes")
    apps, routines = AppBook(s), RoutineBook(s)
    home = HomeDefaults(s, apps, routines)
    routines.resolve_fills = lambda said: home.fills_for(said, "es")
    first = routines.create("general", RoutineChange(name="Semana", prompt="p", schedule=Schedule(kind="day", at="20:00"), fills="new:Tu semana"))
    second = routines.create("general", RoutineChange(name="Semana 2", prompt="p", schedule=Schedule(kind="day", at="21:00"), fills="new:Tu semana"))
    assert first.fills == second.fills and len(apps.filled_apps()) == 1


def test_the_morning_offer_makes_tu_dia_s_routine(tmp_path):
    with TestClient(create_app(server_settings(tmp_path, language="es"))) as client:
        assert "morning" in [o["id"] for o in client.get("/offers").json()["offers"]]
        taken = client.post("/offers/morning/accept")
        assert taken.status_code == 200, taken.text
        assert "morning" not in [o["id"] for o in taken.json()["offers"]]
        filled = [a for a in client.get("/apps").json() if a["template"] == "filled"]
        assert [a["name"] for a in filled] == ["Tu día"]
        [routine] = [r for r in client.get("/agents/general/routines").json() if r["fills"] == filled[0]["id"]]
        assert routine["schedule"]["at"] == "07:30" and not routine["paused"]
