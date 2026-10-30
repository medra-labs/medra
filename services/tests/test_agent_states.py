"""The state of each agent on the list (harness/agents.py, AgentBook.heard): working while a run of it goes on, waiting
while that run waits for the person's answer, and failed when its last run ended in an error, until one ends well."""

import json

from fastapi.testclient import TestClient

from medra.harness.agents import AgentBook
from medra.providers.base import ToolCall
from medra.server import create_app
from tests.test_runs import Gated, settings, until


def general(client) -> dict:
    return next(a for a in client.get("/agents").json() if a["id"] == "general")


def test_waiting_for_the_person_shows_until_the_question_is_answered(tmp_path):
    provider = Gated(ToolCall("1", "notes_add", json.dumps({"name": "Compra", "text": "leche"})), "Apuntado.")
    provider.gate.set()
    with TestClient(create_app(settings(tmp_path), provider_of=lambda s, name: provider)) as client:
        assert general(client)["waiting"] is False and general(client)["failed"] is False
        conversation = client.post("/runs", json={"message": "apunta leche"}).json()["conversation"]
        events = until(client, conversation, "ask")
        assert general(client)["waiting"] is True and general(client)["working"] is True
        assert general(client)["at"] == conversation
        ask = json.loads(events[-1]["text"])
        client.post("/approve", json={"id": ask["id"], "allow": True})
        until(client, conversation, "done")
        assert general(client)["waiting"] is False and general(client)["at"] is None


def test_a_failed_run_marks_the_agent_until_one_ends_well(tmp_path):
    s = settings(tmp_path)
    book = AgentBook(s)
    book.heard("c1", {"type": "message", "agent": "general", "text": "hola"})
    book.heard("c1", {"type": "ask", "text": json.dumps({"id": "q1"})})
    assert book.is_waiting("general")
    book.heard("c1", {"type": "error", "text": "x"})
    assert not book.is_waiting("general") and "general" in book._failed
    book.heard("c1", {"type": "message", "agent": "general", "text": "otra"})
    book.heard("c1", {"type": "done", "text": "bien"})
    assert "general" not in book._failed
    # A conversation the book never saw start says nothing of anyone.
    book.heard("c9", {"type": "error", "text": "x"})
    assert book._failed == set()


def test_an_agent_is_at_the_conversation_where_it_waits_not_its_newest(tmp_path):
    """Polish 2026-10-29: Open apps pictured Medra, waiting in "Hazme una app", with "Qué tiempo hace", its newest
    conversation. The list says where the agent is: where it waits first, else where it works now, and nowhere at rest."""
    book = AgentBook(settings(tmp_path))
    assert book.at("general") is None
    book.started("general")
    book.heard("app", {"type": "message", "agent": "general", "text": "hazme una app"})
    assert book.at("general") == "app"
    book.heard("app", {"type": "ask", "text": json.dumps({"id": "q1"})})
    book.started("general")
    book.heard("weather", {"type": "message", "agent": "general", "text": "qué tiempo hace"})
    book.heard("weather", {"type": "delta", "text": "Nublado"})
    assert book.at("general") == "app"
    book.heard("app", {"type": "answered", "text": json.dumps({"id": "q1"})})
    book.heard("app", {"type": "done", "text": "Hecha."})
    book.finished("general")
    book.heard("weather", {"type": "delta", "text": " y fresco"})
    assert book.at("general") == "weather"
    book.finished("general")
    assert book.at("general") is None
