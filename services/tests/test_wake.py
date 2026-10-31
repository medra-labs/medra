"""Waking agents: schedules in every form, quiet hours, the daily cap, restarts and missed slots, event routing over every
kind, a routine's run that needs the person's permission, and the log of every wake."""

import json
import time as clock
from datetime import datetime
from zoneinfo import ZoneInfo

import pytest
from fastapi.testclient import TestClient

from medra.harness.runs import RunError
from medra.providers.arguments import tool_call
from medra.server import create_app
from medra.settings import Settings
from medra.wake.routines import Event, EventKind, EventRule, Routine, RoutineBook, RoutineChange, RoutineError, Schedule, cron_of, route
from medra.wake.waker import Waker, due_slot, quiet

ZONE = ZoneInfo("Europe/Madrid")


def at(day: int, hour: int, minute: int = 0, second: int = 0) -> datetime:
    """A moment in October 2026 (the 19th is a Monday)."""
    return datetime(2026, 10, day, hour, minute, second, tzinfo=ZONE)


# --- schedules ---------------------------------------------------------------------------------------------------

FORMS = [
    (Schedule(kind="day", at="08:00"), "0 8 * * *"),
    (Schedule(kind="day", at="23:45"), "45 23 * * *"),
    (Schedule(kind="weekdays", at="07:30"), "30 7 * * 1-5"),
    (Schedule(kind="hours", every=2, start="08:00", end="20:00"), "0 8-20/2 * * *"),
    (Schedule(kind="hours", every=3, start="09:15", end="18:00"), "15 9-18/3 * * *"),
    (Schedule(kind="cron", cron="*/15 9-17 * * 1-5"), "*/15 9-17 * * 1-5"),
    (Schedule(kind="cron", cron="  0 12 1 * *  "), "0 12 1 * *"),
]


@pytest.mark.parametrize(("schedule", "cron"), FORMS)
def test_every_form_of_a_schedule_is_one_cron_expression(schedule, cron):
    assert cron_of(schedule) == cron


@pytest.mark.parametrize(
    "given",
    [
        {"kind": "day"},
        {"kind": "day", "at": "8:00"},
        {"kind": "weekdays", "at": "25:00"},
        {"kind": "hours", "start": "08:00", "end": "20:00"},
        {"kind": "hours", "every": 2, "start": "20:00", "end": "08:00"},
        {"kind": "hours", "every": 0, "start": "08:00", "end": "20:00"},
        {"kind": "cron", "cron": "* * *"},
        {"kind": "cron", "cron": "61 * * * *"},
        {"kind": "cron"},
        {"kind": "monthly", "at": "08:00"},
    ],
)
def test_a_schedule_that_cannot_be_read_is_refused(given):
    with pytest.raises(ValueError):
        Schedule.model_validate(given)


SLOTS = [
    # cron, after, now -> the slot due and how many fell in between
    ("0 8 * * *", at(19, 7), at(19, 7, 59), None, 0),
    ("0 8 * * *", at(19, 7), at(19, 8, 0, 10), at(19, 8), 1),
    ("0 8 * * *", at(19, 8), at(19, 8, 0, 40), None, 0),
    ("0 8 * * *", at(19, 8), at(22, 9), at(22, 8), 3),
    ("30 7 * * 1-5", at(23, 8), at(26, 7, 31), at(26, 7, 30), 1),  # Friday, then Monday: the weekend has no slot
    ("0 8-20/2 * * *", at(19, 7), at(19, 13), at(19, 12), 3),
    ("0 8-20/2 * * *", at(19, 20), at(20, 7, 59), None, 0),
    ("*/15 * * * *", at(19, 10), at(19, 11), at(19, 11), 4),
]


@pytest.mark.parametrize(("cron", "after", "now", "slot", "count"), SLOTS)
def test_the_latest_due_slot_is_the_one_that_runs(cron, after, now, slot, count):
    assert due_slot(cron, after, now) == (slot, count)


QUIET = [
    ("23:00-07:00", at(19, 23, 30), True),
    ("23:00-07:00", at(19, 3), True),
    ("23:00-07:00", at(19, 7), False),
    ("23:00-07:00", at(19, 6, 59), True),
    ("23:00-07:00", at(19, 12), False),
    ("13:00-15:00", at(19, 14), True),
    ("13:00-15:00", at(19, 15), False),
    (None, at(19, 3), False),
    ("08:00-08:00", at(19, 8), False),
]


@pytest.mark.parametrize(("hours", "now", "expected"), QUIET)
def test_quiet_hours_may_cross_midnight(hours, now, expected):
    assert quiet(now, hours) is expected


# --- the scheduler -----------------------------------------------------------------------------------------------


class FakeRuns:
    """The runs as the waker sees them: which conversations are running, and their logs."""

    def __init__(self):
        self.busy: set[str] = set()

    def running(self, conversation):
        return object() if conversation in self.busy else None

    def _log(self, conversation):
        class Log:
            events: list = []

        return Log()


class World:
    def __init__(self, tmp_path, now: datetime, **kw):
        self.now = now
        self.settings = Settings(agents_dir=tmp_path / "agents", wake_dir=tmp_path / "wakes", wake_quiet_hours=kw.pop("quiet", None), **kw)
        self.book = RoutineBook(self.settings, now=lambda: self.now)
        self.runs = FakeRuns()
        self.began: list[tuple[str, str]] = []
        self.paused: set[str] = set()
        self.fail: RunError | None = None
        self.waker = self.make()

    def make(self) -> Waker:
        async def begin(routine, message, ended):
            if self.fail:
                raise self.fail
            self.began.append((routine.id, message))
            return f"r{len(self.began)}"

        return Waker(self.settings, self.book, self.runs, begin, lambda agent: agent not in self.paused, now=lambda: self.now)

    def routine(self, agent="general", **change) -> Routine:
        change.setdefault("name", "Morning")
        change.setdefault("prompt", "Look at my notes and tell me what is due.")
        return self.book.create(agent, RoutineChange(**change))

    async def tick(self, when: datetime) -> list[dict]:
        self.now = when
        return await self.waker.tick()


@pytest.mark.anyio
async def test_a_slot_runs_once_and_never_twice(tmp_path):
    w = World(tmp_path, at(19, 7))
    r = w.routine(schedule=Schedule(kind="day", at="08:00"))
    assert await w.tick(at(19, 7, 59)) == []
    [woke] = await w.tick(at(19, 8, 0, 20))
    assert woke["trigger"] == {"kind": "time", "slot": "2026-10-19T08:00+02:00", "missed": 0}
    assert woke["run"] == "r1" and woke["outcome"] == "running"
    assert await w.tick(at(19, 8, 0, 50)) == []
    # A restart reads the slot it ran for from disk: nothing runs again.
    w.waker = w.make()
    assert await w.tick(at(19, 8, 1, 20)) == []
    assert [b[0] for b in w.began] == [r.id]
    assert "woken on its schedule, for 08:00" in w.began[0][1] and "Look at my notes" in w.began[0][1]


@pytest.mark.anyio
async def test_slots_missed_while_the_server_was_down_run_once(tmp_path):
    w = World(tmp_path, at(19, 7))
    w.routine(schedule=Schedule(kind="day", at="08:00"))
    await w.tick(at(19, 8, 0, 10))
    # Down from Monday until Thursday at 09:00: three slots passed, one wake.
    w.waker = w.make()
    [woke] = await w.tick(at(22, 9))
    assert woke["trigger"]["slot"] == "2026-10-22T08:00+02:00" and woke["trigger"]["missed"] == 2
    assert await w.tick(at(22, 9, 1)) == []
    assert len(w.began) == 2


@pytest.mark.anyio
async def test_a_slot_too_old_to_catch_up_is_logged_as_missed_and_skipped(tmp_path):
    w = World(tmp_path, at(19, 7), wake_catch_up_hours=1)
    w.routine(schedule=Schedule(kind="day", at="08:00"))
    [skipped] = await w.tick(at(19, 11))
    assert skipped["outcome"] == "skipped" and skipped["reason"] == "missed"
    assert w.began == [] and await w.tick(at(19, 11, 1)) == []
    [woke] = await w.tick(at(20, 8, 0, 5))
    assert woke["outcome"] == "running"


@pytest.mark.anyio
async def test_a_slot_in_quiet_hours_runs_once_when_they_end(tmp_path):
    w = World(tmp_path, at(18, 20), quiet="23:00-07:00")
    w.routine(schedule=Schedule(kind="hours", every=1, start="05:00", end="06:00"))
    assert await w.tick(at(19, 5, 0, 10)) == []
    assert await w.tick(at(19, 6, 30)) == []
    [woke] = await w.tick(at(19, 7, 0, 10))
    assert woke["trigger"]["slot"] == "2026-10-19T06:00+02:00" and woke["trigger"]["missed"] == 1
    assert len(w.began) == 1


@pytest.mark.anyio
async def test_the_daily_cap_holds_an_agent_and_resets_the_next_day(tmp_path):
    w = World(tmp_path, at(19, 7), wake_max_per_day=2)
    w.routine(schedule=Schedule(kind="cron", cron="0 * * * *"))
    outcomes = [(await w.tick(at(19, h, 0, 5)))[0] for h in (8, 9, 10)]
    assert [o["outcome"] for o in outcomes] == ["running", "running", "skipped"]
    assert outcomes[2]["reason"] == "cap"
    # Waking by hand is the person asking: it is not held back and does not count.
    [routine] = w.book.of("general")
    assert (await w.waker.wake(routine, {"kind": "manual"}))["outcome"] == "running"
    [next_day] = await w.tick(at(20, 8, 0, 5))
    assert next_day["outcome"] == "running"


@pytest.mark.anyio
async def test_the_cap_is_per_agent_and_can_be_set_for_one(tmp_path):
    w = World(tmp_path, at(19, 7), wake_max_per_day=5, wake_max_per_day_by_agent={"study": 1})
    w.routine(agent="study", schedule=Schedule(kind="cron", cron="0 * * * *"))
    w.routine(agent="general", schedule=Schedule(kind="cron", cron="0 * * * *"))
    first = await w.tick(at(19, 8, 0, 5))
    second = await w.tick(at(19, 9, 0, 5))
    by_agent = {(r["agent"], r["trigger"]["slot"][11:13]): r["outcome"] for r in first + second}
    assert by_agent == {("study", "08"): "running", ("general", "08"): "running", ("study", "09"): "skipped", ("general", "09"): "running"}


@pytest.mark.anyio
async def test_nothing_wakes_a_paused_routine_and_a_paused_agent_is_logged(tmp_path):
    w = World(tmp_path, at(19, 7))
    w.routine(schedule=Schedule(kind="day", at="08:00"), paused=True)
    w.routine(agent="study", schedule=Schedule(kind="day", at="08:00"))
    w.paused.add("study")
    [skipped] = await w.tick(at(19, 8, 0, 10))
    assert skipped["agent"] == "study" and skipped["reason"] == "agent_paused"
    assert w.began == []


@pytest.mark.anyio
async def test_a_routine_still_running_is_not_woken_again(tmp_path):
    w = World(tmp_path, at(19, 7))
    r = w.routine(schedule=Schedule(kind="cron", cron="0 * * * *"))
    w.runs.busy.add(r.conversation)
    [skipped] = await w.tick(at(19, 8, 0, 10))
    assert skipped["reason"] == "still_running"
    w.runs.busy.clear()
    w.fail = RunError("too many", 429)
    [busy] = await w.tick(at(19, 9, 0, 10))
    assert busy["outcome"] == "skipped"
    assert [r["reason"] for r in w.waker.rows()][:2] == ["busy", "still_running"]


@pytest.mark.anyio
async def test_a_changed_schedule_starts_from_now(tmp_path):
    w = World(tmp_path, at(19, 7))
    r = w.routine(schedule=Schedule(kind="day", at="08:00"))
    w.now = at(19, 12)
    w.book.update("general", r.id, RoutineChange(schedule=Schedule(kind="day", at="09:00")))
    # 09:00 passed before the change: it is not made up for.
    assert await w.tick(at(19, 12, 0, 30)) == []
    [woke] = await w.tick(at(20, 9, 0, 30))
    assert woke["trigger"]["slot"].startswith("2026-10-20T09:00")


# --- events ------------------------------------------------------------------------------------------------------


def routine(rid: str, *rules: EventRule, paused: bool = False) -> Routine:
    now = at(19, 7)
    return Routine(id=rid, agent="general", name=rid, prompt="p", events=list(rules), paused=paused, conversation=f"w_{rid}", created=now, since=now)


LISTENERS = [
    routine("any_note", EventRule(kind=EventKind.NOTE_WRITTEN)),
    routine("shopping", EventRule(kind=EventKind.NOTE_WRITTEN, match={"note": "Compra"})),
    routine("any_entry", EventRule(kind=EventKind.APP_ENTRY)),
    routine("water", EventRule(kind=EventKind.APP_ENTRY, match={"app": "agua"})),
    routine("ended", EventRule(kind=EventKind.CONVERSATION_ENDED)),
    routine("study_ended", EventRule(kind=EventKind.CONVERSATION_ENDED, match={"agent": "study"})),
    routine("live", EventRule(kind=EventKind.LIVE_APP_REFRESHED)),
    routine("weather", EventRule(kind=EventKind.LIVE_APP_REFRESHED, match={"app": "tiempo"})),
    routine("two", EventRule(kind=EventKind.NOTE_WRITTEN, match={"note": "Diario"}), EventRule(kind=EventKind.APP_ENTRY, match={"app": "animo"})),
    routine("asleep", EventRule(kind=EventKind.NOTE_WRITTEN), EventRule(kind=EventKind.APP_ENTRY), paused=True),
    routine("time_only"),
    routine("bank", EventRule(kind=EventKind.NOTIFICATION, match={"app": "com.example.bank"})),
    routine("routed", EventRule(kind=EventKind.NOTIFICATION, routed=True)),
]

ROUTES = [
    (Event(kind=EventKind.NOTE_WRITTEN, detail={"note": "Compra"}), {"any_note", "shopping"}),
    (Event(kind=EventKind.NOTE_WRITTEN, detail={"note": "compra"}), {"any_note", "shopping"}),
    (Event(kind=EventKind.NOTE_WRITTEN, detail={"note": "Diario"}), {"any_note", "two"}),
    (Event(kind=EventKind.APP_ENTRY, detail={"app": "agua"}), {"any_entry", "water"}),
    (Event(kind=EventKind.APP_ENTRY, detail={"app": "animo"}), {"any_entry", "two"}),
    (Event(kind=EventKind.CONVERSATION_ENDED, detail={"agent": "general", "conversation": "c1"}), {"ended"}),
    (Event(kind=EventKind.CONVERSATION_ENDED, detail={"agent": "study", "conversation": "c2"}), {"ended", "study_ended"}),
    (Event(kind=EventKind.LIVE_APP_REFRESHED, detail={"app": "tiempo"}), {"live", "weather"}),
    (Event(kind=EventKind.LIVE_APP_REFRESHED, detail={"app": "precio"}), {"live"}),
    # A visit wakes only the routines set to listen to visits; with none, nothing (tests/test_segments.py has the gate's table).
    (Event(kind=EventKind.VISIT_ENDED, detail={"place": "p3", "name": "Gimnasio Inventado", "category": "gym"}), set()),
    # A notification wakes a plain rule by its app, and a routed rule only when the router sent it to the routine's agent.
    (Event(kind=EventKind.NOTIFICATION, detail={"app": "com.example.bank"}), {"bank"}),
    (Event(kind=EventKind.NOTIFICATION, detail={"app": "com.example.chat"}, routed=["study"]), set()),
    (Event(kind=EventKind.NOTIFICATION, detail={"app": "com.example.chat"}, routed=["general"]), {"routed"}),
    # The alarms being due to be decided wakes only the routine that listens to it (the Despertador agent's), none here.
    (Event(kind=EventKind.ALARM_PLAN_DUE, detail={"moment": "evening", "morning": "2026-10-31"}), set()),
    # What a routine's own run causes wakes nobody, so no routine can wake itself in a loop.
    (Event(kind=EventKind.NOTE_WRITTEN, detail={"note": "Compra"}, by="shopping"), set()),
    (Event(kind=EventKind.APP_ENTRY, detail={"app": "agua"}, by="any_note"), set()),
]


@pytest.mark.parametrize(("event", "woken"), ROUTES)
def test_every_event_reaches_the_routines_that_listen_to_it_and_no_others(event, woken):
    assert {r.id for r in route(event, LISTENERS)} == woken


def test_every_event_kind_is_in_the_routing_table():
    assert {e.kind for e, _ in ROUTES} == set(EventKind)


def test_a_rule_names_only_what_its_kind_has():
    with pytest.raises(ValueError):
        EventRule(kind=EventKind.APP_ENTRY, match={"note": "Compra"})


@pytest.mark.anyio
async def test_a_burst_of_events_wakes_a_routine_once(tmp_path):
    w = World(tmp_path, at(19, 12))
    w.routine(events=[EventRule(kind=EventKind.APP_ENTRY, match={"app": "agua"})])
    assert len(w.waker.emit("app_entry", app="agua")) == 1
    assert w.waker.emit("app_entry", app="agua") == []
    w.now = at(19, 12, 5)
    assert len(w.waker.emit("app_entry", app="agua")) == 1
    assert w.waker.emit("app_entry", app="té") == []


@pytest.mark.anyio
async def test_an_event_in_quiet_hours_is_logged_and_wakes_nobody(tmp_path):
    w = World(tmp_path, at(19, 23, 30), quiet="23:00-07:00")
    r = w.routine(events=[EventRule(kind=EventKind.NOTE_WRITTEN)])
    row = await w.waker.wake(r, {"kind": "event", "event": "note_written", "detail": {"note": "Compra"}})
    assert row["outcome"] == "skipped" and row["reason"] == "quiet" and w.began == []


def test_a_routine_needs_something_to_wake_it(tmp_path):
    w = World(tmp_path, at(19, 7))
    with pytest.raises(RoutineError):
        w.routine()
    with pytest.raises(RoutineError):
        w.routine(prompt="", schedule=Schedule(kind="day", at="08:00"))


# --- through the server ------------------------------------------------------------------------------------------


class Model:
    """Plays answers in order; a ToolCall is a call the model makes."""

    def __init__(self, *answers):
        self.answers = list(answers)
        self.seen: list[list[dict]] = []

    async def stream(self, messages, *, model, temperature=None, tools=None):
        self.seen.append(list(messages))
        answer = self.answers.pop(0) if self.answers else "Nada más."
        yield answer


def server_settings(tmp_path, **kw) -> Settings:
    return Settings(
        apps_dir=tmp_path / "apps",
        notes_dir=tmp_path / "notes",
        agents_dir=tmp_path / "agents",
        conversations_dir=tmp_path / "conversations",
        wake_dir=tmp_path / "wakes",
        check_enabled=False,
        run_ping_seconds=0.2,
        wake_quiet_hours=None,
        **kw,
    )


def wait_for(client, predicate, seconds: float = 5):
    end = clock.monotonic() + seconds
    while clock.monotonic() < end:
        rows = client.get("/wakes").json()
        if rows and predicate(rows):
            return rows
        clock.sleep(0.02)
    raise AssertionError(client.get("/wakes").json())


def test_a_routine_that_needs_permission_waits_for_the_person_and_its_log_says_so(tmp_path):
    # The call arrives with a trailing comma, as a provider would hand it over: repaired (providers/arguments.py).
    model = Model(tool_call("c1", "notes_add", '{"name": "Compra", "text": "pan",}'),"Apunté pan en la compra.\n\nNada más.")
    with TestClient(create_app(server_settings(tmp_path), provider_of=lambda s, name: model)) as client:
        made = client.post("/agents/general/routines", json={"name": "Compra", "prompt": "Apunta pan en la compra.", "schedule": {"kind": "weekdays", "at": "08:00"}})
        assert made.status_code == 200, made.text
        routine = made.json()
        assert routine["cron"] == "0 8 * * 1-5" and routine["next"].endswith("08:00+" + routine["next"][-5:]) and routine["last"] is None
        assert client.post(f"/agents/general/routines/{routine['id']}/wake").json()["outcome"] == "running"

        [row] = wait_for(client, lambda rows: rows[0]["outcome"] == "waiting")
        assert row["trigger"] == {"kind": "manual"} and row["question"] and row["conversation"] == routine["conversation"]
        away = client.get("/wakes/away").json()
        assert away[0]["outcome"] == "waiting" and away[0]["agent_name"] == "Medra"
        # The question is in the routine's conversation, as any run's is, and the person answers it the same way.
        events = [e for e in _events(client, routine["conversation"]) if e["type"] == "ask"]
        assert len(events) == 1
        asked = json.loads(events[0]["text"])
        assert client.post("/approve", json={"id": asked["id"], "allow": True}).json() == {"accepted": True}

        [row] = wait_for(client, lambda rows: rows[0]["outcome"] == "done")
        assert row["summary"] == "Apunté pan en la compra."
        assert row["did"] and "pan" in (tmp_path / "notes" / "Compra.md").read_text()
        assert client.get("/agents/general/routines").json()[0]["last"]["outcome"] == "done"
        # The message the model was given says what woke it.
        assert "woken by hand" in model.seen[0][-1]["content"]


def test_an_app_entry_wakes_the_routine_listening_to_it_and_the_log_says_which(tmp_path):
    model = Model("Llevas 1,5 litros: vas bien.")
    with TestClient(create_app(server_settings(tmp_path), provider_of=lambda s, name: model)) as client:
        client.post("/apps", json={"template": "tracker", "params": {"what": "Agua", "goal": 2}, "language": "es"})
        listening = client.post("/agents/general/routines", json={"name": "Agua", "prompt": "Mira cómo voy con el agua.", "events": [{"kind": "app_entry", "match": {"app": "agua"}}]}).json()
        client.post("/agents/general/routines", json={"name": "Notas", "prompt": "Mira mis notas.", "events": [{"kind": "note_written"}]})
        client.post("/apps/agua/entries", json={"values": {"value": "1,5"}})
        [row] = wait_for(client, lambda rows: rows[0]["outcome"] == "done")
        assert row["routine"] == listening["id"]
        assert row["trigger"] == {"kind": "event", "event": "app_entry", "detail": {"app": "agua"}}
        assert row["summary"] == "Llevas 1,5 litros: vas bien."
        assert "because an entry was added in the app agua" in model.seen[0][-1]["content"]


def test_routines_are_edited_paused_and_deleted_through_the_api(tmp_path):
    with TestClient(create_app(server_settings(tmp_path), provider_of=lambda s, name: Model())) as client:
        assert client.get("/agents/nobody/routines").status_code == 404
        bad = client.post("/agents/general/routines", json={"name": "X", "prompt": "p", "schedule": {"kind": "day", "at": "8"}})
        assert bad.status_code == 400 and "at" in bad.json()["detail"]
        assert client.post("/agents/general/routines", json={"name": "X", "prompt": "p"}).status_code == 400
        r = client.post("/agents/general/routines", json={"name": "X", "prompt": "p", "schedule": {"kind": "day", "at": "08:00"}}).json()
        changed = client.post(f"/agents/general/routines/{r['id']}", json={"name": "Mañana", "schedule": {"kind": "hours", "every": 2, "start": "08:00", "end": "20:00"}}).json()
        assert changed["name"] == "Mañana" and changed["prompt"] == "p" and changed["cron"] == "0 8-20/2 * * *"
        paused = client.post(f"/agents/general/routines/{r['id']}", json={"paused": True}).json()
        assert paused["paused"] is True and paused["next"] is None
        assert client.delete(f"/agents/general/routines/{r['id']}").json() == {"ok": True}
        assert client.get("/agents/general/routines").json() == []
        assert client.delete(f"/agents/general/routines/{r['id']}").status_code == 404


def test_letting_an_agent_go_takes_its_routines(tmp_path):
    with TestClient(create_app(server_settings(tmp_path), provider_of=lambda s, name: Model())) as client:
        client.post("/agents/hire", json={"template": "study"})
        client.post("/agents/study/routines", json={"name": "Repaso", "prompt": "p", "schedule": {"kind": "day", "at": "18:00"}})
        assert len(client.get("/agents/study/routines").json()) == 1
        client.post("/agents/study/release")
        client.post("/agents/hire", json={"template": "study"})
        assert client.get("/agents/study/routines").json() == []


def _events(client, conversation):
    with client.stream("GET", f"/conversations/{conversation}/events", params={"follow": "false"}) as response:
        return [json.loads(line[6:]) for line in response.iter_lines() if line.startswith("data: ")]


def test_next_wake_skips_quiet_hours(tmp_path):
    from medra.wake.api import next_slot

    now = at(19, 12)
    r = Routine(id="a", agent="general", name="n", prompt="p", schedule=Schedule(kind="day", at="06:00"), conversation="w_a", created=now, since=now)
    assert next_slot(r, now, None) == "2026-10-20T06:00+02:00"
    hourly = r.model_copy(update={"schedule": Schedule(kind="cron", cron="0 * * * *")})
    assert next_slot(hourly, at(19, 22, 30), "23:00-07:00") == "2026-10-20T07:00+02:00"
    assert next_slot(r.model_copy(update={"paused": True}), now, None) is None


def test_a_wake_log_line_survives_a_restart(tmp_path):
    w = World(tmp_path, at(19, 7))
    row = {"id": "k1", "agent": "general", "at": at(19, 8).isoformat(), "outcome": "running"}
    w.waker.log.write(row)
    w.waker.log.write({"id": "k1", "outcome": "done", "summary": "ok"})
    again = World(tmp_path, at(19, 9)).waker
    assert again.log.rows() == [{**row, "outcome": "done", "summary": "ok"}]


# --- which kinds of schedule are advanced ---------------------------------------------------------------------------

# Every kind of schedule, a schedule of it, and whether the phone shows it only under Avanzado by default.
KINDS_SHOWN = {
    "day": ({"kind": "day", "at": "08:00"}, False),
    "weekdays": ({"kind": "weekdays", "at": "07:30"}, False),
    "hours": ({"kind": "hours", "every": 2, "start": "08:00", "end": "20:00"}, False),
    # Hourly: a routine with a prompt starts at most once every routines.turn.min_interval_minutes.
    "cron": ({"kind": "cron", "cron": "0 9-17 * * 1-5"}, True),
}


def test_the_table_has_every_kind_of_schedule():
    from medra.wake.routines import SCHEDULE_KINDS

    assert set(KINDS_SHOWN) == set(SCHEDULE_KINDS)


@pytest.mark.parametrize("kind", list(KINDS_SHOWN))
def test_every_kind_of_schedule_says_whether_it_is_advanced_in_the_list_and_on_each_routine(tmp_path, kind):
    schedule, advanced = KINDS_SHOWN[kind]
    with TestClient(create_app(server_settings(tmp_path))) as client:
        listed = {s["kind"]: s for s in client.get("/routines/schedules").json()["schedules"]}
        assert list(listed) == list(KINDS_SHOWN) and listed[kind]["advanced"] is advanced
        assert listed[kind]["fields"] == [f for f in schedule if f != "kind"]
        made = client.post("/agents/general/routines", json={"name": "Una", "prompt": "Haz algo.", "schedule": schedule}).json()
        assert made["advanced"] is advanced
        assert client.get("/agents/general/routines").json()[0]["advanced"] is advanced
    # The setting says which: with none advanced, cron is offered like the rest.
    with TestClient(create_app(server_settings(tmp_path / "plain", wake_advanced_schedules=[]))) as client:
        assert not any(s["advanced"] for s in client.get("/routines/schedules").json()["schedules"])
