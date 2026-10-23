"""The system changes its own pieces under the person's setting (medra/adapt): one rule decides apply, propose or refuse
for every kind, choice and caller; proposals carry a diff and wait for the person; applied changes can be undone; every
agent and skill keeps a history with a way back to any version; nothing is deleted."""

import asyncio
import json

import pytest
from fastapi.testclient import TestClient

from medra.adapt.book import ChangeBook, ChangeError, diff_of, slug
from medra.adapt.rule import CallerKind, Kind, Outcome, Who, decide_change
from medra.adapt.tools import change_tools
from medra.harness.agents import AgentBook
from medra.harness.cards import card_of
from medra.harness.loop import system_prompt
from medra.harness.manifest import Permission
from medra.harness.runs import CURRENT
from medra.harness.skills import load_skills, skills_of
from medra.maker.agent import load_maker
from medra.providers.arguments import tool_call
from medra.server import create_app
from medra.settings import Settings
from medra.tools.registry import CALLING, Calling
from medra.wake.away import Source

from tests.test_wake import Model, server_settings


def expected(who: Who, caller: CallerKind, permission: Permission) -> Outcome:
    """The table written out by hand, row by row, apart from the rule it checks."""
    if caller is CallerKind.OTHER or permission is Permission.DENY or who is Who.FIXED:
        return Outcome.REFUSE
    if who is Who.PROPOSE:
        return Outcome.PROPOSE
    return Outcome.PROPOSE if caller is CallerKind.HIRE else Outcome.APPLY


TABLE = [(k, w, c, p) for k in Kind for w in Who for c in CallerKind for p in Permission]


@pytest.mark.parametrize(("kind", "who", "caller", "permission"), TABLE)
def test_one_rule_decides_every_kind_choice_caller_and_grant(kind, who, caller, permission):
    verdict = decide_change(kind, who, caller, permission)
    assert verdict.outcome is expected(who, caller, permission)
    assert verdict.reason in Settings().prompts.adapting_done


def test_every_kind_defaults_to_propose():
    s = Settings()
    assert all(getattr(s.adapting, k.value) == "propose" for k in Kind)


# --- the book ----------------------------------------------------------------------------------------------------------


def books(tmp_path):
    s = Settings(agents_dir=tmp_path / "agents", check_enabled=False)
    agents = AgentBook(s)
    agents.hire("planner")
    return s, agents, ChangeBook(s, agents)


def test_the_caller_is_read_from_who_calls_and_what_it_changes(tmp_path):
    s, agents, book = books(tmp_path)
    medra, planner = agents.get("general"), agents.get("planner")
    assert book.caller_kind(medra, Kind.NEW_AGENT, "x") is CallerKind.CORE
    assert book.caller_kind(planner, Kind.AGENT_INSTRUCTIONS, "planner") is CallerKind.HIRE_OWN
    assert book.caller_kind(planner, Kind.AGENT_INSTRUCTIONS, "general") is CallerKind.HIRE
    assert book.caller_kind(planner, Kind.NEW_AGENT, "x") is CallerKind.HIRE
    assert book.caller_kind(planner, Kind.NEW_SKILL, "x", ["planner"]) is CallerKind.HIRE_OWN
    assert book.caller_kind(planner, Kind.NEW_SKILL, "x", ["planner", "general"]) is CallerKind.HIRE
    assert book.caller_kind(load_maker(s), Kind.SKILL_EDIT, "app-maker") is CallerKind.OTHER
    assert book.caller_kind(None, Kind.NEW_AGENT, "x") is CallerKind.OTHER


def test_a_new_agent_is_proposed_with_its_diff_then_approved_exists_and_undo_lets_it_go_and_keeps_it(tmp_path):
    s, agents, book = books(tmp_path)
    prepared = book.prepare(Kind.NEW_AGENT, {"name": "Entrevistas", "role": "Prepara entrevistas", "instructions": "Ayudas a preparar entrevistas.\nHaces preguntas de práctica.", "why": "Lo has pedido.", "tools": ["notes_read", "app_data"]}, "general")
    assert prepared["subject"] == "entrevistas" and prepared["left_out"] == ["app_data"]
    assert prepared["diff"]["added"] == ["Ayudas a preparar entrevistas.", "Haces preguntas de práctica."]
    change = book.propose(prepared, {"conversation": "c1"})
    assert change["state"] == "proposed" and agents.get("entrevistas") is None
    done = book.decide(change["id"], True)
    assert done["state"] == "applied"
    made = agents.get("entrevistas")
    assert made is not None and made.instructions.startswith("Ayudas")
    assert any(r["id"] == "entrevistas" and r["hired"] for r in agents.listing())
    undone = book.undo(change["id"])
    assert undone["state"] == "undone" and agents.get("entrevistas") is None
    # Nothing is deleted: the template is archived, the change and the history stay, and the id is never reused.
    assert (agents.made_dir / "archived" / "entrevistas.json").exists()
    assert book.history("agent:entrevistas")
    assert book.prepare(Kind.NEW_AGENT, {"name": "Entrevistas", "role": "r", "instructions": "i", "why": "w"}, "general")["subject"] == "entrevistas-2"


def test_a_declined_proposal_changes_nothing_and_cannot_be_decided_twice(tmp_path):
    s, agents, book = books(tmp_path)
    change = book.propose(book.prepare(Kind.AGENT_INSTRUCTIONS, {"agent": "planner", "instructions": "Nuevo.", "why": "Porque sí."}, "general"), {})
    before = agents.get("planner").instructions
    assert book.decide(change["id"], False)["state"] == "declined"
    assert agents.get("planner").instructions == before
    with pytest.raises(ChangeError):
        book.decide(change["id"], True)
    with pytest.raises(ChangeError):
        book.undo(change["id"])


def test_instructions_change_for_the_core_agent_and_a_hire_and_undo_restores_them(tmp_path):
    s, agents, book = books(tmp_path)
    for agent_id in ("general", "planner"):
        original = agents.get(agent_id).instructions
        change = book.make(book.prepare(Kind.AGENT_INSTRUCTIONS, {"agent": agent_id, "instructions": original + "\nPregunta antes de suponer.", "why": "Lo pidió dos veces."}, "general"), {})
        assert change["diff"] == {"removed": [], "added": ["Pregunta antes de suponer."], "more": 0}
        assert agents.get(agent_id).instructions.endswith("Pregunta antes de suponer.")
        book.undo(change["id"])
        assert agents.get(agent_id).instructions == original
        versions = book.history(f"agent:{agent_id}")
        assert [v["note"] for v in versions] == ["original", "applied", "undo"]


def test_a_new_skill_is_given_to_its_agents_and_undo_archives_it(tmp_path):
    s, agents, book = books(tmp_path)
    assert book.kind_of_skill("entrevistas") is Kind.NEW_SKILL
    change = book.make(book.prepare(Kind.NEW_SKILL, {"name": "entrevistas", "description": "Preparar entrevistas.", "body": "# Guía\nPreguntas STAR.", "why": "Lo repites.", "agents": ["planner"]}, "general"), {})
    assert change["state"] == "applied"
    assert "entrevistas" in skills_of(s)
    planner = agents.get("planner")
    assert "entrevistas" in planner.skills and "skill_read" in planner.tools
    assert "entrevistas" in system_prompt(planner, s)
    assert book.kind_of_skill("entrevistas") is Kind.SKILL_EDIT
    book.undo(change["id"])
    assert "entrevistas" not in skills_of(s) and "entrevistas" not in agents.get("planner").skills
    # Archived, never removed.
    assert (s.adapting.skills_dir / "entrevistas" / "SKILL.md").exists()
    assert next(r for r in book.skills() if r["name"] == "entrevistas")["archived"]


def test_a_shipped_skill_edited_keeps_its_references_and_goes_back_to_any_version(tmp_path):
    s, agents, book = books(tmp_path)
    shipped = skills_of(s)["app-maker"]
    first = book.make(book.prepare(Kind.SKILL_EDIT, {"name": "app-maker", "description": shipped.description, "body": "Uno.", "why": "Más corto."}, "general"), {})
    book.make(book.prepare(Kind.SKILL_EDIT, {"name": "app-maker", "description": shipped.description, "body": "Dos.", "why": "Aún más."}, "general"), {})
    edited = skills_of(s)["app-maker"]
    assert edited.body() == "Dos." and edited.read("references/sectors.md") == shipped.read("references/sectors.md")
    versions = book.history("skill:app-maker")
    assert [v["version"] for v in versions] == [0, 1, 2] and versions[0]["note"] == "original"
    book.restore("skill:app-maker", 0)
    assert skills_of(s)["app-maker"].body() == shipped.body()
    book.restore("skill:app-maker", first["version"])
    assert skills_of(s)["app-maker"].body() == "Uno."
    assert len(book.history("skill:app-maker")) == 5


def test_a_change_that_cannot_be_made_says_what_to_correct(tmp_path):
    s, agents, book = books(tmp_path)
    for kind, args in (
        (Kind.NEW_AGENT, {"name": "X", "instructions": "i"}),
        (Kind.NEW_AGENT, {"name": "", "instructions": "i", "why": "w"}),
        (Kind.AGENT_INSTRUCTIONS, {"agent": "nobody", "instructions": "i", "why": "w"}),
        (Kind.AGENT_INSTRUCTIONS, {"agent": "planner", "instructions": agents.get("planner").instructions, "why": "w"}),
        (Kind.NEW_SKILL, {"name": "Bad Name", "description": "d", "body": "b", "why": "w"}),
        (Kind.NEW_SKILL, {"name": "ok", "description": "d", "body": "b", "why": "w", "agents": ["nobody"]}),
    ):
        with pytest.raises(ChangeError):
            book.prepare(kind, args, "general")


def test_the_diff_keeps_a_few_lines_and_says_how_many_more():
    found = diff_of("", "\n".join(f"line {i}" for i in range(30)), 10)
    assert len(found["added"]) == 10 and found["more"] == 20


def test_a_slug_reads_a_spanish_name():
    assert slug("Entrevistas de trabajo, ¡ya!") == "entrevistas-de-trabajo-ya"


# --- the tools ---------------------------------------------------------------------------------------------------------


def run_tool(book: ChangeBook, name: str, agent, args: dict):
    entry = next(e for e in change_tools(book) if e.tool.name == name)
    token = CALLING.set(Calling(agent))
    try:
        return asyncio.run(entry.run(args))
    finally:
        CALLING.reset(token)


@pytest.mark.parametrize("who", list(Who))
def test_the_tools_follow_the_persons_choice_and_say_it_as_a_card(tmp_path, who):
    s, agents, book = books(tmp_path)
    book.choose("new_agent", who.value)
    told = run_tool(book, "agent_make", agents.get("general"), {"name": "Entrevistas", "role": "Prepara entrevistas", "instructions": "Ayudas.", "why": "Lo pediste."})
    card = card_of("agent_make", {}, told)
    if who is Who.FIXED:
        assert card is None and agents.get("entrevistas") is None and book.every() == []
        return
    state = "applied" if who is Who.ADAPT else "proposed"
    assert card["kind"] == "change" and card["change_kind"] == "new_agent" and card["state"] == state and card["why"] == "Lo pediste."
    assert (agents.get("entrevistas") is not None) == (who is Who.ADAPT)


def test_a_hire_set_to_adapt_changes_its_own_instructions_and_only_proposes_anothers(tmp_path):
    s, agents, book = books(tmp_path)
    book.choose("agent_instructions", "adapt")
    planner = agents.get("planner")
    own = run_tool(book, "instructions_edit", planner, {"instructions": "Planifica.", "why": "w"})
    other = run_tool(book, "instructions_edit", planner, {"agent": "general", "instructions": "Otra.", "why": "w"})
    assert card_of("instructions_edit", {}, own)["state"] == "applied"
    assert card_of("instructions_edit", {}, other)["state"] == "proposed"
    assert agents.get("planner").instructions == "Planifica." and agents.get("general").instructions != "Otra."


def test_a_helper_that_is_not_the_persons_agent_changes_nothing(tmp_path):
    s, agents, book = books(tmp_path)
    book.choose("skill_edit", "adapt")
    told = run_tool(book, "skill_write", load_maker(s), {"name": "app-maker", "description": "d", "body": "b", "why": "w"})
    assert card_of("skill_write", {}, told) is None and book.every() == []


def test_the_choice_per_kind_is_kept_and_read_back(tmp_path):
    s, agents, book = books(tmp_path)
    assert book.choose("skill_edit", "fixed") == {"kind": "skill_edit", "who": "fixed", "base": "propose", "source": "person"}
    assert ChangeBook(s, agents).who(Kind.SKILL_EDIT) is Who.FIXED
    assert book.choose("skill_edit", None)["who"] == "propose"
    with pytest.raises(ChangeError):
        book.choose("everything", "adapt")
    with pytest.raises(ChangeError):
        book.choose("new_agent", "sometimes")


def test_the_prompt_says_it_once_and_only_to_an_agent_that_can(tmp_path):
    s, agents, book = books(tmp_path)
    line = s.prompts.adapting
    assert system_prompt(agents.get("general"), s).count(line) == 1
    assert line not in system_prompt(load_maker(s), s)


# --- through the server ------------------------------------------------------------------------------------------------


def test_a_proposal_from_a_conversation_shows_in_the_block_and_is_approved_and_undone_in_place(tmp_path):
    args = json.dumps({"name": "Entrevistas", "role": "Prepara entrevistas", "instructions": "Ayudas a preparar entrevistas.", "why": "Me lo has pedido.", "icon": "briefcase"})
    model = Model(tool_call("c1", "agent_make", args), "Te lo propongo.")
    with TestClient(create_app(server_settings(tmp_path), provider_of=lambda s, name: model)) as client:
        assert client.get("/adapting").json()["kinds"][0] == {"kind": "new_agent", "who": "propose", "base": "propose", "source": "default"}
        started = client.post("/runs", json={"message": "crea un agente que me ayude a preparar entrevistas", "history": []}).json()
        events = [json.loads(line[6:]) for line in client.get(f"/conversations/{started['conversation']}/events", params={"follow": False}).text.splitlines() if line.startswith("data: ")]
        card = next(e for e in events if e.get("type") == "card" and json.loads(e["text"]).get("kind") == "change")
        change = json.loads(card["text"])
        assert change["state"] == "proposed" and change["diff"]["added"] == ["Ayudas a preparar entrevistas."]
        block = client.get("/away", params={"lang": "es"}).json()["entries"]
        entry = next(e for e in block if e["source"] == Source.CHANGE.value)
        assert entry["status"] == "approval" and entry["title"] == "Agente nuevo: Entrevistas" and entry["line"] == "Me lo has pedido."
        assert entry["change"]["actions"] == ["approve", "decline"] and entry["opens"] == {"kind": "conversation", "id": started["conversation"]}
        approved = client.post(f"/changes/{change['id']}/approve", params={"lang": "es"}).json()
        assert approved["state"] == "applied" and approved["actions"] == ["undo"]
        assert any(a["id"] == "entrevistas" and a["hired"] for a in client.get("/agents").json())
        assert client.get("/agents/entrevistas").json()["icon"] == "briefcase"
        # Approved by the person: not news in the block.
        assert not [e for e in client.get("/away").json()["entries"] if e["source"] == "change"]
        assert client.post(f"/changes/{change['id']}/undo").json()["state"] == "undone"
        assert client.get("/agents/entrevistas").status_code == 404
        assert client.get("/history/agent:entrevistas").json()["versions"]


def test_a_change_made_by_itself_shows_in_the_block_with_undo(tmp_path):
    args = json.dumps({"name": "entrevistas", "description": "Preparar entrevistas.", "body": "Preguntas STAR.", "why": "Lo repites cada semana."})
    model = Model(tool_call("c1", "skill_write", args), "Hecho.")
    with TestClient(create_app(server_settings(tmp_path), provider_of=lambda s, name: model)) as client:
        assert client.post("/adapting", json={"kind": "new_skill", "who": "adapt"}).json()["who"] == "adapt"
        client.post("/runs", json={"message": "hola", "history": []})
        for _ in range(200):
            entries = [e for e in client.get("/away").json()["entries"] if e["source"] == "change"]
            if entries:
                break
            asyncio.run(asyncio.sleep(0.02))
        assert entries[0]["status"] == "done" and entries[0]["change"]["actions"] == ["undo"]
        assert next(s for s in client.get("/skills").json()["skills"] if s["name"] == "entrevistas")["agents"] == ["general"]
        client.post(f"/changes/{entries[0]['change']['id']}/undo")
        assert next(s for s in client.get("/skills").json()["skills"] if s["name"] == "entrevistas")["archived"]
        assert client.post("/changes/nope/approve").status_code == 404
        assert client.post("/history/skill:entrevistas/restore", json={"version": 99}).status_code == 404


def test_a_shipped_skill_reads_in_the_persons_language_and_an_unchanged_description_stays_the_shipped_one(tmp_path):
    settings = server_settings(tmp_path)
    shipped_description = load_skills(settings.skills_dir)["app-maker"].description
    with TestClient(create_app(settings)) as client:
        shipped = next(s for s in client.get("/skills").json()["skills"] if s["name"] == "app-maker")
        spanish = next(s for s in client.get("/skills?lang=es-ES").json()["skills"] if s["name"] == "app-maker")
        assert shipped["title"] == "App maker" and spanish["title"] == "Creador de apps"
        assert spanish["description"] != shipped["description"] and "apps y widgets" in spanish["description"]
        one = client.get("/skills/app-maker?lang=es").json()
        assert one["title"] == "Creador de apps" and one["description"] == spanish["description"]
        # Saved from the phone with only its guide changed: the agents keep the shipped description, in English.
        saved = client.post("/skills?lang=es", json={"name": "app-maker", "description": spanish["description"], "body": one["body"] + "\n\nMás."})
        assert saved.status_code == 200, saved.text
        assert skills_of(settings)["app-maker"].description == shipped_description
        assert client.get("/skills/app-maker?lang=es").json()["description"] == spanish["description"]
        # A description the person really wrote is theirs, in every language.
        client.post("/skills?lang=es", json={"name": "app-maker", "description": "Mis apps.", "body": one["body"]})
        assert client.get("/skills/app-maker?lang=en").json()["description"] == "Mis apps."
        assert client.get("/skills/app-maker?lang=es").json()["title"] == "Creador de apps"
        # Any other skill has no title of its own: the phone makes one of its name.
        client.post("/skills", json={"name": "entrevistas", "description": "Preparar entrevistas.", "body": "Preguntas."})
        assert client.get("/skills/entrevistas?lang=es").json()["title"] is None


def test_the_change_list_names_a_skill_change_in_the_persons_language(tmp_path):
    args = json.dumps({"name": "entrevistas", "description": "Preparar entrevistas.", "body": "Preguntas STAR.", "why": "Lo repites cada semana."})
    model = Model(tool_call("c1", "skill_write", args), "Hecho.")
    with TestClient(create_app(server_settings(tmp_path), provider_of=lambda s, name: model)) as client:
        client.post("/runs", json={"message": "hola", "history": []})
        for _ in range(200):
            changes = client.get("/changes?lang=es-ES").json()["changes"]
            if changes:
                break
            asyncio.run(asyncio.sleep(0.02))
        assert changes[0]["title"] == "Skill nueva: entrevistas"
        assert client.get(f"/changes/{changes[0]['id']}?lang=es").json()["title"] == "Skill nueva: entrevistas"
        assert [e["title"] for e in client.get("/away?lang=es-ES").json()["entries"] if e["source"] == "change"] == ["Skill nueva: entrevistas"]
