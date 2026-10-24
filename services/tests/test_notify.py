"""Notifications: the one rule that says whether one goes out, over every reason; the notify tool through a turn, with every
grant, mute, quiet hours and the cap; what each phone fetches once; the API; a routine that notifies; and the push."""

import json
import time as clock
from datetime import datetime, timedelta
from zoneinfo import ZoneInfo

import pytest
from fastapi.testclient import TestClient

from medra.harness.loop import run_turn
from medra.harness.manifest import AgentManifest, Grant, Permission
from medra.harness.runs import CURRENT, Runs, Scope
from medra.notify.book import SENT, Held, NoticeBook, clip, decide_notice
from medra.notify.push import CHECK, Pusher, accepted
from medra.providers.arguments import tool_call
from medra.providers.base import ToolCall
from medra.server import create_app
from medra.settings import Settings
from medra.tools.notify import notify_tools
from medra.wake.waker import current_routine

from tests.test_loop import Scripted
from tests.test_wake import Model, server_settings

ZONE = ZoneInfo("Europe/Madrid")
NOON = datetime(2026, 10, 19, 12, 0, tzinfo=ZONE)
NIGHT = datetime(2026, 10, 19, 23, 30, tzinfo=ZONE)


# --- the rule --------------------------------------------------------------------------------------------------------

BASE = dict(enabled=True, has_agent=True, permission=Permission.ALLOW, approved=False, muted=False, now=NOON, quiet_hours="23:00-07:00", sent_today=0, cap=10)

# Every way a notification can go, and what wins when several hold it: the order is the switch, an agent, the grant, the
# mute, the quiet hours, the cap, the learned form's interrupt.
RULES = [
    ({}, True, SENT),
    ({"permission": Permission.ASK, "approved": True}, True, SENT),
    ({"cap": 0, "sent_today": 99}, True, SENT),
    ({"quiet_hours": None, "now": NIGHT}, True, SENT),
    ({"sent_today": 9}, True, SENT),
    ({"enabled": False}, False, Held.OFF),
    ({"enabled": False, "has_agent": False, "muted": True}, False, Held.OFF),
    ({"has_agent": False}, False, Held.NO_AGENT),
    ({"permission": Permission.DENY}, False, Held.NOT_GRANTED),
    ({"permission": Permission.ASK, "approved": False}, False, Held.NOT_GRANTED),
    ({"permission": Permission.DENY, "muted": True, "now": NIGHT}, False, Held.NOT_GRANTED),
    ({"muted": True}, False, Held.MUTED),
    ({"muted": True, "now": NIGHT, "sent_today": 10}, False, Held.MUTED),
    ({"now": NIGHT}, False, Held.QUIET),
    ({"now": datetime(2026, 10, 20, 6, 59, tzinfo=ZONE)}, False, Held.QUIET),
    ({"now": NIGHT, "sent_today": 10}, False, Held.QUIET),
    ({"sent_today": 10}, False, Held.CAP),
    ({"sent_today": 3, "cap": 3}, False, Held.CAP),
    ({"interrupt": True}, False, Held.INTERRUPT),
    ({"interrupt": True, "sent_today": 10}, False, Held.CAP),
]


@pytest.mark.parametrize(("change", "send", "reason"), RULES)
def test_one_rule_decides_whether_a_notification_goes_out(change, send, reason):
    verdict = decide_notice(**{**BASE, **change})
    assert (verdict.send, verdict.reason) == (send, reason)


def test_every_reason_to_hold_is_in_the_table_and_has_words_for_the_model():
    assert {r for _, send, r in RULES if not send} == set(Held)
    assert set(Settings().prompts.notify_why) == {h.value for h in Held}


@pytest.mark.parametrize(("text", "limit", "out"), [("Pan", 10, "Pan"), ("  dos\n líneas ", 20, "dos líneas"), ("La compra de esta semana", 12, "La compra…"), ("Supercalifragilístico", 8, "Superca…")])
def test_a_title_or_a_line_is_one_line_cut_at_a_word(text, limit, out):
    assert clip(text, limit) == out


# --- the tool through a turn -------------------------------------------------------------------------------------------


def agent(tools=("notify",), grant: Permission | None = Permission.ALLOW, agent_id="general") -> AgentManifest:
    grants = [Grant(tool="notify", permission=grant)] if grant else []
    return AgentManifest(id=agent_id, name="Medra", icon="sparkles", description="t", tools=list(tools), grants=grants)


class World:
    def __init__(self, tmp_path, now=NOON, **kw):
        self.settings = Settings(notify_dir=tmp_path / "notifications", conversations_dir=tmp_path / "conversations", **kw)
        self.now = now
        self.book = NoticeBook(self.settings, now=lambda: self.now)
        self.runs = Runs(self.settings.conversations_dir)
        self.pushed: list[str] = []

        async def post(endpoint, body):
            self.pushed.append(endpoint)
            return True

        self.pusher = Pusher(self.settings, post=post)
        apps = {"agua"}
        self.tools = {e.tool.name: e for e in notify_tools(self.settings, self.book, self.pusher, lambda c: self.runs.exists(c), lambda a: a in apps)}

    async def turn(self, who: AgentManifest, args: dict, approvals=None, conversation="c1"):
        """One turn of [who] that calls notify with [args], inside a run of [conversation] as a turn on the server is."""
        await self.runs.append(conversation, "message", "hola", "r1")
        provider = Scripted(ToolCall("1", "notify", json.dumps(args)), "Hecho.")
        token = CURRENT.set(Scope(self.runs, conversation, "r1"))
        try:
            events = []
            async for e in run_turn(who, self.settings, provider, [], "hola", tools=self.tools, approvals=approvals):
                events.append(e)
            return events, provider
        finally:
            CURRENT.reset(token)


class Answering:
    """Approvals that answer each question at once."""

    def __init__(self, allow: bool):
        self.allow = allow

    def new_id(self):
        return "ask_1"

    async def wait_answer(self, question_id, seconds):
        return self.allow


def told(provider) -> str:
    return next(m["content"] for m in provider.calls[-1] if m["role"] == "tool")


@pytest.mark.anyio
async def test_a_granted_agent_sends_it_the_log_keeps_why_and_the_conversation_shows_a_card(tmp_path):
    w = World(tmp_path)
    events, provider = await w.turn(agent(), {"title": "Pan", "line": "Se acabó el pan", "importance": "quiet"})
    [row] = w.book.rows()
    assert row["outcome"] == "sent" and row["reason"] == "sent" and row["agent"] == "general"
    assert row["opens"] == {"kind": "conversation", "id": "c1"} and row["conversation"] == "c1" and row["run"] == "r1" and row["importance"] == "quiet"
    card = json.loads(next(e.text for e in events if e.type == "card"))
    assert card == {"type": "card", "kind": "notification", "title": "Pan", "line": "Se acabó el pan", "sent": True}
    assert told(provider).startswith('Sent to the person\'s phone: "Pan"')


@pytest.mark.anyio
@pytest.mark.parametrize(
    ("who", "approvals", "logged", "reason"),
    [
        (agent(grant=Permission.ALLOW), None, True, "sent"),
        (agent(grant=Permission.ASK), Answering(True), True, "sent"),
        # Refused or denied: the loop never runs the tool, so nothing goes out and the model is told.
        (agent(grant=Permission.ASK), Answering(False), False, None),
        (agent(grant=Permission.DENY), None, False, None),
        (agent(tools=(), grant=None), None, False, None),
        # Without a grant the agent's autonomy decides: a write asks by default.
        (agent(grant=None), Answering(True), True, "sent"),
    ],
)
async def test_the_agent_s_grant_decides_like_any_tool_s(tmp_path, who, approvals, logged, reason):
    w = World(tmp_path)
    await w.turn(who, {"title": "Pan"}, approvals=approvals)
    rows = w.book.rows()
    assert bool(rows) is logged
    if logged:
        assert rows[0]["reason"] == reason


@pytest.mark.anyio
async def test_a_muted_agent_s_notification_is_held_and_logged_with_the_reason(tmp_path):
    w = World(tmp_path)
    assert w.book.mute("general", True) is True
    events, provider = await w.turn(agent(), {"title": "Pan"})
    [row] = w.book.rows()
    assert (row["outcome"], row["reason"]) == ("held", "muted")
    assert "muted your notifications" in told(provider)
    assert json.loads(next(e.text for e in events if e.type == "card"))["reason"] == "muted"
    assert w.book.pending("phone") == []
    # Another agent is not muted.
    await w.turn(agent(agent_id="study"), {"title": "Repaso"}, conversation="c2")
    assert [r["reason"] for r in w.book.rows()] == ["sent", "muted"]
    assert w.book.mute("general", False) is False


@pytest.mark.anyio
async def test_quiet_hours_and_the_daily_cap_hold_it(tmp_path):
    w = World(tmp_path, now=NIGHT, notify_max_per_day_by_agent={"general": 2})
    await w.turn(agent(), {"title": "Uno"})
    assert w.book.rows()[0]["reason"] == "quiet"
    w.now = NOON
    for title in ("Dos", "Tres", "Cuatro"):
        await w.turn(agent(), {"title": title})
    assert [(r["title"], r["reason"]) for r in w.book.rows()] == [("Uno", "quiet"), ("Cuatro", "cap"), ("Tres", "sent"), ("Dos", "sent")]
    # The cap is per agent and per day.
    await w.turn(agent(agent_id="study"), {"title": "Otro"}, conversation="c2")
    w.now = NOON + timedelta(days=1)
    await w.turn(agent(), {"title": "Mañana"})
    assert {r["title"]: r["reason"] for r in w.book.rows()}["Otro"] == "sent" == w.book.rows()[0]["reason"]


@pytest.mark.anyio
@pytest.mark.parametrize(
    ("args", "opens", "refused"),
    [
        ({}, {"kind": "conversation", "id": "c1"}, None),
        ({"opens": "conversation", "target": "c1"}, {"kind": "conversation", "id": "c1"}, None),
        ({"opens": "conversation", "target": "nope"}, None, "There is no conversation nope"),
        ({"opens": "conversation", "target": "../x"}, None, "There is no conversation"),
        ({"opens": "app", "target": "agua"}, {"kind": "app", "id": "agua"}, None),
        ({"opens": "app", "target": "nada"}, None, "There is no app with the id nada"),
        ({"opens": "app"}, None, "There is no app"),
        ({"opens": "home", "target": "agua"}, {"kind": "home", "id": None}, None),
    ],
)
async def test_what_a_tap_opens_is_there_before_it_is_sent(tmp_path, args, opens, refused):
    w = World(tmp_path)
    _, provider = await w.turn(agent(), {"title": "Mira", **args})
    if refused:
        assert w.book.rows() == [] and told(provider).startswith(refused)
    else:
        assert w.book.rows()[0]["opens"] == opens


@pytest.mark.anyio
async def test_a_turn_with_no_conversation_on_the_server_opens_the_home(tmp_path):
    w = World(tmp_path)
    provider = Scripted(ToolCall("1", "notify", json.dumps({"title": "Pan"})), "Hecho.")
    [e async for e in run_turn(agent(), w.settings, provider, [], "hola", tools=w.tools)]
    assert w.book.rows()[0]["opens"] == {"kind": "home", "id": None}


@pytest.mark.anyio
async def test_a_routine_s_notification_says_which_routine(tmp_path):
    w = World(tmp_path)
    token = current_routine.set("r9")
    try:
        await w.turn(agent(), {"title": "Pan"})
    finally:
        current_routine.reset(token)
    assert w.book.rows()[0]["routine"] == "r9"


# --- each phone gets each once ---------------------------------------------------------------------------------------


@pytest.mark.anyio
async def test_each_phone_fetches_each_notification_once(tmp_path):
    w = World(tmp_path)
    await w.turn(agent(), {"title": "Uno"})
    w.now = NOON + timedelta(minutes=1)
    await w.turn(agent(), {"title": "Dos"})
    first, second = w.book.pending("a")
    assert (first["title"], second["title"]) == ("Uno", "Dos")
    assert w.book.delivered("a", [first["id"], "nothing"]) == [first["id"]]
    assert [r["title"] for r in w.book.pending("a")] == ["Dos"]
    # Another phone still gets both, and marking twice changes nothing.
    assert [r["title"] for r in w.book.pending("b")] == ["Uno", "Dos"]
    w.book.delivered("a", [first["id"], second["id"]])
    w.book.delivered("a", [second["id"]])
    assert w.book.pending("a") == []
    assert set(w.book.get(first["id"])["delivered"]) == {"a"}
    # A phone paired after them, or one that asks too late, gets nothing old.
    assert w.book.pending("c", paired=(NOON + timedelta(minutes=5)).timestamp()) == []
    w.now = NOON + timedelta(hours=w.settings.notify_deliver_hours, minutes=2)
    assert w.book.pending("b") == []


# --- the API and a routine --------------------------------------------------------------------------------------------


def wait_for_notice(client, predicate, seconds: float = 5):
    end = clock.monotonic() + seconds
    while clock.monotonic() < end:
        rows = client.get("/notifications").json()
        if rows and predicate(rows):
            return rows
        clock.sleep(0.02)
    raise AssertionError(client.get("/notifications").json())


def test_a_routine_notifies_and_the_phone_fetches_it_once_and_a_muted_agent_s_is_held(tmp_path):
    model = Model(
        tool_call("c1", "notify", '{"title": "Tu resumen", "line": "Hoy no tienes nada pendiente."}'),
        "Te he avisado.",
        tool_call("c2", "notify", '{"title": "Otra vez", "line": "Nada nuevo."}'),
        "Silenciado.",
    )
    settings = server_settings(tmp_path, notify_dir=tmp_path / "notifications")
    with TestClient(create_app(settings, provider_of=lambda s, name: model)) as client:
        routine = client.post("/agents/general/routines", json={"name": "Resumen", "prompt": "Avísame de lo pendiente.", "schedule": {"kind": "day", "at": "08:00"}}).json()
        client.post(f"/agents/general/routines/{routine['id']}/wake")
        [row] = wait_for_notice(client, lambda rows: len(rows) == 1)
        assert row["outcome"] == "sent" and row["routine"] == routine["id"] and row["routine_name"] == "Resumen"
        assert row["conversation"] == routine["conversation"] and row["opens"] == {"kind": "conversation", "id": routine["conversation"]}
        assert row["trigger"] == {"kind": "manual"} and row["agent_name"] == "Medra"

        [pending] = client.get("/notifications/pending").json()
        assert pending["title"] == "Tu resumen" and pending["agent_name"] == "Medra" and "delivered" not in pending
        assert client.post("/notifications/delivered", json={"ids": [pending["id"]]}).json() == {"delivered": [pending["id"]]}
        assert client.get("/notifications/pending").json() == []
        assert client.post("/notifications/delivered", json={"ids": "x"}).status_code == 400

        # Muted from the agent's card: the next one is held, logged with the reason, and never fetched.
        assert client.post("/agents/general/notifications", json={"muted": True}).json() == {"agent": "general", "muted": True}
        assert next(a for a in client.get("/agents").json() if a["id"] == "general")["muted"] is True
        client.post(f"/agents/general/routines/{routine['id']}/wake")
        rows = wait_for_notice(client, lambda rows: len(rows) == 2)
        assert (rows[0]["outcome"], rows[0]["reason"], rows[0]["routine_name"]) == ("held", "muted", "Resumen")
        assert client.get("/notifications/pending").json() == []
        assert client.get("/notifications", params={"agent": "study"}).json() == []
        assert client.post("/agents/general/notifications", json={"muted": "yes"}).status_code == 400
        assert client.post("/agents/nobody/notifications", json={"muted": True}).status_code == 404
        assert client.get("/agents/general/notifications").json()["muted"] is True


# --- the push ---------------------------------------------------------------------------------------------------------


@pytest.mark.parametrize(
    ("endpoint", "server", "ok"),
    [
        ("https://ntfy.example.org/upAbC?up=1", "https://ntfy.example.org", True),
        ("https://NTFY.example.org/upAbC", "https://ntfy.example.org", True),
        ("http://10.0.2.2:8155/upAbC?up=1", "http://10.0.2.2:8155", True),
        ("https://ntfy.example.org/", "https://ntfy.example.org", False),
        ("https://evil.example.org/upAbC", "https://ntfy.example.org", False),
        ("http://ntfy.example.org/upAbC", "https://ntfy.example.org", False),
        ("https://ntfy.example.org:8443/upAbC", "https://ntfy.example.org", False),
        ("https://ntfy.example.org/upAbC", None, False),
        ("file:///etc/passwd", "https://ntfy.example.org", False),
    ],
)
def test_only_an_address_on_the_person_s_push_server_is_taken(endpoint, server, ok):
    assert accepted(endpoint, server) is ok


@pytest.mark.anyio
async def test_a_notification_sent_pushes_check_now_to_each_phone_and_a_held_one_does_not(tmp_path):
    w = World(tmp_path, notify_push_server="https://ntfy.example.org")
    w.book.set_endpoint("a", "https://ntfy.example.org/upA")
    w.book.set_endpoint("b", "https://elsewhere.example.org/upB")
    await w.turn(agent(), {"title": "Pan"})
    await w.pusher.settle()
    assert w.pushed == ["https://ntfy.example.org/upA"]
    w.book.mute("general", True)
    await w.turn(agent(), {"title": "Otra"})
    await w.pusher.settle()
    assert w.pushed == ["https://ntfy.example.org/upA"]


def test_a_phone_registers_its_push_address_only_when_a_push_server_is_set(tmp_path):
    with TestClient(create_app(server_settings(tmp_path, notify_dir=tmp_path / "n1"), provider_of=lambda s, name: Model())) as client:
        assert client.get("/notifications/push").json() == {"enabled": False, "server": None, "registered": False}
        assert client.post("/notifications/push", json={"endpoint": "https://ntfy.example.org/upA"}).status_code == 404
    settings = server_settings(tmp_path, notify_dir=tmp_path / "n2", notify_push_server="https://ntfy.example.org")
    with TestClient(create_app(settings, provider_of=lambda s, name: Model())) as client:
        assert client.post("/notifications/push", json={"endpoint": "https://other.example.org/upA"}).status_code == 400
        assert client.post("/notifications/push", json={"endpoint": "https://ntfy.example.org/upA?up=1"}).json() == {"registered": True}
        assert client.get("/notifications/push").json()["registered"] is True
        assert client.delete("/notifications/push").json() == {"registered": False}
        assert client.get("/notifications/push").json()["registered"] is False


def test_the_push_carries_no_words_of_the_notification():
    assert json.loads(CHECK) == {"medra": "check"}
