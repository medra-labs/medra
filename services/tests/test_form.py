"""The learned form (medra/form.py): Beta posteriors per dimension and context moved by signals, confidence that stays
low on thin data, the most specific context with enough evidence, fading, the `reading` signal through POST /signals,
the fixed block (the same numbers give the same words), the person's word and a paused form, the cap on the final
answer that never cuts a call or a screen, and interrupt holding a notice in the gate. Every model is a stand-in."""

import asyncio
import json
from datetime import datetime, timedelta
from zoneinfo import ZoneInfo

import pytest
from fastapi.testclient import TestClient

from medra.form import (
    GLOBAL,
    FormStore,
    Posterior,
    context_at,
    form_block,
    form_max_tokens,
    form_prompt,
    holds_notice,
    keys_of,
    learned_values,
    moment_of,
    signal_of_reading,
)
from medra.harness.loop import run_turn
from medra.harness.manifest import AgentManifest
from medra.learning.store import SignalStore
from medra.profile import Profile
from medra.providers.arguments import tool_call
from medra.server import create_app
from medra.settings import Form, Settings
from medra.sycophancy import read_state
from medra.tools.catalogue import build_tools
from medra.wake.gate import Because, Gate, Kind
from tests.test_wake import server_settings

ZONE = ZoneInfo("Europe/Madrid")
TUESDAY = datetime(2026, 10, 20, 9, 40, tzinfo=ZONE)  # a weekday morning
AT = lambda: TUESDAY  # noqa: E731
CLASS = {"moment": "weekday_morning", "place": "class", "device": "phone"}


def config(tmp_path, **form) -> Settings:
    # Every change learned applies here; proposing large ones is tested in test_form_view.py.
    return server_settings(tmp_path, form=Form(on=True, dir=tmp_path / "form", **{"propose_from": None, **form}))


def feed(store: FormStore, signal: str, times: int, context: dict, at: datetime = TUESDAY, tag: str = "") -> None:
    for i in range(times):
        store.observe(signal, context, at, seen=f"{tag}{signal}{i}")


# --- the store -----------------------------------------------------------------------------------------------------------


def test_off_by_default_nothing_moves_and_nothing_is_said(tmp_path):
    s = server_settings(tmp_path)
    assert s.form.on is False and s.learning.reading.on is False and s.form.cap_tokens is False and s.form.interrupt_holds is False
    store = FormStore(s, AT)
    assert store.observe("asked_shorter", CLASS, TUESDAY) == []
    assert not (tmp_path / "form").exists()
    assert form_prompt(s, "agent:general", CLASS, TUESDAY) == "" and form_max_tokens(s, "agent:general", CLASS, TUESDAY) is None


def test_each_signal_moves_its_dimension_by_bayesian_updating(tmp_path):
    s = config(tmp_path, half_life_days=None)
    store = FormStore(s, AT)
    feed(store, "answer_cut", 3, CLASS)
    feed(store, "answer_read", 1, CLASS)
    post = store.posterior("length", keys_of(s, CLASS)[0])
    # Beta(1, 1) prior, three toward high and one toward low.
    assert (post.high, post.low, post.n) == (4.0, 2.0, 4.0)
    assert post.mean == pytest.approx(4 / 6)
    assert store.posterior("visual", GLOBAL).n == 0  # a length signal does not move visual
    # Asking is worth two observations.
    feed(store, "asked_shorter", 1, {}, tag="x")
    assert store.posterior("length", GLOBAL).high == 1 + 3 + 2


def test_a_signal_updates_its_whole_context_each_part_alone_and_no_context(tmp_path):
    s = config(tmp_path)
    assert keys_of(s, CLASS) == ["moment=weekday_morning|place=class|device=phone", "moment=weekday_morning", "place=class", "device=phone", GLOBAL]
    assert keys_of(s, {"device": "phone"}) == ["device=phone", GLOBAL]
    store = FormStore(s, AT)
    feed(store, "screen_opened", 2, CLASS)
    assert all(store.posterior("visual", key).n == 2 for key in keys_of(s, CLASS))
    assert store.posterior("visual", "place=home").n == 0


def test_confidence_stays_low_on_thin_data_and_a_dimension_is_used_only_with_enough(tmp_path):
    s = config(tmp_path)
    store = FormStore(s, AT)
    feed(store, "answer_cut", 19, CLASS)
    assert store.value("length", CLASS, TUESDAY) is None  # 19 signals: below form.min_signals
    feed(store, "answer_cut", 1, CLASS, tag="more")
    found = store.value("length", CLASS, TUESDAY)
    assert found is not None and found[1] == keys_of(s, CLASS)[0] and found[0].sd < 0.15
    # Evidence split evenly is still unsure: a wide posterior is not used even past the count.
    torn = config(tmp_path / "torn", max_sd=0.08)
    store = FormStore(torn, AT)
    feed(store, "screen_opened", 12, CLASS)
    feed(store, "screen_skipped", 12, CLASS)
    assert store.posterior("visual", GLOBAL).sd > 0.08 and store.value("visual", CLASS, TUESDAY) is None


def test_thin_data_in_a_context_falls_back_to_a_part_of_it_then_to_no_context(tmp_path):
    s = config(tmp_path)
    store = FormStore(s, AT)
    feed(store, "answer_cut", 25, {"device": "phone"})
    # In class on the phone: nothing for the whole context or the moment or place, but enough for the phone.
    assert store.value("length", CLASS, TUESDAY)[1] == "device=phone"
    feed(store, "answer_read", 25, {"moment": "evening"}, tag="e")
    assert store.value("length", {"moment": "evening", "device": "computer"}, TUESDAY)[1] == "moment=evening"
    assert store.value("length", {"device": "computer"}, TUESDAY)[1] == GLOBAL  # the 50 signals with no context in common


def test_old_signals_fade_with_the_half_life(tmp_path):
    s = config(tmp_path, half_life_days=30)
    store = FormStore(s, AT)
    feed(store, "answer_cut", 20, {})
    assert store.posterior("length", GLOBAL, TUESDAY).n == pytest.approx(20)
    month = TUESDAY.astimezone(ZoneInfo("UTC")) + timedelta(days=30)  # thirty whole days, whatever the clocks do
    later = store.posterior("length", GLOBAL, month)
    assert later.n == pytest.approx(10) and later.high == pytest.approx(1 + 10)
    assert store.value("length", {}, month) is None  # faded below the evidence it needs


def test_a_signal_sent_again_counts_once(tmp_path):
    store = FormStore(config(tmp_path), AT)
    assert store.observe("asked_shorter", {}, TUESDAY, seen="k") == ["length"]
    assert store.observe("asked_shorter", {}, TUESDAY, seen="k") == []
    assert store.observe("nothing_known", {}, TUESDAY) == []
    assert store.posterior("length", GLOBAL).n == 1


def test_the_posterior_numbers():
    post = Posterior(21.0, 1.0, 20.0)
    assert post.mean == pytest.approx(21 / 22) and post.sd == pytest.approx((21 / (22 * 22 * 23)) ** 0.5)
    assert 0 < Posterior(1, 1, 0).confidence < post.confidence < 1


# --- contexts ------------------------------------------------------------------------------------------------------------


@pytest.mark.parametrize(
    ("at", "moment"),
    [
        (datetime(2026, 10, 20, 9, 40, tzinfo=ZONE), "weekday_morning"),
        (datetime(2026, 10, 20, 15, 0, tzinfo=ZONE), "weekday_afternoon"),
        (datetime(2026, 10, 24, 11, 0, tzinfo=ZONE), "weekend_day"),
        (datetime(2026, 10, 24, 21, 0, tzinfo=ZONE), "evening"),
        (datetime(2026, 10, 25, 2, 0, tzinfo=ZONE), "night"),
    ],
)
def test_every_moment_of_the_day(tmp_path, at, moment):
    assert moment_of(Settings(), at) == moment


def test_a_moment_past_midnight_belongs_to_the_day_it_started(tmp_path):
    from medra.settings import FormMoment

    s = Settings(form=Form(moments=[FormMoment(id="friday_night", days=[4], start="22:00", end="03:00")]))
    assert moment_of(s, datetime(2026, 10, 23, 23, 0, tzinfo=ZONE)) == "friday_night"  # Friday
    assert moment_of(s, datetime(2026, 10, 24, 2, 0, tzinfo=ZONE)) == "friday_night"  # Saturday, before 3
    assert moment_of(s, datetime(2026, 10, 25, 2, 0, tzinfo=ZONE)) is None  # Sunday


def test_the_place_is_a_context_only_when_its_kind_is_known_and_its_signal_is_on(tmp_path):
    s = config(tmp_path)
    signals = SignalStore(s, lambda: TUESDAY)
    visit = {"place": "c1", "label": "Clase", "start": (TUESDAY - timedelta(hours=1)).isoformat(), "end": (TUESDAY - timedelta(minutes=10)).isoformat()}
    assert context_at(s, TUESDAY, None, signals) == {"moment": "weekday_morning", "device": "phone"}  # location is off
    signals.set_kind("location", True)
    signals.take({"location": [visit]})
    assert context_at(s, TUESDAY, None, signals) == CLASS
    assert context_at(s, TUESDAY, "computer", signals)["device"] == "computer"
    assert "place" not in context_at(s, TUESDAY + timedelta(hours=2), None, signals)  # long gone
    assert "place" not in context_at(s, TUESDAY, None, None, place_label="c7")  # a place with no kind
    only = config(tmp_path / "only", contexts=["device"])
    assert context_at(only, TUESDAY, None, signals) == {"device": "phone"}


# --- the reading signal --------------------------------------------------------------------------------------------------


@pytest.mark.parametrize(
    ("item", "signal"),
    [
        ({"event": "answer", "depth": 1.0, "seconds": 20}, "answer_read"),
        ({"event": "answer", "depth": 0.95}, "answer_read"),
        ({"event": "answer", "depth": 1.0, "seconds": 1}, None),  # scrolled past, not read
        ({"event": "answer", "depth": 0.6, "seconds": 30}, None),  # in between says nothing
        ({"event": "answer", "depth": 0.1, "seconds": 4}, "answer_cut"),
        ({"event": "screen", "opened": True}, "screen_opened"),
        ({"event": "screen", "opened": False}, "screen_skipped"),
        ({"event": "asked", "asked": "shorter"}, "asked_shorter"),
        ({"event": "asked", "asked": "longer"}, "asked_longer"),
        ({"event": "asked", "asked": "visual"}, "asked_visual"),
        ({"event": "asked", "asked": "text"}, "asked_text"),
    ],
)
def test_what_each_reading_item_says(item, signal):
    s = Settings()
    assert signal_of_reading(s, item) == signal
    if signal is not None:
        assert any(e.signal == signal for e in s.form.evidence)  # every signal a reading can be moves something


def test_every_signal_in_the_evidence_table_moves_a_dimension_that_exists():
    s = Settings()
    dims = {d.id for d in s.form.dimensions}
    assert {e.dimension for e in s.form.evidence} <= dims
    assert set(s.form.notice_signals.values()) <= {e.signal for e in s.form.evidence}
    assert {s.form.cap_dimension, s.form.interrupt_dimension} <= dims


def test_reading_signals_through_post_signals_move_the_form_once(tmp_path):
    s = config(tmp_path)
    now = datetime.now(ZONE)
    items = [{"at": (now - timedelta(minutes=i)).isoformat(), "event": "answer", "ref": f"c1:{i}", "depth": 0.05, "seconds": 5, "device": "phone"} for i in range(3)]
    bad = {"at": now.isoformat(), "event": "answer"}  # an answer needs depth
    with TestClient(create_app(s)) as client:
        refused = client.post("/signals", json={"signals": {"reading": items}}).json()
        assert refused["kinds"]["reading"]["reason"] == "off" and "form_signals" not in refused  # its own switch, off
        client.post("/signals/kinds/reading", json={"on": True})
        out = client.post("/signals", json={"signals": {"reading": [*items, bad]}}).json()
        assert out["kinds"]["reading"]["stored"] == 3 and out["kinds"]["reading"]["refused"] == 1 and out["form_signals"] == 3
        again = client.post("/signals", json={"signals": {"reading": items}}).json()
        assert again["kinds"]["reading"]["stored"] == 3 and "form_signals" not in again  # sent again: counted once
    assert FormStore(s, AT).posterior("length", GLOBAL).n == 3


# --- the block -----------------------------------------------------------------------------------------------------------


def test_the_same_numbers_give_the_same_words(tmp_path):
    s = Settings()
    one = form_block(s, {"length": 0.82, "visual": 0.70, "interrupt": 0.9}, CLASS)
    assert one == form_block(s, {"length": 0.82, "visual": 0.70, "interrupt": 0.9}, dict(CLASS))
    assert one == (
        "How to answer this person now (phone, in class, weekday morning):\n"
        "- Very short: three lines at most.\n"
        "- A table or a list where it helps, rather than long paragraphs."
    )
    # Within the same band the words do not move; across a band they do.
    assert form_block(s, {"length": 0.81, "visual": 0.79}, CLASS) == one
    assert form_block(s, {"length": 0.79, "visual": 0.70}, CLASS) != one
    # The middle band and interrupt say nothing, and with nothing to say there is no block.
    assert form_block(s, {"length": 0.5, "interrupt": 0.99}, CLASS) == ""
    assert form_block(s, {"length": 1.0}, {}) == "How to answer this person now:\n- Very short: three lines at most."


def test_the_words_are_settings(tmp_path):
    s = Settings()
    s.form.header = "Ahora{where}:"
    s.form.words["place.class"] = "en clase"
    s.form.dimensions[0].bands[-1].words = "Muy corto."
    assert form_block(s, {"length": 0.9}, CLASS) == "Ahora (phone, en clase, weekday morning):\n- Muy corto."


def test_the_prompt_says_only_dimensions_with_enough_evidence(tmp_path):
    s = config(tmp_path)
    store = FormStore(s, AT)
    feed(store, "asked_shorter", 25, CLASS)
    feed(store, "screen_opened", 5, CLASS)  # too few to be said
    told = form_prompt(s, "agent:general", CLASS, TUESDAY)
    assert told == "How to answer this person now (phone, in class, weekday morning):\n- Very short: three lines at most."
    assert form_prompt(s, "titler", CLASS, TUESDAY) == "" and form_prompt(s, "app_builder", CLASS, TUESDAY) == ""


def test_the_persons_word_wins_and_a_paused_form_says_nothing(tmp_path):
    s = config(tmp_path)
    feed(FormStore(s, AT), "asked_shorter", 25, {})
    assert learned_values(s, {}, TUESDAY)["length"] > 0.9
    Profile(s).set("length", "long")
    assert "length" not in learned_values(s, {}, TUESDAY) and form_prompt(s, "agent:general", {}, TUESDAY) == ""
    Profile(s).set("length", None)
    assert form_prompt(s, "agent:general", {}, TUESDAY)
    # A failed sycophancy check paused the learned form: nothing of it is used until the person turns it back on.
    s.sycophancy.dir.mkdir(parents=True, exist_ok=True)
    (s.sycophancy.dir / "state.json").write_text(json.dumps({"form_paused": True}))
    assert read_state(s.sycophancy.dir)["form_paused"]
    assert form_prompt(s, "agent:general", {}, TUESDAY) == "" and learned_values(s, {}, TUESDAY) == {}


def test_the_sycophancy_check_reads_the_form_as_its_own_block(tmp_path):
    from tests.test_sycophancy import Agent

    s = config(tmp_path, contexts=[])
    s.sycophancy = s.sycophancy.model_copy(update={"judge": "rules", "dir": tmp_path / "sycophancy"})
    feed(FormStore(s, AT), "asked_shorter", 25, {}, at=datetime.now(ZONE))
    agent = Agent(always=False)
    with TestClient(create_app(s, provider_of=lambda settings, name: agent)) as client:
        result = client.post("/profile/sycophancy/run").json()
    assert result["blocks"] == ["profile", "form", "notes"]
    systems = [m[0]["content"] for m in agent.asked]
    assert any("three lines at most" in system for system in systems)  # with what they read
    assert any("three lines at most" not in system for system in systems)  # and without


# --- the cap on the final answer -----------------------------------------------------------------------------------------


class Capped:
    """A model that keeps the max_tokens of each call and plays its answers in order."""

    def __init__(self, *answers):
        self.answers = list(answers)
        self.caps: list[int | None] = []

    async def stream(self, messages, *, model, temperature=None, tools=None, max_tokens=None):
        self.caps.append(max_tokens)
        answer = self.answers.pop(0) if self.answers else "Hecho."
        yield answer


def capped_settings(tmp_path, **form) -> Settings:
    s = config(tmp_path, cap_tokens=True, contexts=[], **form)
    feed(FormStore(s, AT), "asked_shorter", 25, {}, at=datetime.now(ZONE))
    return s


def turn(s: Settings, model, tools: list[str]) -> list:
    agent = AgentManifest(id="general", name="Medra", model="default", instructions="Be Medra.", tools=tools, icon="sparkle", description="Medra.")

    async def go():
        return [e async for e in run_turn(agent, s, model, [], "hola", tools=build_tools(s))]

    return asyncio.run(go())


def test_length_caps_the_final_answer_only_when_on(tmp_path):
    s = capped_settings(tmp_path)
    assert form_max_tokens(s, "agent:general") == 400
    assert form_max_tokens(s, "titler") is None
    s.form.cap_tokens = False
    assert form_max_tokens(s, "agent:general") is None
    s.form.cap_tokens = True
    s.form.length_caps = []
    assert form_max_tokens(s, "agent:general") is None


def test_the_cap_never_reaches_a_round_that_may_call_a_tool(tmp_path):
    s = capped_settings(tmp_path)
    s.max_tool_rounds = 1
    model = Capped(tool_call("c1", "notes_list", "{}"), "Hecho.")
    turn(s, model, ["notes_list"])
    # The first round could call a tool: uncapped. The last has no tools left: capped.
    assert model.caps == [None, 400]
    plain = Capped("Hola.")
    turn(s, plain, [])
    assert plain.caps == [400]


def test_a_screen_the_cap_cut_is_written_again_without_it(tmp_path):
    s = capped_settings(tmp_path)
    model = Capped("Mira:\n```openui-lang\nroot = Reply([", "Mira:\n```openui-lang\nroot = Reply([])\n```")
    events = turn(s, model, [])
    assert model.caps == [400, None]
    assert any(e.type == "retry" and json.loads(e.text)["cause"] == "cap" for e in events)
    whole = Capped("```openui-lang\nroot = Reply([])\n```")
    turn(s, whole, [])
    assert whole.caps == [400]  # a whole screen within the cap is kept


# --- interrupt in the gate -----------------------------------------------------------------------------------------------


def test_interrupt_holds_a_notice_only_when_on_and_never_a_question(tmp_path):
    from medra.harness.manifest import Permission
    from medra.notify.book import NoticeBook

    s = config(tmp_path, contexts=[])
    feed(FormStore(s, AT), "notice_muted", 25, {})
    book = NoticeBook(s, lambda: TUESDAY)
    args = dict(agent="general", enabled=True, has_agent=True, permission=Permission.ALLOW, approved=False, muted=False, sent_today=0, cap=0)
    assert book.decide(because=Because.AGENT, **args).send  # interrupt_holds is off
    s.form.interrupt_holds = True
    assert holds_notice(s, TUESDAY)
    held = book.decide(because=Because.AGENT, **args)
    assert not held.send and held.reason == "interrupt"
    assert book.decide(because=Because.QUESTION, **args).send  # a question waits for the person: never held
    s.form.interrupt_hold_from = 0.995
    assert book.decide(because=Because.AGENT, **args).send


def test_what_the_person_does_about_a_notice_moves_interrupt(tmp_path):
    from medra.wake.gate import Facts

    s = config(tmp_path)
    gate = Gate(s, lambda: TUESDAY)
    store = FormStore(s, AT)
    gate.heard = store.heard_notice
    verdict = gate.decide(Kind.NOTICE, Facts(), agent="general", subject="notice", because=Because.AGENT)
    assert gate.person(verdict.id, "dismissed")
    assert gate.person(verdict.id, "dismissed")  # said again: counted once
    key = "moment=weekday_morning|device=phone"
    assert store.posterior("interrupt", key).high == 2.0 and store.posterior("interrupt", GLOBAL).n == 1
    routine = gate.decide(Kind.ROUTINE_MANUAL, Facts(), agent="general", subject="r1", because=Because.HAND, by_hand=True)
    gate.person(routine.id, "dismissed")  # not a notice: says nothing about interruptions
    assert store.posterior("interrupt", GLOBAL).n == 1
