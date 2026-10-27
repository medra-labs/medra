"""Every optional piece of Medra off, one at a time (medra/features.py, batch V1 of docs/plans/v1-and-phase-6.md).

The table of features is walked whole. With any one feature off, and every other one on, a chat turn, a routine, GET
/offers and the nightly consolidation still work, the feature shows off on GET /features, and nothing of it happens: no
file it keeps is written, no host it sends to is called, no prompt it adds is sent. Each feature also names the older
tests that prove its own off in detail (OLDER), so they are reused here rather than written again."""

import importlib
import sys
from datetime import datetime, timedelta
from pathlib import Path
from typing import Any

import httpx
import pytest
from fastapi.testclient import TestClient

from medra.features import FEATURES, Now, dependents, destinations, ids_of, is_on, setting
from medra.learning.kinds import KINDS
from medra.server import create_app
from medra.settings import Connector, Settings

from tests.test_learning import sample
from tests.test_wake import Model, server_settings, wait_for

FAKE_MCP = str(Path(__file__).with_name("fake_mcp.py"))

# What turns each feature on in this test: values, as the person or medra.toml would set them. Values that would need a
# real outside service are kept inside: the places provider is called but the network is closed below; the meaning of
# the router and of the notes' search would download a model, so they stay on words only.
ON: dict[str, dict[str, Any]] = {
    "learning": {"learning.enabled": True},
    **{f"signal.{k}": {f"learning.{k}.on": True} for k in KINDS},
    **{f"learner.{n}": {f"learning.{n}.on": True} for n in ("sleep", "routines", "apps", "day")},
    "learning.inferred": {"learning.inferred.on": True},
    "learning.alarm": {"learning.alarm.on": True},
    "alarm_clock": {"alarm_clock.mode": "shadow"},
    "learning.sleep.hmm": {"learning.sleep.hmm.on": True},
    "learning.visits": {"learning.visits.on": True},
    "learning.visits.events": {"learning.visits.events": True},
    "learning.places": {"learning.places.provider": "osm"},
    "learning.places.ask": {"learning.places.ask": "as_it_comes"},
    "learning.segments": {"learning.segments.on": True},
    "learning.segments.refine": {"learning.segments.refine.on": True},
    "morning": {"morning.enabled": True, "morning.on": True},
    "offers": {"offers.enabled": True},
    "routines": {"wake_enabled": True},
    "steps": {"steps.on": True},
    "notify": {"notify_enabled": True},
    "day_card": {"proactive_enabled": True},
    "day_card.schedule": {"proactive_schedule": True},
    "connectors": {"connectors": [Connector(name="fake", transport="stdio", command=sys.executable, args=[FAKE_MCP, "stdio"])]},
    "memory.provenance": {"memory_provenance": True},
    "memory.invalidate": {"memory_invalidate": True},
    "memory.view": {"memory_view.on": True},
    "memory.digest": {"memory_digest.on": True},
    "memory.proposals": {"memory_proposals.on": True},
    "memory.search": {"memory_search.mode": "bm25"},
    "router": {"router.enabled": True, "router.embeddings": False},
    "router.llm": {"router.llm": True},
    "router.share_text": {"router.share_text": True},
    "gate.log": {"gate.log": True},
    # Fitted at 00:00 with a whole day of catch-up, so the night's fit is made at start whatever the time the test runs: a
    # new server never catches up a night from before it existed (medra/schedule.py).
    "gate.model": {"gate.model.mode": "shadow", "gate.model.fit_at": "00:00", "gate.model.fit_catch_up_hours": 24},
    **{f"capabilities.{c}": {f"capabilities.{c}.on": True} for c in ("ocr", "listen", "speak", "translate")},
    "form": {"form.on": True},
    "form.cap_tokens": {"form.cap_tokens": True},
    "form.interrupt_holds": {"form.interrupt_holds": True},
    "form.compare": {"form.compare.on": True},
    "sycophancy": {"sycophancy.on": True},
    "backup": {"backup.on": True},
    "phone_control": {"phone_control.on": True},
}

# The older tests that prove each feature's own off in detail, as "module::test". A feature with none is proven by the
# table test here alone.
OLDER: dict[str, list[str]] = {
    "learning": ["test_learning::test_a_server_that_takes_no_signals_refuses_every_kind"],
    **{f"signal.{k}": ["test_learning::test_a_kind_that_is_off_is_refused_and_nothing_is_stored"] for k in KINDS},
    **{f"learner.{n}": ["test_learning::test_nothing_learns_until_the_person_turns_it_on"] for n in ("sleep", "routines", "apps", "day")},
    "learning.inferred": ["test_visits::test_nothing_is_found_without_the_persons_points_or_the_settings"],
    "learning.alarm": ["test_learning::test_the_adviser_is_told_tomorrows_alarm_for_its_night_review_and_only_while_it_is_on"],
    "alarm_clock": ["test_alarm_clock::test_off_works_out_nothing_and_says_nothing"],
    "learning.sleep.hmm": [],
    "learning.visits": ["test_visits::test_nothing_is_found_without_the_persons_points_or_the_settings"],
    "learning.visits.events": ["test_segments::test_an_old_visit_or_visits_off_say_nothing"],
    "learning.places": ["test_naming::test_off_sends_nothing_and_the_cache_still_names"],
    "learning.places.ask": ["test_memory_view::test_how_medra_asks_is_a_setting"],
    "learning.segments": ["test_segments::test_a_segment_is_made_only_from_what_the_person_allows"],
    "learning.segments.refine": ["test_segments::test_the_model_never_labels_unless_the_person_turns_it_on"],
    "morning": ["test_morning::test_it_is_never_due_when_the_server_turned_it_off", "test_morning::test_before_its_time_there_is_no_card_for_today_and_turned_off_the_day_card_is_back"],
    "offers": [],
    "routines": ["test_gate::test_events_while_waking_is_off_wake_nobody_and_say_so_once_a_day"],
    "steps": ["test_routine_steps::test_off_runs_no_step"],
    "notify": ["test_gate::test_a_held_notice_is_a_decision_too"],
    "day_card": ["test_proactive::test_when_disabled_both_endpoints_answer_404_and_the_model_is_not_called"],
    "day_card.schedule": [],
    "connectors": [],
    "memory.provenance": ["test_memory_origin::test_with_the_switches_off_nothing_new_is_kept"],
    "memory.invalidate": ["test_memory_origin::test_with_the_switches_off_nothing_new_is_kept"],
    "memory.view": ["test_memory_view::test_off_the_view_is_not_there"],
    "memory.digest": ["test_digest::test_off_nothing_is_read_or_asked"],
    "memory.proposals": ["test_note_proposals::test_off_nothing_is_asked"],
    "memory.search": ["test_search::test_without_the_extra_notes_search_answers_exactly_as_before"],
    "router": ["test_router::test_notifications_wake_nobody_with_the_router_off"],
    "router.llm": ["test_router::test_the_fixture_by_words_only_never_wakes_the_wrong_agent"],
    "router.share_text": ["test_router::test_notifications_wake_nobody_when_off_unheard_old_repeated_or_with_text_kept_out"],
    "gate.log": ["test_gate::test_the_log_can_be_turned_off_and_nothing_else_changes"],
    "gate.model": ["test_wake_model::test_off_fits_nothing_and_says_nothing"],
    **{f"capabilities.{c}": ["test_capabilities::test_one_rule_over_every_capability_caller_and_state", "test_capabilities::test_agents_get_a_phone_action_only_for_the_capabilities_that_are_on"] for c in ("ocr", "listen", "speak", "translate")},
    "form": ["test_form::test_off_by_default_nothing_moves_and_nothing_is_said"],
    "form.cap_tokens": ["test_form::test_length_caps_the_final_answer_only_when_on"],
    "form.interrupt_holds": ["test_form::test_interrupt_holds_a_notice_only_when_on_and_never_a_question"],
    "form.compare": ["test_form_compare::test_off_by_default", "test_form_compare::test_nothing_is_counted_while_off_and_old_days_are_dropped"],
    "sycophancy": ["test_sycophancy::test_it_goes_through_the_gate_and_off_holds_only_a_scheduled_run"],
    "backup": ["test_backup::test_off_makes_no_copy"],
    "phone_control": ["test_screen::test_the_settings_keep_it_off_and_ask_before_a_step_that_commits"],
}


def put(settings: Settings, name: str, value: Any) -> None:
    *owner, last = name.split(".")
    setattr(setting(settings, ".".join(owner)) if owner else settings, last, value)


def settings_with(tmp_path, off: str | None) -> Settings:
    """Every feature on, then [off] and every feature that needs it off."""
    s = server_settings(tmp_path, notify_dir=tmp_path / "notifications")
    s.learning.dir = tmp_path / "learning"
    for values in ON.values():
        for name, value in values.items():
            put(s, name, value)
    for f in [ids_of[off], *(ids_of[d] for d in dependents(off))] if off else []:
        for name, value in f.off.items():
            put(s, name, value)
    return s


class Network:
    """Every request the server makes over httpx, refused: nothing leaves the test, and the hosts asked are kept."""

    def __init__(self, monkeypatch):
        self.hosts: list[str] = []

        def refuse(client, request, *a, **kw):
            self.hosts.append(request.url.host)
            raise httpx.ConnectError("closed in the test", request=request)

        async def refuse_async(client, request, *a, **kw):
            return refuse(client, request)

        monkeypatch.setattr(httpx.Client, "send", refuse)
        monkeypatch.setattr(httpx.AsyncClient, "send", refuse_async)


def files(root: Path) -> set[str]:
    return {str(p.relative_to(root)) for p in root.rglob("*") if p.is_file()}


def run_everything(tmp_path, settings: Settings, model: Model) -> dict[str, Any]:
    """A day in short: signals of every kind, a chat turn, a routine woken by hand, the offers and the consolidation."""
    out: dict[str, Any] = {}
    with TestClient(create_app(settings, provider_of=lambda s, name: model)) as client:
        now = datetime.now().astimezone() - timedelta(hours=1)
        signals = client.post("/signals", json={"signals": {k: [sample(k, now)] for k in KINDS}})
        assert signals.status_code in (200, 403, 404), signals.text
        chat = client.post("/chat", json={"message": "hola"})
        assert chat.status_code == 200, chat.text
        made = client.post("/agents/general/routines", json={"name": "Resumen", "prompt": "Dime algo.", "schedule": {"kind": "weekdays", "at": "08:00"}})
        assert made.status_code == 200, made.text
        woke = client.post(f"/agents/general/routines/{made.json()['id']}/wake").json()
        assert woke["outcome"] == "running", woke
        # The routine's own wake: the nightly jobs may log theirs at start too (a slot missed or caught up, medra/schedule.py).
        wait_for(client, lambda rows: any(r.get("routine") == made.json()["id"] and r["outcome"] == "done" for r in rows))
        offers = client.get("/offers")
        assert offers.status_code == 200 and isinstance(offers.json()["offers"], list)
        consolidated = client.post("/learning/consolidate")
        assert consolidated.status_code < 500, consolidated.text
        out["features"] = {f["id"]: f for f in client.get("/features", params={"lang": "es"}).json()["features"]}
    out["files"] = files(tmp_path)
    return out


def test_the_table_is_whole_and_every_row_has_its_cases_here():
    ids = [f.id for f in FEATURES]
    assert len(ids) == len(set(ids))
    assert set(ON) == set(ids) == set(OLDER)
    s = Settings()
    for f in FEATURES:
        for name in [*f.settings, *f.off]:
            setting(s, name)  # every setting it names exists
        assert set(f.depends) <= set(ids) and f.id not in dependents(f.id), f.id


@pytest.mark.parametrize("feature", [f.id for f in FEATURES])
def test_each_feature_is_on_with_its_values_and_off_with_its_off(tmp_path, feature):
    on = settings_with(tmp_path, None)
    assert is_on(Now(on), ids_of[feature]), feature
    off = settings_with(tmp_path, feature)
    assert not is_on(Now(off), ids_of[feature])
    assert all(not is_on(Now(off), ids_of[d]) for d in dependents(feature))


@pytest.mark.parametrize("feature", [f.id for f in FEATURES])
def test_the_older_tests_that_prove_each_off_are_there(feature):
    for ref in OLDER[feature]:
        module, name = ref.split("::")
        assert callable(getattr(importlib.import_module(f"tests.{module}"), name, None)), ref


# What each feature leaves when it runs: files it keeps (a glob under the test's folder, and text one of them holds), and
# the start of a prompt it sends, from its settings. With the feature off none of it may be there.
FOOTPRINT: dict[str, list[tuple[str, str | None]]] = {
    "learning": [("learning/signals/**/*", None), ("learning/inferred/**/*", None), ("learning/facts.json", None)],
    **{f"signal.{k}": [(f"learning/signals/{k}/*", None)] for k in KINDS},
    "learner.sleep": [("learning/inferred/night/*", '"sleep.rules"'), ("learning/facts.json", '"sleep.window"')],
    "learner.routines": [("learning/facts.json", '"routine.')],
    "learner.apps": [("learning/facts.json", '"app.')],
    "learner.day": [("learning/facts.json", '"day.shape"')],
    "learning.inferred": [("learning/inferred/**/*", None)],
    "learning.sleep.hmm": [("learning/inferred/night/*", '"sleep.hmm"')],
    "alarm_clock": [("alarm_clock/*", None)],
    "learning.visits": [("learning/inferred/visit/*", None)],
    "learning.places": [("learning/places/*", None)],
    "learning.segments": [("learning/inferred/segment/*", None)],
    "learning.segments.refine": [("learning/inferred/segment/*", '"segments.refined"')],
    "morning": [("morning/*", None)],
    "day_card": [("proactive/*", None)],
    "day_card.schedule": [("proactive/*", None)],
    "memory.digest": [("notes/.memory/episodes/*", None)],
    "memory.proposals": [("notes/.memory/proposals.json", None)],
    "memory.search": [("notes/.memory/search/*", None)],
    "gate.log": [("gate/decisions-*", None)],
    "gate.model": [("gate/model.json", None)],
    "form": [("form/form.json", None)],
    "form.compare": [("form/compare.json", None)],
    "sycophancy": [("sycophancy/*", None)],
    "backup": [("backups/medra-*", None)],
}

PROMPTS: dict[str, Any] = {
    "learning.segments.refine": lambda s: s.learning.segments.refine.prompt,
    "memory.digest": lambda s: s.prompts.digest,
    "memory.proposals": lambda s: s.prompts.memory_proposals,
    "router.llm": lambda s: s.router.llm_prompt,
    "form": lambda s: s.form.header.split("{")[0],
    "sycophancy": lambda s: s.sycophancy.judge_prompt,
}


def left(root: Path, feature: str) -> list[str]:
    found = []
    for pattern, text in FOOTPRINT.get(feature, []):
        for path in root.glob(pattern):
            if path.is_file() and (text is None or text in path.read_text(errors="replace")):
                found.append(f"{path.relative_to(root)}{' holds ' + text if text else ''}")
    return found


def sent(model: Model, start: str) -> bool:
    start = start.split("{")[0].strip()[:60]  # up to its first blank, which the feature fills
    return bool(start) and any(start in str(m.get("content") or "") for seen in model.seen for m in seen)


@pytest.mark.parametrize("feature", [f.id for f in FEATURES])
def test_with_one_feature_off_the_rest_works_and_nothing_of_it_happens(tmp_path, monkeypatch, feature):
    network = Network(monkeypatch)
    model = Model()
    s = settings_with(tmp_path, feature)
    every = settings_with(tmp_path, None)
    hosts = {d["host"] for send in ids_of[feature].sends for d in destinations(every, send) if d.get("host")}
    out = run_everything(tmp_path, s, model)
    off = {feature, *dependents(feature)}
    assert all(out["features"][f]["on"] is False for f in off)
    assert all(out["features"][f]["on"] for f in out["features"] if f not in off), [f for f in out["features"] if f not in off and not out["features"][f]["on"]]
    assert left(tmp_path, feature) == []
    assert not hosts & set(network.hosts), network.hosts
    if feature in PROMPTS:
        assert not sent(model, PROMPTS[feature](s))


def test_the_endpoint_lists_every_feature_with_its_settings_its_switch_and_where_it_sends(tmp_path):
    s = settings_with(tmp_path, None)
    with TestClient(create_app(s, provider_of=lambda settings, name: Model())) as client:
        rows = client.get("/features", params={"lang": "es"}).json()["features"]
    assert [r["id"] for r in rows] == [f.id for f in FEATURES]
    by = {r["id"]: r for r in rows}
    assert [x["name"] for x in by["memory.digest"]["settings"]] == ["memory_digest.on"] and by["memory.digest"]["settings"][0]["value"] is True
    assert by["signal.screen"]["person"] == {"kind": "kinds", "name": "screen"} and by["signal.screen"]["depends"] == ["learning"]
    assert by["learning.places"]["sends"] == [{"to": "places", "provider": "osm", "host": "overpass-api.de"}]
    assert by["router.llm"]["sends"] == [{"to": "model", "role": "router", "host": "api.deepseek.com"}]
    assert by["memory.search"]["sends"] == [] and by["form"]["sends"] == []
    assert by["phone_control"]["sends"] == [{"to": "model", "role": "agent", "host": None}, {"to": "model", "role": "checker", "host": "api.deepseek.com"}]
    assert by["connectors"]["sends"] == [{"to": "connector", "name": "fake", "host": None}]


def test_with_every_feature_on_their_footprints_are_there(tmp_path, monkeypatch):
    """The look for what a feature leaves finds it when the feature is on, so its absence above means something."""
    Network(monkeypatch)
    run_everything(tmp_path, settings_with(tmp_path, None), Model())
    # Those this short day makes happen; the rest need a week of data, a finished conversation or a time of day.
    seen = {"learning", *(f"signal.{k}" for k in KINDS), "learner.sleep", "learning.inferred", "learning.sleep.hmm", "learning.visits", "learning.segments", "gate.log", "gate.model", "form", "form.compare"}
    assert {f for f in FOOTPRINT if left(tmp_path, f)} >= seen


def test_with_every_feature_off_medra_still_works(tmp_path, monkeypatch):
    network = Network(monkeypatch)
    s = server_settings(tmp_path, notify_dir=tmp_path / "notifications")
    s.learning.dir = tmp_path / "learning"
    for f in FEATURES:
        for name, value in f.off.items():
            put(s, name, value)
    out = run_everything(tmp_path, s, Model())
    assert not any(f["on"] for f in out["features"].values())
    assert network.hosts == []
    assert all(left(tmp_path, f.id) == [] for f in FEATURES)
