"""The event router (wake/router.py): every event kind and the `routed` rule, a labelled fixture of synthetic
notifications scored per agent (precision, recall, "no one" accuracy and the share sent to the model), the grey zone with
the model off, on and failing, and a notification from the phone waking a routed routine through the gate."""

import asyncio
from datetime import datetime, timedelta
from types import SimpleNamespace

import numpy as np
import pytest
from fastapi.testclient import TestClient

from medra.notify.sources import routine_when
from medra.search.bm25 import fold
from medra.server import create_app
from medra.settings import Learning, Router as RouterSettings, RouterAgent, Settings
from medra.wake.gate import Kind
from medra.wake.router import Candidate, Notifications, Router, candidates_of, chosen_in, has_keyword, noisy_or, notification_text, squash
from medra.wake.routines import MATCH_KEYS, ROUTED, Event, EventKind, EventRule, Routine, listens

from tests.test_gate import decisions
from tests.test_wake import Model, World, at, server_settings, wait_for

# --- every event kind ----------------------------------------------------------------------------------------------


def routine_of(agent: str, *rules: EventRule) -> Routine:
    now = at(19, 12)
    return Routine(id="r" + agent, agent=agent, name="n", prompt="p", events=list(rules), conversation="w_" + agent, created=now, since=now)


@pytest.mark.parametrize("kind", list(EventKind))
def test_every_event_kind_has_its_words_and_routes_only_when_it_can(kind):
    s = Settings()
    assert kind in MATCH_KEYS
    assert kind.value in s.prompts.wake_by_event
    for code in ("en", "es"):
        assert f"event.{kind}" in s.gate.words[code]
    plain = routine_of("study", EventRule(kind=kind))
    assert plain.events[0].routed is False
    # A plain rule wakes for every event of its kind, routed or not, and for no other kind.
    for routed in (None, [], ["money"], ["study"]):
        assert listens(plain, Event(kind=kind, routed=routed))
        assert not any(listens(plain, Event(kind=other, routed=routed)) for other in EventKind if other is not kind)
    if kind not in ROUTED:
        with pytest.raises(ValueError, match="not routed"):
            EventRule(kind=kind, routed=True)
        return
    routed_rule = routine_of("study", EventRule(kind=kind, routed=True))
    # A routed rule wakes only when the router sent the event to the routine's agent.
    assert [listens(routed_rule, Event(kind=kind, routed=r)) for r in (None, [], ["money"], ["study"], ["money", "study"])] == [False, False, False, True, True]
    assert not listens(routed_rule, Event(kind=kind, routed=["study"], by="another"))
    # The phone says what a routed rule listens to.
    assert routine_when(routed_rule, s.notify_sources.words["en"]).endswith("for this agent reaches your phone")


# --- small parts -----------------------------------------------------------------------------------------------------


def test_the_small_parts():
    assert squash(0, 2) == 0 and squash(2, 2) == 0.5 and 0.9 < squash(30, 2) < 1
    assert has_keyword("aula virtual", ["nueva", "tarea", "en", "aula", "virtual"])
    assert not has_keyword("aula virtual", ["virtual", "aula"]) and not has_keyword("", ["x"])
    assert noisy_or([]) == 0 and noisy_or([0.5, 0.5]) == 0.75 and noisy_or([1.4]) == 1
    assert chosen_in("study, money", ["money", "study", "fitness"]) == ["money", "study"]
    assert chosen_in("none", ["money"]) == [] and chosen_in("", ["money"]) == []
    assert notification_text({"app": "x.y", "label": "Banco", "title": "Pago", "text": "23 €"}) == "Banco Pago 23 €"
    assert notification_text({"app": "x.y"}) == ""
    with pytest.raises(ValueError):
        RouterSettings(wake_above=0.3, none_below=0.5)


# --- the labelled fixture ------------------------------------------------------------------------------------------
# Three synthetic agents and synthetic notifications, each labelled with the agents it concerns (empty: nobody).

AGENTS = [
    Candidate("study", "Helps with classes, exams, homework and the virtual classroom of the school."),
    Candidate("fitness", "A coach for training, the gym, runs and steps."),
    Candidate("money", "Watches spending, bank payments, bills and subscriptions."),
]
EXTRA = {
    "study": RouterAgent(
        keywords=["aula virtual", "moodle"],
        examples=["Tarea nueva en Programación: entrega el viernes", "Nota publicada del examen de Sistemas", "El profesor subió apuntes nuevos de la asignatura"],
    ),
    "fitness": RouterAgent(
        keywords=["strava"],
        examples=["Entreno de hoy: piernas en el gimnasio", "Tu clase de spinning empieza en 30 minutos", "Has completado 10.000 pasos hoy"],
    ),
    "money": RouterAgent(
        keywords=["bizum"],
        examples=["Pago con tarjeta de 23,40 € en un supermercado", "Recibo de la luz cargado en tu cuenta", "Tu suscripción se renovará mañana por 9,99 €"],
    ),
}
FIXTURE: list[tuple[str, set[str]]] = [
    ("Aula Virtual: nueva tarea en Bases de Datos", {"study"}),
    ("Moodle: se publicó la nota del examen", {"study"}),
    ("Nota publicada del examen de Redes", {"study"}),
    ("Tarea nueva en Sistemas: entrega el lunes", {"study"}),
    ("El profesor subió apuntes del tema 4 de la asignatura", {"study"}),
    ("Recordatorio: examen de Programación mañana", {"study"}),
    ("Strava: tu carrera de 5 km está lista", {"fitness"}),
    ("Tu clase de spinning empieza en 15 minutos", {"fitness"}),
    ("Has completado 8.000 pasos hoy", {"fitness"}),
    ("Entreno de hoy: espalda y hombros en el gimnasio", {"fitness"}),
    ("Bizum recibido de 15 €", {"money"}),
    ("Pago con tarjeta de 12,30 € en una farmacia", {"money"}),
    ("Recibo del agua cargado en tu cuenta", {"money"}),
    ("Tu suscripción de música se renovará mañana", {"money"}),
    ("Pago con tarjeta de 35 € en el gimnasio: cuota de octubre", {"money", "fitness"}),
    ("Mamá: ¿vienes a cenar el domingo?", set()),
    ("Actualización del sistema disponible", set()),
    ("Oferta: dos pizzas por el precio de una", set()),
    ("Tu paquete llega hoy entre las 10 y las 14", set()),
    ("Grupo de amigos: 12 mensajes nuevos", set()),
    ("Batería baja: 15 %", set()),
    ("Nuevo episodio de tu pódcast favorito", set()),
]

# A stand-in for the embedding model: each text is a vector over a few concepts, so texts that speak of the same thing
# are close in meaning without sharing a word.
CONCEPTS = {
    "study": "class classes exam exams examen homework school tarea apuntes asignatura profesor entrega nota curso",
    "fitness": "gym training runs steps coach gimnasio entreno carrera pasos spinning km piernas espalda",
    "money": "bank payments bills subscriptions spending pago tarjeta recibo cuenta suscripcion bizum cuota €",
}


class ConceptEmbedder:
    name = "concepts"

    def __init__(self):
        self.calls = 0
        self.words = {fold(w): i for i, words in enumerate(CONCEPTS.values()) for w in words.split()}

    def embed(self, texts):
        self.calls += 1
        rows = []
        for text in texts:
            row = np.zeros(len(CONCEPTS) + 1, dtype=np.float32)
            row[-1] = 0.3  # what every text has in common
            for word in fold(text).replace("€", " € ").split():
                if word.strip(".,:;¿?!") in self.words:
                    row[self.words[word.strip(".,:;¿?!")]] += 1
            rows.append(row / np.linalg.norm(row))
        return np.stack(rows)


def router_of(embedder=None, ask=None, **router) -> Router:
    settings = Settings(router=RouterSettings(enabled=True, agents=EXTRA, **router))
    return Router(settings, lambda: [Candidate(c.id, c.description, tuple(EXTRA[c.id].examples), tuple(EXTRA[c.id].keywords)) for c in AGENTS], embedder, ask)


def measure(router: Router) -> dict:
    """Precision and recall per agent, the share of "no one" events that went to nobody, and the share sent to the model."""
    found = [(asyncio.run(router.route(text)), gold) for text, gold in FIXTURE]
    out: dict = {"asked": sum(1 for r, _ in found if r.grey) / len(found)}
    for agent in (c.id for c in AGENTS):
        sent = [agent in r.agents for r, _ in found]
        wanted = [agent in gold for _, gold in found]
        hits = sum(s and w for s, w in zip(sent, wanted))
        out[agent] = (hits / sum(sent) if sum(sent) else 1.0, hits / sum(wanted))
    nobody = [not r.agents for r, gold in found if not gold]
    out["none"] = sum(nobody) / len(nobody)
    return out


def oracle(prompt: str) -> str:
    """The model in the grey zone, as a perfect one: the agents in doubt that the event's label names."""
    event = prompt.split("The event:\n", 1)[1].split("\n\n", 1)[0]
    gold = dict(FIXTURE)[event]
    listed = [line.split(":")[0] for line in prompt.split("\n") if line.split(":")[0] in {"study", "fitness", "money"}]
    return ", ".join(a for a in listed if a in gold) or "none"


def test_the_fixture_by_words_only_never_wakes_the_wrong_agent():
    m = measure(router_of())
    for agent in ("study", "fitness", "money"):
        precision, recall = m[agent]
        assert precision == 1.0, (agent, m)
        assert recall >= 0.5, (agent, m)
    assert m["none"] == 1.0, m


def test_the_fixture_with_meaning_finds_more_and_still_wakes_nobody_for_the_rest():
    words, both = measure(router_of()), measure(router_of(ConceptEmbedder()))
    for agent in ("study", "fitness", "money"):
        assert both[agent][1] >= words[agent][1], (agent, words, both)
        assert both[agent][0] >= 0.8 and both[agent][1] >= 0.75, (agent, both)
    assert both["none"] == 1.0, both


def test_the_fixture_with_the_model_for_the_grey_zone():
    async def ask(prompt):
        return oracle(prompt)

    off, on = measure(router_of(ConceptEmbedder())), measure(router_of(ConceptEmbedder(), ask, llm=True))
    assert on["asked"] == off["asked"] and on["asked"] <= 0.5, on  # only the grey zone goes to the model
    for agent in ("study", "fitness", "money"):
        assert on[agent][0] == 1.0 and on[agent][1] >= off[agent][1], (agent, off, on)
    assert on["none"] == 1.0


# --- the grey zone -------------------------------------------------------------------------------------------------


def grey_router(ask=None, **kw) -> Router:
    # With words_half at 1, one shared word scores about 0.43: in the grey zone of the default thresholds.
    kw.setdefault("words_half", 1.0)
    settings = Settings(router=RouterSettings(enabled=True, **kw))
    agents = [SimpleNamespace(id="study", description="exams and homework"), SimpleNamespace(id="money", description="bank payments and bills")]
    return Router(settings, lambda: candidates_of(settings, agents), None, ask)


@pytest.mark.anyio
async def test_the_grey_zone_with_the_model_off_goes_by_keywords_only():
    asked = []

    async def ask(prompt):
        asked.append(prompt)
        return "study"

    r = await grey_router(ask).route("exams")
    assert r.grey == ["study"] and r.agents == [] and not r.asked and asked == []  # off by default: the text stays here
    low = await grey_router(ask, keyword_score=0.5, agents={"study": RouterAgent(keywords=["exams"])}).route("exams")
    assert low.grey == ["study"] and low.agents == ["study"] and low.keywords == ["study"]


@pytest.mark.anyio
async def test_the_grey_zone_with_the_model_on():
    asked = []

    async def ask(prompt):
        asked.append(prompt)
        return "Study."

    r = await grey_router(ask, llm=True).route("exams")
    assert r.agents == ["study"] and r.asked and "study: exams and homework" in asked[0] and "money" not in asked[0]
    assert "exams" in asked[0].split("The event:")[1]


@pytest.mark.anyio
async def test_the_model_failing_or_slow_falls_back_to_keywords():
    async def broken(prompt):
        raise RuntimeError("down")

    async def slow(prompt):
        await asyncio.sleep(5)
        return "study"

    for ask in (broken, slow):
        r = await grey_router(ask, llm=True, llm_timeout_seconds=0.05).route("exams")
        assert r.agents == [] and not r.asked and r.grey == ["study"]


@pytest.mark.anyio
async def test_several_agents_at_once_and_nobody_for_nothing():
    r = await router_of().route("Recibo cargado en tu cuenta: pago con tarjeta. Entreno de hoy en el gimnasio")
    assert set(r.agents) == {"money", "fitness"}
    assert (await router_of().route("")).agents == [] and (await router_of().route("hola")).agents == []
    assert set(r.context()) >= {"agents", "scores", "words", "grey", "asked"}


@pytest.mark.anyio
async def test_meaning_is_embedded_once_per_agent_text_and_a_broken_model_leaves_words():
    model = ConceptEmbedder()
    router = router_of(model)
    await router.route("Has completado 8.000 pasos hoy")
    first = model.calls
    await router.route("Recibo del agua cargado en tu cuenta")
    assert model.calls == first + 1  # only the event this time

    class Broken:
        name = "broken"

        def embed(self, texts):
            raise RuntimeError("no model")

    r = await router_of(Broken()).route("Strava: carrera lista")
    assert r.meaning is None and r.agents == ["fitness"]
    off = await router_of(model, embeddings=False).route("Has completado 8.000 pasos hoy")
    assert off.meaning is None


# --- notifications as events, through the gate ---------------------------------------------------------------------


def notification(when: datetime, **kw) -> dict:
    return {"at": when.isoformat(), "app": "com.example.bank", "label": "Banco", "title": "Bizum recibido", "text": "15 € de un amigo", **kw}


class Hub:
    def __init__(self, waker=None):
        self.seen: list[tuple[str, dict]] = []
        self.waker = waker

    def emit(self, kind, **detail):
        self.seen.append((kind, detail))
        if self.waker is not None:
            self.waker.emit(kind, **detail)


def notifications_of(w: World, hub: Hub, **router) -> Notifications:
    w.settings.router = RouterSettings(enabled=True, agents={"money": RouterAgent(keywords=["bizum"])}, **router)
    w.settings.learning.notifications.text = True
    agents = [Candidate("money", "bank payments and bills", (), ("bizum",)), Candidate("study", "exams and homework")]
    return Notifications(w.settings, Router(w.settings, lambda: agents), w.book.every, hub.emit, lambda: w.now)


@pytest.mark.anyio
async def test_a_notification_wakes_only_the_routed_routine_of_its_agent_and_the_gate_logs_why(tmp_path):
    w = World(tmp_path, at(19, 12))
    hub = Hub(w.waker)
    money = w.routine("money", name="Gastos", events=[EventRule(kind=EventKind.NOTIFICATION, routed=True)])
    w.routine("study", name="Clases", events=[EventRule(kind=EventKind.NOTIFICATION, routed=True)])
    routed = await notifications_of(w, hub).arrived([notification(at(19, 11, 58))])
    assert [r.agents for r in routed] == [["money"]]
    [(kind, detail)] = hub.seen
    # The woken agent is told only the app: the text stays out of its model unless router.share_text.
    assert kind == "notification" and detail["app"] == "com.example.bank" and detail["label"] == "Banco" and "text" not in detail
    [d] = [d for d in decisions(w) if d["kind"] == Kind.ROUTINE_EVENT]
    assert d["subject"] == money.id and d["decision"] == "go"
    assert d["context"]["event"] == "notification" and d["context"]["routing"]["agents"] == ["money"]
    assert d["context"]["routing"]["scores"]["money"] == 1.0 and "keywords" in d["context"]["routing"]


@pytest.mark.anyio
async def test_notifications_wake_nobody_when_off_unheard_old_repeated_or_with_text_kept_out(tmp_path):
    w = World(tmp_path, at(19, 12))
    hub = Hub()
    n = notifications_of(w, hub)
    assert await n.arrived([notification(at(19, 11, 58))]) == []  # no routine listens
    w.routine("money", events=[EventRule(kind=EventKind.NOTIFICATION, routed=True)])
    w.settings.router.enabled = False
    assert await n.arrived([notification(at(19, 11, 58))]) == []
    w.settings.router.enabled = True
    assert await n.arrived([notification(at(19, 10))]) == []  # older than router.max_age_minutes
    assert await n.arrived([{"app": "broken"}]) == []
    [first] = await n.arrived([notification(at(19, 11, 58))])
    assert await n.arrived([notification(at(19, 11, 58))]) == []  # the same one sent again
    assert first.agents == ["money"]
    # With learning.notifications.text off, the title and text are dropped before the router reads them.
    w.settings.learning.notifications.text = False
    [blind] = await n.arrived([notification(at(19, 11, 59))])
    assert blind.agents == [] and blind.words["money"] == 0
    w.settings.router.share_text = True
    w.settings.learning.notifications.text = True
    await n.arrived([notification(at(19, 11, 59, 30))])
    assert hub.seen[-1][1]["text"] == "15 € de un amigo"


@pytest.mark.anyio
async def test_a_plain_notification_rule_wakes_without_routing(tmp_path):
    w = World(tmp_path, at(19, 12))
    hub = Hub(w.waker)
    w.routine("study", events=[EventRule(kind=EventKind.NOTIFICATION, match={"app": "com.example.bank"})])
    assert await notifications_of(w, hub).arrived([notification(at(19, 11, 58))]) == [None]
    assert [d["decision"] for d in decisions(w)] == ["go"] and "routing" not in decisions(w)[0]["context"]


def test_a_notification_from_the_phone_wakes_the_routed_routine(tmp_path):
    model = Model("Te llegó un bizum.")
    s = server_settings(
        tmp_path,
        learning=Learning(dir=tmp_path / "learning"),
        router=RouterSettings(enabled=True, agents={"general": RouterAgent(keywords=["bizum"])}),
    )
    with TestClient(create_app(s, provider_of=lambda settings, name: model)) as client:
        client.post("/signals/kinds/notifications", json={"on": True})
        made = client.post("/agents/general/routines", json={"name": "Avisos", "prompt": "Mira el aviso.", "events": [{"kind": "notification", "routed": True}]}).json()
        assert made["events"] == [{"kind": "notification", "match": {}, "routed": True}]
        now = datetime.now().astimezone()
        out = client.post("/signals", json={"signals": {"notifications": [{"at": now.isoformat(), "app": "com.example.bank", "label": "Bizum"}]}}).json()
        assert out["kinds"]["notifications"]["stored"] == 1 and out["notification_events"] == 1
        [row] = wait_for(client, lambda rows: rows[0]["outcome"] == "done")
        assert row["routine"] == made["id"] and row["trigger"]["event"] == "notification" and row["trigger"]["routing"]["agents"] == ["general"]
        assert "because a notification from Bizum" in model.seen[0][-1]["content"]
        # Sent again, it wakes nobody.
        again = client.post("/signals", json={"signals": {"notifications": [{"at": now.isoformat(), "app": "com.example.bank", "label": "Bizum"}]}}).json()
        assert "notification_events" not in again


def test_notifications_wake_nobody_with_the_router_off(tmp_path):
    s = server_settings(tmp_path, learning=Learning(dir=tmp_path / "learning"))
    with TestClient(create_app(s, provider_of=lambda settings, name: Model())) as client:
        client.post("/signals/kinds/notifications", json={"on": True})
        client.post("/agents/general/routines", json={"name": "Avisos", "prompt": "p", "events": [{"kind": "notification", "routed": True}]})
        now = datetime.now().astimezone() - timedelta(seconds=5)
        out = client.post("/signals", json={"signals": {"notifications": [{"at": now.isoformat(), "app": "a.b", "label": "Bizum"}]}}).json()
        assert out["kinds"]["notifications"]["stored"] == 1 and "notification_events" not in out
        assert client.get("/wakes").json() == []
