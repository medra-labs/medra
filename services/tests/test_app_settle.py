"""How a change to an app is made (apps/settle.py): a setting is applied at once and read back, anything else is built.

The table runs every kind of change through the one route, on an app as it is made, and checks both the way it takes
and that the app shows the result."""

import asyncio

import pytest

from medra.apps.book import AppBook
from medra.apps.reach import AppAction, app_permission
from medra.apps.settle import WAYS, Kind, NeedsBuild, Way, kind_of, route, settle
from medra.apps.template import AppError
from medra.harness.cards import card_of
from medra.harness.manifest import AppAccess, AppLevel, Permission
from medra.settings import AppColor, Settings
from medra.tools.app_data import app_data_tools
from tests.test_app_reach import agent, settings


def water(tmp_path) -> tuple[AppBook, str]:
    book = AppBook(settings(tmp_path))
    made = book.create("hydration", {"what": "Agua", "goal": 2000}, lang="es")
    book.append(made["id"], {"value": 250})
    return book, made["id"]


# Every kind of change: an example, the way it must take, and what the app must show after it.
TABLE = [
    (Kind.PARAM, {"goal": 2500}, Way.SET, lambda a: a["params"]["goal"] == 2500),
    (Kind.PARAM, {"remind": "off"}, Way.SET, lambda a: a["reminder"]["on"] is False),
    (Kind.NAME, {"name": "Hidratación"}, Way.SET, lambda a: a["name"] == "Hidratación"),
    (Kind.ICON, {"icon": "droplet"}, Way.SET, lambda a: a["icon"] == "droplet"),
    (Kind.WIDGET, {"widget": True}, Way.SET, lambda a: a["widget"] and a["widget_program"]),
    (Kind.COLOR, {"color": "verde"}, Way.SET, lambda a: a["color"]["name"] == "green" and a["color"]["light"] == "#5a9f6e"),
    (Kind.OTHER, {"weekly_chart": "8 weeks"}, Way.BUILD, None),
    (Kind.OTHER, {"screen": "root = Reply([])"}, Way.BUILD, None),
]


def test_the_table_covers_every_kind():
    assert {kind for kind, *_ in TABLE} == set(Kind) == set(WAYS)


@pytest.mark.parametrize(("kind", "change", "way", "shows"), TABLE, ids=[f"{k}-{next(iter(c))}" for k, c, *_ in TABLE])
def test_every_kind_of_change_takes_its_way_and_shows(tmp_path, kind, change, way, shows):
    book, app = water(tmp_path)
    key = next(iter(change))
    assert kind_of(book, app, key) is kind
    assert route(book, app, change).way is way
    before, records = book.get(app), book.records(app)
    if way is Way.BUILD:
        with pytest.raises(NeedsBuild):
            settle(book, app, change)
        assert book.get(app) == before  # nothing was changed
        return
    now = settle(book, app, change)
    assert shows(now) and shows(book.get(app))
    assert len(records) == 1 and book.records(app) == records  # its data stays


def test_a_colour_is_built_into_an_app_that_draws_nothing_in_it(tmp_path):
    book = AppBook(settings(tmp_path))
    app = book.create("counter", {"what": "Correr"}, lang="es")["id"]
    found = route(book, app, {"color": "green"})
    assert found.way is Way.BUILD and "colour" in found.why
    with pytest.raises(NeedsBuild):
        settle(book, app, {"color": "green"})
    assert book.get(app)["color"]["name"] == "blue"


@pytest.mark.parametrize("change", [{"icon": "not-an-icon"}, {"color": "violeta"}, {"goal": -5}, {"unit": "litres"}, {"goal": 3000, "color": "nope"}])
def test_a_value_the_app_cannot_take_changes_nothing(tmp_path, change):
    book, app = water(tmp_path)
    file = book.settings.apps_dir / f"{app}.json"
    kept = file.read_text()
    with pytest.raises(AppError):
        settle(book, app, change)
    assert file.read_text() == kept


def test_a_change_the_app_would_not_show_is_undone(tmp_path):
    # A weather app's icon follows the forecast, so an icon set by hand would not be seen: it is refused and undone.
    book = AppBook(settings(tmp_path))
    app = book.create("weather", {"place": "Vigo"}, lang="es")["id"]
    book.save_snapshot(app, {"made_at": "2026-10-21T08:00:00+00:00", "forecast": {}})
    file = book.settings.apps_dir / f"{app}.json"
    kept = file.read_text()
    with pytest.raises(AppError, match="does not show it"):
        book.change(app, icon="droplet")
    assert file.read_text() == kept


def test_a_name_the_person_gave_survives_a_param_change(tmp_path):
    book, app = water(tmp_path)
    settle(book, app, {"name": "Beber"})
    assert settle(book, app, {"goal": 2200})["name"] == "Beber"
    assert settle(book, app, {"name": ""})["name"] == "Agua"  # an empty name gives the template's back


def test_a_violet_cannot_be_an_app_colour():
    with pytest.raises(ValueError, match="violet"):
        AppColor(light="#7c5cf0", dark="#9d86f5")
    with pytest.raises(ValueError):
        Settings(app_color_default="purple")


def test_the_tool_sets_at_once_reads_back_and_shows_the_card(tmp_path):
    book, app = water(tmp_path)
    entry = app_data_tools(book)[0]
    told = asyncio.run(entry.run({"app": "Agua", "action": "set", "set": {"goal": 2500, "color": "green", "widget": True}}))
    assert "goal is 2500" in str(told) and "colour is green" in str(told) and "widget is on" in str(told)
    card = card_of("app_data", {"action": "set"}, told)
    assert card["type"] == "app" and card["action"] == "changed" and card["color"]["name"] == "green"
    said = entry.describe({"app": "Agua", "action": "set", "set": {"goal": 2500, "color": "green", "widget": True}}, "es")
    assert "Color: verde" in said.detail and "Widget: sí" in said.detail


def test_the_tool_sends_what_must_be_built_to_change_app(tmp_path):
    book, app = water(tmp_path)
    entry = app_data_tools(book)[0]
    told = asyncio.run(entry.run({"app": "Agua", "action": "set", "set": {"chart": "weekly"}}))
    assert "change_app" in str(told) and "Nothing was changed" in str(told)


def test_the_maker_renders_a_part_in_the_apps_colour_as_the_phone_does():
    from medra.maker.render import hue_css

    green = {"name": "green", "light": "#5a9f6e", "dark": "#7dbf90"}
    assert "--data: #5a9f6e;" in hue_css(green, "light") and "--data: #7dbf90;" in hue_css(green, "dark")
    assert hue_css({"light": "red; } body { display: none"}, "light") == "" and hue_css(None, "light") == ""


@pytest.mark.parametrize(("level", "permission"), [(AppLevel.NONE, Permission.ASK), (AppLevel.READ, Permission.ASK), (AppLevel.CHANGE, Permission.ALLOW)])
def test_a_setting_goes_through_the_one_rule_for_apps(tmp_path, level, permission):
    book, app = water(tmp_path)
    entry = app_data_tools(book)[0]
    caller = agent(AppAccess(levels={app: level}))
    assert entry.owner(caller, {"app": app, "action": "set", "set": {"goal": 1}}) is permission is app_permission(caller, app, AppAction.CHANGE)
