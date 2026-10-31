"""Icons by meaning (medra/icons.py): one map says which icon says what, the builder's `icon_meaning` check points out
an icon that clearly contradicts its words, and the weather app picks its sky through the same map."""

import pytest

from medra.apps.template import load_templates
from medra.apps.weather import weather_summary
from medra.check import faults_in, library_reader
from medra.icons import drawable, icon_faults, icon_for, icon_lines, meanings_in
from medra.maker.checks import CHECKS, rules_of, split
from medra.settings import IconMeanings, Settings

from tests.test_live_apps import NOW, context, forecast

MEANINGS = IconMeanings()


def row(icon: str, title: str, text: str | None = None, meta: str | None = None) -> dict:
    return {"type": "element", "typeName": "Row", "props": {"title": title, "text": text, "meta": meta, "icon": icon}}


def hero(icon: str, title: str, text: str | None = None) -> dict:
    return {"type": "element", "typeName": "Hero", "props": {"icon": icon, "title": title, "text": text}}


def carousel(icon: str, title: str) -> dict:
    return {"type": "element", "typeName": "Carousel", "props": {"items": [{"title": title, "icon": icon}]}}


CASES = [
    # Tiempo en Vigo, as it shipped.
    ("an eye beside tomorrow", row("eye", "Mañana", "11 °C – 17 °C", "lluvia 10 %"), True),
    ("a sun beside partly cloudy", hero("sun", "Algo nuboso", "Vigo · 15 °C"), True),
    ("an umbrella beside a 0 % chance", row("umbrella", "Mañana", "11 °C – 17 °C", "lluvia 0 %"), True),
    # More that clearly contradict.
    ("a sun beside cloudy", hero("sun", "Nublado"), True),
    ("rain beside a clear sky", hero("cloud-rain", "Despejado"), True),
    ("lightning beside a clear sky", row("zap", "Hoy", "Despejado"), True),
    ("a moon beside cloudy", hero("moon", "Muy nuboso"), True),
    ("rain beside 0 % written first", row("cloud-rain", "Hoy", "0 % de lluvia"), True),
    ("an eye on a day in a carousel", carousel("eye", "Hoy"), True),
    ("a sun beside cloudy, in English", row("sun", "Tomorrow", "Cloudy"), True),
    ("an umbrella beside no rain, in English", row("umbrella", "Tomorrow", meta="rain 0%"), True),
    ("a bin on add", row("trash-2", "Añadir un vaso"), True),
    ("a plus on delete", row("plus", "Borrar entrada"), True),
    # Right, or not clearly wrong: never pointed out.
    ("a sun beside a clear sky", hero("sun", "Despejado", "Vigo · 21 °C"), False),
    ("rain beside a likely chance", row("cloud-rain", "Mañana", "10 °C – 15 °C", "lluvia 80 % · 4,2 mm"), False),
    ("an umbrella beside a likely chance", row("umbrella", "Hoy", meta="lluvia 70 %"), False),
    ("a sun beside a low chance: the chance is not the sky", row("sun", "Hoy", "12 °C – 20 °C", "lluvia 10 %"), False),
    ("rain beside a small chance that is not 0", row("cloud-rain", "Hoy", meta="lluvia 0,5 %"), False),
    ("an umbrella for showers with 0 % now", row("umbrella", "Chubascos", meta="lluvia 0 %"), False),
    ("a sun beside sunny and windy", hero("sun", "Soleado y ventoso"), False),
    ("a moon beside sleep", row("moon", "Sueño", "7 h 40 min"), False),
    ("a glass beside water", row("glass-water", "Agua", "1,5 l de 2 l"), False),
    ("an eye beside visibility", row("eye", "Visibilidad", "10 km"), False),
    ("a clock beside history", row("clock", "Historial"), False),
    ("an icon beside words the map does not know", row("sparkles", "Kakashi Hatake", "Ninja copia"), False),
    ("undo on undo", row("undo", "Deshacer"), False),
    ("a calendar beside tomorrow", row("calendar-clock", "Mañana", "Dentista a las 10")  , False),
]


@pytest.mark.parametrize("name, piece, flagged", CASES, ids=[c[0] for c in CASES])
def test_an_icon_that_clearly_contradicts_its_words_is_pointed_out_and_no_other(name, piece, flagged):
    found = icon_faults({"type": "element", "typeName": "Reply", "props": {"children": [piece]}}, MEANINGS, allowed=drawable())
    assert bool(found) is flagged, found


def test_the_fault_names_the_piece_its_words_and_the_icon_to_use_or_to_leave_out():
    [fault] = icon_faults(hero("sun", "Noche despejada"), MEANINGS, allowed=drawable())
    assert "Hero" in fault and "sun" in fault and "clear_night" in fault and "use moon" in fault
    [cloudy] = icon_faults(hero("sun", "Nublado"), MEANINGS, allowed=drawable())
    assert "use cloud" in cloudy  # the pieces draw every Lucide icon, the cloud among them


def test_a_chance_of_rain_is_a_chance_not_the_sky():
    assert meanings_in("Lluvia", MEANINGS) == {"rain"}
    assert meanings_in("lluvia 10 %", MEANINGS) == set()
    assert meanings_in("Probabilidad de lluvia: 0 %", MEANINGS) == {"no_rain"}
    assert meanings_in("Algo nuboso", MEANINGS) == {"partly_cloudy"}  # the longest words win, not "nuboso"


def test_an_icon_is_the_first_of_its_meaning_that_a_piece_can_draw():
    assert icon_for(MEANINGS, "partly_cloudy") == "cloud-sun"
    assert icon_for(MEANINGS, "storm", {"zap", "sun"}) == "zap"
    assert icon_for(MEANINGS, "cloudy", {"zap", "sun"}) is None
    assert icon_for(MEANINGS, "nothing") is None


def test_the_maker_is_told_the_icon_of_each_meaning_it_can_draw():
    lines = icon_lines(MEANINGS, drawable())
    assert "clear sun" in lines and "water glass-water" in lines and "undo undo" in lines
    assert "cloudy cloud" in lines and "snow snowflake" in lines  # the weather skies the old list lacked
    assert icon_lines(MEANINGS, {"sun"}) == "clear sun"  # a meaning with no icon the pieces draw is not offered


def test_the_check_goes_through_split_with_its_own_setting_at_warn():
    assert CHECKS["icon_meaning"] == "app_icon_meaning_check"
    assert Settings().app_icon_meaning_check == "warn"
    assert split(rules_of(Settings()), [("icon_meaning", "found")]) == ([], ["found"])
    assert split(rules_of(Settings(app_icon_meaning_check="block")), [("icon_meaning", "found")]) == (["found"], [])


# --- the weather app picks its sky through the same map -----------------------------------------------------


TEMPLATE = load_templates()["weather"]


@pytest.mark.parametrize("condition", TEMPLATE.conditions, ids=[c.key for c in TEMPLATE.conditions])
@pytest.mark.parametrize("is_day", [1, 0])
def test_every_sky_has_the_icon_of_its_meaning_or_the_fallback(condition, is_day):
    data = weather_summary(forecast(code=condition.codes[0], is_day=is_day, rain_tomorrow=80), TEMPLATE, context("es"), NOW, 50, 3)
    meaning = condition.night_meaning if not is_day and condition.night_meaning else condition.meaning
    assert data["icon"] in MEANINGS.icons[meaning] + MEANINGS.icons["place"]
    assert data["icon"] in drawable()
    assert data["app_icon"] == MEANINGS.icons[meaning][0]
    assert data["today_icon"] is None or data["today_icon"] in drawable()


def test_tiempo_en_vigo_no_longer_shows_an_eye_a_sun_on_clouds_or_an_umbrella_on_no_rain():
    # Partly cloudy now, cloudy tomorrow, showers today with no chance left.
    data = forecast(code=2, rain_today=(0, 0), rain_tomorrow=10)
    data["daily"]["weather_code"] = [80, 3]
    shown = weather_summary(data, TEMPLATE, context("es"), NOW, 50, 3)
    assert shown["icon"] != "sun" and shown["app_icon"] == "cloud-sun"
    assert shown["tomorrow_icon"] != "eye"
    assert shown["today_icon"] not in ("umbrella", "cloud-rain")
    for icon, title, meta in ((shown["today_icon"], "Hoy", shown["today_meta"]), (shown["tomorrow_icon"], "Mañana", shown["tomorrow_meta"])):
        if icon:
            assert icon_faults(row(icon, title, meta=meta), MEANINGS, allowed=drawable()) == []
    assert icon_faults(hero(shown["icon"], shown["condition_text"], shown["hero_text"]), MEANINGS, allowed=drawable()) == []


def test_a_rainy_day_with_rain_likely_keeps_its_rain():
    shown = weather_summary(forecast(code=61, rain_today=(10, 70), rain_tomorrow=80), TEMPLATE, context("es"), NOW, 50, 3)
    assert shown["today_icon"] == "cloud-rain"


def test_the_map_is_a_setting_and_a_changed_map_changes_the_sky():
    mine = IconMeanings(icons={**MEANINGS.icons, "clear": ["sparkles"]})
    assert weather_summary(forecast(code=0), TEMPLATE, context("es"), NOW, 50, 3, mine)["icon"] == "sparkles"


READER = library_reader(Settings())


@pytest.mark.skipif(READER is None, reason="needs Node and the bundled reader")
@pytest.mark.parametrize("lang", ["es", "en"])
def test_the_filled_weather_screen_has_no_icon_fault_for_any_sky(lang):
    from medra.apps.template import fill

    for condition in TEMPLATE.conditions:
        for is_day in (1, 0):
            for chance in (0, 80):
                data = weather_summary(forecast(code=condition.codes[0], is_day=is_day, rain_today=(chance, chance), rain_tomorrow=chance), TEMPLATE, context(lang), NOW, 50, 3)
                for program in (TEMPLATE.screen, TEMPLATE.widget):
                    filled = fill(program, params={"place": "Vigo"}, data=data, words=context(lang).words, app={"id": "a", "name": "Tiempo"}, parts=TEMPLATE.part_html)
                    verdict = READER(filled)
                    assert verdict and faults_in(verdict) == [], (condition.key, filled)
                    assert icon_faults(verdict["tree"], MEANINGS, allowed=drawable()) == [], (condition.key, is_day, chance)


@pytest.mark.skipif(READER is None, reason="needs Node and the bundled reader")
@pytest.mark.parametrize("rule, blocks", [("warn", False), ("block", True), ("off", False)])
def test_the_builder_s_check_points_out_the_sun_on_clouds_by_its_rule(tmp_path, rule, blocks):
    from datetime import date

    from medra.apps.book import AppBook
    from medra.maker.workspace import Workspace

    from tests.test_maker import settings

    cfg = settings(tmp_path).model_copy(update={"app_icon_meaning_check": rule})
    book = AppBook(cfg, today=date(2026, 10, 19))
    app = book.create("counter", {"what": "Correr"}, False, "es")["id"]
    (tmp_path / "job").mkdir()
    ws = Workspace(cfg, book, tmp_path / "job", library_reader(cfg), set(), app)
    ws.write("screen", 'root = Reply([sky])\nsky = Hero("sun", "Algo nuboso", "Vigo · 15 °C")')
    faults = ws.check()
    assert any("icons:" in f for f in faults) is blocks
    assert any("icons:" in n for n in ws.notes) is (rule == "warn")
