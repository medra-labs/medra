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
    assert ids == ["general", "planner", "study"]
