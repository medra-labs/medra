"""The person's alarms (medra/alarms.py): one kind of alarm with a time, norms or both, decided by the Despertador's agent
with the last good rule beneath it, what happens when it rings as one table, and "Buenos días" when it is stopped.
Invented alarms, calendar and house only."""

import asyncio
import json
from datetime import date, datetime, timedelta
from typing import Any
from zoneinfo import ZoneInfo

import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient

from medra.alarm_clock import AlarmClock
from medra.alarms import ACTIONS, KINDS, AlarmAction, AlarmIn, Alarms, add_alarm_routes, home_call, migrated, norm_diff, what_happens
from medra.settings import Settings

from tests.test_alarm_clock import SLEEP, FakeLearner, event

ZONE = ZoneInfo("Europe/Madrid")
FRIDAY_NIGHT = datetime(2026, 10, 30, 22, 1, tzinfo=ZONE)


class Clock:
    def __init__(self, now: datetime):
        self.at = now

    def __call__(self) -> datetime:
        return self.at


def made(tmp_path, now: datetime = FRIDAY_NIGHT, mode: str = "off", events=None, **changes) -> tuple[Alarms, Clock]:
    s = Settings(wake_timezone="Europe/Madrid", app_templates_dir=Settings().app_templates_dir)
    s.alarm_clock = s.alarm_clock.model_copy(update={"mode": mode, "dir": tmp_path / "alarm_clock", **changes})
    now_ = Clock(now)
    clock_ = AlarmClock(s, FakeLearner(events or [], SLEEP), now_)
    return Alarms(s, clock_, lambda: "es", now_), now_


# --- the one rule over every kind ----------------------------------------------------------------------------------


def test_every_kind_the_model_takes_is_a_row_of_the_table():
    assert set(AlarmAction.model_fields["kind"].annotation.__args__) == set(KINDS)


@pytest.mark.parametrize("kind", KINDS)
@pytest.mark.parametrize("mode", ["off", "shadow", "active"])
def test_what_each_kind_does_in_each_mode(kind, mode):
    found = what_happens(kind, mode)
    if mode == "off":
        assert found == "nothing"
    elif mode == "shadow":
        assert found == "log"  # nothing fires, in the house or on the phone
    else:
        assert found == ACTIONS[kind].runs
    # Only the phone's ring cannot be taken away, and only "Buenos días" waits for the stop.
    assert ACTIONS[kind].removable == (kind != "ring")
    assert ACTIONS[kind].on_stop == (kind == "speech")


HOUSE = [
    ("ha_light", {"entity": "light.bombilla", "brightness_pct": 40}, ("light", "turn_on", "light.bombilla"), {"state": "off"}, {"state": "on"}),
    ("ha_script", {"entity": "script.amanecer", "variables": {"velocidad": 1}}, ("script", "turn_on", "script.amanecer"), {"state": "off", "attributes": {"last_triggered": "a"}}, {"state": "off", "attributes": {"last_triggered": "b"}}),
    ("ha_tv", {"entity": "remote.tele", "check": "media_player.tele"}, ("remote", "turn_on", "media_player.tele"), {"state": "off"}, {"state": "on"}),
    ("ha_switch", {"entity": "switch.enchufe"}, ("switch", "turn_on", "switch.enchufe"), {"state": "off"}, {"state": "on"}),
]


@pytest.mark.parametrize(("kind", "args", "call", "before", "after"), HOUSE)
def test_each_house_kind_says_what_it_calls_and_how_it_is_read_back(kind, args, call, before, after):
    domain, service, data, entity, confirmed = home_call(AlarmAction(kind=kind, args=args))
    assert (domain, service, entity) == call and data["entity_id"] == args["entity"]
    assert confirmed(before, after) and not confirmed(before, before)
    # Every kind that confirms is a house call or the TV page, and nothing else confirms.
    assert {k for k, r in ACTIONS.items() if r.confirms} == {k for k, *_ in HOUSE} | {"tv_page"}


def test_an_entity_must_be_of_its_kind_and_the_ring_is_always_last(tmp_path):
    with pytest.raises(ValueError):
        AlarmAction(kind="ha_light", args={"entity": "switch.enchufe"})
    alarms, _ = made(tmp_path)
    view = alarms.create(AlarmIn(name="Clase", time="06:45", days=[1, 2, 3, 4, 5], actions=[AlarmAction(kind="ha_light", offset_minutes=-30, args={"entity": "light.cuarto"})]))
    assert [a["kind"] for a in view["actions"]] == ["ha_light", "ring"]
    assert view["ring"] == "unless_confirmed" and view["actions"][-1]["removable"] is False
    # Sent without the ring, it comes back: it cannot be removed.
    again = alarms.update(view["id"], AlarmIn(name="Clase", time="06:45", actions=[]))
    assert [a["kind"] for a in again["actions"]] == ["ring"] and again["ring"] == "always"


# --- the old Despertador carried over --------------------------------------------------------------------------------


def test_the_old_despertador_becomes_an_alarm_with_norms_and_nothing_is_lost(tmp_path):
    alarms, _ = made(tmp_path, mode="shadow", rule="after_sleep")
    s = alarms.settings
    s.alarm_clock.routine.slots.update({"sunrise_script": "script.amanecer", "sunrise_variables": {"velocidad": 1}, "tv_remote": "remote.tele", "tv_media_player": "media_player.tele", "tv_bridge_url": "http://tv.local:8080", "tv_device": "dormitorio"})
    [alarm] = alarms.book.all()
    assert alarm.legacy and alarm.time is None and alarm.mode == "shadow" and "«Despertar»" in alarm.norms and "7 h" in alarm.norms
    assert [(a.kind, a.offset_minutes) for a in alarm.actions] == [("ha_script", -30), ("ha_tv", -30), ("tv_page", -30), ("ring", 0)]
    assert alarm.actions[-1].args == {"only_unconfirmed": True}
    # Nothing is written until the person changes something; then the settings are kept beside the alarms.
    assert not alarms.book.path.exists()
    alarms.update(alarm.id, AlarmIn(**{**alarm.model_dump(exclude={"id", "legacy"}), "name": "Despertar"}))
    kept = json.loads(alarms.book.path.read_text())
    assert kept["migrated_from"]["rule"] == "after_sleep" and kept["migrated_from"]["routine"]["slots"]["tv_device"] == "dormitorio"
    assert alarms.clock.mode() == "shadow"


def test_with_the_old_despertador_off_and_unused_there_are_no_alarms(tmp_path):
    alarms, _ = made(tmp_path)
    assert alarms.book.all() == [] and alarms.listing()["alarms"] == []


# --- a day's time ------------------------------------------------------------------------------------------------


def test_a_time_only_alarm_rings_like_any_alarm(tmp_path):
    alarms, _ = made(tmp_path)
    view = alarms.create(AlarmIn(name="Gimnasio", time="18:30", days=[1, 3, 5]))
    assert view["next"]["for"] == "2026-11-02" and view["next"]["by"] == "time" and view["next"]["base"] is None
    [ring] = alarms.rings()["rings"]
    assert ring["ring"] == "always" and ring["sound"] == {} and ring["state"] == "armed" and ring["speech"] is False


def test_norms_only_waits_for_the_agent_with_the_rule_beneath(tmp_path):
    events = [event(date(2026, 10, 31), "09:30", "Despertar")]
    emitted: list[dict[str, Any]] = []
    alarms, now = made(tmp_path, events=events)
    alarms.emit = lambda kind, **d: emitted.append({"kind": kind, **d})
    view = alarms.create(AlarmIn(name="Finde", norms="Si hay «Despertar», esa hora.", days=[6, 7], mode="active"))
    assert view["next"]["by"] == "pending" and view["next"]["decides_at"] == "06:00" and view["next"]["time"] is None
    asyncio.run(alarms.tick())
    # The rule's row comes first: the "Despertar" of tomorrow.
    assert emitted == [{"kind": "alarm_plan_due", "moment": "evening", "morning": "2026-10-31"}]
    assert alarms.view(alarms.book.get(view["id"]))["next"]["time"] == "09:30"
    # Then the agent decides, and its row is read back.
    out = asyncio.run(alarms.plan_set({"alarm": view["id"], "for": "tomorrow", "time": "09:45", "why": "Ayer te acostaste tarde.", "norm": "Si hay «Despertar», esa hora."}))
    assert out["time"] == "09:45" and out["by"] == "agent"
    shown = alarms.view(alarms.book.get(view["id"]))["next"]
    assert (shown["time"], shown["by"], shown["why"], shown["norm"]) == ("09:45", "agent", "Ayer te acostaste tarde.", "Si hay «Despertar», esa hora.")
    # Without norms, or off, the agent cannot set a time.
    plain = alarms.create(AlarmIn(name="Siesta", time="16:00"))
    with pytest.raises(ValueError):
        asyncio.run(alarms.plan_set({"alarm": plain["id"], "for": "tomorrow", "time": "16:10", "why": "x"}))


def test_a_time_and_norms_shows_the_starting_time_struck_through(tmp_path):
    alarms, _ = made(tmp_path)
    view = alarms.create(AlarmIn(name="Clase", time="06:45", norms="Si he dormido poco, 15 min más tarde.", days=[6]))
    asyncio.run(alarms.plan_set({"alarm": view["id"], "for": "tomorrow", "time": "07:00", "why": "Dormiste 5 h 50.", "norm": "Si he dormido poco, 15 min más tarde."}))
    n = alarms.view(alarms.book.get(view["id"]))["next"]
    assert (n["time"], n["base"], n["by"]) == ("07:00", "06:45", "agent")


def test_skipping_the_next_ring_and_taking_it_back(tmp_path):
    alarms, _ = made(tmp_path)
    view = alarms.create(AlarmIn(name="Diario", time="07:00"))
    assert alarms.skip(view["id"])["next"]["for"] == "2026-11-01"
    assert alarms.skip(view["id"], undo=True)["next"]["for"] == "2026-10-31"


# --- shadow and active -----------------------------------------------------------------------------------------------


class FakeHome:
    def __init__(self, confirms: bool):
        self.confirms, self.calls, self.state = confirms, [], "off"

    async def call(self, domain, service, data):
        self.calls.append((domain, service, data))
        if self.confirms:
            self.state = "on"
        return 200, "[]"

    async def states(self, entity=None):
        return {"entity_id": entity, "state": self.state}


def house_alarm(alarms: Alarms, mode: str) -> dict[str, Any]:
    return alarms.create(AlarmIn(name="Clase", time="07:00", mode=mode, actions=[AlarmAction(kind="ha_light", offset_minutes=-20, args={"entity": "light.cuarto"})]))


def test_in_shadow_nothing_fires_and_each_thing_is_logged(tmp_path):
    alarms, now = made(tmp_path, check_seconds=0.01, check_every_seconds=0.01)
    alarms.home = FakeHome(True)
    view = house_alarm(alarms, "shadow")
    assert alarms.rings()["rings"] == []  # the phone does not ring in shadow
    now.at = datetime(2026, 10, 31, 6, 41, tzinfo=ZONE)
    asyncio.run(alarms.due(now.at))
    now.at = datetime(2026, 10, 31, 7, 1, tzinfo=ZONE)
    asyncio.run(alarms.due(now.at))
    assert alarms.home.calls == []
    log = alarms.shadow_log(view["id"])
    assert [r["kind"] for r in reversed(log)] == ["ha_light", "ring"] and all(r["for"] == "2026-10-31" for r in log)


@pytest.mark.parametrize(("confirms", "state"), [(True, "verified"), (False, "armed")])
def test_active_does_it_reads_it_back_and_the_phone_rings_unless_it_confirmed(tmp_path, confirms, state):
    alarms, now = made(tmp_path, check_seconds=0.02, check_every_seconds=0.01)
    alarms.home = FakeHome(confirms)
    house_alarm(alarms, "active")
    now.at = datetime(2026, 10, 31, 6, 41, tzinfo=ZONE)
    asyncio.run(alarms.due(now.at))
    assert alarms.home.calls == [("light", "turn_on", {"entity_id": "light.cuarto"})]
    [ring] = alarms.rings()["rings"]
    assert ring["ring"] == "unless_confirmed" and ring["state"] == state
    asyncio.run(alarms.due(now.at))
    assert len(alarms.home.calls) == 1  # once per night


def test_a_once_alarm_turns_itself_off_after_it_rang(tmp_path):
    alarms, now = made(tmp_path)
    view = alarms.create(AlarmIn(name="Siesta", time="16:00"))
    now.at = datetime(2026, 10, 31, 16, 2, tzinfo=ZONE)
    asyncio.run(alarms.due(now.at))
    assert alarms.book.get(view["id"]).on is False


# --- changing the norms by talking -----------------------------------------------------------------------------------


def test_a_change_by_talking_is_a_diff_and_is_kept_only_on_apply(tmp_path):
    alarms, _ = made(tmp_path)
    view = alarms.create(AlarmIn(name="Clase", time="07:00", norms="Si he dormido poco, 15 min más tarde."))

    async def ask(prompt: str) -> str:
        assert "Los viernes" in prompt and "Clase" in prompt
        return json.dumps({"norms": "Si he dormido poco, 15 min más tarde.\nLos viernes, 30 min más tarde.", "said": "La añado a «Clase»."})

    alarms.ask = ask
    proposal = asyncio.run(alarms.talk(view["id"], "Los viernes déjame media hora más"))
    assert proposal["lines"] == [{"op": "keep", "text": "Si he dormido poco, 15 min más tarde."}, {"op": "add", "text": "Los viernes, 30 min más tarde."}]
    assert alarms.book.get(view["id"]).norms == "Si he dormido poco, 15 min más tarde."  # nothing saved yet
    applied = alarms.apply(view["id"], proposal["id"])
    assert applied["norms"].endswith("Los viernes, 30 min más tarde.")
    with pytest.raises(KeyError):
        alarms.apply(view["id"], proposal["id"])
    assert norm_diff("a\nb", "a")[1] == {"op": "remove", "text": "b"}


def test_a_talk_that_fails_says_why_in_the_persons_language(tmp_path):
    alarms, _ = made(tmp_path)
    view = alarms.create(AlarmIn(name="Clase", time="07:00", norms="Una."))
    with pytest.raises(RuntimeError, match="no se puede preguntar"):
        asyncio.run(alarms.talk(view["id"], "algo"))

    async def nothing(prompt: str) -> str:
        return "no sé"

    alarms.ask = nothing
    with pytest.raises(RuntimeError, match="no ha propuesto"):
        asyncio.run(alarms.talk(view["id"], "algo"))


def test_the_tv_group_is_connected_only_with_a_bridge_among_the_persons_hosts(tmp_path):
    from medra.alarms import catalogue
    from medra.net_rule import Connection, HostBook

    alarms, _ = made(tmp_path)
    alarms.settings.connectors_dir = tmp_path / "hosts"

    def tv() -> bool:
        return {g["key"]: g for g in asyncio.run(catalogue(alarms))["groups"]}["tv"]["connected"]

    assert tv() is False  # no TV page anywhere
    alarms.create(AlarmIn(name="Despertar", time="08:00", actions=[AlarmAction(kind="tv_page", args={"bridge": "http://tv.local:8080", "device": "d", "page": "/p"})]))
    assert tv() is False  # a bridge that is not one of the person's hosts
    HostBook(alarms.settings.connectors_dir).add(Connection(name="tv", scheme="http", host="tv.local", port=8080, private=True, path_prefixes=["/api/"]))
    assert tv() is True


# --- Buenos días ------------------------------------------------------------------------------------------------------


def test_good_morning_is_written_at_the_stop_voiced_by_the_chain_and_handed_to_the_tv(tmp_path, monkeypatch):
    alarms, _ = made(tmp_path)
    monkeypatch.delenv("ELEVENLABS_API_KEY", raising=False)
    view = alarms.create(AlarmIn(name="Despertar", time="08:00", actions=[
        AlarmAction(kind="speech", args={"norms": "Saluda con calma."}),
        AlarmAction(kind="tv_page", offset_minutes=-20, args={"bridge": "http://tv.local:8080", "device": "dormitorio", "page": "/tv/alarm"}),
    ]))
    prompts, sent = [], []

    async def ask(prompt: str) -> str:
        prompts.append(prompt)
        return "Buenos días. Hoy hace sol."

    async def edge(text: str, voice: str) -> bytes:
        return b"ID3audio"

    async def send(method: str, url: str, body: Any) -> tuple[int, str]:
        sent.append((method, url, body))
        return 200, "{}"

    async def knows() -> dict[str, Any]:
        return {"sleep": {"hours": 7.1}, "weather": ["14°, despejado"]}

    alarms.ask, alarms.edge, alarms.send, alarms.knows = ask, edge, send, knows
    out = asyncio.run(alarms.dismissed(view["id"], "n1", "tv"))
    assert out["text"] == "Buenos días. Hoy hace sol." and out["voice"] == "edge" and out["spoken_on"] == "tv"
    assert "Saluda con calma." in prompts[0] and "7.1" in prompts[0]
    assert sent == [("POST", "http://tv.local:8080/api/briefing/text", {"device": "dormitorio", "text": out["text"], "audio_url": out["audio_url"]})]
    assert (alarms.folder / "speech" / out["audio_url"].rsplit("/", 1)[1]).read_bytes() == b"ID3audio"
    # Stopped on the phone, with no voice that gives audio, the phone says the text itself.
    alarms.settings.alarm_clock.speech.voices = ["phone"]
    phone = asyncio.run(alarms.dismissed(view["id"], "n1", "phone"))
    assert phone["spoken_on"] == "phone" and phone["audio_url"] is None and phone["voice"] == "phone"


# --- the routes --------------------------------------------------------------------------------------------------------


def test_the_routes_make_change_list_and_refuse(tmp_path):
    alarms, _ = made(tmp_path)
    app = FastAPI()

    async def allow() -> None:
        return None

    add_alarm_routes(app, alarms, allow)
    c = TestClient(app)
    made_ = c.post("/alarms", json={"name": "Clase", "time": "07:00", "days": [1, 2, 3, 4, 5]})
    assert made_.status_code == 201
    aid = made_.json()["id"]
    assert c.post("/alarms", json={"name": "Nada"}).status_code == 422  # neither time nor norms
    assert c.put(f"/alarms/{aid}", json={"name": "Clase", "time": "07:15"}).json()["time"] == "07:15"
    assert [a["id"] for a in c.get("/alarms").json()["alarms"]] == [aid]
    groups = {g["key"]: g for g in c.get("/alarms/actions").json()["groups"]}
    assert list(groups) == ["phone", "home_assistant", "tv", "medra", "music"] and groups["home_assistant"]["connected"] is False
    assert c.get("/alarms/rings").json()["rings"][0]["night_id"].startswith(f"alarm:{aid}:")
    assert c.post("/alarms/rings", json={"night_id": "alarm:x:2026", "state": "verified"}).status_code == 409
    assert c.get("/alarms/speech/voices").json()["available"]["phone"] is True
    assert c.delete(f"/alarms/{aid}").json() == {"deleted": aid}


# --- the seed ---------------------------------------------------------------------------------------------------------


def test_the_seed_fills_its_template_and_replaces_the_carried_over_alarm(tmp_path):
    from medra.alarm_seed import AGENT_FILE, filled, plan

    template = json.loads((AGENT_FILE.parents[1] / "alarms" / "despertar.template.json").read_text())
    values = {"name": "Despertar", "norms": "Una norma.\nOtra.", "days": [1, 2, 3, 4, 5, 6, 7], "lead_minutes": -20, "sunrise_script": "script.sunrise",
              "sunrise_label": "Sunrise", "sunrise_variables": {"speed": 1}, "tv_bridge": "http://tv.example:8080", "tv_device": "tv", "tv_page": "/tv/alarm",
              "tv_label": "TV", "speech_norms": "Saluda.", "speech_notes": ["Goals"]}
    with pytest.raises(ValueError):
        filled(template, {k: v for k, v in values.items() if k != "tv_device"})
    alarm, settings = filled(template, values)
    given = AlarmIn.model_validate(alarm)  # the server takes it as it is
    assert given.mode == "shadow" and given.time is None and [a.kind for a in given.actions] == ["ha_script", "tv_page", "speech"]
    assert settings == {"alarm_clock.speech.notes": ["Goals"]}
    alarms, _ = made(tmp_path, mode="shadow", rule="after_sleep")
    app = FastAPI()

    async def allow() -> None:
        return None

    add_alarm_routes(app, alarms, allow)

    @app.get("/agents/alarm-clock/routines")
    async def none_yet() -> list:
        return []

    with TestClient(app) as c:
        calls = plan(c, alarm, settings, "alarm-clock")
        assert [(m, p) for m, p, _ in calls] == [("POST", "/settings/alarm_clock.speech.notes"), ("PUT", "/alarms/despertador"), ("POST", "/agents/alarm-clock/routines")]
        assert calls[-1][2]["events"] == [{"kind": "alarm_plan_due"}]
        put = c.put("/alarms/despertador", json=alarm).json()
        assert put["id"] == "despertador" and put["legacy"] and put["ring"] == "unless_confirmed" and put["actions"][-1]["kind"] == "ring"
