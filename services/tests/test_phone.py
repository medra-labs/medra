"""Acting on the phone through intents (medra/tools/phone.py): every kind of action, over one table, has its tool, its
permission, its question in the person's words, what it sends to the phone and what the model is told of the phone's answer."""

import asyncio
import json

import pytest

from medra.harness.agents import load_templates
from medra.harness.approvals import Approvals
from medra.harness.asking import NOBODY
from medra.harness.loop import question_for
from medra.harness.manifest import Permission, Runs, tool_meta
from medra.settings import Settings
from medra.tools import phone
from medra.tools.registry import CALLING, Calling, Invalid, decide_entry

# kind: (tool, arguments a model would send, the Spanish question, the permission the general agent gets, the line the phone shows)
TABLE = {
    "open_app": ("phone_open_app", {"name": "WhatsApp"}, "Medra quiere abrir WhatsApp", Permission.ALLOW, "Abrir WhatsApp"),
    "alarm": ("phone_alarm", {"hour": 7, "minute": 0, "label": "Gimnasio"}, "Medra quiere poner una alarma a las 7:00 «Gimnasio»", Permission.ASK, "Poner una alarma a las 7:00 «Gimnasio»"),
    "timer": ("phone_timer", {"seconds": 600}, "Medra quiere poner un temporizador de 10 min", Permission.ASK, "Poner un temporizador de 10 min"),
    "event": ("phone_event", {"title": "Dentista", "start": "2026-10-24T18:00", "end": "2026-10-24T19:00", "location": "Rúa Urzaiz 5, Vigo"}, "Medra quiere añadir «Dentista» a tu calendario el 24/10/2026 a las 18:00", Permission.ASK, "Añadir «Dentista» a tu calendario el 24/10/2026 a las 18:00"),
    "map": ("phone_map", {"place": "Praza de España, Vigo", "directions": True, "mode": "walking"}, "Medra quiere enseñarte cómo llegar a Praza de España, Vigo", Permission.ASK, "Enseñarte cómo llegar a Praza de España, Vigo"),
    "share": ("phone_share", {"text": "Nos vemos a las 8 en la plaza"}, "Medra quiere compartir un texto", Permission.ASK, "Compartir un texto"),
    "dial": ("phone_dial", {"number": "+34 600 123 456"}, "Medra quiere marcar el +34 600 123 456", Permission.ASK, "Marcar el +34 600 123 456"),
    "email": ("phone_email", {"to": ["ana@example.org"], "subject": "La cena", "body": "¿Te va el viernes?"}, "Medra quiere escribir un correo a ana@example.org", Permission.ASK, "Escribir un correo a ana@example.org"),
    "sms": ("phone_sms", {"to": "600123456", "body": "Llego en 10 minutos"}, "Medra quiere escribir un SMS a 600123456", Permission.ASK, "Escribir un SMS a 600123456"),
    "url": ("phone_open_url", {"url": "https://www.vitrasa.es/horarios"}, "Medra quiere abrir vitrasa.es", Permission.ASK, "Abrir vitrasa.es"),
    "home_find": ("phone_home_find", {"query": "spotify"}, "Medra quiere mirar qué se puede poner en tu inicio", Permission.ALLOW, "Mirar qué se puede poner en tu inicio"),
    "home_place": ("phone_home_place", {"addon": "piece:counter", "params": {"name": "Agua"}}, "Medra quiere añadir Agua a tu inicio", Permission.ASK, "Añadir Agua a tu inicio"),
    "home_move": ("phone_home_move", {"name": "Agua", "page": 2}, "Medra quiere mover «Agua» en tu inicio", Permission.ASK, "Mover «Agua» en tu inicio"),
    "home_remove": ("phone_home_remove", {"name": "Agua"}, "Medra quiere quitar «Agua» de tu inicio", Permission.ASK, "Quitar «Agua» de tu inicio"),
    "settings": ("phone_settings", {"page": "wifi"}, "Medra quiere abrir los ajustes de wifi", Permission.ASK, "Abrir los ajustes de wifi"),
}


@pytest.fixture
def tools():
    return {e.tool.name: e for e in phone.phone_tools(Settings())}


def test_the_table_holds_every_kind_the_phone_knows():
    assert {a.kind for a in phone.actions(Settings())} == set(TABLE)


@pytest.mark.parametrize("kind", list(TABLE))
def test_every_action_is_a_phone_tool_with_its_permission_and_its_question(tools, kind):
    name, args, question, permission, _ = TABLE[kind]
    entry = tools[name]
    assert tool_meta(entry.tool).runs is Runs.PHONE
    general = load_templates()["general"]
    assert name in general.tools, f"the general agent does not have {name}"
    assert decide_entry(general, entry, args) is permission
    title, detail = question_for(entry, json.dumps(args), Settings(), "es", "Medra")
    assert title == question
    english, _ = question_for(entry, json.dumps(args), Settings(), "en", "Medra")
    assert english.startswith("Medra wants to ") and "{" not in english


@pytest.mark.parametrize("kind", list(TABLE))
def test_every_action_goes_to_the_phone_and_says_what_really_showed(tools, kind, monkeypatch):
    name, args, _, _, line = TABLE[kind]
    sent = []

    def answering(answer):
        async def ask(kind_, body, seconds, holding=None):
            sent.append((kind_, body))
            return answer

        return ask

    def run(answer):
        monkeypatch.setattr(phone, "ask", answering(answer))
        token = CALLING.set(Calling(None, True, "es"))
        try:
            return asyncio.run(tools[name].run(args))
        finally:
            CALLING.reset(token)

    if kind == "home_find":  # a read: it gives back what the phone has, not "shown on screen"
        listing = run({"done": True, "result": {"addons": [{"id": "piece:counter", "name": "Counter", "takes": "name (optional)", "options": []}, {"id": "widget", "name": "Widget of another app", "takes": "app", "options": ["Spotify: Player (4x2)"]}], "onHome": ["Agua"]}})
        assert sent[-1][1]["action"] == kind and sent[-1][1]["params"] == args and sent[-1][1]["title"] == line
        assert "- piece:counter: Counter. Takes: name (optional)." in listing and "Offered now: Spotify: Player (4x2)" in listing and "Agua" in listing
        return
    done = run({"done": True, "app": "Reloj"})
    assert sent[-1][0] == "phone"
    assert sent[-1][1]["action"] == kind and sent[-1][1]["params"] == args and sent[-1][1]["title"] == line
    assert done.startswith("Done on the phone") and "Reloj" in done
    # The phone found no app for it: the model hears that nothing happened, never that it is done.
    nothing = run({"done": False, "why": "no_app"})
    assert "nothing happened" in nothing and not nothing.startswith("Done")
    assert "did not happen" in run({"done": False, "why": "not_shown"})
    assert "Do not say it is done" in run(None)
    assert "No phone" in run(NOBODY)


def test_an_action_the_person_finishes_tells_the_model_it_is_not_sent_yet(tools, monkeypatch):
    async def ask(kind, body, seconds, holding=None):
        return {"done": True, "app": "Gmail"}

    monkeypatch.setattr(phone, "ask", ask)
    told = asyncio.run(tools["phone_email"].run(TABLE["email"][1]))
    assert "nothing is saved or sent until they do" in told


def test_an_app_name_the_phone_does_not_find_says_the_closest_ones(tools, monkeypatch):
    async def ask(kind, body, seconds, holding=None):
        return {"done": False, "why": "several", "name": "Google", "candidates": ["Google", "Google Maps"]}

    monkeypatch.setattr(phone, "ask", ask)
    told = asyncio.run(tools["phone_open_app"].run({"name": "Google"}))
    assert "Google, Google Maps" in told and "Ask which one" in told


def test_a_repeating_alarm_says_its_days():
    _, detail = question_for(phone.phone_tools(Settings())[1], json.dumps({"hour": 7, "minute": 30, "days": [1, 2, 3, 4, 5]}), Settings(), "es", "Medra")
    assert detail == "cada lun, mar, mié, jue, vie"


@pytest.mark.parametrize(
    ("name", "args"),
    [
        ("phone_open_url", {"url": "https://"}),
        ("phone_event", {"title": "Cena", "start": "mañana"}),
        ("phone_event", {"title": "Cena", "start": "2026-10-24T21:00", "end": "2026-10-24T20:00"}),
        ("phone_event", {"title": "Cena", "start": "2026-10-24", "end": "2026-10-24T20:00"}),
    ],
)
def test_a_call_that_cannot_work_goes_back_to_the_model_before_the_person_is_asked(tools, name, args):
    with pytest.raises(Invalid):
        question_for(tools[name], json.dumps(args), Settings(), "es", "Medra")


def test_a_dial_never_calls(tools):
    """Only ACTION_DIAL: the description says the person calls, and the question says so too."""
    entry = tools["phone_dial"]
    assert "never calls" in entry.tool.description
    _, detail = question_for(entry, json.dumps({"number": "600123456"}), Settings(), "es", "Medra")
    assert "llamas tú" in detail


def test_turned_off_there_are_no_phone_tools():
    s = Settings()
    s = s.model_copy(update={"phone_actions": s.phone_actions.model_copy(update={"enabled": False})})
    assert phone.phone_tools(s) == []


def test_the_phone_can_ask_whether_an_action_still_waits():
    async def go():
        approvals = Approvals()
        waiting = asyncio.create_task(approvals.wait_answer("ask_1", 5))
        await asyncio.sleep(0)
        before = approvals.waits("ask_1")
        approvals.answer("ask_1", {"done": True})
        await waiting
        return before, approvals.waits("ask_1")

    assert asyncio.run(go()) == (True, False)


def test_what_the_phone_could_not_place_is_said_plainly(tools, monkeypatch):
    def reply(answer, tool="phone_home_place", args=None):
        async def ask(kind, body, seconds, holding=None):
            return answer

        monkeypatch.setattr(phone, "ask", ask)
        return asyncio.run(tools[tool].run(args or {"addon": "widget", "params": {"app": "Spotify"}}))

    assert "Nothing matches" in reply({"done": False, "why": "no_match", "name": "Spotify", "candidates": ["Player"]})
    assert "Several match" in reply({"done": False, "why": "several", "name": "Spotify", "candidates": ["Player", "Queue"]})
    assert "did not finish it" in reply({"done": False, "why": "cancelled"})
    assert "no free place" in reply({"done": False, "why": "no_room", "error": "no free place on page 2"}, "phone_home_move", {"name": "Agua", "page": 2})
    assert "refused the call: a note needs its words" in reply({"done": False, "why": "invalid", "error": "a note needs its words"}, args={"addon": "piece:text"})


def test_the_question_says_what_is_added_from_what_the_call_carries(tools):
    from medra.settings import Settings

    said = phone.home_place_said
    assert said(Settings(), {"addon": "image", "params": {"url": "https://i.example.org/a.jpg", "name": "Kirby"}}, "en").fields["detail"] == "Kirby"
    assert said(Settings(), {"addon": "image", "params": {"url": "https://i.example.org/a.jpg"}}, "en").fields["detail"] == "i.example.org"
    assert said(Settings(), {"addon": "widget", "params": {"app": "Spotify", "widget": "Player"}}, "en").fields["detail"] == "Spotify / Player"
    assert said(Settings(), {"addon": "piece:clock"}, "en").what == "phone_home_place"
