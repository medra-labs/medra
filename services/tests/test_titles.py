"""Conversation titles: a small model names a conversation from its first message in the background, the first words
stand in when it fails, an app made gives a generated title a better one, and a name the person gives is never replaced."""

import asyncio
import json
import os
import threading
import time

import pytest
from fastapi.testclient import TestClient

from medra.harness.titles import RANK, Source, first_words, may_replace, tidy
from medra.server import create_app
from medra.settings import Settings

TITLER = "You name conversations"


def settings(tmp_path, **kw) -> Settings:
    values = {"title_enabled": True, "title_timeout_seconds": 2, **kw}
    return Settings(
        apps_dir=tmp_path / "apps",
        notes_dir=tmp_path / "notes",
        agents_dir=tmp_path / "agents",
        conversations_dir=tmp_path / "conversations",
        check_enabled=False,
        run_ping_seconds=0.2,
        **values,
    )


class Scripted:
    """A provider that answers the titler with [title] (an exception raises, None never ends in time) and every turn with
    [answer]. [release] holds the title until the test sets it."""

    def __init__(self, title, answer="Hecho."):
        self.title = title
        self.answer = answer
        self.release = threading.Event()
        self.release.set()
        self.titled: list[list[dict]] = []

    async def stream(self, messages, *, model, temperature=None, tools=None):
        if TITLER in (messages[0].get("content") or ""):
            self.titled.append(messages)
            while not self.release.is_set():
                await asyncio.sleep(0.01)
            if isinstance(self.title, Exception):
                raise self.title
            if self.title is None:
                await asyncio.sleep(60)
            for i in range(0, len(self.title), 5):
                yield self.title[i : i + 5]
            return
        yield self.answer


def read(client, conversation, after=0, follow=False) -> list[dict]:
    with client.stream("GET", f"/conversations/{conversation}/events", params={"after": after, "follow": str(follow).lower()}) as response:
        return [json.loads(line[6:]) for line in response.iter_lines() if line.startswith("data: ")]


def titled(client, conversation, seconds=5.0) -> dict:
    end = time.monotonic() + seconds
    while time.monotonic() < end:
        if any(e["type"] == "title" for e in read(client, conversation)):
            return client.get(f"/conversations/{conversation}").json()
        time.sleep(0.02)
    raise AssertionError("no title came")


def app_event(name: str, action: str = "made") -> str:
    return json.dumps({"type": "app", "action": action, "id": "a1", "name": name, "icon": "droplet"})


# Every case of the table: the first message, what the titler answers, what happens next, and the title that stays.
CASES = [
    pytest.param("¿Me ayudas a planear los entrenos de la semana?", "Plan de entrenamiento semanal.", [], ("Plan de entrenamiento semanal", "model"), id="first-message"),
    pytest.param("¿Qué tiempo hará en Lisboa este finde?", RuntimeError("provider down"), [], ("Qué tiempo hará en Lisboa", "fallback"), id="model-fails-first-words"),
    pytest.param("¿Qué tiempo hará en Lisboa este finde?", None, [], ("Qué tiempo hará en Lisboa", "fallback"), id="model-too-slow-first-words"),
    pytest.param("hola", "Saludo", [], ("Saludo", "model"), id="short-prompt"),
    pytest.param("entrenos", "Plan de entrenos de 3 días", [], ("Plan de entrenos", "model"), id="cut-title-drops-hanging-words"),
    pytest.param("hola", RuntimeError("down"), [], ("Hola", "fallback"), id="short-prompt-fallback"),
    pytest.param("palabra " * 2000, "Una lista muy larga de palabras repetidas sin fin", [], ("Una lista muy larga", "model"), id="long-prompt-cut-to-max-words"),
    pytest.param("palabra " * 2000, RuntimeError("down"), [], ("Palabra palabra palabra palabra palabra", "fallback"), id="long-prompt-fallback"),
    pytest.param("🎉🎂 ¡¡fiesta sorpresa para Ana!! 🎈", '"Fiesta sorpresa 🎉".', [], ("Fiesta sorpresa", "model"), id="emoji-and-quotes-taken-out"),
    pytest.param("🎉🎂 ¡¡fiesta sorpresa para Ana!! 🎈", RuntimeError("down"), [], ("Fiesta sorpresa para Ana", "fallback"), id="emoji-prompt-fallback"),
    pytest.param("Title test", "Title: Weather in Lisbon", [], ("Weather in Lisbon", "model"), id="prefix-taken-out"),
    pytest.param("quiero apuntar el agua", "Seguimiento del agua", [("app", app_event("Agua"))], ("Agua", "app"), id="app-made-replaces-generated"),
    pytest.param("quiero apuntar el agua", RuntimeError("down"), [("app", app_event("Agua"))], ("Agua", "app"), id="app-made-replaces-fallback"),
    pytest.param("quiero apuntar el agua", "Seguimiento del agua", [("app", app_event("Agua", "changed"))], ("Seguimiento del agua", "model"), id="app-changed-keeps-title"),
    pytest.param("quiero apuntar el agua", "Seguimiento del agua", [("rename", "Mi agua"), ("app", app_event("Agua"))], ("Mi agua", "person"), id="person-name-never-replaced"),
    pytest.param("dos apps", "Dos apps", [("app", app_event("Agua")), ("app", app_event("Pasos"))], ("Agua", "app"), id="second-app-does-not-rename"),
    pytest.param("plan", "Un plan", [("plan_approved", json.dumps({"subject": "Rutina de lectura"}))], ("Rutina de lectura", "plan"), id="plan-approved-replaces-generated"),
]


@pytest.mark.parametrize(("message", "title", "then", "expected"), CASES)
def test_titles_over_the_table(tmp_path, message, title, then, expected):
    provider = Scripted(title)
    with TestClient(create_app(settings(tmp_path), provider_of=lambda s, name: provider)) as client:
        conversation = client.post("/runs", json={"message": message}).json()["conversation"]
        titled(client, conversation)
        for kind, value in then:
            if kind == "rename":
                assert client.post(f"/conversations/{conversation}/title", json={"title": value}).status_code == 200
            else:
                client.portal.call(client.app.state.runs.append, conversation, kind, value)
        time.sleep(0.2)
        got = client.get(f"/conversations/{conversation}").json()
        assert (got["title"], got["by"]) == expected
        # The list serves the same title, and the log holds it for a phone that follows the conversation.
        listed = client.get("/conversations").json()["conversations"]
        assert [(c["id"], c["title"], c["by"]) for c in listed] == [(conversation, *expected)]
        last_title = [json.loads(e["text"]) for e in read(client, conversation) if e["type"] == "title"][-1]
        assert (last_title["title"], last_title["by"]) == expected


def test_the_list_says_whose_each_conversation_is_so_any_phone_can_show_it(tmp_path):
    provider = Scripted("Lista de la compra")
    with TestClient(create_app(settings(tmp_path), provider_of=lambda s, name: provider)) as client:
        conversation = client.post("/runs", json={"message": "apúntame la compra", "agent": "general"}).json()["conversation"]
        titled(client, conversation)
        # A log from before messages said whose they were has no agent, and the phone keeps its own.
        client.portal.call(client.app.state.runs.append, "old", "message", "hola")
        rows = {r["id"]: r for r in client.get("/conversations").json()["conversations"]}
        assert rows[conversation]["agent"] == "general"
        assert "agent" not in rows["old"]


def test_the_answer_never_waits_for_the_title_and_a_follower_gets_it(tmp_path):
    provider = Scripted("Lista de la compra")
    provider.release.clear()
    with TestClient(create_app(settings(tmp_path), provider_of=lambda s, name: provider)) as client:
        conversation = client.post("/runs", json={"message": "apúntame la compra"}).json()["conversation"]
        end = time.monotonic() + 5
        while not any(e["type"] == "done" for e in read(client, conversation)) and time.monotonic() < end:
            time.sleep(0.02)
        # The turn is done while the titler still works.
        assert [e["type"] for e in read(client, conversation)][-1] == "done"
        assert client.get(f"/conversations/{conversation}").json()["by"] == "fallback"

        def release():
            time.sleep(0.3)
            provider.release.set()

        threading.Thread(target=release).start()
        # A phone that follows the log keeps reading until the title is written, and then the stream ends.
        events = read(client, conversation, after=0, follow=True)
        assert [e["type"] for e in events if e["type"] != "ping"][-2:] == ["done", "title"]
        assert json.loads(events[-1]["text"]) == {"title": "Lista de la compra", "by": "model"}


def test_a_rename_while_the_titler_works_wins(tmp_path):
    provider = Scripted("Un título generado")
    provider.release.clear()
    with TestClient(create_app(settings(tmp_path), provider_of=lambda s, name: provider)) as client:
        conversation = client.post("/runs", json={"message": "algo"}).json()["conversation"]
        renamed = client.post(f"/conversations/{conversation}/title", json={"title": "  Mi   conversación  "})
        assert renamed.json() == {"id": conversation, "title": "Mi conversación", "by": "person"}
        provider.release.set()
        time.sleep(0.3)
        assert client.get(f"/conversations/{conversation}").json()["title"] == "Mi conversación"


def test_rename_refuses_an_empty_name_and_an_unknown_conversation(tmp_path):
    provider = Scripted("Algo")
    with TestClient(create_app(settings(tmp_path), provider_of=lambda s, name: provider)) as client:
        conversation = client.post("/runs", json={"message": "algo"}).json()["conversation"]
        assert client.post(f"/conversations/{conversation}/title", json={"title": "   "}).status_code == 422
        assert client.post("/conversations/nope/title", json={"title": "x"}).status_code == 404
        assert client.get("/conversations/nope").status_code == 404


def test_the_titler_is_told_the_language_and_the_word_limit(tmp_path):
    provider = Scripted("Agua")
    with TestClient(create_app(settings(tmp_path, title_max_words=3, language="Spanish"), provider_of=lambda s, name: provider)) as client:
        conversation = client.post("/runs", json={"message": "track water"}).json()["conversation"]
        titled(client, conversation)
    system = provider.titled[0][0]["content"]
    assert "at most 3 words" in system and "Write the title in Spanish." in system
    assert provider.titled[0][1] == {"role": "user", "content": "track water"}


def test_off_means_no_titler_call(tmp_path):
    provider = Scripted("Agua")
    with TestClient(create_app(settings(tmp_path, title_enabled=False), provider_of=lambda s, name: provider)) as client:
        conversation = client.post("/runs", json={"message": "apunta agua por favor"}).json()["conversation"]
        time.sleep(0.3)
        # The list still names it by its first words, which are not kept as a title.
        assert client.get(f"/conversations/{conversation}").json()["title"] == "Apunta agua por favor"
    assert provider.titled == []


def test_who_may_replace_whom_over_every_pair():
    for current in [None, *Source]:
        for new in Source:
            allowed = may_replace(current, new)
            if current is None:
                assert allowed
            elif current is Source.PERSON:
                assert allowed == (new is Source.PERSON)
            else:
                assert allowed == (RANK[new] > RANK[current]), (current, new)


@pytest.mark.parametrize(
    ("raw", "expected"),
    [
        ("Plan semanal.", "Plan semanal"),
        ("«Receta de lentejas»", "Receta de lentejas"),
        ("¿Qué ver esta noche?", "Qué ver esta noche"),
        ("Título: Viaje a Roma", "Viaje a Roma"),
        ("🎬 Películas de miedo 🎃", "Películas de miedo"),
        ("Jose's weekly plan!", "Jose's weekly plan"),
        ("Temperatura de 25° hoy", "Temperatura de 25° hoy"),
        ("uno dos tres cuatro cinco seis siete", "uno dos tres cuatro cinco"),
        ("\n\nSecond line wins\nthird", "Second line wins"),
        ("🎉🎉", None),
        ("", None),
    ],
)
def test_tidy(raw, expected):
    assert tidy(raw, 5, 60) == expected


def test_first_words_leave_out_code_and_links():
    assert first_words("```python\nprint(1)\n```\nexplica este código por favor ya", 5, 60) == "Explica este código por favor"
    assert first_words("mira https://example.com/a/b esto", 5, 60) == "Mira esto"
    assert first_words("x" * 200, 5, 60) == "X" + "x" * 59


def old_log(folder, conversation: str, events: list[tuple[str, str]], title: dict | None = None):
    """A conversation as one made before titles existed: a log with no title.json, last changed a day ago."""
    path = folder / conversation / "events.jsonl"
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text("".join(json.dumps({"seq": i + 1, "type": t, "text": text, "run": "r1"}, ensure_ascii=False) + "\n" for i, (t, text) in enumerate(events)))
    if title is not None:
        (path.parent / "title.json").write_text(json.dumps(title, ensure_ascii=False))
    stamp = time.time() - 86_400
    os.utime(path, (stamp, stamp))
    return path


def kept(folder, conversation: str, seconds=5.0) -> dict:
    end = time.monotonic() + seconds
    while time.monotonic() < end:
        try:
            return json.loads((folder / conversation / "title.json").read_text())
        except (OSError, json.JSONDecodeError):
            time.sleep(0.02)
    raise AssertionError(f"{conversation} got no title")


def test_conversations_made_before_titles_are_named_once_at_startup(tmp_path):
    folder = tmp_path / "conversations"
    plain = old_log(folder, "c1", [("message", "¿Qué tiempo hará en Lisboa este finde?"), ("done", "Sol.")])
    with_app = old_log(folder, "c2", [("message", "hazme una app para el agua"), ("app", app_event("Agua")), ("done", "Hecha.")])
    named = old_log(folder, "c3", [("message", "hola"), ("done", "Hola.")], {"title": "Mi charla", "by": "person", "at": 1})
    empty = folder / "c4"
    empty.mkdir()
    (empty / "events.jsonl").write_text("")
    before = {p: p.stat().st_mtime for p in (plain, with_app, named)}
    provider = Scripted("Tiempo en Lisboa")
    with TestClient(create_app(settings(tmp_path), provider_of=lambda s, name: provider)) as client:
        assert kept(folder, "c1")["title"] == "Tiempo en Lisboa"
        # An app made in it names it, as it would have when the app was made.
        end = time.monotonic() + 5
        while kept(folder, "c2")["by"] != "app" and time.monotonic() < end:
            time.sleep(0.02)
        rows = {r["id"]: r for r in client.get("/conversations").json()["conversations"]}
        assert (rows["c1"]["title"], rows["c1"]["by"]) == ("Tiempo en Lisboa", "model")
        assert (rows["c2"]["title"], rows["c2"]["by"]) == ("Agua", "app")
        # The phone sees it as any title: an event in the log.
        assert json.loads(read(client, "c1")[-1]["text"]) == {"title": "Tiempo en Lisboa", "by": "model"}
        # A name the person gave is not touched, and a log with no message gets nothing.
        assert (rows["c3"]["title"], rows["c3"]["by"]) == ("Mi charla", "person")
        assert not (empty / "title.json").exists()
    # The titler was asked once for each conversation that had none, and none moved up the list by being named.
    assert len(provider.titled) == 2
    assert {p: p.stat().st_mtime for p in before} == before
    # Once named, a restart asks nothing again.
    again = Scripted("Otro")
    with TestClient(create_app(settings(tmp_path), provider_of=lambda s, name: again)) as client:
        time.sleep(0.3)
        assert client.get("/conversations/c1").json()["title"] == "Tiempo en Lisboa"
    assert again.titled == []


def test_a_titler_that_fails_while_backfilling_leaves_the_first_words(tmp_path):
    old_log(tmp_path / "conversations", "c1", [("message", "¿Qué tiempo hará en Lisboa este finde?"), ("done", "Sol.")])
    with TestClient(create_app(settings(tmp_path), provider_of=lambda s, name: Scripted(RuntimeError("down")))):
        assert kept(tmp_path / "conversations", "c1") | {"at": 0} == {"title": "Qué tiempo hará en Lisboa", "by": "fallback", "at": 0}


def test_the_backfill_is_a_setting(tmp_path):
    old_log(tmp_path / "conversations", "c1", [("message", "hola"), ("done", "Hola.")])
    provider = Scripted("Saludo")
    with TestClient(create_app(settings(tmp_path, title_backfill=False), provider_of=lambda s, name: provider)):
        time.sleep(0.3)
    assert provider.titled == [] and not (tmp_path / "conversations" / "c1" / "title.json").exists()
