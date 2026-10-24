"""The gate: one place that decides every kind of wake and notice, by today's rules, with the same results as before it
existed; the decision log with its features; outcomes filled in later; why a wake happened; and the counts."""

import json
from datetime import timedelta
from itertools import product

import pytest
from fastapi.testclient import TestClient

from medra.harness.manifest import Permission
from medra.learning.store import SignalStore
from medra.notify.book import SENT, decide_notice
from medra.providers.arguments import tool_call
from medra.server import create_app
from medra.settings import Settings
from medra.wake.gate import FEATURES_VERSION, LABELS, RULES, Because, Facts, Kind, Rule, Then, day_of, label_of, rules
from medra.wake.routines import EventKind, EventRule, Schedule
from medra.wake.waker import current_routine

from tests.test_wake import Model, World, _events, at, server_settings, wait_for

# --- today's rules, as they were written before the gate ---------------------------------------------------------------


def before_time(f: Facts) -> tuple:
    """Waker.tick and Waker.wake for a slot, before the gate."""
    if f.quiet:
        return ("hold",)
    if f.missed:
        return ("skip", "missed")
    if not f.enabled:
        return ("skip", "off")
    if not f.active:
        return ("skip", "agent_paused")
    if f.cap and f.count_today >= f.cap:
        return ("skip", "cap")
    if f.running:
        return ("skip", "still_running")
    return ("go",)


def before_event(f: Facts) -> tuple:
    """Waker.emit and Waker.wake for an event, before the gate: off and a cooldown wake nobody and log nothing."""
    if not f.enabled or f.cooling:
        return ("drop",)
    if f.quiet:
        return ("skip", "quiet")
    if not f.active:
        return ("skip", "agent_paused")
    if f.cap and f.count_today >= f.cap:
        return ("skip", "cap")
    if f.running:
        return ("skip", "still_running")
    return ("go",)


def before_manual(f: Facts) -> tuple:
    """Waker.wake by hand, before the gate: the person asked, so only a paused agent or a run still going hold it."""
    if not f.active:
        return ("skip", "agent_paused")
    if f.running:
        return ("skip", "still_running")
    return ("go",)


def before_steps(f: Facts) -> tuple:
    """A routine with fixed steps (medra/steps.py), new with the steps: no daily cap; off skips, a cooldown drops, quiet
    hours hold the slot (the waker says not quiet for `quiet: ignore`), then a slot past its short window, a paused agent
    and its steps still running."""
    if not f.enabled:
        return ("skip", "off")
    if f.cooling:
        return ("drop",)
    if f.quiet:
        return ("hold",)
    if f.missed:
        return ("skip", "missed")
    if not f.active:
        return ("skip", "agent_paused")
    if f.running:
        return ("skip", "still_running")
    return ("go",)


def before_morning(f: Facts) -> tuple:
    """morning.due once the summary is on, its time came and today's is not made: only a time too old holds it."""
    return ("drop",) if f.missed else ("go",)


def before_learning(f: Facts) -> tuple:
    """Learner.run once the consolidation is due: only a slot past its catch-up window holds it (medra/schedule.py, V3)."""
    return ("skip", "missed") if f.missed else ("go",)


def before_digest(f: Facts) -> tuple:
    """A conversation digest (memory/digest.py), new with the gate: off holds it, and so does the night's cap."""
    if not f.enabled:
        return ("skip", "off")
    if f.cap and f.count_today >= f.cap:
        return ("skip", "cap")
    return ("go",)


def before_sycophancy(f: Facts) -> tuple:
    """The sycophancy check (medra/sycophancy.py), new with the gate: a slot past its catch-up window (V3) and off hold it.
    By hand it runs even off."""
    if f.missed:
        return ("skip", "missed")
    return ("skip", "off") if not f.enabled else ("go",)


def before_notice(f: Facts) -> tuple:
    """notify/book.decide_notice before the gate."""
    if not f.enabled:
        return ("skip", "off")
    if not f.has_agent:
        return ("skip", "no_agent")
    if not f.granted:
        return ("skip", "not_granted")
    if f.muted:
        return ("skip", "muted")
    if f.quiet:
        return ("skip", "quiet")
    if f.cap and f.count_today >= f.cap:
        return ("skip", "cap")
    # New with the learned form (medra/form.py): last, it may only hold what every other rule let through.
    if f.interrupt:
        return ("skip", "interrupt")
    return ("go",)


BEFORE = {
    Kind.ROUTINE_TIME: before_time,
    Kind.ROUTINE_EVENT: before_event,
    Kind.ROUTINE_MANUAL: before_manual,
    Kind.ROUTINE_STEPS: before_steps,
    Kind.MORNING: before_morning,
    Kind.LEARNING: before_learning,
    Kind.NOTICE: before_notice,
    Kind.DIGEST: before_digest,
    # Note proposals from a summary (memory/proposals.py), new with the gate: the same rules as a digest.
    Kind.PROPOSAL: before_digest,
    Kind.SYCOPHANCY: before_sycophancy,
}


def every_facts():
    """Every combination of what the rules look at, with the count below, at and above the cap and no cap at all."""
    for enabled, quiet, cooling, missed, active, running, has_agent, granted, muted, interrupt, (count, cap) in product(
        *([(True, False)] * 10), [(0, 2), (1, 2), (2, 2), (3, 2), (5, 0)]
    ):
        yield Facts(enabled=enabled, quiet=quiet, cooling=cooling, missed=missed, active=active, running=running, has_agent=has_agent, granted=granted, muted=muted, interrupt=interrupt, count_today=count, cap=cap)


def shape(verdict) -> tuple:
    if verdict.then is Then.GO:
        return ("go",)
    if verdict.then in (Then.HOLD, Then.DROP):
        return (str(verdict.then),)
    return ("skip", str(verdict.rule))


@pytest.mark.parametrize("kind", list(Kind))
def test_every_kind_decides_as_it_did_before_the_gate(kind):
    """The table of every kind against every combination of facts: the gate's first layer is today's rules, unchanged."""
    for facts in every_facts():
        verdict = rules(kind, facts)
        assert shape(verdict) == BEFORE[kind](facts), (kind, facts, verdict)
        assert verdict.go == (verdict.then is Then.GO)


def test_every_kind_has_its_rules_and_every_rule_and_reason_has_its_words():
    assert set(RULES) == set(Kind) == set(BEFORE)
    for code in ("en", "es"):
        words = Settings().gate.words[code]
        assert {f"rule.{r}" for r in Rule} <= set(words), code
        assert {f"because.{b}" for b in Because} <= set(words), code
        assert {f"label.{label}" for label in LABELS} <= set(words), code
        assert {f"event.{e}" for e in EventKind} <= set(words), code
        assert {f"decision.{t}" for t in Then} <= set(words), code


@pytest.mark.parametrize(
    ("change", "send", "reason"),
    [
        ({}, True, SENT),
        ({"enabled": False}, False, "off"),
        ({"permission": Permission.ASK, "approved": False}, False, "not_granted"),
        ({"muted": True}, False, "muted"),
        ({"sent_today": 10}, False, "cap"),
    ],
)
def test_the_notice_rule_is_the_gate_s(change, send, reason):
    base = dict(enabled=True, has_agent=True, permission=Permission.ALLOW, approved=False, muted=False, now=at(19, 12), quiet_hours="23:00-07:00", sent_today=0, cap=10)
    verdict = decide_notice(**{**base, **change})
    assert (verdict.send, verdict.reason) == (send, reason)


# --- the log -------------------------------------------------------------------------------------------------------------


def decisions(w: World) -> list[dict]:
    return w.waker.gate.log.since("2000-01-01")


@pytest.mark.anyio
async def test_a_slot_s_wake_is_logged_with_its_features_and_its_row_points_to_it(tmp_path):
    w = World(tmp_path, at(19, 7))
    r = w.routine(schedule=Schedule(kind="day", at="08:00"))
    [woke] = await w.tick(at(19, 8, 0, 20))
    [d] = decisions(w)
    assert woke["decision"] == d["id"] and day_of(d["id"]) == "2026-10-19"
    assert (tmp_path / "gate" / "decisions-2026-10-19.jsonl").exists()
    assert d["v"] == FEATURES_VERSION and d["kind"] == "routine_time" and d["because"] == "schedule"
    assert (d["agent"], d["subject"], d["rule"], d["decision"], d["layer"]) == ("general", r.id, "allowed", "go", "rules")
    assert d["context"]["slot"] == "2026-10-19T08:00+02:00" and d["context"]["wake"] == woke["id"]
    f = d["features"]
    assert (f["hour"], f["weekday"], f["minutes_since_wake"], f["wakes_today"], f["history"]) == (8, 0, None, 0, [])
    # Nothing is known of the phone while its signals are off: missing is null, not a guess.
    assert (f["screen"], f["screen_minutes"], f["place"], f["place_minutes"]) == (None, None, None, None)

    [again] = await w.tick(at(20, 8, 0, 20))
    later = decisions(w)[-1]
    assert later["features"]["minutes_since_wake"] == 24 * 60 and later["features"]["history"] == ["pending"]
    assert again["decision"] == later["id"]


@pytest.mark.anyio
async def test_a_slot_held_by_quiet_hours_is_logged_once_and_then_goes(tmp_path):
    w = World(tmp_path, at(18, 20), quiet="23:00-07:00")
    w.routine(schedule=Schedule(kind="day", at="06:00"))
    for minute in range(0, 30, 5):
        assert await w.tick(at(19, 6, minute, 10)) == []
    [woke] = await w.tick(at(19, 7, 0, 10))
    assert [(d["rule"], d["decision"]) for d in decisions(w)] == [("quiet", "hold"), ("allowed", "go")]
    assert decisions(w)[0]["facts"]["quiet_hours"] == "23:00-07:00" and woke["outcome"] == "running"


@pytest.mark.anyio
async def test_skips_are_decisions_and_their_wake_rows_point_to_them(tmp_path):
    w = World(tmp_path, at(19, 7), wake_max_per_day=1)
    w.routine(schedule=Schedule(kind="cron", cron="0 * * * *"))
    await w.tick(at(19, 8, 0, 5))
    [skipped] = await w.tick(at(19, 9, 0, 5))
    capped = decisions(w)[-1]
    assert skipped["reason"] == "cap" and skipped["decision"] == capped["id"]
    assert (capped["rule"], capped["decision"], capped["facts"]["cap"], capped["facts"]["count_today"]) == ("cap", "skip", 1, 1)


@pytest.mark.anyio
async def test_a_burst_of_events_is_one_wake_and_one_cooldown_decision(tmp_path):
    w = World(tmp_path, at(19, 12))
    w.routine(events=[EventRule(kind=EventKind.APP_ENTRY, match={"app": "agua"})])
    assert len(w.waker.emit("app_entry", app="agua")) == 1
    for _ in range(5):
        assert w.waker.emit("app_entry", app="agua") == []
    rows = decisions(w)
    assert [(d["rule"], d["decision"]) for d in rows] == [("allowed", "go"), ("cooldown", "drop")]
    assert rows[0]["because"] == "event" and rows[0]["context"]["event"] == "app_entry" and rows[0]["context"]["detail"] == {"app": "agua"}


@pytest.mark.anyio
async def test_events_while_waking_is_off_wake_nobody_and_say_so_once_a_day(tmp_path):
    w = World(tmp_path, at(19, 12), wake_enabled=False)
    w.routine(events=[EventRule(kind=EventKind.NOTE_WRITTEN)])
    assert w.waker.emit("note_written", note="Compra") == []
    w.now = at(19, 13)
    assert w.waker.emit("note_written", note="Compra") == []
    assert [(d["rule"], d["decision"]) for d in decisions(w)] == [("off", "drop")]
    assert w.waker.log.rows() == [] and w.began == []


@pytest.mark.anyio
async def test_a_wake_by_hand_is_the_person_s_and_said_so(tmp_path):
    w = World(tmp_path, at(19, 23, 30), quiet="23:00-07:00")
    r = w.routine(schedule=Schedule(kind="day", at="08:00"))
    row = await w.waker.wake(r, {"kind": "manual"})
    [d] = decisions(w)
    assert row["outcome"] == "running" and (d["kind"], d["because"], d["rule"]) == ("routine_manual", "hand", "by_hand")


@pytest.mark.anyio
async def test_the_log_can_be_turned_off_and_nothing_else_changes(tmp_path):
    w = World(tmp_path, at(19, 7), gate={"log": False})
    w.routine(schedule=Schedule(kind="day", at="08:00"))
    [woke] = await w.tick(at(19, 8, 0, 20))
    assert woke["outcome"] == "running" and "decision" not in woke and decisions(w) == []


@pytest.mark.anyio
async def test_the_phone_s_screen_and_place_are_features_only_while_their_signals_are_on(tmp_path):
    w = World(tmp_path, at(19, 7))
    store = SignalStore(w.settings, lambda: w.now)
    w.waker.gate.signals = store
    w.routine(schedule=Schedule(kind="day", at="08:00"))
    store.set_kind("screen", True)
    store.set_kind("location", True)
    store.take({"screen": [{"at": at(19, 7, 40).isoformat(), "state": "on"}], "location": [{"place": "p1", "label": "Casa", "start": at(18, 20).isoformat(), "end": at(19, 7, 30).isoformat()}]})
    await w.tick(at(19, 8, 0, 20))
    f = decisions(w)[-1]["features"]
    assert (f["screen"], f["screen_minutes"], f["place"], f["place_minutes"]) == ("on", 20, "Casa", 30)
    store.set_kind("screen", False)
    store.set_kind("location", False)
    await w.tick(at(20, 8, 0, 20))
    f = decisions(w)[-1]["features"]
    assert (f["screen"], f["place"]) == (None, None)


# --- outcomes ------------------------------------------------------------------------------------------------------------


class Events:
    """A routine's conversation as the gate reads it."""

    def __init__(self, events):
        self.list = events

    def events(self, conversation):
        return self.list


@pytest.mark.parametrize(
    ("went", "ran", "produced", "person", "settled", "label"),
    [
        (False, False, [], [], True, "not_run"),
        (True, False, [], [], True, "not_run"),
        (True, True, ["changed"], ["accepted"], False, "acted"),
        (True, True, [], ["replied", "opened"], True, "acted"),
        (True, True, ["notice"], ["opened", "dismissed"], True, "opened"),
        (True, True, [], ["seen"], True, "seen"),
        (True, True, ["notice"], ["dismissed"], True, "dismissed"),
        (True, True, ["notice"], ["muted"], True, "muted"),
        (True, True, ["note"], [], False, "pending"),
        (True, True, ["note"], [], True, "produced"),
        (True, True, [], ["shown"], True, "nothing"),
        (True, True, [], [], True, "nothing"),
    ],
)
def test_one_label_for_what_came_of_a_decision(went, ran, produced, person, settled, label):
    assert label_of(went, ran, produced, person, settled) == label


@pytest.mark.anyio
async def test_what_a_woken_run_produced_and_what_the_person_did_settle_into_its_label(tmp_path):
    w = World(tmp_path, at(19, 7))
    gate = w.waker.gate
    r = w.routine(schedule=Schedule(kind="day", at="08:00"))
    [woke] = await w.tick(at(19, 8, 0, 20))
    # The run writes a note: what it causes is what it produced, and it wakes nobody.
    token = current_routine.set(r.id)
    try:
        assert w.waker.emit("note_written", note="Compra") == []
    finally:
        current_routine.reset(token)
    gate.writes = lambda tool: tool == "notes_add"
    gate.runs = Events(
        [
            {"type": "message", "run": woke["run"], "at": at(19, 8, 0, 20).isoformat()},
            {"type": "step", "run": woke["run"], "text": json.dumps({"tool": "notes_add"})},
            {"type": "step", "run": woke["run"], "text": json.dumps({"tool": "notes_read"})},
            {"type": "ask", "run": woke["run"], "text": json.dumps({"id": "q1"})},
            {"type": "answered", "run": woke["run"], "text": json.dumps({"id": "q1", "allow": True})},
        ]
    )
    [d] = decisions(w)
    now = gate.outcome(d, woke)
    assert (now["label"], sorted(now["produced"]), now["person"], now["settled"]) == ("acted", ["changed", "note", "proposal"], ["accepted"], False)

    w.now = at(20, 8, 0, 30)
    assert gate.settle(force=True) == 1
    [d] = decisions(w)[:1]
    assert d["outcome"]["label"] == "acted" and d["outcome"]["settled"] is True
    # Settled is settled: what happens later does not change it.
    gate.runs = Events([])
    assert gate.outcome(d, woke)["label"] == "acted"
    assert gate.settle(force=True) == 0


@pytest.mark.anyio
async def test_a_wake_nobody_looked_at_settles_as_nothing_and_a_question_turned_down_as_dismissed(tmp_path):
    w = World(tmp_path, at(19, 7))
    gate = w.waker.gate
    w.routine(schedule=Schedule(kind="cron", cron="0 8,9 * * *"))
    [first] = await w.tick(at(19, 8, 0, 20))
    [second] = await w.tick(at(19, 9, 0, 20))
    gate.runs = Events([{"type": "answered", "run": second["run"], "text": json.dumps({"id": "q", "allow": False})}])
    w.now = at(20, 10)
    assert gate.settle(force=True) == 2
    labels = {d["id"]: d["outcome"]["label"] for d in decisions(w)}
    assert labels == {first["decision"]: "nothing", second["decision"]: "dismissed"}
    stats = gate.stats(7, 3)
    assert stats["total"]["considered"] == 2 and stats["total"]["outcomes"] == {"nothing": 1, "dismissed": 1}
    assert stats["by_agent"]["general"]["went"] == 2 and set(stats["by_hour"]) == {"06-09", "09-12"}
    assert stats["by_kind"]["routine_time"]["rules"] == {"allowed": 2}


def test_what_the_gate_keeps_is_swept_after_its_days(tmp_path):
    w = World(tmp_path, at(19, 7), gate={"keep_days": 2})
    folder = tmp_path / "gate"
    folder.mkdir()
    (folder / "decisions-2026-10-10.jsonl").write_text("")
    w.now = at(19, 12)
    w.waker.gate.settle(force=True)
    assert not (folder / "decisions-2026-10-10.jsonl").exists()


# --- through the server --------------------------------------------------------------------------------------------------


def test_why_a_wake_happened_comes_with_the_wake_log_in_the_person_s_words(tmp_path):
    model = Model(tool_call("c1", "notes_add", '{"name": "Compra", "text": "pan"}'), "Apunté pan en la compra.")
    with TestClient(create_app(server_settings(tmp_path), provider_of=lambda s, name: model)) as client:
        routine = client.post("/agents/general/routines", json={"name": "Compra", "prompt": "Apunta pan en la compra.", "schedule": {"kind": "day", "at": "08:00"}}).json()
        client.post(f"/agents/general/routines/{routine['id']}/wake")
        [row] = wait_for(client, lambda rows: rows[0]["outcome"] == "waiting")
        asked = next(json.loads(e["text"]) for e in _events(client, routine["conversation"]) if e["type"] == "ask")
        client.post("/approve", json={"id": asked["id"], "allow": True})
        wait_for(client, lambda rows: rows[0]["outcome"] == "done")

        [row] = client.get("/wakes", params={"lang": "es"}).json()
        why = row["why"]
        assert (why["kind"], why["because"], why["rule"], why["went"], why["layer"]) == ("routine_manual", "hand", "by_hand", True, "rules")
        assert why["says"]["because"] == "Lo despertaste tú" and why["says"]["rule"] == "Lo pediste tú, así que ninguna regla lo frena"
        assert why["says"]["known"][-1] == "La primera vez que se despertaba" and " a las " in why["says"]["known"][0]
        assert why["outcome"]["label"] == "acted" and "changed" in why["outcome"]["produced"] and "proposal" in why["outcome"]["produced"]
        assert why["says"]["outcome"] == "respondiste"
        english = client.get("/wakes", params={"lang": "en"}).json()[0]["why"]["says"]
        assert english["because"] == "You woke it"

        [decision] = client.get("/decisions").json()
        assert decision["id"] == row["decision"] and decision["outcome"]["label"] == "acted"
        stats = client.get("/decisions/stats", params={"days": 1}).json()
        assert stats["by_agent"]["general"]["went"] == 1 and stats["total"]["outcomes"] == {"pending": 1}


def test_the_phone_says_what_the_person_did_with_a_notification(tmp_path):
    model = Model(tool_call("c1", "notify", '{"title": "Tu resumen", "line": "Nada pendiente."}'), "Te he avisado.")
    settings = server_settings(tmp_path, notify_dir=tmp_path / "notifications")
    with TestClient(create_app(settings, provider_of=lambda s, name: model)) as client:
        routine = client.post("/agents/general/routines", json={"name": "Resumen", "prompt": "Avísame.", "schedule": {"kind": "day", "at": "08:00"}}).json()
        client.post(f"/agents/general/routines/{routine['id']}/wake")
        [wake] = wait_for(client, lambda rows: rows[0]["outcome"] == "done")
        [notice] = client.get("/notifications").json()
        assert notice["decision"]

        said = client.post("/notifications/outcome", json={"outcomes": [{"id": notice["id"], "what": "opened", "at": "2026-10-23T08:01:00+02:00"}, {"id": "nope", "what": "opened"}]})
        assert said.json() == {"recorded": [notice["id"]]}
        # Sent again by a phone that did not hear the answer: nothing changes.
        assert client.post("/notifications/outcome", json={"outcomes": [{"id": notice["id"], "what": "opened"}]}).json() == {"recorded": [notice["id"]]}
        assert client.post("/notifications/outcome", json={"outcomes": [{"id": notice["id"], "what": "loved"}]}).status_code == 400
        assert client.post("/notifications/outcome", json={"outcomes": "x"}).status_code == 400

        rows = {d["id"]: d for d in client.get("/decisions").json()}
        sent = rows[notice["decision"]]
        assert (sent["kind"], sent["because"], sent["rule"], sent["decision"]) == ("notice", "agent", "allowed", "go")
        assert sent["person"] == ["opened"] and sent["outcome"]["label"] == "opened" and sent["context"]["run"] == wake["run"]
        # The routine's wake knows its notice was sent and opened.
        woke = rows[wake["decision"]]["outcome"]
        assert "notice" in woke["produced"] and "opened" in woke["person"] and woke["label"] == "opened"


def test_a_held_notice_is_a_decision_too(tmp_path):
    model = Model(tool_call("c1", "notify", '{"title": "Hola"}'), "Hecho.")
    settings = server_settings(tmp_path, notify_dir=tmp_path / "notifications", notify_enabled=False)
    with TestClient(create_app(settings, provider_of=lambda s, name: model)) as client:
        routine = client.post("/agents/general/routines", json={"name": "Hola", "prompt": "Saluda.", "schedule": {"kind": "day", "at": "08:00"}}).json()
        client.post(f"/agents/general/routines/{routine['id']}/wake")
        wait_for(client, lambda rows: rows[0]["outcome"] == "done")
        [notice] = client.get("/notifications").json()
        held = next(d for d in client.get("/decisions").json() if d["kind"] == "notice")
        assert notice["reason"] == "off" and held["id"] == notice["decision"] and (held["rule"], held["decision"]) == ("off", "skip")
        assert held["outcome"]["label"] == "not_run"


def test_the_morning_summary_and_learning_go_through_the_gate(tmp_path):
    from medra.learning.consolidate import Learner
    from medra.learning.facts import FactBook
    from medra.memory.book import MemoryBook
    from medra.morning import MorningBook, MorningSummary
    from medra.wake.gate import Gate

    now = at(19, 9)
    settings = Settings(agents_dir=tmp_path / "agents", wake_dir=tmp_path / "wakes", notes_dir=tmp_path / "notes")
    gate = Gate(settings, lambda: now)
    rows: list[dict] = []
    summary = MorningSummary(settings, MorningBook(settings), lambda: now, None, None, None, lambda day: None, None, rows.append, gate)
    # Its time passed too long ago: the gate drops it, once a day, and nothing is made.
    summary.book.choose({"on": True, "at": "07:00"})
    settings.morning.catch_up_hours = 1
    import asyncio

    assert asyncio.run(summary.tick()) is None and asyncio.run(summary.tick()) is None
    [dropped] = gate.log.since("2000-01-01")
    assert (dropped["kind"], dropped["rule"], dropped["decision"], dropped["subject"]) == ("morning", "missed", "drop", "morning")

    learner = Learner(settings, SignalStore(settings, lambda: now), FactBook(settings, lambda: now), MemoryBook(settings.notes_dir), lambda: now, rows.append, gate)
    asyncio.run(learner.make("manual"))
    learned = gate.log.since("2000-01-01")[-1]
    assert (learned["kind"], learned["because"], learned["rule"]) == ("learning", "hand", "by_hand")
    assert rows[0]["decision"] == learned["id"]
    assert gate.outcome(learned, {**rows[0], **rows[-1]}, now=now + timedelta(days=2))["label"] == "produced"
