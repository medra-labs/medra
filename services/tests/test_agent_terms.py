from datetime import date

import pytest
from fastapi.testclient import TestClient

from medra.harness.agents import AgentBook, AgentError
from medra.server import create_app
from medra.settings import Settings
from medra.tools.catalogue import build_tools
from tests.test_loop import Scripted


def book(tmp_path, today=date(2026, 10, 17)) -> AgentBook:
    return AgentBook(Settings(agents_dir=tmp_path / "agents"), today=today)


def test_an_offer_says_what_it_reads_where_it_runs_and_what_it_keeps(tmp_path):
    settings = Settings(agents_dir=tmp_path / "agents")
    rows = {r["id"]: r for r in AgentBook(settings, tools=build_tools(settings)).listing()}
    assert rows["planner"]["offer"] == {"reads": ["notes", "weather"], "writes": ["notifications"], "runs": ["backend"], "keeps": "reaches_out"}
    assert rows["study"]["offer"]["writes"] == ["notes", "notifications"]
    assert "offer" not in rows["general"]


def test_a_hire_starts_asking_first_and_its_terms_change_in_place(tmp_path):
    b = book(tmp_path)
    b.hire("planner", days=14)
    row = {r["id"]: r for r in b.listing()}["planner"]
    assert row["autonomy"] == "ask" and row["ends"] == "2026-10-31"
    changed = b.terms("planner", days=None, autonomy="act")
    assert changed.ends is None and b.mode(changed) == "act"
    assert b.terms("planner", days=3).ends == date(2026, 10, 20)
    assert b.mode(b.get("planner")) == "act"
    assert b.terms("planner", autonomy="ask", change_term=False).ends == date(2026, 10, 20)
    with pytest.raises(AgentError):
        b.terms("planner", autonomy="reckless")
    with pytest.raises(AgentError):
        b.terms("general", days=3)


def test_the_last_thing_it_said_is_one_line_without_the_screen(tmp_path):
    b = book(tmp_path)
    b.hire("planner")
    b.remember("planner", "I laid out Monday.\nMore words.\n```openui-lang\nroot = Reply([])\n```")
    assert b.said("planner") == "I laid out Monday."
    b.remember("planner", "```openui-lang\nroot = Reply([])\n```")
    assert b.said("planner") == "I laid out Monday."
    b.release("planner")
    assert b.said("planner") is None


def test_the_endpoints_change_terms_and_report_what_an_agent_said(tmp_path):
    app = create_app(Settings(agents_dir=tmp_path / "agents"), provider_of=lambda s, name: Scripted("Done."))
    client = TestClient(app)
    client.post("/agents/hire", json={"template": "planner"})
    assert client.post("/agents/planner/terms", json={"days": None, "autonomy": "act"}).json() == {"id": "planner", "ends": None, "autonomy": "act"}
    assert client.post("/agents/planner/terms", json={"autonomy": "ask"}).json()["ends"] is None
    assert client.post("/agents/planner/terms", json={"days": 0}).status_code == 409
    assert client.post("/agents/general/terms", json={"days": 3}).status_code == 409
    client.post("/chat", json={"message": "hi", "agent": "planner"})
    row = {r["id"]: r for r in client.get("/agents").json()}["planner"]
    assert row["said"] == "Done." and row["working"] is False and row["autonomy"] == "ask"
