"""Where each line of a note came from and when it held (docs/plans/phase-1-memory.md, batch 1): every writer goes through
`MemoryBook.record`, a line that no longer holds is invalidated into the note's history rather than deleted, the learned
facts and the profile keep what they replace, an older memory folder is brought up to version 2 once, and with the
switches off everything is as before."""

import json
import os
from datetime import datetime, timedelta
from pathlib import Path
from urllib.parse import quote

import pytest
from fastapi.testclient import TestClient

from medra.harness.loop import run_tool
from medra.harness.manifest import AgentManifest, Grant, Permission
from medra.harness.runs import CURRENT, Runs, Scope
from medra.learning.facts import FactBook
from medra.memory.book import BACKUP, SOURCES, VERSION, MemoryBook, digest, plain
from medra.profile import Profile
from medra.providers.base import ToolCall
from medra.server import create_app
from medra.settings import Settings
from medra.tools.notes import notes_tools
from medra.tools.registry import CALLING, Calling

STUDY = "# Study\n- Studies in the evening\n- Likes 45 minute blocks\n"


def settings(tmp_path, **kw) -> Settings:
    s = Settings(apps_dir=tmp_path / "apps", notes_dir=tmp_path / "notes", agents_dir=tmp_path / "agents", conversations_dir=tmp_path / "conversations", profile_file=tmp_path / "profile.json", check_enabled=False, **kw)
    s.learning = s.learning.model_copy(update={"dir": tmp_path / "learning"})
    return s


def agent(agent_id: str) -> AgentManifest:
    return AgentManifest(id=agent_id, name=agent_id.title(), icon="bot", description="t", tools=["notes_add", "notes_invalidate"])


def tools(cfg: Settings, memory: MemoryBook | None = None):
    return {e.tool.name: e for e in notes_tools(cfg.notes_dir, cfg.max_note_bytes, memory=memory or MemoryBook.of(cfg))}


async def as_agent(cfg: Settings, agent_id: str, tool: str, args: dict, conversation: str | None = None):
    token = CALLING.set(Calling(agent(agent_id), conversation=conversation))
    try:
        return await tools(cfg)[tool].run(args)
    finally:
        CALLING.reset(token)


def origin_of(memory: MemoryBook, name: str, line: str) -> dict:
    note = memory.note(name)
    return note["origins"][note["lines"].index(line)]


# --- every writer, through `record` -----------------------------------------------------------------------------------


async def by_person(cfg, memory):
    memory.create("n", "other", "- first")
    memory.person_changes("n", "add", text="- the line")


async def by_agent_alone(cfg, memory):
    await as_agent(cfg, "planner", "notes_add", {"name": "n", "text": "- the line"})


async def by_agent_in_a_conversation(cfg, memory):
    await as_agent(cfg, "planner", "notes_add", {"name": "n", "text": "- the line"}, conversation="c1")


async def by_routine(cfg, memory):
    # A routine's turn runs in the routine's own conversation, as any turn does.
    await as_agent(cfg, "morning", "notes_add", {"name": "n", "text": "- the line"}, conversation="routine-morning")


async def by_adviser(cfg, memory):
    await as_agent(cfg, cfg.learning.adviser, "notes_add", {"name": "n", "text": "- the line"}, conversation="c2")


async def by_app(cfg, memory):
    # An agent in a conversation opened inside an app.
    await as_agent(cfg, "general", "notes_add", {"name": "n", "text": "- the line"}, conversation="c-in-agua")


async def by_learning(cfg, memory):
    facts = FactBook(cfg)
    facts.consolidate([{"id": "sleep.window", "kind": "sleep", "value": {"start": "23:30", "end": "07:10", "hours": 7.6}, "evidence": 5, "confidence": 0.8, "sources": {"screen": 5}}])
    name = facts.sync_note(memory, "en")
    memory.rename(name, "n")


async def by_outside_edit(cfg, memory):
    memory.create("n", "other", "- first")
    path = cfg.notes_dir / "n.md"
    path.write_text(path.read_text() + "- the line\n")


async def by_proposal(cfg, memory):
    # Batch 5's accepted proposals write through the same function.
    memory.create("n", "other", "")
    meta = memory.meta("n")
    memory.record(meta, "proposal", "- the line", id="p1")
    assert meta["lines"][plain("- the line")]["source"] == {"kind": "proposal", "id": "p1", "agent": None}
    return "skip-file"


WRITERS = [
    ("person", by_person, {"kind": "person", "id": None, "agent": None}),
    ("agent", by_agent_alone, {"kind": "agent", "id": None, "agent": "planner"}),
    ("conversation", by_agent_in_a_conversation, {"kind": "conversation", "id": "c1", "agent": "planner"}),
    ("routine", by_routine, {"kind": "conversation", "id": "routine-morning", "agent": "morning"}),
    ("adviser", by_adviser, {"kind": "conversation", "id": "c2", "agent": "adviser"}),
    ("app", by_app, {"kind": "conversation", "id": "c-in-agua", "agent": "general"}),
    ("learning", by_learning, {"kind": "signal", "id": "sleep.window", "agent": "learning"}),
    ("outside edit", by_outside_edit, {"kind": "outside", "id": None, "agent": None}),
    ("proposal", by_proposal, None),
]


@pytest.mark.anyio
@pytest.mark.parametrize("writer, write, source", WRITERS, ids=[w[0] for w in WRITERS])
async def test_every_writer_leaves_where_the_line_came_from(tmp_path, writer, write, source):
    cfg = settings(tmp_path)
    cfg.notes_dir.mkdir(parents=True)
    memory = MemoryBook.of(cfg)
    if await write(cfg, memory) == "skip-file":
        return
    note = memory.note("n")
    last = [line for line in note["lines"] if line.strip()][-1]
    record = note["origins"][note["lines"].index(last)]
    assert record["source"] == source, writer
    assert record["valid_from"] and record["valid_until"] is None
    assert memory.meta("n")["version"] == VERSION


def test_every_source_kind_is_one_the_table_names():
    assert set(SOURCES) == {"person", "agent", "conversation", "signal", "proposal", "outside"}
    memory = MemoryBook(Path("/nonexistent"))
    with pytest.raises(ValueError):
        memory.record({}, "gossip", "- a line")


@pytest.mark.anyio
async def test_a_turn_tells_the_tool_which_conversation_it_runs_in(tmp_path):
    cfg = settings(tmp_path)
    entry = tools(cfg)["notes_add"]
    planner = AgentManifest(id="planner", name="P", icon="bot", description="t", tools=["notes_add"], grants=[Grant(tool="notes_add", permission=Permission.ALLOW)])
    token = CURRENT.set(Scope(Runs(tmp_path / "conversations"), "c9", "r1"))
    try:
        await run_tool(planner, entry, ToolCall("1", "notes_add", json.dumps({"name": "n", "text": "- from c9"})), cfg)
    finally:
        CURRENT.reset(token)
    assert origin_of(MemoryBook.of(cfg), "n", "- from c9")["source"] == {"kind": "conversation", "id": "c9", "agent": "planner"}


# --- invalidating, not deleting ----------------------------------------------------------------------------------


@pytest.fixture
def world(tmp_path):
    cfg = settings(tmp_path)
    cfg.notes_dir.mkdir(parents=True)
    (cfg.notes_dir / "study.md").write_text(STUDY)
    return cfg, TestClient(create_app(cfg))


def url(name: str) -> str:
    return "/memory/notes/" + quote(name)


@pytest.mark.anyio
async def test_the_persons_delete_invalidates_and_restore_brings_the_line_back(world):
    cfg, client = world
    await as_agent(cfg, "planner", "notes_add", {"name": "study", "text": "- Exams in June"}, conversation="c1")
    note = client.get(url("study")).json()
    at = note["lines"].index("- Exams in June")
    note = client.post(url("study") + "/lines", json={"op": "delete", "at": at, "was": "- Exams in June"}).json()
    assert "- Exams in June" not in note["lines"]  # out of what agents read
    gone = note["history"][0]
    assert gone["line"] == "- Exams in June" and gone["valid_until"] and gone["by"]["kind"] == "person"
    assert gone["source"] == {"kind": "conversation", "id": "c1", "agent": "planner"}
    assert note["log"][0]["op"] == "delete" and note["log"][0]["invalidated"] is True
    # The person's edit still wins: the agent is not obeyed when it writes the line again.
    told = await as_agent(cfg, "planner", "notes_add", {"name": "study", "text": "- Exams in June"})
    assert "deleted" in told and "- Exams in June" not in MemoryBook.of(cfg).read("study")
    # Brought back: where it came from stays, and agents may write it again.
    note = client.post(url("study") + "/lines", json={"op": "restore", "text": "- Exams in June"}).json()
    assert note["lines"][-1] == "- Exams in June" and note["history"] == []
    assert note["origins"][-1]["source"] == {"kind": "conversation", "id": "c1", "agent": "planner"}
    assert MemoryBook.of(cfg).person_removed("study") == []
    assert client.post(url("study") + "/lines", json={"op": "restore", "text": "never there"}).status_code == 404


def test_the_person_invalidates_with_a_reason_and_an_edit_keeps_the_old_line(world):
    cfg, client = world
    note = client.post(url("study") + "/lines", json={"op": "invalidate", "at": 1, "was": "- Studies in the evening", "reason": "Now in the morning"}).json()
    assert note["history"][0]["reason"] == "Now in the morning" and note["lines"] == ["# Study", "- Likes 45 minute blocks"]
    note = client.post(url("study") + "/lines", json={"op": "edit", "at": 1, "text": "- Likes 30 minute blocks", "was": "- Likes 45 minute blocks"}).json()
    assert note["history"][0]["line"] == "- Likes 45 minute blocks" and note["history"][0]["reason"] == "edited"
    assert note["origins"][1]["source"]["kind"] == "person"
    assert client.post(url("study") + "/lines", json={"op": "invalidate", "at": 0, "reason": 3}).status_code == 400


@pytest.mark.anyio
async def test_an_agent_invalidates_a_line_and_it_stays_in_the_history(world):
    cfg, client = world
    told = await as_agent(cfg, "planner", "notes_invalidate", {"name": "study", "line": "studies in the evening.", "reason": "said mornings now"}, conversation="c3")
    assert "no longer holds" in told and told.facts["invalidated"] == "Studies in the evening"
    note = client.get(url("study")).json()
    assert note["lines"] == ["# Study", "- Likes 45 minute blocks"]
    gone = note["history"][0]
    assert gone["by"] == {"kind": "conversation", "id": "c3", "agent": "planner"} and gone["reason"] == "said mornings now"
    assert "not in the note" in await as_agent(cfg, "planner", "notes_invalidate", {"name": "study", "line": "nothing like it"})


def test_two_lines_with_the_same_words_share_one_record(world):
    cfg, _ = world
    memory = MemoryBook.of(cfg)
    memory.person_changes("study", "add", text="- likes 45 minute blocks.")
    memory.person_changes("study", "delete", 2)
    note = memory.note("study")
    assert note["origins"][2] is not None  # the other line with the same words still holds


def test_the_history_keeps_at_most_its_setting(tmp_path):
    cfg = settings(tmp_path, memory_history_max=2)
    memory = MemoryBook.of(cfg)
    memory.create("n", "other", "\n".join(f"- line {i}" for i in range(4)))
    for _ in range(4):
        memory.person_changes("n", "delete", 0)
    assert [h["line"] for h in memory.history("n")] == ["- line 3", "- line 2"]


# --- learned facts and preferences --------------------------------------------------------------------------------

SLEEP = {"id": "sleep.window", "kind": "sleep", "value": {"start": "23:30", "end": "07:10", "hours": 7.6}, "evidence": 5, "confidence": 0.8, "sources": {"screen": 5}}


def test_a_fact_seen_again_keeps_its_line_record_and_a_dropped_one_goes_to_history(tmp_path):
    cfg = settings(tmp_path)
    memory = MemoryBook.of(cfg)
    now = [datetime(2026, 10, 1, 12).astimezone()]
    facts = FactBook(cfg, lambda: now[0])
    facts.consolidate([SLEEP])
    name = facts.sync_note(memory, "en")
    first = memory.note(name)["origins"][0]
    now[0] += timedelta(days=1)
    facts.consolidate([{**SLEEP, "evidence": 6}])
    facts.sync_note(memory, "en")
    note = memory.note(name)
    assert note["origins"][0] == first and note["history"] == []  # the same fact, said with one more day
    now[0] += timedelta(days=cfg.learning.forget_after_days + 1)
    assert facts.consolidate([])["dropped"] == ["sleep.window"]
    facts.sync_note(memory, "en")
    assert memory.note(name)["history"][0]["source"]["id"] == "sleep.window"
    gone = facts.listing("en")["history"][0]
    assert gone["id"] == "sleep.window" and gone["reason"] == "not_seen" and gone["valid_until"] and gone["valid_from"]


def test_forgetting_a_fact_keeps_it_in_the_history(tmp_path):
    cfg = settings(tmp_path)
    facts = FactBook(cfg)
    facts.consolidate([SLEEP])
    facts.forget("sleep.window")
    listing = facts.listing("en")
    assert listing["facts"] == [] and "sleep.window" in listing["forgotten"]
    assert listing["history"][0]["reason"] == "forgotten"


def test_a_replaced_preference_stays_in_the_history(tmp_path):
    cfg = settings(tmp_path)
    profile = Profile(cfg)
    profile.set("name", "Jose")
    profile.set("name", "José")
    assert profile.row("name")["value"] == "José"
    kept = profile.history("name")
    assert [h["value"] for h in kept] == ["Jose"] and kept[0]["valid_until"]


# --- the migration ------------------------------------------------------------------------------------------------


def old_world(tmp_path):
    """A memory folder as version 1 left it: one note with a log, one without, one edited by hand since."""
    cfg = settings(tmp_path)
    notes, meta = cfg.notes_dir, cfg.notes_dir / ".memory"
    meta.mkdir(parents=True)
    (notes / "study.md").write_text("# Study\n- Exams in June\n- Likes tea\n")
    log = [
        {"at": "2026-10-01T10:00:00+02:00", "by": "agent", "op": "add", "line": 1, "text": "- Exams in May", "was": None, "agent": "planner"},
        {"at": "2026-10-02T10:00:00+02:00", "by": "person", "op": "edit", "line": 1, "text": "- Exams in June", "was": "- Exams in May"},
        {"at": "2026-10-03T10:00:00+02:00", "by": "agent", "op": "add", "line": 2, "text": "- Likes tea", "was": None, "agent": "planner"},
    ]
    (meta / "study.json").write_text(json.dumps({"group": "about", "log": log, "hash": digest((notes / "study.md").read_text())}))
    (notes / "loose.md").write_text("- Written by hand\n")
    stamp = datetime(2026, 9, 1, 9).timestamp()
    os.utime(notes / "loose.md", (stamp, stamp))
    return cfg


def test_an_older_note_takes_its_origins_from_its_log_or_from_outside(tmp_path):
    cfg = old_world(tmp_path)
    memory = MemoryBook.of(cfg)
    assert origin_of(memory, "study", "- Exams in June") == {"source": {"kind": "person", "id": None, "agent": None}, "valid_from": "2026-10-02T10:00:00+02:00", "valid_until": None}
    assert origin_of(memory, "study", "- Likes tea")["source"] == {"kind": "agent", "id": None, "agent": "planner"}
    loose = origin_of(memory, "loose", "- Written by hand")
    assert loose["source"]["kind"] == "outside" and loose["valid_from"].startswith("2026-09-01T09:00")
    assert memory.meta("study")["version"] == VERSION and memory.meta("study")["group"] == "about"


def test_the_pass_at_start_backs_up_and_leaves_every_note_as_it_was(tmp_path):
    cfg = old_world(tmp_path)
    before = {p.name: p.read_text() for p in cfg.notes_dir.glob("*.md")}
    TestClient(create_app(cfg))
    backup = cfg.notes_dir / ".memory" / BACKUP
    assert (backup / "study.json").is_file() and "version" not in json.loads((backup / "study.json").read_text())
    assert {p.name: p.read_text() for p in cfg.notes_dir.glob("*.md")} == before
    memory = MemoryBook.of(cfg)
    assert all(memory.meta(n).get("version") == VERSION for n in memory.names())
    assert memory.upgrade() == []  # once: nothing left to bring up


def test_an_edit_outside_medra_is_recorded_and_a_line_that_went_is_history(tmp_path):
    cfg = settings(tmp_path)
    memory = MemoryBook.of(cfg)
    memory.create("n", "other", "- a\n- b")
    (cfg.notes_dir / "n.md").write_text("- a\n- c\n")
    note = memory.note("n")
    assert note["origins"][1]["source"]["kind"] == "outside"
    assert note["history"][0]["plain"] == "b" and note["history"][0]["by"]["kind"] == "outside"


# --- with the switches off, as before -----------------------------------------------------------------------------


@pytest.mark.anyio
async def test_with_the_switches_off_nothing_new_is_kept(tmp_path):
    cfg = settings(tmp_path, memory_provenance=False, memory_invalidate=False)
    cfg.notes_dir.mkdir(parents=True)
    (cfg.notes_dir / "study.md").write_text(STUDY)
    client = TestClient(create_app(cfg))
    await as_agent(cfg, "planner", "notes_add", {"name": "study", "text": "- Exams in June"}, conversation="c1")
    note = client.post(url("study") + "/lines", json={"op": "delete", "at": 1, "was": "- Studies in the evening"}).json()
    meta = MemoryBook.of(cfg).meta("study")
    assert "version" not in meta and "lines" not in meta and "history" not in meta
    assert note["history"] == [] and set(note["origins"]) == {None} and note["log"][0]["op"] == "delete" and "invalidated" not in note["log"][0]
    assert not (cfg.notes_dir / ".memory" / BACKUP).exists()
    assert "notes_invalidate" not in tools(cfg)
    facts = FactBook(cfg)
    facts.consolidate([SLEEP])
    facts.forget("sleep.window")
    assert facts.listing("en")["history"] == []
    profile = Profile(cfg)
    profile.set("name", "Jose")
    profile.set("name", "José")
    assert profile.history() == []
