"""Changing what an app a routine fills contains, by talking (docs/plans/agent-filled-apps.md, "Editing what it contains
by talking"): the general agent finds the routines that fill the app (`app_routines`) and changes the one that writes
that part (`routine_edit`), which goes through the one rule for changes (adapt/rule.decide_change), so it is applied or
proposed by the person's setting, shows as a change card with the lines out and in, and can be undone."""

import asyncio
import json

import pytest
from fastapi.testclient import TestClient

from medra.adapt.book import ChangeBook
from medra.adapt.rule import Who
from medra.adapt.tools import change_tools
from medra.apps.book import AppBook
from medra.harness.agents import AgentBook
from medra.harness.cards import card_of
from medra.harness.manifest import Grant, Permission
from medra.providers.arguments import tool_call
from medra.server import create_app
from medra.settings import Settings
from medra.tools.registry import CALLING, Calling
from medra.wake.propose import propose_tools
from medra.wake.routines import RoutineBook, RoutineChange, Schedule

from tests.test_wake import Model, server_settings


class Books:
    def __init__(self, tmp_path):
        self.settings = Settings(agents_dir=tmp_path / "agents", apps_dir=tmp_path / "apps", wake_dir=tmp_path / "wakes", check_enabled=False)
        self.agents = AgentBook(self.settings)
        self.agents.hire("planner")
        self.apps = AppBook(self.settings)
        self.routines = RoutineBook(self.settings)
        self.changes = ChangeBook(self.settings, self.agents)
        self.changes.routines = self.routines
        self.changes.apps = self.apps
        self.app = self.apps.create("filled", {"what": "Tu día"}, widget=True, lang="es")["id"]
        self.routine = self.routines.create(
            "general",
            RoutineChange(name="Tu día", prompt="Resume el tiempo de hoy.", schedule=Schedule(kind="day", at="07:30"), fills=self.app, reads=["weather_here"]),
        )

    def run(self, name: str, agent, args: dict):
        entry = next(e for e in [*change_tools(self.changes), *propose_tools(self.routines)] if e.tool.name == name)
        token = CALLING.set(Calling(agent))
        try:
            return asyncio.run(entry.run(args))
        finally:
            CALLING.reset(token)

    def now(self):
        return self.routines.get("general", self.routine.id)


def test_the_routines_that_fill_an_app_are_found_by_its_name(tmp_path):
    b = Books(tmp_path)
    found = json.loads(b.run("app_routines", b.agents.get("general"), {"app": "Tu día"}))
    assert found["app"] == b.app and found["filled"] and "figure" in found["kinds"] and "calendar_today" in found["sources"]
    [row] = found["routines"]
    assert row["routine"] == f"general/{b.routine.id}" and row["prompt"] == "Resume el tiempo de hoy." and row["reads"] == ["weather_here"]


@pytest.mark.parametrize("who", list(Who))
def test_put_the_calendar_in_tu_dia_follows_the_person_s_choice(tmp_path, who):
    b = Books(tmp_path)
    b.changes.choose("routine_edit", who.value)
    args = {"routine": f"general/{b.routine.id}", "prompt": "Resume el tiempo y el calendario de hoy.", "reads": ["weather_here", "calendar_today"], "why": "Lo pediste."}
    told = b.run("routine_edit", b.agents.get("general"), args)
    card = card_of("routine_edit", {}, told)
    if who is Who.FIXED:
        assert card is None and b.now().reads == ["weather_here"]
        return
    state = "applied" if who is Who.ADAPT else "proposed"
    assert card["kind"] == "change" and card["change_kind"] == "routine_edit" and card["state"] == state
    change = b.changes.every()[-1]
    assert "reads: weather_here, calendar_today" in change["diff"]["added"] and "reads: weather_here" in change["diff"]["removed"]
    if who is Who.PROPOSE:
        assert b.now().reads == ["weather_here"]
        b.changes.decide(change["id"], approve=True)
    assert b.now().reads == ["weather_here", "calendar_today"] and "calendario" in b.now().prompt
    # Undo puts it back as it was.
    b.changes.undo(change["id"])
    assert b.now().reads == ["weather_here"] and b.now().prompt == "Resume el tiempo de hoy."


def test_take_the_weather_out(tmp_path):
    b = Books(tmp_path)
    b.changes.choose("routine_edit", "adapt")
    told = b.run("routine_edit", b.agents.get("general"), {"routine": f"general/{b.routine.id}", "prompt": "Resume mi día.", "reads": [], "why": "No quiere el tiempo."})
    assert card_of("routine_edit", {}, told)["state"] == "applied"
    assert b.now().reads == [] and b.now().prompt == "Resume mi día."


def test_a_routine_edit_is_refused_without_the_grant_and_by_a_helper(tmp_path):
    b = Books(tmp_path)
    b.changes.choose("routine_edit", "adapt")
    general = b.agents.get("general")
    denied = general.model_copy(update={"grants": [*[g for g in general.grants if g.tool != "routine_edit"], Grant(tool="routine_edit", permission=Permission.DENY)]})
    told = b.run("routine_edit", denied, {"routine": f"general/{b.routine.id}", "prompt": "Otra cosa.", "why": "w"})
    assert card_of("routine_edit", {}, told) is None and b.now().prompt == "Resume el tiempo de hoy." and b.changes.every() == []


def test_a_hire_changes_its_own_routine_and_only_proposes_another_s(tmp_path):
    b = Books(tmp_path)
    b.changes.choose("routine_edit", "adapt")
    planner = b.agents.get("planner")
    planner = planner.model_copy(update={"tools": [*planner.tools, "routine_edit"], "grants": [*planner.grants, Grant(tool="routine_edit", permission=Permission.ALLOW)]})
    mine = b.routines.create("planner", RoutineChange(name="Semana", prompt="Resume la semana.", schedule=Schedule(kind="day", at="20:00"), fills=b.app))
    own = b.run("routine_edit", planner, {"routine": f"planner/{mine.id}", "prompt": "Resume la semana y el gimnasio.", "why": "w"})
    other = b.run("routine_edit", planner, {"routine": f"general/{b.routine.id}", "prompt": "Otra cosa.", "why": "w"})
    assert card_of("routine_edit", {}, own)["state"] == "applied" and b.routines.get("planner", mine.id).prompt == "Resume la semana y el gimnasio."
    assert card_of("routine_edit", {}, other)["state"] == "proposed" and b.now().prompt == "Resume el tiempo de hoy."


def test_a_change_the_routine_book_would_refuse_says_what_to_correct(tmp_path):
    b = Books(tmp_path)
    told = b.run("routine_edit", b.agents.get("general"), {"routine": f"general/{b.routine.id}", "reads": ["horoscope"], "why": "w"})
    assert "reads" in told and b.changes.every() == []
    same = b.run("routine_edit", b.agents.get("general"), {"routine": f"general/{b.routine.id}", "prompt": "Resume el tiempo de hoy.", "why": "w"})
    assert "already" in same


def test_one_for_the_evening_is_proposed_as_a_routine_that_fills_the_same_app(tmp_path):
    b = Books(tmp_path)
    told = json.loads(b.run("routine_propose", b.agents.get("general"), {"name": "Tu noche", "prompt": "Resume la tarde.", "schedule": {"kind": "day", "at": "21:00"}, "fills": b.app}))
    made = b.routines.get("general", told["proposed"])
    assert made.fills == b.app and made.proposed and made.paused


def test_the_general_agent_is_told_how_and_has_the_tools(tmp_path):
    general = Books(tmp_path).agents.get("general")
    assert {"app_routines", "routine_edit"} <= set(general.tools) and "app_routines" in general.instructions
