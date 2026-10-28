"""A turn with nobody there to answer (harness/quiet.py), as live apps run it: only the listed tools that read and that the
agent allows without asking, a limit of rounds and of time, and the tools it used recorded."""

import asyncio

import pytest

from medra.harness.manifest import AgentManifest
from medra.harness.quiet import QuietError, quiet_turn, read_only
from medra.providers.base import ToolCall
from medra.server import load_agents
from medra.settings import Settings
from medra.tools.notes import notes_tools

from tests.test_loop import Scripted

LISTED = ["notes_list", "notes_read", "notes_search", "weather_forecast"]
SCREEN = 'Here you go.\n```openui-lang\nroot = Reply([Text("Dentist at 10")])\n```'


def planner() -> AgentManifest:
    return load_agents()["planner"]


def settings_in(tmp_path) -> Settings:
    return Settings(notes_dir=tmp_path / "notes")


def tools_in(settings):
    return {e.tool.name: e for e in notes_tools(settings.notes_dir, settings.max_note_bytes)}


async def turn(settings, agent, provider, names=LISTED, max_rounds=3, timeout=30.0):
    allowed = read_only(agent, tools_in(settings), names)
    return await quiet_turn(settings, agent, provider, "What matters today?", allowed, None, max_rounds, timeout, "it took too long", "app_live")


@pytest.mark.anyio
async def test_a_read_tool_runs_and_is_recorded(tmp_path):
    settings = settings_in(tmp_path)
    (tmp_path / "notes").mkdir()
    (tmp_path / "notes" / "todo.md").write_text("dentist")
    provider = Scripted(ToolCall("1", "notes_list", "{}"), SCREEN)
    text, used = await turn(settings, planner(), provider)
    assert text == SCREEN and used == ["notes_list"]
    assert {t["function"]["name"] for t in provider.offered[0]} == {"notes_list", "notes_read", "notes_search"}


@pytest.mark.anyio
async def test_a_write_tool_is_refused_and_the_run_goes_on(tmp_path):
    settings = settings_in(tmp_path)
    (tmp_path / "notes").mkdir()
    # Even an agent that has the write tool, a grant for it and the tool listed cannot use it with nobody there.
    agent = planner().model_copy(update={"tools": [*planner().tools, "notes_add"]})
    agent = AgentManifest.model_validate({**agent.model_dump(mode="json"), "grants": [{"tool": "notes_add", "permission": "allow"}]})
    provider = Scripted(ToolCall("1", "notes_add", '{"name": "x", "text": "y"}'), SCREEN)
    _, used = await turn(settings, agent, provider, [*LISTED, "notes_add"])
    assert used == [] and not (tmp_path / "notes" / "x.md").exists()
    assert "notes_add" not in {t["function"]["name"] for t in provider.offered[0]}
    assert "no tool called notes_add" in provider.calls[1][-1]["content"]


@pytest.mark.anyio
async def test_a_tool_that_would_ask_does_not_run_even_if_listed(tmp_path):
    settings = settings_in(tmp_path)
    agent = planner().model_copy(update={"tools": [*planner().tools, "notes_add"]})
    provider = Scripted(ToolCall("1", "notes_add", '{"name": "x", "text": "y"}'), SCREEN)
    await turn(settings, agent, provider, ["notes_list", "notes_add"])
    assert not (tmp_path / "notes" / "x.md").exists()


@pytest.mark.anyio
async def test_the_round_limit_is_the_caller_s(tmp_path):
    settings = settings_in(tmp_path)
    provider = Scripted(ToolCall("1", "notes_list", "{}"), SCREEN)
    await turn(settings, planner(), provider, max_rounds=1)
    assert provider.offered[0] is not None and provider.offered[1] is None


@pytest.mark.anyio
async def test_a_turn_that_takes_too_long_raises_the_caller_s_words(tmp_path):
    class Slow:
        async def stream(self, messages, *, model, temperature=None, tools=None):
            await asyncio.sleep(5)
            yield "x"

    with pytest.raises(QuietError, match="it took too long"):
        await turn(settings_in(tmp_path), planner(), Slow(), timeout=0.05)
