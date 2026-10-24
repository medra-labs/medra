"""The home's "Mientras no estabas" block: one function orders every kind of source (what waits for approval, what failed,
what was done, what is worth knowing), entries clear once seen and stay listed as already seen, and work that waits for the
person's yes is never lost or ended silently: an answer that never came, or a restart, says so (wake/away.py)."""

import json
import time as clock
from datetime import datetime, timedelta

import pytest
from fastapi.testclient import TestClient

from medra.providers.arguments import tool_call
from medra.server import create_app
from medra.wake.away import ORDER, READERS, Source, Status, World, assemble, entry, place_entries, proposal_entries, words_in

from tests.test_wake import Model, server_settings

NOW = datetime(2026, 10, 22, 18, 30).astimezone()


def at(minutes_ago: int) -> str:
    return (NOW - timedelta(minutes=minutes_ago)).isoformat(timespec="seconds")


def make(source: Source, status: Status, minutes_ago: int) -> dict:
    face = {"agent": "general", "agent_name": "Medra", "agent_icon": "sparkles"}
    return entry(source, status, f"{status.value}-{minutes_ago}", "t", "l", at(minutes_ago), face, {"kind": "home", "id": None})


def test_every_kind_of_source_has_a_reader():
    assert set(READERS) == set(Source)


# Every kind of source with every status it can give, each at its own age, and whether the person has seen it.
TABLE = [(source, status, age, seen) for i, source in enumerate(Source) for j, status in enumerate(Status) for age, seen in ((i * 10 + j, False), (100 + i * 10 + j, True))]


def test_one_function_orders_every_kind_approval_then_failed_then_done_then_info_newest_first():
    entries = [make(source, status, age) | {"seen": seen, "source": source.value, "id": f"{source.value}:{status.value}:{age}"} for source, status, age, seen in TABLE]
    shown = assemble(entries, lambda e: e["seen"], limit=len(entries))
    # What was seen leaves the block, except what still waits for approval: it stays until it is answered.
    assert all(not e["seen"] or e["status"] == "approval" for e in shown)
    assert {e["id"] for e in shown} == {e["id"] for e in entries if not e["seen"] or e["status"] == "approval"}
    statuses = [e["status"] for e in shown]
    assert statuses == sorted(statuses, key=lambda s: ORDER.index(Status(s)))
    for status in Status:
        times = [e["at"] for e in shown if e["status"] == status.value]
        assert times == sorted(times, reverse=True)
    # Every kind reaches the block in every status it can have.
    assert {(e["source"], e["status"]) for e in shown} == {(s.value, t.value) for s in Source for t in Status}


@pytest.mark.parametrize("limit", [0, 1, 3])
def test_the_limit_keeps_the_ones_that_need_the_person(limit):
    entries = [make(Source.APP, Status.INFO, 1), make(Source.ROUTINE, Status.DONE, 2), make(Source.RUN, Status.FAILED, 3), make(Source.ROUTINE, Status.APPROVAL, 50)]
    shown = assemble(entries, lambda e: False, limit)
    assert [e["status"] for e in shown] == ["approval", "failed", "done", "info"][:limit]


def test_the_same_entry_twice_shows_once():
    one = make(Source.NOTE, Status.INFO, 1)
    assert len(assemble([one, dict(one)], lambda e: False, 10)) == 1


# --- through the server ------------------------------------------------------------------------------------------------


def wait_away(client, predicate, seconds: float = 5, lang: str = "es"):
    end = clock.monotonic() + seconds
    while clock.monotonic() < end:
        found = client.get("/away", params={"lang": lang}).json()
        if predicate(found):
            return found
        clock.sleep(0.02)
    raise AssertionError(client.get("/away", params={"lang": lang}).json())


def test_a_routine_that_waits_for_a_yes_comes_first_and_is_answered_in_place(tmp_path):
    model = Model(tool_call("c1", "notes_add", '{"name": "Compra", "text": "pan"}'), "Apunté pan en la compra.")
    with TestClient(create_app(server_settings(tmp_path), provider_of=lambda s, name: model)) as client:
        routine = client.post("/agents/general/routines", json={"name": "Compra", "prompt": "Apunta pan.", "schedule": {"kind": "day", "at": "08:00"}}).json()
        client.post(f"/agents/general/routines/{routine['id']}/wake")
        block = wait_away(client, lambda b: b["entries"] and b["entries"][0]["status"] == "approval")
        [first] = block["entries"]
        assert first["source"] == "routine" and first["title"] == "Compra" and first["agent_name"] == "Medra"
        assert first["ask"]["in_place"] is True and first["ask"]["id"].startswith("ask_") and first["line"].startswith("Espera tu sí")
        assert first["opens"] == {"kind": "conversation", "id": routine["conversation"]}
        # Seeing it does not clear it: it waits for an answer.
        client.post("/away/seen", json={"ids": [first["id"]]})
        assert client.get("/away").json()["entries"][0]["id"] == first["id"]
        assert client.post("/approve", json={"id": first["ask"]["id"], "allow": True}).json() == {"accepted": True}
        block = wait_away(client, lambda b: b["entries"] and b["entries"][0]["status"] == "done")
        assert block["entries"][0]["line"] == "Apunté pan en la compra."
        # Seen now, it leaves the block and stays listed as already seen.
        client.post("/away/seen", json={"ids": [block["entries"][0]["id"]]})
        after = client.get("/away").json()
        assert all(e["source"] != "routine" for e in after["entries"]) and after["earlier"][0]["id"] == block["entries"][0]["id"]


def test_a_yes_nobody_gave_in_time_is_not_a_no_and_the_block_says_it_waited(tmp_path):
    model = Model(tool_call("c1", "notes_add", '{"name": "Compra", "text": "pan"}'), "No pude apuntarlo: esperaba tu sí.")
    settings = server_settings(tmp_path, run_approval_seconds=0.3)
    with TestClient(create_app(settings, provider_of=lambda s, name: model)) as client:
        routine = client.post("/agents/general/routines", json={"name": "Compra", "prompt": "Apunta pan.", "schedule": {"kind": "day", "at": "08:00"}}).json()
        client.post(f"/agents/general/routines/{routine['id']}/wake")
        block = wait_away(client, lambda b: b["entries"] and b["entries"][0]["status"] == "failed")
        assert block["entries"][0]["line"].startswith("Esperó tu sí") and block["entries"][0]["retry"] == {"agent": "general", "routine": routine["id"]}
        # The model was told nobody was there, not that the person refused.
        told = [m["content"] for m in model.seen[1] if m.get("role") == "tool"]
        assert any("Nobody answered" in t for t in told) and not any("chose not to allow" in t for t in told)
        with client.stream("GET", f"/conversations/{routine['conversation']}/events", params={"follow": "false"}) as response:
            events = [json.loads(line[6:]) for line in response.iter_lines() if line.startswith("data: ")]
        answered = [json.loads(e["text"]) for e in events if e["type"] == "answered"]
        assert answered == [{"id": answered[0]["id"], "allow": False, "expired": "expired"}]


def write_log(folder, conversation: str, events: list[dict]) -> None:
    (folder / conversation).mkdir(parents=True, exist_ok=True)
    (folder / conversation / "events.jsonl").write_text("".join(json.dumps({"seq": i + 1, **e}) + "\n" for i, e in enumerate(events)))


def test_a_restart_closes_what_waited_and_the_block_shows_it_failed_and_why(tmp_path):
    now = datetime.now().astimezone().isoformat(timespec="seconds")
    write_log(tmp_path / "conversations", "c1", [
        {"type": "message", "text": "Manda el mensaje al grupo", "run": "r1", "at": now},
        {"type": "ask", "text": json.dumps({"id": "ask_1", "title": "¿Envío el mensaje?", "detail": "Al grupo"}), "run": "r1", "at": now},
    ])
    with TestClient(create_app(server_settings(tmp_path), provider_of=lambda s, name: Model())) as client:
        with client.stream("GET", "/conversations/c1/events", params={"follow": "false"}) as response:
            events = [json.loads(line[6:]) for line in response.iter_lines() if line.startswith("data: ")]
        assert [e["type"] for e in events] == ["message", "ask", "answered", "error"]
        assert json.loads(events[2]["text"]) == {"id": "ask_1", "allow": False, "expired": "restart"}
        assert events[3]["cause"] == "interrupted"
        [failed] = client.get("/away", params={"lang": "es"}).json()["entries"]
        assert failed["source"] == "run" and failed["status"] == "failed" and "reinició" in failed["line"]
        assert failed["opens"] == {"kind": "conversation", "id": "c1"}
    # A second start finds nothing more to close.
    with TestClient(create_app(server_settings(tmp_path), provider_of=lambda s, name: Model())) as client:
        with client.stream("GET", "/conversations/c1/events", params={"follow": "false"}) as response:
            assert sum(1 for line in response.iter_lines() if line.startswith("data: ")) == 4


def read_events(client, conversation: str) -> list[dict]:
    with client.stream("GET", f"/conversations/{conversation}/events", params={"follow": "false"}) as response:
        return [json.loads(line[6:]) for line in response.iter_lines() if line.startswith("data: ")]


def wait_events(client, conversation: str, predicate, seconds: float = 5) -> list[dict]:
    end = clock.monotonic() + seconds
    while clock.monotonic() < end:
        events = read_events(client, conversation)
        if predicate(events):
            return events
        clock.sleep(0.02)
    raise AssertionError(read_events(client, conversation))


@pytest.mark.parametrize("routine", [False, True])
def test_a_yes_that_waited_through_a_restart_still_waits_and_the_run_goes_on_with_it(tmp_path, routine):
    first = Model(tool_call("c1", "notes_add", '{"name": "Compra", "text": "pan"}'))
    with TestClient(create_app(server_settings(tmp_path), provider_of=lambda s, name: first)) as client:
        if routine:
            made = client.post("/agents/general/routines", json={"name": "Compra", "prompt": "Apunta pan.", "schedule": {"kind": "day", "at": "08:00"}}).json()
            client.post(f"/agents/general/routines/{made['id']}/wake")
            conversation = made["conversation"]
        else:
            conversation = client.post("/runs", json={"message": "Apunta pan en la compra", "locale": "es"}).json()["conversation"]
        asked = wait_events(client, conversation, lambda es: any(e["type"] == "ask" for e in es))
        question = json.loads(next(e for e in asked if e["type"] == "ask")["text"])["id"]
    # The server stopped (a deploy) while the run waited: nothing in its log says it ended.
    log = [json.loads(line) for line in (tmp_path / "conversations" / conversation / "events.jsonl").read_text().splitlines()]
    assert not any(e["type"] in ("answered", "done", "error", "stopped") for e in log)
    after = Model("Apunté pan en la compra.")
    with TestClient(create_app(server_settings(tmp_path), provider_of=lambda s, name: after)) as client:
        events = read_events(client, conversation)
        assert [e["type"] for e in events if e["type"] in ("ask", "answered", "error", "stopped")] == ["ask"]
        # The same question, under the same id, is still the one waiting: the home's block, the card and the notification answer it.
        [waiting] = [e for e in client.get("/away", params={"lang": "es"}).json()["entries"] if e["status"] == "approval"]
        assert waiting["ask"]["id"] == question
        assert client.post("/approve", json={"id": question, "allow": True}).json() == {"accepted": True}
        done = wait_events(client, conversation, lambda es: any(e["type"] == "done" for e in es))
        assert done[-1]["text"] == "Apunté pan en la compra." and {e["run"] for e in done if e["type"] in ("ask", "answered", "done")} == {done[0]["run"]}
        assert json.loads(next(e for e in done if e["type"] == "answered")["text"]) == {"id": question, "allow": True}
        # The call ran once, with the yes, and the model went on from its result.
        assert "pan" in (tmp_path / "notes" / "Compra.md").read_text()
        assert any(m.get("role") == "tool" for m in after.seen[0])
        assert not (tmp_path / "conversations" / conversation / "pending.json").exists()


def test_a_run_that_was_working_through_a_restart_says_it_stopped_and_can_be_tried_again(tmp_path):
    now = datetime.now().astimezone().isoformat(timespec="seconds")
    write_log(tmp_path / "conversations", "c3", [
        {"type": "message", "text": "Hazme una app de agua", "run": "r1", "at": now},
        {"type": "status", "text": "Haciendo la app", "run": "r1", "at": now},
    ])
    with TestClient(create_app(server_settings(tmp_path), provider_of=lambda s, name: Model())) as client:
        events = read_events(client, "c3")
        assert events[-1]["type"] == "error" and events[-1]["cause"] == "interrupted"
        [failed] = client.get("/away", params={"lang": "es"}).json()["entries"]
        assert failed["status"] == "failed" and "reinició" in failed["line"]


def test_delegated_work_apps_and_notes_are_gathered_and_clear_once_the_conversation_is_opened(tmp_path):
    now = datetime.now().astimezone()
    t = [(now - timedelta(minutes=10 - i)).isoformat(timespec="seconds") for i in range(8)]
    write_log(tmp_path / "conversations", "c2", [
        {"type": "message", "text": "Organízame la semana", "run": "r1", "at": t[0]},
        {"type": "work_start", "text": json.dumps({"agent": "planner", "name": "Planner", "icon": "calendar-clock", "by": "general", "title": "Semana organizada"}), "run": "k1", "parent": "r1", "at": t[1]},
        {"type": "work_end", "text": json.dumps({"agent": "planner", "ok": True, "said": "Hecho"}), "run": "k1", "parent": "r1", "at": t[2]},
        {"type": "app", "text": json.dumps({"action": "made", "id": "agua", "name": "Agua", "icon": "glass-water"}), "run": "r1", "at": t[3]},
        {"type": "app", "text": json.dumps({"action": "logged", "id": "agua", "name": "Agua"}), "run": "r1", "at": t[4]},
        {"type": "card", "text": json.dumps({"type": "card", "kind": "note", "name": "Semana", "line": "Lunes: gimnasio", "made": False, "added": "Martes libre"}), "run": "r1", "at": t[5]},
        {"type": "done", "text": "Listo.", "run": "r1", "at": t[6]},
        # From before events said when: never news.
        {"type": "app", "text": json.dumps({"action": "made", "id": "old", "name": "Vieja"}), "run": "r1"},
    ])
    with TestClient(create_app(server_settings(tmp_path), provider_of=lambda s, name: Model())) as client:
        block = client.get("/away", params={"lang": "es"}).json()
        kinds = [(e["source"], e["status"]) for e in block["entries"]]
        assert kinds == [("delegated", "done"), ("note", "info"), ("app", "info")]
        delegated, note, app = block["entries"]
        assert delegated["line"] == "Planner terminó: Semana organizada" and delegated["agent_name"] == "Planner"
        assert delegated["opens"] == {"kind": "conversation", "id": "c2", "seq": 3}
        assert app["line"] == "Hizo la app Agua" and app["opens"] == {"kind": "app", "id": "agua"}
        assert note["line"] == "Guardó en Semana: Martes libre" and note["opens"]["kind"] == "note"
        # Opening the conversation sees everything that happened there until now.
        assert client.post("/away/seen", json={"conversation": "c2"}).json() == {"ok": True}
        after = client.get("/away").json()
        assert after["entries"] == [] and len(after["earlier"]) == 3
        assert client.post("/away/seen", json={"ids": "x"}).status_code == 400


def test_a_turn_the_person_started_that_waits_for_their_yes_is_in_the_block(tmp_path):
    model = Model(tool_call("c1", "notes_add", '{"name": "Compra", "text": "pan"}'), "Hecho.")
    with TestClient(create_app(server_settings(tmp_path), provider_of=lambda s, name: model)) as client:
        started = client.post("/runs", json={"message": "apunta pan"}).json()
        block = wait_away(client, lambda b: bool(b["entries"]))
        [waiting] = block["entries"]
        assert waiting["source"] == "run" and waiting["status"] == "approval" and waiting["ask"]["in_place"]
        assert waiting["opens"] == {"kind": "conversation", "id": started["conversation"]}
        client.post("/approve", json={"id": waiting["ask"]["id"], "allow": False})
        # Answered and ended well: a turn they started is not news once it is done.
        wait_away(client, lambda b: b["entries"] == [])


def test_the_kinds_of_source_are_a_setting(tmp_path):
    now = datetime.now().astimezone().isoformat(timespec="seconds")
    write_log(tmp_path / "conversations", "c3", [
        {"type": "message", "text": "x", "run": "r1", "at": now},
        {"type": "app", "text": json.dumps({"action": "changed", "id": "agua", "name": "Agua"}), "run": "r1", "at": now},
        {"type": "done", "text": "ok", "run": "r1", "at": now},
    ])
    settings = server_settings(tmp_path)
    settings.away.sources = ["routine", "run"]
    with TestClient(create_app(settings, provider_of=lambda s, name: Model())) as client:
        assert client.get("/away").json()["entries"] == []


class Waiting:
    """The proposals for the person's notes, as memory/proposals.NoteProposals lists the ones waiting: newest first."""

    def __init__(self, rows: list[dict]):
        self.rows = rows

    def listing(self) -> list[dict]:
        return self.rows


class NoAgents:
    def get(self, agent: str):
        return None


class Clock:
    def now(self) -> datetime:
        return NOW


def proposals_world(tmp_path, rows: list[dict], language: str = "es") -> World:
    settings = server_settings(tmp_path)
    return World(settings, Clock(), None, None, NoAgents(), lambda c: None, words_in(settings, language), proposals=Waiting(rows))  # type: ignore[arg-type]


def test_waiting_note_proposals_are_one_quiet_count_that_opens_what_medra_knows(tmp_path):
    assert proposal_entries(proposals_world(tmp_path, [])) == []
    rows = [{"id": "p2", "made": at(5)}, {"id": "p1", "made": at(50)}]
    [one] = proposal_entries(proposals_world(tmp_path, rows))
    assert one["status"] == Status.INFO and one["source"] == Source.PROPOSAL
    assert one["opens"] == {"kind": "known", "id": "proposals"} and one["count"] == 2
    assert one["line"] == "2 cambios esperan tu respuesta" and one["at"] == at(5)
    # A new proposal is news again after the count was seen: the newest one names the entry.
    [newer] = proposal_entries(proposals_world(tmp_path, [{"id": "p3", "made": at(1)}, *rows]))
    assert newer["id"] != one["id"] and newer["count"] == 3
    [single] = proposal_entries(proposals_world(tmp_path, rows[:1], "en"))
    assert single["line"] == "1 change waits for your answer"


class Known:
    """The person's places as memory/view.MemoryView lists them, each saying whether Medra asks about it now."""

    def __init__(self, items: list[dict]):
        self.rows = items

    def items(self, kind: str, lang: str | None = None) -> list[dict]:
        assert kind == "place"
        return self.rows


def place(pid: str, asking: bool, minutes_ago: int) -> dict:
    return {"id": f"{pid}.0", "valid_from": at(minutes_ago), "context": {"asking": asking}}


def test_places_waiting_for_a_name_are_one_quiet_count_that_opens_what_medra_knows(tmp_path):
    def world(items: list[dict], language: str = "es") -> World:
        settings = server_settings(tmp_path)
        return World(settings, Clock(), None, None, NoAgents(), lambda c: None, words_in(settings, language), known=Known(items))  # type: ignore[arg-type]

    # Only what Medra asks about now counts: a named place, or a question held for the weekly review, does not.
    assert place_entries(world([place("p1", False, 5)])) == []
    [one] = place_entries(world([place("p1", True, 50), place("p2", True, 5), place("p3", False, 1)]))
    assert one["status"] == Status.INFO and one["source"] == Source.PLACE and one["count"] == 2
    assert one["opens"] == {"kind": "known", "id": "places"} and one["title"] == "Lugares"
    assert one["line"] == "2 sitios esperan un nombre" and one["at"] == at(5)
    # A new question is news again after the count was seen.
    [newer] = place_entries(world([place("p1", True, 50), place("p4", True, 2)]))
    assert newer["id"] != one["id"]
    [single] = place_entries(world([place("p1", True, 50)], "en"))
    assert single["line"] == "1 place waits for a name"
