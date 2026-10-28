"""What the screens of an app say: names, plurals, dates and figures in the person's language."""

from tests.test_app_tools import general as app_general
import asyncio
import json
import re
from datetime import date

import pytest
from fastapi.testclient import TestClient

from medra.apps.book import AppBook, kind_name
from medra.apps.words import counted, natural_name, short_date, singular_of, when
from medra.check import library_check
from medra.harness.approvals import Approvals
from medra.harness.loop import run_turn
from medra.providers.base import ToolCall
from medra.server import create_app, load_agents
from medra.settings import Settings, default_app_words
from medra.tools.apps import apps_tools

from tests.test_loop import Scripted

TODAY = date(2026, 10, 18)
ES = default_app_words()["es"]
EN = default_app_words()["en"]
READER = library_check(Settings())
ISO = re.compile(r"\d{4}-\d{2}-\d{2}")


def book(tmp_path, today=TODAY) -> AppBook:
    return AppBook(Settings(apps_dir=tmp_path / "apps", notes_dir=tmp_path / "notes", agents_dir=tmp_path / "agents"), today=today)


def test_every_template_says_its_kind_to_the_person_except_a_blank_base(tmp_path):
    templates = book(tmp_path).templates
    assert templates, "no templates were read"
    for template in templates.values():
        for lang in ("es", "en"):
            said = kind_name(template, lang)
            if template.id in ("canvas", "widget"):
                assert said == "", f"{template.id} is the builder's word and stays unsaid"
            else:
                assert said == template.name_in(lang) and said, f"{template.id} says its kind in {lang}"
    assert kind_name(None, "es") == ""


def test_a_figure_agrees_with_its_word_in_spanish_and_english():
    assert counted(1, "vaso", "vasos", ES) == "1 vaso"
    assert counted(2, "vaso", "vasos", ES) == "2 vasos"
    assert counted(0, "vaso", "vasos", ES) == "0 vasos"
    assert counted(1.5, "litro", "litros", ES) == "1,5 litros"
    assert counted(1, "glass", "glasses", EN) == "1 glass"
    assert counted(2.5, "", "L", EN) == "2.5 L"
    assert counted(4, "", "", ES) == "4"


@pytest.mark.parametrize(
    ("plural", "lang", "one"),
    [
        ("vasos", "es", "vaso"),
        ("litros", "es", "litro"),
        ("veces", "es", "vez"),
        ("flexiones", "es", "flexión"),
        ("papeles", "es", "papel"),
        ("vasos de agua", "es", "vaso de agua"),
        ("L", "es", "L"),
        ("km", "es", "km"),
        ("glasses", "en", "glass"),
        ("cups", "en", "cup"),
        ("cherries", "en", "cherry"),
        ("boxes", "en", "box"),
        ("glasses of water", "en", "glass of water"),
        ("verres", "fr", "verres"),
    ],
)
def test_a_singular_is_worked_out_when_nobody_named_it(plural, lang, one):
    assert singular_of(plural, lang) == one


def test_a_date_is_short_and_says_today_or_yesterday():
    assert short_date(date(2026, 10, 18), TODAY, ES) == "18 oct"
    assert short_date(date(2026, 10, 18), TODAY, EN) == "Oct 18"
    assert short_date(date(2027, 1, 6), TODAY, ES) == "6 ene 2027"
    assert when(TODAY, TODAY, ES) == "hoy" and when(date(2026, 10, 17), TODAY, EN) == "yesterday"


def test_a_name_is_capitalised_and_loses_a_leading_article():
    assert natural_name("agua", ES.leading_words) == "Agua"
    assert natural_name("la lista de la compra", ES.leading_words) == "Lista de la compra"
    assert natural_name("the shopping list", EN.leading_words) == "Shopping list"
    assert natural_name("la", ES.leading_words) == "La"  # nothing would be left


def test_an_app_made_with_lowercase_words_shows_a_name_on_every_screen(tmp_path):
    b = book(tmp_path)
    made = b.create("tracker", {"what": "agua", "unit": "vasos", "goal": 8}, widget=True, lang="es")
    assert made["name"] == "Agua" and made["params"]["unit_one"] == "vaso"
    shown = made["program"].replace('"app": "agua"', "")  # the id is lowercase; nothing the person reads is
    assert '"agua"' not in shown and re.search(r'Ring\([\d.]+, "Agua", "0 / 8 vasos"\)', shown)
    shopping = b.create("checklist", {"what": "la lista de la compra"}, lang="es")
    assert shopping["name"] == "Lista de la compra" and shopping["store"].startswith("lista-de-la-compra-")


def test_a_tracker_says_one_glass_and_two_glasses_and_no_iso_date(tmp_path):
    b = book(tmp_path)
    b.create("tracker", {"what": "Agua", "unit": "vasos", "goal": 8}, lang="es")
    one = b.append("agua", {"value": 1})
    summary = one["data"]["summary"]
    assert summary["ring_sub"] == "1 / 8 vasos" and summary["latest_text"] == "1 vaso" and summary["latest_note"] == "hoy"
    assert summary["logged_text"] == "en 1 de los últimos 7 días"
    assert b.append("agua", {"value": 1})["data"]["summary"]["avg_text"] == "2 vasos"
    old = b.append("agua", {"value": 1.5, "date": "2026-10-10"})["data"]["summary"]
    assert old["latest_note"] == "10 oct" and old["latest_text"] == "1,5 vasos"
    assert not ISO.search(b.get("agua")["program"])


def test_a_tracker_with_no_goal_shows_the_day_instead_of_an_empty_ring(tmp_path):
    b = book(tmp_path)
    made = b.create("tracker", {"what": "agua", "unit": "vasos"}, widget=True, lang="es")
    assert made["params"]["goal"] == 0 and "Ring(" not in made["program"] and "Ring(" not in made["widget_program"]
    assert 'Stat("Agua", "0 vasos", "hoy")' in made["program"]
    with_goal = b.update("agua", {"goal": 8})
    assert "Ring(" in with_goal["program"] and "Ring(" in with_goal["widget_program"]


def test_the_other_templates_agree_with_their_numbers_too(tmp_path):
    b = book(tmp_path)
    trip = b.create("countdown", {"what": "viaje", "date": "2026-10-19"}, lang="es")["data"]["summary"]
    assert (trip["days_text"], trip["state_text"], trip["weeks_text"], trip["target"]) == ("1", "día que falta", "1 día", "19 oct")
    far = b.create("countdown", {"what": "navidad", "date": "2026-12-24"}, lang="es")["data"]["summary"]
    assert far["weeks_text"] == "9 semanas y 4 días" and far["target"] == "24 dic"
    habit = b.create("counter", {"what": "leer"}, lang="es")
    assert b.append(habit["id"], {})["data"]["summary"]["streak_text"] == "1 día"
    trip_en = b.create("countdown", {"what": "the trip", "date": "2026-11-01"}, lang="en")
    assert trip_en["name"] == "Trip" and trip_en["data"]["summary"]["weeks_text"] == "2 weeks"
    lst = b.create("checklist", {"what": "maleta", "items": "cepillo"}, lang="es")
    assert lst["data"]["summary"]["left_text"] == "1 pendiente" and lst["data"]["summary"]["done_word"] == "hecho"
    assert '" " + "de" + " " + 1, "hecho")' in lst["program"]


def test_defaults_and_the_form_come_in_the_apps_language(tmp_path):
    b = book(tmp_path)
    made = b.create("tracker", {}, lang="es-ES")
    assert made["name"] == "Agua" and made["lang"] == "es" and made["template_name"] == "Seguimiento"
    assert [i["label"] for i in made["inputs"]] == ["Valor", "Día (hoy si lo dejas vacío)"]
    assert book(tmp_path / "en").create("counter", {}, lang="en")["name"] == "Read"


SAMPLE_ENTRY = {
    "countdown": {"date": "2026-12-24"},
    "meditation": {"minutes": 10, "date": "2026-10-18"},
    "mood": {"mood": 3, "activities": ["Work"], "note": "ok", "date": "2026-10-18"},
    "workout": {"exercise": "Squat", "weight": 60, "reps": 8, "date": "2026-10-18"},
}
# A note template whose note keeps nothing: its data is the server's own (the Despertador's plan, apps/alarm.py).
KEEPS_NOTHING = {"alarm-clock"}


@pytest.mark.skipif(READER is None, reason="needs Node and the bundled reader")
@pytest.mark.parametrize("lang", ["en", "es"])
def test_every_variant_of_every_program_passes_the_reader(tmp_path, lang):
    b = book(tmp_path)
    for template in (t for t in b.templates.values() if t.kind == "note"):
        for params in ({}, {"goal": 3}) if template.id == "tracker" else ({},):
            made = b.create(template.id, {"what": f"{template.id} {len(params)}", **params}, widget=True, lang=lang)
            if template.id not in KEEPS_NOTHING:
                b.append(made["id"], SAMPLE_ENTRY.get(template.id, {"value": 1, "date": "2026-10-18", "item": "x"}))
            now = b.get(made["id"])
            for program in (now["program"], now["widget_program"]):
                assert READER(f"```openui-lang\n{program}\n```") == [], (template.id, params, program)
    variants = {t.id: set(t.variants) for t in b.templates.values()}
    assert variants["tracker"] == {"no_goal"}  # the loop above made one with and one without a goal


def test_the_templates_are_listed_in_the_language_asked_for(tmp_path):
    cfg = Settings(apps_dir=tmp_path / "apps", notes_dir=tmp_path / "notes", agents_dir=tmp_path / "agents")
    with TestClient(create_app(cfg, provider_of=lambda s, name: Scripted())) as client:
        es = {r["id"]: r for r in client.get("/app-templates", params={"language": "es"}).json()}
        en = {r["id"]: r for r in client.get("/app-templates").json()}
    assert es["tracker"]["name"] == "Seguimiento" and es["tracker"]["reads"] == ["Sus propios datos"] and es["tracker"]["params"][0]["label"] == "Qué"
    assert en["tracker"]["name"] == "Tracker" and en["tracker"]["reads"] == ["Its own data"]
    assert "hint" not in en["tracker"]["params"][0]


# --- changing an app after it is made ------------------------------------------------------------------------


def test_params_change_through_the_endpoint_and_the_data_stays(tmp_path):
    cfg = Settings(apps_dir=tmp_path / "apps", notes_dir=tmp_path / "notes", agents_dir=tmp_path / "agents")
    with TestClient(create_app(cfg, provider_of=lambda s, name: Scripted())) as c:
        c.post("/apps", json={"template": "tracker", "params": {"what": "Agua", "unit": "vasos", "goal": 8}, "language": "es"})
        c.post("/apps/agua/entries", json={"values": {"value": 3}})
        changed = c.post("/apps/agua/params", json={"params": {"goal": 10}})
        assert changed.status_code == 200
        body = changed.json()
        assert body["params"]["goal"] == 10 and body["params"]["unit"] == "vasos" and body["data"]["summary"]["ring_sub"] == "3 / 10 vasos"
        unit = c.post("/apps/agua/params", json={"params": {"unit": "L"}}).json()
        assert unit["params"]["unit_one"] == "L"  # a new unit brings its own singular
        assert c.post("/apps/agua/params", json={"params": {"goal": -1}}).status_code == 400
        wrong = c.post("/apps/agua/params", json={"params": {"target": 5}})
        assert wrong.status_code == 400 and "its params are what, unit, unit_one, goal, mode" in wrong.json()["detail"]
        assert c.post("/apps/nope/params", json={"params": {"goal": 1}}).status_code == 404
        assert c.get("/apps/agua").json()["data"]["summary"]["current"] == 3


def test_a_new_subject_renames_the_app_and_keeps_its_data(tmp_path):
    b = book(tmp_path)
    made = b.create("counter", {"what": "leer"}, lang="es")
    renamed = b.update(made["id"], {"what": "leer novelas"})
    assert renamed["id"] == "leer" and renamed["name"] == "Leer novelas" and renamed["store"] == made["store"]


def call(name, **args) -> ToolCall:
    return ToolCall("1", name, json.dumps(args))


async def answered(tmp_path, provider, allow=True, setup=None):
    cfg = Settings(apps_dir=tmp_path / "apps", notes_dir=tmp_path / "notes", agents_dir=tmp_path / "agents")
    b = AppBook(cfg, today=TODAY)
    if setup:
        setup(b)
    tools = {e.tool.name: e for e in apps_tools(b)}
    approvals = Approvals()
    asks: list[dict] = []
    events = []

    async def person():
        answered_ids: set[str] = set()
        while True:
            for ask in asks:
                if ask["id"] not in answered_ids:
                    answered_ids.add(ask["id"])
                    approvals.answer(ask["id"], allow)
            await asyncio.sleep(0.01)

    task = asyncio.create_task(person())
    try:
        async for e in run_turn(app_general(), cfg, provider, [], "hi", tools=tools, approvals=approvals):
            events.append(e)
            if e.type == "ask":
                asks.append(json.loads(e.text))
    finally:
        task.cancel()
    return b, events, asks


@pytest.mark.anyio
async def test_a_wrong_param_is_corrected_by_the_model_and_the_person_is_asked_once(tmp_path):
    provider = Scripted(
        call("app_make", template="tracker", params={"what": "agua", "unit": "vasos", "mode": "daily"}, language="es"),
        call("app_make", template="tracker", params={"what": "agua", "unit": "vasos"}, language="es"),
        "Hecha.",
    )
    b, _, asks = await answered(tmp_path, provider)
    assert len(asks) == 1 and asks[0]["title"] == "Medra quiere crear la app Agua" and asks[0]["detail"] == "Plantilla: Seguimiento\nQué: Agua\nUnidad: vasos"
    told = provider.calls[1][-1]["content"]
    assert "mode cannot be 'daily'" in told and "the person was not asked" in told
    assert [a["id"] for a in b.listing()] == ["agua"] and b.get("agua")["params"]["goal"] == 0
    assert "No goal was set" in provider.calls[2][-1]["content"]


@pytest.mark.anyio
async def test_a_call_that_breaks_the_schema_is_not_put_to_the_person(tmp_path):
    provider = Scripted(call("app_make", template="tracker"), "ok")  # no language
    b, _, asks = await answered(tmp_path, provider)
    assert asks == [] and b.listing() == [] and "not valid" in provider.calls[1][-1]["content"]


@pytest.mark.anyio
async def test_app_update_asks_with_the_change_in_the_persons_words_and_changes_it(tmp_path):
    def setup(b):
        b.create("tracker", {"what": "Agua", "unit": "vasos", "goal": 8}, lang="es")

    provider = Scripted(call("app_update", app="agua", params={"goal": 10}), "Listo.")
    b, _, asks = await answered(tmp_path, provider, setup=setup)
    assert asks[0]["title"] == "Medra quiere cambiar Agua" and asks[0]["detail"] == "Meta al día: 8 vasos → 10 vasos"
    assert b.get("agua")["params"]["goal"] == 10 and "Changed the app Agua" in provider.calls[1][-1]["content"]


@pytest.mark.anyio
async def test_no_goal_reads_as_a_dash_and_the_status_line_follows_the_question(tmp_path):
    def setup(b):
        b.create("tracker", {"what": "Agua", "unit": "vasos"}, lang="es")

    provider = Scripted(call("app_update", app="Agua", params={"goal": 10}), "Listo.")
    _, events, asks = await answered(tmp_path, provider, setup=setup)
    assert asks[0]["detail"] == "Meta al día: — → 10 vasos"
    assert [e.text for e in events if e.type == "status"] == [asks[0]["title"]]


@pytest.mark.anyio
async def test_app_update_with_an_unknown_app_or_param_tells_the_model_without_asking(tmp_path):
    def setup(b):
        b.create("tracker", {"what": "Agua"}, lang="es")

    provider = Scripted(call("app_update", app="peso", params={"goal": 70}), call("app_update", app="Agua", params={"meta": 2}), "ok")
    b, _, asks = await answered(tmp_path, provider, setup=setup)
    assert asks == []
    assert "no app called peso; the person's apps are: agua (Agua)" in provider.calls[1][-1]["content"]
    assert "no param called meta" in provider.calls[2][-1]["content"]
    assert b.get("agua")["params"]["goal"] == 0


@pytest.mark.anyio
async def test_an_offer_in_english_has_english_chips(tmp_path):
    provider = Scripted(call("app_offer", template="counter", params={"what": "read"}, why="You read most nights.", language="en"), "ok")
    _, events, _ = await answered(tmp_path, provider)
    card = json.loads(next(e for e in events if e.type == "offer").text)
    assert card["title"] == "Habit: Read" and card["reads"] == ["Its own data"] and card["unlocks"][1] == "Your streak and your best"
