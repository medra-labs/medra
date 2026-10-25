"""Agents working together and the person steering them: an agent hands a task to another of the person's agents, which
works as itself in a run nested in the turn and returns its answer; a hand-off that may not happen is refused in words the
agent can act on; and a line the person sends while a turn runs reaches the loop at its next step and stays in the log."""

import asyncio
import json
import threading
import time

import pytest
from fastapi.testclient import TestClient

from medra.harness.agents import AgentBook
from medra.harness.delegation import refusal, with_team
from medra.harness.manifest import AgentManifest, Effect
from medra.providers.base import ToolCall
from medra.server import create_app
from medra.settings import Delegation, Settings
from medra.tools.catalogue import build_tools

MEDRA = "You are Medra, the person's assistant"
PLANNER = "You plan the person's days"
STUDY = "You help the person study"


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


class Hold:
    """An answer written in two halves, with a wait between them until the test opens [gate]."""

    def __init__(self, text: str):
        self.text = text
        self.gate = threading.Event()
        self.reached = threading.Event()
        self.call: ToolCall | None = None  # set: the held answer is this call instead of the text


class Script:
    """A provider that answers from a list, one answer per call, whoever the agent: a ToolCall is a call the model makes,
    a Hold waits halfway. It keeps every call's messages, so a test can tell which agent was asked and what it was told."""

    def __init__(self, *answers):
        self.answers = list(answers)
        self.calls: list[list[dict]] = []

    def by(self, marker: str) -> list[list[dict]]:
        return [c for c in self.calls if marker in c[0]["content"]]

    async def stream(self, messages, *, model, temperature=None, tools=None):
        self.calls.append(list(messages))
        answer = self.answers.pop(0)
        if isinstance(answer, ToolCall):
            yield answer
            return
        if isinstance(answer, Hold) and answer.call is not None:
            answer.reached.set()
            while not answer.gate.is_set():
                await asyncio.sleep(0.01)
            yield answer.call
            return
        if isinstance(answer, Hold):
            half = len(answer.text) // 2
            yield answer.text[:half]
            answer.reached.set()
            while not answer.gate.is_set():
                await asyncio.sleep(0.01)
            yield answer.text[half:]
            return
        yield answer


def call(name: str, **args) -> ToolCall:
    return ToolCall(f"c{time.monotonic_ns()}", name, json.dumps(args))


def read(client, conversation) -> list[dict]:
    with client.stream("GET", f"/conversations/{conversation}/events", params={"after": 0, "follow": "false"}) as response:
        return [json.loads(line[6:]) for line in response.iter_lines() if line.startswith("data: ")]


def until(client, conversation, kind: str, seconds: float = 5) -> list[dict]:
    end = time.monotonic() + seconds
    while time.monotonic() < end:
        events = read(client, conversation)
        if any(e["type"] == kind for e in events):
            return events
        time.sleep(0.02)
    raise AssertionError(f"no {kind} in {read(client, conversation)}")


def data(event: dict) -> dict:
    return json.loads(event["text"])


def told(messages: list[dict]) -> list[str]:
    """What the tools told the model in one call."""
    return [m["content"] for m in messages if m["role"] == "tool"]


# --- handing a task over ---------------------------------------------------------------------------------------------


@pytest.mark.parametrize("hired, name, marker", [("planner", "Planner", PLANNER), ("study", "Study", STUDY)])
def test_medra_hands_a_task_to_each_kind_of_hired_agent_and_answers_with_what_it_returns(tmp_path, hired, name, marker):
    provider = Script(
        call("delegate", agent=hired, title="Organizar tu semana", task="Organiza la semana de la persona", language="es"),
        call("notes_list"),
        f"{name}: lunes estudio, martes gimnasio.",
        "Aquí tienes tu semana, según " + name + ".",
    )
    with TestClient(create_app(settings(tmp_path), provider_of=lambda s, n: provider)) as client:
        assert client.post("/agents/hire", json={"template": hired}).status_code == 200
        started = client.post("/runs", json={"message": f"pídele a {name} que me organice la semana"}).json()
        events = until(client, started["conversation"], "done")
    kinds = [e["type"] for e in events]
    start = events[kinds.index("work_start")]
    # Who works is said before it works, under its own run nested in the turn.
    assert data(start)["agent"] == hired and data(start)["name"] == name and start["parent"] == started["run"]
    # The person reads the short title Medra gave the task, not the task as Medra wrote it for the other agent.
    assert data(start)["title"] == "Organizar tu semana" and data(start)["task"] == "Organiza la semana de la persona"
    nested = [e for e in events if e.get("parent") == started["run"]]
    assert {e["run"] for e in nested} == {start["run"]}
    assert [e["type"] for e in nested] == ["work_start", "status", "work_end"]
    end = data(nested[-1])
    assert end["ok"] is True and end["agent"] == hired and end["said"].startswith(name)
    # It worked as itself: its own instructions, and the task as Medra handed it.
    asked = provider.by(marker)
    assert asked and "Organiza la semana" in asked[0][-1]["content"] and MEDRA not in asked[0][0]["content"]
    # Its answer went back to Medra, who answered the person.
    assert any(f"{name} answered" in t and "lunes estudio" in t for t in told(provider.by(MEDRA)[-1]))
    assert events[-1]["type"] == "done" and events[-1]["run"] == started["run"] and name in events[-1]["text"]


def test_the_agent_handed_a_task_keeps_its_own_connectors_profile_and_grants(tmp_path):
    """Planner works on a handed task as when the person talks to it: a connector the person gave Planner (and not Medra)
    is among its tools, the person's profile is in its prompt, and its own grants decide its calls."""
    from dataclasses import replace

    from medra.profile import Profile
    from medra.tools.registry import define

    s = settings(tmp_path)
    Profile(s).set("name", "Jose")
    tools = build_tools(s)

    async def events(_: dict) -> str:
        return "Martes 10:00, dentista."

    calendar = replace(
        define("cal_events", "Reading the calendar", "The person's calendar.", {}, Effect.READ, events),
        scope=lambda _: "mcp:cal",
        given_to=lambda agent: agent == "planner",
    )
    tools["cal_events"] = calendar
    offered: list[list[str]] = []

    class Seeing(Script):
        async def stream(self, messages, *, model, temperature=None, tools=None):
            offered.append([t["function"]["name"] for t in tools or []])
            async for piece in super().stream(messages, model=model, temperature=temperature, tools=tools):
                yield piece

    provider = Seeing(call("delegate", agent="planner", title="Tu semana", task="La semana"), call("cal_events"), "Martes dentista; el resto libre.", "Tu semana.")
    with TestClient(create_app(s, provider_of=lambda _, n: provider, tools=tools)) as client:
        client.post("/agents/hire", json={"template": "planner"})
        conversation = client.post("/runs", json={"message": "la semana"}).json()["conversation"]
        events_ = until(client, conversation, "done")
    # Medra was not given the calendar; Planner was, and used it without asking (a read, by Planner's own autonomy).
    assert "cal_events" not in offered[0] and "cal_events" in offered[1]
    assert not any(e["type"] == "ask" for e in events_)
    assert any("dentista" in t for t in told(provider.by(PLANNER)[-1]))
    assert "Jose" in provider.by(PLANNER)[0][0]["content"]


def test_a_hired_agent_asks_another_and_its_run_nests_one_level_deeper(tmp_path):
    provider = Script(
        call("delegate", agent="planner", title="Tu semana", task="Organiza la semana con el estudio"),
        call("delegate", agent="study", title="Tu semana", task="Qué temas tocan esta semana"),
        "Joins el martes.",
        "Martes: joins. Jueves: libre.",
        "Tu semana está lista.",
    )
    with TestClient(create_app(settings(tmp_path), provider_of=lambda s, n: provider)) as client:
        client.post("/agents/hire", json={"template": "planner"})
        client.post("/agents/hire", json={"template": "study"})
        started = client.post("/runs", json={"message": "organízame la semana"}).json()
        events = until(client, started["conversation"], "done")
    starts = {data(e)["agent"]: e for e in events if e["type"] == "work_start"}
    assert starts["planner"]["parent"] == started["run"]
    assert starts["study"]["parent"] == starts["planner"]["run"]
    assert data(starts["study"])["by"] == "planner"
    ends = [data(e)["agent"] for e in events if e["type"] == "work_end"]
    assert ends == ["study", "planner"]
    # Study's answer reached Planner, and Planner's reached Medra.
    assert any("Study answered" in t for t in told(provider.by(PLANNER)[-1]))
    assert any("Planner answered" in t for t in told(provider.by(MEDRA)[-1]))


def test_a_paused_agent_is_not_handed_a_task_and_medra_is_told_why(tmp_path):
    provider = Script(call("delegate", agent="planner", title="Tu semana", task="Organiza la semana"), "Planner está en pausa; te lo organizo yo.")
    with TestClient(create_app(settings(tmp_path), provider_of=lambda s, n: provider)) as client:
        client.post("/agents/hire", json={"template": "planner"})
        client.post("/agents/planner/pause")
        conversation = client.post("/runs", json={"message": "pídele a Planner la semana"}).json()["conversation"]
        events = until(client, conversation, "done")
    assert not any(e["type"] == "work_start" for e in events)
    assert len(provider.calls) == 2 and not provider.by(PLANNER)
    assert any("Planner is paused" in t for t in told(provider.calls[-1]))


def book_with(tmp_path, hired=("planner",), paused=()) -> tuple[Settings, AgentBook]:
    s = settings(tmp_path)
    book = AgentBook(s, tools=build_tools(s))
    for agent in hired:
        book.hire(agent)
    for agent in paused:
        book.pause(agent)
    return s, book


def test_the_rule_over_every_kind_of_target(tmp_path):
    """One rule decides every hand-off; each kind of target is refused with words of its own, or let through."""
    s, book = book_with(tmp_path, hired=("planner", "study"), paused=("study",))
    medra = book.get("general")
    planner = book.get("planner")
    table = [
        # caller, target, chain, refused with (None: let through)
        (medra, "planner", (), None),
        (medra, "Planner", (), None),  # by its name too
        (planner, "general", ("planner",), None),  # a hired agent may ask Medra when the person talks to it
        (medra, "study", (), "Study is paused"),
        (medra, "nobody", (), "no agent called nobody"),
        (medra, "app-maker", (), "only works for other agents"),
        (medra, "general", (), "You are Medra"),
        (planner, "general", ("general", "planner"), "go round in a circle"),
    ]
    for caller, target, chain, refused in table:
        why = refusal(s, book, caller, target, chain)
        assert (why is None) if refused is None else (why is not None and refused in why), (target, chain, why)
    # Not hired: a template the person could hire.
    s2, book2 = book_with(tmp_path / "other", hired=())
    assert "has not hired study" in refusal(s2, book2, book2.get("general"), "study", ())
    # Too deep: past delegation.max_depth.
    s3 = s.model_copy(update={"delegation": Delegation(max_depth=1)})
    assert "as far as they may (1 deep)" in refusal(s3, book, planner, "general", ("x", "planner"))
    assert refusal(s3, book, medra, "planner", ()) is None
    # Off.
    s4 = s.model_copy(update={"delegation": Delegation(enabled=False)})
    assert "turned off" in refusal(s4, book, medra, "planner", ())


def test_a_hand_off_past_the_depth_limit_is_refused_inside_the_nested_run(tmp_path):
    provider = Script(
        call("delegate", agent="planner", title="Tu semana", task="Organiza la semana"),
        call("delegate", agent="study", title="Tu semana", task="Temas"),
        "Sin Study: lunes y martes estudio.",
        "Tu semana.",
    )
    with TestClient(create_app(settings(tmp_path, delegation=Delegation(max_depth=1)), provider_of=lambda s, n: provider)) as client:
        client.post("/agents/hire", json={"template": "planner"})
        client.post("/agents/hire", json={"template": "study"})
        conversation = client.post("/runs", json={"message": "la semana"}).json()["conversation"]
        events = until(client, conversation, "done")
    assert [data(e)["agent"] for e in events if e["type"] == "work_start"] == ["planner"]
    assert any("as far as they may" in t for t in told(provider.by(PLANNER)[-1]))


def test_the_agent_is_told_who_it_can_ask_and_only_the_active_ones(tmp_path):
    s, book = book_with(tmp_path, hired=("planner", "study"), paused=("study",))
    medra = with_team(book.get("general"), book, s)
    assert "Planner (planner): Plans your days" in medra.instructions and "Study" not in medra.instructions
    # An agent without the tool is told nothing.
    plain = AgentManifest(id="x", name="X", icon="sparkles", description="x", instructions="Hi.")
    assert with_team(plain, book, s).instructions == "Hi."


def test_a_hand_off_that_gives_no_answer_says_so_and_ends_its_block(tmp_path):
    class Failing(Script):
        async def stream(self, messages, *, model, temperature=None, tools=None):
            if PLANNER in messages[0]["content"]:
                raise RuntimeError("down")
            async for piece in super().stream(messages, model=model, temperature=temperature, tools=tools):
                yield piece

    provider = Failing(call("delegate", agent="planner", title="Tu semana", task="La semana"), "Planner no pudo; lo siento.")
    with TestClient(create_app(settings(tmp_path), provider_of=lambda s, n: provider)) as client:
        client.post("/agents/hire", json={"template": "planner"})
        conversation = client.post("/runs", json={"message": "la semana"}).json()["conversation"]
        events = until(client, conversation, "done")
    end = next(e for e in events if e["type"] == "work_end")
    assert data(end)["ok"] is False
    assert any("Planner could not finish" in t for t in told(provider.calls[-1]))


# --- steering ----------------------------------------------------------------------------------------------------------


def test_a_steer_while_the_answer_is_written_rewrites_it_and_is_kept_in_the_log(tmp_path):
    held = Hold("Tu semana: lunes gimnasio, martes estudio.")
    provider = Script(held, "Tu semana, con las mañanas libres: tarde de lunes estudio.")
    with TestClient(create_app(settings(tmp_path), provider_of=lambda s, n: provider)) as client:
        conversation = client.post("/runs", json={"message": "organízame la semana"}).json()["conversation"]
        assert held.reached.wait(5)
        steered = client.post(f"/conversations/{conversation}/steer", json={"text": "  deja  las mañanas libres "})
        assert steered.status_code == 200
        held.gate.set()
        events = until(client, conversation, "done")
        # Reopening the conversation reads the steer back where it happened.
        again = read(client, conversation)
    kinds = [e["type"] for e in events]
    steer = events[kinds.index("steer")]
    assert data(steer) == {"id": steered.json()["id"], "text": "deja las mañanas libres"} and steer["seq"] == steered.json()["seq"]
    assert "retry" in kinds[kinds.index("steer") :]
    # The rewrite says why, and the line says it plainly while the answer already shown stays on the phone.
    retry = events[kinds.index("retry", kinds.index("steer"))]
    assert data(retry) == {"cause": "steer"}
    assert any(e["type"] == "status" and e["text"] in Settings().prompts.steer_status.values() for e in events[kinds.index("steer") :])
    assert events[-1]["text"].startswith("Tu semana, con las mañanas libres")
    # The model was given the line, after what it had written.
    last = provider.calls[-1]
    assert last[-1]["role"] == "user" and "deja las mañanas libres" in last[-1]["content"]
    assert [e["type"] for e in again].count("steer") == 1


def test_a_steer_between_steps_reaches_the_next_step_of_the_agent_working_now(tmp_path):
    """Steered while Planner works on a handed task: Planner reads it at its next step, and Medra at its own."""
    held = Hold("")
    held.call = call("notes_list")  # Planner's first step: a call that waits until the test steers
    provider = Script(
        call("delegate", agent="planner", title="Tu semana", task="Organiza la semana"),
        held,
        "Mañanas libres: estudio por la tarde.",
        "Listo, con las mañanas libres.",
    )
    with TestClient(create_app(settings(tmp_path), provider_of=lambda s, n: provider)) as client:
        client.post("/agents/hire", json={"template": "planner"})
        conversation = client.post("/runs", json={"message": "la semana"}).json()["conversation"]
        assert held.reached.wait(5)
        assert client.post(f"/conversations/{conversation}/steer", json={"text": "mañanas libres"}).status_code == 200
        held.gate.set()
        events = until(client, conversation, "done")
    planner_calls = provider.by(PLANNER)
    assert "mañanas libres" not in json.dumps(planner_calls[0], ensure_ascii=False)
    assert "mañanas libres" in planner_calls[1][-1]["content"]
    assert "mañanas libres" in json.dumps(provider.by(MEDRA)[-1], ensure_ascii=False)
    steer = next(e for e in events if e["type"] == "steer")
    # The steer belongs to the turn, not to a nested run.
    assert "parent" not in steer


def test_steering_needs_a_running_turn_some_words_and_has_a_limit(tmp_path):
    held = Hold("Una respuesta larga que tarda.")
    provider = Script(held, "Otra.", "Otra más.")
    with TestClient(create_app(settings(tmp_path, steering={"max_per_run": 1}), provider_of=lambda s, n: provider)) as client:
        conversation = client.post("/runs", json={"message": "hola"}).json()["conversation"]
        assert held.reached.wait(5)
        assert client.post(f"/conversations/{conversation}/steer", json={"text": "   "}).status_code == 422
        assert client.post(f"/conversations/{conversation}/steer", json={"text": "más corto"}).status_code == 200
        assert client.post(f"/conversations/{conversation}/steer", json={"text": "y en inglés"}).status_code == 429
        held.gate.set()
        until(client, conversation, "done")
        assert client.post(f"/conversations/{conversation}/steer", json={"text": "tarde"}).status_code == 409
        assert client.post("/conversations/nope/steer", json={"text": "x"}).status_code == 409


def test_a_waiting_line_is_said_read_once_an_agent_reads_it_and_can_be_taken_back_only_before(tmp_path):
    held = Hold("Primera respuesta.")
    provider = Script(call("notes_list"), held, "Hecho, con lo que dijiste.")
    with TestClient(create_app(settings(tmp_path), provider_of=lambda s, n: provider)) as client:
        conversation = client.post("/runs", json={"message": "hola"}).json()["conversation"]
        assert held.reached.wait(5)
        kept = client.post(f"/conversations/{conversation}/steer", json={"text": "mañanas libres"}).json()
        dropped = client.post(f"/conversations/{conversation}/steer", json={"text": "en inglés"}).json()
        assert client.delete(f"/conversations/{conversation}/steer/{dropped['id']}").status_code == 200
        assert client.delete(f"/conversations/{conversation}/steer/{dropped['id']}").status_code == 404
        held.gate.set()
        events = until(client, conversation, "done")
        # Read: it reached the agent, so it cannot be taken back.
        assert client.delete(f"/conversations/{conversation}/steer/{kept['id']}").status_code == 409
    kinds = [e["type"] for e in events]
    assert [data(e) for e in events if e["type"] == "steer_removed"] == [{"id": dropped["id"]}]
    assert [data(e)["ids"] for e in events if e["type"] == "steer_read"] == [[kept["id"]]]
    assert kinds.index("steer_read") < kinds.index("done")
    told_model = json.dumps(provider.calls[-1], ensure_ascii=False)
    assert "mañanas libres" in told_model and "en inglés" not in told_model


def test_a_line_that_came_too_late_is_left_waiting_in_the_log(tmp_path):
    """A line no loop read before the turn ended has no steer_read: the phone sends it as the next message."""
    held = Hold("Respuesta.")
    provider = Script(held)
    with TestClient(create_app(settings(tmp_path, steering={"rewrite_answer": False}), provider_of=lambda s, n: provider)) as client:
        conversation = client.post("/runs", json={"message": "hola"}).json()["conversation"]
        assert held.reached.wait(5)
        line = client.post(f"/conversations/{conversation}/steer", json={"text": "otra cosa"}).json()
        held.gate.set()
        events = until(client, conversation, "done")
    assert any(e["type"] == "steer" and data(e)["id"] == line["id"] for e in events)
    assert not any(e["type"] == "steer_read" for e in events)


def test_an_agent_offers_nudges_that_the_log_keeps(tmp_path):
    provider = Script(call("offer_nudges", options=["Mañanas primero", "mañanas primero", "Deja el domingo libre " * 3, "", "Más deporte"]), "Hecho.")
    with TestClient(create_app(settings(tmp_path), provider_of=lambda s, n: provider)) as client:
        conversation = client.post("/runs", json={"message": "la semana"}).json()["conversation"]
        events = until(client, conversation, "done")
    nudges = data(next(e for e in events if e["type"] == "nudges"))["options"]
    assert nudges[0] == "Mañanas primero" and len(nudges) == 3 and all(len(n) <= 32 for n in nudges)


@pytest.mark.anyio
async def test_a_helper_speaks_in_the_conversations_language_not_the_one_the_model_wrote(tmp_path, monkeypatch):
    # A helper's lines ("Pensando") went out in English when the model gave no language or wrote it as a name.
    from medra.harness import delegation
    from medra.tools.registry import CALLING, Calling

    heard = {}

    async def hand_over(settings, book, tools, route_of, caller, agent, task, language, title):
        heard["language"] = language
        return "ok"

    monkeypatch.setattr(delegation, "hand_over", hand_over)
    monkeypatch.setattr(delegation, "refusal", lambda *a: None)
    monkeypatch.setattr(delegation, "find", lambda book, target: object())
    cfg = settings(tmp_path)
    [tool] = [t for t in delegation.delegation_tools(cfg, AgentBook(cfg), {}, lambda *a: None) if t.tool.name == "delegate"]
    for given in ("English", None):
        token = CALLING.set(Calling(agent=AgentManifest(id="general", name="Medra", icon="bot", description="d"), language="es"))
        try:
            await tool.run({"agent": "planner", "task": "x", "language": given})
        finally:
            CALLING.reset(token)
        assert heard["language"] == "es"
