"""What a turn says before its first words (harness/loop.py, `stream_steps`): a line while the model thinks, the tool's
line as soon as the model starts writing its call, and a `step` for each call with what it does in the person's words."""

import json

import pytest

from medra.harness.agents import load_templates
from medra.harness.loop import run_turn, step_line
from medra.providers.base import Preparing, Reasoning, ToolCall
from medra.settings import Settings
from medra.tools.catalogue import build_tools

# tool: (its arguments, the Spanish step). Every reading and searching tool the general agent has without asking.
STEPS = {
    "notes_list": ({}, "Ver tus notas"),
    "notes_read": ({"name": "Compra"}, "Leer tu nota Compra"),
    "notes_search": ({"query": "vuelos"}, "Buscar «vuelos» en tus notas"),
    "web_search": ({"query": "tiempo en Vigo"}, "Buscar «tiempo en Vigo» en internet"),
    "weather_forecast": ({"place": "Vigo"}, "Mirar el tiempo en Vigo"),
}


@pytest.fixture
def tools(tmp_path):
    s = Settings(notes_dir=tmp_path / "notes", apps_dir=tmp_path / "apps", check_enabled=False)
    return s, build_tools(s)


@pytest.mark.parametrize("tool", list(STEPS))
def test_every_reading_tool_says_its_step_in_the_persons_words(tools, tool):
    s, entries = tools
    args, line = STEPS[tool]
    assert step_line(entries[tool], json.dumps(args), s, "es") == line
    english = step_line(entries[tool], json.dumps(args), s, "en")
    assert english[:1].isupper() and "{" not in english


def test_a_tool_with_no_words_says_its_own_line(tools):
    s, entries = tools
    entry = entries["notes_read"]
    assert step_line(entry, "not json", s, "es") == entry.title_in("es")


class Thinking:
    """A model that thinks, starts writing a call, calls notes_search, then answers."""

    def __init__(self):
        self.round = 0

    async def stream(self, messages, *, model, temperature=None, tools=None):
        self.round += 1
        if self.round == 1:
            yield Reasoning("Miro sus notas.")
            yield Preparing("notes_search")
            yield ToolCall("c1", "notes_search", json.dumps({"query": "vuelos"}))
            return
        yield "Nada sobre vuelos."


async def turn(settings, tools):
    return [e async for e in run_turn(load_templates()["general"], settings, Thinking(), [], "¿tengo vuelos?", None, "es-ES", tools)]


@pytest.mark.anyio
async def test_before_the_first_words_the_turn_says_it_thinks_then_what_it_does(tools):
    s, entries = tools
    events = await turn(s, entries)
    kinds = [e.type for e in events]
    first_words = kinds.index("delta")
    before = events[:first_words]
    assert [(e.type, e.text) for e in before if e.type == "status"] == [("status", "Pensando"), ("status", "Buscando en tus notas")]
    step = json.loads(next(e.text for e in before if e.type == "step"))
    assert step == {"id": "c1", "tool": "notes_search", "title": "Buscando en tus notas", "line": "Buscar «vuelos» en tus notas"}
    # The line said when the model began the call is not said again when it runs.
    assert kinds.count("status") == 2


@pytest.mark.anyio
async def test_turned_off_only_the_tools_line_is_said(tools):
    s, entries = tools
    off = s.model_copy(update={"stream_steps": False})
    events = await turn(off, entries)
    assert [e.text for e in events if e.type == "status"] == ["Buscando en tus notas"] and not any(e.type == "step" for e in events)
