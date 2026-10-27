"""A glance at a selection in Medra (medra/explain.py): written as an answer by the explainer role with no tools, from the
selection and the text around it, streamed like a page, and kept so the same selection costs one call."""

import json

from fastapi.testclient import TestClient

from medra.explain import ExplainRequest, around, explain_id, message_of
from medra.harness.manifest import Effect
from medra.server import create_app
from medra.settings import Settings
from medra.tools.registry import define

GLANCE = 'El Sol en el centro y la Tierra girando a su alrededor.\n\n```openui-lang\nroot = Reply([d])\nd = Callout("Modelo del cosmos con el Sol en el centro")\n```'
MORE = "Un modelo en el que los planetas, la Tierra incluida, giran alrededor del Sol."
CONTEXT = "Copérnico propuso un modelo heliocéntrico en el siglo XVI, aunque tardó décadas en aceptarse."


def settings(tmp_path, **kw) -> Settings:
    return Settings(apps_dir=tmp_path / "apps", notes_dir=tmp_path / "notes", agents_dir=tmp_path / "agents", conversations_dir=tmp_path / "conversations", check_enabled=False, **kw)


class Scripted:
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
        for i in range(0, len(answer), 9):
            yield answer[i : i + 9]


def explain(client, **body) -> list[dict]:
    payload = {"text": "heliocéntrico", "context": CONTEXT, **body}
    with client.stream("POST", "/explain", json=payload) as response:
        assert response.status_code == 200, response.read()
        return [json.loads(line[6:]) for line in response.iter_lines() if line.startswith("data: ")]


def test_a_glance_is_written_from_the_selection_in_its_context_and_streamed_like_a_page(tmp_path):
    model = Scripted(GLANCE)
    with TestClient(create_app(settings(tmp_path), provider_of=lambda s, name: model, check=lambda t: [])) as client:
        events = explain(client)
    head = json.loads(events[0]["text"])
    assert events[0]["type"] == "page" and head["title"] == "heliocéntrico" and head["cached"] is False
    assert events[-1] == {"type": "done", "text": GLANCE}
    told = model.calls[0][-1]["content"]
    assert '"heliocéntrico"' in told and CONTEXT in told and "one short sentence" in told


def test_the_same_selection_costs_one_call_and_more_is_another(tmp_path):
    model = Scripted(GLANCE, MORE)
    with TestClient(create_app(settings(tmp_path), provider_of=lambda s, name: model, check=lambda t: [])) as client:
        explain(client)
        again = explain(client)
        more = explain(client, depth="more")
    assert json.loads(again[0]["text"])["cached"] is True and again[-1] == {"type": "done", "text": GLANCE}
    assert more[-1] == {"type": "done", "text": MORE}
    assert len(model.calls) == 2
    assert "asked for more" in model.calls[1][-1]["content"]


def test_a_glance_runs_as_the_explainer_role_with_no_tools(tmp_path):
    async def run(_):
        return "ok"

    tools = {"notes_read": define("notes_read", "Reading notes", "Reads notes", {}, Effect.READ, run)}
    model = Scripted(GLANCE)
    s = settings(tmp_path)
    s.models["quick"] = s.models["default"].model_copy(update={"model": "quick-one"})
    with TestClient(create_app(s, provider_of=lambda s_, name: model, check=lambda t: [], tools=tools)) as client:
        assert client.post("/models/roles/explainer", json={"model": "quick"}).json()["model"] == "quick"
        explain(client)
    assert model.models == ["quick-one"] and model.tools == [[]]


def test_explaining_can_be_turned_off(tmp_path):
    with TestClient(create_app(settings(tmp_path, explain_enabled=False), provider_of=lambda s, name: Scripted(GLANCE), check=lambda t: [])) as client:
        assert client.post("/explain", json={"text": "x"}).status_code == 404


def test_the_context_is_cut_around_the_selection_and_the_id_follows_what_was_asked():
    long = "a" * 500 + " heliocéntrico " + "b" * 500
    cut = around(long, "heliocéntrico", 100)
    assert len(cut) == 100 and "heliocéntrico" in cut
    s = Settings(explain_context_chars=100)
    assert "heliocéntrico" in message_of(s, ExplainRequest(text="heliocéntrico", context=long))
    assert explain_id("glance", "a", "b", "es") == explain_id("glance", " a ", "b", "es")
    assert len({explain_id(d, t, c, "es") for d, t, c in [("glance", "a", "b"), ("more", "a", "b"), ("glance", "a", "c"), ("glance", "x", "b")]}) == 4
