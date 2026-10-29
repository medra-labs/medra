"""Tu día with the weather first (apps/day_weather.py, docs/DECISIONS.md "Tu día puts the weather first, with no
background"): the forecast it keeps and how its widget reads it, the line under it, a forecast that fails, the one-time
look a home made before takes, and the routine's prompt that stops greeting."""

import json
from datetime import timedelta

import pytest

from medra.apps.book import AppBook
from medra.apps.home import FORMER_DAY_PROMPTS, HomeDefaults, moved_prompt
from medra.apps.live import LiveApps
from medra.settings import Settings
from medra.wake.routines import RoutineBook, RoutineChange

from tests.test_home_widget_looks import LINE, NIGHT, vigo
from tests.test_live_apps import FakeWeather


class Clock:
    def __init__(self, now=NIGHT):
        self.now = now

    def __call__(self):
        return self.now


def home(tmp_path, clock=None) -> HomeDefaults:
    s = Settings(apps_dir=tmp_path / "apps", agents_dir=tmp_path / "agents", wake_dir=tmp_path / "wakes")
    return HomeDefaults(s, AppBook(s, clock=clock or Clock()), RoutineBook(s))


def live_for(h: HomeDefaults, weather: FakeWeather, place: str | None = "Vigo") -> LiveApps:
    live = LiveApps(h.settings, h.apps, weather, lambda: None, lambda agent: None, {}, None)
    live.place = lambda: place
    return live


def test_a_new_tu_dia_puts_the_weather_first_with_no_background(tmp_path):
    h = home(tmp_path)
    day = h.ensure("es")["day"]
    app = h.apps.instance(day)
    assert app.params["weather"] == "on" and app.look.background is False
    shown = h.apps.get(day)
    assert "filled-weather" in shown["widgets"][0]["program"] or "weather" in shown["data"]["summary"]["variant"]
    # Another filled app keeps the old face: the weather is Tu día's choice, not every filled app's.
    other = h.apps.create("filled", {"what": "Tu semana"}, widget=True, lang="es")["id"]
    assert h.apps.get(other)["data"]["summary"]["variant"] is None


def test_the_widget_reads_the_forecast_and_the_line(tmp_path):
    h = home(tmp_path)
    day = h.ensure("es")["day"]
    h.apps.save_snapshot(day, {"made_at": NIGHT.replace(minute=25).isoformat(), "asked": "Vigo", "forecast": vigo()})
    wx = h.apps.get(day)["data"]["summary"]["weather"]
    assert wx["place"] == "Vigo" and wx["updated_text"] == "Actualizado 23:25"
    assert wx["now_text"] == "12°" and wx["condition_text"] == "Despejado" and (wx["high"], wx["low"]) == ("16°", "9°")
    # The sky at night is the moon, drawn with Lucide's own paths.
    assert wx["icon"]["name"] == "moon" and wx["icon"]["paths"]
    # Five hours, three apart, from the one after now; each says its chance of rain only from fill.weather_rain_percent on.
    assert [x["label"] for x in wx["hours"]] == ["00", "03", "06", "09", "12"]
    assert [x["rain"] for x in wx["hours"]] == ["70 %", "70 %", "70 %", "60 %", ""] and all(x["icon"]["paths"] for x in wx["hours"])
    assert wx["tomorrow"]["label"] == "Mañana" and wx["tomorrow"]["rain"] == "70 %"
    hours = h.apps.settings.model_copy(update={"fill": Settings().fill.model_copy(update={"weather_rain_percent": 90})})
    h.apps.settings = hours
    assert all(x["rain"] == "" for x in h.apps.get(day)["data"]["summary"]["weather"]["hours"])


def test_with_no_forecast_and_no_line_the_widget_has_its_face_and_when_it_is_written(tmp_path):
    h = home(tmp_path)
    day = h.ensure("es")["day"]
    summary = h.apps.get(day)["data"]["summary"]
    assert summary["weather"] is None and summary["line"] == "" and summary["status_text"]
    assert summary["app_icon"]["paths"]


def test_the_line_comes_from_the_routines_fill(tmp_path):
    h = home(tmp_path)
    day = h.ensure("es")["day"]
    [routine] = h.routines.filling(day)
    h.apps.add_fill(day, {"sections": [{"key": "next", "title": "", "kind": "line", "text": LINE}], "line": LINE}, routine.id, routine.agent, "2026-10-29 evening", NIGHT + timedelta(hours=8))
    assert h.apps.get(day)["data"]["summary"]["line"] == LINE


@pytest.mark.anyio
async def test_the_forecast_is_read_on_its_interval_and_a_failure_keeps_the_last_one(tmp_path):
    clock = Clock()
    h = home(tmp_path, clock)
    day = h.ensure("es")["day"]
    weather = FakeWeather(vigo(), RuntimeError("busy"), vigo())
    live = live_for(h, weather)
    await live.refresh_due()
    assert weather.calls == [("Vigo", "celsius")]
    first = h.apps.get(day)["data"]["summary"]["weather"]
    assert first["updated_text"] == "Actualizado 23:30"
    # Not due again before fill.weather_minutes.
    clock.now = NIGHT + timedelta(minutes=10)
    await live.refresh_due()
    assert len(weather.calls) == 1
    # Due, and the read fails: the last forecast stays, with when it was read.
    clock.now = NIGHT + timedelta(minutes=h.settings.fill.weather_minutes + 1)
    await live.refresh_due()
    assert len(weather.calls) == 2
    kept = h.apps.get(day)["data"]["summary"]["weather"]
    assert kept["updated_text"] == "Actualizado 29 oct 23:30" and kept["failed"] is True and kept["now_text"] == "12°"
    # Right after a failure it waits app_live_retry_seconds, then reads again.
    await live.refresh_due()
    assert len(weather.calls) == 2
    clock.now += timedelta(seconds=h.settings.app_live_retry_seconds + 1)
    await live.refresh_due()
    assert len(weather.calls) == 3 and h.apps.get(day)["data"]["summary"]["weather"]["failed"] is False


@pytest.mark.anyio
async def test_no_place_reads_nothing_and_a_new_place_reads_again(tmp_path):
    clock = Clock()
    h = home(tmp_path, clock)
    day = h.ensure("es")["day"]
    weather = FakeWeather(vigo(), {**vigo(), "place": "Lugo"})
    nowhere = live_for(h, weather, None)
    await nowhere.refresh_due()
    assert weather.calls == []
    live = live_for(h, weather, "Vigo")
    await live.get(day)
    assert weather.calls == [("Vigo", "celsius")]
    live.place = lambda: "Lugo"
    await live.refresh_due()
    assert weather.calls[-1] == ("Lugo", "celsius") and h.apps.get(day)["data"]["summary"]["weather"]["place"] == "Lugo"


def test_a_tu_dia_made_before_takes_the_weather_look_once(tmp_path):
    h = home(tmp_path)
    made = h.ensure("es")
    day = made["day"]
    # Jose's home: Tu día made on 2026-10-28 on a surface, with no weather, and every look of then settled.
    h.apps.change_widget(day, "main", {"background": True})
    h.apps.change(day, {"weather": "off"})
    h.file.write_text(json.dumps({"made": made, "looks_settled": True}))
    assert h.settle_looks() == ["day"]
    app = h.apps.instance(day)
    assert app.look.background is False and app.params["weather"] == "on"
    # Only Tu día's look is newer: the others were settled already and are not touched.
    assert json.loads(h.file.read_text())["looks"] == {"greeting": 1, "ask": 1, "day": 2, "agents": 1, "recent": 1}
    # Once: what the person changes afterwards stays.
    h.apps.change(day, {"weather": "off"})
    h.apps.change_widget(day, "main", {"background": True})
    assert h.ensure("es") == made and h.settle_looks() == []
    app = h.apps.instance(day)
    assert app.params["weather"] == "off" and app.look.background is True


def test_a_param_the_person_chose_is_not_overwritten_by_the_new_look(tmp_path):
    h = home(tmp_path)
    made = h.ensure("es")
    h.file.write_text(json.dumps({"made": made, "looks": {"day": 1}}))
    # A value that is not the template's default is the person's: the new look leaves it.
    found = h.settings.home.model_copy(update={"widgets": [w.model_copy(update={"params": {"what": "Mi día"}}) if w.key == "day" else w for w in h.settings.home.widgets]})
    h.settings = h.settings.model_copy(update={"home": found})
    h.apps.change(made["day"], {"what": "Hoy"})
    h.settle_looks()
    assert h.apps.instance(made["day"]).params["what"] == "Hoy"


def test_the_day_prompt_no_longer_greets():
    prompt = Settings().home.day_prompt
    assert "Never greet" in prompt and "what comes next" in prompt and "Write the person's morning" not in prompt


@pytest.mark.parametrize(
    ("before", "after"),
    [
        (FORMER_DAY_PROMPTS[0], "NEW"),
        # The morning summary's move kept the person's own words after the default: they stay.
        (FORMER_DAY_PROMPTS[0] + "\n\nWhat the person asked of their morning summary before, in their words:\nSé breve.", "NEW\n\nWhat the person asked of their morning summary before, in their words:\nSé breve."),
        # A prompt the person wrote, or changed, is theirs.
        ("Dime solo qué toca entrenar.", None),
        (FORMER_DAY_PROMPTS[0].replace("A quiet day", "Un día tranquilo"), None),
    ],
)
def test_which_prompts_move_to_the_new_default(before, after):
    assert moved_prompt(before, "NEW") == after


def test_a_migrated_routine_with_the_old_default_asks_the_new_one_once(tmp_path):
    h = home(tmp_path)
    day = h.ensure("es")["day"]
    [routine] = h.routines.filling(day)
    # Jose's routine, moved from the morning summary on 2026-10-28 with the default of then.
    h.routines.update(routine.agent, routine.id, RoutineChange(prompt=FORMER_DAY_PROMPTS[0]))
    kept = json.loads(h.file.read_text())
    h.file.write_text(json.dumps({k: v for k, v in kept.items() if k != "day_prompt"}))
    assert h.settle_day_prompt() == [routine.id]
    assert h.routines.get(routine.agent, routine.id).prompt == h.settings.home.day_prompt
    # Once: the person's own words afterwards are never replaced.
    h.routines.update(routine.agent, routine.id, RoutineChange(prompt=FORMER_DAY_PROMPTS[0]))
    assert h.settle_day_prompt() == [] and h.ensure("es")["day"] == day
    assert h.routines.get(routine.agent, routine.id).prompt == FORMER_DAY_PROMPTS[0]


def test_a_routine_the_person_changed_keeps_its_prompt(tmp_path):
    h = home(tmp_path)
    day = h.ensure("es")["day"]
    [routine] = h.routines.filling(day)
    h.routines.update(routine.agent, routine.id, RoutineChange(prompt="Solo lo que toca entrenar."))
    h.file.write_text(json.dumps({k: v for k, v in json.loads(h.file.read_text()).items() if k != "day_prompt"}))
    assert h.settle_day_prompt() == []
    assert h.routines.get(routine.agent, routine.id).prompt == "Solo lo que toca entrenar."
