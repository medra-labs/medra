"""The learned form in the person's hands (docs/plans/phase-3-4-decide-and-know.md, 4.3): what learning moves a little is
applied, a large move waits as a proposal, the person's slider wins over anything learned (and over the profile when it
is newer), and "Lo que sé de ti" says each dimension's value, how sure, why and in which contexts. Every fixture here is
invented."""

from datetime import datetime, timedelta
from zoneinfo import ZoneInfo

import pytest
from fastapi.testclient import TestClient

from medra.form import FormStore, form_prompt, learned_values
from medra.profile import Profile
from medra.server import create_app
from medra.settings import Form
from tests.test_memory_view import settings as view_settings
from tests.test_wake import server_settings

ZONE = ZoneInfo("Europe/Madrid")
TUESDAY = datetime(2026, 10, 20, 9, 40, tzinfo=ZONE)
CLASS = {"moment": "weekday_morning", "device": "phone"}


def config(tmp_path, **form):
    return server_settings(tmp_path, form=Form(on=True, dir=tmp_path / "form", half_life_days=None, **form))


def feed(store: FormStore, signal: str, times: int, context: dict, tag: str = "") -> None:
    for i in range(times):
        store.observe(signal, context, TUESDAY, seen=f"{tag}{signal}{i}")


# --- applied or proposed ---------------------------------------------------------------------------------------------------


def test_a_small_change_applies_and_a_large_one_waits_for_the_person(tmp_path):
    s = config(tmp_path, propose_from=0.25)
    store = FormStore(s, lambda: TUESDAY)
    # Near the prior (0.5): applied as soon as there is enough evidence.
    feed(store, "screen_opened", 11, {})
    feed(store, "screen_skipped", 11, {})
    assert store.in_use("visual", {}) is not None and store.proposals("visual") == []
    # Far from it: proposed, and nothing of it reaches the agents.
    feed(store, "asked_shorter", 25, {})
    [proposal] = store.proposals("length")
    assert proposal["from"] == 0.5 and proposal["value"] > 0.9 and proposal["key"] == "*"
    assert store.in_use("length", {}) is None and "length" not in learned_values(s, {}, TUESDAY)
    # More learning moves the proposal, not the value in use; only one waits.
    feed(store, "asked_shorter", 5, {}, tag="more")
    [again] = store.proposals("length")
    assert again["id"] == proposal["id"] and again["value"] >= proposal["value"]
    # Accepted, it is the value in use.
    store.decide(proposal["id"], True)
    assert learned_values(s, {}, TUESDAY)["length"] == again["value"] and store.proposals() == []


def test_a_dismissed_proposal_is_not_made_again_while_learning_stays_near_it(tmp_path):
    s = config(tmp_path, propose_from=0.25)
    store = FormStore(s, lambda: TUESDAY)
    feed(store, "asked_shorter", 25, {})
    [proposal] = store.proposals("length")
    store.decide(proposal["id"], False)
    feed(store, "asked_shorter", 3, {}, tag="more")
    assert store.proposals() == [] and store.in_use("length", {}) is None
    with pytest.raises(Exception):
        store.decide(proposal["id"], True)  # already decided


def test_a_proposal_learning_walks_back_from_is_moot(tmp_path):
    s = config(tmp_path, propose_from=0.25)
    store = FormStore(s, lambda: TUESDAY)
    feed(store, "asked_shorter", 20, {})  # far from 0.5
    assert store.proposals("length")
    feed(store, "asked_longer", 20, {})
    assert store.proposals("length") == [] and store.in_use("length", {})[0] == pytest.approx(0.5)


def test_with_no_limit_every_change_applies(tmp_path):
    s = config(tmp_path, propose_from=None)
    store = FormStore(s, lambda: TUESDAY)
    feed(store, "asked_shorter", 25, {})
    assert store.proposals() == [] and store.in_use("length", {})[0] > 0.9


# --- the person's word --------------------------------------------------------------------------------------------------


def test_the_persons_slider_wins_and_reaches_the_prompt(tmp_path):
    s = config(tmp_path, propose_from=None)
    store = FormStore(s, lambda: TUESDAY)
    feed(store, "asked_shorter", 25, {})
    assert "Very short" in form_prompt(s, "agent:general", {}, TUESDAY)
    store.set_person("length", 0.1)
    assert learned_values(s, {}, TUESDAY)["length"] == 0.1
    assert "Full answers" in form_prompt(s, "agent:general", {}, TUESDAY)
    store.set_person("length", None)
    assert learned_values(s, {}, TUESDAY)["length"] > 0.9


def test_the_newer_of_the_slider_and_the_profile_preference_wins(tmp_path):
    s = config(tmp_path)
    real = datetime.now().astimezone()
    times = iter([real - timedelta(hours=1), real + timedelta(hours=1)])
    store = FormStore(s, lambda: next(times))
    store.set_person("length", 0.9)
    assert learned_values(s, {}, TUESDAY)["length"] == 0.9
    # The profile said later: its word counts, and the block leaves length to it.
    profile = Profile(s)
    profile.set("length", "long")
    assert "length" not in learned_values(s, {}, TUESDAY)
    # The slider moved after that: it counts again.
    store.set_person("length", 0.2)
    assert learned_values(s, {}, TUESDAY)["length"] == 0.2


@pytest.mark.parametrize("value", [1.5, -0.1, "much", True, float("nan")])
def test_a_slider_takes_only_a_number_from_0_to_1(tmp_path, value):
    store = FormStore(config(tmp_path), lambda: TUESDAY)
    with pytest.raises(Exception) as error:
        store.set_person("length", value)
    assert getattr(error.value, "status", None) == 400 and store.person("length") is None


# --- what the person reads ------------------------------------------------------------------------------------------------


def world(tmp_path, **form):
    cfg = view_settings(tmp_path, form=Form(on=True, dir=tmp_path / "form", half_life_days=None, **form))
    return cfg, TestClient(create_app(cfg))


def dimensions(client, lang: str = "es") -> dict[str, dict]:
    response = client.get("/memory/about", params={"lang": lang, "section": "dimensions"})
    assert response.status_code == 200, response.text
    [section] = response.json()["sections"]
    return {i["id"]: i for i in section["items"]}


def test_each_dimension_says_where_it_stands_how_sure_why_and_where(tmp_path):
    cfg, client = world(tmp_path, propose_from=None)
    store = FormStore(cfg)
    now = datetime.now().astimezone()
    for i in range(37):
        store.observe("asked_shorter", {"device": "phone"}, now, seen=f"a{i}")
    items = dimensions(client)
    assert list(items) == [d.id for d in cfg.form.dimensions]
    length = items["length"]
    assert length["text"] == "Largo de las respuestas" and length["state"] == "learned"
    assert length["context"]["low"] == "Completas, con detalle" and length["context"]["high"] == "Cortas"
    assert length["context"]["value"] > 0.9 and 0 < length["context"]["confidence"] <= 1
    assert length["context"]["why"] == ["Pediste más corto 37 veces"]
    assert {c["where"] for c in length["context"]["contexts"]} == {"", "móvil"}
    # Nothing known yet: no value, and only the slider to move.
    assert items["visual"]["state"] == "unknown" and items["visual"]["context"]["value"] is None and items["visual"]["actions"] == ["correct"]
    assert dimensions(client, "en")["length"]["context"]["why"] == ["You asked for shorter 37 times"]


def test_moving_the_slider_is_what_the_view_and_the_agents_read(tmp_path):
    cfg, client = world(tmp_path)
    response = client.post("/memory/about/dimension/length/correct", params={"lang": "es"}, json={"value": "0.15"})
    assert response.status_code == 200, response.text
    item = response.json()["item"]
    assert item["state"] == "holds" and item["context"]["value"] == 0.15 and item["origin"]["kind"] == "person"
    assert item == dimensions(client)["length"]
    assert "Full answers" in form_prompt(cfg, "agent:general", {})
    assert client.post("/memory/about/dimension/length/correct", json={"value": 2}).status_code == 400
    assert client.post("/memory/about/dimension/nothing/correct", json={"value": 0.5}).status_code == 404


def test_off_the_form_shows_no_dimensions(tmp_path):
    cfg = view_settings(tmp_path, form=Form(on=False, dir=tmp_path / "form"))
    client = TestClient(create_app(cfg))
    assert dimensions(client) == {}
    assert client.post("/memory/about/dimension/length/correct", json={"value": 0.5}).status_code == 404
