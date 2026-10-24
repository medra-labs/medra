"""Learning from the person through permissions (medra/learning): every kind of signal under the one rule (on, off,
retention, what may not be kept), the learners on synthetic data (a night across midnight, missing data, routines, app
habits, the shape of the day), "Lo que sé de ti" (correct, forget, forget a kind, and forgetting means it is not learned
again), the note the agents read, the morning summary's sleep line and proposed alarm, the adviser and the offers."""

import asyncio
from datetime import date, datetime, timedelta
from zoneinfo import ZoneInfo

import pytest
from fastapi.testclient import TestClient

from medra.harness.agents import load_templates
from medra.learning.consolidate import Learner, propose_alarm
from medra.learning.facts import FactBook, say, words_for
from medra.learning.kinds import KINDS
from medra.learning.learners import app_habits, circular_median, day_shape, last_night, nights, routines, sleep_window
from medra.learning.store import SignalStore
from medra.memory.book import MemoryBook
from medra.server import create_app
from medra.settings import Settings

from tests.test_wake import server_settings

ZONE = ZoneInfo("Europe/Madrid")
NOW = datetime(2026, 10, 23, 12, 0, tzinfo=ZONE)


def iso(moment: datetime) -> str:
    return moment.isoformat()


def settings_for(tmp_path, **learning) -> Settings:
    s = server_settings(tmp_path)
    s.learning = s.learning.model_copy(update={"dir": tmp_path / "learning", **learning})
    return s


def on_all(store: SignalStore) -> None:
    for kind in KINDS:
        store.set_kind(kind, True)


# --- one item of every kind, as the phone sends it -----------------------------------------------------------------

def sample(kind: str, moment: datetime) -> dict:
    later = iso(moment + timedelta(minutes=30))
    return {
        "screen": {"at": iso(moment), "state": "off"},
        "app_use": {"app": "com.whatsapp", "label": "WhatsApp", "start": iso(moment), "end": later, "seconds": 600},
        "notifications": {"at": iso(moment), "app": "com.whatsapp", "label": "WhatsApp", "category": "msg"},
        "calendar": {"id": "ev1", "start": iso(moment), "end": later, "title": "Clase"},
        "location": {"place": "c3", "label": "Gimnasio", "start": iso(moment), "end": later},
        "points": {"at": iso(moment), "lat": 40.0001, "lon": -3.0001, "accuracy_m": 25.0},
        "reading": {"at": iso(moment), "event": "answer", "ref": "c1:3", "depth": 0.95, "seconds": 20.0, "device": "phone"},
    }[kind]


def test_every_kind_has_a_sample_a_setting_and_a_permission():
    s = Settings()
    for kind, spec in KINDS.items():
        assert sample(kind, NOW)
        assert getattr(s.learning, kind).on is False, f"{kind} must start off"
        assert spec.permission
    assert set(KINDS) == {"screen", "app_use", "notifications", "calendar", "location", "points", "reading"}


def test_points_keep_their_coordinates_under_their_own_switch(tmp_path):
    s = settings_for(tmp_path)
    assert s.learning.points.retention_days == 30 and s.learning.location.raw is False
    store = SignalStore(s, lambda: NOW)
    store.set_kind("location", True)
    # Visits on do not let points in: points have their own switch.
    assert store.take({"points": [sample("points", NOW)]})["points"]["reason"] == "off"
    store.set_kind("points", True)
    bad = {"at": iso(NOW), "lat": 91, "lon": 0}
    out = store.take({"points": [sample("points", NOW), bad, {"at": iso(NOW), "lon": 0}]})
    assert out["points"]["stored"] == 1 and out["points"]["refused"] == 2 and "dropped" not in out["points"]
    assert store.read("points", NOW.date()) == [sample("points", NOW)]


@pytest.mark.parametrize("kind", list(KINDS))
def test_a_kind_that_is_off_is_refused_and_nothing_is_stored(tmp_path, kind):
    store = SignalStore(settings_for(tmp_path), lambda: NOW)
    out = store.take({kind: [sample(kind, NOW)]})
    assert out[kind] == {"stored": 0, "refused": 1, "reason": "off"}
    assert store.days(kind) == [] and not (tmp_path / "learning" / "signals").exists()


@pytest.mark.parametrize("kind", list(KINDS))
def test_a_kind_that_is_on_is_stored_by_day_once(tmp_path, kind):
    store = SignalStore(settings_for(tmp_path), lambda: NOW)
    store.set_kind(kind, True)
    item = sample(kind, NOW - timedelta(days=1))
    assert store.take({kind: [item, item]})[kind]["stored"] == 2
    assert store.take({kind: [item]})[kind]["stored"] == 1  # sent again: the same item
    assert store.days(kind) == ["2026-10-22"]
    assert len(store.read(kind, date(2026, 10, 22))) == 1
    # Off again: refused, and what was kept stays until its retention or until the person deletes it.
    store.set_kind(kind, False)
    assert store.take({kind: [item]})[kind]["reason"] == "off"
    assert store.delete(kind) == 1 and store.days(kind) == []


@pytest.mark.parametrize("kind", list(KINDS))
def test_each_kind_keeps_only_its_retention(tmp_path, kind):
    s = settings_for(tmp_path)
    keep = getattr(s.learning, kind).retention_days
    store = SignalStore(s, lambda: NOW)
    store.set_kind(kind, True)
    old, recent = NOW - timedelta(days=keep + 2), NOW - timedelta(days=keep - 1)
    store.take({kind: [sample(kind, old)]})
    store.take({kind: [sample(kind, recent) | ({"id": "ev2"} if kind == "calendar" else {})]})
    assert store.days(kind) == [recent.date().isoformat()]


@pytest.mark.parametrize("kind", list(KINDS))
def test_a_server_that_takes_no_signals_refuses_every_kind(tmp_path, kind):
    store = SignalStore(settings_for(tmp_path, enabled=False), lambda: NOW)
    store.set_kind(kind, True)
    assert store.take({kind: [sample(kind, NOW)]})[kind]["reason"] == "server_off"


def test_an_unknown_kind_and_a_bad_item_are_refused(tmp_path):
    store = SignalStore(settings_for(tmp_path), lambda: NOW)
    on_all(store)
    out = store.take({"heartbeat": [{}], "screen": [{"at": "yesterday", "state": "off"}, {"at": "2026-10-22T10:00:00", "state": "off"}, sample("screen", NOW)]})
    assert out["heartbeat"]["reason"] == "unknown"
    assert out["screen"]["stored"] == 1 and out["screen"]["refused"] == 2  # no time, and a time with no offset


def test_notification_text_and_coordinates_are_dropped_unless_allowed(tmp_path):
    store = SignalStore(settings_for(tmp_path), lambda: NOW)
    on_all(store)
    note = {**sample("notifications", NOW), "title": "Marta", "text": "¿Vienes?"}
    visit = {**sample("location", NOW), "lat": 42.23, "lon": -8.72}
    out = store.take({"notifications": [note], "location": [visit]})
    assert out["notifications"]["dropped"] == ["text", "title"] and out["location"]["dropped"] == ["lat", "lon"]
    kept = store.read("notifications", NOW.date())[0]
    assert "text" not in kept and "title" not in kept and kept["category"] == "msg"
    assert "lat" not in store.read("location", NOW.date())[0]
    # With the later settings on, they are kept.
    s = settings_for(tmp_path / "b")
    s.learning.notifications.text = True
    s.learning.location.raw = True
    store = SignalStore(s, lambda: NOW)
    on_all(store)
    store.take({"notifications": [note], "location": [visit]})
    assert store.read("notifications", NOW.date())[0]["text"] == "¿Vienes?" and store.read("location", NOW.date())[0]["lat"] == 42.23


def test_a_batch_too_large_is_refused_whole(tmp_path):
    store = SignalStore(settings_for(tmp_path, max_batch_items=2), lambda: NOW)
    on_all(store)
    with pytest.raises(Exception):
        store.take({"screen": [sample("screen", NOW)] * 3})


# --- the learners --------------------------------------------------------------------------------------------------

def day_of_screen(morning: date, sleep_at: tuple[int, int] = (23, 30), wake_at: tuple[int, int] = (7, 10), glance: bool = False) -> list[dict]:
    """A day of screen events: the night that ends on [morning], then a day with the evening the busiest."""
    def t(day: date, hour: int, minute: int = 0) -> str:
        return iso(datetime(day.year, day.month, day.day, hour, minute, tzinfo=ZONE))

    bed_day = morning - timedelta(days=1) if sleep_at[0] >= 12 else morning
    events = [{"at": t(bed_day, *sleep_at), "state": "off"}]
    if glance:  # a look at the phone at 3, for two minutes
        events += [{"at": t(morning, 3, 0), "state": "on"}, {"at": t(morning, 3, 2), "state": "off"}]
    events.append({"at": t(morning, *wake_at), "state": "on"})
    # The day: short uses, and the evening from 19:00 until bed the busiest.
    for hour, minute, state in ((8, 0, "off"), (10, 0, "on"), (10, 30, "off"), (13, 0, "on"), (14, 0, "off"), (16, 0, "on"), (16, 30, "off"), (19, 0, "on")):
        events.append({"at": t(morning, hour, minute), "state": state})
    return events


def week_of_screen(days: int = 6, **kw) -> list[dict]:
    out: list[dict] = []
    for i in range(days, 0, -1):
        out += day_of_screen(NOW.date() - timedelta(days=i - 1), **kw)
    return out


def test_clock_times_are_averaged_on_a_circle():
    assert round(circular_median([23 * 60 + 50, 10])) in (0, 1440)
    assert round(circular_median([23 * 60, 1 * 60, 0])) % 1440 == 0
    assert round(circular_median([7 * 60, 7 * 60 + 20, 7 * 60 + 10])) == 7 * 60 + 10


def test_the_sleep_window_crosses_midnight(tmp_path):
    s = Settings().learning.sleep
    screen = week_of_screen(6, glance=True)
    found = nights(screen, s)
    assert len(found) >= 5
    assert all(n.start.hour == 23 and n.end.hour == 7 for n in found)  # the glance at 3 did not split a night
    fact = sleep_window(screen, NOW, s)
    assert fact["id"] == "sleep.window" and fact["value"]["start"] == "23:30" and fact["value"]["end"] == "07:10"
    assert 7.5 <= fact["value"]["hours"] <= 7.8 and fact["sources"] == {"screen": len(found)}
    # Bedtimes on both sides of midnight average near midnight, not noon.
    mixed = day_of_screen(NOW.date() - timedelta(days=2), sleep_at=(23, 40)) + day_of_screen(NOW.date() - timedelta(days=1), sleep_at=(0, 20)) + day_of_screen(NOW.date(), sleep_at=(23, 50))
    fact = sleep_window(mixed, NOW, s)
    assert fact["value"]["start"] in ("23:50", "23:55", "00:00")


def test_missing_data_is_not_sleep(tmp_path):
    s = Settings().learning.sleep
    # Two nights only: too few to say.
    assert sleep_window(week_of_screen(2), NOW, s) is None
    # A night with no events is left out, and a block of 30 h off (the phone died) is a hole, not a long sleep.
    hole = [{"at": iso(NOW - timedelta(days=9, hours=6)), "state": "off"}, {"at": iso(NOW - timedelta(days=8)), "state": "on"}]
    found = nights(hole + week_of_screen(3), s)
    assert all(n.hours < 14 for n in found) and len(found) == 3
    # An "off" with no "on" after it (the data ends) gives no night.
    assert nights([{"at": iso(NOW - timedelta(hours=8)), "state": "off"}], s) == []
    assert last_night(week_of_screen(3), NOW.date(), s).hours == pytest.approx(7 + 40 / 60)
    assert last_night([], NOW.date(), s) is None


def visit(place: str, start: datetime, hours: float, label: str | None = None) -> dict:
    return {"place": place, "start": iso(start), "end": iso(start + timedelta(hours=hours)), **({"label": label} if label else {})}


def gym_weeks(weeks: int = 3) -> list[dict]:
    out = []
    monday = NOW.date() - timedelta(days=NOW.weekday())
    for w in range(1, weeks + 1):
        week = monday - timedelta(weeks=w)
        for weekday, minute in ((1, 25), (3, 35)):  # Tuesday 18:25, Thursday 18:35
            day = week + timedelta(days=weekday)
            out.append(visit("c3", datetime(day.year, day.month, day.day, 18, minute, tzinfo=ZONE), 1.5, "Gimnasio"))
        for d in range(7):  # home every night, 22:00 to 08:00
            day = week + timedelta(days=d)
            out.append(visit("c1", datetime(day.year, day.month, day.day, 22, 0, tzinfo=ZONE), 10, "Casa"))
    out.append(visit("c9", NOW - timedelta(days=4), 2, "Cine"))  # once is not a routine
    return out


def test_routines_from_repeated_visits(tmp_path):
    s = Settings().learning.routines
    found = routines(gym_weeks(3), NOW, s)
    assert [f["id"] for f in found] == ["routine.c3"]  # not home, not the cinema
    assert found[0]["value"]["slots"] == [{"days": [1, 3], "time": "18:30"}]
    words = words_for(Settings(), "es")
    assert say(found[0], words) == "Gimnasio: martes y jueves hacia las 18:30"
    assert say(found[0], words_for(Settings(), "en")) == "Gimnasio: Tuesdays and Thursdays around 18:30"
    # Two weeks are not enough by default.
    assert routines(gym_weeks(2), NOW, s) == []


def test_app_habits(tmp_path):
    s = Settings().learning.apps
    use = []
    for i in range(1, 6):
        day = NOW.date() - timedelta(days=i)
        start = datetime(day.year, day.month, day.day, 21, 0, tzinfo=ZONE)
        use.append({"app": "com.whatsapp", "label": "WhatsApp", "start": iso(start), "end": iso(start + timedelta(hours=1)), "seconds": 2700})
        use.append({"app": "com.rare", "start": iso(start), "end": iso(start + timedelta(hours=1)), "seconds": 60})
    found = app_habits(use, NOW, s)
    assert [f["id"] for f in found] == ["app.com.whatsapp"]
    assert found[0]["value"]["minutes"] == 45 and found[0]["value"]["hours"] == [21, 22]
    assert say(found[0], words_for(Settings(), "es")) == "WhatsApp: unos 45 min al día, sobre todo de 21:00 a 22:00"
    assert app_habits([], NOW, s) == []


def test_the_shape_of_the_day(tmp_path):
    lr = Settings().learning
    fact = day_shape(week_of_screen(7), NOW, lr.day, lr.sleep)
    assert fact["value"]["weekday_start"] == "07:10" and fact["value"]["busy"][0] == 19
    assert day_shape(week_of_screen(2), NOW, lr.day, lr.sleep) is None


# --- "Lo que sé de ti" ----------------------------------------------------------------------------------------------

def learner_for(tmp_path, now=lambda: NOW) -> Learner:
    s = settings_for(tmp_path)
    store = SignalStore(s, now)
    return Learner(s, store, FactBook(s, now), MemoryBook.of(s), now)


def test_nothing_learns_until_the_person_turns_it_on(tmp_path):
    learner = learner_for(tmp_path)
    learner.store.set_kind("screen", True)
    learner.store.take({"screen": week_of_screen(6)})
    assert learner.consolidate()["added"] == []  # the signal is allowed, the learner is not on
    learner.store.set_learner("sleep", True)
    assert learner.consolidate()["added"] == ["sleep.window"]
    learner.store.set_kind("screen", False)  # the learner stops when its signal goes
    assert not learner.runs("sleep") and learner.consolidate()["updated"] == []


def test_forget_means_it_is_not_learned_again(tmp_path):
    learner = learner_for(tmp_path)
    for kind in ("screen", "location"):
        learner.store.set_kind(kind, True)
    for name in ("sleep", "routines"):
        learner.store.set_learner(name, True)
    learner.store.take({"screen": week_of_screen(6), "location": gym_weeks(3)})
    assert set(learner.consolidate()["added"]) == {"sleep.window", "routine.c3"}
    learner.facts.forget("sleep.window")
    result = learner.consolidate()
    assert "sleep.window" in result["kept_out"] and "sleep.window" not in [f["id"] for f in learner.facts.listing()["facts"]]
    note = learner.memory.read(learner.facts.note_name("en"))
    assert "sleep" not in note and "Gimnasio" in note  # gone from the note the agents read too
    learner.facts.allow("sleep.window")
    assert "sleep.window" in learner.consolidate()["added"]
    # Forgetting a kind forgets all of it, and none of it comes back.
    assert learner.facts.forget_kind("routine") == ["routine.c3"]
    assert "routine.c3" in learner.consolidate()["kept_out"]
    learner.facts.allow_kind("routine")
    assert "routine.c3" in learner.consolidate()["added"]


def test_a_correction_wins_over_what_is_learned(tmp_path):
    learner = learner_for(tmp_path)
    learner.store.set_kind("screen", True)
    learner.store.set_learner("sleep", True)
    learner.store.take({"screen": week_of_screen(6)})
    learner.consolidate()
    learner.facts.correct("sleep.window", value={"start": "23:00"})
    learner.consolidate()
    row = learner.facts.listing("es")["facts"][0]
    assert row["value"]["start"] == "23:00" and row["learned_value"]["start"] == "23:30" and row["corrected"]
    assert row["text"].startswith("Sueles dormir de 23:00 a 07:10")
    learner.facts.correct("sleep.window", text="Duermo de 23 a 7")
    assert learner.facts.listing("es")["facts"][0]["text"] == "Duermo de 23 a 7"
    with pytest.raises(Exception):
        learner.facts.correct("sleep.window", value={"bedtime": "23:00"})


def test_deleting_or_rewriting_the_line_in_memory_forgets_or_corrects_the_fact(tmp_path):
    learner = learner_for(tmp_path)
    for kind in ("screen", "location"):
        learner.store.set_kind(kind, True)
    for name in ("sleep", "routines"):
        learner.store.set_learner(name, True)
    learner.store.take({"screen": week_of_screen(6), "location": gym_weeks(3)})
    learner.consolidate()
    name = learner.facts.note_name("en")
    lines = learner.memory.read(name).splitlines()
    sleep_at = next(i for i, line in enumerate(lines) if "sleep" in line)
    learner.memory.person_changes(name, "delete", sleep_at)
    gym_at = next(i for i, line in enumerate(learner.memory.read(name).splitlines()) if "Gimnasio" in line)
    learner.memory.person_changes(name, "edit", gym_at, "- Boxeo los martes y jueves a las 18:30")
    learner.consolidate()
    rows = {f["id"]: f for f in learner.facts.listing()["facts"]}
    assert "sleep.window" not in rows and "sleep.window" in learner.facts.listing()["forgotten"]
    assert rows["routine.c3"]["text"] == "Boxeo los martes y jueves a las 18:30"
    assert learner.memory.person_removed(name) == []  # taken in, not kept as lines an agent may not write


# --- the morning summary -------------------------------------------------------------------------------------------

def test_the_alarm_is_proposed_from_the_calendar_and_the_usual_sleep():
    tomorrow = date(2026, 10, 24)
    first = {"id": "a", "start": "2026-10-24T09:00:00+02:00", "end": "2026-10-24T10:00:00+02:00", "title": "Clase"}
    allday = {"id": "b", "start": "2026-10-24T00:00:00+02:00", "end": "2026-10-25T00:00:00+02:00", "all_day": True}
    sleep = {"start": "23:30", "end": "07:10", "hours": 7.5}
    line = propose_alarm([allday, first], sleep, tomorrow, 75, "05:30")
    assert "07:45" in line and "Clase" in line and "00:15" in line and "Only propose" in line
    assert "07:10" in propose_alarm([], sleep, tomorrow, 75, "05:30")
    assert propose_alarm([], None, tomorrow, 75, "05:30") is None
    early = {**first, "start": "2026-10-24T06:00:00+02:00"}
    assert propose_alarm([early], sleep, tomorrow, 75, "05:30") is None  # earlier than the earliest


def test_the_morning_says_how_you_slept_only_when_the_person_allowed_it(tmp_path):
    learner = learner_for(tmp_path)
    learner.store.set_kind("screen", True)
    learner.store.take({"screen": week_of_screen(6)})
    assert learner.morning_lines(NOW.date()) == []  # the screen is allowed but learning the sleep is not on
    learner.store.set_learner("sleep", True)
    learner.consolidate()
    lines = learner.morning_lines(NOW.date())
    assert len(lines) == 1 and "7 h 40" in lines[0]  # the summary proposes no alarm: the adviser's night review does
    learner.store.set_kind("screen", False)
    assert learner.morning_lines(NOW.date()) == []


# --- over HTTP: signals, "Lo que sé de ti", offers, the adviser ------------------------------------------------------

def test_the_endpoints_offers_and_the_adviser(tmp_path):
    s = settings_for(tmp_path)
    with TestClient(create_app(s)) as client:
        offered = {o["id"]: o for o in client.get("/offers", params={"lang": "es"}).json()["offers"]}
        assert {"morning", "adviser", "learn.sleep", "learn.routines", "learn.apps", "learn.day", "signal.notifications", "signal.calendar"} <= set(offered)
        assert offered["learn.sleep"]["needs"] == [{"permission": "usage_access", "label": "Acceso de uso"}] and offered["learn.sleep"]["signals"] == ["screen"]
        assert offered["adviser"]["title"] == "Consejero"
        # Points are offered on their own, right after the offer that turns on visits.
        order = list(offered)
        assert order.index("signal.points") == order.index("learn.routines") + 1
        assert offered["signal.points"]["signals"] == ["points"] and offered["signal.points"]["needs"][0]["permission"] == "background_location"
        assert offered["signal.points"]["title"] == "Tu ubicación cada pocos minutos"
        # Nothing is on by itself.
        assert all(not k["on"] for k in client.get("/signals").json()["kinds"])
        assert client.post("/signals", json={"signals": {"screen": week_of_screen(6)}}).json()["kinds"]["screen"]["reason"] == "off"
        # Accepting an offer turns on what it needs, and it is no longer offered.
        taken = client.post("/offers/learn.sleep/accept", params={"lang": "es"}).json()
        assert taken["taken"] and "learn.sleep" not in {o["id"] for o in taken["offers"]}
        assert client.post("/signals", json={"signals": {"screen": week_of_screen(6)}}).json()["kinds"]["screen"]["stored"] > 0
        assert client.post("/learning/consolidate").status_code == 200
        known = client.get("/learning", params={"lang": "es"}).json()
        assert [f["id"] for f in known["facts"]] == ["sleep.window"]
        assert known["facts"][0]["sources"] == ["screen"] and known["facts"][0]["first_seen"] and known["note"] == "Lo que sé de ti"
        corrected = client.post("/learning/facts/sleep.window", json={"text": "Duermo poco"}, params={"lang": "es"}).json()
        assert corrected["text"] == "Duermo poco"
        assert client.post("/learning/facts/sleep.window/forget").json() == {"forgotten": "sleep.window", "still_there": False}
        client.post("/learning/consolidate")
        assert client.get("/learning").json()["facts"] == []
        assert client.post("/learning/kinds/sleep/forget").json()["forgotten_kinds"] == ["sleep"]
        assert client.post("/learning/kinds/nothing/forget").status_code == 404
        assert client.post("/signals/kinds/screen", json={"on": False}).json()["on"] is False
        assert client.delete("/signals/screen").json()["days"] == 0
        # The adviser: hired from its offer, with its two routines and its tool.
        assert client.post("/offers/adviser/accept").json()["taken"]
        assert [r["name"] for r in client.get("/agents/adviser/routines").json()] == ["Repaso del día", "Repaso de la semana"]
        assert client.get("/agents/adviser").json()["state"] == "active"
        # Dismissed, an offer is not offered again.
        client.post("/offers/morning/dismiss")
        assert "morning" not in {o["id"] for o in client.get("/offers").json()["offers"]}


def test_the_adviser_reads_the_facts_and_the_signals(tmp_path):
    from medra.learning.api import learning_tools

    learner = learner_for(tmp_path)
    for kind in ("screen", "notifications"):
        learner.store.set_kind(kind, True)
    learner.store.set_learner("sleep", True)
    learner.store.take({"screen": week_of_screen(6), "notifications": [sample("notifications", NOW - timedelta(hours=2))]})
    learner.consolidate()
    tool = learning_tools(learner)[0]
    text = asyncio.run(tool.run({"days": 3}))
    assert "You usually sleep from 23:30 to 07:10" in text and "Night to" in text and "Notifications from WhatsApp (msg): 1" in text
    assert "location" not in text.split("Signals the person allows:")[1].split("\n")[0]


def test_the_adviser_is_told_tomorrows_alarm_for_its_night_review_and_only_while_it_is_on(tmp_path):
    from medra.learning.api import learning_tools

    learner = learner_for(tmp_path)
    learner.store.set_kind("screen", True)
    learner.store.take({"screen": week_of_screen(6)})
    tool = learning_tools(learner)[0]
    assert "proposed alarm" not in asyncio.run(tool.run({}))  # nothing to go on: no sleep learned, no calendar
    learner.store.set_learner("sleep", True)
    learner.consolidate()
    text = asyncio.run(tool.run({}))
    assert "For the night review: A proposed alarm for tomorrow" in text and "07:10" in text.split("For the night review:")[1]
    learner.settings.learning.alarm.on = False
    assert "proposed alarm" not in asyncio.run(tool.run({}))
    night = next(r for r in load_templates()["adviser"].routines if r["name"] == "Repaso del día")
    assert "alarm" in night["prompt"]


def test_the_adviser_is_a_template_offered_with_tools_that_exist(tmp_path):
    from medra.harness.agents import load_templates
    from medra.tools.catalogue import build_tools

    adviser = load_templates()["adviser"]
    with TestClient(create_app(settings_for(tmp_path))) as client:
        row = next(a for a in client.get("/agents").json() if a["id"] == "adviser")
        assert row["hired"] is False  # offered, never hired by itself
    known = set(build_tools(settings_for(tmp_path))) | {"learning_read", "delegate"}
    assert set(adviser.tools) <= known and "learning_read" in adviser.tools
    assert len(adviser.routines) == 2



# --- turning a signal off: delete or keep, and the choice remembered as a setting ----------------------------------


@pytest.mark.parametrize("kind", list(KINDS))
def test_turning_any_signal_off_deletes_or_keeps_what_was_kept_and_remembers_the_choice(tmp_path, kind):
    def kept(client) -> int:
        return next(r for r in client.get("/signals").json()["kinds"] if r["kind"] == kind)["days"]

    def send(client) -> None:
        client.post(f"/signals/kinds/{kind}", json={"on": True})
        assert client.post("/signals", json={"signals": {kind: [sample(kind, datetime.now(ZONE) - timedelta(hours=1))]}}).json()["kinds"][kind]["stored"] == 1

    with TestClient(create_app(settings_for(tmp_path))) as client:
        assert next(r for r in client.get("/signals").json()["kinds"] if r["kind"] == kind)["delete_on_off"] is None  # nothing remembered: the phone asks
        send(client)
        # Kept, this once: the days stay until their retention.
        off = client.post(f"/signals/kinds/{kind}", json={"on": False, "delete": False}).json()
        assert off["on"] is False and off["deleted_days"] == 0 and kept(client) == 1 and off["delete_on_off"] is None
        # Deleted, and remembered as the person's value of the setting.
        send(client)
        off = client.post(f"/signals/kinds/{kind}", json={"on": False, "delete": True, "remember": True}).json()
        assert off["deleted_days"] == 1 and kept(client) == 0 and off["delete_on_off"] is True
        setting = next(r for r in client.get("/settings").json()["settings"] if r["name"] == f"learning.{kind}.delete_on_off")
        assert setting["value"] is True and setting["editable"]
        # With a choice remembered, switching off without saying follows it.
        send(client)
        assert client.post(f"/signals/kinds/{kind}", json={"on": False}).json()["deleted_days"] == 1 and kept(client) == 0
        # Forgotten from Avanzado, the phone asks again and nothing is deleted without an answer.
        client.post(f"/settings/learning.{kind}.delete_on_off", json={"value": None})
        send(client)
        off = client.post(f"/signals/kinds/{kind}", json={"on": False}).json()
        assert off["deleted_days"] == 0 and kept(client) == 1 and off["delete_on_off"] is None
        assert client.post(f"/signals/kinds/{kind}", json={"on": False, "remember": True}).status_code == 400
        assert client.post(f"/signals/kinds/{kind}", json={"on": False, "delete": "yes"}).status_code == 400
