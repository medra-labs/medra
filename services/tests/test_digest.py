"""Conversation digests (memory/digest.py): the right conversations are summed up at night, an incognito one never, short
or old ones wait or are left, the night's cap holds the rest through the gate, and nothing is written twice across
restarts. The model is always a scripted stand-in."""

import asyncio
import json
from datetime import datetime, timedelta
from zoneinfo import ZoneInfo

from fastapi.testclient import TestClient

from medra.harness.runs import Runs
from medra.incognito import mark_incognito
from medra.learning.consolidate import Learner
from medra.learning.facts import FactBook
from medra.learning.store import SignalStore
from medra.memory.book import MemoryBook
from medra.memory.digest import Digests, part_of
from medra.server import create_app
from medra.wake.gate import Gate

from tests.test_wake import server_settings

ZONE = ZoneInfo("Europe/Madrid")
NOW = datetime(2026, 10, 24, 3, 30, tzinfo=ZONE)
SUMMARY = "The person planned a short trip and chose the train."


class Scripted:
    """A provider that answers every summary with [answer] (an exception raises) and keeps what it was given."""

    def __init__(self, answer=SUMMARY):
        self.answer = answer
        self.asked: list[list[dict]] = []

    async def stream(self, messages, *, model, temperature=None, tools=None):
        self.asked.append(messages)
        if isinstance(self.answer, Exception):
            raise self.answer
        for i in range(0, len(self.answer), 7):
            yield self.answer[i : i + 7]


def write_conversation(folder, conversation, turns, ended=NOW - timedelta(hours=5), agent="general", start=0):
    """[turns] exchanges (a message and the `done` that closed it) appended to the conversation's log, the last ending at [ended]."""
    path = folder / conversation / "events.jsonl"
    path.parent.mkdir(parents=True, exist_ok=True)
    rows = []
    seq = start
    for t in range(turns):
        at = (ended - timedelta(minutes=2 * (turns - t))).isoformat()
        seq += 1
        rows.append({"seq": seq, "type": "message", "text": f"{conversation} question {seq}", "run": f"r{t}", "at": at, "agent": agent})
        seq += 1
        rows.append({"seq": seq, "type": "status", "text": "thinking", "run": f"r{t}", "at": at})
        seq += 1
        rows.append({"seq": seq, "type": "done", "text": f"{conversation} answer {seq}", "run": f"r{t}", "at": at})
    with path.open("a") as out:
        for row in rows:
            out.write(json.dumps(row) + "\n")
    return seq


def digests_for(tmp_path, provider, now=NOW, gate=None, **digest):
    s = server_settings(tmp_path)
    s.memory_digest = s.memory_digest.model_copy(update={"on": True, **digest})
    runs = Runs(s.conversations_dir)
    return Digests(s, runs, tmp_path / "episodes", (lambda: provider) if provider else None, lambda: now, gate), s


def night(d):
    return asyncio.run(d.night())


def every_episode(folder):
    return [json.loads(line) for f in sorted(folder.glob("*.jsonl")) for line in f.read_text().splitlines()]


def test_the_right_conversations_are_summed_up_and_never_an_incognito_one(tmp_path):
    model = Scripted()
    d, s = digests_for(tmp_path, model)
    folder = s.conversations_dir
    write_conversation(folder, "cTrip", 2, agent="planner")
    write_conversation(folder, "cShort", 1)  # two messages, under min_messages (4)
    write_conversation(folder, "cOld", 3, ended=NOW - timedelta(days=5))  # ended before look_back_days (2)
    write_conversation(folder, "cSecret", 3)
    mark_incognito(folder, "cSecret")
    open_ = folder / "cOpen" / "events.jsonl"  # a message with no answer yet: no turn ended
    open_.parent.mkdir(parents=True)
    open_.write_text(json.dumps({"seq": 1, "type": "message", "text": "hola", "run": "r0", "at": NOW.isoformat()}) + "\n")

    done = night(d)

    assert done == {"digested": ["cTrip"], "held": 0, "failed": []}
    [episode] = every_episode(tmp_path / "episodes")
    assert episode == {"conversation": "cTrip", "agent": "planner", "summary": SUMMARY, "from_seq": 1, "to_seq": 6, "at": NOW.isoformat(timespec="seconds")}
    assert (tmp_path / "episodes" / f"{NOW.date().isoformat()}.jsonl").exists()
    # The model read the conversation with who said what, and nothing of the incognito one ever reached it.
    [asked] = model.asked
    assert asked[0]["content"] == s.prompts.digest
    assert "Person: cTrip question 1" in asked[1]["content"] and "Medra: cTrip answer 6" in asked[1]["content"]
    assert "thinking" not in asked[1]["content"]
    assert not any("cSecret" in m["content"] for call in model.asked for m in call)


def test_it_is_idempotent_across_restarts_and_a_conversation_that_goes_on_gets_its_new_part(tmp_path):
    model = Scripted()
    d, s = digests_for(tmp_path, model)
    last = write_conversation(s.conversations_dir, "cTrip", 2)
    assert night(d)["digested"] == ["cTrip"]
    # A server started again, the same night: nothing is summed up twice and the model is not asked.
    again, _ = digests_for(tmp_path, model)
    assert night(again)["digested"] == []
    assert len(model.asked) == 1 and len(every_episode(tmp_path / "episodes")) == 1
    # One more exchange is two messages: it waits until the new part has enough.
    last = write_conversation(s.conversations_dir, "cTrip", 1, ended=NOW - timedelta(hours=1), start=last)
    assert night(again)["digested"] == []
    write_conversation(s.conversations_dir, "cTrip", 1, ended=NOW - timedelta(minutes=30), start=last)
    assert night(again)["digested"] == ["cTrip"]
    second = every_episode(tmp_path / "episodes")[-1]
    assert (second["from_seq"], second["to_seq"]) == (7, 12)
    assert model.asked[-1][1]["content"].startswith("Person: cTrip question 7\n")


def test_a_restart_between_writing_and_marking_does_not_write_it_again(tmp_path):
    model = Scripted()
    d, s = digests_for(tmp_path, model)
    write_conversation(s.conversations_dir, "cTrip", 2)
    [part] = d.pending()
    d.write(part, SUMMARY)
    (tmp_path / "episodes" / "state.json").unlink()  # as if the server stopped before marking it
    assert night(d)["digested"] == ["cTrip"]
    assert len(every_episode(tmp_path / "episodes")) == 1


def test_a_failed_summary_is_tried_again_the_next_night(tmp_path):
    d, s = digests_for(tmp_path, Scripted(RuntimeError("provider down")))
    write_conversation(s.conversations_dir, "cTrip", 2)
    assert night(d) == {"digested": [], "held": 0, "failed": ["cTrip"]}
    assert every_episode(tmp_path / "episodes") == []
    d.provider_of = lambda: Scripted()
    assert night(d)["digested"] == ["cTrip"]


def test_the_night_s_cap_goes_through_the_gate_and_the_rest_waits(tmp_path):
    s = server_settings(tmp_path)
    gate = Gate(s, lambda: NOW)
    d, s = digests_for(tmp_path, Scripted(), gate=gate, max_per_night=2)
    gate.settings = s
    for i, name in enumerate(("cOne", "cTwo", "cThree")):
        write_conversation(s.conversations_dir, name, 2, ended=NOW - timedelta(hours=6 - i))
    assert night(d) == {"digested": ["cOne", "cTwo"], "held": 1, "failed": []}
    decisions = [r for r in gate.log.since("2000-01-01") if r["kind"] == "digest"]
    assert [(r["rule"], r["decision"], r["context"]["conversation"]) for r in decisions] == [
        ("allowed", "go", "cOne"), ("allowed", "go", "cTwo"), ("cap", "skip", "cThree"),
    ]
    assert night(d)["digested"] == ["cThree"]


def test_off_nothing_is_read_or_asked(tmp_path):
    model = Scripted()
    d, s = digests_for(tmp_path, model)
    s.memory_digest.on = False
    write_conversation(s.conversations_dir, "cTrip", 3)
    assert night(d) == {"digested": [], "held": 0, "failed": []}
    assert model.asked == [] and not (tmp_path / "episodes").exists()


def test_the_consolidation_is_due_for_the_digests_alone_and_runs_them_after_the_learners(tmp_path):
    model = Scripted()
    d, s = digests_for(tmp_path, model)
    s.learning = s.learning.model_copy(update={"dir": tmp_path / "learning"})
    learner = Learner(s, SignalStore(s, lambda: NOW), FactBook(s, lambda: NOW), MemoryBook(s.notes_dir), lambda: NOW)
    write_conversation(s.conversations_dir, "cTrip", 2)
    # No learner runs and no digests: nothing is due, as before.
    assert not learner.due(NOW)
    learner.digests = d
    assert learner.due(NOW)
    s.memory_digest.on = False
    assert not learner.due(NOW)
    s.memory_digest.on = True
    result = asyncio.run(learner.make("time"))
    assert result["digests"]["digested"] == ["cTrip"]


def test_a_part_ends_at_its_last_done():
    events = [
        {"seq": 1, "type": "message", "text": "a", "at": NOW.isoformat(), "agent": "study"},
        {"seq": 2, "type": "done", "text": "b", "at": NOW.isoformat()},
        {"seq": 3, "type": "message", "text": "c", "at": NOW.isoformat()},
    ]
    part = part_of("c1", events, 0, NOW - timedelta(days=1))
    assert (part.from_seq, part.to_seq, part.agent, part.messages) == (1, 2, "study", [("person", "a"), ("medra", "b")])
    assert part_of("c1", events, 2, NOW - timedelta(days=1)) is None


def test_it_is_offered_off_and_taking_it_turns_it_on_and_runs_with_the_consolidation(tmp_path):
    s = server_settings(tmp_path, settings_overrides_file=tmp_path / "overrides.json")
    s.learning = s.learning.model_copy(update={"dir": tmp_path / "learning"})
    model = Scripted()
    assert s.memory_digest.on is False
    with TestClient(create_app(s, provider_of=lambda settings, name: model)) as client:
        offered = {o["id"]: o for o in client.get("/offers", params={"lang": "es"}).json()["offers"]}
        assert offered["memory.digest"]["title"] == "Resumir cada conversación" and offered["memory.digest"]["kind"] == "digest"
        taken = client.post("/offers/memory.digest/accept").json()
        assert taken["taken"] and "memory.digest" not in {o["id"] for o in taken["offers"]}
        # It is the person's own setting now, read back from the settings.
        row = next(r for r in client.get("/settings").json()["settings"] if r["name"] == "memory_digest.on")
        assert row["value"] is True and row["changed"] is True
        # The `memory` role is on the Models screen, on the titler's model by default.
        roles = {r["id"]: r for r in client.get("/models").json()["roles"]}
        assert roles["memory"]["default"] == s.title_model
        write_conversation(s.conversations_dir, "cTrip", 2, ended=datetime.now().astimezone() - timedelta(hours=1))
        result = client.post("/learning/consolidate").json()
        assert result["digests"]["digested"] == ["cTrip"]
        assert model.asked and model.asked[-1][0]["content"] == s.prompts.digest
