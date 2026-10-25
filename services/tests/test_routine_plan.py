"""The plan card of a routine with steps (wake/plan.py), "Probar ahora", the proposal an agent makes and only the person
turns on (wake/propose.py), and a run of steps in "Mientras no estabas" (wake/away.py). No network, no model."""

import json

import pytest
from fastapi.testclient import TestClient

from medra.harness.manifest import AgentManifest
from medra.server import create_app
from medra.steps import Step
from medra.tools.registry import CALLING, Calling
from medra.wake.away import World as AwayWorld
from medra.wake.away import routine_entries, words_in
from medra.wake.plan import MODEL, FIXED, last_run_of, plan_of, row_of, touch_of, worded
from medra.wake.propose import propose_tools
from medra.wake.routines import RoutineChange, RoutineError, Schedule

from tests.test_routine_steps import FALLBACK, LIGHT_ON, SUNRISE, TV_PAGE, World
from tests.test_wake import FakeRuns, Model, server_settings

WAIT = {"kind": "wait", "seconds": 600}


def line(entry, args):
    return f"{entry.tool.name} {args.get('url', '')}"


def connection_of(url: str) -> str | None:
    return "home" if "ha.example" in url else "tv" if "tv.example" in url else None


# Every kind of row the card can have, through the one function: what it says, who does it, what can be changed in place.
ROWS = [
    ("call", SUNRISE, FIXED, [["args", "body", "entity_id"]]),
    ("check", LIGHT_ON, FIXED, []),
    ("wait", WAIT, FIXED, [["seconds"]]),
    ("model", None, MODEL, [["prepare", "at_offset_min"]]),
]


@pytest.mark.parametrize("kind, step, by, paths", ROWS)
def test_one_function_makes_every_kind_of_row(tmp_path, kind, step, by, paths):
    w = World(tmp_path)
    routine = w.routine([SUNRISE, WAIT], prompt="Escribe unas palabras.", prepare={"key": "speech"})
    parsed = Step(**step) if step else None
    entry = w.tools.get(parsed.tool) if parsed and parsed.tool else None
    row = row_of("steps", 0, parsed, entry, "dice", routine, ["entity_id"])
    assert row["kind"] == kind and row["by"] == by and row["describe"] == "dice"
    assert [v["path"] for v in row["values"]] == paths
    assert (row["expect"] is not None) == (kind == "check")


def test_the_plan_says_each_step_in_its_tools_words_and_what_it_changes_and_reads(tmp_path):
    w = World(tmp_path)
    routine = w.routine([SUNRISE, LIGHT_ON, WAIT, TV_PAGE], prompt="Escribe unas palabras para el día.\nCon el sueño.", prepare={"key": "speech"}, fallback=[Step(**s) for s in FALLBACK])
    plan = plan_of(routine, w.tools, line, connection_of, ["entity_id"], 80)
    kinds = [(r["phase"], r["kind"], r["by"]) for r in plan["rows"]]
    assert kinds == [("model", "model", "model"), ("steps", "call", "fixed"), ("steps", "check", "fixed"), ("steps", "wait", "fixed"), ("steps", "call", "fixed"), ("fallback", "call", "fixed")]
    assert plan["rows"][0]["describe"] == "Escribe unas palabras para el día."
    assert plan["rows"][1]["describe"].startswith("net_send http://ha.example")
    # The light is changed and read: it is said once, under what changes.
    assert plan["changes"] == ["home", "tv"] and plan["reads"] == []
    reading = w.routine([LIGHT_ON])
    assert plan_of(reading, w.tools, line, connection_of, [], 80)["reads"] == ["home"]
    assert touch_of(Step(**WAIT), None, connection_of) is None


def test_a_routine_with_only_a_prompt_has_no_plan(tmp_path):
    w = World(tmp_path)
    routine = w.book.create("general", RoutineChange(name="Notas", prompt="Mira mis notas.", schedule=Schedule(kind="day", at="08:00")))
    assert plan_of(routine, w.tools, line, connection_of, [], 80) is None


@pytest.mark.anyio
async def test_the_last_run_says_when_and_the_step_that_failed(tmp_path):
    w = World(tmp_path)
    w.home.tv_fails = 99
    r = w.routine([SUNRISE, TV_PAGE], prompt="Unas palabras.", prepare={"key": "speech"})
    await w.at_seven()
    last = last_run_of(w.waker.steps.of("general", r.id, 1)[0])
    assert last["state"] == "failed" and last["failed"] and last["at"].startswith("2026-10-26T07:00")
    assert last_run_of(None) is None


def test_a_run_is_read_in_the_readers_language_whatever_it_was_written_in(tmp_path):
    w = World(tmp_path)
    routine = w.routine([SUNRISE, WAIT])
    run = {
        "id": "r1",
        "steps": [
            {"phase": "steps", "index": 0, "tool": "net_send", "line": "Send something to 192.168.1.20"},
            {"phase": "steps", "index": 1, "tool": None, "line": "600 s"},
            # A step the routine no longer has, or another tool at its place, keeps the line it was written with.
            {"phase": "steps", "index": 7, "tool": "net_send", "line": "kept"},
            {"phase": "fallback", "index": 0, "tool": "net_fetch", "line": "kept too"},
        ],
    }
    said = worded(run, routine, lambda step: f"es:{step.kind}")
    assert [r["line"] for r in said["steps"]] == ["es:call", "es:wait", "kept", "kept too"]
    assert run["steps"][0]["line"] == "Send something to 192.168.1.20", "the kept run is not changed"


# --- a proposal -------------------------------------------------------------------------------------------------------


@pytest.mark.anyio
async def test_an_agent_proposes_and_never_turns_it_on(tmp_path):
    w = World(tmp_path)
    [tool] = [e for e in propose_tools(w.book) if e.tool.name == "routine_propose"]
    token = CALLING.set(Calling(agent=w.agent))
    try:
        said = await tool.run({"name": "Despertador", "schedule": {"kind": "day", "at": "07:00"}, "steps": [SUNRISE], "paused": False})
    finally:
        CALLING.reset(token)
    made = json.loads(said)
    assert made["on"] is False
    kept = w.book.get("general", made["proposed"])
    assert kept.proposed and kept.paused
    # Resuming it is not activating it: only `proposed: false` from the person does.
    with pytest.raises(RoutineError, match="the person activates it"):
        w.book.update("general", kept.id, RoutineChange(paused=False))
    on = w.book.update("general", kept.id, RoutineChange(paused=False, proposed=False))
    assert not on.proposed and not on.paused
    # Outside an agent's turn, and without steps, nothing is proposed.
    assert "only in an agent's turn" in await tool.run({"name": "x", "steps": [SUNRISE]})


def test_the_api_never_takes_proposed_true(tmp_path):
    with TestClient(create_app(server_settings(tmp_path), provider_of=lambda s, name: Model())) as client:
        made = client.post("/agents/general/routines", json={"name": "Espera", "schedule": {"kind": "day", "at": "07:00"}, "steps": [WAIT], "proposed": True})
        assert made.status_code == 400


# --- "Probar ahora", and the plan through the API --------------------------------------------------------------------


def test_try_runs_it_now_and_the_read_shows_the_plan_and_how_it_went(tmp_path):
    with TestClient(create_app(server_settings(tmp_path), provider_of=lambda s, name: Model())) as client:
        made = client.post("/agents/general/routines", json={"name": "Espera", "schedule": {"kind": "day", "at": "07:00"}, "steps": [{"kind": "wait", "seconds": 0}], "paused": True})
        assert made.status_code == 200, made.text
        rid = made.json()["id"]
        plan = made.json()["plan"]
        assert [r["kind"] for r in plan["rows"]] == ["wait"] and plan["rows"][0]["values"][0]["path"] == ["seconds"]
        tried = client.post(f"/routines/general/{rid}/try")
        assert tried.status_code == 200, tried.text
        assert tried.json()["run"]["state"] == "done"
        [routine] = client.get("/agents/general/routines", params={"lang": "es"}).json()
        assert routine["last_run"]["state"] == "done" and routine["last_run"]["failed"] is None
        # A value changed in place goes through the routine's update and is read back as it is kept.
        changed = client.post(f"/agents/general/routines/{rid}", json={"steps": [{"kind": "wait", "seconds": 120}]})
        assert changed.json()["plan"]["rows"][0]["values"][0]["value"] == 120
        assert client.post("/routines/general/nope/try").status_code == 404


# --- "Mientras no estabas" --------------------------------------------------------------------------------------------


class NoAgents:
    def get(self, agent_id):
        return None


def away(w: World, settings=None) -> list[dict]:
    s = settings or w.settings
    world = AwayWorld(s, w.waker, FakeRuns(), w.book, NoAgents(), lambda c: None, words_in(s, "es"))
    return routine_entries(world)


@pytest.mark.anyio
async def test_a_failed_run_shows_with_its_step_and_a_good_one_only_when_asked(tmp_path):
    w = World(tmp_path)
    w.home.tv_fails = 99
    bad = w.routine([SUNRISE, TV_PAGE], prompt="Unas palabras.", prepare={"key": "speech"})
    await w.at_seven()
    [failed] = [e for e in away(w) if e["routine"] == bad.id]
    assert failed["status"] == "failed" and failed["line"].startswith("Falló: ") and failed["opens"] == {"kind": "routine", "id": bad.id}
    assert failed["retry"] == {"agent": "general", "routine": bad.id}

    w2 = World(tmp_path / "two")
    good = w2.routine([SUNRISE])
    await w2.at_seven()
    assert [e for e in away(w2) if e["routine"] == good.id] == [], "a run that went well is not news by default"
    w2.book.update("general", good.id, RoutineChange(away="always"))
    [done] = [e for e in away(w2) if e["routine"] == good.id]
    assert done["status"] == "done"


@pytest.mark.anyio
async def test_a_proposed_routine_waits_in_the_block_until_answered(tmp_path):
    w = World(tmp_path)
    [tool] = [e for e in propose_tools(w.book) if e.tool.name == "routine_propose"]
    token = CALLING.set(Calling(agent=AgentManifest(id="general", name="Medra", icon="bot", description="d", tools=["net_send"], grants=w.agent.grants)))
    try:
        made = json.loads(await tool.run({"name": "Luz", "schedule": {"kind": "day", "at": "07:00"}, "steps": [SUNRISE]}))
    finally:
        CALLING.reset(token)
    [waiting] = [e for e in away(w) if e.get("routine") == made["proposed"]]
    assert waiting["status"] == "approval" and waiting["opens"] == {"kind": "routine", "id": made["proposed"]}
    # The line names the routine it proposes, so it reads whole even where the block leaves out the title.
    assert waiting["line"].startswith("Te propone la rutina «Luz».")
    w.book.update("general", made["proposed"], RoutineChange(paused=False, proposed=False))
    assert [e for e in away(w) if e.get("routine") == made["proposed"]] == []
