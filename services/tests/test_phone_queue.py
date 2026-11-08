"""Phone actions as the person chooses them (docs/DECISIONS.md, "Answers to the open questions of 2026-10-23"): opening
an app finds Medra's own apps too, the first question keeps Siempre or Nunca for that agent, and an action the phone
cannot do at once waits in a queue until it can, never past its time."""

import asyncio
import json
import time
from datetime import datetime, timedelta
from zoneinfo import ZoneInfo

import pytest
from fastapi.testclient import TestClient

from medra.apps.access import AccessBook
from medra.apps.book import AppBook
from medra.harness.agents import AgentBook
from medra.harness.manifest import Permission
from medra.notify.book import NoticeBook
from medra.providers.base import ToolCall
from medra.server import create_app
from medra.settings import PhoneActions, Settings
from medra.tools import phone
from medra.tools.phone_queue import PhoneQueue, valid_until
from medra.tools.registry import CALLING, Calling, decide_entry
from tests.test_phone import TABLE
from tests.test_runs import Gated, read, until

ZONE = ZoneInfo("Europe/Madrid")


def settings(tmp_path, **phone_kw) -> Settings:
    return Settings(
        apps_dir=tmp_path / "apps",
        notes_dir=tmp_path / "notes",
        agents_dir=tmp_path / "agents",
        conversations_dir=tmp_path / "conversations",
        check_enabled=False,
        run_ping_seconds=0.2,
        phone_actions=PhoneActions(dir=tmp_path / "phone", **phone_kw),
    )


# --- 1. Medra's own apps ------------------------------------------------------------------------------------------


def test_opening_an_app_by_its_whole_name_finds_one_of_the_persons_apps_and_tells_the_phone_which_kind(tmp_path, monkeypatch):
    s = settings(tmp_path)
    book = AppBook(s)
    book.create("hydration", {"what": "Agua"}, lang="es")
    agua = book.named("agua")
    assert agua is not None and book.named("AGUA").id == agua.id
    # Only a whole name: nothing is guessed from what an app is about.
    assert book.named("Spotify") is None and book.named("beber") is None
    def own(name):
        found = book.named(name)
        return (found.id, found.name) if found else None

    tools = {e.tool.name: e for e in phone.phone_tools(s, own)}
    sent = []

    async def ask(kind, body, seconds, holding=None):
        sent.append(body)
        return {"done": True, "app": "Medra"}

    monkeypatch.setattr(phone, "ask", ask)
    told = asyncio.run(tools["phone_open_app"].run({"name": "Agua"}))
    assert sent[-1]["target"] == {"kind": "medra", "id": agua.id, "name": agua.name}
    assert "inside Medra" in told
    asyncio.run(tools["phone_open_app"].run({"name": "WhatsApp"}))
    assert sent[-1]["target"] == {"kind": "installed"}


def test_turned_off_opening_an_app_never_looks_at_medras_apps(tmp_path, monkeypatch):
    s = settings(tmp_path, own_apps=False)
    tools = {e.tool.name: e for e in phone.phone_tools(s, lambda n: ("agua", "Agua"))}
    sent = []

    async def ask(kind, body, seconds, holding=None):
        sent.append(body)
        return {"done": True, "app": "Agua"}

    monkeypatch.setattr(phone, "ask", ask)
    asyncio.run(tools["phone_open_app"].run({"name": "Agua"}))
    assert sent[-1]["target"] == {"kind": "installed"}


# --- 2. The first question keeps Siempre or Nunca ------------------------------------------------------------------


@pytest.mark.parametrize("kind", list(TABLE))
@pytest.mark.parametrize("choice", [Permission.ALLOW, Permission.DENY])
def test_every_action_offers_siempre_and_nunca_until_the_person_chose_and_keeps_the_choice_for_that_agent(tmp_path, kind, choice):
    s = settings(tmp_path)
    access = AccessBook(s)
    tools = {e.tool.name: e for e in phone.phone_tools(s, None, None, access)}
    name, args, _, before, _ = TABLE[kind]
    entry = tools[name]
    book = AgentBook(s, tools=tools)
    general = book.get("general")
    assert decide_entry(general, entry, args) is before  # nothing is made Siempre by a list: opening an app is a read, the rest ask
    assert entry.always.offer(general, args, "es") == "Siempre"
    assert entry.always.offer_never(general, args, "es") == "Nunca"
    assert entry.always.offer(general, args, "en") == "Always"
    kept = (entry.always.keep if choice is Permission.ALLOW else entry.always.keep_never)(general, args)
    assert decide_entry(kept, entry, args) is choice  # the rest of the turn knows it
    again = book.get("general")
    assert decide_entry(again, entry, args) is choice  # and so does every later call, read back from where it is kept
    assert access.tool_choices("general") == {name: choice}
    assert entry.always.offer(again, args, "es") is None and entry.always.offer_never(again, args, "es") is None
    # A sub-agent (no access set) keeps no choices.
    assert entry.always.offer(general.model_copy(update={"access": None}), args, "es") is None


def test_the_first_question_offers_both_and_nunca_is_kept_as_that_tools_permission(tmp_path):
    provider = Gated(ToolCall("1", "phone_alarm", json.dumps({"hour": 7, "minute": 0})), "Vale, no la pongo.")
    provider.gate.set()
    with TestClient(create_app(settings(tmp_path), provider_of=lambda s, name: provider)) as client:
        conversation = client.post("/runs", json={"message": "pon una alarma a las 7", "locale": "es-ES"}).json()["conversation"]
        ask = json.loads(until(client, conversation, "ask")[-1]["text"])
        assert ask["always"] == "Siempre" and ask["never"] == "Nunca" and ask["runs"] == "phone" and ask["tool"] == "phone_alarm"
        assert client.post("/approve", json={"id": ask["id"], "allow": False, "never": True}).json() == {"accepted": True}
        events = until(client, conversation, "done")
        answered = json.loads(next(e for e in events if e["type"] == "answered")["text"])
        assert answered == {"id": ask["id"], "allow": False, "never": True}
        rows = {r["tool"]: r for r in client.get("/agents/general/tools").json()["tools"]}
        assert rows["phone_alarm"]["permission"] == "deny" and rows["phone_alarm"]["chosen"]
        assert rows["phone_timer"]["permission"] == "ask" and not rows["phone_timer"]["chosen"]
        # The person changes it on the agent's page, and gives it back.
        changed = {r["tool"]: r for r in client.post("/agents/general/tools", json={"tool": "phone_alarm", "permission": "allow"}).json()["tools"]}
        assert changed["phone_alarm"]["permission"] == "allow"
        back = {r["tool"]: r for r in client.post("/agents/general/tools", json={"tool": "phone_alarm", "permission": None}).json()["tools"]}
        assert back["phone_alarm"]["permission"] == "ask" and not back["phone_alarm"]["chosen"]
        assert client.post("/agents/general/tools", json={"tool": "notes_add", "permission": "allow"}).json()["tools"]
        assert client.post("/agents/general/tools", json={"tool": "nope", "permission": "allow"}).status_code == 409


# --- 3. Away, the action waits in the queue ------------------------------------------------------------------------

NIGHT = datetime(2026, 10, 23, 22, 0, tzinfo=ZONE)
EARLY = datetime(2026, 10, 24, 6, 30, tzinfo=ZONE)
LATER = timedelta(minutes=120)

# kind: (params, asked at, until) under the default queue_minutes (120).
UNTIL = {
    "open_app": ({"name": "Spotify"}, NIGHT, NIGHT + LATER),
    "alarm": ({"hour": 7, "minute": 0}, EARLY, datetime(2026, 10, 24, 7, 0, tzinfo=ZONE)),  # never after it rings
    "timer": ({"seconds": 600}, NIGHT, NIGHT + LATER),
    "event": ({"title": "Dentista", "start": "2026-10-23T23:00"}, NIGHT, datetime(2026, 10, 23, 23, 0, tzinfo=ZONE)),
    "map": ({"place": "Vigo"}, NIGHT, NIGHT + LATER),
    "share": ({"text": "hola"}, NIGHT, NIGHT + LATER),
    "dial": ({"number": "600123456"}, NIGHT, NIGHT + LATER),
    "email": ({"to": ["a@b.es"]}, NIGHT, NIGHT + LATER),
    "sms": ({"to": "600123456", "body": "hola"}, NIGHT, NIGHT + LATER),
    "url": ({"url": "https://vigo.org"}, NIGHT, NIGHT + LATER),
    "home_add": ({"piece": "clock"}, NIGHT, NIGHT + LATER),
    "home_move": ({"name": "Agua", "page": 2}, NIGHT, NIGHT + LATER),
    "home_widgets": ({"app": "Spotify"}, NIGHT, NIGHT + LATER),
    "home_add_widget": ({"app": "Spotify"}, NIGHT, NIGHT + LATER),
    "home_add_image": ({"url": "https://example.org/a.jpg"}, NIGHT, NIGHT + LATER),
    "home_remove": ({"name": "Agua"}, NIGHT, NIGHT + LATER),
    "settings": ({"page": "wifi"}, NIGHT, NIGHT + LATER),
}


def test_the_until_table_holds_every_kind():
    assert set(UNTIL) == {a.kind for a in phone.actions(Settings())}


@pytest.mark.parametrize("kind", list(UNTIL))
def test_every_kind_waits_the_queues_minutes_and_never_past_its_own_time(kind):
    params, now, expected = UNTIL[kind]
    assert valid_until(Settings(), kind, params, now) == expected


def test_an_alarm_for_seven_asked_at_night_is_dropped_before_the_morning_after_and_a_repeating_one_waits_the_queues_time():
    s = Settings()
    assert valid_until(s, "alarm", {"hour": 7, "minute": 0}, NIGHT) == NIGHT + LATER
    assert valid_until(s, "alarm", {"hour": 7, "minute": 0, "days": [1, 2]}, EARLY) == EARLY + LATER
    assert valid_until(s, "event", {"title": "x", "start": "2026-10-23"}, NIGHT) == datetime(2026, 10, 24, 0, 0, tzinfo=ZONE)


def test_the_queue_gives_back_only_what_is_still_worth_doing(tmp_path):
    clock = [NIGHT]
    queue = PhoneQueue(settings(tmp_path), lambda: clock[0])
    queue.add({"id": "ask_1", "until": (NIGHT + LATER).isoformat(), "at": NIGHT.isoformat()})
    queue.add({"id": "ask_2", "until": (NIGHT + timedelta(minutes=5)).isoformat(), "at": NIGHT.isoformat()})
    assert [r["id"] for r in queue.pending()] == ["ask_1", "ask_2"]
    clock[0] = NIGHT + timedelta(minutes=10)
    assert queue.get("ask_2") is None and [r["id"] for r in queue.pending()] == ["ask_1"]
    assert [r["id"] for r in queue.sweep()] == ["ask_2"]
    assert queue.take("ask_1")["id"] == "ask_1" and queue.take("ask_1") is None
    queue.add({"id": "ask_3", "until": NIGHT.isoformat()})
    assert queue.take("ask_3")["expired"] is True


def test_siempre_away_queues_the_action_tells_the_agent_and_the_person_and_takes_the_phones_report_later(tmp_path):
    provider = Gated(ToolCall("1", "phone_timer", json.dumps({"seconds": 600})), "Te lo pongo en cuanto abras Medra.")
    provider.gate.set()
    s = settings(tmp_path, answer_seconds=0.3)
    with TestClient(create_app(s, provider_of=lambda s, name: provider)) as client:
        assert client.post("/agents/general/tools", json={"tool": "phone_timer", "permission": "allow"}).status_code == 200
        conversation = client.post("/runs", json={"message": "temporizador de 10 minutos", "locale": "es-ES"}).json()["conversation"]
        events = until(client, conversation, "done")
        ask = json.loads(next(e for e in events if e["type"] == "ask")["text"])
        assert ask["kind"] == "phone" and ask["action"] == "timer" and ask["until"]
        # Nothing closed the question: it waits in the queue, and the agent was told so.
        assert not any(e["type"] == "answered" for e in events)
        told = [m for m in provider.calls[-1] if m.get("role") == "tool"][-1]["content"]
        assert "waits" in told and "do not say it is done" in told
        assert client.get(f"/approve/{ask['id']}").json() == {"waiting": True}
        listed = client.get("/phone/actions").json()["actions"]
        assert [(a["id"], a["action"], a["conversation"]) for a in listed] == [(ask["id"], "timer", conversation)]
        # The person is told, with a notification that opens the conversation.
        notice = next(r for r in NoticeBook(s).rows() if r.get("from") == "phone_queued")
        assert notice["opens"] == {"kind": "conversation", "id": conversation} and "Medra" in notice["title"]
        # The phone does it later and reports as for any action: the log keeps it, and it is done once.
        assert client.post("/approve", json={"id": ask["id"], "answer": {"done": True, "app": "Reloj"}}).json() == {"accepted": True}
        late = json.loads([e for e in read(client, conversation) if e["type"] == "answered"][-1]["text"])
        assert late["id"] == ask["id"] and late["late"] and late["answer"] == {"done": True, "app": "Reloj"}
        assert client.get(f"/approve/{ask['id']}").json() == {"waiting": False}
        assert client.get("/phone/actions").json()["actions"] == []
        assert client.post("/approve", json={"id": ask["id"], "answer": {"done": True}}).json() == {"accepted": False}


def test_an_action_past_its_time_is_closed_in_its_log_as_expired_and_never_done(tmp_path):
    provider = Gated(ToolCall("1", "phone_timer", json.dumps({"seconds": 60})), "Vale.")
    provider.gate.set()
    s = settings(tmp_path, answer_seconds=0.2)
    with TestClient(create_app(s, provider_of=lambda s, name: provider)) as client:
        client.post("/agents/general/tools", json={"tool": "phone_timer", "permission": "allow"})
        conversation = client.post("/runs", json={"message": "temporizador"}).json()["conversation"]
        events = until(client, conversation, "done")
        ask = json.loads(next(e for e in events if e["type"] == "ask")["text"])
        queue = PhoneQueue(s)
        row = queue.take(ask["id"])
        queue.add({**row, "until": (datetime.now(ZONE) - timedelta(minutes=1)).isoformat()})
        assert client.get(f"/approve/{ask['id']}").json() == {"waiting": False}
        assert client.get("/phone/actions").json()["actions"] == []
        closed = json.loads([e for e in read(client, conversation) if e["type"] == "answered"][-1]["text"])
        assert closed["id"] == ask["id"] and closed["expired"] == "expired" and closed["allow"] is False


def test_preguntar_away_sends_a_notification_that_asks_once_the_question_waits(tmp_path):
    provider = Gated(ToolCall("1", "phone_timer", json.dumps({"seconds": 60})), "Vale.")
    provider.gate.set()
    s = settings(tmp_path, answer_seconds=0.2)
    with TestClient(create_app(s, provider_of=lambda s, name: provider)) as client:
        conversation = client.post("/runs", json={"message": "temporizador"}).json()["conversation"]
        ask = json.loads(until(client, conversation, "ask")[-1]["text"])
        deadline = time.monotonic() + 5
        while time.monotonic() < deadline and not any(r.get("from") == "phone_ask" for r in NoticeBook(s).rows()):
            time.sleep(0.05)
        notice = next(r for r in NoticeBook(s).rows() if r.get("from") == "phone_ask")
        assert notice["opens"] == {"kind": "conversation", "id": conversation} and notice["line"] == ask["title"]
        client.post("/approve", json={"id": ask["id"], "allow": False})
        until(client, conversation, "done")


def test_a_call_with_no_run_to_queue_in_says_no_phone_follows(tmp_path):
    s = settings(tmp_path)
    tools = {e.tool.name: e for e in phone.phone_tools(s, None, PhoneQueue(s), AccessBook(s))}
    token = CALLING.set(Calling(None, True, "es"))
    try:
        assert "No phone" in asyncio.run(tools["phone_timer"].run({"seconds": 60}))
    finally:
        CALLING.reset(token)
    assert PhoneQueue(s).pending() == []
