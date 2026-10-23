import json

import httpx
import pytest

from medra.harness.loop import run_turn
from medra.harness.manifest import AgentManifest, Effect, Grant, Permission
from medra.providers.base import ToolCall
from medra.settings import Settings
from medra.tools.notes import notes_tools
from medra.tools.registry import define, for_model
from medra.tools.weather import weather_tools

from tests.test_loop import Scripted


def agent(**kw) -> AgentManifest:
    base = dict(id="t", name="T", icon="bot", description="t", tools=["notes_read", "weather_forecast", "notes_search"])
    return AgentManifest(**{**base, **kw})


async def turn(provider, tools, **kw):
    return [e async for e in run_turn(kw.pop("agent", agent()), Settings(), provider, [], "hi", tools=tools, **kw)]


def entries(tmp_path):
    (tmp_path / "gym.md").write_text("Tuesday 18:00 boxing\nWednesday rest\n")
    return {e.tool.name: e for e in notes_tools(tmp_path)}


@pytest.mark.anyio
async def test_a_read_tool_runs_and_its_result_goes_back_to_the_model(tmp_path):
    provider = Scripted(ToolCall("1", "notes_read", json.dumps({"name": "gym"})), "You box on Tuesday.")
    events = await turn(provider, entries(tmp_path))
    assert [e.type for e in events if e.type != "delta"] == ["step", "status", "done"]
    assert [e.text for e in events if e.type == "status"] == ["Reading a note"]
    tool_message = provider.calls[1][-1]
    assert tool_message["role"] == "tool" and "Tuesday 18:00 boxing" in tool_message["content"]
    assert events[-1].text == "You box on Tuesday."


@pytest.mark.anyio
async def test_a_tool_that_would_ask_does_not_run_and_the_model_is_told(tmp_path):
    ran: list[dict] = []

    async def run(args):
        ran.append(args)
        return "sent"

    tools = {"mail_send": define("mail_send", "Sending", "Send a mail", {}, Effect.EXTERNAL, run)}
    provider = Scripted(ToolCall("1", "mail_send", "{}"), "I could not send it.")
    await turn(provider, tools, agent=agent(tools=["mail_send"]))
    assert ran == [] and "needs the person's approval" in provider.calls[1][-1]["content"]


@pytest.mark.anyio
async def test_a_grant_lets_an_external_tool_run(tmp_path):
    async def run(args):
        return "sent"

    tools = {"mail_send": define("mail_send", "Sending", "Send a mail", {}, Effect.EXTERNAL, run)}
    provider = Scripted(ToolCall("1", "mail_send", "{}"), "Sent.")
    granted = agent(tools=["mail_send"], grants=[Grant(tool="mail_send", permission=Permission.ALLOW)])
    await turn(provider, tools, agent=granted)
    assert provider.calls[1][-1]["content"] == "sent"


@pytest.mark.anyio
async def test_a_tool_outside_the_agents_list_is_refused_and_never_offered(tmp_path):
    provider = Scripted(ToolCall("1", "notes_list", "{}"), "ok")
    await turn(provider, entries(tmp_path), agent=agent(tools=["notes_read"]))
    assert [t["function"]["name"] for t in provider.offered[0]] == ["notes_read"]
    assert "There is no tool called notes_list" in provider.calls[1][-1]["content"]


@pytest.mark.anyio
async def test_bad_arguments_and_failures_are_answers_not_crashes(tmp_path):
    provider = Scripted(ToolCall("1", "notes_read", "{}"), ToolCall("2", "notes_read", "not json"), "ok")
    await turn(provider, entries(tmp_path))
    assert "were not valid" in provider.calls[1][-1]["content"] and "were not valid" in provider.calls[2][-1]["content"]


@pytest.mark.anyio
async def test_the_rounds_of_tools_have_a_limit_which_is_a_setting(tmp_path):
    provider = Scripted(*[ToolCall(str(i), "notes_list", "{}") for i in range(2)], "done")
    events = [e async for e in run_turn(agent(tools=["notes_list"]), Settings(max_tool_rounds=2), provider, [], "hi", tools=entries(tmp_path))]
    assert events[-1].text == "done" and provider.offered[2] is None


@pytest.mark.anyio
async def test_notes_cannot_reach_outside_their_folder(tmp_path):
    (tmp_path / "secret.txt").write_text("x")
    read = {e.tool.name: e for e in notes_tools(tmp_path / "notes")}["notes_read"]
    assert "no note called" in await read.run({"name": "../secret"})


@pytest.mark.anyio
async def test_the_weather_reads_open_meteo():
    def handler(request: httpx.Request) -> httpx.Response:
        if "geocoding" in request.url.host:
            return httpx.Response(200, json={"results": [{"name": "Vigo", "country_code": "ES", "latitude": 42.2, "longitude": -8.7}]})
        return httpx.Response(200, json={"daily": {"time": ["2026-10-17", "2026-10-18"], "temperature_2m_min": [10, 11], "temperature_2m_max": [17, 18], "precipitation_sum": [2.0, 0.0]}, "hourly": {"time": ["2026-10-17T17:00"], "temperature_2m": [16], "precipitation_probability": [80]}})

    tool = weather_tools(transport=httpx.MockTransport(handler))[0]
    out = await tool.run({"place": "Vigo"})
    assert "Vigo, ES" in out and "2.0 mm of rain" in out and "17:00 16 80" in out


def test_the_tools_are_offered_to_the_model_in_its_format():
    offered = for_model([define("a_b", "T", "Does a thing", {"x": {"type": "string"}}, Effect.READ, lambda a: None, ["x"])])
    assert offered[0]["function"]["parameters"]["required"] == ["x"]


@pytest.mark.anyio
async def test_a_tool_that_asks_waits_for_the_person_and_runs_when_allowed(tmp_path):
    import asyncio

    from medra.harness.approvals import Approvals

    tools = {e.tool.name: e for e in notes_tools(tmp_path)}
    approvals = Approvals()
    provider = Scripted(ToolCall("1", "notes_add", json.dumps({"name": "gym", "text": "Friday 18:00"})), "Saved.")
    seen = []

    async def person():
        while not seen:
            await asyncio.sleep(0.01)
        approvals.answer(seen[0], True)

    task = asyncio.create_task(person())
    events = []
    async for e in run_turn(agent(tools=["notes_add"]), Settings(), provider, [], "hi", tools=tools, approvals=approvals):
        events.append(e)
        if e.type == "ask":
            seen.append(json.loads(e.text)["id"])
    await task
    ask = next(e for e in events if e.type == "ask")
    assert json.loads(ask.text)["detail"] == "Friday 18:00"
    assert json.loads(ask.text)["title"].endswith("wants to keep this in gym")
    assert (tmp_path / "gym.md").read_text() == "Friday 18:00\n"
    assert events[-1].text == "Saved."


@pytest.mark.anyio
async def test_a_no_or_silence_means_the_tool_does_not_run(tmp_path):
    import asyncio

    from medra.harness.approvals import Approvals

    tools = {e.tool.name: e for e in notes_tools(tmp_path)}
    approvals = Approvals()
    provider = Scripted(ToolCall("1", "notes_add", json.dumps({"name": "gym", "text": "x"})), "Ok, not saved.")
    events = []
    async for e in run_turn(agent(tools=["notes_add"]), Settings(approval_seconds=0.05), provider, [], "hi", tools=tools, approvals=approvals):
        events.append(e)
    assert not (tmp_path / "gym.md").exists()
    # Silence is not a no: the model is told nobody answered, and the log keeps it as expired (wake/away.py reads it).
    assert "Nobody answered" in provider.calls[1][-1]["content"] and "chose not to allow" not in provider.calls[1][-1]["content"]
    assert json.loads(next(e for e in events if e.type == "answered").text)["expired"] == "expired"
    assert approvals.answer("ask1", True) is False


@pytest.mark.anyio
async def test_a_busy_weather_service_is_tried_again_and_the_biggest_place_wins():
    calls = {"forecast": 0}

    def handler(request: httpx.Request) -> httpx.Response:
        if "geocoding" in request.url.host:
            return httpx.Response(200, json={"results": [{"name": "Lisboa", "country_code": "MZ", "latitude": -1, "longitude": 1, "population": 500}, {"name": "Lisbon", "country_code": "PT", "latitude": 38.7, "longitude": -9.1, "population": 500000}]})
        calls["forecast"] += 1
        if calls["forecast"] == 1:
            return httpx.Response(503)
        return httpx.Response(200, json={"daily": {"time": ["2026-10-17"], "temperature_2m_min": [12], "temperature_2m_max": [20], "precipitation_sum": [0.0]}, "hourly": {"time": ["2026-10-17T12:00"], "temperature_2m": [19], "precipitation_probability": [5]}})

    out = await weather_tools(transport=httpx.MockTransport(handler))[0].run({"place": "Lisboa"})
    assert "Lisbon, PT" in out and calls["forecast"] == 2
