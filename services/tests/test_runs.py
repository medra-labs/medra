"""Turns that run on the server: they go on with nobody watching, a client that comes back catches up once, a question
waits for the person, and only a stop request stops them."""

import asyncio
import json
import threading
import time

from fastapi.testclient import TestClient

from medra.providers.base import ToolCall
from medra.server import create_app
from medra.settings import Settings


def settings(tmp_path, **kw) -> Settings:
    return Settings(
        apps_dir=tmp_path / "apps",
        notes_dir=tmp_path / "notes",
        agents_dir=tmp_path / "agents",
        conversations_dir=tmp_path / "conversations",
        check_enabled=False,
        run_ping_seconds=0.2,
        **kw,
    )


class Gated:
    """A provider that writes its answers in pieces and waits at [gate] before the second half of the first answer, until
    the test opens it. A ToolCall in the answers is a call the model makes."""

    def __init__(self, *answers):
        self.answers = list(answers)
        self.calls: list[list[dict]] = []
        self.gate = threading.Event()

    async def stream(self, messages, *, model, temperature=None, tools=None):
        self.calls.append(list(messages))
        answer = self.answers.pop(0)
        if isinstance(answer, ToolCall):
            yield answer
            return
        half = len(answer) // 2
        for i in range(0, half, 4):
            yield answer[i : min(i + 4, half)]
        while not self.gate.is_set():
            await asyncio.sleep(0.01)
        for i in range(half, len(answer), 4):
            yield answer[i : i + 4]


def read(client, conversation, after=0, follow=False) -> list[dict]:
    with client.stream("GET", f"/conversations/{conversation}/events", params={"after": after, "follow": str(follow).lower()}) as response:
        assert response.status_code == 200
        return [json.loads(line[6:]) for line in response.iter_lines() if line.startswith("data: ")]


def until(client, conversation, kind: str, seconds: float = 5) -> list[dict]:
    end = time.monotonic() + seconds
    while time.monotonic() < end:
        events = read(client, conversation)
        if any(e["type"] == kind for e in events):
            return events
        time.sleep(0.02)
    raise AssertionError(f"no {kind} in {read(client, conversation)}")


def test_a_run_goes_on_with_nobody_watching_and_the_next_turn_sees_it(tmp_path):
    provider = Gated("Hola, ¿qué tal?", "Bien.")
    provider.gate.set()
    with TestClient(create_app(settings(tmp_path), provider_of=lambda s, name: provider)) as client:
        started = client.post("/runs", json={"message": "hola"}).json()
        conversation = started["conversation"]
        assert started["after"] == 0
        events = until(client, conversation, "done")
        assert [e["type"] for e in events][0] == "message" and events[0]["text"] == "hola"
        # Every event says when it was written, which the home's "while you were away" block reads (wake/away.py).
        assert events[-1].pop("at") and events[-1] == {"seq": len(events), "type": "done", "text": "Hola, ¿qué tal?", "run": started["run"]}
        assert "".join(e["text"] for e in events if e["type"] == "delta") == "Hola, ¿qué tal?"
        # The conversation is the server's: the next turn is given it without the phone sending it.
        second = client.post("/runs", json={"message": "y tú", "conversation": conversation}).json()
        assert second["after"] == len(events)
        until(client, conversation, "done")
        sent = provider.calls[1]
        assert {"role": "user", "content": "hola"} in sent and {"role": "assistant", "content": "Hola, ¿qué tal?"} in sent


def test_coming_back_mid_run_gets_what_was_missed_once(tmp_path):
    provider = Gated("Tienes tres notas en tu carpeta.")
    with TestClient(create_app(settings(tmp_path), provider_of=lambda s, name: provider)) as client:
        conversation = client.post("/runs", json={"message": "mis notas"}).json()["conversation"]
        # The phone read part of it and left.
        time.sleep(0.2)
        first = read(client, conversation)
        assert first[0]["type"] == "message" and first[-1]["type"] == "delta"
        last = first[-1]["seq"]
        # A second turn cannot start while this one runs.
        assert client.post("/runs", json={"message": "otra", "conversation": conversation}).status_code == 409
        provider.gate.set()
        # It comes back with the last number it saw, and follows the run to its end.
        rest = read(client, conversation, after=last, follow=True)
        seqs = [e["seq"] for e in first + rest if e["type"] != "ping"]
        assert seqs == list(range(1, len(seqs) + 1))  # every event once, in order, none twice
        assert rest[-1]["type"] == "done"
        text = "".join(e["text"] for e in first + rest if e["type"] == "delta")
        assert text == "Tienes tres notas en tu carpeta."


def test_a_question_waits_on_the_server_until_the_person_answers(tmp_path):
    provider = Gated(ToolCall("1", "notes_add", json.dumps({"name": "Compra", "text": "leche"})), "Apuntado.")
    provider.gate.set()
    with TestClient(create_app(settings(tmp_path), provider_of=lambda s, name: provider)) as client:
        conversation = client.post("/runs", json={"message": "apunta leche"}).json()["conversation"]
        # Nobody is connected: the question is in the log and the run waits for it.
        events = until(client, conversation, "ask")
        ask = json.loads(events[-1]["text"])
        time.sleep(0.3)
        assert [e["type"] for e in read(client, conversation)][-1] == "ask"
        # The phone comes back, sees the question and allows it.
        assert client.post("/approve", json={"id": ask["id"], "allow": True}).json() == {"accepted": True}
        events = until(client, conversation, "done")
        kinds = [e["type"] for e in events]
        assert kinds[kinds.index("ask") + 1] == "answered" and json.loads(events[kinds.index("answered")]["text"]) == {"id": ask["id"], "allow": True}
        assert kinds.count("status") == 1 and events[-1]["text"] == "Apuntado."
        assert "leche" in (tmp_path / "notes" / "Compra.md").read_text()


def test_only_a_stop_request_stops_a_run(tmp_path):
    provider = Gated("Un texto largo que no termina.")
    with TestClient(create_app(settings(tmp_path), provider_of=lambda s, name: provider)) as client:
        conversation = client.post("/runs", json={"message": "cuéntame"}).json()["conversation"]
        time.sleep(0.2)
        # Reading and leaving stops nothing.
        read(client, conversation)
        assert client.post(f"/conversations/{conversation}/stop").json() == {"stopped": True}
        events = read(client, conversation)
        assert events[-1]["type"] == "stopped"
        assert client.post(f"/conversations/{conversation}/stop").json() == {"stopped": False}


def test_what_the_person_decides_on_the_phone_is_kept_in_the_log(tmp_path):
    provider = Gated("Mira.")
    provider.gate.set()
    with TestClient(create_app(settings(tmp_path), provider_of=lambda s, name: provider)) as client:
        conversation = client.post("/runs", json={"message": "hola"}).json()["conversation"]
        until(client, conversation, "done")
        made = {"id": "offer-tracker-agua", "app": {"id": "agua", "name": "Agua"}}
        assert client.post(f"/conversations/{conversation}/events", json={"type": "offer_made", "data": made}).status_code == 200
        last = read(client, conversation)[-1]
        assert last["type"] == "offer_made" and json.loads(last["text"]) == made
        assert client.post(f"/conversations/{conversation}/events", json={"type": "delta", "data": {}}).status_code == 422
        assert client.post("/conversations/nope/events", json={"type": "offer_declined", "data": {}}).status_code == 404


def test_a_choice_is_kept_and_a_tap_that_asks_is_a_new_message_that_leaves_the_screen_as_it_was(tmp_path):
    provider = Gated("Rojo o azul.", "Vale.")
    provider.gate.set()
    with TestClient(create_app(settings(tmp_path), provider_of=lambda s, name: provider)) as client:
        conversation = client.post("/runs", json={"message": "¿cuál?"}).json()["conversation"]
        until(client, conversation, "done")
        chose = {"turn": 0, "group": "o:Rojo|Azul", "label": "Azul"}
        assert client.post(f"/conversations/{conversation}/events", json={"type": "chose", "data": chose}).status_code == 200
        # A patched screen is no longer taken: the tap is the person's next message.
        assert client.post(f"/conversations/{conversation}/events", json={"type": "edited", "data": {"turn": 0, "text": "x"}}).status_code == 422
        assert [json.loads(e["text"]) for e in read(client, conversation) if e["type"] == "chose"] == [chose]
        client.post("/runs", json={"message": "Azul", "conversation": conversation})
        end = time.monotonic() + 5
        while sum(e["type"] == "done" for e in read(client, conversation)) < 2 and time.monotonic() < end:
            time.sleep(0.02)
        given = provider.calls[1]
        assert {"role": "assistant", "content": "Rojo o azul."} in given
        assert given[-1] == {"role": "user", "content": "Azul"}


def test_an_older_log_with_a_patched_screen_still_gives_the_model_that_screen(tmp_path):
    # Before taps answered as new messages, the phone kept the screen the model patched (`edited`) in the log.
    folder = tmp_path / "conversations" / "c1old"
    folder.mkdir(parents=True)
    screen = "```openui-lang\nroot = Reply([b])\n```"
    lines = [
        {"seq": 1, "type": "message", "text": "¿cuál?", "run": "r1"},
        {"seq": 2, "type": "done", "text": "Rojo o azul.", "run": "r1"},
        {"seq": 3, "type": "edited", "text": json.dumps({"turn": 0, "text": screen}), "run": None},
    ]
    (folder / "events.jsonl").write_text("".join(json.dumps(line) + "\n" for line in lines))
    provider = Gated("Vale.")
    provider.gate.set()
    with TestClient(create_app(settings(tmp_path), provider_of=lambda s, name: provider)) as client:
        client.post("/runs", json={"message": "gracias", "conversation": "c1old"})
        end = time.monotonic() + 5
        while sum(e["type"] == "done" for e in read(client, "c1old")) < 2 and time.monotonic() < end:
            time.sleep(0.02)
        given = provider.calls[0]
        assert {"role": "assistant", "content": screen} in given
        assert not any(m.get("content") == "Rojo o azul." for m in given)


def test_a_conversation_kept_on_the_phone_is_seeded_once(tmp_path):
    provider = Gated("Sí.")
    provider.gate.set()
    with TestClient(create_app(settings(tmp_path), provider_of=lambda s, name: provider)) as client:
        history = [{"role": "user", "content": "antes"}, {"role": "assistant", "content": "vale"}]
        started = client.post("/runs", json={"message": "ahora", "conversation": "1760870000000", "history": history}).json()
        assert started["conversation"] == "1760870000000" and started["after"] == 2
        until(client, "1760870000000", "done")
        assert {"role": "user", "content": "antes"} in provider.calls[0]
        assert client.get("/conversations/../x/events").status_code in (400, 404)
