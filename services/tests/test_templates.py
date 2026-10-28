"""Routine templates with typed slots (wake/templates.py), over the whole table: every slot type with values that pass
and values that do not, every template in services/routines making a valid routine, the ideas in their order, a routine
keeping its template's version, and an agent proposing from words through a template."""

import asyncio
import json
import shutil
from pathlib import Path
from types import SimpleNamespace

import pytest

from medra.settings import Settings
from medra.steps import validate
from medra.tools.registry import CALLING, Calling
from medra.wake.admit import NEEDS, admit
from medra.wake.propose import propose_tools
from medra.wake.routines import RoutineBook
from medra.wake.templates import SLOT_TYPES, SlotSpec, Template, TemplateError, Templates, check_value, fill, ideas, newer, sample, words_for

SHIPPED = Path(__file__).resolve().parents[1] / "routines"

# Each slot type: its spec, values it keeps (as given, or what they become) and values it refuses.
TABLE: dict[str, tuple[dict, list, list]] = {
    "device": ({"domain": ["light"]}, ["light.bedroom"], ["switch.plug", "bedroom", "light.", 3, "light.Bedroom"]),
    "place": ({}, ["Gimnasio", "  Casa "], ["", "   ", "x" * 81, "Casa\nB", "{{trigger.place}}"]),
    "app": ({}, ["com.google.android.apps.maps", "org.example.app"], ["maps", "com.", "", 4, "com.{{x}}.app"]),
    "contact": ({}, ["Laura", "laura@example.com"], ["", "a\nb", "x" * 201, "${other}"]),
    "calendar": ({}, ["Clases"], ["", "x" * 81]),
    "wifi": ({}, ["Casa"], ["", "x" * 33]),
    "bluetooth": ({}, ["Coche"], ["", "x" * 81]),
    "time": ({}, ["07:00", "23:59"], ["7:00", "24:00", "", 700]),
    "minutes": ({"min": 1, "max": 120}, [1, 30, 120], [0, 121, "30", True, 1.5]),
    "text": ({"max_chars": 10}, ["Hola", "{{read.x}}"], ["", "x" * 11, "${name}", 3]),
    "filled_app": ({}, ["home:day", "new:Tu semana", "tu-dia"], ["", "new:", "new:" + "x" * 61, 3]),
}


def settings_of(tmp_path, **kw) -> Settings:
    return Settings(agents_dir=tmp_path / "agents", wake_dir=tmp_path / "wakes", **kw)


def test_the_table_covers_every_slot_type():
    assert set(TABLE) == set(SLOT_TYPES)
    for row in SLOT_TYPES.values():
        assert row.picker and all(n in NEEDS for n in row.needs)


@pytest.mark.parametrize("kind", sorted(TABLE))
def test_each_slot_type_keeps_good_values_and_refuses_the_rest(kind):
    args, good, bad = TABLE[kind]
    spec = SlotSpec(type=kind, **args)
    for value in good:
        kept = check_value(spec, value)
        assert kept == (value.strip() if isinstance(value, str) else value)
    for value in bad:
        with pytest.raises(ValueError):
            check_value(spec, value)
    # Its sample passes its own check: what `ideas` reads a template with is a value of the shape.
    check_value(spec, SLOT_TYPES[kind].sample(spec))


def test_a_slot_takes_only_what_its_type_takes():
    with pytest.raises(ValueError):
        SlotSpec(type="time", domain=["light"])
    with pytest.raises(ValueError):
        SlotSpec(type="device")
    with pytest.raises(ValueError):
        SlotSpec(type="colour")


def test_a_device_is_checked_against_home_assistant_when_it_is_known():
    spec = SlotSpec(type="device", domain=["sensor"], device_class="humidity")
    known = {"device": [{"entity_id": "sensor.living", "device_class": "humidity"}, {"entity_id": "sensor.out", "device_class": "temperature"}]}
    assert check_value(spec, "sensor.living", known) == "sensor.living"
    with pytest.raises(ValueError, match="does not measure"):
        check_value(spec, "sensor.out", known)
    with pytest.raises(ValueError, match="not in your Home Assistant"):
        check_value(spec, "sensor.attic", known)
    # A place must be one of the person's places when Medra knows them.
    with pytest.raises(ValueError):
        check_value(SlotSpec(type="place"), "Luna", {"place": ["Casa", "Gimnasio"]})
    assert check_value(SlotSpec(type="place"), "gimnasio", {"place": ["Casa", "Gimnasio"]}) == "gimnasio"


def shipped() -> list[Template]:
    return Templates(Settings()).every()


def test_every_shipped_template_makes_a_valid_routine_and_needs_only_known_needs():
    s = Settings()
    found = shipped()
    assert len(found) >= 10 and len({t.id for t in found}) == len(found)
    typed = {p.stem for p in SHIPPED.glob("*.json") if "version" in json.loads(p.read_text())}
    assert typed == {t.id for t in found}, "a template file that does not read as a template"
    used_types = set()
    for t in found:
        routine = sample(t, s)
        validate(routine, s)
        assert admit(routine, lambda need: True) == [], t.id
        used_types |= {spec.type for spec in t.slots.values()}
        # Its words in Spanish, through routines.words: the name, the about and every slot's label.
        es = words_for(t, s, "es")
        assert es["name"] != t.name and es["about"] != t.about, t.id
        assert all(es["slots"][n] != (spec.label or n) or spec.label == "App" for n, spec in t.slots.items()), t.id
        # Generic: no personal data in a template.
        assert "jose" not in json.dumps(t.model_dump()).casefold()
    # Every case from PLATFORM.md the first templates name is one of the twenty.
    assert all(1 <= c <= 20 for t in found for c in t.cases)
    assert {"device", "place", "app", "calendar", "bluetooth", "time", "text"} <= used_types


def test_fill_checks_each_value_by_its_type_and_takes_defaults_in_the_language():
    s = Settings()
    t = Templates(s).get("pill_reminder")
    body, ref = fill(t, {"time": "08:30"}, s, "es")
    assert body["name"] == "Un recordatorio diario con Hecho"
    assert body["when"][0]["schedule"] == {"kind": "day", "at": "08:30"}
    assert body["steps"][0]["args"]["text"] == "Hora de la pastilla."
    assert body["steps"][0]["args"]["buttons"] == [{"label": "Hecho", "does": "done"}]
    assert ref.id == "pill_reminder" and ref.version == t.version and ref.values == {"time": "08:30"}
    with pytest.raises(TemplateError, match="time"):
        fill(t, {"time": "8:30"}, s, "es")
    with pytest.raises(TemplateError, match="colour"):
        fill(t, {"colour": "red"}, s, "es")
    # A slot with no value and no default is named.
    with pytest.raises(TemplateError, match="app"):
        fill(Templates(s).get("app_at_time"), {"time": "22:00"}, s, "es")
    # A template that calls Home Assistant needs where it is, which only the server gives.
    lights = Templates(s).get("last_one_out")
    with pytest.raises(TemplateError, match="home_assistant_url"):
        fill(lights, {"lights": "light.hall"}, s)
    body, _ = fill(lights, {"lights": "light.hall"}, s, None, None, {"home_assistant_url": "http://ha.local:8123"})
    assert body["steps"][0]["args"]["url"] == "http://ha.local:8123/api/services/light/turn_off"


def test_ideas_come_works_now_then_one_connection_away_with_what_it_unlocks():
    s = Settings()
    has = {"calendar", "post_notifications"}
    rows = ideas(Templates(s), lambda need: need in has, s, "es")
    states = [r["state"] for r in rows]
    assert states == sorted(states, key=["works", "one_away", "more", "broken"].index)
    by_id = {r["id"]: r for r in rows}
    assert by_id["pill_reminder"]["state"] == "works" and by_id["pill_reminder"]["missing"] == []
    quiet = by_id["class_quiet"]
    assert quiet["state"] == "one_away" and quiet["missing"] == ["dnd_access"]
    assert quiet["unlocks"]["where"] == "android_dnd" and {"class_quiet", "call_quiet", "charging_night"} <= set(quiet["unlocks"]["ideas"])
    assert quiet["missing_said"][0]["text"] == "Medra necesita acceso a No molestar"
    assert by_id["car_maps"]["state"] == "one_away"  # nearby devices only: notifications are on
    # The Despertador is listed by its idea and set up where it says.
    assert by_id["despertador"]["opens"] == "alarm_clock" and by_id["despertador"]["name"] == "Despertar con la luz y la tele"
    assert all(r["state"] == "works" for r in ideas(Templates(s), lambda need: True, s, "es") if r["state"] != "broken")


def test_a_routine_keeps_its_template_and_a_newer_version_is_offered_not_applied(tmp_path):
    folder = tmp_path / "templates"
    folder.mkdir()
    shutil.copy(SHIPPED / "pill_reminder.json", folder / "pill_reminder.json")
    s = settings_of(tmp_path)
    s.routines.templates.dir = folder
    templates = Templates(s)
    book = RoutineBook(s)
    from medra.wake.routines import change_of

    body, ref = fill(templates.get("pill_reminder"), {"time": "09:30"}, s, "en")
    made = book.create("general", change_of({**body, "paused": True}), template=ref)
    kept = book.get("general", made.id)
    assert kept.template == ref and kept.paused and newer(kept.template, templates) is None
    raw = json.loads((folder / "pill_reminder.json").read_text())
    raw["version"] = 2
    raw["slots"]["text"]["default"] = "Pill time."
    (folder / "pill_reminder.json").write_text(json.dumps(raw))
    assert newer(book.get("general", made.id).template, templates) == 2
    # Nothing changed by itself: the routine is its own copy.
    assert book.get("general", made.id).steps[0].args["text"] == "Time for your pill."


def run_tool(entries, name, args, agent="general"):
    tool = next(e for e in entries if e.tool.name == name)
    token = CALLING.set(Calling(agent=SimpleNamespace(id=agent), language="es"))
    try:
        return asyncio.run(tool.run(args))
    finally:
        CALLING.reset(token)


def test_from_words_the_agent_fills_a_template_or_writes_the_plan(tmp_path):
    s = settings_of(tmp_path)
    book = RoutineBook(s)
    entries = propose_tools(book, Templates(s))
    listed = json.loads(run_tool(entries, "routine_ideas", {}))
    assert any(i["id"] == "car_maps" and i["slots"] for i in listed["ideas"])
    said = json.loads(run_tool(entries, "routine_propose", {"template": "car_maps", "values": {"car": "Coche", "after": "18:00"}}))
    routine = book.get("general", said["proposed"])
    assert routine.proposed and routine.paused and routine.template.id == "car_maps"
    assert routine.when[0].match == {"bluetooth": "Coche"} and routine.only_if.all[0].value == ["18:00", "23:59"]
    # A value that does not pass its slot's check is refused, and nothing is kept.
    refused = run_tool(entries, "routine_propose", {"template": "car_maps", "values": {"car": "Coche", "app": "maps"}})
    assert "Not proposed" in refused and len(book.of("general")) == 1
    # When no template fits, the plan is written from the tables, the same way.
    plan = {"name": "Silencio", "when": [{"kind": "time", "schedule": {"kind": "day", "at": "23:00"}}], "steps": [{"kind": "phone", "action": "dnd", "args": {"on": True}}]}
    said = json.loads(run_tool(entries, "routine_propose", plan))
    assert book.get("general", said["proposed"]).template is None and len(book.of("general")) == 2


def test_the_ideas_and_a_routine_from_a_template_over_http(tmp_path):
    from fastapi.testclient import TestClient

    from medra.server import create_app
    from tests.test_wake import server_settings

    with TestClient(create_app(server_settings(tmp_path))) as client:
        listed = client.get("/routines/ideas", params={"lang": "es"}).json()
        rows = listed["ideas"]
        assert {r["id"] for r in rows} >= {t.id for t in shipped()} | {"despertador"}
        assert listed["places"] == []
        made = client.post("/routines/from-template", params={"lang": "es"}, json={"template": "pill_reminder", "values": {"time": "09:15"}})
        assert made.status_code == 200, made.text
        routine = made.json()
        assert routine["paused"] and not routine["proposed"] and routine["template"]["id"] == "pill_reminder"
        assert routine["name"] == "Un recordatorio diario con Hecho" and routine["template_newer"] is None
        assert routine["data"] == [{"token": "{{trigger.slot}}", "title": "hora prevista", "from": "trigger"}]
        wrong = client.post("/routines/from-template", json={"template": "pill_reminder", "values": {"time": "nine"}})
        assert wrong.status_code == 400 and "time" in wrong.json()["detail"]
        assert client.get("/routines/repeats").json() == {"shadow": True, "rows": []}


def test_the_data_a_text_may_use_is_named_for_the_card_and_the_ideas():
    """The "+ dato" chip lists what a text may use by name, from the triggers and the read steps; the ideas carry it with
    each slot's bounds, so the phone never shows a brace or an id."""
    from datetime import datetime

    from medra.wake.plan import data_fields
    from medra.wake.routines import Routine, RoutineChange

    s = Settings()
    rows = {r["id"]: r for r in ideas(Templates(s), lambda need: True, s, "es")}
    assert {"token": "{{trigger.place}}", "title": "lugar", "from": "trigger"} in rows["arrive_open_app"]["data"]
    assert all("{{" not in d["title"] for r in rows.values() for d in r.get("data", []))
    texts = [slot for r in rows.values() for slot in r.get("slots", []) if slot["type"] == "text"]
    assert texts and all(slot["max_chars"] >= 1 for slot in texts)
    body = {
        "name": "Lluvia",
        "when": [{"kind": "calendar", "match": {"calendar": "Clases"}, "held": True}],
        "steps": [{"kind": "read", "fact": "weather", "args": {"day": "today"}, "keep": "tiempo"}, {"kind": "phone", "action": "notice", "args": {"text": "Hola"}}],
    }
    now = datetime.now().astimezone()
    routine = Routine(id="r", agent="general", conversation="c", created=now, since=now, **RoutineChange.model_validate(body).model_dump(exclude_none=True))
    said = data_fields(routine, s, "es")
    tokens = [d["token"] for d in said]
    assert "{{trigger.ends}}" in tokens and "{{read.tiempo.rain_chance}}" in tokens and len(tokens) == len(set(tokens))
    assert next(d for d in said if d["token"] == "{{read.tiempo.rain_chance}}")["title"] == "probabilidad de lluvia"


def test_the_card_shows_a_value_in_a_text_by_its_name_never_its_braces():
    """A notice made with "+ dato" keeps `{{trigger.ends}}`; the card's step line shows "[hora de fin]", as the phone's field
    does, and a brace the routine's fields do not name stays as written."""
    from datetime import datetime

    from medra.wake.plan import plan_of, shown_tokens
    from medra.wake.routines import Routine, RoutineChange

    s = Settings()
    body = {
        "name": "Clase",
        "when": [{"kind": "calendar", "match": {"calendar": "Clases"}, "held": True}],
        "steps": [{"kind": "phone", "action": "notice", "args": {"text": "Hasta las {{trigger.ends}} {{otro}}"}}],
    }
    now = datetime.now().astimezone()
    routine = Routine(id="r", agent="general", conversation="c", created=now, since=now, **RoutineChange.model_validate(body).model_dump(exclude_none=True))
    plan = plan_of(routine, {}, lambda e, a: "", lambda c: None, [], 80, s, "es")
    line = next(r for r in plan["rows"] if r.get("phase") == "steps")
    said = next(v for v in line.values() if isinstance(v, str) and "Hasta las" in v)
    assert "[hora de fin]" in said and "{{trigger.ends}}" not in said and "{{otro}}" in said
    assert shown_tokens("a {{x}}", [{"token": "{{x}}", "title": "equis"}]) == "a [equis]"


def test_a_run_and_the_phone_plan_show_a_value_by_its_name():
    """The runs on the card and the copy the phone runs from say "[hora de fin]", like the card: never a token."""
    from datetime import datetime

    from medra.wake.phone_plan import _step_copy
    from medra.wake.plan import data_fields, worded
    from medra.wake.routines import Routine, RoutineChange

    s = Settings()
    body = {
        "name": "Clase",
        "when": [{"kind": "calendar", "match": {"calendar": "Clases"}, "held": True}],
        "steps": [{"kind": "phone", "action": "notice", "args": {"text": "Hasta las {{trigger.ends}}"}}],
    }
    now = datetime.now().astimezone()
    routine = Routine(id="r", agent="general", conversation="c", created=now, since=now, **RoutineChange.model_validate(body).model_dump(exclude_none=True))
    fields = data_fields(routine, s, "es")
    run = {"steps": [{"phase": "steps", "index": 0, "tool": None, "line": "Aviso: «Hasta las {{trigger.ends}}»"}, {"phase": "gone", "index": 3, "line": "{{trigger.ends}}"}]}
    lines = [r["line"] for r in worded(run, routine, lambda step: "Aviso: «Hasta las {{trigger.ends}}»", fields)["steps"]]
    assert lines == ["Aviso: «Hasta las [hora de fin]»", "[hora de fin]"]
    copy = _step_copy(routine.steps[0], s, "es", fields)
    assert "[hora de fin]" in copy["line"] and copy["args"]["text"] == "Hasta las {{trigger.ends}}"
