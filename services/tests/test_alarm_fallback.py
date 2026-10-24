"""Tonight's alarm for the phone (medra/alarm_clock.py, GET /alarm-clock/tonight): the dead man's switch of
docs/PLATFORM.md. Invented nights only."""

import asyncio
from datetime import datetime
from zoneinfo import ZoneInfo

import pytest
from fastapi.testclient import TestClient

from medra.alarm_clock import ring_epoch, tonight_of
from medra.server import create_app

from tests.test_alarm_clock import MONDAY, built, event
from tests.test_wake import Model, server_settings

ZONE = ZoneInfo("Europe/Madrid")
NIGHT = {"for": "2026-10-26", "time": "06:40"}


# (mode, newest evening, marks) -> state
TABLE = [
    ("shadow", NIGHT, {}, "armed"),
    ("active", NIGHT, {}, "armed"),
    ("shadow", NIGHT, {"2026-10-26T06:40": "verified"}, "verified"),
    ("shadow", NIGHT, {"2026-10-26T06:40": "disarmed"}, "disarmed"),
    ("shadow", NIGHT, {"2026-10-26T07:00": "verified"}, "armed"),  # a mark of another time is another night
    ("shadow", NIGHT, {"2026-10-26T06:40": "nonsense"}, "armed"),
    ("off", NIGHT, {}, "off"),
    ("shadow", {"for": "2026-10-26", "time": None}, {}, "off"),  # no wake tomorrow
    ("shadow", None, {}, "off"),
]


def test_in_shadow_the_phone_stays_silent_unless_asked():
    """The old alarm still wakes the person while the Despertador is in shadow, so the phone rings only once it is active,
    or in shadow when `alarm_clock.fallback_in_shadow` says so."""
    assert tonight_of("shadow", NIGHT, {}, 15, ZONE)["state"] == "off"
    assert tonight_of("shadow", NIGHT, {}, 15, ZONE, in_shadow=True)["state"] == "armed"
    assert tonight_of("active", NIGHT, {}, 15, ZONE)["state"] == "armed"


@pytest.mark.parametrize(("mode", "newest", "marks", "state"), TABLE)
def test_tonights_state_over_every_mode_and_mark(mode, newest, marks, state):
    found = tonight_of(mode, newest, marks, 15, ZONE, in_shadow=True)
    assert found["state"] == state and found["grace_seconds"] == 900
    if state == "off":
        assert found["ring_at_epoch"] is None and found["night_id"] is None
    else:
        assert found["night_id"] == "2026-10-26T06:40"
        assert found["ring_at_epoch"] == int(datetime(2026, 10, 26, 6, 40, tzinfo=ZONE).timestamp())


def test_the_ring_is_read_in_the_mornings_own_zone():
    # 2026-10-25 is the night Spain goes back an hour: the evening is +02:00, the morning +01:00.
    assert ring_epoch("2026-10-25", "07:00", ZONE) == int(datetime(2026, 10, 25, 6, 0, tzinfo=ZoneInfo("UTC")).timestamp())


def test_marking_tonight_changes_it_tells_the_phone_and_never_marks_another_night(tmp_path):
    now = datetime(2026, 10, 25, 22, 1, tzinfo=ZONE)
    clock = built(tmp_path, "shadow", now, [event(MONDAY, "06:40", "Despertar")])
    clock.settings.alarm_clock = clock.settings.alarm_clock.model_copy(update={"fallback_in_shadow": True})
    told: list[int] = []
    clock.on_change = lambda: told.append(1)
    assert clock.tonight()["state"] == "off"
    asyncio.run(clock.tick())
    assert len(told) == 1  # a new evening is pushed
    tonight = clock.tonight()
    assert tonight["state"] == "armed" and tonight["night_id"] == "2026-10-26T06:40"
    assert clock.mark("2026-10-27T06:40", "verified") is None and len(told) == 1
    assert clock.mark(tonight["night_id"], "verified")["state"] == "verified" and len(told) == 2
    assert clock.mark(tonight["night_id"], "verified")["state"] == "verified" and len(told) == 2  # no change, no push
    assert clock.mark(tonight["night_id"], "armed")["state"] == "armed" and len(told) == 3
    with pytest.raises(ValueError):
        clock.mark(tonight["night_id"], "off")
    # The mark lives beside the evening's slot and does not undo it.
    clock.mark(tonight["night_id"], "disarmed")
    assert clock.state()["made"] == "2026-10-25" and clock.tonight()["state"] == "disarmed"
    clock.settings.alarm_clock.grace_minutes = 5
    assert clock.tonight()["grace_seconds"] == 300


def test_a_push_that_fails_does_not_lose_the_evening(tmp_path):
    clock = built(tmp_path, "shadow", datetime(2026, 10, 25, 22, 1, tzinfo=ZONE))
    clock.settings.alarm_clock = clock.settings.alarm_clock.model_copy(update={"fallback_in_shadow": True})

    def broken() -> None:
        raise RuntimeError("push server down")

    clock.on_change = broken
    assert asyncio.run(clock.tick()) is not None and clock.tonight()["state"] == "armed"


def test_the_server_answers_tonight_marks_it_and_pushes(tmp_path):
    s = server_settings(tmp_path)
    s.learning.dir = tmp_path / "learning"
    s.alarm_clock = s.alarm_clock.model_copy(update={"mode": "shadow", "fallback_in_shadow": True})
    s.notify_push_server = "https://push.example"
    posted: list[str] = []
    tomorrow = datetime.now().astimezone().date().fromordinal(datetime.now().astimezone().date().toordinal() + 1)
    with TestClient(create_app(s, provider_of=lambda settings, name: Model())) as client:
        pusher = client.app.state.pusher

        async def post(endpoint: str, body: bytes) -> bool:
            posted.append(endpoint)
            return True

        pusher._post = post
        assert client.get("/alarm-clock/tonight").json()["state"] == "off"
        assert client.post("/notifications/push", json={"endpoint": "https://push.example/up/abc"}).status_code == 200
        assert client.post("/signals/kinds/calendar", json={"on": True}).status_code == 200
        client.post("/signals", json={"signals": {"calendar": [event(tomorrow, "06:50", "Despertar")]}})
        client.post("/alarm-clock/run")
        tonight = client.get("/alarm-clock/tonight").json()
        assert tonight["state"] == "armed" and tonight["night_id"] == f"{tomorrow.isoformat()}T06:50" and tonight["grace_seconds"] == 900
        assert client.post("/alarm-clock/tonight", json={"night_id": "2000-01-01T06:50", "state": "verified"}).status_code == 409
        assert client.post("/alarm-clock/tonight", json={"night_id": tonight["night_id"], "state": "off"}).status_code == 422
        marked = client.post("/alarm-clock/tonight", json={"night_id": tonight["night_id"], "state": "disarmed"})
        assert marked.status_code == 200 and marked.json()["state"] == "disarmed"
        assert client.get("/alarm-clock/tonight").json()["state"] == "disarmed"
    assert posted.count("https://push.example/up/abc") >= 2  # the evening and the mark
