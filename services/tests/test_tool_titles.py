"""Every tool's title, which is what the status line says while it runs, comes in the person's language."""

import json

import pytest

from medra.harness.loop import conversation_language, run_turn
from medra.providers.base import ToolCall
from medra.settings import Settings
from medra.tools.app_data import ACTIONS
from medra.tools.catalogue import build_tools

from tests.test_loop import Scripted
from tests.test_tools import agent, entries

LANGUAGES = ["en", "es"]


def every_tool(tmp_path):
    return build_tools(Settings(notes_dir=tmp_path / "notes", apps_dir=tmp_path / "apps", web_enabled=True, apps_enabled=True))


def test_every_tool_has_a_title_in_english_and_spanish(tmp_path):
    tools = every_tool(tmp_path)
    assert len(tools) >= 12
    for name, entry in tools.items():
        for language in LANGUAGES:
            assert (entry.titles or {}).get(language), f"{name} has no title in {language}"
        assert entry.title_in("es") != entry.title_in("en"), f"{name} says the same in Spanish and English"


def test_a_title_is_picked_by_the_code_of_the_language_and_falls_back_to_english(tmp_path):
    notes = every_tool(tmp_path)["notes_list"]
    assert notes.title_in("es-ES") == notes.title_in("es_ES") == notes.title_in("es") == "Mirando tus notas"
    assert notes.title_in("fr") == notes.title_in(None) == "Looking at your notes"


def test_every_question_has_its_words_in_each_language():
    words = Settings().tool_questions
    assert {f"app_data.{a}" for a in ACTIONS} <= set(words)
    for key, by_language in words.items():
        assert set(LANGUAGES) <= set(by_language), key
    for language in LANGUAGES:
        assert language in Settings().ask_title and language in Settings().ask_always


def test_the_conversation_s_language_is_the_fixed_one_or_the_phone_s():
    assert conversation_language(Settings(), "es-ES") == "es"
    assert conversation_language(Settings(language="en"), "es-ES") == "en"
    # A language written as a name is for the model; the phone's language picks the words.
    assert conversation_language(Settings(language="Spanish"), "es-ES") == "es"
    assert conversation_language(Settings(), None) == "en"


@pytest.mark.anyio
async def test_the_status_line_says_what_runs_in_the_phone_s_language(tmp_path):
    provider = Scripted(ToolCall("1", "notes_read", json.dumps({"name": "gym"})), "Boxeas el martes.")
    events = [e async for e in run_turn(agent(), Settings(), provider, [], "hola", locale="es-ES", tools=entries(tmp_path))]
    assert [e.text for e in events if e.type == "status"] == ["Leyendo una nota"]
