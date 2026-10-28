"""The person's profile (docs/USER_MODEL.md): kept in layers where the person's value wins, read back after every change,
and said in every agent's prompt through one function, profile_prompt. The table at the end runs every kind of role in
roles.py through its own real path and finds the profile in what its model was told."""

import json
import time
from datetime import date

import pytest
from fastapi.testclient import TestClient

from medra.apps.book import AppBook
from medra.check import library_reader
from medra.harness.asking import Planning
from medra.harness.titles import Titles
from medra.harness.runs import Runs
from medra.maker.agent import run_job
from medra.maker.planner import load_planner, run_planner
from medra.proactive import prepare_day_card
from medra.profile import Profile, ProfileError, profile_prompt
from medra.roles import KINDS
from medra.server import create_app, load_agents
from medra.settings import Settings
from tests.test_maker import StubRenderer

JOSE = {
    "name": "José",
    "address": "Jose, de tú",
    "language": "Español",
    "style": "warm",
    "length": "short",
    "visual": "mixed",
    "about": "Estudio DAW y entreno por las mañanas.",
    "answers": "Ve al grano y usa ejemplos de código",
}


def config(tmp_path, **kw) -> Settings:
    return Settings(
        profile_file=tmp_path / "profile.json",
        agents_dir=tmp_path / "agents",
        apps_dir=tmp_path / "apps",
        notes_dir=tmp_path / "notes",
        conversations_dir=tmp_path / "conversations",
        app_maker_dir=tmp_path / "maker",
        wake_dir=tmp_path / "wakes",
        proactive_dir=tmp_path / "cards",
        check_enabled=False,
        run_ping_seconds=0.2,
        wake_quiet_hours=None,
        **kw,
    )


def seeded(tmp_path, **kw) -> Settings:
    s = config(tmp_path, **kw)
    profile = Profile(s)
    for key, value in JOSE.items():
        profile.set(key, value)
    return s


# --- the store ------------------------------------------------------------------------------------------------


def test_an_empty_profile_has_every_preference_at_its_default_and_says_nothing(tmp_path):
    s = config(tmp_path)
    rows = Profile(s).rows()
    assert [r["id"] for r in rows] == [p.id for p in s.profile_preferences]
    assert all(r["value"] is None and r["source"] == "default" and r["confidence"] is None for r in rows)
    assert profile_prompt(s, "agent:general") == ""


def test_a_value_the_person_sets_is_kept_on_disk_and_read_back(tmp_path):
    s = config(tmp_path)
    row = Profile(s).set("name", "  José  ")
    assert row["value"] == "José" and row["source"] == "person" and row["confidence"] == 1.0 and row["changed"]
    # Another reader of the same file (a server started again) sees the same.
    assert Profile(s).row("name")["value"] == "José"
    assert Profile(s).set("name", "")["source"] == "default"


@pytest.mark.parametrize(
    ("pref", "value", "status"),
    [("style", "angry", 400), ("name", "x" * 61, 400), ("about", "x" * 1501, 400), ("answers", "x" * 1501, 400), ("nobody", "x", 404), ("name", 3, 400)],
)
def test_a_value_the_preference_does_not_take_is_refused(tmp_path, pref, value, status):
    with pytest.raises(ProfileError) as error:
        Profile(config(tmp_path)).set(pref, value)
    assert error.value.status == status


def test_a_single_line_preference_keeps_one_line_and_the_free_text_keeps_its_lines(tmp_path):
    profile = Profile(config(tmp_path))
    assert profile.set("address", "Jose\n de  tú")["value"] == "Jose de tú"
    assert profile.set("about", "Uno.\n\nDos.")["value"] == "Uno.\n\nDos."
    assert profile.set("answers", "Corto.\nCon ejemplos.")["value"] == "Corto.\nCon ejemplos."


def test_the_persons_value_wins_over_a_learned_one_which_wins_over_the_default(tmp_path):
    s = config(tmp_path, profile_preferences=[p.model_copy(update={"default": "direct"}) if p.id == "style" else p for p in Settings().profile_preferences])
    profile = Profile(s)
    assert profile.row("style")["source"] == "default" and profile.row("style")["value"] == "direct"
    learned = profile.learn("style", "playful", 0.6)
    assert (learned["value"], learned["source"], learned["confidence"]) == ("playful", "learned", 0.6)
    assert profile.set("style", "professional")["value"] == "professional"
    profile.learn("style", "warm", 0.9)  # learned later, still under what the person said
    assert profile.row("style")["value"] == "professional" and profile.row("style")["source"] == "person"
    assert profile.set("style", None)["value"] == "warm"  # forgetting theirs lets the learned one count again


def test_a_proposal_waits_for_the_person_and_applies_only_when_accepted(tmp_path):
    s = config(tmp_path)
    profile = Profile(s)
    made = profile.propose("length", "short", 0.7, "You cut most long answers short.")
    assert profile.propose("length", "short", 0.8, "again") == made  # the same open proposal is not made twice
    assert profile.row("length")["value"] is None and profile_prompt(s, "agent:general") == ""
    assert [p["id"] for p in profile.proposals()] == [made["id"]]
    decided = profile.decide(made["id"], accept=True)
    assert decided["proposal"]["state"] == "accepted"
    assert (decided["preference"]["value"], decided["preference"]["source"]) == ("short", "person")
    assert "short" in profile_prompt(s, "agent:general") and profile.proposals() == []
    with pytest.raises(ProfileError) as error:
        profile.decide(made["id"], accept=False)
    assert error.value.status == 409
    other = profile.propose("style", "professional", 0.4, "x")
    assert profile.decide(other["id"], accept=False)["preference"]["value"] is None


def test_a_broken_file_is_read_as_an_empty_profile(tmp_path):
    s = config(tmp_path)
    s.profile_file.write_text("{not json")
    assert Profile(s).row("name")["source"] == "default" and profile_prompt(s, "agent:general") == ""


def test_an_older_profile_moves_into_the_new_preferences_once(tmp_path):
    s = config(tmp_path)
    old = {
        "preferences": {
            "name": {"person": {"value": "José", "changed": "2026-10-20T10:00:00+02:00"}},
            "tone": {"person": {"value": "formal", "changed": "2026-10-20T10:00:00+02:00"}, "learned": {"value": "calm", "confidence": 0.5}},
            "directness": {"person": {"value": "direct"}, "learned": {"value": "gentle", "confidence": 0.4}},
            "more": {"person": {"value": "Entreno por las mañanas.", "changed": "2026-10-20T10:00:00+02:00"}},
        },
        "proposals": [],
    }
    s.profile_file.write_text(json.dumps(old))
    profile = Profile(s)
    style = profile.row("style")
    assert (style["value"], style["source"]) == ("professional", "person")  # tone first; calm said nothing, so the learned layer took directness
    stored = json.loads(s.profile_file.read_text())["preferences"]
    assert stored["style"]["learned"]["value"] == "explanatory" and stored["style"]["person"]["via"] == "moved:tone"
    assert profile.row("about")["value"] == "Entreno por las mañanas."
    assert {"tone", "directness", "more"}.isdisjoint(stored) and stored["name"]["person"]["value"] == "José"
    assert "Keep a professional, polished tone." in profile_prompt(s, "agent:general")


# --- what the agents read ---------------------------------------------------------------------------------------


def test_the_prompt_is_a_few_sentences_of_guidance_not_a_list_of_rules(tmp_path):
    told = profile_prompt(seeded(tmp_path), "agent:general")
    assert "Their name is José." in told and "They like to be addressed as Jose, de tú." in told
    assert "They speak Español" in told
    assert "Talk to them warmly and closely, as someone who knows them would." in told
    assert "They like their answers short and with a picture or a figure where it helps." in told
    assert "What they want you to know about them: Estudio DAW y entreno por las mañanas." in told
    assert "How they want you to answer: Ve al grano y usa ejemplos de código." in told
    assert "not as rules" in told
    assert "\n-" not in told and "\n" not in told.strip() and len(told) < 700


def test_only_what_the_person_said_is_told(tmp_path):
    s = config(tmp_path)
    Profile(s).set("length", "long")
    assert profile_prompt(s, "agent:general") == s.prompts.profile.replace("{about}", "They like their answers full, with the detail.")


def test_the_words_and_which_role_takes_what_are_settings(tmp_path):
    s = seeded(tmp_path, profile_roles={"titler": ["language"], "agent:study": ["name"]})
    assert "José" not in profile_prompt(s, "titler") and "Español" in profile_prompt(s, "titler")
    assert "José" in profile_prompt(s, "agent:study") and "Español" not in profile_prompt(s, "agent:study")
    s.prompts.profile = "Sobre la persona: {about}"
    assert profile_prompt(s, "agent:general").startswith("Sobre la persona: Their name is José.")


# --- the endpoints ----------------------------------------------------------------------------------------------


def test_the_endpoints_read_the_profile_and_answer_a_change_with_what_was_stored(tmp_path):
    s = config(tmp_path)
    with TestClient(create_app(s)) as client:
        read = client.get("/profile").json()
        assert [r["id"] for r in read["preferences"]][:3] == ["name", "address", "language"] and read["prompt"] == "" and read["proposals"] == []
        style = next(r for r in read["preferences"] if r["id"] == "style")
        assert style["choices"] == ["warm", "professional", "direct", "explanatory", "playful"] and style["max_chars"] is None
        about = next(r for r in read["preferences"] if r["id"] == "about")
        assert about["max_chars"] == 1500 and about["multiline"]
        changed = client.post("/profile/preferences/name", json={"value": " José "}).json()
        assert changed["preference"]["value"] == "José" and changed["preference"]["source"] == "person"
        assert "Their name is José." in changed["prompt"]
        assert client.post("/profile/preferences/style", json={"value": "angry"}).status_code == 400
        assert client.post("/profile/preferences/nobody", json={"value": "x"}).status_code == 404
        assert client.post("/profile/preferences/name", json={"value": None}).json()["preference"]["value"] is None
        proposal = Profile(s).propose("visual", "visual", 0.5, "You open pictures often.")
        assert client.get("/profile").json()["proposals"][0]["id"] == proposal["id"]
        accepted = client.post(f"/profile/proposals/{proposal['id']}/accept").json()
        assert accepted["preference"]["value"] == "visual" and "shown more than told" in accepted["prompt"]
        assert client.post(f"/profile/proposals/{proposal['id']}/dismiss").status_code == 409
        assert client.post("/profile/proposals/nope/accept").status_code == 404


# --- every kind of role takes the profile through the one function ----------------------------------------------


class Recorder:
    """A model that writes [answer] and keeps every system message it was given."""

    def __init__(self, answer="Hecho."):
        self.answer = answer
        self.systems: list[str] = []

    async def stream(self, messages, *, model, temperature=None, tools=None):
        self.systems.append(messages[0]["content"])
        yield self.answer


def chat_as(agent: str):
    def drive(s: Settings, model: Recorder) -> None:
        with TestClient(create_app(s, provider_of=lambda _, name: model, check=lambda text: [])) as client:
            if agent != "general":
                assert client.post("/agents/hire", json={"template": agent}).status_code == 200
            with client.stream("POST", "/chat", json={"message": "hola", "agent": agent}) as response:
                list(response.iter_lines())

    return drive


def routine(s: Settings, model: Recorder) -> None:
    with TestClient(create_app(s, provider_of=lambda _, name: model, check=lambda text: [])) as client:
        made = client.post("/agents/general/routines", json={"name": "Agua", "prompt": "Recuérdame beber agua.", "schedule": {"kind": "weekdays", "at": "08:00"}}).json()
        client.post(f"/agents/general/routines/{made['id']}/wake")
        end = time.monotonic() + 5
        while time.monotonic() < end and not model.systems:
            time.sleep(0.02)


def titler(s: Settings, model: Recorder) -> None:
    import asyncio

    titles = Titles(s.model_copy(update={"title_enabled": True}), Runs(s.conversations_dir, "error", 1.0), lambda name: model)
    asyncio.run(titles.generate("quiero beber más agua"))


def day_card(s: Settings, model: Recorder) -> None:
    import asyncio

    asyncio.run(prepare_day_card(s, load_agents()["planner"], model, date(2026, 10, 20)))


def live_app(s: Settings, model: Recorder) -> None:
    import asyncio

    from medra.apps.live import LiveApps
    from tests.test_live_apps import FakeWeather

    model.answer = "```openui-lang\nroot = Reply([])\n```\n```openui-lang\nroot = Reply([])\n```"
    book = AppBook(s)
    live = LiveApps(s, book, FakeWeather(), lambda: load_agents()["general"], lambda agent: model, {}, None)
    made = book.create("live", {"what": "Entrenos", "instruction": "mis entrenos"}, lang="es")
    asyncio.run(live.refresh(made["id"], force=True))


def in_app(s: Settings, model: Recorder) -> None:
    """Medra opened from inside an app (the face in its top bar), through POST /runs with the app in context."""
    AppBook(s).create("counter", {"what": "Correr"}, lang="es")
    with TestClient(create_app(s, provider_of=lambda _, name: model, check=lambda text: [])) as client:
        assert client.post("/runs", json={"message": "¿cómo voy?", "app": "correr"}).status_code == 200
        end = time.monotonic() + 5
        while time.monotonic() < end and not model.systems:
            time.sleep(0.02)


def planner(s: Settings, model: Recorder) -> None:
    import asyncio

    asyncio.run(run_planner(s, AppBook(s), model, load_planner(s), Planning("never", 0), "una app para el agua", "es", None))


def builder(s: Settings, model: Recorder) -> None:
    import asyncio

    asyncio.run(run_job(s, AppBook(s, today=date(2026, 10, 20)), lambda _, name: model, library_reader(s), set(), "una app para el agua", "es", renderer=StubRenderer()))


def page(s: Settings, model: Recorder) -> None:
    """A page opened by tapping something in an answer (medra/pages.py): the answer, then the page."""
    with TestClient(create_app(s, provider_of=lambda _, name: model, check=lambda text: [])) as client:
        conversation = client.post("/runs", json={"message": "qué ver en Lisboa"}).json()["conversation"]
        end = time.monotonic() + 5
        while time.monotonic() < end and client.get(f"/conversations/{conversation}").json()["running"]:
            time.sleep(0.02)
        model.systems.clear()  # only the page's own prompt counts here
        with client.stream("POST", f"/conversations/{conversation}/pages", json={"turn": 0, "title": "Alfama", "what": "Una ruta"}) as response:
            assert response.status_code == 200
            list(response.iter_lines())


def memory(s: Settings, model: Recorder) -> None:
    """The night's summary of a finished conversation (medra/memory/digest.py)."""
    import asyncio
    import json
    from datetime import datetime, timedelta

    from medra.memory.digest import Digests

    now = datetime(2026, 10, 20, 23, 0).astimezone()
    folder = s.conversations_dir / "c1"
    folder.mkdir(parents=True, exist_ok=True)
    rows = []
    for t in range(3):
        at = (now - timedelta(hours=2, minutes=10 - t)).isoformat()
        rows += [{"seq": 2 * t + 1, "type": "message", "text": "quiero beber más agua", "run": f"r{t}", "at": at, "agent": "general"},
                 {"seq": 2 * t + 2, "type": "done", "text": "Vale.", "run": f"r{t}", "at": at}]
    (folder / "events.jsonl").write_text("".join(json.dumps(r) + "\n" for r in rows))
    s = s.model_copy(update={"memory_digest": s.memory_digest.model_copy(update={"on": True, "min_messages": 1})})
    asyncio.run(Digests(s, Runs(s.conversations_dir), s.conversations_dir.parent / "episodes", lambda: model, lambda: now).night())


def router(s: Settings, model: Recorder) -> None:
    """The router's grey zone (wake/router.py): a classifier asked about a notification, told nothing about the person."""
    import asyncio
    from types import SimpleNamespace

    from medra.providers.fallback import single
    from medra.settings import Router as RouterSettings
    from medra.wake.router import Router, asker, candidates_of

    s = s.model_copy(update={"router": RouterSettings(enabled=True, llm=True, words_half=1.0)})
    agents = [SimpleNamespace(id="study", description="exams and homework"), SimpleNamespace(id="money", description="bank payments and bills")]
    asyncio.run(Router(s, lambda: candidates_of(s, agents), None, asker(lambda: single(s, "default", model))).route("exams"))


def checker(s: Settings, model: Recorder) -> None:
    """The checker of a step on the phone screen that commits (tools/screen.py): asked about the step, told nothing about
    the person."""
    import asyncio

    from medra.tools.catalogue import checker_of
    from medra.tools.screen import check_step, screen_of

    s = s.model_copy(update={"phone_control": s.phone_control.model_copy(update={"on": True})})
    screen = screen_of({"id": "s1", "package": "com.example.book", "elements": [{"index": 0, "role": "button", "text": "Reservar"}]})
    asyncio.run(check_step(s, checker_of(s, lambda _, name: model), "reserva para dos", screen, "tap Reservar"))


def explainer(s: Settings, model: Recorder) -> None:
    """A glance at a selected word (medra/explain.py), written as an answer is."""
    with TestClient(create_app(s, provider_of=lambda _, name: model, check=lambda text: [])) as client:
        with client.stream("POST", "/explain", json={"text": "heliocéntrico", "context": "Copérnico propuso un modelo heliocéntrico"}) as response:
            assert response.status_code == 200
            list(response.iter_lines())


# Every kind of role in roles.py, with the real path its prompt is made on. A new kind fails the first test until it is here.
PATHS = {
    "agent": [("agent:general", chat_as("general")), ("agent:planner", chat_as("planner")), ("agent:general", in_app)],
    "routines": [("routines", routine)],
    "day_card": [("day_card", day_card)],
    "app_live": [("app_live", live_app)],
    "app_planner": [("app_planner", planner)],
    "app_builder": [("app_builder", builder)],
    "titler": [("titler", titler)],
    "page": [("page", page)],
    "memory": [("memory", memory)],
    "router": [("router", router)],
    "checker": [("checker", checker)],
    "explainer": [("explainer", explainer)],
}
# Roles whose model is asked a question about an event, not to answer the person: told nothing about them.
TOLD_NOTHING = {"router", "checker"}


def test_the_table_has_every_kind_of_role():
    assert set(PATHS) == {"agent", *KINDS}


@pytest.mark.parametrize(("role", "drive"), [row for rows in PATHS.values() for row in rows], ids=lambda v: v if isinstance(v, str) else "")
def test_every_role_is_told_the_profile_through_the_one_function(tmp_path, role, drive):
    s = seeded(tmp_path)
    model = Recorder()
    drive(s, model)
    if role in TOLD_NOTHING:
        assert model.systems and all("José" not in m and "From the profile" not in m for m in model.systems), role
        return
    expected = profile_prompt(s, role)
    assert expected and model.systems, role
    assert all(expected in system for system in model.systems), (role, model.systems[0][-1500:])
    if role in ("titler", "memory"):
        assert "José" not in model.systems[0]  # a title or a summary is about the conversation, not about the person
    else:
        assert "Their name is José." in expected


def test_an_empty_profile_adds_nothing_to_any_prompt(tmp_path):
    s = config(tmp_path)
    model = Recorder()
    chat_as("general")(s, model)
    assert "From the profile" not in model.systems[0]
    titler(s, model)
    assert "From the profile" not in model.systems[-1]


def test_a_change_on_the_phone_reaches_the_next_turn(tmp_path):
    s = config(tmp_path)
    model = Recorder()
    with TestClient(create_app(s, provider_of=lambda _, name: model, check=lambda text: [])) as client:
        client.post("/profile/preferences/address", json={"value": "Jose"})
        with client.stream("POST", "/chat", json={"message": "hola"}) as response:
            list(response.iter_lines())
    assert "They like to be addressed as Jose." in model.systems[0]
    assert json.loads(s.profile_file.read_text())["preferences"]["address"]["person"]["value"] == "Jose"


# --- the learned form reaches every role that answers the person, through the same path ---------------------------


def formed(tmp_path) -> Settings:
    """Only the name in the profile, and a learned form that says "very short" in no particular context."""
    from datetime import datetime

    from medra.form import FormStore
    from medra.settings import Form, Sycophancy

    # propose_from off: a first value this far from the prior would otherwise wait for the person as a proposal.
    s = config(tmp_path, form=Form(on=True, dir=tmp_path / "form", propose_from=None), sycophancy=Sycophancy(dir=tmp_path / "sycophancy"))
    Profile(s).set("name", "José")
    now = datetime.now().astimezone()
    store = FormStore(s)
    for i in range(30):
        store.observe("asked_shorter", {}, now, seen=f"s{i}")
    return s


@pytest.mark.parametrize(("role", "drive"), [row for rows in PATHS.values() for row in rows], ids=lambda v: v if isinstance(v, str) else "")
def test_every_role_takes_the_learned_form_through_the_one_function(tmp_path, role, drive):
    from medra.form import form_prompt, takes_form

    s = formed(tmp_path)
    model = Recorder()
    drive(s, model)
    assert model.systems, role
    block = form_prompt(s, role)
    if takes_form(s, role) and role not in TOLD_NOTHING:
        assert "Very short: three lines at most." in block
        assert all(block in system for system in model.systems), (role, model.systems[0][-1500:])
    else:
        assert block == ""
        assert all("three lines at most" not in system for system in model.systems), role


# --- the accepted notes on how to talk reach every role that answers the person, through the same path ------------------


def talked(tmp_path) -> Settings:
    """Only the name in the profile, and one accepted line in the note on how to talk to the person."""
    from medra.memory.book import MemoryBook
    from medra.settings import TalkNotes

    s = config(tmp_path, talk_notes=TalkNotes(on=True))
    Profile(s).set("name", "José")
    MemoryBook.of(s).proposal_applies(s.talk_notes.note, "add", None, "Understands better with boxing analogies", "np1")
    return s


@pytest.mark.parametrize(("role", "drive"), [row for rows in PATHS.values() for row in rows], ids=lambda v: v if isinstance(v, str) else "")
def test_every_role_takes_the_notes_on_how_to_talk_through_the_one_function(tmp_path, role, drive):
    from medra.talk_notes import notes_prompt, takes_notes

    s = talked(tmp_path)
    model = Recorder()
    drive(s, model)
    assert model.systems, role
    block = notes_prompt(s, role)
    if takes_notes(s, role) and role not in TOLD_NOTHING:
        assert "- Understands better with boxing analogies" in block
        assert all(block in system for system in model.systems), (role, model.systems[0][-1500:])
    else:
        assert block == ""
        assert all("boxing analogies" not in system for system in model.systems), role
