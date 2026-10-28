"""Apps that routines fill (apps/fills.py, apps/filling.py, wake/fill.py, wake/reads.py; docs/plans/agent-filled-apps.md):
what a fill may hold, its states, its period, the window a routine writes into at every hour, the notification modes,
the sources a routine reads, the link checked when a routine is saved, the app book keeping fills, opening and refreshing
by hand, and a whole run end to end through the server."""

import asyncio
import json
from datetime import datetime, timedelta
from types import SimpleNamespace

import pytest
from fastapi.testclient import TestClient

from medra.apps.book import AppBook
from medra.apps.filling import Filling, FillingError
from medra.apps.fills import FillError, changed, clean_fill, period_of, should_notify, shown, state_of
from medra.apps.reach import AppAction, app_permission
from medra.apps.template import AppError
from medra.harness.manifest import AppAccess, AppLevel, Permission
from medra.providers.arguments import tool_call
from medra.server import create_app
from medra.settings import Settings
from medra.tools.app_data import action_of, app_data_tools
from medra.wake.fill import window_for, window_of
from medra.wake.reads import READS, ReadWorld, read, read_all
from medra.wake.routines import APP_GONE, UNOPENED, FillOptions, RoutineChange, RoutineError, Schedule
from medra.wake.turn import TURN, TurnScope

from tests.test_wake import Model, World, at, server_settings, wait_for

S = Settings()
KINDS = {"figure": ["value", "unit", "note"], "line": ["text"], "list": ["items"], "picture": ["find", "caption"], "link": ["text", "opens"]}
GOOD = {"sections": [{"key": "weather", "title": "Tiempo", "kind": "figure", "value": "18", "unit": "°C", "note": "Lluvia a las 17:00"}], "line": "Día templado."}


# --- what a fill may hold ----------------------------------------------------------------------------------------------

def test_a_good_fill_is_kept_as_written():
    clean = clean_fill(GOOD, KINDS, S)
    assert clean["line"] == "Día templado." and clean["sections"][0] == {"key": "weather", "title": "Tiempo", "kind": "figure", "value": "18", "unit": "°C", "note": "Lluvia a las 17:00"}


def test_a_section_takes_only_its_kind_s_fields():
    clean = clean_fill({"sections": [{"key": "plan", "kind": "list", "items": ["Gimnasio", "Cena"], "value": "ignored"}]}, KINDS, S)
    assert clean["sections"][0] == {"key": "plan", "title": "", "kind": "list", "items": ["Gimnasio", "Cena"]}


@pytest.mark.parametrize(
    ("raw", "says"),
    [
        ("text", "is an object"),
        ({"sections": []}, "at least one section"),
        ({"sections": [{"key": "a", "kind": "chart", "value": "1"}]}, "kind is one of"),
        ({"sections": [{"kind": "line", "text": "x"}]}, "needs a key"),
        ({"sections": [{"key": "a", "kind": "line", "text": "x"}, {"key": "a", "kind": "line", "text": "y"}]}, "two sections"),
        ({"sections": [{"key": "a", "kind": "line", "text": ""}]}, "is empty"),
        ({"sections": [{"key": "a", "kind": "line", "text": "x" * (S.fill.text_chars + 1)}]}, "longer than"),
        ({"sections": [{"key": "a", "kind": "list", "items": ["x"] * (S.fill.list_items + 1)}]}, "at most"),
        ({"sections": [{"key": f"k{i}", "kind": "line", "text": "x"} for i in range(S.fill.max_sections + 1)]}, "at most"),
        ({"sections": [{"key": "a", "kind": "line", "text": "x"}], "line": "y" * (S.fill.line_chars + 1)}, "line is longer"),
    ],
)
def test_a_fill_that_cannot_be_kept_says_what_to_fix(raw, says):
    with pytest.raises(FillError, match=says):
        clean_fill(raw, KINDS, S)


# --- states and periods ------------------------------------------------------------------------------------------------

NOW = at(28, 20)
STATES = [
    (None, "waiting"),
    ({"made_at": None}, "waiting"),
    ({"made_at": at(28, 19).isoformat(), "valid_until": at(28, 21).isoformat()}, "current"),
    ({"made_at": at(28, 7, 30).isoformat(), "valid_until": at(28, 14).isoformat()}, "stale"),
    ({"made_at": (NOW - timedelta(hours=S.fill.stale_hide_hours, minutes=1)).isoformat(), "valid_until": at(27, 14).isoformat()}, "hidden"),
]


@pytest.mark.parametrize(("newest", "state"), STATES)
def test_every_state_of_a_filled_app_comes_from_one_rule(newest, state):
    assert state_of(newest, NOW, S) == state


@pytest.mark.parametrize("hour", range(24))
def test_every_hour_falls_in_one_part_of_the_day(hour):
    expected = "night" if hour < 5 else "morning" if hour < 12 else "afternoon" if hour < 20 else "evening"
    assert period_of(at(28, hour, 30), S) == expected


def test_the_newest_content_per_section_is_drawn_grouped_by_its_period():
    morning = {"for": "2026-10-28 morning", "made_at": at(28, 7, 30).isoformat(), "valid_until": at(28, 14).isoformat(), "sections": [{"key": "weather", "kind": "line", "text": "sol"}, {"key": "plan", "kind": "line", "text": "gym"}]}
    evening = {"for": "2026-10-28 evening", "made_at": at(28, 20).isoformat(), "valid_until": at(28, 23).isoformat(), "sections": [{"key": "weather", "kind": "line", "text": "lluvia"}]}
    groups = shown([morning, evening], at(28, 21), S)
    assert [g["for"] for g in groups] == ["2026-10-28 evening", "2026-10-28 morning"]
    assert groups[0]["sections"] == [{"key": "weather", "kind": "line", "text": "lluvia"}] and groups[0]["current"]
    assert groups[1]["sections"] == [{"key": "plan", "kind": "line", "text": "gym"}] and not groups[1]["current"]


# --- the window a routine writes into ----------------------------------------------------------------------------------

def morning_routine(world, **fill):
    return world.routine(name="Tu día", schedule=Schedule(kind="day", at="07:30"), fills="tu-dia", fill=FillOptions(**fill))


@pytest.mark.parametrize("hour", range(24))
def test_a_morning_routine_writes_only_inside_its_morning_at_every_hour(tmp_path, hour):
    world = World(tmp_path, at(28, 6))
    routine = morning_routine(world, until="14:00")
    now = at(28, hour, 45)
    found = window_of(routine, now, world.settings)
    inside = 7 <= hour < 14
    assert (found is not None) is inside
    if inside:
        assert found.start == at(28, 7, 30) and found.end == at(28, 14) and found.about == "2026-10-28 morning"
    # Opening the app follows the same window; by hand outside it, only when the person said to write about now.
    assert (window_for(routine, {"kind": "opened"}, now, world.settings) is not None) is inside
    assert (window_for(routine, {"kind": "manual"}, now, world.settings) is not None) is inside
    asked = window_for(routine, {"kind": "manual", "outside": "now"}, now, world.settings)
    assert asked is not None and (asked.start == now or inside)


def test_a_slot_caught_up_after_its_window_writes_nothing(tmp_path):
    world = World(tmp_path, at(28, 6))
    routine = morning_routine(world, until="14:00")
    slot = {"kind": "time", "slot": at(28, 7, 30).isoformat()}
    assert window_for(routine, slot, at(28, 8), world.settings) is not None
    assert window_for(routine, slot, at(28, 21), world.settings) is None


def test_without_until_a_fill_is_current_until_the_next_slot(tmp_path):
    world = World(tmp_path, at(28, 6))
    routine = morning_routine(world)
    found = window_of(routine, at(28, 23), world.settings)
    assert found.start == at(28, 7, 30) and found.end == at(29, 7, 30)


def test_an_event_writes_for_the_default_hours(tmp_path):
    world = World(tmp_path, at(28, 6))
    routine = world.routine(name="Gym", events=[{"kind": "app_entry"}], fills="gym")
    found = window_for(routine, {"kind": "event"}, at(28, 9), world.settings)
    assert found.start == at(28, 9) and found.end == at(28, 9) + timedelta(hours=S.fill.default_valid_hours)


# --- when a fill notifies ----------------------------------------------------------------------------------------------

A = {"for": "2026-10-28 morning", "sections": [{"key": "rain", "kind": "line", "text": "no"}, {"key": "x", "kind": "line", "text": "1"}]}
B_SAME = {"for": "2026-10-28 morning", "sections": [{"key": "rain", "kind": "line", "text": "no"}, {"key": "x", "kind": "line", "text": "2"}]}
B_RAIN = {"for": "2026-10-28 morning", "sections": [{"key": "rain", "kind": "line", "text": "sí"}]}
NEXT = {"for": "2026-10-29 morning", "sections": [{"key": "rain", "kind": "line", "text": "no"}]}


@pytest.mark.parametrize(
    ("mode", "previous", "fill", "important", "sends"),
    [
        ("always", A, B_SAME, [], True),
        ("never", None, A, [], False),
        ("changed", None, A, [], True),
        ("changed", A, B_SAME, [], False),
        ("changed", A, NEXT, [], True),
        ("changed", A, B_SAME, ["rain"], False),
        ("changed", A, B_RAIN, ["rain"], True),
    ],
)
def test_every_notify_mode_comes_from_one_rule(mode, previous, fill, important, sends):
    assert should_notify(mode, previous, fill, important) is sends
    assert changed(previous, fill, important) is (sends if mode == "changed" else changed(previous, fill, important))


def test_a_new_filled_routine_notifies_only_when_something_changed_by_default():
    assert S.fill.notify_default == "changed"


# --- what a routine reads ----------------------------------------------------------------------------------------------

@pytest.mark.parametrize("name", list(READS))
def test_every_source_in_the_table_is_read_through_one_function(name):
    async def lines():
        return [f"{name} line"]

    async def broken():
        raise RuntimeError("down")

    assert asyncio.run(read(name, ReadWorld({name: lines}))) == [f"{name} line"]
    assert asyncio.run(read(name, ReadWorld())) is None
    assert asyncio.run(read(name, ReadWorld({name: broken}))) is None


def test_what_cannot_be_read_is_named_unread():
    async def lines():
        return ["18 °C"]

    found = asyncio.run(read_all(["weather_here", "calendar_today"], ReadWorld({"weather_here": lines})))
    assert found == {"weather_here": ["18 °C"], "unread": ["calendar_today"]}


# --- the link, checked when a routine is saved -------------------------------------------------------------------------

class Linked:
    """A routine book, an app book with a filled app and a waker, joined as the server joins them."""

    def __init__(self, tmp_path, now: datetime):
        self.world = World(tmp_path, now)
        settings = self.world.settings.model_copy(update={"apps_dir": tmp_path / "apps"})
        self.world.settings = settings
        self.world.book.settings = settings
        self.world.waker.settings = settings
        self.apps = AppBook(settings, clock=lambda: self.world.now)
        self.app = self.apps.create("filled", {"what": "Tu día"}, widget=True, lang="es")["id"]
        self.filling = Filling(settings, self.apps, self.world.book, self.world.waker).attach()
        self.sent: list[tuple[str, str, str]] = []
        self.filling.notify = lambda routine, title, line, app_id: self.sent.append((routine.id, line, app_id))

    def routine(self, **change):
        change.setdefault("schedule", Schedule(kind="day", at="07:30"))
        change.setdefault("fills", self.app)
        return self.world.routine(name=change.pop("name", "Tu día"), **change)

    def fill(self, routine, raw=GOOD, about="2026-10-28 morning", until=None):
        return self.apps.add_fill(self.app, raw, routine.id, routine.agent, about, until or at(28, 14))


def test_a_routine_that_fills_an_app_needs_a_prompt_and_known_sources(tmp_path):
    linked = Linked(tmp_path, at(28, 6))
    with pytest.raises(RoutineError, match="needs a prompt"):
        linked.world.book.create("general", RoutineChange(name="x", schedule=Schedule(kind="day", at="07:30"), fills=linked.app))
    with pytest.raises(RoutineError, match="reads is any of"):
        linked.routine(reads=["horoscope"])
    with pytest.raises(RoutineError, match="for a routine that fills an app"):
        linked.world.routine(name="x", schedule=Schedule(kind="day", at="07:30"), fill=FillOptions(on_open=True))
    assert linked.routine(reads=["weather_here", "calendar_today"]).reads == ["weather_here", "calendar_today"]


def test_a_routine_fills_only_an_app_made_to_be_filled_and_only_so_many(tmp_path):
    linked = Linked(tmp_path, at(28, 6))
    water = linked.apps.create("hydration", {}, lang="es")["id"]
    with pytest.raises(RoutineError, match="not an app a routine fills"):
        linked.routine(fills=water)
    with pytest.raises(RoutineError, match="no app"):
        linked.routine(fills="nothing")
    few = linked.world.settings.model_copy(update={"fill": linked.world.settings.fill.model_copy(update={"max_apps": 1})})
    linked.filling.settings = few
    linked.routine()
    other = linked.apps.create("filled", {"what": "Tu semana"}, lang="es")["id"]
    with pytest.raises(RoutineError, match="already fill 1 apps"):
        linked.routine(name="Semana", fills=other)
    # Another routine into the same app is no new app.
    assert linked.routine(name="Noche", schedule=Schedule(kind="day", at="21:00")).fills == linked.app


def test_deleting_the_app_pauses_the_routines_that_filled_it(tmp_path):
    linked = Linked(tmp_path, at(28, 6))
    routine = linked.routine()
    linked.apps.delete(linked.app)
    now = linked.world.book.get("general", routine.id)
    assert now.paused and now.paused_for == [APP_GONE] and now.fills == linked.app


# --- fills kept by the app book ----------------------------------------------------------------------------------------

def test_a_fill_is_written_and_read_back_through_the_app_book(tmp_path):
    linked = Linked(tmp_path, at(28, 8))
    routine = linked.routine()
    app = linked.fill(routine)
    summary = app["data"]["summary"]
    assert summary["state"] == "current" and summary["line"] == "Día templado." and summary["status_text"] == "Actualizado a las 08:00"
    assert summary["sections"][0]["value"] == "18" and app["live"]["source"] == "routine" and app["widget_written"] is True
    assert "{widget_narrow}" not in app["widget_program"]
    assert linked.apps.fills_of(linked.app)[-1]["routine"] == routine.id
    # Past its time it is drawn dimmed, with when it is from in words.
    linked.world.now = at(28, 20)
    later = linked.apps.get(linked.app)["data"]["summary"]
    assert later["state"] == "stale" and later["status_text"] == "De esta mañana" and later["groups"][0]["current"] is False


def test_two_routines_each_own_the_sections_they_write(tmp_path):
    linked = Linked(tmp_path, at(28, 8))
    morning = linked.routine()
    evening = linked.routine(name="Noche", schedule=Schedule(kind="day", at="21:00"))
    linked.fill(morning, {"sections": [{"key": "weather", "kind": "line", "text": "sol"}, {"key": "plan", "kind": "line", "text": "gym"}]})
    linked.world.now = at(28, 21)
    linked.fill(evening, {"sections": [{"key": "weather", "kind": "line", "text": "lluvia"}]}, "2026-10-28 evening", at(28, 23, 59))
    groups = linked.apps.get(linked.app)["data"]["summary"]["groups"]
    assert [[s["text"] for s in g["sections"]] for g in groups] == [["lluvia"], ["gym"]]


def test_an_app_is_filled_at_most_so_many_times_a_day(tmp_path):
    linked = Linked(tmp_path, at(28, 8))
    routine = linked.routine()
    for _ in range(S.fill.max_per_app_per_day):
        linked.fill(routine)
    with pytest.raises(AppError, match="times today"):
        linked.fill(routine)


def test_only_a_filled_app_takes_a_fill(tmp_path):
    linked = Linked(tmp_path, at(28, 8))
    routine = linked.routine()
    water = linked.apps.create("hydration", {}, lang="es")["id"]
    with pytest.raises(AppError, match="not filled by a routine"):
        linked.apps.add_fill(water, GOOD, routine.id, "general", "x", at(28, 14))


def test_waiting_says_when_it_is_written_next_and_nothing_fills_it_without_a_routine(tmp_path):
    linked = Linked(tmp_path, at(28, 6))
    assert linked.apps.get(linked.app)["data"]["summary"]["status_text"] == "Ya no hay nada que escriba Tu día"
    linked.routine()
    assert linked.apps.get(linked.app)["data"]["summary"]["status_text"] == "Tu día se escribe a las 07:30"
    linked.world.now = at(28, 9)
    assert linked.apps.get(linked.app)["data"]["summary"]["status_text"] == "Tu día se escribe mañana a las 07:30"


# --- the tool --------------------------------------------------------------------------------------------------------

def test_fill_is_written_only_in_the_turn_of_a_routine_that_fills_that_app(tmp_path):
    linked = Linked(tmp_path, at(28, 8))
    routine = linked.routine()
    [tool] = app_data_tools(linked.apps)
    args = {"app": linked.app, "action": "fill", "fill": GOOD}
    assert "Nothing was kept" in asyncio.run(tool.run(args))
    token = TURN.set(TurnScope("general", routine.id, False, fill={"app": "otra", "about": "x", "valid_until": at(28, 14).isoformat()}))
    try:
        assert "Nothing was kept" in asyncio.run(tool.run(args))
    finally:
        TURN.reset(token)
    scope = TurnScope("general", routine.id, False, fill={"app": linked.app, "about": "2026-10-28 morning", "valid_until": at(28, 14).isoformat()})
    token = TURN.set(scope)
    try:
        said = asyncio.run(tool.run(args))
    finally:
        TURN.reset(token)
    assert json.loads(said)["summary"]["state"] == "current" and scope.fill["written"] is True


def test_a_fill_needs_the_agent_s_level_to_change_the_app():
    assert action_of({"action": "fill"}) is AppAction.CHANGE
    reader = SimpleNamespace(access=AppAccess(levels={"tu-dia": AppLevel.READ}, others=AppLevel.NONE))
    writer = SimpleNamespace(access=AppAccess(levels={"tu-dia": AppLevel.CHANGE}, others=AppLevel.NONE))
    assert app_permission(reader, "tu-dia", AppAction.CHANGE) is Permission.ASK
    assert app_permission(writer, "tu-dia", AppAction.CHANGE) is Permission.ALLOW


# --- a run of the waker ------------------------------------------------------------------------------------------------

def test_a_filling_turn_is_told_its_app_its_sources_and_its_window(tmp_path):
    linked = Linked(tmp_path, at(28, 7))

    async def weather():
        return ["18 °C"]

    linked.world.waker.reads = lambda: ReadWorld({"weather_here": weather})
    scopes = []

    async def begin(routine, message, ended):
        scopes.append(TURN.get())
        linked.world.began.append((routine.id, message))
        return "r1"

    linked.world.waker.begin = begin
    routine = linked.routine(reads=["weather_here"])
    linked.world.now = at(28, 7, 30)
    [woken] = asyncio.run(linked.world.waker.tick())
    [(_, message)] = linked.world.began
    assert woken["outcome"] == "running" and f'app "{linked.app}"' in message and "18 °C" in message and "14:00" not in message
    assert scopes[0].fill["app"] == linked.app and scopes[0].fill["about"] == "2026-10-28 morning"


def test_a_filling_routine_woken_by_hand_outside_its_window_writes_nothing(tmp_path):
    linked = Linked(tmp_path, at(28, 21))
    routine = linked.routine(fill=FillOptions(until="14:00"))
    row = asyncio.run(linked.world.waker.wake(routine, {"kind": "manual"}))
    assert row["outcome"] == "skipped" and row["reason"] == "outside_window" and not linked.world.began


def test_a_turn_that_wrote_nothing_marks_the_app_failed_and_keeps_its_last_fill(tmp_path):
    linked = Linked(tmp_path, at(28, 8))
    routine = linked.routine()
    linked.fill(routine)
    linked.world.now = at(28, 13)
    linked.filling.turn_ended(routine, {"at": at(28, 12).isoformat(), "outcome": "done"})
    app = linked.apps.get(linked.app)
    assert app["live"]["failed"] and app["data"]["summary"]["failed_text"] == "No se pudo actualizar a las 13:00"
    assert app["data"]["summary"]["sections"][0]["value"] == "18"
    # A run that wrote is not a failure, and the next fill clears it.
    linked.fill(routine, about="2026-10-28 morning", until=at(28, 14))
    linked.filling.turn_ended(routine, {"at": at(28, 12).isoformat(), "outcome": "done"})
    assert not linked.apps.get(linked.app)["live"]["failed"]


def test_a_fill_notifies_by_its_routine_s_mode(tmp_path):
    linked = Linked(tmp_path, at(28, 8))
    always = linked.routine(fill=FillOptions(notify="always"))
    linked.fill(always)
    linked.fill(always)
    assert len(linked.sent) == 2 and linked.sent[0] == (always.id, "Día templado.", linked.app)
    quiet = linked.routine(name="Callada", schedule=Schedule(kind="day", at="09:00"))
    linked.sent.clear()
    linked.fill(quiet, about="2026-10-28 morning")
    assert linked.sent == []  # the same period as the fill before it: nothing new


def test_opening_the_app_wakes_only_a_routine_set_to_and_only_when_its_fill_is_old(tmp_path):
    linked = Linked(tmp_path, at(28, 8))
    plain = linked.routine()
    on_open = linked.routine(name="Precio", schedule=Schedule(kind="hours", every=1, start="00:00", end="23:00"), fill=FillOptions(on_open=True))

    async def opened():
        woken = linked.filling.opened(linked.app)
        await asyncio.sleep(0)
        return woken

    assert asyncio.run(opened()) == [on_open.id]
    linked.apps.add_fill(linked.app, GOOD, on_open.id, "general", "x", at(28, 9))
    assert asyncio.run(opened()) == []
    assert plain.id not in [r for r, _ in linked.world.began]
    assert linked.apps.opened_at(linked.app) == at(28, 8)


def test_refreshing_by_hand_past_every_window_asks_first_and_waits_between_refreshes(tmp_path):
    linked = Linked(tmp_path, at(28, 21))
    linked.routine(fill=FillOptions(until="14:00"))
    with pytest.raises(FillingError) as asked:
        asyncio.run(linked.filling.by_hand(linked.app))
    assert asked.value.status == 409 and asked.value.facts["reason"] == "outside_window" and asked.value.facts["next"].startswith("2026-10-29T07:30")
    row = asyncio.run(linked.filling.by_hand(linked.app, outside=True))
    assert row["outcome"] == "running" and row["trigger"] == {"kind": "manual", "outside": "now"}
    with pytest.raises(FillingError) as soon:
        asyncio.run(linked.filling.by_hand(linked.app, outside=True))
    assert soon.value.status == 429


def test_an_app_nobody_opens_pauses_its_routines(tmp_path):
    linked = Linked(tmp_path, at(28, 8))
    routine = linked.routine()
    linked.apps.fill_opened(linked.app)
    linked.world.now = at(28, 8) + timedelta(days=S.fill.pause_unopened_days - 1)
    assert linked.filling.sweep() == []
    linked.world.now = at(28, 8) + timedelta(days=S.fill.pause_unopened_days)
    assert linked.filling.sweep() == [routine.id]
    now = linked.world.book.get("general", routine.id)
    assert now.paused and now.paused_for == [UNOPENED]
    assert linked.apps.get(linked.app)["data"]["summary"]["status_text"] == f"En pausa: nadie la abrió en {S.fill.pause_unopened_days} días"


# --- end to end through the server -------------------------------------------------------------------------------------

def test_a_routine_fills_its_app_through_the_server(tmp_path):
    fill = {"sections": [{"key": "plan", "title": "Hoy", "kind": "list", "items": ["Gimnasio"]}], "line": "Hoy toca gimnasio."}
    model = Model(tool_call("c1", "app_data", json.dumps({"app": "tu-dia", "action": "fill", "fill": fill})), "Hoy toca gimnasio.")
    with TestClient(create_app(server_settings(tmp_path), provider_of=lambda s, name: model)) as client:
        made = client.post("/apps", json={"template": "filled", "params": {"what": "Tu día"}, "widget": True, "lang": "es"})
        assert made.status_code == 200, made.text
        assert made.json()["id"] == "tu-dia" and made.json()["data"]["summary"]["state"] == "waiting"
        routine = client.post("/agents/general/routines", json={"name": "Tu día", "prompt": "Resume mi día.", "schedule": {"kind": "cron", "cron": "0 * * * *"}, "fills": "tu-dia"})
        assert routine.status_code == 200, routine.text
        woke = client.post("/apps/tu-dia/refresh")
        assert woke.status_code == 200, woke.text
        assert woke.json()["wake"]["outcome"] == "running"
        wait_for(client, lambda rows: rows[0]["outcome"] == "done")
        app = client.get("/apps/tu-dia").json()
        assert app["data"]["summary"]["state"] == "current" and app["data"]["summary"]["line"] == "Hoy toca gimnasio."
        assert app["live"]["routines"][0]["id"] == routine.json()["id"]
        # Too soon for another refresh by hand.
        assert client.post("/apps/tu-dia/refresh").status_code == 429


# --- the greeting at night: the morning summary kept until the phone stops asking for it -------------------------------

@pytest.mark.parametrize("hour", range(24))
def test_the_home_never_asks_for_a_morning_summary_after_its_morning(hour):
    from medra.morning import MorningSummary

    summary = SimpleNamespace(now=lambda: at(28, hour, 30), settings=S)
    assert MorningSummary.past_its_morning(summary) is (hour >= 14)
