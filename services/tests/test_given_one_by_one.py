"""What an agent can use, for every kind given one by one (apps, skills, connections): the person's choice for each one
they set, and a choice for every other one. One rule decides it (manifest.given, and AppAccess.level for the levels of an
app), the phone reads every kind in the same shape, and each change is read back before it is answered."""

import sys

import pytest
from fastapi.testclient import TestClient

from medra.adapt.book import ChangeBook
from medra.harness.agents import AgentBook
from medra.harness.manifest import AppAccess, AppLevel, given
from medra.harness.skills import skills_of
from medra.server import create_app
from medra.settings import Connector, Settings

from tests.test_wake import server_settings

# --- the rule, over its whole table ------------------------------------------------------------------------------------

STATES = ["on", "off", "unset"]


@pytest.mark.parametrize("state", STATES)
@pytest.mark.parametrize("others", [True, False])
def test_one_rule_for_what_is_given_one_by_one(state, others):
    on = ["x"] if state == "on" else []
    off = ["x"] if state == "off" else []
    expected = True if state == "on" else False if state == "off" else others
    assert given("x", on, off, others) is expected


@pytest.mark.parametrize("level", list(AppLevel))
@pytest.mark.parametrize("others", list(AppLevel))
def test_an_app_follows_the_level_for_every_other_app_until_the_person_sets_one(level, others):
    assert AppAccess(levels={}, others=others).level("a") is others
    assert AppAccess(levels={"a": level}, others=others).level("a") is level


def test_the_defaults_keep_what_there_was_before():
    s = Settings()
    assert s.hired_agent_apps == "none" and s.agent_other_skills is False and s.agent_other_connections is False


# --- every kind through the server, in the same shape ------------------------------------------------------------------


def make_app(client, name):
    made = client.post("/apps", json={"template": "tracker", "params": {"what": name, "goal": 2, "unit": "L"}, "language": "es"})
    assert made.status_code == 200, made.text
    return made.json()["id"]


def settings_for(tmp_path, **kw):
    return server_settings(tmp_path, connectors=[Connector(name="cal", title="Calendario", transport="stdio", command=sys.executable, args=["-c", "pass"], enabled=False, agents=[])], connectors_dir=tmp_path / "connectors", **kw)


def own_skill(client, name):
    assert client.post("/skills", json={"name": name, "description": f"About {name}.", "body": "Steps."}).status_code == 200


# For each kind: how to make two things of it, its endpoint, the field naming one, its levels, and the agent's view of it.
KINDS = {
    "apps": {"make": make_app, "path": "apps", "key": "app", "level": "level", "on": "read", "off": "none", "rest": "change", "view": "access"},
    "skills": {"make": lambda c, n: (own_skill(c, n), n)[1], "path": "skills", "key": "name", "level": "on", "on": True, "off": False, "rest": True, "view": "skills"},
    "connections": {"make": None, "path": "connections", "key": "name", "level": "on", "on": True, "off": False, "rest": True, "view": "connections"},
}


def wire(value):
    return value if isinstance(value, str) else ("on" if value else "off")


@pytest.mark.parametrize("kind", list(KINDS))
def test_every_kind_sets_one_takes_it_away_and_sets_every_other_one_read_back(tmp_path, kind):
    k = KINDS[kind]
    with TestClient(create_app(settings_for(tmp_path))) as client:
        assert client.post("/agents/hire", json={"template": "planner"}).status_code == 200
        first = "cal" if kind == "connections" else k["make"](client, "uno")

        def view():
            row = next(a for a in client.get("/agents").json() if a["id"] == "planner")
            return row[k["view"]]

        # Nothing set: every thing follows the choice for the rest, which keeps what there was before.
        assert view() == {"levels": {}, "others": wire(k["off"])}
        # One set: it is an exception, answered as read back.
        answer = client.post(f"/agents/planner/{k['path']}", json={k["key"]: first, k["level"]: k["on"]})
        assert answer.status_code == 200, answer.text
        assert view()["levels"] == {first: wire(k["on"])}
        # The rest changes; the exception stays.
        assert client.post(f"/agents/planner/{k['path']}", json={"others": k["rest"]}).status_code == 200
        assert view() == {"levels": {first: wire(k["on"])}, "others": wire(k["rest"])}
        # Taken away one by one: it follows the rest again.
        assert client.post(f"/agents/planner/{k['path']}", json={k["key"]: first, k["level"]: None}).status_code == 200
        assert view() == {"levels": {}, "others": wire(k["rest"])}
        # An agent that is not the person's changes nothing.
        assert client.post(f"/agents/nobody/{k['path']}", json={"others": k["rest"]}).status_code in (404, 409)


def test_skills_for_every_other_one_reach_the_agent_and_one_taken_away_stays_out(tmp_path):
    with TestClient(create_app(settings_for(tmp_path))) as client:
        client.post("/agents/hire", json={"template": "planner"})
        own_skill(client, "uno")
        own_skill(client, "dos")
        client.post("/agents/planner/skills", json={"others": True})
        client.post("/agents/planner/skills", json={"name": "dos", "on": False})
        holders = {s["name"]: s["agents"] for s in client.get("/skills").json()["skills"]}
        assert "planner" in holders["uno"] and "planner" in holders["app-maker"] and "planner" not in holders["dos"]
        # Every change by hand is in the agent's history, like a change an agent makes.
        notes = [v["note"] for v in client.get("/history/agent:planner").json()["versions"]]
        assert notes[-2:] == ["skills_others", "skill_removed"]


def test_a_connection_for_every_other_one_reaches_the_agent_and_the_connectors_page_agrees(tmp_path):
    with TestClient(create_app(settings_for(tmp_path))) as client:
        client.post("/agents/hire", json={"template": "planner"})
        client.post("/agents/planner/connections", json={"others": True})
        connectors = client.app.state.connectors
        assert connectors.has("cal", "planner") and client.get("/connectors").json()[0]["agents"] == ["planner"]
        # Taken away on the connector's own page: the agent keeps its choice for the rest and has an exception.
        client.post("/connectors/cal", json={"agents": []})
        assert not connectors.has("cal", "planner")
        assert next(a for a in client.get("/agents").json() if a["id"] == "planner")["connections"] == {"levels": {"cal": "off"}, "others": "on"}


def test_a_hire_takes_its_level_for_every_other_app(tmp_path):
    with TestClient(create_app(settings_for(tmp_path))) as client:
        app_id = make_app(client, "Agua")
        assert client.post("/agents/hire", json={"template": "planner", "apps": {app_id: "change"}, "others": "read"}).status_code == 200
        access = next(a for a in client.get("/agents").json() if a["id"] == "planner")["access"]
        assert access == {"levels": {app_id: "change"}, "others": "read"}


# --- skills written by hand --------------------------------------------------------------------------------------------


def test_a_skill_written_by_hand_is_a_change_by_the_person_with_its_history(tmp_path):
    with TestClient(create_app(settings_for(tmp_path))) as client:
        made = client.post("/skills", json={"name": "entrevistas", "description": "Preparar entrevistas.", "body": "Preguntas STAR.", "agents": ["general"]}, params={"lang": "es"})
        assert made.status_code == 200, made.text
        assert made.json()["own"] and not made.json()["shipped"] and made.json()["agents"] == ["general"] and made.json()["body"] == "Preguntas STAR."
        change = client.get("/changes").json()["changes"][0]
        assert change["kind"] == "new_skill" and change["state"] == "applied" and change["why"] == "Cambiada a mano" and change["by"] == "person"
        # Not news in the block: the person made it.
        assert not [e for e in client.get("/away").json()["entries"] if e["source"] == "change"]
        edited = client.post("/skills", json={"name": "entrevistas", "description": "Preparar entrevistas.", "body": "Preguntas STAR y de cierre."})
        assert edited.json()["body"] == "Preguntas STAR y de cierre."
        assert len(client.get("/history/skill:entrevistas").json()["versions"]) == 2
        # The same text again says so instead of keeping a version that changes nothing.
        assert client.post("/skills", json={"name": "entrevistas", "description": "Preparar entrevistas.", "body": "Preguntas STAR y de cierre."}).status_code == 422
        assert client.post("/skills", json={"name": "Not A Name", "description": "x", "body": "y"}).status_code == 422
        # Deleted is archived: no agent sees it, its history stays, and writing it again brings it back.
        assert client.post("/skills/entrevistas/archive").status_code == 200
        assert client.get("/skills/entrevistas").json()["archived"]
        assert client.post("/skills", json={"name": "entrevistas", "description": "Preparar entrevistas.", "body": "Otra vez."}).json()["archived"] is False
        assert client.get("/skills/nope").status_code == 404


def test_a_shipped_skill_edited_by_hand_gets_the_persons_own_copy_and_the_shipped_one_is_untouched(tmp_path):
    s = settings_for(tmp_path)
    shipped_text = (s.skills_dir / "app-maker" / "SKILL.md").read_text()
    with TestClient(create_app(s)) as client:
        before = client.get("/skills/app-maker").json()
        assert before["shipped"] and not before["own"]
        edited = client.post("/skills", json={"name": "app-maker", "description": before["description"], "body": before["body"] + "\n\nOne more line."})
        assert edited.status_code == 200
        assert edited.json()["own"] and edited.json()["shipped"] and edited.json()["body"].endswith("One more line.")
    assert (s.skills_dir / "app-maker" / "SKILL.md").read_text() == shipped_text
    assert (s.adapting.skills_dir / "app-maker" / "SKILL.md").exists()
    assert skills_of(s)["app-maker"].references() == skills_of(Settings(skills_dir=s.skills_dir)).get("app-maker").references()


def test_the_book_gives_and_takes_a_skill_for_an_agent_with_every_other_skill(tmp_path):
    s = Settings(agents_dir=tmp_path / "agents", check_enabled=False)
    agents = AgentBook(s)
    agents.hire("planner")
    book = ChangeBook(s, agents)
    assert book.set_skill_others("planner", True)["others"] == "on"
    assert "app-maker" in agents.get("planner").skills and "skill_read" in agents.get("planner").tools
    assert book.set_skill("planner", "app-maker", False)["levels"] == {"app-maker": "off"}
    assert "app-maker" not in agents.get("planner").skills
    assert book.set_skill("planner", "app-maker", None)["levels"] == {}
    assert "app-maker" in agents.get("planner").skills
