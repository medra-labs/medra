from datetime import date

import pytest
from fastapi.testclient import TestClient

from medra.harness.agents import AgentBook, AgentError, load_templates
from medra.server import create_app
from medra.settings import Settings
from tests.test_loop import Scripted


def book(tmp_path, today=date(2026, 10, 17)) -> AgentBook:
    return AgentBook(Settings(agents_dir=tmp_path / "agents"), today=today)


def test_the_shipped_agents_are_there():
    assert {"general", "planner", "study"} <= set(load_templates())


def test_only_the_core_agent_is_yours_until_you_hire_another(tmp_path):
    rows = {r["id"]: r for r in book(tmp_path).listing()}
    assert rows["general"]["hired"] and rows["general"]["core"]
    assert not rows["planner"]["hired"]
    assert book(tmp_path).get("planner") is None


def test_hiring_gives_a_term_and_a_copy_the_template_never_feels(tmp_path):
    b = book(tmp_path)
    hired = b.hire("planner", days=14)
    assert hired.ends == date(2026, 10, 31)
    assert b.get("planner").ends == date(2026, 10, 31)
    assert b.templates["planner"].ends is None
    with pytest.raises(AgentError):
        b.hire("planner")


def test_a_hire_without_a_term_never_ends(tmp_path):
    b = AgentBook(Settings(agents_dir=tmp_path / "a", default_hire_days=None), today=date(2026, 10, 17))
    assert b.hire("study").ends is None


def test_pausing_keeps_the_agent_and_letting_go_removes_it(tmp_path):
    b = book(tmp_path)
    b.hire("study")
    assert b.pause("study").state.value == "paused"
    assert {r["id"]: r for r in b.listing()}["study"]["state"] == "paused"
    assert b.resume("study").state.value == "active"
    b.release("study")
    assert b.get("study") is None
    assert not {r["id"]: r for r in b.listing()}["study"]["hired"]


def test_a_term_that_has_passed_ends_the_agent_on_its_own(tmp_path):
    b = book(tmp_path)
    b.hire("planner", days=3)
    later = AgentBook(Settings(agents_dir=tmp_path / "agents"), today=date(2026, 11, 1))
    assert later.get("planner") is None
    assert not {r["id"]: r for r in later.listing()}["planner"]["hired"]


def test_the_core_agent_cannot_be_paused_or_let_go(tmp_path):
    b = book(tmp_path)
    for action in (b.pause, b.release):
        with pytest.raises(AgentError):
            action("general")


def test_the_endpoints_hire_pause_and_talk_to_the_agent(tmp_path):
    app = create_app(Settings(agents_dir=tmp_path / "agents"), provider_of=lambda s, name: Scripted("Hola"))
    client = TestClient(app)
    assert client.post("/chat", json={"message": "hi", "agent": "planner"}).status_code == 404
    assert client.post("/agents/hire", json={"template": "planner"}).status_code == 200
    assert client.post("/agents/hire", json={"template": "planner"}).status_code == 409
    assert client.get("/agents/planner").json()["name"] == "Planner"
    assert client.post("/chat", json={"message": "hi", "agent": "planner"}).status_code == 200
    assert client.post("/agents/planner/pause").status_code == 200
    assert client.post("/chat", json={"message": "hi", "agent": "planner"}).status_code == 409
    assert client.post("/agents/planner/resume").status_code == 200
    assert client.post("/agents/planner/release").status_code == 200
    assert client.get("/agents/planner").status_code == 404
    assert client.post("/agents/general/release").status_code == 409
    assert client.post("/agents/planner/explode").status_code == 404
    ids = [a["id"] for a in client.get("/agents").json()]
    assert ids == ["adviser", "alarm-clock", "coach-career", "coach-sport", "diary", "general", "planner", "reflection", "study"]


def day_at(at):
    return {"kind": "day", "at": at, "every": None, "start": None, "end": None, "cron": None}


@pytest.mark.parametrize(
    ("template", "schedule"),
    [
        ("coach-sport", day_at("22:20")),
        ("coach-career", day_at("22:35")),
        # Phase 6 P7: after the coaches, so it can read their entries, and before the default quiet hours (23:00).
        ("diary", day_at("22:45")),
        ("reflection", {"kind": "cron", "at": None, "every": None, "start": None, "end": None, "cron": "0 21 * * 0"}),
    ],
)
def test_a_phase_6_agent_comes_with_its_routine_paused(tmp_path, template, schedule):
    """Phase 6 P4 and P7: the coaches, the diary and the reflection run beside the old ones only when the person turns
    their routine on."""
    from tests.test_wake import server_settings

    with TestClient(create_app(server_settings(tmp_path), provider_of=lambda s, name: Scripted("Hola"))) as client:
        assert client.post("/agents/hire", json={"template": template}).status_code == 200
        [routine] = client.get(f"/agents/{template}/routines").json()
    assert routine["paused"] is True and routine["schedule"] == schedule


@pytest.mark.parametrize("template", ["adviser", "alarm-clock", "coach-career", "coach-sport", "diary", "reflection"])
def test_a_phase_6_agent_names_tools_that_exist_and_grants_only_those(tmp_path, template):
    """A template that names a tool the server does not have, or grants one it does not list, fails here. The agents that
    edit their own instructions or skills take those tools from elsewhere and are not in this table."""
    from medra.tools.catalogue import build_tools

    agent = load_templates()[template]
    # learning_read, delegate and the alarms' tools are the server's own, added beside the catalogue (medra/server.py).
    known = set(build_tools(Settings(agents_dir=tmp_path / "a", notes_dir=tmp_path / "n", apps_dir=tmp_path / "p"))) | {"learning_read", "delegate", "alarms_read", "alarm_plan_set"}
    assert set(agent.tools) <= known, set(agent.tools) - known
    assert {g.tool for g in agent.grants} <= set(agent.tools)


def test_the_diary_writes_only_its_note_and_the_reflection_only_proposes():
    """The diary never notifies; the reflection cannot change an agent, only notes and one notification."""
    templates = load_templates()
    assert "notify" not in templates["diary"].tools
    assert set(templates["reflection"].tools) <= {"learning_read", "notes_list", "notes_read", "notes_search", "notes_add", "notify"}


def test_the_alarm_clock_agent_comes_with_its_plan_routine_and_no_write_to_hosts_granted():
    """It wakes only when the alarms with norms are due to be decided (medra/alarms.py); writing to a host asks first."""
    agent = load_templates()["alarm-clock"]
    assert [[e["kind"] for e in r["events"]] for r in agent.routines] == [["alarm_plan_due"]]
    assert not [g for g in agent.grants if g.tool in ("net_send", "net_fetch")]


def test_an_agents_role_is_said_in_the_persons_language_even_for_a_hire_made_before(tmp_path):
    """On Jose's phone in Spanish the cards read "Plans your days" and "General agent": the role was one English text."""
    import json

    b = book(tmp_path)
    b.hire("planner")
    # A hire made before roles had languages keeps an old copy of the manifest, with no `roles`.
    copy = tmp_path / "agents" / "planner.json"
    data = json.loads(copy.read_text())
    data.pop("roles", None)
    copy.write_text(json.dumps(data))
    spanish = {r["id"]: r["role"] for r in AgentBook(Settings(agents_dir=tmp_path / "agents"), today=date(2026, 10, 17)).listing("es-ES")}
    english = {r["id"]: r["role"] for r in book(tmp_path).listing()}
    assert spanish["general"] != english["general"] and spanish["planner"] != english["planner"] and spanish["study"] != english["study"]
    assert english["planner"] == "Plans your days"
    # A language with no words of its own falls back to English.
    assert {r["id"]: r["role"] for r in book(tmp_path).listing("fr")} == english
    # Every shipped agent has its role in Spanish.
    assert all(t.roles.get("es") for t in load_templates().values())


def test_the_agents_endpoints_take_the_language(tmp_path):
    client = TestClient(create_app(Settings(agents_dir=tmp_path / "agents", apps_dir=tmp_path / "apps", notes_dir=tmp_path / "notes"), provider_of=lambda s, n: Scripted()))
    general = load_templates()["general"]
    assert {r["id"]: r["role"] for r in client.get("/agents", params={"lang": "es"}).json()}["general"] == general.roles["es"]
    assert client.get("/agents/general", params={"lang": "es"}).json()["role"] == general.roles["es"]
    assert client.get("/agents/general").json()["role"] == general.role
