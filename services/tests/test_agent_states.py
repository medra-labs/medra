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
        ask = json.loads(events[-1]["text"])
        client.post("/approve", json={"id": ask["id"], "allow": True})
        until(client, conversation, "done")
        assert general(client)["waiting"] is False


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
