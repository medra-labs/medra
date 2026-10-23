"""What an empty conversation offers to ask (medra/examples.py): first what the person has, then the general examples,
in the language the phone asks in, and never more than `examples.shown`."""

from fastapi.testclient import TestClient

from medra.examples import examples
from medra.server import create_app
from medra.settings import Settings
from tests.test_person_words import english_words
from tests.test_runs import settings

AGENTS = [
    {"id": "general", "name": "Medra", "icon": "sparkles", "role": "Agente general", "hired": True, "state": "active"},
    {"id": "planner", "name": "Planner", "icon": "calendar", "role": "Organiza tu semana.", "hired": True, "state": "active"},
    {"id": "study", "name": "Study", "icon": "book", "role": "Te ayuda a estudiar", "hired": False, "state": "active"},
]
APPS = [{"id": "agua", "name": "Agua", "icon": "droplet", "state": "active"}, {"id": "pasos", "name": "Pasos", "icon": "footprints", "state": "active"}, {"id": "x", "name": "Vieja", "icon": "x", "state": "paused"}]
CONNECTIONS = [{"name": "cal", "title": "Google Calendar", "state": "connected", "enabled": True}, {"name": "gh", "title": "GitHub", "state": "failed"}]


def test_what_the_person_has_comes_first_then_the_general_ones():
    shown = examples(Settings(), "general", AGENTS, APPS, CONNECTIONS, "es-ES")
    assert [e["kind"] for e in shown] == ["app", "app", "connection", "agent"]
    assert shown[0] == {"text": "¿Cómo voy en Agua?", "icon": "droplet", "kind": "app"}
    assert shown[2]["text"] == "¿Qué hay de nuevo en Google Calendar?"
    # The agent of the conversation is not offered to itself, and one that is not the person's is not offered at all.
    assert shown[3]["text"] == "Pide a Planner que me ayude: organiza tu semana"


def test_with_nothing_of_their_own_the_person_gets_the_general_examples_in_their_language():
    shown = examples(Settings(), "general", AGENTS[:1], [], [], "es")
    assert len(shown) == Settings().examples.shown and {e["kind"] for e in shown} == {"general"}
    assert all(not english_words(e["text"]) for e in shown)
    assert examples(Settings(), "general", [], [], [], "en")[0]["text"] == "Make me an app to track the water I drink"


def test_how_many_and_whether_they_show_are_settings():
    few = Settings().examples.model_copy(update={"shown": 2, "most_apps": 0})
    assert [e["kind"] for e in examples(Settings(examples=few), "general", AGENTS, APPS, CONNECTIONS, "es")] == ["connection", "agent"]
    off = Settings().examples.model_copy(update={"enabled": False})
    assert examples(Settings(examples=off), "general", AGENTS, APPS, CONNECTIONS, "es") == []


def test_the_phone_asks_for_them_for_one_agent(tmp_path):
    with TestClient(create_app(settings(tmp_path))) as client:
        shown = client.get("/examples", params={"agent": "general", "lang": "es-ES"}).json()["examples"]
        assert shown and all(e["text"] and e["icon"] for e in shown)
        assert not any(english_words(e["text"]) for e in shown)
