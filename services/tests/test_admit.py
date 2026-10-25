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
    "place": [{"kind": "place", "match": {"place": "Gimnasio"}, "edge": "arrive"}],
    "phone": [{"kind": "phone", "match": {"state": "charging"}}],
    "notification": [{"kind": "notification", "match": {"app": "Renfe", "contains": "retraso"}}],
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
    assert set(NEEDS) == {"calendar", "location", "notifications", "alarm_clock", "sun_place", "home_assistant"}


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
