import json

import pytest
from fastapi.testclient import TestClient

from medra.harness.loop import run_turn
from medra.providers.base import ToolCall
from medra.harness.manifest import AgentManifest
from medra.server import create_app, load_agents
from medra.settings import Settings


class Scripted:
    """A provider that answers from a list, one answer per call, in small pieces."""

    def __init__(self, *answers):
        self.answers = list(answers)
        self.calls: list[list[dict]] = []
        self.offered: list[list[dict] | None] = []

    async def stream(self, messages, *, model, temperature=None, tools=None):
        self.calls.append(list(messages))
        self.offered.append(tools)
        answer = self.answers.pop(0)
        if isinstance(answer, ToolCall):
            yield answer
            return
        for i in range(0, len(answer), 5):
            yield answer[i : i + 5]


def agent() -> AgentManifest:
    return load_agents()["general"]


async def collect(provider, check=None, history=None):
    return [e async for e in run_turn(agent(), Settings(), provider, history or [], "hi", check)]


@pytest.mark.anyio
async def test_the_screen_streams_in_pieces_and_closes_with_the_whole_text():
    events = await collect(Scripted('root = Text("Hello")'))
    assert [e.type for e in events[:-1]] == ["delta"] * (len(events) - 1)
    assert events[-1].type == "done" and events[-1].text == 'root = Text("Hello")'


@pytest.mark.anyio
async def test_the_prompt_has_the_pieces_and_the_agents_own_words():
    provider = Scripted("root = Text(\"x\")")
    await collect(provider)
    system = provider.calls[0][0]["content"]
    assert "Component Signatures" in system and agent().instructions in system


@pytest.mark.anyio
async def test_a_screen_with_faults_goes_back_to_the_model_once_corrected_it_stops():
    provider = Scripted("root = Stat(1)", 'root = Text("ok")')
    events = await collect(provider, check=lambda t: ["Stat needs a label"] if "Stat" in t else [])
    assert [e.type for e in events if e.type != "delta"] == ["retry", "status", "done"]
    assert events[-1].text == 'root = Text("ok")'
    assert "Stat needs a label" in provider.calls[1][-1]["content"]


@pytest.mark.anyio
async def test_the_repair_has_a_limit_which_is_a_setting():
    provider = Scripted("bad", "bad", "bad")
    events = await collect(provider, check=lambda t: ["still wrong"])
    assert [e.type for e in events if e.type == "retry"] == ["retry", "retry"]
    assert events[-1].type == "done" and not provider.answers


def test_the_endpoint_sends_server_sent_events():
    app = create_app(provider_of=lambda s, name: Scripted('root = Text("Hello")'))
    with TestClient(app) as client:
        response = client.post("/chat", json={"message": "hi"})
    lines = [json.loads(l[6:]) for l in response.text.splitlines() if l.startswith("data: ")]
    assert lines[-1] == {"type": "done", "text": 'root = Text("Hello")'}
    assert response.headers["content-type"].startswith("text/event-stream")


def test_an_unknown_agent_is_a_404():
    app = create_app(provider_of=lambda s, name: Scripted())
    assert TestClient(app).post("/chat", json={"message": "hi", "agent": "nobody"}).status_code == 404


@pytest.mark.anyio
async def test_a_set_language_is_told_to_the_model():
    fixed = Scripted('root = Text("x")')
    [e async for e in run_turn(agent(), Settings(language="Spanish"), fixed, [], "ola")]
    assert "Write every text of the screen in Spanish." in fixed.calls[0][0]["content"]


@pytest.mark.anyio
async def test_unset_the_model_follows_each_message_and_the_phone_only_breaks_a_tie():
    free = Scripted('root = Text("x")')
    [e async for e in run_turn(agent(), Settings(), free, [], "ola", locale="es-ES")]
    system = free.calls[0][0]["content"]
    assert "language of the person's message" in system and "The person's phone is set to es-ES" in system


def test_a_client_can_read_an_agents_face_but_not_its_instructions():
    app = create_app(provider_of=lambda s, name: Scripted())
    body = TestClient(app).get("/agents/general").json()
    assert body == {"id": "general", "name": "Medra", "icon": "sparkles", "role": "General agent", "state": "active", "ends": None}


@pytest.mark.anyio
async def test_a_tap_on_a_screen_is_a_new_message_and_never_asks_for_a_patch():
    plain = Scripted("x")
    [e async for e in run_turn(agent(), Settings(), plain, [], "Azul\n\nContext: \"tono frío\"")]
    system = plain.calls[0][0]["content"]
    assert "acted on the screen" not in system and "In an edit" not in system
    assert plain.calls[0][-1] == {"role": "user", "content": "Azul\n\nContext: \"tono frío\""}


def test_the_server_no_longer_takes_an_edited_screen():
    app = create_app(provider_of=lambda s, name: Scripted())
    assert TestClient(app).post("/conversations/c1/events", json={"type": "edited", "data": {"turn": 0, "text": "x"}}).status_code == 422


def test_only_the_latest_screens_travel_in_full():
    from medra.harness.loop import trim_screens

    fence = "Here.\n\n```openui-lang\nroot = Reply([a])\n```\n\nDone."
    history = [{"role": "user", "content": "a"}, {"role": "assistant", "content": fence}, {"role": "user", "content": "b"}, {"role": "assistant", "content": fence}]
    kept = trim_screens(history, Settings())
    assert "[a screen was shown here]" in kept[1]["content"] and "Here." in kept[1]["content"] and "Done." in kept[1]["content"]
    assert "root = Reply" not in kept[1]["content"] and "root = Reply" in kept[3]["content"]
    assert "root = Reply" in trim_screens(history, Settings(keep_screens=2))[1]["content"]


@pytest.mark.anyio
async def test_a_thinking_models_reasoning_goes_back_with_its_tool_round_and_is_never_shown():
    from medra.providers.base import Reasoning

    class Thinking(Scripted):
        async def stream(self, messages, *, model, temperature=None, tools=None):
            self.calls.append(list(messages))
            if len(self.calls) == 1:
                yield Reasoning("I should look at the notes.")
                yield ToolCall("1", "notes_list", "{}")
            else:
                yield "Hecho."

    provider = Thinking()
    events = [e async for e in run_turn(agent(), Settings(), provider, [], "hi", tools={})]
    assert events[-1].text == "Hecho." and all("look at the notes" not in e.text for e in events)
    asked = next(m for m in provider.calls[1] if m.get("tool_calls"))
    assert asked["reasoning_content"] == "I should look at the notes."


@pytest.mark.anyio
async def test_once_a_model_thinks_every_call_of_the_turn_carries_reasoning_even_an_empty_one():
    """DeepSeek's thinking mode refuses a turn where one call went back without its reasoning (a 400), which ended a
    builder's job on the emulator after a round with no reasoning."""
    from medra.providers.base import Reasoning

    class Sometimes(Scripted):
        async def stream(self, messages, *, model, temperature=None, tools=None):
            self.calls.append(list(messages))
            n = len(self.calls)
            if n == 2:
                yield Reasoning("Now the rest.")
            if n <= 3:
                yield ToolCall(str(n), "notes_list", "{}")
            else:
                yield "Hecho."

    provider = Sometimes()
    [e async for e in run_turn(agent(), Settings(), provider, [], "hi", tools={})]
    asked = [m for m in provider.calls[3] if m.get("tool_calls")]
    assert [m.get("reasoning_content") for m in asked] == ["", "Now the rest.", ""]
