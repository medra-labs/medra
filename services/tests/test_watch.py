"""The triggers the phone notices (wake/watch.py): what the phone is asked to watch, the table of every kind against what it
may send (place, charging, the first unlock, Wi-Fi, Bluetooth, a notification), changes checked against what was asked,
sent twice or too late, held triggers that start and end, the notification's text only under the share-text switch, the
Android permissions the phone reports, and case 18 walked end to end through the waker: connecting to the car's
Bluetooth starts its routine once."""

import asyncio
from datetime import datetime, timedelta
from zoneinfo import ZoneInfo

import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient

from medra.wake.routines import RoutineBook, RoutineChange
from medra.wake.triggers import Trigger, said
from medra.wake.watch import PHONE_KINDS, Fired, PhoneTriggers, add_watch_routes, asked, event_of, fits, watched
from medra.wake.waker import Waker

from tests.test_wake import FakeRuns, server_settings

ZONE = ZoneInfo("Europe/Madrid")
T0 = datetime(2026, 10, 26, 18, 0, tzinfo=ZONE)
PLACES = [{"id": "p1", "name": "Gimnasio", "lat": 43.37, "lon": -8.40}, {"id": "p2", "name": "Casa", "lat": 43.36, "lon": -8.41}]


def change(kind: str, edge: str | None = None, id: str = "c1", at: datetime = T0, **what) -> Fired:
    return Fired.model_validate({"id": id, "kind": kind, "at": at.isoformat(), **({"edge": edge} if edge else {}), **what})


# Every kind the phone notices, each trigger with what it waits for: (trigger, change, what it does).
TABLE = [
    # place: arrive, leave, held
    ({"kind": "place", "match": {"place": "Gimnasio"}, "edge": "arrive"}, change("place", "arrive", place="p1"), "start"),
    ({"kind": "place", "match": {"place": "Gimnasio"}}, change("place", "arrive", place="p1"), "start"),
    ({"kind": "place", "match": {"place": "gimnasio"}, "edge": "arrive"}, change("place", "leave", place="p1"), None),
    ({"kind": "place", "match": {"place": "Gimnasio"}, "edge": "leave"}, change("place", "leave", place="p1"), "start"),
    ({"kind": "place", "match": {"place": "Gimnasio"}, "edge": "arrive"}, change("place", "arrive", place="p2"), None),
    ({"kind": "place", "match": {"place": "p2"}, "while": True}, change("place", "arrive", place="p2"), "start"),
    ({"kind": "place", "match": {"place": "Casa"}, "while": True}, change("place", "leave", place="p2"), "end"),
    ({"kind": "place", "match": {"place": "Nowhere"}}, change("place", "arrive", place="p1"), None),
    # charging: start, stop, held
    ({"kind": "phone", "match": {"state": "charging"}}, change("phone", "start", state="charging"), "start"),
    ({"kind": "phone", "match": {"state": "charging"}}, change("phone", "end", state="charging"), None),
    ({"kind": "phone", "match": {"state": "charging"}, "edge": "end"}, change("phone", "end", state="charging"), "start"),
    ({"kind": "phone", "match": {"state": "charging"}, "while": True}, change("phone", "start", state="charging"), "start"),
    ({"kind": "phone", "match": {"state": "charging"}, "while": True}, change("phone", "end", state="charging"), "end"),
    # the first unlock of the day
    ({"kind": "phone", "match": {"state": "unlock"}}, change("phone", "start", state="unlock"), "start"),
    ({"kind": "phone", "match": {"state": "charging"}}, change("phone", "start", state="unlock"), None),
    # Wi-Fi: join, leave, held, another network
    ({"kind": "phone", "match": {"wifi": "Casa"}}, change("phone", "start", wifi="casa"), "start"),
    ({"kind": "phone", "match": {"wifi": "Casa"}, "edge": "end"}, change("phone", "end", wifi="Casa"), "start"),
    ({"kind": "phone", "match": {"wifi": "Casa"}, "while": True}, change("phone", "end", wifi="Casa"), "end"),
    ({"kind": "phone", "match": {"wifi": "Casa"}}, change("phone", "start", wifi="Bar"), None),
    ({"kind": "phone", "match": {"wifi": "Casa"}}, change("phone", "start", bluetooth="Casa"), None),
    # Bluetooth: connect, disconnect, held
    ({"kind": "phone", "match": {"bluetooth": "Coche"}}, change("phone", "start", bluetooth="Coche"), "start"),
    ({"kind": "phone", "match": {"bluetooth": "Coche"}, "edge": "end"}, change("phone", "end", bluetooth="Coche"), "start"),
    ({"kind": "phone", "match": {"bluetooth": "Coche"}, "while": True}, change("phone", "start", bluetooth="Coche"), "start"),
    ({"kind": "phone", "match": {"bluetooth": "Coche"}}, change("phone", "start", bluetooth="Auriculares"), None),
    # a notification: by package or by name, with words in its text
    ({"kind": "notification", "match": {"app": "com.renfe.app"}}, change("notification", app="com.renfe.app", label="Renfe"), "start"),
    ({"kind": "notification", "match": {"app": "Renfe"}}, change("notification", app="com.renfe.app", label="Renfe"), "start"),
    ({"kind": "notification", "match": {"app": "Renfe", "contains": "retraso"}}, change("notification", app="com.renfe.app", label="Renfe", text="Tu tren lleva RETRASO"), "start"),
    ({"kind": "notification", "match": {"app": "Renfe", "contains": "retraso"}}, change("notification", app="com.renfe.app", label="Renfe", text="Buen viaje"), None),
    ({"kind": "notification", "match": {"app": "Renfe", "contains": "retraso"}}, change("notification", app="com.renfe.app", label="Renfe"), None),
    ({"kind": "notification", "match": {"app": "Renfe"}}, change("notification", app="org.telegram", label="Telegram"), None),
    # a kind never fits another
    ({"kind": "place", "match": {"place": "Casa"}}, change("phone", "start", state="charging"), None),
]


def test_the_table_covers_every_kind_the_phone_notices():
    assert {Trigger.model_validate(t).kind for t, _, _ in TABLE} == set(PHONE_KINDS)
    assert {c.kind for _, c, _ in TABLE} == set(PHONE_KINDS)


@pytest.mark.parametrize("trigger, fired, does", TABLE)
def test_what_each_trigger_fits(trigger, fired, does):
    t = Trigger.model_validate(trigger)
    assert fits(t, fired, PLACES) == does
    s = server_settings_like()
    assert said(t, s, "es") and said(t, s, "en") and "{" not in said(t, s, "es")


def server_settings_like():
    from medra.settings import Settings

    return Settings()


@pytest.mark.parametrize(
    "bad",
    [
        {"kind": "place", "edge": "arrive"},
        {"kind": "place", "place": "p1", "edge": "start"},
        {"kind": "phone", "edge": "start"},
        {"kind": "phone", "state": "charging", "wifi": "Casa", "edge": "start"},
        {"kind": "phone", "state": "charging"},
        {"kind": "phone", "state": "unlock", "edge": "end"},
        {"kind": "phone", "state": "flying", "edge": "start"},
        {"kind": "notification", "edge": "start", "app": "x"},
        {"kind": "notification"},
        {"kind": "phone", "state": "charging", "edge": "start", "text": "x"},
    ],
)
def test_a_change_says_what_it_is(bad):
    with pytest.raises(ValueError):
        Fired.model_validate({"id": "x", "at": T0.isoformat(), **bad})


class R:
    def __init__(self, *when, id="r1", paused=False, proposed=False):
        self.id, self.paused, self.proposed = id, paused, proposed
        self.when = [Trigger.model_validate(w) for w in when]
        self.schedule, self.events, self.catch_up_minutes = None, [], None


def test_the_phone_is_asked_to_watch_only_what_active_routines_listen_to():
    s = server_settings_like()
    active = R(
        {"kind": "place", "match": {"place": "Gimnasio"}},
        {"kind": "place", "match": {"place": "Biblioteca"}},
        {"kind": "phone", "match": {"state": "charging"}, "while": True},
        {"kind": "phone", "match": {"wifi": "Casa"}},
        {"kind": "phone", "match": {"wifi": "casa"}, "edge": "end"},
        {"kind": "phone", "match": {"bluetooth": "Coche"}},
        {"kind": "notification", "match": {"app": "Renfe"}},
        {"kind": "time", "schedule": {"kind": "day", "at": "07:00"}},
    )
    paused = R({"kind": "phone", "match": {"state": "unlock"}}, {"kind": "notification", "match": {"app": "Telegram"}}, id="r2", paused=True)
    proposed = R({"kind": "place", "match": {"place": "Casa"}}, id="r3", proposed=True)
    w = watched([active, paused, proposed], s, PLACES)
    assert w["places"] == [{"id": "p1", "name": "Gimnasio", "lat": 43.37, "lon": -8.40, "radius_m": s.routines.place.radius_m}]
    assert w["unknown_places"] == ["Biblioteca"]
    assert (w["wifi"], w["bluetooth"], w["states"], w["apps"], w["text"]) == (["Casa"], ["Coche"], ["charging"], ["Renfe"], False)
    assert watched([], s, PLACES)["version"] != w["version"] == watched([active], s, PLACES)["version"]
    # Every limit is a setting: what goes over it is left out and counted.
    s.routines.watch.notification_apps_max = 1
    many = watched([R(*({"kind": "notification", "match": {"app": a}} for a in ("A", "B", "C")))], s, PLACES)
    assert many["apps"] == ["A"] and many["left_out"] == {"apps": 2}
    s.routines.place.radius_m = 300
    assert watched([active], s, PLACES)["places"][0]["radius_m"] == 300
    s.router.share_text = True
    assert watched([active], s, PLACES)["text"] is True


def test_a_change_is_taken_only_for_what_was_asked():
    w = watched([R({"kind": "phone", "match": {"wifi": "Casa"}}, {"kind": "notification", "match": {"app": "Renfe"}}, {"kind": "place", "match": {"place": "Casa"}})], server_settings_like(), PLACES)
    assert asked(change("phone", "start", wifi="CASA"), w)
    assert not asked(change("phone", "start", wifi="Bar"), w)
    assert not asked(change("phone", "start", state="charging"), w)
    assert asked(change("notification", app="com.renfe.app", label="Renfe"), w)
    assert asked(change("place", "arrive", place="p2"), w) and not asked(change("place", "arrive", place="p1"), w)


class Clock:
    def __init__(self):
        self.t = T0

    def now(self):
        return self.t


def phone(tmp_path, **settings):
    s = server_settings(tmp_path, **settings)
    clock = Clock()
    book = RoutineBook(s, now=clock.now)
    fired: list = []

    def fire(routine, detail, event):
        fired.append((routine.name, event, detail))
        return True

    return s, clock, book, fired, PhoneTriggers(s, book.every, lambda: PLACES, fire, clock.now)


def test_a_change_sent_twice_or_too_late_or_not_asked_starts_nothing(tmp_path):
    s, clock, book, fired, triggers = phone(tmp_path)
    charge = book.create("general", RoutineChange(name="Cargar", prompt="x", when=[{"kind": "phone", "match": {"state": "charging"}}]))
    body = {"id": "a1", "kind": "phone", "state": "charging", "edge": "start", "at": T0.isoformat()}
    assert triggers.take(body) == {"taken": True, "woke": [charge.id], "ended": [], "late": []}
    assert triggers.take(body) == {"taken": False, "why": "seen"}
    assert triggers.take({**body, "id": "a2", "state": "unlock"}) == {"taken": False, "why": "not_watched"}
    clock.t = T0 + timedelta(minutes=s.routines.watch.max_age_minutes + 1)
    assert triggers.take({**body, "id": "a3"})["late"] == [charge.id]
    assert [(n, e) for n, e, _ in fired] == [("Cargar", "phone.start")]
    # A paused routine is not watched at all.
    book.update("general", charge.id, RoutineChange(paused=True))
    assert triggers.take({**body, "id": "a4", "at": clock.t.isoformat()}) == {"taken": False, "why": "not_watched"}


def test_a_held_trigger_starts_when_its_state_begins_and_ends_when_it_ends(tmp_path):
    s, clock, book, fired, triggers = phone(tmp_path)
    gym = book.create("general", RoutineChange(name="Gimnasio", prompt="x", when=[{"kind": "place", "match": {"place": "Gimnasio"}, "while": True}]))
    arrive = {"id": "g1", "kind": "place", "place": "p1", "edge": "arrive", "at": T0.isoformat()}
    assert triggers.take(arrive)["woke"] == [gym.id]
    # The geofence says it again: its state already began, so nothing starts again.
    assert triggers.take({**arrive, "id": "g2"})["woke"] == []
    assert triggers.take({**arrive, "id": "g3", "edge": "leave"}) == {"taken": True, "woke": [], "ended": [gym.id], "late": []}
    assert triggers.take({**arrive, "id": "g4"})["woke"] == [gym.id]
    assert fired[0] == ("Gimnasio", "place.arrive", {"place": "Gimnasio", "edge": "arrive"})
    assert triggers.last_for(gym)[1]["detail"]["place"] == "Gimnasio"


def test_a_notifications_text_goes_only_under_the_share_text_switch(tmp_path):
    s, clock, book, fired, triggers = phone(tmp_path)
    book.create("general", RoutineChange(name="Renfe", prompt="x", when=[{"kind": "notification", "match": {"app": "Renfe"}}]))
    book.create("general", RoutineChange(name="Retraso", prompt="x", when=[{"kind": "notification", "match": {"app": "Renfe", "contains": "retraso"}}]))
    body = {"id": "n1", "kind": "notification", "app": "com.renfe.app", "label": "Renfe", "title": "Tren 123", "text": "Lleva retraso", "at": T0.isoformat()}
    triggers.take(body)
    # Off: the text is dropped before anything reads it, so a check on its words cannot hold either.
    assert fired == [("Renfe", "phone_notification", {"app": "com.renfe.app", "label": "Renfe"})]
    s.router.share_text = True
    s.routines.watch.text_max_chars = 5
    triggers.take({**body, "id": "n2"})
    assert [(n, e) for n, e, _ in fired[1:]] == [("Renfe", "phone_notification.text"), ("Retraso", "phone_notification.text")]
    assert fired[2][2] == {"app": "com.renfe.app", "label": "Renfe", "title": "Tren ", "text": "Lleva"}
    assert event_of(change("notification", app="a")) == "phone_notification"


def test_the_phone_reports_its_android_permissions_and_admit_reads_them(tmp_path):
    from medra.wake.admit import access

    s, clock, book, fired, triggers = phone(tmp_path)
    book.access = access(s, None, None, triggers.grants.has)
    car = {"kind": "phone", "match": {"bluetooth": "Coche"}}
    draft = book.create("general", RoutineChange(name="Coche", prompt="x", when=[car], paused=True))
    assert [p.shown(s, "es")["text"] for p in book.problems(draft)] == ["Medra necesita el permiso de dispositivos cercanos en el móvil"]
    triggers.grants.report(["nearby_devices", "something_else"])
    assert triggers.grants.reported()["granted"] == ["nearby_devices"]
    assert book.problems(draft) == []
    with pytest.raises(Exception):
        triggers.grants.report("nearby_devices")


def test_the_routes(tmp_path):
    s, clock, book, fired, triggers = phone(tmp_path)
    book.create("general", RoutineChange(name="Cargar", prompt="x", when=[{"kind": "phone", "match": {"state": "charging"}}]))
    app = FastAPI()
    add_watch_routes(app, triggers, lambda: None)
    with TestClient(app) as client:
        assert client.get("/routines/watch").json()["states"] == ["charging"]
        assert client.post("/routines/fired", json={"id": "x", "kind": "phone", "at": T0.isoformat()}).status_code == 400
        assert client.post("/routines/fired", json={"id": "x", "kind": "phone", "state": "charging", "edge": "start", "at": T0.isoformat()}).json()["taken"] is True
        assert client.post("/routines/grants", json={"granted": ["background_location"]}).json()["granted"] == ["background_location"]
        assert client.post("/routines/grants", json={"granted": "x"}).status_code == 400


@pytest.mark.anyio
async def test_case_18_the_cars_bluetooth_starts_its_routine_through_the_waker(tmp_path):
    """"Cuando me suba al coche, ábreme Maps": the phone connects to the car's Bluetooth and the routine wakes once, through
    the same gate as any other wake; the disconnection starts nothing."""
    settings = server_settings(tmp_path)
    clock = Clock()
    book = RoutineBook(settings, now=clock.now)
    began: list = []

    async def begin(routine, message, ended):
        began.append((routine.name, message))
        return "r1"

    waker = Waker(settings, book, FakeRuns(), begin, lambda a: True, now=clock.now)
    car = book.create("general", RoutineChange(name="Coche", prompt="Dime la ruta a casa.", when=[{"kind": "phone", "match": {"bluetooth": "Coche"}}]))
    triggers = PhoneTriggers(settings, book.every, lambda: [], waker.fire, clock.now)
    waker.heard_last = triggers.last_for
    connect = {"id": "b1", "kind": "phone", "bluetooth": "Coche", "edge": "start", "at": T0.isoformat()}
    assert triggers.take(connect)["woke"] == [car.id]
    assert triggers.take({**connect, "id": "b2", "edge": "end"})["woke"] == []
    while waker._tasks:
        await asyncio.gather(*list(waker._tasks), return_exceptions=True)
    [(name, message)] = began
    assert name == "Coche" and "Coche" in message
    [row] = waker.log.rows()
    assert row["trigger"] == {"kind": "event", "event": "phone.start", "detail": {"bluetooth": "Coche", "edge": "start"}}
    assert (await waker.try_last(car))["trigger"]["detail"]["bluetooth"] == "Coche"
