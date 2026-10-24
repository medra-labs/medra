"""Corrections of the event router (wake/corrections.py): the labelled fixture replayed after the person corrects what
went wrong scores higher, proper names become keywords that fade unless used, a correction never takes from an agent
what is plainly its, and the phone's way in (POST /router/corrections on a wake, GET and DELETE per agent) reads back
what the next event will meet."""

import asyncio
from datetime import datetime, timedelta
from types import SimpleNamespace

import pytest
from fastapi.testclient import TestClient

from medra.server import create_app
from medra.settings import Learning, Router as RouterSettings, RouterAgent, Settings
from medra.wake.corrections import CorrectionError, RouterMemory, common_words, proper_names
from medra.wake.router import Router, candidates_of

from tests.test_router import AGENTS, EXTRA, FIXTURE
from tests.test_wake import Model, server_settings, wait_for

NOW = datetime(2026, 10, 24, 12).astimezone()

# Synthetic notifications that mention people and places the agents' descriptions cannot know, labelled.
TAUGHT = [
    ("Marta Iglesias: mañana la clase empieza a las 9", {"study"}),
    ("Gimnasio Brío: tu cuota vence el viernes", {"money"}),
    ("Academia Prisma: hoy no hay clase de inglés", {"study"}),
]
# Later ones with the same names and other words.
LATER = [
    ("Marta Iglesias: el examen pasa al jueves", {"study"}),
    ("Gimnasio Brío: nueva cuota desde noviembre", {"money"}),
    ("Academia Prisma: deberes para el lunes", {"study"}),
]


async def careless(prompt: str) -> str:
    """A model for the grey zone that sends the event to every agent in doubt, so the router makes mistakes to correct."""
    return ", ".join(line.split(":")[0] for line in prompt.split("\n") if line.split(":")[0] in {"study", "fitness", "money"})


class Clock:
    def __init__(self):
        self.now = NOW

    def __call__(self) -> datetime:
        return self.now


def world(tmp_path, **router):
    clock = Clock()
    router.setdefault("llm", True)
    settings = Settings(wake_dir=tmp_path, router=RouterSettings(enabled=True, agents=EXTRA, **router))
    agents = [SimpleNamespace(id=c.id, description=c.description, name=c.id) for c in AGENTS]
    memory = RouterMemory(settings, clock)
    router = Router(settings, lambda: candidates_of(settings, agents, memory), None, careless, memory.used)
    return settings, agents, memory, router, clock


def right(router: Router, items) -> float:
    """The share of [items] that went to exactly the agents they are for."""
    return sum(set(asyncio.run(router.route(text)).agents) == gold for text, gold in items) / len(items)


def correct_all(settings, agents, memory, router, items) -> int:
    """What the person would do on each wake that went wrong: "not for this agent", and "send it to" the one it was for."""
    count = 0
    for text, gold in items:
        sent = asyncio.run(router.route(text)).agents
        for wrong in [a for a in sent if a not in gold]:
            to = next(iter(sorted(gold - set(sent))), None)
            memory.correct(text, wrong, to, "", lambda chosen: common_words(settings, "", [a for a in agents if a.id != chosen]))
            count += 1
    return count


# --- the fixture, replayed ---------------------------------------------------------------------------------------


def test_the_fixture_replayed_with_corrections_scores_higher(tmp_path):
    settings, agents, memory, router, _ = world(tmp_path)
    everything = TAUGHT + FIXTURE
    before, before_later = right(router, everything), right(router, LATER)
    assert correct_all(settings, agents, memory, router, everything) > 0
    after, after_later = right(router, everything), right(router, LATER)
    assert after > before and after >= 0.9, (before, after)
    # Events never corrected, with the same names, go where they belong now.
    assert after_later > before_later and after_later == 1.0, (before_later, after_later)


def test_a_correction_never_takes_from_an_agent_what_is_plainly_its(tmp_path):
    settings, agents, memory, router, _ = world(tmp_path)
    own = [(t, g) for t, g in FIXTURE if g == {"fitness"}]
    before = [asyncio.run(router.route(t)).scores["fitness"] for t, _ in own]
    # "Clase" and "empieza" are also in a fitness example; saying the teacher's message was not for fitness keeps them.
    memory.correct("Marta Iglesias: mañana la clase empieza a las 9", "fitness", "study", "", lambda c: set())
    after = [asyncio.run(router.route(t)) for t, _ in own]
    # (The teacher's message is now a study example, so "Tu clase de spinning empieza" reaches study's grey zone too: the
    # careless model sends it there. That is the positive example's doing, a known risk of one correction.)
    assert all("fitness" in r.agents and r.against["fitness"] == 0 for r in after)
    assert all(abs(r.scores["fitness"] - b) < 0.1 for r, b in zip(after, before))
    # The same message again: nearer to what was not for fitness than to its own texts, so it loses it.
    again = asyncio.run(router.route("Marta Iglesias: mañana la clase empieza a las 9"))
    assert again.scores["fitness"] == 0 and again.against["fitness"] > 0 and "fitness" not in again.agents
    assert again.context()["against"]["fitness"] > 0 and again.context()["text"].startswith("Marta")


# --- keywords -----------------------------------------------------------------------------------------------------

NAMES = [
    # (text, label, common, expected): the first word, the word after a sentence's end and the app's name never count.
    ("Marta Iglesias: mañana la clase", "", set(), ["iglesias"]),
    ("Aula Virtual Nueva tarea de Lucía Pardo", "Aula Virtual", set(), ["lucia", "pardo"]),
    ("Clase cancelada. Hoy no hay Spinning en Gimnasio Brío", "", set(), ["spinning", "gimnasio"]),
    ("Pago de 23 € en Farmacia Rúa", "", {"farmacia"}, ["rua"]),
    ("Hola Ana, ¿Vienes?", "", set(), ["ana"]),
    ("todo en minúsculas", "", set(), []),
    ("Reunión con IES Teis y IES Teis", "", set(), ["ies", "teis"]),
]


@pytest.mark.parametrize("text,label,common,expected", NAMES)
def test_proper_names_are_what_a_keyword_is_learned_from(text, label, common, expected):
    assert proper_names(text, label, common, 2, 3) == expected


def test_a_learned_keyword_gets_surer_fades_unused_and_counts_only_while_it_can(tmp_path):
    settings, agents, memory, router, clock = world(tmp_path, llm=False)
    common = lambda chosen: common_words(settings, "", [a for a in agents if a.id != chosen])  # noqa: E731
    out = memory.correct("Aviso de Rocío Lema: trae el chándal", "money", "fitness", "", common)
    assert [k["word"] for k in out["keywords"]] == ["rocio", "lema"] and out["keywords"][0]["weight"] == 0.5
    memory.correct("Mensaje de Rocío: mañana más", "study", "fitness", "", common)
    assert dict(memory.keywords("fitness"))["rocio"] == 0.75
    # One correction lands in the grey zone: without the model, a keyword still sends it.
    r = asyncio.run(router.route("Lema: cambio de hora"))
    assert r.agents == ["fitness"] and r.scores["fitness"] == 0.5 and r.keywords == ["fitness"]
    # Used, it stops fading; unused for one half-life, it weighs half.
    clock.now = NOW + timedelta(days=60)
    assert dict(memory.keywords("fitness"))["lema"] == pytest.approx(0.25, abs=0.01)
    assert dict(memory.keywords("fitness"))["rocio"] == pytest.approx(0.75 / 2, abs=0.01)
    # Faded below none_below (0.3), it no longer counts, and stays listed until deleted.
    clock.now = NOW + timedelta(days=200)
    assert asyncio.run(router.route("Lema: cambio de hora")).agents == []
    assert "lema" in [k["word"] for k in memory.of("fitness")["keywords"]]
    memory.forget_keyword("fitness", "Lema")
    assert "lema" not in dict(memory.keywords("fitness"))
    with pytest.raises(CorrectionError):
        memory.forget_keyword("fitness", "lema")


def test_examples_are_kept_once_newest_first_and_up_to_the_limit(tmp_path):
    settings, agents, memory, router, clock = world(tmp_path, learned_keep=2, learn_keywords=False)
    for i in range(3):
        clock.now = NOW + timedelta(minutes=i)
        memory.correct(f"aviso {i}", "money", None, "", lambda c: set())
    memory.correct("aviso 2", "money", None, "", lambda c: set())  # the same text again is still one example
    assert [e["text"] for e in memory.of("money")["examples"]] == ["aviso 2", "aviso 1"]
    assert memory.of("money")["keywords"] == [] and memory.texts("money", False, 5) == ("aviso 2", "aviso 1")
    with pytest.raises(CorrectionError):
        memory.correct("   ", "money", None, "", lambda c: set())
    [first, *_] = memory.of("money")["examples"]
    memory.forget_example("money", first["id"])
    assert [e["text"] for e in memory.of("money")["examples"]] == ["aviso 1"]


# --- from the phone -----------------------------------------------------------------------------------------------


def test_a_correction_from_the_phone_is_read_back_as_the_next_event_will_meet_it(tmp_path):
    model = Model("Visto.")
    s = server_settings(
        tmp_path,
        learning=Learning(dir=tmp_path / "learning"),
        router=RouterSettings(enabled=True, agents={"general": RouterAgent(keywords=["aviso"])}),
    )
    # The router reads a notification's title and text only when learning keeps them.
    s.learning.notifications.text = True
    with TestClient(create_app(s, provider_of=lambda settings, name: model)) as client:
        client.post("/signals/kinds/notifications", json={"on": True})
        hired = client.post("/agents/hire", json={"template": "planner"})
        assert hired.status_code == 200
        planner = hired.json()["id"]
        client.post("/agents/general/routines", json={"name": "Avisos", "prompt": "Mira el aviso.", "events": [{"kind": "notification", "routed": True}]})
        now = datetime.now().astimezone()
        note = {"at": now.isoformat(), "app": "com.example.school", "label": "Escuela", "title": "Aviso de Nerea Souto", "text": "tutoría el martes"}
        client.post("/signals", json={"signals": {"notifications": [note]}})
        [row] = wait_for(client, lambda rows: rows[0]["outcome"] == "done")
        assert row["correct"]["done"] is None and planner in [a["id"] for a in row["correct"]["others"]]
        assert "general" not in [a["id"] for a in row["correct"]["others"]]
        out = client.post("/router/corrections", json={"wake": row["id"], "to": planner}).json()
        assert out["ok"] and [k["word"] for k in out["learned"]["keywords"]] == ["nerea", "souto"]
        # Routed again as the next one would be: the hand-set keyword still sends it to general, so it is not fixed.
        assert out["fixed"] is False and planner in out["now"]["agents"] and "text" not in out["now"]
        [again] = client.get("/wakes").json()
        assert again["correct"]["done"]["to"] == planner and again["correct"]["done"]["fixed"] is False
        seen = client.get(f"/router/agents/{planner}").json()
        assert [e["positive"] for e in seen["examples"]] == [True] and {k["word"] for k in seen["keywords"]} == {"nerea", "souto"}
        assert client.get("/router/agents/general").json()["set"]["keywords"] == ["aviso"]
        left = client.delete(f"/router/agents/{planner}/keywords/souto").json()
        assert [k["word"] for k in left["keywords"]] == ["nerea"]
        left = client.delete(f"/router/agents/{planner}/examples/{seen['examples'][0]['id']}").json()
        assert left["examples"] == []
        assert client.delete(f"/router/agents/{planner}/keywords/souto").status_code == 404
        assert client.post("/router/corrections", json={"wake": row["id"], "to": "general"}).status_code == 400
        assert client.post("/router/corrections", json={"wake": "nope"}).status_code == 404
        assert client.get("/router/agents/nobody").status_code == 404
