"""Widgets as pieces of their own (apps/widgets.py, apps/pieces.py, apps/home.py; docs/DECISIONS.md "Nothing on the home is
fixed" and "A widget does not need an app"): what a tap does for every kind, every source a widget reads, a widget with
no app left out of the list, an app with several widgets, and the home's default widgets made once."""

import json

import pytest
from fastapi.testclient import TestClient

from medra.apps.book import AppBook
from medra.apps.home import HomeDefaults
from medra.apps.pieces import PIECES, piece_summary
from medra.apps.template import AppError
from medra.apps.widgets import TAPS, WidgetLook, tap_of
from medra.server import create_app
from medra.settings import Settings
from medra.wake.routines import RoutineBook

from tests.test_wake import server_settings


def book(tmp_path, **kw) -> AppBook:
    return AppBook(Settings(apps_dir=tmp_path / "apps", agents_dir=tmp_path / "agents", **kw))


# --- what a tap does, for every kind of widget ---------------------------------------------------------------------

TAP_TABLE = [(standalone, tap, said) for standalone in (False, True) for tap in (None, *TAPS) for said in ("", "Abre el gimnasio")]


@pytest.mark.parametrize(("standalone", "tap", "said"), TAP_TABLE)
def test_one_rule_says_what_a_tap_does_for_every_kind_of_widget(standalone, tap, said):
    got = tap_of(standalone, WidgetLook(tap=tap, said=said))
    wanted = tap or ("nothing" if standalone else "app")
    if wanted == "app" and standalone:
        wanted = "nothing"  # a widget with no app has no screen to open
    if wanted == "said" and not said:
        wanted = "chat"  # nothing said: the chat, to say it
    assert got["kind"] == wanted
    assert ("said" in got) is (wanted == "said") and (got.get("said") in (None, said))


# --- where a widget with no app gets its data ----------------------------------------------------------------------

@pytest.mark.parametrize("source", list(PIECES))
def test_every_source_is_drawn_by_a_program_of_the_widget_template(tmp_path, source):
    b = book(tmp_path)
    b.sources = {"agents": lambda: [{"id": "general", "name": "Medra", "icon": "sparkles", "state": "active", "state_text": "Agente general"}], "recent": lambda: [{"id": f"c{i}", "title": f"Charla {i}"} for i in range(9)]}
    template = b.templates["widget"]
    words = template.words("es")
    summary = piece_summary(source, words, b.sources, b.settings, {"what": "Hola"})
    assert summary["variant"] == (None if source == "none" else source)
    program = template.program(summary["variant"]).widget
    part = {"none": "text"}.get(source, source)
    assert f"{{{{part.{part}}}}}" in program
    made = b.make_widget(source, "Pieza", "es")
    assert made["standalone"] and made["widgets"][0]["written"] and "{{" not in made["widgets"][0]["program"]
    if source == "greeting":
        assert [g["text"] for g in summary["greetings"]] == ["Buenas noches", "Buenos días", "Buenas tardes", "Buenas noches"]
    if source == "recent":
        assert len(summary["conversations"]) == b.settings.home.recent_max
        assert summary["see_all"] == "Ver todo"
    if source == "agents":
        assert summary["agents"][0]["name"] == "Medra"
        assert summary["see_all"] == "Ver todo"


def test_a_source_the_server_does_not_give_is_an_empty_list(tmp_path):
    b = book(tmp_path)
    assert piece_summary("agents", {}, {}, b.settings, {})["agents"] == []
    assert piece_summary("recent", {}, {"recent": lambda: 1 / 0}, b.settings, {})["conversations"] == []


# --- a widget with no app, and an app with several -----------------------------------------------------------------

def test_a_widget_with_no_app_is_left_out_of_the_list_of_apps_and_found_by_name(tmp_path):
    b = book(tmp_path)
    made = b.make_widget("greeting", "Saludo", "es", {"columns": 4, "rows": 1, "background": False, "tap": "chat"})
    assert [r["id"] for r in b.listing()] == [] and [r["id"] for r in b.listing(standalone=True)] == [made["id"]]
    assert b.match("Saludo").id == made["id"]
    [widget] = b.every_widget()
    assert widget["key"] == f"{made['id']}/main" and widget["background"] is False and widget["tap"] == {"kind": "chat"} and (widget["columns"], widget["rows"]) == (4, 1)


def test_an_app_has_several_widgets_each_added_changed_and_taken_away(tmp_path):
    b = book(tmp_path)
    app = b.create("filled", {"what": "Tu día"}, widget=True, lang="es")["id"]
    program = 'root = Reply([q])\nq = Text({{app.name}})'
    shown = b.add_widget(app, program, {"name": "Frase", "columns": 2, "rows": 2})
    assert [w["id"] for w in shown["widgets"]] == ["main", "frase"] and shown["widgets"][1]["program"] == 'root = Reply([q])\nq = Text("Tu día")'
    shown = b.change_widget(app, "frase", {"background": False, "tap": "said", "said": "Abre Tu día"})
    assert shown["widgets"][1]["background"] is False and shown["widgets"][1]["tap"] == {"kind": "said", "said": "Abre Tu día"}
    shown = b.change_widget(app, "main", {"columns": 4, "rows": 3})
    assert (shown["widgets"][0]["columns"], shown["widgets"][0]["rows"]) == (4, 3)
    shown = b.remove_widget(app, "frase")
    assert [w["id"] for w in shown["widgets"]] == ["main"]
    shown = b.remove_widget(app, "main")
    assert shown["widgets"] == [] and not shown["widget"]
    with pytest.raises(AppError, match="no widget"):
        b.change_widget(app, "frase", {"rows": 1})


def test_an_app_has_at_most_so_many_widgets(tmp_path):
    b = book(tmp_path, app_max_widgets=2)
    app = b.create("filled", {"what": "Tu día"}, widget=True, lang="es")["id"]
    b.add_widget(app, "root = Reply([q])\nq = Text({{app.name}})")
    with pytest.raises(AppError, match="at most 2 widgets"):
        b.add_widget(app, "root = Reply([q])\nq = Text({{app.name}})")


def test_a_widget_s_look_is_kept_in_its_versions(tmp_path):
    b = book(tmp_path)
    app = b.create("filled", {"what": "Tu día"}, widget=True, lang="es")["id"]
    b.change_widget(app, "main", {"rows": 3})
    b.change_widget(app, "main", {"rows": 4})
    versions = b.versions_of(app)
    b.restore(app, versions[1]["n"])
    assert b.instance(app).look.rows == 3


# --- the home's default widgets --------------------------------------------------------------------------------------

def defaults(tmp_path) -> HomeDefaults:
    s = Settings(apps_dir=tmp_path / "apps", agents_dir=tmp_path / "agents", wake_dir=tmp_path / "wakes")
    return HomeDefaults(s, AppBook(s), RoutineBook(s))


def test_the_home_starts_with_its_default_widgets_made_once(tmp_path):
    home = defaults(tmp_path)
    made = home.ensure("es")
    assert list(made) == ["greeting", "ask", "day", "agents", "recent"]
    assert [row["key"] for row in home.home()] == list(made) and home.home()[0]["rows"] == 1
    greeting = home.apps.instance(made["greeting"])
    assert greeting.standalone and greeting.look.background is False and greeting.name == "Saludo"
    day = home.apps.get(made["day"])
    assert not day["standalone"] and day["template"] == "filled" and day["name"] == "Tu día" and day["widgets"][0]["rows"] == 2
    [routine] = home.routines.filling(made["day"])
    assert routine.fill.until == "14:00" and routine.reads == home.settings.home.day_reads and routine.schedule.at == "07:30"
    # A second start makes nothing, and a default the person removed is not made again.
    assert home.ensure("es") == made
    home.apps.delete(made["greeting"])
    assert home.ensure("es") == made and [row["key"] for row in home.home()] == ["ask", "day", "agents", "recent"]
    assert len(home.apps.listing(standalone=True)) == 4


def test_a_default_the_person_took_away_is_listed_as_removed_and_one_not_made_yet_is_not(tmp_path):
    home = defaults(tmp_path)
    made = home.ensure("es")
    assert home.removed() == []
    home.apps.delete(made["ask"])
    assert home.removed() == ["ask"]
    # A default that was never made (it failed, or the server is older) is not "removed": the phone keeps waiting for it.
    home.file.write_text(json.dumps({"made": {k: v for k, v in made.items() if k != "agents"}}))
    assert "agents" not in home.removed()


def test_defaults_made_before_their_look_changed_take_the_new_look_once(tmp_path):
    home = defaults(tmp_path)
    made = home.ensure("es")
    assert home.apps.instance(made["ask"]).look.background is False
    # A home made by 1134: the Ask field on a surface of its own, and nothing settled yet.
    home.apps.change_widget(made["ask"], "main", {"background": True})
    kept = json.loads(home.file.read_text())
    home.file.write_text(json.dumps({"made": kept["made"]}))
    assert home.settle_looks() == ["ask"]
    assert home.apps.instance(made["ask"]).look.background is False
    # Once: what the person changes afterwards stays, and a second start changes nothing.
    home.apps.change_widget(made["ask"], "main", {"background": True})
    assert home.ensure("es") == made and home.settle_looks() == []
    assert home.apps.instance(made["ask"]).look.background is True
    # Recording another default keeps the mark.
    home.record("extra", "x")
    assert json.loads(home.file.read_text())["looks_settled"] is True


def test_a_day_already_made_by_the_migration_is_not_made_twice(tmp_path):
    home = defaults(tmp_path)
    mine = home.apps.create("filled", {"what": "Tu día"}, widget=True, lang="es")["id"]
    home.record("day", mine)
    made = home.ensure("es")
    assert made["day"] == mine and len(home.apps.filled_apps()) == 1


def test_without_its_routine_tu_dia_waits_for_one(tmp_path):
    s = Settings(apps_dir=tmp_path / "apps", agents_dir=tmp_path / "agents", wake_dir=tmp_path / "wakes")
    s = s.model_copy(update={"home": s.home.model_copy(update={"day_routine": False})})
    home = HomeDefaults(s, AppBook(s), RoutineBook(s))
    made = home.ensure("es")
    assert home.routines.filling(made["day"]) == []


def test_the_phone_draws_the_home_from_one_list(tmp_path):
    settings = server_settings(tmp_path)
    settings = settings.model_copy(update={"home": settings.home.model_copy(update={"defaults": True})})
    with TestClient(create_app(settings)) as client:
        found = client.get("/widgets").json()
        assert [row["key"] for row in found["home"]] == ["greeting", "ask", "day", "agents", "recent"] and found["home_removed"] == []
        keys = {w["key"] for w in found["widgets"]}
        assert all(row["widget"] in keys for row in found["home"])
        agents = next(w for w in found["widgets"] if w["app_name"] in ("Your agents", "Tus agentes"))
        assert "Medra" in agents["program"]
        # The list of apps shows Tu día and none of the widgets with no app of their own.
        assert [a["name"] for a in client.get("/apps").json()] in (["Your day"], ["Tu día"])
        made = client.post("/widgets", json={"name": "Frase", "source": "none", "background": False, "columns": 4, "rows": 1})
        assert made.status_code == 200, made.text
        one = client.get(f"/widgets/{made.json()['id']}/main").json()
        assert one["background"] is False and one["standalone"]
        assert client.delete(f"/apps/{made.json()['id']}/widgets/main").json() == {"ok": True}
        assert client.get(f"/apps/{made.json()['id']}").status_code == 404
