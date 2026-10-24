"""Note proposals (memory/proposals.py): from each conversation summary the model proposes add, update or invalidate, and
nothing reaches a note until the person accepts it. Fixtures in the style of LongMemEval: a fact that changed, one that no
longer holds, and a conversation with nothing worth keeping. Accept, edit and accept, reject (never proposed again),
outside content marked untrusted, the night's cap through the gate, and a deleted conversation taking its summaries and
proposals with it. The model is always a scripted stand-in and every fixture is invented."""

import asyncio
import json
from datetime import datetime, timedelta
from zoneinfo import ZoneInfo

from fastapi.testclient import TestClient

from medra.harness.runs import Runs
from medra.memory.book import PROPOSAL, MemoryBook
from medra.memory.digest import Digests
from medra.memory.proposals import ACCEPTED, EXPIRED, REJECTED, WAITING, NoteProposals, answer_of
from medra.server import create_app
from medra.wake.gate import Gate

from tests.test_digest import write_conversation
from tests.test_wake import server_settings

ZONE = ZoneInfo("Europe/Madrid")
NOW = datetime(2026, 10, 24, 3, 30, tzinfo=ZONE)
TRAINING = "# Training\n- Trains on Tuesdays\n- Lives in Lugo\n"


class Scripted:
    """A provider that gives each call the next answer of [answers] (an exception raises) and keeps what it was given."""

    def __init__(self, *answers):
        self.answers = list(answers)
        self.asked: list[list[dict]] = []

    async def stream(self, messages, *, model, temperature=None, tools=None):
        self.asked.append(messages)
        answer = self.answers.pop(0) if self.answers else '{"proposals": []}'
        if isinstance(answer, Exception):
            raise answer
        text = answer if isinstance(answer, str) else json.dumps(answer)
        for i in range(0, len(text), 9):
            yield text[i : i + 9]


def proposals(*rows):
    return {"proposals": list(rows)}


UPDATED = proposals({"op": "update", "note": "training", "line": "- Trains on Tuesdays", "new": "Trains on Thursdays", "reason": "They said they moved it."})
CONTRADICTED = proposals({"op": "invalidate", "note": "training", "line": "Lives in Lugo", "reason": "They moved to Vigo."})
NOTHING = proposals({"op": "none"})
ADDED = proposals({"op": "add", "note": "training", "new": "Prefers short sessions", "reason": "They asked for shorter plans."})


def world(tmp_path, model, gate=None, **config):
    s = server_settings(tmp_path)
    s.memory_digest = s.memory_digest.model_copy(update={"on": True})
    s.memory_proposals = s.memory_proposals.model_copy(update={"on": True, **config})
    s.notes_dir.mkdir(parents=True, exist_ok=True)
    (s.notes_dir / "training.md").write_text(TRAINING)
    memory = MemoryBook.of(s)
    runs = Runs(s.conversations_dir)
    digests = Digests(s, runs, memory.meta_dir / "episodes", lambda: model, lambda: NOW, gate)
    return NoteProposals(s, memory, digests, lambda: model, lambda: NOW, gate, left_out=lambda: {"What I know about you"}), s


def summed(p, conversation, summary, turns=2, **kw):
    """[conversation] written with [turns] exchanges and its summary as the digests write it."""
    write_conversation(p.settings.conversations_dir, conversation, turns, **kw)
    [part] = [x for x in p.digests.pending() if x.conversation == conversation]
    return p.digests.write(part, summary)


def night(p):
    return asyncio.run(p.night())


def note(p):
    return p.memory.read("training")


# --- the three fixtures -------------------------------------------------------------------------------------------------


def test_a_changed_fact_a_line_that_no_longer_holds_and_nothing_worth_keeping(tmp_path):
    model = Scripted(UPDATED, CONTRADICTED, NOTHING)
    p, s = world(tmp_path, model)
    summed(p, "cMoved", "The person moved their training to Thursdays.", ended=NOW - timedelta(hours=6))
    summed(p, "cCity", "The person said they now live in Vigo.", ended=NOW - timedelta(hours=5))
    summed(p, "cChat", "The person asked for a joke.", ended=NOW - timedelta(hours=4))

    done = night(p)

    assert done["read"] == 3 and done["failed"] == [] and len(done["proposed"]) == 2
    waiting = {x["op"]: x for x in p.listing()}
    assert set(waiting) == {"update", "invalidate"}
    update = waiting["update"]
    # The line is the note's own, and the proposal says where it came from.
    assert (update["line"], update["new"], update["state"]) == ("- Trains on Tuesdays", "Trains on Thursdays", WAITING)
    assert update["source"] == {"conversation": "cMoved", "seq": 6, "agent": "general"} and update["untrusted"] is False
    assert waiting["invalidate"]["line"] == "- Lives in Lugo" and waiting["invalidate"]["new"] is None
    # Nothing is written before the person decides.
    assert note(p) == TRAINING
    # The model read the summary and the lines that may touch it, never the facts' note.
    first = model.asked[0][1]["content"]
    assert model.asked[0][0]["content"] == s.prompts.memory_proposals
    assert "moved their training to Thursdays" in first and "- training: - Trains on Tuesdays" in first


def test_a_summary_is_read_once_across_restarts(tmp_path):
    model = Scripted(ADDED, ADDED)
    p, s = world(tmp_path, model)
    summed(p, "cPlan", "The person asked for shorter training plans.")
    assert len(night(p)["proposed"]) == 1
    again, _ = world(tmp_path, model)
    assert night(again) == {"proposed": [], "read": 0, "held": 0, "failed": [], "annotated": []}
    assert len(model.asked) == 1


# --- deciding -----------------------------------------------------------------------------------------------------------


def decided_world(tmp_path, *answers):
    p, s = world(tmp_path, Scripted(*answers))
    for i, _ in enumerate(answers):
        summed(p, f"c{i}", f"Summary {i} about training.", ended=NOW - timedelta(hours=6 - i))
    night(p)
    return p, s


def test_accept_writes_the_line_from_the_proposal_and_reads_it_back(tmp_path):
    p, s = decided_world(tmp_path, UPDATED, CONTRADICTED, ADDED)
    by_op = {x["op"]: x for x in p.listing()}
    for op in ("update", "invalidate", "add"):
        done = p.accept(by_op[op]["id"])
        assert done["state"] == ACCEPTED
    text = note(p)
    assert "- Trains on Thursdays" in text and "Tuesdays" not in text and "Lugo" not in text and "- Prefers short sessions" in text
    book = p.memory.note("training")
    origins = {line: o for line, o in zip(book["lines"], book["origins"])}
    assert origins["- Trains on Thursdays"]["source"] == {"kind": PROPOSAL, "id": by_op["update"]["id"], "agent": None}
    assert origins["- Prefers short sessions"]["source"]["id"] == by_op["add"]["id"]
    # What no longer holds is in the history, said so by the proposal; an agent writing it again is not obeyed.
    gone = {h["plain"]: h for h in book["history"]}
    assert gone["lives in lugo"]["by"] == {"kind": PROPOSAL, "id": by_op["invalidate"]["id"], "agent": None}
    assert p.memory.agent_adds("training", "- Lives in Lugo", "general").kept_out
    assert p.listing() == []


def test_edit_and_accept_keeps_the_person_s_words(tmp_path):
    p, s = decided_world(tmp_path, ADDED)
    [x] = p.listing()
    done = p.accept(x["id"], "  Prefers   sessions under 40 minutes ")
    assert done["applied"] == "- Prefers sessions under 40 minutes" and done["edited"]
    assert "- Prefers sessions under 40 minutes\n" in note(p) and "short sessions" not in note(p)


def test_reject_writes_nothing_and_is_never_proposed_again(tmp_path):
    p, s = decided_world(tmp_path, ADDED)
    [x] = p.listing()
    assert p.reject(x["id"])["state"] == REJECTED
    assert note(p) == TRAINING
    # The same change from a later conversation is not proposed again; a decided one cannot be decided twice.
    p.provider_of = lambda: Scripted(ADDED)
    summed(p, "cLater", "The person again asked for shorter plans.", ended=NOW - timedelta(minutes=30))
    assert night(p)["proposed"] == []
    for answer in ("accept", "reject"):
        try:
            p.decide_proposal(x["id"], answer)
        except Exception as error:
            assert error.status == 409
        else:
            raise AssertionError("decided twice")


def test_what_is_not_new_or_not_there_is_not_proposed(tmp_path):
    p, s = world(tmp_path, Scripted(proposals(
        {"op": "add", "note": "training", "new": "trains on tuesdays."},  # already in the note
        {"op": "update", "note": "training", "line": "Swims on Fridays", "new": "Swims on Mondays"},  # no such line
        {"op": "add", "note": "What I know about you", "new": "Sleeps late"},  # the facts' note, kept by the learners
        {"op": "add", "note": "../outside", "new": "x"},  # not a note name
        {"op": "add", "note": "training", "new": "Prefers short sessions"},
        {"op": "add", "note": "training", "new": "Prefers short sessions."},  # the same twice
        {"op": "shout", "note": "training", "new": "x"},
    ), proposals({"op": "add", "note": "training", "new": "Lives in Lugo"}), "not json at all"))
    p.memory.person_changes("training", "invalidate", 2, was="- Lives in Lugo")  # the person removed it themselves
    summed(p, "cOne", "Training talk.", ended=NOW - timedelta(hours=3))
    summed(p, "cTwo", "More training talk.", ended=NOW - timedelta(hours=2))
    summed(p, "cThree", "Even more training talk.", ended=NOW - timedelta(hours=1))
    done = night(p)
    # Only one is kept from the first; the second brought back a line the person removed; the third was not JSON.
    assert [(x["op"], x["new"]) for x in p.listing()] == [("add", "Prefers short sessions")]
    assert done["read"] == 3 and done["failed"] == []


def test_a_new_note_can_be_proposed(tmp_path):
    p, s = world(tmp_path, Scripted(proposals({"op": "add", "note": "reading", "new": "Reads before sleeping"})))
    summed(p, "cBooks", "The person reads before sleeping.")
    night(p)
    [x] = p.listing()
    assert not p.memory.exists("reading")
    p.accept(x["id"])
    assert p.memory.read("reading") == "Reads before sleeping\n"


# --- trust, the cap, expiry -----------------------------------------------------------------------------------------------


def test_a_conversation_that_read_the_web_or_a_connection_is_untrusted(tmp_path):
    p, s = world(tmp_path, Scripted(ADDED, UPDATED))
    summed(p, "cWeb", "Training from a web page.", ended=NOW - timedelta(hours=3))
    path = s.conversations_dir / "cWeb" / "events.jsonl"
    rows = [json.loads(line) for line in path.read_text().splitlines()]
    rows.insert(1, {"seq": 2, "type": "step", "text": json.dumps({"id": "t1", "tool": "mail__read"}), "run": "r0", "at": rows[0]["at"]})
    path.write_text("".join(json.dumps(r) + "\n" for r in rows))
    summed(p, "cPlain", "Training talk.", ended=NOW - timedelta(hours=2))
    night(p)
    by_conversation = {x["source"]["conversation"]: x["untrusted"] for x in p.listing()}
    assert by_conversation == {"cWeb": True, "cPlain": False}


def test_the_night_s_cap_goes_through_the_gate_and_the_rest_waits(tmp_path):
    s0 = server_settings(tmp_path)
    gate = Gate(s0, lambda: NOW)
    two = proposals({"op": "add", "note": "training", "new": "Line A"}, {"op": "add", "note": "training", "new": "Line B"})
    p, s = world(tmp_path, Scripted(two, two, proposals({"op": "add", "note": "training", "new": "Line C"})), gate=gate, max_per_night=2)
    gate.settings = s
    summed(p, "cOne", "One.", ended=NOW - timedelta(hours=4))
    summed(p, "cTwo", "Two.", ended=NOW - timedelta(hours=3))
    done = night(p)
    assert len(done["proposed"]) == 2 and done["held"] == 1
    decisions = [(r["rule"], r["decision"]) for r in gate.log.since("2000-01-01") if r["kind"] == "proposal"]
    assert decisions == [("allowed", "go"), ("cap", "skip")]
    p.provider_of = lambda: Scripted(proposals({"op": "add", "note": "training", "new": "Line C"}))
    assert len(night(p)["proposed"]) == 1


def test_a_proposal_waits_its_days_and_then_is_not_shown(tmp_path):
    p, s = decided_world(tmp_path, ADDED)
    [x] = p.listing()
    p.now = lambda: NOW + timedelta(days=s.memory_proposals.expire_days + 1)
    assert p.listing() == [] and p.get(x["id"])["state"] == EXPIRED


def test_off_nothing_is_asked(tmp_path):
    model = Scripted(ADDED)
    p, s = world(tmp_path, model, on=False)
    summed(p, "cPlan", "Shorter plans.")
    assert night(p) == {"proposed": [], "read": 0, "held": 0, "failed": [], "annotated": []}
    assert model.asked == []


def test_the_answer_is_read_from_json_in_any_wrapping():
    assert answer_of('```json\n{"proposals": [{"op": "add"}]}\n```') == [{"op": "add"}]
    assert answer_of('Sure: [{"op": "none"}] done') == [{"op": "none"}]
    assert answer_of("no") == []


# --- a deleted conversation ---------------------------------------------------------------------------------------------


def test_deleting_a_conversation_takes_its_summaries_and_proposals(tmp_path):
    p, s = decided_world(tmp_path, ADDED, UPDATED)
    summed(p, "c0", "More about training later.", ended=NOW - timedelta(minutes=20), start=6)
    assert any(r["conversation"] == "c0" for r in p.digests.recent(1))
    gone = (p.digests.forget("c0"), p.forget("c0"))
    assert gone == (2, 1)
    assert all(r["conversation"] != "c0" for r in p.digests.recent(3))
    assert [x["source"]["conversation"] for x in p.listing()] == ["c1"]
    # It is never summed up again, even when its log goes on.
    write_conversation(s.conversations_dir, "c0", 2, ended=NOW - timedelta(minutes=5), start=12)
    assert all(part.conversation != "c0" for part in p.digests.pending())


def test_over_http_proposals_show_in_the_view_are_decided_and_go_with_their_conversation(tmp_path):
    s = server_settings(tmp_path, settings_overrides_file=tmp_path / "overrides.json")
    s.learning = s.learning.model_copy(update={"dir": tmp_path / "learning"})
    s.memory_digest = s.memory_digest.model_copy(update={"on": True})
    s.memory_proposals = s.memory_proposals.model_copy(update={"on": True})
    s.notes_dir.mkdir(parents=True)
    (s.notes_dir / "training.md").write_text(TRAINING)
    # The same stand-in sums up both conversations first, then proposes from each summary.
    model = Scripted("The person moved training to Thursdays.", "The person asked for shorter plans.", UPDATED, ADDED)
    with TestClient(create_app(s, provider_of=lambda settings, name: model)) as client:
        recent = datetime.now().astimezone()
        write_conversation(s.conversations_dir, "cMoved", 2, ended=recent - timedelta(hours=2))
        write_conversation(s.conversations_dir, "cPlan", 2, ended=recent - timedelta(hours=1))
        result = client.post("/learning/consolidate").json()
        assert result["digests"]["digested"] == ["cMoved", "cPlan"] and len(result["proposals"]["proposed"]) == 2
        sections = {x["id"]: x for x in client.get("/memory/about", params={"lang": "es"}).json()["sections"]}
        items = [i for i in sections["proposals"]["items"] if i["kind"] == "note_proposal"]
        assert sections["proposals"]["kinds"] == ["proposal", "note_proposal"]
        by_op = {i["context"]["op"]: i for i in items}
        update = by_op["update"]
        assert update["origin"] == {"kind": "conversation", "id": "cMoved", "agent": "general"} and update["actions"] == []
        assert update["text"] == "Trains on Thursdays" and update["context"]["line"] == "- Trains on Tuesdays" and update["context"]["expires"]
        # Accepting answers with the note's line as the view reads it back.
        answer = client.post(f"/memory/proposals/{update['id']}/accept").json()
        assert answer["proposal"]["state"] == "accepted"
        assert answer["item"]["kind"] == "note" and answer["item"]["text"] == "Trains on Thursdays" and answer["item"]["origin"]["kind"] == PROPOSAL
        assert client.post(f"/memory/proposals/{update['id']}/accept").status_code == 409
        assert client.post("/memory/proposals/nothing/accept").status_code == 404
        assert client.post(f"/memory/proposals/{by_op['add']['id']}/maybe").status_code == 404
        # The person deletes the other conversation: its summary and its proposal go, and nothing is left in the view.
        gone = client.delete("/conversations/cPlan/memory").json()
        assert gone == {"ok": True, "digests": 1, "proposals": 1}
        assert not any(i["kind"] == "note_proposal" for i in client.get("/memory/about").json()["sections"][-1]["items"])
        episodes = MemoryBook.of(s).meta_dir / "episodes"
        assert "cPlan" not in "".join(f.read_text() for f in episodes.glob("*.jsonl"))
        assert "cMoved" in "".join(f.read_text() for f in episodes.glob("*.jsonl"))
        assert client.delete("/conversations/not%20an%20id/memory").status_code == 400
