"""Incognito conversations keep nothing (medra/incognito.py): no notes written, no mark of which notes were read, no last
words on the agent's card, no title, never listed, and gone once the phone closes them or the server starts again."""

import json

from fastapi.testclient import TestClient

from medra.harness.manifest import AgentManifest
from medra.incognito import with_incognito
from medra.providers.base import ToolCall
from medra.server import create_app
from medra.settings import Settings
from tests.test_runs import Gated, read, settings, until


def test_an_incognito_agent_has_no_tool_that_writes_what_medra_keeps():
    s = Settings()
    agent = AgentManifest(id="general", name="Medra", icon="sparkles", role="", description="", instructions="Be kind.", model="default", tools=["notes_list", "notes_read", "notes_add", "skill_write", "weather_forecast"])
    secret = with_incognito(agent, s)
    assert secret.tools == ["notes_list", "notes_read", "weather_forecast"]
    assert secret.instructions.startswith("Be kind.") and secret.instructions.endswith(s.incognito.instruction)


def test_an_incognito_conversation_keeps_nothing_and_goes_when_closed(tmp_path):
    (tmp_path / "notes").mkdir()
    (tmp_path / "notes" / "Gimnasio.md").write_text("- Por la tarde\n")
    provider = Gated(ToolCall("1", "notes_read", json.dumps({"name": "Gimnasio"})), "Entrenas por la tarde.", "De nada.")
    provider.gate.set()
    with TestClient(create_app(settings(tmp_path), provider_of=lambda s, name: provider)) as client:
        started = client.post("/runs", json={"message": "¿cuándo entreno?", "incognito": True}).json()
        conversation = started["conversation"]
        assert started["incognito"] is True
        until(client, conversation, "done")
        # The model was not offered the tool that writes notes, and was told the conversation keeps nothing.
        system = provider.calls[0][0]["content"]
        assert "incognito" in system
        # Nothing of it is listed, titled, or left on the agent's card; the note does not say who read it.
        assert all(c["id"] != conversation for c in client.get("/conversations").json()["conversations"])
        assert not (tmp_path / "conversations" / conversation / "title.json").exists()
        general = next(a for a in client.get("/agents").json() if a["id"] == "general")
        assert general["said"] is None
        memory = client.get("/memory/notes/Gimnasio")
        assert memory.status_code == 200 and "general" not in json.dumps(memory.json())
        # Its next turn is incognito too, without saying so again.
        again = client.post("/runs", json={"message": "gracias", "conversation": conversation}).json()
        assert again["incognito"] is True
        # The phone closes it: it is deleted.
        until(client, conversation, "done")
        assert client.delete(f"/conversations/{conversation}").json() == {"ok": True}
        assert not (tmp_path / "conversations" / conversation).exists()
        # The same reading in a conversation that is not incognito leaves its mark.
        provider.answers += [ToolCall("2", "notes_read", json.dumps({"name": "Gimnasio"})), "Por la tarde."]
        plain = client.post("/runs", json={"message": "¿cuándo entreno?"}).json()["conversation"]
        until(client, plain, "done")
        assert "general" in json.dumps(client.get("/memory/notes/Gimnasio").json())


def test_only_an_incognito_conversation_is_deleted_and_only_a_new_one_becomes_one(tmp_path):
    provider = Gated("Hola.", "Otra vez.")
    provider.gate.set()
    with TestClient(create_app(settings(tmp_path), provider_of=lambda s, name: provider)) as client:
        conversation = client.post("/runs", json={"message": "hola"}).json()["conversation"]
        until(client, conversation, "done")
        assert client.delete(f"/conversations/{conversation}").status_code == 409
        assert client.post("/runs", json={"message": "sigue", "conversation": conversation, "incognito": True}).status_code == 409
        assert read(client, conversation)


def test_incognito_can_be_turned_off(tmp_path):
    provider = Gated("Hola.")
    provider.gate.set()
    s = settings(tmp_path).model_copy(update={"incognito": Settings().incognito.model_copy(update={"enabled": False})})
    with TestClient(create_app(s, provider_of=lambda s, name: provider)) as client:
        assert client.post("/runs", json={"message": "hola", "incognito": True}).status_code == 403


def test_an_incognito_conversation_left_behind_is_deleted_at_the_next_start(tmp_path):
    left = tmp_path / "conversations" / "c1x"
    left.mkdir(parents=True)
    (left / "events.jsonl").write_text(json.dumps({"seq": 1, "type": "message", "text": "hola", "run": "r1"}) + "\n")
    (left / "incognito").touch()
    kept = tmp_path / "conversations" / "c2x"
    kept.mkdir(parents=True)
    (kept / "events.jsonl").write_text(json.dumps({"seq": 1, "type": "message", "text": "hola", "run": "r1"}) + "\n")
    with TestClient(create_app(settings(tmp_path), provider_of=lambda s, name: Gated())):
        assert not left.exists() and kept.exists()
