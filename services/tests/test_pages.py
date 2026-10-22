"""Pages opened by tapping something that carries @Open in an answer (medra/pages.py): written once from the screen they were
tapped in, streamed, kept as a child of their answer, found again by the same tap, and remembered by one line in the log."""

import json
import shutil
import time

import pytest
from fastapi.testclient import TestClient

from medra.harness.manifest import Effect
from medra.pages import page_id, read_only
from medra.server import create_app
from medra.settings import Settings
from medra.tools.registry import define

ANSWER = 'Con un día, quédate por el centro.\n\n```openui-lang\nroot = Reply([places])\nplaces = Carousel([{title: "Alfama", find: "Alfama Lisbon", action: @Open("Alfama", "Una ruta por Alfama", {city: "Lisboa"})}, {title: "Belém", find: "Belém Lisbon"}], "poster")\n```'
PAGE = '```openui-lang\nroot = Reply([h, r])\nh = Heading("Alfama")\nr = Row("Miradouro de Santa Luzia", @Open("Santa Luzia", "El mirador de Santa Luzia"))\n```'
INNER = '```openui-lang\nroot = Reply([h])\nh = Heading("Santa Luzia")\n```'


def settings(tmp_path, **kw) -> Settings:
    return Settings(apps_dir=tmp_path / "apps", notes_dir=tmp_path / "notes", agents_dir=tmp_path / "agents", conversations_dir=tmp_path / "conversations", check_enabled=False, run_ping_seconds=0.2, **kw)


class Scripted:
    """A model that writes its answers in order, in small pieces, and keeps what it was given."""

    def __init__(self, *answers: str):
        self.answers = list(answers)
        self.calls: list[list[dict]] = []
        self.tools: list[list[str]] = []
        self.models: list[str] = []

    async def stream(self, messages, *, model, temperature=None, tools=None):
        self.calls.append(list(messages))
        self.models.append(model)
        self.tools.append([t["function"]["name"] for t in tools or []])
        answer = self.answers.pop(0)
        for i in range(0, len(answer), 7):
            yield answer[i : i + 7]


def converse(client, message="qué ver en Lisboa en un día") -> str:
    conversation = client.post("/runs", json={"message": message}).json()["conversation"]
    end = time.monotonic() + 5
    while time.monotonic() < end:
        if client.get(f"/conversations/{conversation}").json()["running"] is False:
            return conversation
        time.sleep(0.02)
    raise AssertionError("the answer never ended")


def open_page(client, conversation, **body) -> list[dict]:
    payload = {"turn": 0, "title": "Alfama", "what": "Una ruta por Alfama", "context": {"city": "Lisboa"}, **body}
    with client.stream("POST", f"/conversations/{conversation}/pages", json=payload) as response:
        assert response.status_code == 200, response.read()
        return [json.loads(line[6:]) for line in response.iter_lines() if line.startswith("data: ")]


def log(client, conversation) -> list[dict]:
    with client.stream("GET", f"/conversations/{conversation}/events", params={"follow": "false"}) as response:
        return [json.loads(line[6:]) for line in response.iter_lines() if line.startswith("data: ")]


def test_a_tap_opens_a_page_written_from_the_screen_it_was_tapped_in_and_streams_it(tmp_path):
    model = Scripted(ANSWER, PAGE)
    with TestClient(create_app(settings(tmp_path), provider_of=lambda s, name: model, check=lambda t: [])) as client:
        conversation = converse(client)
        events = open_page(client, conversation)
        head = json.loads(events[0]["text"])
        assert events[0]["type"] == "page" and head["title"] == "Alfama" and head["cached"] is False
        # Followed while it is written, the deltas make the page; a page written before the stream was read comes whole.
        assert "".join(e["text"] for e in events if e["type"] == "delta") in (PAGE, "")
        assert events[-1] == {"type": "done", "text": PAGE}
        told = model.calls[1][-1]["content"]
        # The page writer reads the tap, what the thing carries, what the person asked and the screen it came from.
        assert '"Alfama"' in told and "Una ruta por Alfama" in told and '{"city": "Lisboa"}' in told
        assert "qué ver en Lisboa en un día" in told and 'Carousel([{title: "Alfama"' in told
        # It is not a message: the conversation's history has one exchange, and the log one quiet line under the answer.
        opened = [e for e in log(client, conversation) if e["type"] == "opened"]
        assert [json.loads(e["text"]) for e in opened] == [{"turn": 0, "page": head["id"], "title": "Alfama"}]
        assert sum(1 for e in log(client, conversation) if e["type"] == "message") == 1


def test_tapping_twice_costs_one_call_and_reopening_reads_the_kept_page(tmp_path):
    model = Scripted(ANSWER, PAGE)
    with TestClient(create_app(settings(tmp_path), provider_of=lambda s, name: model, check=lambda t: [])) as client:
        conversation = converse(client)
        first = open_page(client, conversation)
        again = open_page(client, conversation)
        pid = json.loads(first[0]["text"])["id"]
        assert json.loads(again[0]["text"])["cached"] is True and again[-1] == {"type": "done", "text": PAGE}
        assert len(model.calls) == 2  # the answer and the page, once
        with client.stream("GET", f"/conversations/{conversation}/pages/{pid}") as response:
            reread = [json.loads(line[6:]) for line in response.iter_lines() if line.startswith("data: ")]
        assert reread[-1] == {"type": "done", "text": PAGE}
        rows = client.get(f"/conversations/{conversation}/pages").json()["pages"]
        assert [(r["id"], r["turn"], r["parent"], r["state"]) for r in rows] == [(pid, 0, None, "done")]
        assert "text" not in rows[0]
        # The line under the answer is left once, not at every reopening.
        assert sum(1 for e in log(client, conversation) if e["type"] == "opened") == 1


def test_the_cache_is_keyed_by_where_it_was_tapped_and_what_it_asks():
    base = page_id(0, None, "Alfama", "Una ruta", {"city": "Lisboa"})
    assert base == page_id(0, None, " Alfama ", "Una ruta", {"city": "Lisboa"})
    assert len({base, page_id(1, None, "Alfama", "Una ruta", {"city": "Lisboa"}), page_id(0, "p1", "Alfama", "Una ruta", {"city": "Lisboa"}), page_id(0, None, "Alfama", "Otra cosa", {"city": "Lisboa"}), page_id(0, None, "Alfama", "Una ruta", None)}) == 5


def test_a_page_opened_inside_a_page_works_from_that_page_and_the_ones_before_it(tmp_path):
    model = Scripted(ANSWER, PAGE, INNER, '```openui-lang\nroot = Reply([])\n```')
    with TestClient(create_app(settings(tmp_path, page_context_depth=1), provider_of=lambda s, name: model, check=lambda t: [])) as client:
        conversation = converse(client)
        alfama = json.loads(open_page(client, conversation)[0]["text"])["id"]
        inner = open_page(client, conversation, parent=alfama, title="Santa Luzia", what="El mirador de Santa Luzia", context=None)
        assert inner[-1]["text"] == INNER
        told = model.calls[2][-1]["content"]
        assert 'Heading("Alfama")' in told  # the page it was tapped in is its screen
        luzia = json.loads(inner[0]["text"])["id"]
        # One deeper: with a depth of one, the page before it is read, and the answer's screen no longer is.
        open_page(client, conversation, parent=luzia, title="Horario", what="Cuándo ir")
        deeper = model.calls[3][-1]["content"]
        assert 'Heading("Santa Luzia")' in deeper and 'Heading("Alfama")' in deeper and "Carousel" not in deeper
        # Only a page opened from the answer leaves a line in the conversation.
        assert sum(1 for e in log(client, conversation) if e["type"] == "opened") == 1


def test_a_page_runs_as_the_page_role_with_only_tools_that_read(tmp_path):
    async def run(_):
        return "ok"

    tools = {
        "notes_read": define("notes_read", "Reading notes", "Reads notes", {}, Effect.READ, run),
        "notes_add": define("notes_add", "Writing a note", "Writes a note", {}, Effect.WRITE, run),
    }
    assert list(read_only(tools)) == ["notes_read"]
    model = Scripted(ANSWER, PAGE)
    s = settings(tmp_path)
    s.models["pages"] = s.models["default"].model_copy(update={"model": "page-writer"})
    with TestClient(create_app(s, provider_of=lambda s_, name: model, check=lambda t: [], tools=tools)) as client:
        assert client.post("/models/roles/page", json={"model": "pages"}).json()["model"] == "pages"
        assert any(r["id"] == "page" for r in client.get("/models").json()["roles"])
        conversation = converse(client)
        open_page(client, conversation)
    assert model.models[1] == "page-writer"
    # The page writer is offered no tool that writes, whatever the agent has.
    assert "notes_add" not in model.tools[1]


def test_a_tap_on_an_answer_still_being_written_or_a_missing_page_is_refused(tmp_path):
    model = Scripted(ANSWER)
    with TestClient(create_app(settings(tmp_path), provider_of=lambda s, name: model, check=lambda t: [])) as client:
        conversation = converse(client)
        assert client.post(f"/conversations/{conversation}/pages", json={"turn": 3, "title": "x", "what": "y"}).status_code == 409
        assert client.post(f"/conversations/{conversation}/pages", json={"turn": 0, "parent": "pmissing", "title": "x", "what": "y"}).status_code == 404
        assert client.post("/conversations/cnothing/pages", json={"turn": 0, "title": "x", "what": "y"}).status_code == 404
        assert client.get(f"/conversations/{conversation}/pages/pnothing").status_code == 404


def test_a_page_past_its_size_stops_and_says_it_failed_and_the_next_tap_writes_it_again(tmp_path):
    long = "```openui-lang\nroot = Reply([t])\nt = Text(\"" + "a" * 1200 + "\")\n```"
    model = Scripted(ANSWER, long, PAGE)
    with TestClient(create_app(settings(tmp_path, page_max_chars=1000), provider_of=lambda s, name: model, check=lambda t: [])) as client:
        conversation = converse(client)
        events = open_page(client, conversation)
        assert events[-1]["type"] == "error"
        assert open_page(client, conversation)[-1] == {"type": "done", "text": PAGE}


def test_pages_can_be_turned_off(tmp_path):
    with TestClient(create_app(settings(tmp_path, pages_enabled=False), provider_of=lambda s, name: Scripted(ANSWER), check=lambda t: [])) as client:
        conversation = converse(client)
        assert client.post(f"/conversations/{conversation}/pages", json={"turn": 0, "title": "x", "what": "y"}).status_code == 404


@pytest.mark.skipif(shutil.which("node") is None, reason="the reader needs Node")
def test_prefetch_writes_the_first_pages_a_page_can_open_before_they_are_tapped(tmp_path):
    model = Scripted(ANSWER, PAGE, INNER)
    s = settings(tmp_path, page_prefetch=1)
    s.check_enabled = True
    with TestClient(create_app(s, provider_of=lambda s_, name: model, check=lambda t: [])) as client:
        conversation = converse(client)
        alfama = json.loads(open_page(client, conversation)[0]["text"])["id"]
        end = time.monotonic() + 10
        while time.monotonic() < end and len(client.get(f"/conversations/{conversation}/pages").json()["pages"]) < 2:
            time.sleep(0.05)
        while time.monotonic() < end and any(r["state"] != "done" for r in client.get(f"/conversations/{conversation}/pages").json()["pages"]):
            time.sleep(0.05)
        inner = open_page(client, conversation, parent=alfama, title="Santa Luzia", what="El mirador de Santa Luzia", context=None)
        assert json.loads(inner[0]["text"])["cached"] is True and inner[-1]["text"] == INNER
        assert len(model.calls) == 3
