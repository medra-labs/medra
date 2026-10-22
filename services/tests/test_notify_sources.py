"""Everything that can notify the person, in one list: every kind of source is read and switched through one function, and
a test walks the whole table of kinds, so a new kind cannot be left out (notify/sources.py)."""

import pytest
from fastapi.testclient import TestClient

from medra.notify.book import NoticeBook
from medra.notify.sources import KEYS, READERS, WRITERS, SourceKind, source_of_notice
from medra.providers.arguments import tool_call
from medra.server import create_app

from tests.test_notify import wait_for_notice
from tests.test_wake import Model, server_settings


def settings_for(tmp_path, quiet: str | None = "23:00-07:00"):
    # Quiet hours only where the words are read: a notification sent in a test must not depend on the hour it runs at.
    return server_settings(tmp_path, notify_dir=tmp_path / "notifications").model_copy(update={"wake_quiet_hours": quiet})


def make_app(client) -> str:
    made = client.post("/apps", json={"template": "hydration", "params": {}, "language": "es"}).json()
    return f"app:{made['id']}"


def make_routine(client) -> str:
    routine = client.post("/agents/general/routines", json={"name": "Resumen", "prompt": "Avísame de lo pendiente.", "schedule": {"kind": "weekdays", "at": "08:00"}}).json()
    return f"routine:general:{routine['id']}"


def make_agent(client) -> str:
    return "agent:general"


def make_morning(client) -> str:
    client.post("/morning", json={"on": True})
    return "morning"


def morning_on(client, settings, source: str) -> bool:
    """What the scheduler reads: the person's choice."""
    return client.get("/morning").json()["on"]


def app_on(client, settings, source: str) -> bool:
    """What the phone schedules from: the app's own page."""
    return client.get(f"/apps/{source.split(':')[1]}").json()["reminder"]["on"]


def routine_on(client, settings, source: str) -> bool:
    _, agent, routine = source.split(":")
    return not NoticeBook(settings).routine_muted(agent, routine)


def agent_on(client, settings, source: str) -> bool:
    return not client.get(f"/agents/{source.split(':')[1]}/notifications").json()["muted"]


# Every kind of source: how to make one, and how to read whether it is on from where it really acts (not the list).
KINDS = {
    SourceKind.APP: (make_app, app_on, "app", "Cada 2 h, de 09:00 a 21:00"),
    SourceKind.ROUTINE: (make_routine, routine_on, "agent", "De lunes a viernes a las 08:00"),
    SourceKind.AGENT: (make_agent, agent_on, "agent", "Cuando tiene algo que contarte · como mucho 10 al día · nunca de 23:00 a 07:00"),
    SourceKind.MORNING: (make_morning, morning_on, "agent", "Cada día a las 07:30"),
}


def test_every_kind_of_source_is_read_and_switched_and_has_a_case_here():
    assert set(READERS) == set(WRITERS) == set(KEYS) == set(KINDS) == set(SourceKind)


@pytest.mark.parametrize("kind", list(SourceKind))
def test_each_kind_is_listed_with_when_and_why_and_turns_off_and_on_as_read_back(tmp_path, kind):
    make, really_on, owner, when = KINDS[kind]
    settings = settings_for(tmp_path)
    with TestClient(create_app(settings, provider_of=lambda s, name: Model())) as client:
        source = make(client)
        listed = {e["id"]: e for e in client.get("/notifications/sources", params={"lang": "es"}).json()}
        found = listed[source]
        assert found["kind"] == kind.value and found["owner"]["kind"] == owner and found["name"]
        assert found["when"] == when and found["why"] and found["schedule"]
        assert found["on"] is True and really_on(client, settings, source)

        off = client.post("/notifications/sources", json={"id": source, "on": False})
        assert off.status_code == 200 and off.json()["id"] == source and off.json()["on"] is False
        assert not really_on(client, settings, source)
        assert next(e for e in client.get("/notifications/sources").json() if e["id"] == source)["on"] is False

        back = client.post("/notifications/sources", json={"id": source, "on": True}).json()
        assert back["on"] is True and really_on(client, settings, source)


@pytest.mark.parametrize(
    ("body", "status"),
    [
        ({"id": "app:nothing", "on": False}, 404),
        ({"id": "routine:general:nope", "on": False}, 404),
        ({"id": "routine:general", "on": False}, 404),
        ({"id": "agent:planner", "on": False}, 404),  # not hired, so it cannot notify
        ({"id": "phone:x", "on": False}, 404),
        ({"id": "agent:general", "on": "no"}, 400),
        ({"on": False}, 400),
    ],
)
def test_only_a_source_the_list_has_can_be_switched(tmp_path, body, status):
    with TestClient(create_app(settings_for(tmp_path), provider_of=lambda s, name: Model())) as client:
        assert client.post("/notifications/sources", json=body).status_code == status


def test_the_words_follow_the_language_and_fall_back_to_english(tmp_path):
    with TestClient(create_app(settings_for(tmp_path), provider_of=lambda s, name: Model())) as client:
        make_app(client)
        english = client.get("/notifications/sources", params={"lang": "fr"}).json()
        assert english[0]["when"] == "Every 2 h, from 09:00 to 21:00"
        assert [e["kind"] for e in english] == ["app", "agent", "morning"]


def test_a_routine_turned_off_still_runs_but_its_notification_is_held_and_names_its_source(tmp_path):
    model = Model(
        tool_call("c1", "notify", '{"title": "Tu resumen", "line": "Nada pendiente."}'),
        "Avisado.",
        tool_call("c2", "notify", '{"title": "Otra", "line": "Nada."}'),
        "Hecho.",
    )
    with TestClient(create_app(settings_for(tmp_path, quiet=None), provider_of=lambda s, name: model)) as client:
        source = make_routine(client)
        routine = source.split(":")[2]
        client.post(f"/agents/general/routines/{routine}/wake")
        wait_for_notice(client, lambda rows: len(rows) == 1)
        [pending] = client.get("/notifications/pending").json()
        assert pending["source"] == source

        assert client.post("/notifications/sources", json={"id": source, "on": False}).json()["on"] is False
        client.post(f"/agents/general/routines/{routine}/wake")
        rows = wait_for_notice(client, lambda rows: len(rows) == 2)
        assert (rows[0]["outcome"], rows[0]["reason"]) == ("held", "muted")
        assert client.get("/agents/general/notifications").json()["muted"] is False  # the agent's other notifications still go


def test_an_agent_turned_off_says_so_on_each_of_its_routines(tmp_path):
    with TestClient(create_app(settings_for(tmp_path), provider_of=lambda s, name: Model())) as client:
        source = make_routine(client)
        client.post("/notifications/sources", json={"id": "agent:general", "on": False})
        routine = next(e for e in client.get("/notifications/sources", params={"lang": "es"}).json() if e["id"] == source)
        assert routine["on"] is True and routine["agent_on"] is False and "Medra" in routine["note"]


@pytest.mark.parametrize(
    ("row", "source"),
    [
        ({"agent": "general", "routine": "ab12"}, "routine:general:ab12"),
        ({"agent": "general", "routine": None}, "agent:general"),
        ({"agent": None}, None),
    ],
)
def test_a_notification_names_the_source_that_sent_it(row, source):
    assert source_of_notice(row) == source
