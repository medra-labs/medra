"""An app's part runs one of the person's routines and changes something on a host (docs/PLATFORM.md, "Apps"):
medra.routines.run and .runs are routine_run and routine_runs under `routine:<agent>/<id>`, medra.send is net_send under
`network:<host>:write`. Each is declared among the app's tools and answered by the person per app."""

import json
import re
from datetime import date, datetime
from pathlib import Path

import pytest
from fastapi.testclient import TestClient

from medra.apps.book import AppBook
from medra.apps.sandbox import hosts_of, sandbox_faults
from medra.server import create_app
from medra.settings import Settings
from medra.tools.routines import declared_routine, every_ref, for_builder, ref_of, scope_of
from medra.wake.gate import BY_PERSON, Because
from medra.wake.routines import Routine, RoutineBook, change_of, held, offered

from tests.test_wake import Model, server_settings

BRIDGE_GUIDE = Path(__file__).resolve().parents[1] / "skills" / "app-maker" / "references" / "bridge.md"


@pytest.mark.parametrize(
    ("tools", "routines", "fault"),
    [
        (["routine:general/a1b2"], {"general/a1b2"}, None),
        (["routine:general/a1b2"], None, None),
        (["routine:general/zz"], {"general/a1b2"}, "there is no routine general/zz; the person's routines are: general/a1b2"),
        (["routine:a1b2"], None, "'a1b2' is not a routine as <agent>/<id>"),
        (["routine:General/../x"], None, "is not a routine as <agent>/<id>"),
        ([f"routine:general/r{i}" for i in range(5)], None, "it runs 5 routines and may run 4"),
        (["network:ha.example.org:write"], None, None),
        (["network:ha.example.org:write", "network:api.open-meteo.com"], None, None),
        (["network:bad host:write"], None, "'bad host' is not a host name"),
        ([f"network:h{i}.example.org:write" for i in range(9)], None, "it declares 9 hosts and may declare 8"),
    ],
)
def test_what_a_part_may_declare_to_run_a_routine_or_send_to_a_host(tools, routines, fault):
    faults = sandbox_faults("<p>ok</p>", 10_000, tools, known={"app_data"}, routines=routines, max_routines=4)
    if fault is None:
        assert faults == []
    else:
        assert any(fault in f for f in faults), faults


def test_a_host_only_sent_to_is_declared_but_never_reached_from_the_page():
    tools = ["network:api.open-meteo.com", "network:ha.example.org:write"]
    assert hosts_of(tools) == ["api.open-meteo.com"]
    assert hosts_of(tools, write=True) == ["ha.example.org"]
    # The address medra.send names may stand in the part: its host is declared, for writing.
    assert sandbox_faults('<script>medra.send("https://ha.example.org/api/x", {})</script>', 10_000, ["network:ha.example.org:write"]) == []


def test_a_routine_is_named_as_agent_and_id():
    assert ref_of("general/a1b2") == ("general", "a1b2") and ref_of(" General/A1B2 ") == ("general", "a1b2")
    for bad in ("a1b2", "general/", "/a1b2", "general/a/b", "general/../x", None, 3):
        assert ref_of(bad) is None, bad
    assert scope_of("general", "a1b2") == "routine:general/a1b2" and declared_routine("routine:general/a1b2") == "general/a1b2"
    assert declared_routine("network:x.org") is None


def test_an_app_and_a_tap_never_count_as_the_agents_wakes():
    assert Because.APP == "app" and BY_PERSON == ("manual", "app")


def with_app(tmp_path, tools: list[str], **kw) -> tuple[Settings, str]:
    s = server_settings(tmp_path, **kw)
    s.steps.app_poll_seconds = 0.02
    book = AppBook(s, today=date(2026, 10, 24))
    made = book.create("hydration", {}, lang="es")
    book.set_screen(made["id"], book.get(made["id"])["program"], tools)
    return s, made["id"]


def test_an_app_runs_a_routine_once_allowed_through_the_gate_as_by_hand_and_reads_its_runs(tmp_path):
    s, app = with_app(tmp_path, [])
    with TestClient(create_app(s, provider_of=lambda st, name: Model())) as c:
        made = c.post("/agents/general/routines", json={"name": "Despertador", "schedule": {"kind": "day", "at": "07:00"}, "steps": [{"kind": "wait", "seconds": 0.05}]})
        assert made.status_code == 200, made.text
        ref = f"general/{made.json()['id']}"
        # Not declared: denied, whatever the person said elsewhere.
        assert c.post(f"/apps/{app}/tools/routine_run", json={"args": {"routine": ref}}).json()["detail"]["permission"] == "deny"
        AppBook(s, today=date(2026, 10, 24)).set_screen(app, c.get(f"/apps/{app}").json()["program"], [f"routine:{ref}"])
        # Declared: asked first, named by the routine's name, with nothing run.
        ask = c.post(f"/apps/{app}/tools/routine_run", json={"args": {"routine": ref}})
        assert ask.status_code == 403
        assert {k: ask.json()["detail"][k] for k in ("permission", "tool", "title")} == {"permission": "ask", "tool": f"routine:{ref}", "title": "Despertador"}
        assert c.get("/wakes").json() == []
        listed = {t["name"]: t for t in c.get(f"/apps/{app}/tools").json()}
        assert listed[f"routine:{ref}"] == {"name": f"routine:{ref}", "title": "Despertador", "effect": "external", "permission": "ask"}
        # Siempre: it runs, through the gate as a run by hand whose reason is the app, and answers how it ended.
        c.post(f"/apps/{app}/grants", json={"tool": f"routine:{ref}", "permission": "allow"})
        ran = c.post(f"/apps/{app}/tools/routine_run", json={"args": {"routine": ref}})
        assert ran.status_code == 200, ran.text
        result = json.loads(ran.json()["result"])
        assert result["outcome"] == "done" and result["by"] == "app" and result["run"].startswith("k"), result
        [wake] = c.get("/wakes").json()
        assert wake["trigger"] == {"kind": "app", "app": app} and wake["id"] == result["run"]
        [decision] = c.get("/decisions", params={"kind": "routine_manual"}).json()
        assert decision["because"] == "app" and decision["rule"] == "by_hand"
        # The same answer reads its runs, and when it wakes next, as an absolute moment like tonight's alarm.
        runs = json.loads(c.post(f"/apps/{app}/tools/routine_runs", json={"args": {"routine": ref}}).json()["result"])
        assert runs["routine"] == {"name": "Despertador", "paused": False}
        assert [r["run"] for r in runs["runs"]] == [result["run"]] and runs["runs"][0]["outcome"] == "done"
        assert re.match(r"^\d{4}-\d\d-\d\dT07:00", runs["next"]["at"]) and isinstance(runs["next"]["epoch"], int)
        assert "conversation" not in runs["runs"][0] and "decision" not in runs["runs"][0]
        # A routine that does not exist is said, not run.
        AppBook(s, today=date(2026, 10, 24)).set_screen(app, c.get(f"/apps/{app}").json()["program"], [f"routine:{ref}", "routine:general/nope"])
        c.post(f"/apps/{app}/grants", json={"tool": "routine:general/nope", "permission": "allow"})
        assert c.post(f"/apps/{app}/tools/routine_run", json={"args": {"routine": "general/nope"}}).json()["result"] == "There is no routine general/nope."
        # Nunca: refused from then on.
        c.post(f"/apps/{app}/grants", json={"tool": f"routine:{ref}", "permission": "deny"})
        assert c.post(f"/apps/{app}/tools/routine_run", json={"args": {"routine": ref}}).json()["detail"]["permission"] == "deny"
        assert len(c.get("/wakes").json()) == 1


def test_a_run_that_outlasts_the_wait_answers_that_it_is_still_going(tmp_path):
    s, app = with_app(tmp_path, [])
    s.steps.app_wait_seconds = 0
    with TestClient(create_app(s, provider_of=lambda st, name: Model())) as c:
        made = c.post("/agents/general/routines", json={"name": "Larga", "schedule": {"kind": "day", "at": "07:00"}, "steps": [{"kind": "wait", "seconds": 30}]}).json()
        ref = f"general/{made['id']}"
        AppBook(s, today=date(2026, 10, 24)).set_screen(app, c.get(f"/apps/{app}").json()["program"], [f"routine:{ref}"])
        c.post(f"/apps/{app}/grants", json={"tool": f"routine:{ref}", "permission": "allow"})
        first = json.loads(c.post(f"/apps/{app}/tools/routine_run", json={"args": {"routine": ref}}).json()["result"])
        assert first["outcome"] == "running" and first["steps_run"]
        # A second tap while it runs is held by the gate, and says why.
        second = json.loads(c.post(f"/apps/{app}/tools/routine_run", json={"args": {"routine": ref}}).json()["result"])
        assert second == {**second, "outcome": "skipped", "reason": "still_running"}


def test_medra_send_asks_for_the_hosts_write_grant_apart_from_reading(tmp_path):
    s, app = with_app(tmp_path, ["network:ha.example.org", "network:ha.example.org:write"])
    with TestClient(create_app(s)) as c:
        args = {"url": "https://ha.example.org/api/services/light/turn_on", "method": "POST", "body": {"entity_id": "light.x"}}
        ask = c.post(f"/apps/{app}/tools/net_send", json={"args": args})
        assert ask.status_code == 403
        assert {k: ask.json()["detail"][k] for k in ("permission", "tool", "title")} == {"permission": "ask", "tool": "network:ha.example.org:write", "title": "ha.example.org"}
        # Reading allowed is not changing allowed.
        c.post(f"/apps/{app}/grants", json={"tool": "network:ha.example.org", "permission": "allow"})
        assert c.post(f"/apps/{app}/tools/net_send", json={"args": args}).json()["detail"]["permission"] == "ask"
        listed = {t["name"]: t for t in c.get(f"/apps/{app}/tools").json()}
        assert listed["network:ha.example.org"]["permission"] == "allow"
        assert listed["network:ha.example.org:write"] == {"name": "network:ha.example.org:write", "title": "ha.example.org", "effect": "external", "permission": "ask"}
        c.post(f"/apps/{app}/grants", json={"tool": "network:ha.example.org:write", "permission": "deny"})
        assert c.post(f"/apps/{app}/tools/net_send", json={"args": args}).json()["detail"]["permission"] == "deny"
    # Not declared for writing: denied, even with reading declared.
    s2, other = with_app(tmp_path / "b", ["network:ha.example.org"])
    with TestClient(create_app(s2)) as c:
        assert c.post(f"/apps/{other}/tools/net_send", json={"args": {"url": "https://ha.example.org/x", "method": "POST"}}).json()["detail"]["permission"] == "deny"


def test_the_guides_despertador_example_passes_the_walls():
    """The example the app maker learns from (references/bridge.md) is a part the checks let out, with its tools."""
    guide = BRIDGE_GUIDE.read_text()
    section = guide[guide.index("## Running a routine") :]
    tools = json.loads(re.search(r"```json\n(.*?)\n```", section, re.S).group(1))
    html = re.search(r"```html\n(.*?)\n```", section, re.S).group(1)
    assert tools == ["routine:general/a1b2c3d4"]
    assert sandbox_faults(html, 20_000, tools, known={"app_data"}) == []
    assert "medra.routines.run(" in html and "medra.routines.runs(" in html and ".catch(" in html


@pytest.mark.parametrize(
    ("proposed", "paused", "trigger", "why"),
    [
        (False, False, "manual", None),
        (False, False, "app", None),
        (False, False, "time", None),
        (False, False, "event", None),
        (False, True, "manual", None),
        (False, True, "app", "paused"),
        (False, True, "time", "paused"),
        (False, True, "event", "paused"),
        (True, True, "manual", None),
        (True, True, "app", "proposed"),
        (True, True, "time", "proposed"),
        (True, True, "event", "proposed"),
    ],
)
def test_only_the_person_runs_a_proposed_or_paused_routine(proposed, paused, trigger, why):
    routine = Routine(id="r1", agent="general", name="R", prompt="p", paused=paused, proposed=proposed, conversation="c1", created=datetime(2026, 10, 24), since=datetime(2026, 10, 24))
    assert held(routine, trigger) == why
    assert (offered([routine]) == [routine]) is (not proposed and not paused)


def test_an_app_neither_sees_nor_runs_a_proposed_or_paused_routine(tmp_path):
    s, app = with_app(tmp_path, [])
    with TestClient(create_app(s, provider_of=lambda st, name: Model())) as c:
        book = RoutineBook(s)
        steps = {"name": "Propuesta", "schedule": {"kind": "day", "at": "07:00"}, "steps": [{"kind": "wait", "seconds": 0.05}]}
        proposed = book.create("general", change_of(steps), proposed=True)
        paused = c.post("/agents/general/routines", json={**steps, "name": "Pausada", "paused": True}).json()
        on = c.post("/agents/general/routines", json={**steps, "name": "Activa"}).json()
        assert set(every_ref(book)) == {f"general/{on['id']}"}
        told = for_builder(s, book)
        assert "Activa" in told and "Propuesta" not in told and "Pausada" not in told
        for ref, why in ((f"general/{proposed.id}", "proposed"), (f"general/{paused['id']}", "paused")):
            AppBook(s, today=date(2026, 10, 24)).set_screen(app, c.get(f"/apps/{app}").json()["program"], [f"routine:{ref}"])
            c.post(f"/apps/{app}/grants", json={"tool": f"routine:{ref}", "permission": "allow"})
            ran = json.loads(c.post(f"/apps/{app}/tools/routine_run", json={"args": {"routine": ref}}).json()["result"])
            assert ran["outcome"] == "skipped" and ran["reason"] == why, ran
        assert c.get("/decisions", params={"kind": "routine_manual"}).json() == []
        # The person's own tap still runs it.
        tried = c.post(f"/routines/general/{proposed.id}/try").json()
        assert tried["wake"]["outcome"] != "skipped", tried
