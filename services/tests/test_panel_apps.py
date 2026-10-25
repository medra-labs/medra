"""The panel views as apps (apps/panel.py): sleep, workouts, code, home and correlations, each through the one rule
`PanelSources.figures`, as an app and through GET /panel/{view}. Every row, commit and sensor here is invented."""

import json
from datetime import datetime, timedelta
from types import SimpleNamespace

import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient

from medra.apps.book import AppBook
from medra.apps.live import LiveApps
from medra.apps.panel import SOURCES, SUMMARIES, PanelSources, add_panel_routes, commit_moments, nights_of, repos_of, template_of, workouts_of
from medra.apps.template import load_templates
from medra.check import library_check
from medra.harness.manifest import Permission
from medra.home_assistant import HomeError
from medra.learning.importer import model_of, run
from medra.learning.inferred import InferredStore
from medra.learning.learners import SLEEP_MODEL
from medra.learning.naming import NAME_MODEL
from medra.learning.visits import VISIT_MODEL
from medra.settings import PANEL_VIEWS, Settings
from tests.test_importer import at, gym_row, world  # noqa: F401  (world is a fixture)
from tests.test_learning import NOW, ZONE, settings_for
from tests.test_live_apps import Clock
from tests.test_loop import Scripted

READER = library_check(Settings())
needs_reader = pytest.mark.skipif(READER is None, reason="needs Node and the bundled reader")
TEMPLATES = load_templates()
IMPORT = model_of("brain-tracker")


def faults(program: str) -> list[str]:
    return READER(f"```openui-lang\n{program}\n```")


def night(morning: str, bed: datetime, wake: datetime, model: str = SLEEP_MODEL) -> dict:
    return {"id": f"night.{morning}", "kind": "night", "model": model, "version": "1", "start": bed.isoformat(), "end": wake.isoformat(),
            "value": {"label": "sleep", "morning": morning, "hours": round((wake - bed).total_seconds() / 3600, 2)}, "confidence": 0.7}


def visit(start: datetime, minutes: int, model: str = VISIT_MODEL, **value) -> dict:
    return {"id": f"visit.{model}.{start.isoformat()}", "kind": "visit", "model": model, "version": "1", "start": start.isoformat(),
            "end": (start + timedelta(minutes=minutes)).isoformat(), "value": {"minutes": minutes, **value}, "confidence": 0.8}


def nights_world(s: Settings) -> InferredStore:
    """A fortnight of nights from the sleep rule, two of them also imported, and one imported night the rule missed."""
    inferred = InferredStore(s, lambda: NOW)
    rule, imported = [], []
    for k in range(14):
        morning = (NOW.date() - timedelta(days=k))
        bed = datetime.combine(morning - timedelta(days=1), datetime.min.time(), ZONE).replace(hour=23, minute=30)
        wake = datetime.combine(morning, datetime.min.time(), ZONE).replace(hour=7 if k % 2 else 6, minute=30)
        if k != 3:
            rule.append(night(morning.isoformat(), bed, wake))
        if k in (2, 3):
            imported.append(night(morning.isoformat(), bed, wake - timedelta(hours=1), IMPORT))
    inferred.replace("night", SLEEP_MODEL, at(1, 0), NOW, rule)
    inferred.replace("night", IMPORT, at(1, 0), NOW, imported)
    return inferred


class FakeHome:
    def __init__(self, rows=None, error: HomeError | None = None):
        self.rows, self.error = rows or [], error

    async def entities(self, domains):
        if self.error:
            raise self.error
        return self.rows


SENSORS = [
    {"entity_id": "sensor.sala_temp", "name": "Salón temperatura", "domain": "sensor", "state": "21.34", "unit": "°C", "device_class": "temperature"},
    {"entity_id": "sensor.sala_hum", "name": "Salón humedad", "domain": "sensor", "state": "54", "unit": "%", "device_class": "humidity"},
    {"entity_id": "sensor.enchufe_w", "name": "Enchufe", "domain": "sensor", "state": "unavailable", "unit": "W", "device_class": "power"},
    {"entity_id": "light.luz", "name": "Luz", "domain": "light", "state": "off"},
]


class FakeConnectors:
    """A GitHub connector as Connectors keeps it: its live state, whether it is on and the person's choice for its tool."""

    def __init__(self, state="connected", enabled=True, choice=None, name="github"):
        self.live = {name: SimpleNamespace(config=SimpleNamespace(catalog="github"), state=SimpleNamespace(value=state))}
        self._enabled, self._choice = enabled, choice

    def enabled(self, name):
        return self._enabled

    def chosen(self, name, tool):
        return self._choice


def commits_tool(answers: dict[str, object], calls: list | None = None):
    async def run(args):
        if calls is not None:
            calls.append(args)
        answer = answers[f"{args['owner']}/{args['repo']}"]
        if isinstance(answer, Exception):
            raise answer
        return answer

    return {"github__list_commits": SimpleNamespace(run=run)}


def commits(*moments: datetime) -> str:
    return json.dumps([{"sha": str(n), "commit": {"author": {"date": m.astimezone(ZONE).isoformat()}}} for n, m in enumerate(moments)])


async def figures(sources: PanelSources, view: str, params=None) -> dict:
    return await sources.figures(view, params or {}, template_of(TEMPLATES, view).numbers)


def context(view: str, lang: str = "es", s: Settings | None = None):
    from medra.apps.views import Context
    from medra.apps.words import app_words

    t = template_of(TEMPLATES, view)
    return Context(NOW.date(), NOW.date(), 7, t.words(lang), 200, app_words(s or Settings(), lang), "12:00", t.numbers)


# --- the table: every view has a template, a source, a summary and its waiting screen ---------------------------------


@pytest.mark.parametrize("view", PANEL_VIEWS)
def test_every_panel_view_has_one_template_one_source_and_one_summary(view):
    found = [t for t in TEMPLATES.values() if t.view == view]
    assert len(found) == 1, view
    t = found[0]
    assert t.kind == "live" and "waiting" in t.variants and t.fits == ["panel"]
    assert view in SOURCES and view in SUMMARIES and view in Settings().panel.refresh_minutes
    # It calls nothing the person has to allow from the phone: its figures are read on the server.
    assert t.tools == [] and t.parts == {}
    assert set(t.texts["es"]) == set(t.texts["en"]) and t.locales["es"].name


def test_refresh_minutes_must_name_every_view():
    from medra.settings import Panel

    with pytest.raises(ValueError):
        Panel(refresh_minutes={"sleep": 30})


# --- sleep ---------------------------------------------------------------------------------------------------------


@pytest.mark.anyio
async def test_sleep_reads_a_night_per_morning_from_the_first_model_that_has_it(tmp_path):
    s = settings_for(tmp_path)
    found = await figures(PanelSources(s, nights_world(s), now=lambda: NOW), "sleep")
    nights = {n["morning"]: n for n in found["nights"]}
    assert found["state"] == "ok" and len(nights) == 14
    two, three = (NOW.date() - timedelta(days=k) for k in (2, 3))
    assert nights[two.isoformat()]["model"] == SLEEP_MODEL  # the rule wins where both have it
    assert nights[three.isoformat()]["model"] == IMPORT  # the import fills the night the rule missed
    assert nights[NOW.date().isoformat()] | {} == {"morning": NOW.date().isoformat(), "hours": 7.0, "bed": "23:30", "wake": "06:30", "model": SLEEP_MODEL}

    data = SUMMARIES["sleep"](found, {"goal": 8}, context("sleep"))
    assert data["last_label"] == "Anoche" and data["last_text"] == "7 h" and data["last_note"] == "23:30 – 06:30"
    assert data["bed_text"] == "23:30" and data["week_note"] == "7 de 7 noches" and data["week_delta"] is not None
    assert data["week_scores"][-1] == round(7 / 8, 3) and data["goal_line"] == 8


def test_a_night_with_no_label_or_a_gap_is_no_night():
    gap = {"model": SLEEP_MODEL, "state": "no_data", "start": NOW.isoformat(), "end": NOW.isoformat()}
    other = night("2026-10-23", NOW - timedelta(hours=8), NOW, "sleep.hmm")
    assert nights_of([gap, other], [SLEEP_MODEL]) == []


@pytest.mark.anyio
async def test_sleep_with_nothing_says_how_nights_come_in(tmp_path):
    s = settings_for(tmp_path)
    found = await figures(PanelSources(s, InferredStore(s, lambda: NOW), now=lambda: NOW), "sleep")
    data = SUMMARIES["sleep"](found, {}, context("sleep"))
    assert found["state"] == "empty" and data["variant"] == "waiting" and "Aún no hay noches" in data["status_text"]


# --- workouts ------------------------------------------------------------------------------------------------------


def test_a_workout_is_a_labelled_visit_or_a_long_enough_stay_at_the_gym():
    gym = {("p1", 0)}
    rows = [
        visit(at(20, 18), 60, IMPORT, label="workout", activity="boxeo", place="p1"),
        visit(at(20, 18, 10), 55, VISIT_MODEL, label="stay", place="p1", group=0),  # the same session, found by Medra
        visit(at(21, 18), 10, VISIT_MODEL, label="stay", place="p1", group=0),  # too short
        visit(at(22, 9), 300, VISIT_MODEL, label="stay", place="p2", group=0),  # somewhere else
        visit(at(22, 18), 70, VISIT_MODEL, label="stay", place="p1", group=0),
    ]
    found = workouts_of(rows, gym, ["workout"], 20, 30)
    assert [(w["day"], w["start"], w["minutes"], w["activity"]) for w in found] == [("2026-10-20", "18:00", 60, "boxeo"), ("2026-10-22", "18:00", 70, "")]


@pytest.mark.anyio
async def test_workouts_come_from_the_import_and_say_why_when_there_are_none(world):  # noqa: F811
    s, store, inferred = world
    sources = PanelSources(s, inferred, now=lambda: NOW)
    before = await figures(sources, "workouts")
    assert before["gym_named"] is True and [w["day"] for w in before["workouts"]] == ["2026-10-15"]  # the visit Medra found
    run(s, apply=True, now=NOW)
    after = await figures(sources, "workouts")
    assert [w["day"] for w in after["workouts"]] == ["2026-10-15", "2026-10-21"]  # the session with no time stays out, as in the import
    data = SUMMARIES["workouts"](after, {}, context("workouts"))
    assert data["week_text"] == "1" and data["week_note"] == "entreno" and data["recent"][0]["title"] == "yoga" and data["minutes_text"] == "65 min"

    inferred.replace("place_name", NAME_MODEL, at(1, 0), NOW, [])
    inferred.replace("visit", IMPORT, at(1, 0), NOW, [])
    none = await figures(sources, "workouts")
    assert none["state"] == "empty" and none["gym_named"] is False
    assert "nombras ese lugar como tu gimnasio" in SUMMARIES["workouts"](none, {}, context("workouts"))["status_text"]


# --- code ----------------------------------------------------------------------------------------------------------


@pytest.mark.anyio
@pytest.mark.parametrize("connectors, tools, params, state", [
    (None, {}, {"repos": "a/b"}, "no_connector"),
    (FakeConnectors(state="needs_setup"), {}, {"repos": "a/b"}, "connector_off"),
    (FakeConnectors(enabled=False), {}, {"repos": "a/b"}, "connector_off"),
    (FakeConnectors(), {}, {"repos": "a/b"}, "no_tool"),
    (FakeConnectors(choice=Permission.DENY), commits_tool({"a/b": "[]"}), {"repos": "a/b"}, "denied"),
    (FakeConnectors(), commits_tool({"a/b": "[]"}), {}, "no_repos"),
    (FakeConnectors(), commits_tool({"a/b": "error: not found"}), {"repos": "a/b"}, "failed"),
    (FakeConnectors(), commits_tool({"a/b": RuntimeError("down")}), {"repos": "a/b"}, "failed"),
    (FakeConnectors(), commits_tool({"a/b": "[]"}), {"repos": "a/b"}, "ok"),
])
async def test_code_says_what_it_waits_for_until_the_connector_answers(tmp_path, connectors, tools, params, state):
    sources = PanelSources(settings_for(tmp_path), connectors=connectors, tools=tools, now=lambda: NOW)
    found = await figures(sources, "code", params)
    assert found["state"] == state
    data = SUMMARIES["code"](found, params, context("code"))
    assert (data["variant"] == "waiting") is (state != "ok")
    if state == "no_connector":
        assert data["status_text"].startswith("Esta app espera al conector de GitHub")


@pytest.mark.anyio
async def test_code_counts_commits_per_local_day_for_the_named_repositories(tmp_path):
    calls: list = []
    tools = commits_tool({
        "me/one": commits(at(23, 9), at(23, 10), at(22, 23, 30), at(1, 9, month=1)),  # one far older than the window
        "me/two": commits(at(22, 21, 50)),
        "me/gone": "not json",
    }, calls)
    sources = PanelSources(settings_for(tmp_path), connectors=FakeConnectors(), tools=tools, now=lambda: NOW)
    found = await figures(sources, "code", {"repos": "me/one, https://github.com/me/two, me/gone, me/one", "author": "me"})
    assert found["state"] == "ok" and found["failed"] == ["me/gone"]
    assert found["days"] == [{"day": "2026-10-22", "commits": 2}, {"day": "2026-10-23", "commits": 2}]
    assert [c["repo"] for c in calls] == ["one", "two", "gone"] and calls[0]["author"] == "me" and calls[0]["perPage"] == 100
    data = SUMMARIES["code"](found, {}, context("code"))
    assert data["week_text"] == "4" and data["week"][-2:] == [2, 2] and "me/gone" in data["footnote"]


def test_repositories_and_commit_dates_are_read_leniently():
    assert repos_of("a/b; c/d\nnot-a-repo, a/b, https://github.com/e/f/", 10) == [("a", "b"), ("c", "d"), ("e", "f")]
    assert repos_of("a/b, c/d", 1) == [("a", "b")]
    assert commit_moments('{"items": [{"commit": {"committer": {"date": "2026-10-23T08:00:00Z"}}}, {"date": "2026-10-22T08:00:00Z"}]}')[0].hour == 8
    assert commit_moments('{"message": "Not Found"}') is None


# --- home ----------------------------------------------------------------------------------------------------------


@pytest.mark.anyio
@pytest.mark.parametrize("home, params, state", [
    (None, {}, "not_connected"),
    (FakeHome(error=HomeError("not_connected", "no")), {}, "not_connected"),
    (FakeHome(error=HomeError("unreachable", "no")), {"temperature": "sensor.sala_temp"}, "failed"),
    (FakeHome(SENSORS), {}, "not_chosen"),
    (FakeHome(SENSORS), {"temperature": "sensor.sala_temp"}, "ok"),
])
async def test_home_reads_only_the_sensors_the_person_chose(tmp_path, home, params, state):
    found = await figures(PanelSources(settings_for(tmp_path), home=home, now=lambda: NOW), "home", params)
    assert found["state"] == state
    data = SUMMARIES["home"](found, params, context("home"))
    if state == "not_chosen":
        # Nothing is picked by itself: the sensors that measure what the app shows are offered, the light is not.
        assert [c["text"] for c in data["candidates"]] == ["sensor.sala_temp", "sensor.sala_hum", "sensor.enchufe_w"]
        assert data["candidates"][0]["meta"] == "21,3 °C"
    if state == "ok":
        assert data["temperature_text"] == "21,3 °C" and data["temperature_note"] == "Salón temperatura" and data["humidity_note"] == "sin elegir"


@pytest.mark.anyio
async def test_a_sensor_that_is_gone_or_unavailable_is_a_dash_with_why(tmp_path):
    params = {"temperature": "sensor.no_esta", "power": "sensor.enchufe_w", "humidity": "sensor.sala_hum"}
    found = await figures(PanelSources(settings_for(tmp_path), home=FakeHome(SENSORS), now=lambda: NOW), "home", params)
    data = SUMMARIES["home"](found, params, context("home"))
    assert data["temperature_text"] == "-" and "sensor.no_esta" in data["temperature_note"]
    assert data["power_text"] == "-" and data["humidity_text"] == "54 %"


def test_home_assistant_rows_carry_unit_and_device_class_when_they_have_them():
    from medra.home_assistant import entity_rows

    rows = entity_rows([{"entity_id": "sensor.t", "state": "20", "attributes": {"unit_of_measurement": "°C", "device_class": "temperature"}}, {"entity_id": "light.l", "state": "on"}], 10)
    assert rows[1] == {"entity_id": "sensor.t", "name": "sensor.t", "domain": "sensor", "state": "20", "unit": "°C", "device_class": "temperature"}
    assert "unit" not in rows[0]


# --- correlations --------------------------------------------------------------------------------------------------


@pytest.mark.anyio
async def test_correlations_compare_only_with_enough_days_and_say_so_otherwise(tmp_path):
    s = settings_for(tmp_path)
    inferred = nights_world(s)
    inferred.replace("place_name", NAME_MODEL, at(1, 0), NOW, [gym_row("p1", at(10, 18))])
    sources = PanelSources(s, inferred, now=lambda: NOW)
    few = await figures(sources, "correlations")
    assert few["nights"] == 14 and few["workout_days"] == 0 and few["code_state"] == "no_connector"
    data = SUMMARIES["correlations"](few, {}, context("correlations"))
    assert data["pairs"] == [] and "Hacen falta 5 de cada" in data["short"][0]["text"] and "conector de GitHub" in data["short"][1]["text"]

    # A workout on every morning with the longer night (k odd): sleep is longer on workout days.
    gym = [visit(datetime.combine(NOW.date() - timedelta(days=k), datetime.min.time(), ZONE).replace(hour=18), 60, VISIT_MODEL, label="stay", place="p1", group=0) for k in range(1, 14, 2)]
    inferred.replace("visit", VISIT_MODEL, at(1, 0), NOW, gym)
    tools = commits_tool({"me/one": commits(*[datetime.combine(NOW.date() - timedelta(days=k), datetime.min.time(), ZONE).replace(hour=12) for k in range(14) for _ in range(1 + k % 2)])})
    numbers = {**template_of(TEMPLATES, "correlations").numbers, "good_sleep_hours": 7.5}  # the 8 h nights are the long ones
    enough = await PanelSources(s, inferred, connectors=FakeConnectors(), tools=tools, now=lambda: NOW).figures("correlations", {"repos": "me/one"}, numbers)
    ctx = context("correlations")
    data = SUMMARIES["correlations"](enough, {}, type(ctx)(**{**ctx.__dict__, "numbers": numbers}))
    [sleep, code] = data["pairs"]
    assert sleep["labels"] == ["Con entreno", "Sin entreno"] and sleep["values"][0] > sleep["values"][1] and sleep["highlight"] == 0
    assert sleep["line"] == "Duermes 7 h 52 min los días con entreno (7 días) y 7 h los días sin entreno (7 días)."  # one of them the imported 7 h night
    assert code["values"] == [2.0, 1.12] and code["labels"] == ["7,5 h o más", "menos de 7,5 h"] and data["headline"] == sleep["line"]


@pytest.mark.anyio
async def test_correlations_read_the_import_while_medra_has_little(world):  # noqa: F811
    s, store, inferred = world
    run(s, apply=True, now=NOW)
    found = await figures(PanelSources(s, inferred, now=lambda: NOW), "correlations")
    assert found["nights"] == 3 and found["workout_days"] == 2  # Medra's night and two imported; the visit Medra found and one imported session


# --- as apps: made, read, refreshed and shown -----------------------------------------------------------------------


def panel_book(tmp_path, sources_for):
    s = settings_for(tmp_path)
    clock = Clock(NOW)
    book = AppBook(s, clock=clock)
    live = LiveApps(s, book, None, lambda: None, lambda agent: Scripted(), {}, None)
    live.panel = sources_for(s)
    return s, book, live, clock


SAMPLE = {
    "sleep": lambda s: PanelSources(s, nights_world(s), now=lambda: NOW),
    "workouts": lambda s: PanelSources(s, workout_world(s), now=lambda: NOW),
    "code": lambda s: PanelSources(s, connectors=FakeConnectors(), tools=commits_tool({"me/one": commits(at(23, 9), at(21, 9))}), now=lambda: NOW),
    "home": lambda s: PanelSources(s, home=FakeHome(SENSORS), now=lambda: NOW),
    "correlations": lambda s: PanelSources(s, nights_world(s), connectors=FakeConnectors(), tools=commits_tool({"me/one": commits(at(23, 9))}), now=lambda: NOW),
}
PARAMS = {"code": {"repos": "me/one"}, "home": {"temperature": "sensor.sala_temp", "humidity": "sensor.sala_hum", "power": "sensor.enchufe_w"}, "correlations": {"repos": "me/one", "days": 14}}


def workout_world(s: Settings) -> InferredStore:
    inferred = InferredStore(s, lambda: NOW)
    inferred.replace("visit", IMPORT, at(1, 0), NOW, [visit(at(day, 18), 60, IMPORT, label="workout", activity="boxeo") for day in (14, 16, 21, 22)])
    return inferred


@pytest.mark.anyio
@pytest.mark.parametrize("view", PANEL_VIEWS)
async def test_every_panel_app_reads_its_figures_on_open_and_keeps_them_for_its_interval(tmp_path, view):
    s, book, live, clock = panel_book(tmp_path, SAMPLE[view])
    template = template_of(TEMPLATES, view)
    made = book.create(template.id, PARAMS.get(view, {}), widget=True, lang="es")
    assert made["live"]["source"] == "panel" and made["live"]["updated_at"] is None
    opened = await live.get(made["id"])
    assert opened["live"]["updated_at"] and opened["live"]["failed"] is False
    assert opened["data"]["summary"].get("variant") is None, opened["data"]["summary"]
    assert opened["live"]["every_minutes"] == s.panel.refresh_minutes[view]
    snap = book.snapshot(made["id"])
    assert snap["panel"]["view"] == view and snap["panel"]["state"] == "ok"
    # Kept until it is due; the schedule refreshes it with no model call.
    assert await live.refresh_due() == []
    clock.now = NOW + timedelta(minutes=s.panel.refresh_minutes[view] + 1)
    assert await live.refresh_due() == [made["id"]]


@pytest.mark.anyio
async def test_a_server_without_the_panels_sources_shows_the_waiting_screen(tmp_path):
    s, book, live, _ = panel_book(tmp_path, lambda s: None)
    made = book.create("sleep", {}, lang="es")
    opened = await live.get(made["id"])
    assert opened["live"]["failed"] is True and "Hero(" in opened["program"]


@needs_reader
@pytest.mark.anyio
@pytest.mark.parametrize("lang", ["es", "en"])
@pytest.mark.parametrize("view", PANEL_VIEWS)
async def test_every_panel_screen_and_widget_pass_the_reader_with_figures_and_while_waiting(tmp_path, view, lang):
    for n, sources in enumerate((SAMPLE[view], lambda s: PanelSources(s, InferredStore(s, lambda: NOW), now=lambda: NOW))):
        _, book, live, _ = panel_book(tmp_path / str(n), sources)
        made = book.create(template_of(TEMPLATES, view).id, PARAMS.get(view, {}) if n == 0 else {}, widget=True, lang=lang)
        for shown in (made, await live.get(made["id"])):
            assert faults(shown["program"]) == [], shown["program"]
            assert faults(shown["widget_program"]) == [], shown["widget_program"]


# --- GET /panel/{view} ---------------------------------------------------------------------------------------------


def panel_client(sources: PanelSources) -> TestClient:
    app = FastAPI()
    add_panel_routes(app, sources, lambda: TEMPLATES, lambda: None)
    return TestClient(app)


@pytest.mark.parametrize("view", PANEL_VIEWS)
def test_the_endpoint_gives_each_view_the_same_figures_as_its_app(tmp_path, view):
    s = settings_for(tmp_path)
    sources = SAMPLE[view](s)
    got = panel_client(sources).get(f"/panel/{view}", params=PARAMS.get(view, {}))
    assert got.status_code == 200
    body = got.json()
    assert body["view"] == view and body["today"] == NOW.date().isoformat() and body["state"] == "ok"


def test_the_endpoint_refuses_a_view_it_does_not_have(tmp_path):
    assert panel_client(PanelSources(settings_for(tmp_path))).get("/panel/weather").status_code == 404


def test_the_server_wires_the_panel_to_its_sources(tmp_path):
    from medra.server import create_app

    client = TestClient(create_app(settings_for(tmp_path), provider_of=lambda s, name: Scripted(), check=lambda text: []))
    got = client.get("/panel/sleep")
    assert got.status_code == 200 and got.json()["view"] == "sleep" and got.json()["state"] == "empty"
    assert client.get("/panel/nothing").status_code == 404
    made = client.post("/apps", json={"template": "sleep", "params": {}, "language": "es"}).json()
    opened = client.get(f"/apps/{made['id']}").json()
    assert opened["live"]["source"] == "panel" and opened["live"]["failed"] is False and "Aún no hay noches" in opened["program"]
    # The figures are read on the server: the app asks the phone for nothing but its own data.
    assert [t["name"] for t in client.get(f"/apps/{made['id']}/tools").json()] == ["app_data"]
