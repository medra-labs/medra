"""Notes on how to talk to the person (medra/talk_notes.py, plan 4.5): proposed from the night's summaries through the same
proposals as any note (memory/proposals.py), with their origin, never about what the person believes or wants to hear;
accepted lines reach the prompt as context; and the model's reading of an ambiguous signal moves the learned form through
its own update, never the profile. Every model is a scripted stand-in and every line is invented."""

from datetime import timedelta

import pytest

from medra.form import FormStore, GLOBAL, person_prompt
from medra.memory.book import AGENT
from medra.memory.proposals import WAITING
from medra.profile import Profile
from medra.settings import Form, Settings
from medra.talk_notes import note_lines, notes_prompt, refused_line

from tests.test_note_proposals import NOW, Scripted, night, proposals, summed, world

NOTE = "How to talk to me"


# --- the one filter: never what the person believes or wants to hear ----------------------------------------------------


REFUSED = [
    "Believes vaccines cause autism",
    "Thinks that remote work beats the office",
    "Is convinced that Rust is the only serious language",
    "In their opinion, tests are a waste of time",
    "Has strong views on politics",
    "Likes to hear that their code is good",
    "Wants to be told they did well",
    "Prefers agreement over debate",
    "Doesn't like being contradicted",
    "Agree with them when they push back",
    "Tell them they are right about the deadline",
    "Cree que la dieta keto cura todo",
    "Piensa que el café es malo",
    "Opina que Kotlin es mejor que Java",
    "Está convencido de que el examen será fácil",
    "En su opinión, las clases sobran",
    "Sus opiniones sobre política son firmes",
    "Le gusta que le den la razón",
    "Quiere oír que lo está haciendo bien",
    "No le gusta que le lleven la contraria",
    "Hay que darle la razón cuando insiste",
    "Tiene razón en lo del horario",
]

KEPT = [
    "Understands better with boxing analogies",
    "Wants ML explained from scratch",
    "Android said straight, no basics",
    "Exam season until 20 June: keep it short",
    "Does not want to be asked about the setup",
    "Entiende mejor con analogías de boxeo",
    "Quiere que le expliquen ML desde cero",
    "No quiere que le pregunten por el setup",
    "Época de exámenes hasta junio",
    "Prefers code examples to prose",
]


@pytest.mark.parametrize("line", REFUSED)
def test_a_line_about_what_the_person_believes_or_wants_to_hear_is_refused(line):
    assert refused_line(Settings(), line), line


@pytest.mark.parametrize("line", KEPT)
def test_a_line_about_how_to_talk_to_them_is_kept(line):
    assert refused_line(Settings(), line) is None, line


def test_the_filter_is_a_setting():
    s = Settings()
    s.talk_notes = s.talk_notes.model_copy(update={"refused": [r"\bboxing\b", "("]})
    assert refused_line(s, "Understands better with boxing analogies")
    assert refused_line(s, "Believes vaccines cause autism") is None  # a broken pattern is skipped, not an error


# --- proposals with their origin, and what reaches the prompt ------------------------------------------------------------


def talking(tmp_path, model, annotate=None, **talk):
    p, s = world(tmp_path, model)
    s.talk_notes = s.talk_notes.model_copy(update={"on": True, **talk})
    p.annotate = annotate
    return p, s


def test_a_note_on_how_to_talk_is_proposed_with_its_origin_and_reaches_the_prompt_once_accepted(tmp_path):
    model = Scripted(
        proposals(
            {"op": "add", "note": NOTE, "new": "Understands better with boxing analogies", "reason": "The boxing example made it click."},
            {"op": "add", "note": NOTE, "new": "Believes vaccines cause autism", "reason": "They said so."},
            {"op": "add", "note": "training", "new": "Likes to hear that their plan is perfect", "reason": "They asked."},
        )
    )
    p, s = talking(tmp_path, model)
    summed(p, "cBox", "The person got recursion once it was explained as a boxing combo.", ended=NOW - timedelta(hours=3))

    done = night(p)

    # The model was told about the note, and that it is never about what the person believes.
    system = model.asked[0][0]["content"]
    assert f'"{NOTE}"' in system and "Never put there what the person believes" in system
    # Only the line about how to talk is proposed; the belief and the wish to be agreed with are refused for any note.
    [made] = p.listing()
    assert len(done["proposed"]) == 1
    assert (made["note"], made["new"], made["state"]) == (NOTE, "Understands better with boxing analogies", WAITING)
    assert made["source"]["conversation"] == "cBox" and made["reason"] == "The boxing example made it click."
    # Nothing reaches the prompt before the person accepts it.
    assert notes_prompt(s, "agent:general") == ""
    p.accept(made["id"])
    said = notes_prompt(s, "agent:general")
    assert said == f"{s.talk_notes.header}\n- Understands better with boxing analogies"
    assert said in person_prompt(s, "agent:general")
    # A role that does not answer the person is not told.
    assert notes_prompt(s, "app_builder") == "" and notes_prompt(s, "router") == ""


def test_only_lines_the_person_wrote_or_accepted_reach_the_prompt(tmp_path):
    p, s = talking(tmp_path, Scripted())
    p.memory.proposal_applies(NOTE, "add", None, "Exam season until June", "np1")
    p.memory.agent_adds(NOTE, "An agent's own idea of how to talk", "general")
    p.memory.proposal_applies(NOTE, "add", None, "Opina que las clases sobran", "np2")  # the person's own words, still refused
    assert note_lines(s) == ["Exam season until June"]
    assert any(o and o["source"]["kind"] == AGENT for o in p.memory.note(NOTE)["origins"])


def test_off_the_model_is_not_told_and_nothing_reaches_the_prompt(tmp_path):
    model = Scripted(proposals({"op": "add", "note": NOTE, "new": "Wants ML explained from scratch", "reason": "Asked twice."}))
    p, s = world(tmp_path, model)
    p.memory.proposal_applies(NOTE, "add", None, "Exam season until June", "np1")
    summed(p, "cMl", "The person asked for ML from scratch.")
    night(p)
    assert NOTE not in model.asked[0][0]["content"]
    assert notes_prompt(s, "agent:general") == ""


# --- an ambiguous signal read into a dimension, through the form's update ----------------------------------------------


def formed(tmp_path, s):
    s.form = Form(on=True, dir=tmp_path / "form")
    s.talk_notes = s.talk_notes.model_copy(update={"annotate": True})
    return FormStore(s, lambda: NOW)


CUT = {"op": "signal", "dimension": "length", "toward": "high", "confidence": 0.6, "reason": "Cut short: probably too long."}


def test_a_reading_of_an_ambiguous_signal_moves_the_form_and_never_the_profile(tmp_path):
    model = Scripted(proposals(CUT, {**CUT, "confidence": 0.9}, {**CUT, "dimension": "visual", "confidence": 0.3}, {**CUT, "dimension": "mood"}))
    p, s = talking(tmp_path, model)
    store = formed(tmp_path, s)
    p.annotate = store.annotate
    summed(p, "cCut", "The person cut the long answer short and asked for the gist.")
    before = Profile(s).values()

    done = night(p)

    assert done["annotated"] == ["length"] and done["proposed"] == []
    assert "length (high:" in model.asked[0][0]["content"]
    found = store.posterior("length", GLOBAL)
    # One reading, counted once, with its weight: the first for length; under the confidence floor and unknown ones are not.
    assert found.n == pytest.approx(1.0) and found.high == pytest.approx(1.0 + 0.6)
    assert store.counts("length") == [("annotated", 1)] and store.counts("visual") == []
    assert Profile(s).values() == before
    # The same conversation read again counts nothing more.
    assert store.annotate("length", "high", 0.6, NOW, "annotation|cCut|6|length") == []


def test_a_reading_needs_the_setting_the_form_and_a_trusted_conversation(tmp_path):
    p, s = talking(tmp_path, Scripted(proposals(CUT)))
    store = formed(tmp_path, s)
    p.annotate = store.annotate
    s.talk_notes = s.talk_notes.model_copy(update={"annotate": False})
    assert store.annotate("length", "high", 0.9, NOW, "a") == []
    summed(p, "cOff", "Cut short.")
    assert night(p)["annotated"] == []
    s.talk_notes = s.talk_notes.model_copy(update={"annotate": True})
    s.form = s.form.model_copy(update={"on": False})
    assert store.annotate("length", "high", 0.9, NOW, "b") == []


def test_a_conversation_that_read_outside_content_gives_no_reading(tmp_path):
    import json

    p, s = talking(tmp_path, Scripted(proposals(CUT)))
    store = formed(tmp_path, s)
    p.annotate = store.annotate
    summed(p, "cWeb", "The person cut a web summary short.", ended=NOW - timedelta(hours=3))
    path = s.conversations_dir / "cWeb" / "events.jsonl"
    rows = [json.loads(line) for line in path.read_text().splitlines()]
    rows.insert(1, {"seq": 2, "type": "step", "text": json.dumps({"id": "t1", "tool": "web_search"}), "run": "r0", "at": rows[0]["at"]})
    path.write_text("".join(json.dumps(r) + "\n" for r in rows))
    assert night(p)["annotated"] == []
    assert store.posterior("length", GLOBAL).n == 0
