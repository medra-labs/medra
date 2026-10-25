"""Steps on the phone (wake/phone_steps.py): the table of every action with what it takes, needs and reads back;
`restore_plan` walked over every setting the phone steps change, with one routine, two overlapping, and one that never
held it; admit and the card's notes over the phone's grants, battery and push; a step sent, fetched and answered (and one
that is not answered, or read back wrong); "Al terminar" end to end through a held trigger; and «Hecho» answering its run."""

import asyncio
from datetime import datetime, timedelta
from zoneinfo import ZoneInfo

import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient

from medra.steps import StepRunner, Step
from medra.wake.admit import ANDROID, NEEDS, NEEDS_ACCESS, NOTE, admit, notes
from medra.wake.phone_steps import (
    DND_FILTERS,
    PHONE_STEPS,
    RESTORE,
    STREAMS,
    Hold,
    PhoneSteps,
    Restore,
    add_phone_step_routes,
    as_asked,
    calendar_ongoing,
    hold,
    index_of,
    needs_of_step,
    phone_line,
    restore_plan,
    setting_of,
    touched,
)
from medra.wake.routines import RoutineBook, RoutineChange, RoutineError
from medra.wake.watch import PhoneTriggers

from tests.test_wake import server_settings

ZONE = ZoneInfo("Europe/Madrid")
T0 = datetime(2026, 10, 26, 9, 0, tzinfo=ZONE)

# One step of every action, with a reading that is what it asked and one that is not.
SAMPLES: dict[str, list[tuple[dict, dict, dict]]] = {
    "dnd": [({"on": True}, {"value": "priority", "before": "all"}, {"value": "all"}), ({"on": False}, {"value": "all", "before": "alarms"}, {"value": "none"})],
    "ringer": [({"mode": "silent"}, {"value": "silent", "before": "normal"}, {"value": "vibrate"}), ({"mode": "vibrate"}, {"value": "vibrate", "before": "normal"}, {"value": "normal"})],
    "volume": [({"stream": s, "level": 40}, {"value": index_of(40, 15), "max": 15, "before": 11}, {"value": 15, "max": 15}) for s in STREAMS],
    "notice": [
        ({"text": "En clase hasta las {{trigger.ends}}"}, {"posted": True}, {"posted": False}),
        ({"title": "Coche", "text": "¿Vamos?", "buttons": [{"label": "Abrir Maps", "does": "open", "app": "com.google.android.apps.maps"}, {"label": "Hecho", "does": "done"}]}, {"posted": True}, {}),
    ],
    "ring": [({}, {"ringing": True}, {"ringing": False}), ({"label": "La pastilla"}, {"ringing": True}, {})],
    "speak": [({"text": "Buenos días"}, {"spoken": True}, {"spoken": False}), ({"text": "Hola", "language": "es-ES"}, {"spoken": True}, {})],
}
# Every setting a phone step changes, with two values Medra may set and what it was before.
SETTINGS: dict[str, tuple] = {"dnd": ("all", "priority", "none"), "ringer": ("normal", "silent", "vibrate"), **{f"volume.{s}": (7, 3, 12) for s in STREAMS}}


def test_the_samples_cover_every_action_and_every_setting():
    assert set(SAMPLES) == set(PHONE_STEPS)
    assert {setting_of(a, args) for a, rows in SAMPLES.items() for args, _, _ in rows if PHONE_STEPS[a].setting} == set(SETTINGS)
    for row in PHONE_STEPS.values():
        assert all(n in NEEDS and n in ANDROID for n in row.needs)
        assert set(row.required) <= set(row.args) and set(row.texts) <= set(row.args)


@pytest.mark.parametrize("action", sorted(SAMPLES))
def test_every_action_validates_says_itself_and_is_read_back(action):
    s = server_settings_plain()
    for args, right, wrong in SAMPLES[action]:
        step = Step.model_validate({"kind": "phone", "action": action, "args": args})
        assert as_asked(action, args, right), (action, args, right)
        assert not as_asked(action, args, wrong), (action, args, wrong)
        for language in ("es", "en"):
            assert phone_line(action, args, s, language) and touched(action, s, language) != action
        assert all(n in NEEDS for n in needs_of_step(action, step.args))
    with pytest.raises(ValueError, match="does not take"):
        Step.model_validate({"kind": "phone", "action": action, "args": {**SAMPLES[action][0][0], "nope": 1}})
    with pytest.raises(ValueError, match="only action and args"):
        Step.model_validate({"kind": "phone", "action": action, "args": SAMPLES[action][0][0], "tool": "x"})


def server_settings_plain():
    from medra.settings import Settings

    return Settings()


@pytest.mark.parametrize(
    "action, args, said",
    [
        ("teleport", {}, "action is one of"),
        ("dnd", {"on": "yes"}, "true or false"),
        ("ringer", {"mode": "loud"}, "mode is one of"),
        ("volume", {"stream": "alarm", "level": 120}, "0 to 100"),
        ("volume", {"stream": "tv", "level": 10}, "stream is one of"),
        ("notice", {}, "needs text"),
        ("notice", {"text": "x", "buttons": [{"label": "Maps", "does": "open"}]}, "package"),
        ("notice", {"text": "x", "buttons": [{"label": "{{trigger.place}}", "does": "done"}]}, "written out"),
        ("notice", {"text": "x", "buttons": [{"label": "Hecho", "does": "done", "app": "com.a.b"}]}, "only a button that opens"),
        ("speak", {"text": "x", "language": "Spanish"}, "language tag"),
    ],
)
def test_what_a_phone_step_cannot_be(action, args, said):
    with pytest.raises(ValueError, match=said):
        Step.model_validate({"kind": "phone", "action": action, "args": args})


def test_silence_needs_do_not_disturb_access_and_the_rest_of_the_ringer_does_not():
    assert needs_of_step("ringer", {"mode": "silent"}) == ("dnd_access",)
    assert needs_of_step("ringer", {"mode": "vibrate"}) == ()
    assert needs_of_step("ring", {}) == ("exact_alarms", "full_screen")


def test_volume_steps_match_the_phone():
    assert [index_of(p, 15) for p in (0, 40, 50, 100, 140)] == [0, 6, 8, 15, 15] and index_of(10, 25) == 3
    assert {DND_FILTERS[0]} == {"all"}


# --- "Al terminar" -----------------------------------------------------------------------------------------------------


@pytest.mark.parametrize("setting", sorted(SETTINGS))
def test_restore_plan_over_every_setting(setting):
    before, a_sets, b_sets = SETTINGS[setting]
    # One routine: it goes back to what it was, unless the person changed it (the phone compares with `unless`).
    holds = hold({}, setting, "a", before, a_sets)
    left, back = restore_plan(holds, "a")
    assert left == {} and back == [Restore(setting, before, a_sets)]
    # Two routines hold it: the first to end leaves it, the last puts it back to the value before the first.
    holds = hold(hold({}, setting, "a", before, a_sets), setting, "b", a_sets, b_sets)
    assert holds[setting] == Hold(before, b_sets, ("a", "b"))
    left, back = restore_plan(holds, "a")
    assert back == [] and left[setting] == Hold(before, b_sets, ("b",))
    left, back = restore_plan(left, "b")
    assert left == {} and back == [Restore(setting, before, b_sets)]
    # The other order ends the same way.
    _, back = restore_plan(restore_plan(holds, "b")[0], "a")
    assert back == [Restore(setting, before, b_sets)]
    # A routine that never held it changes nothing; the same routine changing it twice is one holder.
    assert restore_plan(holds, "c") == (holds, [])
    assert hold(hold({}, setting, "a", before, a_sets), setting, "a", a_sets, b_sets)[setting] == Hold(before, b_sets, ("a",))


def test_one_routine_holding_several_settings_puts_back_each():
    holds = hold(hold(hold({}, "dnd", "a", "all", "priority"), "volume.ring", "a", 9, 0), "ringer", "b", "normal", "vibrate")
    left, back = restore_plan(holds, "a")
    assert sorted(r.setting for r in back) == ["dnd", "volume.ring"] and list(left) == ["ringer"]


# --- admit and the card's notes ----------------------------------------------------------------------------------------


class R:
    def __init__(self, steps, when=()):
        from medra.wake.triggers import Trigger

        self.steps = [Step.model_validate(s) for s in steps]
        self.fallback = []
        self.when = [Trigger.model_validate(w) for w in when]
        self.schedule = None
        self.events = []
        self.only_if = None


@pytest.mark.parametrize("action", sorted(SAMPLES))
def test_admit_asks_each_phone_step_what_android_must_allow(action):
    s = server_settings_plain()
    for args, _, _ in SAMPLES[action]:
        routine = R([{"kind": "phone", "action": action, "args": args}])
        needs = needs_of_step(action, args)
        assert admit(routine, lambda need: True) == []
        nothing = admit(routine, lambda need: False)
        assert [(p.code, p.need, p.part) for p in nothing] == [(NEEDS_ACCESS, n, "steps 1") for n in needs]
        for problem in nothing:
            shown = problem.shown(s, "es")
            assert shown["text"].startswith("Medra necesita") and shown["fix"].startswith(("Dale", "Actívalas"))


def test_notes_say_battery_and_push_without_keeping_the_routine_off():
    s = server_settings_plain()
    with_step = R([{"kind": "phone", "action": "dnd", "args": {"on": True}}])
    assert notes(with_step, lambda need: True) == []
    said = [p.shown(s, "es") for p in notes(with_step, lambda need: False)]
    assert [(p["code"], p["need"]) for p in said] == [(NOTE, "battery_exempt"), (NOTE, "push")]
    assert said[1]["text"] == "Sin push, este paso puede llegar al móvil hasta 15 min tarde" and said[0]["fix"].endswith("Sin restricciones")
    # A trigger the phone notices needs the phone too, but sends no step: battery only.
    charging = R([], when=[{"kind": "phone", "match": {"state": "charging"}}])
    assert [p.need for p in notes(charging, lambda need: False)] == ["battery_exempt"]
    assert notes(R([], when=[{"kind": "time", "schedule": {"kind": "day", "at": "07:00"}}]), lambda need: False) == []
    # A routine that runs on the phone alone (a phone trigger, phone steps) has nothing to fetch: battery only, never push.
    alone = R([{"kind": "phone", "action": "dnd", "args": {"on": True}}], when=[{"kind": "phone", "match": {"state": "charging"}, "while": True}])
    assert [p.need for p in notes(alone, lambda need: False)] == ["battery_exempt"]


def test_a_routine_with_a_missing_grant_stays_a_draft_and_restore_needs_a_trigger_that_lasts(tmp_path):
    s = server_settings(tmp_path)
    book = RoutineBook(s, now=lambda: T0)
    book.access = lambda need: need != "dnd_access"
    quiet = {"kind": "phone", "action": "dnd", "args": {"on": True}}
    lasting = [{"kind": "calendar", "match": {"calendar": "Clases"}, "while": True}]
    with pytest.raises(RoutineError, match="Do not disturb") as error:
        book.create("general", RoutineChange(name="Clase", when=lasting, steps=[quiet], restore=True))
    assert error.value.status == 409
    draft = book.create("general", RoutineChange(name="Clase", when=lasting, steps=[quiet], restore=True, paused=True))
    assert draft.restore and [p.need for p in book.problems(draft)] == ["dnd_access"]
    with pytest.raises(RoutineError, match="trigger that lasts"):
        book.create("general", RoutineChange(name="x", when=[{"kind": "calendar", "match": {"calendar": "Clases"}}], steps=[quiet], restore=True, paused=True))
    with pytest.raises(RoutineError, match="at most 2 buttons"):
        book.create("general", RoutineChange(name="x", when=lasting, steps=[{"kind": "phone", "action": "notice", "args": {"text": "x", "buttons": [{"label": "Hecho", "does": "done"}] * 3}}], paused=True))
    with pytest.raises(RoutineError, match="no read step|gives"):
        book.create("general", RoutineChange(name="x", when=lasting, steps=[{"kind": "phone", "action": "notice", "args": {"text": "{{trigger.place}}"}}], paused=True))


def test_a_template_stands_only_in_a_text():
    from medra.steps import validate

    s = server_settings_plain()

    class Routine:
        when = [__import__("medra.wake.triggers", fromlist=["Trigger"]).Trigger.model_validate({"kind": "calendar", "match": {"calendar": "Clases"}, "while": True})]
        schedule = None
        events = []
        prepare = None
        fallback = []

    Routine.steps = [Step.model_validate({"kind": "phone", "action": "notice", "args": {"text": "Hasta las {{trigger.ends}}"}})]
    validate(Routine, s)
    # Whatever is not a text is checked by its kind, so a value never stands there.
    with pytest.raises(ValueError, match="language tag"):
        Step.model_validate({"kind": "phone", "action": "speak", "args": {"text": "x", "language": "{{trigger.title}}"}})
    Routine.steps = [Step.model_construct(kind="phone", action="speak", args={"text": "x", "language": "{{trigger.title}}"}, only_if=None, default=None, timeout_s=None, retries=None, on_fail=None)]
    with pytest.raises(ValueError, match="only title, text|only text of a speak step"):
        validate(Routine, s)


# --- sent, fetched and answered ----------------------------------------------------------------------------------------


class Clock:
    def __init__(self):
        self.t = T0

    def now(self) -> datetime:
        return self.t


class Routine1:
    def __init__(self, id="r1", restore=True):
        self.id = id
        self.restore = restore


def book_of(tmp_path, **kw) -> tuple[PhoneSteps, list]:
    s = server_settings(tmp_path)
    pings: list = []
    return PhoneSteps(s, Clock().now, ping=lambda: pings.append(1), **kw), pings


@pytest.mark.anyio
async def test_a_step_waits_for_the_phone_and_is_done_only_when_read_back_as_asked(tmp_path):
    steps, pings = book_of(tmp_path, pushed=lambda: True, holding=lambda r: True)
    going = asyncio.create_task(steps.run(Routine1(), {"id": "s1"}, 0, "dnd", {"on": True}, None))
    await asyncio.sleep(0)
    [waiting] = steps.pending()
    assert pings == [1] and waiting["action"] == "dnd" and waiting["args"] == {"on": True} and waiting["run"] == "s1"
    assert steps.answer(waiting["id"], {"done": True, "read": {"value": "priority", "before": "all"}}) == {"taken": True, "done": True}
    assert await going == (True, None, {"value": "priority", "before": "all"})
    assert steps.pending() == [] and steps.holds() == {"dnd": Hold("all", "priority", ("r1",))}
    # Read back as something else: not done, whatever the phone said.
    going = asyncio.create_task(steps.run(Routine1(), {"id": "s1"}, 1, "volume", {"stream": "alarm", "level": 50}, None))
    await asyncio.sleep(0)
    [waiting] = steps.pending()
    steps.answer(waiting["id"], {"done": True, "read": {"value": 2, "max": 7, "before": 5}})
    assert await going == (False, "the phone read back something else", {"value": 2, "max": 7, "before": 5})
    # Not done, with why.
    going = asyncio.create_task(steps.run(Routine1(), {"id": "s1"}, 2, "notice", {"text": "x"}, None))
    await asyncio.sleep(0)
    steps.answer(steps.pending()[0]["id"], {"done": False, "why": "notifications are off"})
    assert (await going)[:2] == (False, "notifications are off")
    with pytest.raises(Exception, match="no step waits"):
        steps.answer("nope", {"done": True, "read": {}})


@pytest.mark.anyio
async def test_a_step_the_phone_does_not_answer_fails_and_without_push_it_waits_longer(tmp_path):
    steps, _ = book_of(tmp_path, pushed=lambda: True)
    assert await steps.run(Routine1(), {"id": "s1"}, 0, "speak", {"text": "hola"}, 0.01) == (False, "the phone did not answer in 0.01 s", None)
    assert steps.pending() == []
    assert steps.wait_seconds(None) == steps.settings.routines.phone.answer_seconds
    steps.pushed = lambda: False
    assert steps.wait_seconds(None) == steps.settings.routines.phone.no_push_minutes * 60


@pytest.mark.anyio
async def test_a_setting_is_held_only_while_the_trigger_lasts_and_for_a_routine_that_restores(tmp_path):
    steps, _ = book_of(tmp_path, holding=lambda r: False)
    for routine in (Routine1(), Routine1("r2", restore=False)):
        going = asyncio.create_task(steps.run(routine, {"id": "s1"}, 0, "dnd", {"on": True}, None))
        await asyncio.sleep(0)
        steps.answer(steps.pending()[0]["id"], {"done": True, "read": {"value": "priority", "before": "all"}})
        assert (await going)[0]
    assert steps.holds() == {}


@pytest.mark.anyio
async def test_al_terminar_end_to_end_through_a_held_trigger(tmp_path):
    """Charging held: Do not disturb on at the start, and back when it stops; two routines on the same setting."""
    s = server_settings(tmp_path)
    clock = Clock()
    book = RoutineBook(s, now=clock.now)
    steps_sent: list = []
    triggers: PhoneTriggers

    async def run_now(routine):
        await steps.run(routine, {"id": f"s-{routine.id}"}, 0, "dnd", {"on": True}, None)

    def fire(routine, detail, event):
        steps_sent.append(asyncio.create_task(run_now(routine)))
        return True

    triggers = PhoneTriggers(s, book.every, lambda: [], fire, clock.now)
    steps = PhoneSteps(s, clock.now, holding=triggers.holds)
    triggers.on_end = steps.ended
    quiet = [{"kind": "phone", "action": "dnd", "args": {"on": True}}]
    charging = book.create("general", RoutineChange(name="Cargando", when=[{"kind": "phone", "match": {"state": "charging"}, "while": True}], steps=quiet, restore=True))
    wifi = book.create("general", RoutineChange(name="Casa", when=[{"kind": "phone", "match": {"wifi": "Casa"}, "while": True}], steps=quiet, restore=True))

    async def phone_answers(value: str, before: str):
        await asyncio.sleep(0)
        for row in steps.pending():
            steps.answer(row["id"], {"done": True, "read": {"value": value, "before": before}})
        await asyncio.gather(*steps_sent)
        steps_sent.clear()

    triggers.take({"id": "1", "kind": "phone", "state": "charging", "edge": "start", "at": T0.isoformat()})
    await phone_answers("priority", "all")
    triggers.take({"id": "2", "kind": "phone", "wifi": "Casa", "edge": "start", "at": T0.isoformat()})
    await phone_answers("priority", "priority")
    assert steps.holds() == {"dnd": Hold("all", "priority", (charging.id, wifi.id))}
    assert triggers.take({"id": "3", "kind": "phone", "state": "charging", "edge": "end", "at": T0.isoformat()})["ended"] == [charging.id]
    assert steps.pending() == []
    triggers.take({"id": "4", "kind": "phone", "wifi": "Casa", "edge": "end", "at": T0.isoformat()})
    [back] = steps.pending()
    assert back["action"] == RESTORE and back["args"] == {"setting": "dnd", "to": "all", "unless": "priority"}
    # The person turned it off by hand meanwhile: the phone leaves it, and that is done.
    assert steps.answer(back["id"], {"done": True, "read": {"value": "none", "left": True}}) == {"taken": True, "done": True}
    assert steps.holds() == {}


def test_a_calendar_event_that_lasts_is_on_between_its_start_and_its_end():
    class Lasting:
        when = [__import__("medra.wake.triggers", fromlist=["Trigger"]).Trigger.model_validate({"kind": "calendar", "match": {"calendar": "Clases"}, "while": True})]
        schedule = None
        events = []

    events = [{"calendar": "Clases", "title": "Física", "start": "2026-10-26T08:30:00+01:00", "end": "2026-10-26T10:00:00+01:00"}]
    assert calendar_ongoing(Lasting, events, T0)
    assert not calendar_ongoing(Lasting, events, T0 + timedelta(hours=1, minutes=30))
    assert not calendar_ongoing(Lasting, [{**events[0], "calendar": "Trabajo"}], T0)


@pytest.mark.anyio
async def test_the_calendar_follower_puts_settings_back_when_the_event_ends(tmp_path):
    steps, pings = book_of(tmp_path)
    steps._keep_holds({"dnd": Hold("all", "priority", ("r1",))})
    on = {"now": True}
    rounds = {"n": 0}

    async def sleep(_):
        rounds["n"] += 1
        on["now"] = False
        if rounds["n"] > 2:
            raise asyncio.CancelledError

    with pytest.raises(asyncio.CancelledError):
        await steps.follow_calendar(lambda: [Routine1()], lambda r: on["now"], sleep)
    assert [r["args"] for r in steps.pending()] == [{"setting": "dnd", "to": "all", "unless": "priority"}] and pings == [1]


@pytest.mark.anyio
async def test_hecho_on_a_notice_answers_its_run(tmp_path):
    taps: list = []
    steps, _ = book_of(tmp_path, tapped=lambda run, index, at: taps.append((run, index)))
    going = asyncio.create_task(steps.run(Routine1(), {"id": "s9"}, 3, "notice", {"text": "¿Tomaste la pastilla?", "buttons": [{"label": "Hecho", "does": "done"}]}, None))
    await asyncio.sleep(0)
    step_id = steps.pending()[0]["id"]
    steps.answer(step_id, {"done": True, "read": {"posted": True}})
    assert (await going)[0]
    app = FastAPI()
    add_phone_step_routes(app, steps, lambda: None)
    client = TestClient(app)
    assert client.post(f"/routines/phone-steps/{step_id}/done").json()["run"] == "s9"
    assert taps == [("s9", 3)]
    assert client.post("/routines/phone-steps/nope/done").status_code == 404
    assert client.get("/routines/phone-steps").json() == {"steps": []}
    assert client.post("/routines/phone-steps/x", json={"done": "yes"}).status_code == 400


@pytest.mark.anyio
async def test_the_step_runner_sends_a_phone_step_with_its_text_filled(tmp_path):
    s = server_settings(tmp_path)
    clock = Clock()
    book = RoutineBook(s, now=clock.now)
    routine = book.create("general", RoutineChange(name="Clase", when=[{"kind": "calendar", "match": {"calendar": "Clases"}, "while": True}], steps=[{"kind": "phone", "action": "notice", "args": {"text": "En clase hasta las {{trigger.ends}}"}}], restore=True))
    sent: list = []

    async def phone(routine, run, index, action, args, timeout):
        sent.append((index, action, args))
        return True, None, {"posted": True}

    runner = StepRunner(s, lambda: {}, now=clock.now)
    runner.phone = phone
    run = runner.open(routine, "w1", T0, trigger={"ends": "10:00"})
    assert run["steps"][0]["line"] == "Aviso: «En clase hasta las {{trigger.ends}}»" or run["steps"][0]["line"].startswith("Notice")
    done = await runner.run(routine, run)
    assert done["state"] == "done" and sent == [(0, "notice", {"text": "En clase hasta las 10:00"})] and done["steps"][0]["read"] == {"posted": True}
