"""What a routine needs before it may run (wake/admit.py), walked over the whole table of kinds: every trigger kind in
TRIGGERS, with and without what it needs, and a kind not built yet."""

import typing

import pytest

from medra.settings import Settings
from medra.wake.admit import NEEDS, NEEDS_ACCESS, NOT_BUILT, access, admit
from medra.wake.routines import RoutineBook, RoutineChange, RoutineError
from medra.wake.triggers import SOURCES, TRIGGERS, Trigger, needs_of, said

# One trigger of every kind, and of every source of a moment.
SAMPLES: dict[str, list[dict]] = {
    "time": [{"kind": "time", "schedule": {"kind": "day", "at": "07:00"}}],
    "moment": [{"kind": "moment", "source": s, **({"match": {"calendar": "Turnos"}, "offset_min": -90} if s == "calendar" else {})} for s in SOURCES],
    "calendar": [{"kind": "calendar", "match": {"calendar": "Clases"}, "edge": "end"}, {"kind": "calendar", "match": {"title": "examen"}, "while": True}],
    "place": [{"kind": "place", "match": {"place": "Gimnasio"}, "edge": "arrive"}, {"kind": "place", "match": {"place": "Casa"}, "edge": "leave"}, {"kind": "place", "match": {"place": "Oficina"}, "while": True}],
    "phone": [
        {"kind": "phone", "match": {"state": "charging"}},
        {"kind": "phone", "match": {"state": "charging"}, "edge": "end"},
        {"kind": "phone", "match": {"state": "charging"}, "while": True},
        {"kind": "phone", "match": {"state": "unlock"}},
        {"kind": "phone", "match": {"wifi": "Casa"}, "edge": "start"},
        {"kind": "phone", "match": {"wifi": "Casa"}, "while": True},
        {"kind": "phone", "match": {"bluetooth": "Coche"}},
        {"kind": "phone", "match": {"bluetooth": "Coche"}, "edge": "end"},
    ],
    "notification": [{"kind": "notification", "match": {"app": "Renfe", "contains": "retraso"}}, {"kind": "notification", "match": {"app": "com.renfe.app"}}],
    "home": [{"kind": "home", "entity": "sensor.living_humidity", "above": 70, "for_min": 30}, {"kind": "home", "entity": "binary_sensor.front_door", "to": "on"}, {"kind": "home", "entity": "person.ana"}],
    "event": [{"kind": "event", "event": "app_entry", "match": {"app": "agua"}}],
}


class R:
    """Just enough of a routine for admit: its triggers."""

    def __init__(self, *when):
        self.when = [Trigger.model_validate(w) for w in when]
        self.schedule = None
        self.events = []


def test_the_samples_cover_every_kind_the_model_takes():
    kinds = typing.get_args(Trigger.model_fields["kind"].annotation)
    assert set(kinds) == set(TRIGGERS) == set(SAMPLES)
    for row in TRIGGERS.values():
        assert row.where in ("server", "phone") and row.late and row.gives
        assert all(n in NEEDS for n in row.needs)
    assert all(n in NEEDS for needs in SOURCES.values() for n in needs)


@pytest.mark.parametrize("kind", sorted(SAMPLES))
def test_every_kind_with_and_without_what_it_needs(kind):
    s = Settings()
    for sample in SAMPLES[kind]:
        trigger = Trigger.model_validate(sample)
        routine = R(sample)
        everything = admit(routine, lambda need: True)
        nothing = admit(routine, lambda need: False)
        if not TRIGGERS[kind].built:
            assert [p.code for p in everything] == [NOT_BUILT] == [p.code for p in nothing], kind
            continue
        assert everything == [], (kind, everything)
        assert [p.need for p in nothing] == list(needs_of(trigger))
        for problem in nothing:
            assert problem.code == NEEDS_ACCESS and problem.where == NEEDS[problem.need] and problem.part == "when 1"
            shown = problem.shown(s, "es")
            assert shown["text"].startswith(("Medra necesita", "El Despertador")) and shown["fix"]
        # Each need alone is the only one missing when only it is off.
        for need in needs_of(trigger):
            assert [p.need for p in admit(routine, lambda n, off=need: n != off)] == [need]
        assert said(trigger, s, "es") and said(trigger, s, "en")


def test_a_trigger_takes_only_its_kinds_fields():
    with pytest.raises(ValueError, match="does not take"):
        Trigger.model_validate({"kind": "time", "schedule": {"kind": "day", "at": "07:00"}, "source": "sunrise"})
    with pytest.raises(ValueError, match="narrowed only by"):
        Trigger.model_validate({"kind": "calendar", "match": {"place": "x"}})
    with pytest.raises(ValueError, match="source"):
        Trigger.model_validate({"kind": "moment"})
    with pytest.raises(ValueError, match="edge"):
        Trigger.model_validate({"kind": "calendar", "edge": "arrive"})
    with pytest.raises(ValueError, match="lasts"):
        Trigger.model_validate({"kind": "calendar", "edge": "end", "while": True})
    # The data says "while", as the card does.
    assert Trigger.model_validate({"kind": "calendar", "while": True}).model_dump(exclude_defaults=True) == {"kind": "calendar", "while": True}


def test_access_reads_each_need_from_where_the_person_turns_it_on():
    s = Settings()
    on = {"calendar"}
    has = access(s, lambda kind: kind in on, lambda: False)
    assert has("calendar") and not has("location") and not has("notifications")
    assert not has("alarm_clock") and not has("sun_place") and not has("home_assistant")
    s.alarm_clock = s.alarm_clock.model_copy(update={"mode": "shadow"})
    s.routines.sun.latitude, s.routines.sun.longitude = 43.37, -8.40
    assert has("alarm_clock") and has("sun_place")
    assert access(s, None, lambda: True)("home_assistant")
    assert not has("weather_place")
    s.routines.facts.weather_place = "A Coruña"
    assert has("weather_place")
    assert set(NEEDS) == {"calendar", "location", "notifications", "alarm_clock", "sun_place", "weather_place", "home_assistant", "background_location", "nearby_devices", "notification_access", "notification_text", "dnd_access", "exact_alarms", "full_screen", "post_notifications", "battery_exempt", "push"}
    # Push, as the server's notices know the phone's address on a push server.
    assert not has("push") and access(s, None, None, None, lambda: True)("push")
    # The Android permissions, as the phone last reported them; the notification's text, by the share-text switch.
    phone = access(s, None, None, lambda need: need == "nearby_devices")
    assert all(not phone(n) for n in ("dnd_access", "exact_alarms", "full_screen", "post_notifications", "battery_exempt"))
    assert phone("nearby_devices") and not phone("background_location") and not phone("notification_access")
    assert not access(s)("nearby_devices")
    assert not phone("notification_text")
    s.router.share_text = True
    assert phone("notification_text")


def test_each_phone_trigger_asks_for_the_android_permission_it_needs():
    """Charging and the first unlock need nothing; a Wi-Fi network's name is location data on Android; a Bluetooth device
    needs nearby devices; a place needs location all the time; a notification needs access, and its words the text."""
    want = {
        '{"state": "charging"}': [],
        '{"state": "unlock"}': [],
        '{"wifi": "Casa"}': ["background_location"],
        '{"bluetooth": "Coche"}': ["nearby_devices"],
    }
    import json

    for match, needs in want.items():
        assert list(needs_of(Trigger.model_validate({"kind": "phone", "match": json.loads(match)}))) == needs
    assert list(needs_of(Trigger.model_validate({"kind": "place", "match": {"place": "Gimnasio"}}))) == ["background_location"]
    assert list(needs_of(Trigger.model_validate({"kind": "notification", "match": {"app": "Renfe"}}))) == ["notification_access"]
    assert list(needs_of(Trigger.model_validate({"kind": "notification", "match": {"app": "Renfe", "contains": "retraso"}}))) == ["notification_access", "notification_text"]
    # The card says where to give each, in the person's words.
    s = Settings()
    shown = [p.shown(s, "es") for p in admit(R({"kind": "phone", "match": {"bluetooth": "Coche"}}), lambda need: False)]
    assert shown[0]["text"] == "Medra necesita el permiso de dispositivos cercanos en el móvil" and "ajustes del móvil" in shown[0]["fix"]


@pytest.mark.parametrize(
    "bad, says",
    [
        ({"kind": "phone", "match": {}}, "one thing"),
        ({"kind": "phone", "match": {"state": "charging", "wifi": "Casa"}}, "one thing"),
        ({"kind": "phone", "match": {"state": "flying"}}, "one of"),
        ({"kind": "phone", "match": {"state": "unlock"}, "while": True}, "moment"),
        ({"kind": "phone", "match": {"state": "unlock"}, "edge": "end"}, "moment"),
        ({"kind": "phone", "match": {"wifi": "Casa"}, "edge": "arrive"}, "edge"),
        ({"kind": "place", "match": {}}, "names its place"),
        ({"kind": "place", "match": {"place": "Casa"}, "edge": "start"}, "edge"),
        ({"kind": "notification", "match": {"contains": "x"}}, "names its app"),
    ],
)
def test_a_phone_trigger_says_one_thing_it_watches(bad, says):
    with pytest.raises(ValueError, match=says):
        Trigger.model_validate(bad)


# One guard on every fact: a field it has, and the arguments it takes.
GUARDS: dict[str, dict] = {
    "day": {"fact": "day", "field": "kind", "op": "eq", "value": "workday"},
    "time": {"fact": "time", "field": "now", "op": "between", "value": ["22:00", "06:00"]},
    "weather": {"fact": "weather", "field": "rain_chance", "op": "gte", "value": 50, "args": {"day": "today"}},
    "calendar": {"fact": "calendar", "field": "has_event", "op": "eq", "value": True, "args": {"day": "tomorrow", "title": "examen"}},
    "ran": {"fact": "ran", "field": "today", "op": "eq", "value": False},
    "home": {"fact": "home", "field": "someone_home", "op": "eq", "value": False},
    "entity": {"fact": "entity", "field": "state", "op": "eq", "value": "on", "args": {"entity": "light.hall"}},
    "place": {"fact": "place", "field": "at", "op": "eq", "value": "Casa"},
    "phone": {"fact": "phone", "field": "charging", "op": "eq", "value": True},
    "app": {"fact": "app", "field": "entries_today", "op": "eq", "value": 0, "args": {"app": "perro"}},
    "sleep": {"fact": "sleep", "field": "last_night_hours", "op": "lte", "value": 6},
}


class G(R):
    def __init__(self, guard: dict | None = None, steps: list | None = None):
        super().__init__({"kind": "time", "schedule": {"kind": "day", "at": "07:00"}})
        from medra.wake.facts import OnlyIf

        self.only_if = OnlyIf.model_validate({"all": [guard]}) if guard else None
        self.steps = steps or []
        self.fallback = []


def test_the_guard_samples_cover_every_fact():
    from medra.wake.facts import FACTS

    assert set(GUARDS) == set(FACTS)
    for row in FACTS.values():
        assert row.where in ("server", "phone") and row.fields and all(n in NEEDS for n in row.needs)


@pytest.mark.parametrize("fact", sorted(GUARDS))
def test_every_fact_in_a_guard_and_in_a_read_step_with_and_without_what_it_needs(fact):
    from medra.steps import Step
    from medra.wake.facts import FACTS, Guard, guard_said

    row = FACTS[fact]
    guard = GUARDS[fact]
    read = Step(kind="read", fact=fact, args=guard.get("args", {}), keep="v")
    guarded_step = Step(kind="wait", seconds=1, only_if={"any": [guard]})
    for routine, part in ((G(guard), "only_if 1"), (G(steps=[read]), "steps 1"), (G(steps=[guarded_step]), "steps 1")):
        everything, nothing = admit(routine, lambda need: True), admit(routine, lambda need: False)
        if not row.built:
            assert [(p.code, p.part) for p in everything] == [(NOT_BUILT, part)] == [(p.code, p.part) for p in nothing], fact
            continue
        assert everything == []
        assert [p.need for p in nothing] == list(row.needs) and all(p.part == part for p in nothing)
    s = Settings()
    assert guard_said(Guard.model_validate(guard), s, "es") and "{" not in guard_said(Guard.model_validate(guard), s, "es")


def test_a_routine_with_problems_is_kept_as_a_draft_and_cannot_be_activated(tmp_path):
    s = Settings(agents_dir=tmp_path / "agents", wake_dir=tmp_path / "wakes")
    book = RoutineBook(s)
    book.access = access(s, lambda kind: False, lambda: False)
    shift = {"kind": "moment", "source": "calendar", "match": {"calendar": "Turnos"}, "offset_min": -90}
    with pytest.raises(RoutineError, match="cannot be activated yet: Medra needs to read your calendar") as refused:
        book.create("general", RoutineChange(name="Turno", prompt="Despiértame.", when=[shift]))
    assert refused.value.status == 409
    draft = book.create("general", RoutineChange(name="Turno", prompt="Despiértame.", when=[shift], paused=True))
    assert [p.need for p in book.problems(draft)] == ["calendar"]
    with pytest.raises(RoutineError):
        book.update("general", draft.id, RoutineChange(paused=False))
    book.access = access(s, lambda kind: kind == "calendar", lambda: False)
    active = book.update("general", draft.id, RoutineChange(paused=False))
    assert not active.paused and book.problems(active) == []


def test_a_guard_whose_field_the_fact_already_names_says_it_once():
    """"La hora: hora está entre…" reads as a stutter; the card says "La hora está entre 23:00 y 05:00"."""
    from medra.wake.facts import Guard, guard_said

    s = Settings()
    between = Guard.model_validate({"fact": "time", "field": "now", "op": "between", "value": ["23:00", "05:00"]})
    assert guard_said(between, s, "es") == "La hora está entre 23:00 y 05:00"
    assert guard_said(between, s, "en").startswith("The time ") and ": time" not in guard_said(between, s, "en")
