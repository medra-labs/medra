"""What Medra knows about the person: the notes by group, who used each one, its log, and the person's edit winning over
what an agent writes later (medra/memory, services/README.md "Memory")."""

import json
from urllib.parse import quote

import pytest
from fastapi.testclient import TestClient

from medra.harness.cards import card_of
from medra.harness.loop import system_prompt
from medra.harness.manifest import AgentManifest
from medra.memory.book import MemoryBook, plain
from medra.server import create_app
from medra.settings import Settings
from medra.tools.notes import notes_tools
from medra.tools.registry import CALLING, Calling

STUDY = "# Study\n- Studies in the evening, after 19:00\n- Likes 45 minute blocks\n- No reminders on weekends\n"


def settings(tmp_path, **kw) -> Settings:
    return Settings(apps_dir=tmp_path / "apps", notes_dir=tmp_path / "notes", agents_dir=tmp_path / "agents", conversations_dir=tmp_path / "conversations", check_enabled=False, **kw)


def agent(agent_id: str = "planner") -> AgentManifest:
    return AgentManifest(id=agent_id, name=agent_id.title(), icon="bot", description="t", tools=["notes_read", "notes_add"])


async def as_agent(agent_id: str, tool, args):
    """Runs a notes tool as [agent_id]'s turn does, so the memory knows who it was."""
    token = CALLING.set(Calling(agent(agent_id)))
    try:
        return await tool.run(args)
    finally:
        CALLING.reset(token)


def tools(cfg: Settings):
    return {e.tool.name: e for e in notes_tools(cfg.notes_dir, cfg.max_note_bytes, memory=MemoryBook.of(cfg))}


def url(name: str) -> str:
    return "/memory/notes/" + quote(name)


@pytest.fixture
def world(tmp_path):
    cfg = settings(tmp_path)
    cfg.notes_dir.mkdir(parents=True)
    (cfg.notes_dir / "study.md").write_text(STUDY)
    return cfg, TestClient(create_app(cfg)), tools(cfg)


@pytest.mark.anyio
async def test_the_listing_groups_notes_in_the_settings_order_and_says_who_used_each(world):
    cfg, client, notes = world
    await as_agent("study", notes["notes_add"], {"name": "Ana", "text": "- Sister, lives in Vigo", "group": "people"})
    await as_agent("planner", notes["notes_read"], {"name": "study"})
    listing = client.get("/memory?lang=es").json()
    assert [g["id"] for g in listing["groups"]] == ["about", "preferences", "people", "routines", "other"]
    assert [g["title"] for g in listing["groups"]][:3] == ["Sobre ti", "Preferencias", "Personas"]
    people = next(g for g in listing["groups"] if g["id"] == "people")["notes"]
    other = next(g for g in listing["groups"] if g["id"] == "other")["notes"]
    assert [n["name"] for n in people] == ["Ana"] and [n["name"] for n in other] == ["study"]
    assert people[0]["changed"]["by"] == "agent" and people[0]["changed"]["agent"]["id"] == "study"
    assert [u["id"] for u in other[0]["used_by"]] == ["planner"] and other[0]["first_line"] == "Study"
    # From an agent's card: only the notes it used.
    assert [n["name"] for g in client.get("/memory?agent=planner").json()["groups"] for n in g["notes"]] == ["study"]


def test_an_apps_data_is_not_memory(tmp_path):
    """An app keeps its data in its own store, not in a note. The note an older app kept, left in place after its data
    moved (app_migrated_notes = keep), is its data too, not memory, unless memory_show_app_notes."""
    from medra.apps.book import AppBook
    from medra.apps.migrate import migrate_all
    from tests.test_app_store import legacy

    cfg = settings(tmp_path, app_migrated_notes="keep", app_old_notes_delete=False)  # the one cleanup would delete it (test_old_app_notes)
    client = TestClient(create_app(cfg))
    made = client.post("/apps", json={"template": "tracker", "params": {"subject": "Agua", "unit": "vasos"}})
    assert made.status_code in (200, 201), made.text
    assert made.json()["note"] == "" and not any(n.startswith("App - ") for g in client.get("/memory").json()["groups"] for n in [x["name"] for x in g["notes"]])
    book = AppBook(cfg)
    legacy(book, "counter", [], "Leer")
    migrate_all(book)
    names = [n["name"] for g in TestClient(create_app(cfg)).get("/memory").json()["groups"] for n in g["notes"]]
    assert "App - Leer" not in names
    shown = TestClient(create_app(settings(tmp_path, app_migrated_notes="keep", app_old_notes_delete=False, memory_show_app_notes=True)))
    assert any(n["name"] == "App - Leer" for g in shown.get("/memory").json()["groups"] for n in g["notes"])


# Each change the person makes to a line: what is sent, the note after, and the log's newest entry.
CHANGES = [
    ("edit", {"op": "edit", "at": 1, "text": "- Studies in the morning, before 10:00", "was": "- Studies in the evening, after 19:00"}, "- Studies in the morning, before 10:00", "edit"),
    ("delete", {"op": "delete", "at": 3, "was": "- No reminders on weekends"}, None, "delete"),
    ("add at the end", {"op": "add", "text": "- Exams in January"}, "- Exams in January", "add"),
    ("add after the title", {"op": "add", "at": 1, "text": "- Prefers paper"}, "- Prefers paper", "add"),
]


@pytest.mark.parametrize("label,body,line,op", CHANGES, ids=[c[0] for c in CHANGES])
def test_the_person_changes_a_line_and_the_log_says_who_when_and_which(world, label, body, line, op):
    cfg, client, _ = world
    answer = client.post(url("study") + "/lines", json=body)
    assert answer.status_code == 200, answer.text
    note = answer.json()
    on_disk = (cfg.notes_dir / "study.md").read_text().splitlines()
    assert note["lines"] == on_disk
    if line is not None:
        assert line in on_disk
    else:
        assert body["was"] not in on_disk
    last = note["log"][0]
    assert last["by"] == "person" and last["op"] == op and last["at"]
    assert last["line"] == body.get("at", len(on_disk) - 1)
    assert last.get("was") == body.get("was")
    assert note["changed"]["by"] == "person"
    assert client.get(url("study") + "/log").json()[0] == last


@pytest.mark.anyio
@pytest.mark.parametrize("change", ["edit", "delete"])
async def test_the_persons_edit_wins_over_a_later_agent_write(world, change):
    cfg, client, notes = world
    old = "- Studies in the evening, after 19:00"
    body = {"op": "edit", "at": 1, "text": "- Studies in the morning, before 10:00", "was": old} if change == "edit" else {"op": "delete", "at": 1, "was": old}
    assert client.post(url("study") + "/lines", json=body).status_code == 200
    # An agent that still has the old line in mind writes it again, with a new fact beside it.
    told = await as_agent("planner", notes["notes_add"], {"name": "study", "text": "* studies in the Evening, after 19:00.\n- Exam on 12 January"})
    text = (cfg.notes_dir / "study.md").read_text()
    assert "evening" not in text.lower() and "- Exam on 12 January" in text
    assert "the person changed or deleted" in str(told) and ("morning" in str(told) if change == "edit" else "deleted it" in str(told))
    card = card_of("notes_add", {}, told)
    assert card["added"] == "Exam on 12 January" and text.splitlines()[card["at"]] == "- Exam on 12 January"
    # Only the old line: nothing is written and there is no card.
    again = await as_agent("planner", notes["notes_add"], {"name": "study", "text": old})
    assert card_of("notes_add", {}, again) is None and (cfg.notes_dir / "study.md").read_text() == text
    log = client.get(url("study") + "/log").json()
    assert log[0]["by"] == "agent" and log[0]["agent"]["id"] == "planner" and log[0]["text"] == "- Exam on 12 January"


@pytest.mark.anyio
async def test_a_line_the_person_writes_back_is_theirs_again(world):
    cfg, client, notes = world
    old = "- Likes 45 minute blocks"
    client.post(url("study") + "/lines", json={"op": "delete", "at": 2, "was": old})
    client.post(url("study") + "/lines", json={"op": "add", "text": old})
    client.post(url("study") + "/lines", json={"op": "delete", "at": 3, "was": old})
    assert "deleted it" in str(await as_agent("study", notes["notes_add"], {"name": "study", "text": old}))
    client.post(url("study") + "/lines", json={"op": "add", "text": "- likes 45 minute blocks"})
    told = await as_agent("study", notes["notes_add"], {"name": "study", "text": old})
    assert card_of("notes_add", {}, told) is not None


def test_a_line_that_changed_since_it_was_opened_is_a_conflict_with_the_note_as_it_is(world):
    cfg, client, _ = world
    (cfg.notes_dir / "study.md").write_text("# Study\n- Studies at night\n")
    answer = client.post(url("study") + "/lines", json={"op": "edit", "at": 1, "text": "- x", "was": "- Studies in the evening, after 19:00"})
    assert answer.status_code == 409
    assert answer.json()["detail"]["note"]["lines"] == ["# Study", "- Studies at night"]
    assert (cfg.notes_dir / "study.md").read_text() == "# Study\n- Studies at night\n"
    assert client.post(url("study") + "/lines", json={"op": "delete", "at": 9}).status_code == 409


def test_a_change_made_outside_medra_is_logged_once(world):
    cfg, client, _ = world
    client.post(url("study") + "/lines", json={"op": "add", "text": "- a"})
    (cfg.notes_dir / "study.md").write_text("# Study\nchanged by hand\n")
    log = client.get(url("study") + "/log").json()
    assert log[0]["by"] == "outside" and log[1]["by"] == "person"
    assert len(client.get(url("study") + "/log").json()) == len(log)


@pytest.mark.parametrize(
    "path,body,status",
    [
        ("/memory/notes/nope/lines", {"op": "add", "text": "x"}, 404),
        ("/memory/notes/study/lines", {"op": "edit", "at": 1, "text": "  "}, 400),
        ("/memory/notes/study/lines", {"op": "move", "at": 1}, 400),
        ("/memory/notes/study/lines", {"op": "edit", "at": "1", "text": "x"}, 400),
        ("/memory/notes", {"name": "../x"}, 400),
        ("/memory/notes", {"name": "study"}, 409),
        ("/memory/notes/study/group", {"group": "nowhere"}, 400),
    ],
)
def test_what_cannot_be_done_is_refused_and_changes_nothing(world, path, body, status):
    cfg, client, _ = world
    assert client.post(path, json=body).status_code == status
    assert (cfg.notes_dir / "study.md").read_text() == STUDY


def test_the_person_starts_a_note_and_moves_it(world):
    cfg, client, _ = world
    made = client.post("/memory/notes", json={"name": "Ana", "group": "people", "text": "- Sister"}).json()
    assert made["group"] == "people" and made["lines"] == ["- Sister"] and made["log"][0]["by"] == "person"
    assert client.post(url("Ana") + "/group", json={"group": "about"}).json()["group"] == "about"
    assert client.get(url("nope")).status_code == 404


@pytest.mark.anyio
async def test_a_new_note_from_an_agent_goes_in_its_group_and_the_card_opens_at_its_line(world):
    cfg, client, notes = world
    told = await as_agent("general", notes["notes_add"], {"name": "Coffee", "text": "- Oat milk, no sugar", "group": "preferences"})
    card = card_of("notes_add", {}, told)
    assert card == {"type": "card", "kind": "note", "name": "Coffee", "line": "Oat milk, no sugar", "made": True, "added": "Oat milk, no sugar", "at": 0}
    assert client.get(url("Coffee")).json()["group"] == "preferences"


def test_the_same_thing_is_compared_without_marks_case_or_a_closing_stop():
    assert plain("* Studies in the Evening.") == plain("- studies in the evening") == plain("1. studies  in the evening;")


def test_an_agent_that_can_write_notes_is_told_to_keep_only_what_helps():
    cfg = Settings(check_enabled=False)
    words = cfg.prompts.memory
    assert words in system_prompt(agent(), cfg)
    assert words not in system_prompt(AgentManifest(id="r", name="R", icon="bot", description="t", tools=["notes_read"]), cfg)


def test_the_meta_lives_beside_the_notes_unless_set(tmp_path):
    cfg = settings(tmp_path)
    assert MemoryBook.of(cfg).meta_dir == cfg.notes_dir / ".memory"
    assert MemoryBook.of(settings(tmp_path, memory_dir=tmp_path / "m")).meta_dir == tmp_path / "m"
    json.dumps(Settings().model_dump(mode="json"))
