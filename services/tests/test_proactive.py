import asyncio
import json
from datetime import date, datetime, timezone

import pytest
from fastapi.testclient import TestClient

import medra.proactive as proactive
from medra.harness.manifest import AgentManifest
from medra.providers.base import ToolCall
from medra.proactive import ProactiveError, next_run, prepare_day_card, read_card, run_schedule
from medra.server import create_app, load_agents
from medra.settings import Settings
from medra.tools.notes import notes_tools

from tests.test_loop import Scripted

DAY = date(2026, 10, 17)
SCREEN = 'Here you go.\n```openui-lang\nroot = Reply([Text("Dentist at 10")])\n```'


def planner() -> AgentManifest:
    return load_agents()["planner"]


def settings_in(tmp_path, **more) -> Settings:
    return Settings(proactive_dir=tmp_path / "cards", notes_dir=tmp_path / "notes", **more)


def tools_in(settings):
    return {e.tool.name: e for e in notes_tools(settings.notes_dir, settings.max_note_bytes)}


@pytest.mark.anyio
async def test_a_card_is_made_stored_and_returned_without_the_model_the_second_time(tmp_path):
    settings = settings_in(tmp_path)
    provider = Scripted(SCREEN)
    card = await prepare_day_card(settings, planner(), provider, DAY, tools_in(settings))
    assert card["date"] == "2026-10-17" and card["agent"] == "planner" and card["tools_used"] == []
    assert card["screen"] == 'root = Reply([Text("Dentist at 10")])' and card["created_at"]
    assert json.loads((tmp_path / "cards" / "2026-10-17.json").read_text()) == card
    again = await prepare_day_card(settings, planner(), Scripted(), DAY, tools_in(settings))
    assert again == card and len(provider.calls) == 1


@pytest.mark.anyio
async def test_another_date_gets_its_own_card_and_force_replaces_one(tmp_path):
    settings = settings_in(tmp_path)
    await prepare_day_card(settings, planner(), Scripted('root = Text("a")'), DAY)
    other = await prepare_day_card(settings, planner(), Scripted('root = Text("b")'), date(2026, 10, 18))
    assert other["screen"] == 'root = Text("b")'
    forced = await prepare_day_card(settings, planner(), Scripted('root = Text("c")'), DAY, force=True)
    assert read_card(settings, DAY)["screen"] == forced["screen"] == 'root = Text("c")'


@pytest.mark.anyio
async def test_a_read_tool_runs_and_is_recorded(tmp_path):
    settings = settings_in(tmp_path)
    (tmp_path / "notes").mkdir()
    (tmp_path / "notes" / "todo.md").write_text("dentist")
    provider = Scripted(ToolCall("1", "notes_list", "{}"), SCREEN)
    card = await prepare_day_card(settings, planner(), provider, DAY, tools_in(settings))
    assert card["tools_used"] == ["notes_list"]
    assert {t["function"]["name"] for t in provider.offered[0]} == {"notes_list", "notes_read", "notes_search"}


@pytest.mark.anyio
async def test_a_write_tool_is_refused_and_the_run_goes_on(tmp_path):
    settings = settings_in(tmp_path)
    (tmp_path / "notes").mkdir()
    # Even an agent that has the write tool and a grant for it cannot use it in a proactive run.
    agent = planner().model_copy(update={"tools": [*planner().tools, "notes_add"]})
    agent = AgentManifest.model_validate({**agent.model_dump(mode="json"), "grants": [{"tool": "notes_add", "permission": "allow"}]})
    provider = Scripted(ToolCall("1", "notes_add", '{"name": "x", "text": "y"}'), SCREEN)
    card = await prepare_day_card(settings, agent, provider, DAY, tools_in(settings))
    assert card["tools_used"] == [] and not (tmp_path / "notes" / "x.md").exists()
    assert "notes_add" not in {t["function"]["name"] for t in provider.offered[0]}
    assert "no tool called notes_add" in provider.calls[1][-1]["content"]


@pytest.mark.anyio
async def test_a_tool_that_would_ask_does_not_run_even_if_listed(tmp_path):
    settings = settings_in(tmp_path, proactive_tools=["notes_list", "notes_add"])
    agent = planner().model_copy(update={"tools": [*planner().tools, "notes_add"]})
    provider = Scripted(ToolCall("1", "notes_add", '{"name": "x", "text": "y"}'), SCREEN)
    await prepare_day_card(settings, agent, provider, DAY, tools_in(settings))
    assert not (tmp_path / "notes" / "x.md").exists()


@pytest.mark.anyio
async def test_the_step_limit_comes_from_the_settings(tmp_path):
    settings = settings_in(tmp_path, proactive_max_rounds=1)
    provider = Scripted(ToolCall("1", "notes_list", "{}"), SCREEN)
    await prepare_day_card(settings, planner(), provider, DAY, tools_in(settings))
    assert provider.offered[0] is not None and provider.offered[1] is None


@pytest.mark.anyio
async def test_a_run_that_takes_too_long_stores_nothing(tmp_path):
    class Slow:
        async def stream(self, messages, *, model, temperature=None, tools=None):
            await asyncio.sleep(5)
            yield "x"

    settings = settings_in(tmp_path, proactive_timeout_seconds=0.05)
    with pytest.raises(ProactiveError):
        await prepare_day_card(settings, planner(), Slow(), DAY)
    assert read_card(settings, DAY) is None


@pytest.mark.anyio
async def test_an_empty_answer_stores_nothing(tmp_path):
    settings = settings_in(tmp_path)
    with pytest.raises(ProactiveError):
        await prepare_day_card(settings, planner(), Scripted("  "), DAY)
    assert read_card(settings, DAY) is None


@pytest.mark.anyio
async def test_a_failed_write_leaves_no_card_and_no_stray_file(tmp_path, monkeypatch):
    settings = settings_in(tmp_path)

    def broken(src, dst):
        raise OSError("disk")

    monkeypatch.setattr(proactive.os, "replace", broken)
    with pytest.raises(OSError):
        await prepare_day_card(settings, planner(), Scripted(SCREEN), DAY)
    assert list((tmp_path / "cards").iterdir()) == []


@pytest.mark.anyio
async def test_a_kept_card_survives_a_failed_refresh(tmp_path):
    settings = settings_in(tmp_path)
    first = await prepare_day_card(settings, planner(), Scripted(SCREEN), DAY)
    with pytest.raises(ProactiveError):
        await prepare_day_card(settings, planner(), Scripted(" "), DAY, force=True)
    assert read_card(settings, DAY) == first


@pytest.mark.anyio
async def test_the_standing_instruction_is_a_setting(tmp_path):
    settings = settings_in(tmp_path, prompts={"proactive_day": "Prepare {date}."})
    provider = Scripted(SCREEN)
    await prepare_day_card(settings, planner(), provider, DAY)
    assert provider.calls[0][-1] == {"role": "user", "content": "Prepare 2026-10-17."}


def test_next_run_is_today_when_the_time_has_not_come_and_tomorrow_when_it_has():
    tz = timezone.utc
    assert next_run(datetime(2026, 10, 17, 6, 0, tzinfo=tz), "07:30") == datetime(2026, 10, 17, 7, 30, tzinfo=tz)
    assert next_run(datetime(2026, 10, 17, 7, 30, tzinfo=tz), "07:30") == datetime(2026, 10, 18, 7, 30, tzinfo=tz)
    assert next_run(datetime(2026, 12, 31, 23, 0, tzinfo=tz), "00:05") == datetime(2027, 1, 1, 0, 5, tzinfo=tz)


def test_the_time_must_be_a_clock_time():
    with pytest.raises(ValueError):
        Settings(proactive_time="25:00")


@pytest.mark.anyio
async def test_the_schedule_prepares_for_that_day_and_survives_a_failure():
    tz = timezone.utc
    moments = iter(
        [
            datetime(2026, 10, 17, 6, 0, tzinfo=tz),
            datetime(2026, 10, 17, 7, 0, tzinfo=tz),
            datetime(2026, 10, 17, 7, 0, 1, tzinfo=tz),
            datetime(2026, 10, 17, 7, 1, tzinfo=tz),
        ]
    )
    slept, prepared = [], []

    async def sleep(seconds):
        slept.append(seconds)
        if len(slept) == 2:
            raise asyncio.CancelledError

    async def prepare(day):
        prepared.append(day)
        raise RuntimeError("the model was down")

    with pytest.raises(asyncio.CancelledError):
        await run_schedule(Settings(proactive_time="07:00"), prepare, now=lambda: next(moments), sleep=sleep)
    assert slept[0] == 3600 and prepared == [date(2026, 10, 17)]


def app_with(tmp_path, provider=None, **more):
    settings = settings_in(tmp_path, **more)
    provider = provider or Scripted(SCREEN)
    return create_app(settings, provider_of=lambda s, name: provider, tools=tools_in(settings)), provider


def test_when_disabled_both_endpoints_answer_404_and_the_model_is_not_called(tmp_path):
    app, provider = app_with(tmp_path, proactive_enabled=False)
    client = TestClient(app)
    assert client.get("/proactive/today").status_code == 404
    assert client.post("/proactive/refresh").status_code == 404
    assert provider.calls == []


def test_today_makes_the_card_once(tmp_path):
    app, provider = app_with(tmp_path)
    client = TestClient(app)
    first = client.get("/proactive/today")
    assert first.status_code == 200 and first.json()["date"] == date.today().isoformat()
    assert client.get("/proactive/today").json() == first.json() and len(provider.calls) == 1


def test_refresh_is_rate_limited_and_replaces_the_card(tmp_path):
    app, _ = app_with(tmp_path, Scripted(SCREEN, 'root = Text("new")'), proactive_refresh_seconds=3600)
    client = TestClient(app)
    client.get("/proactive/today")
    second = client.post("/proactive/refresh")
    assert second.status_code == 200 and second.json()["screen"] == 'root = Text("new")'
    limited = client.post("/proactive/refresh")
    assert limited.status_code == 429 and int(limited.headers["retry-after"]) > 0


def test_the_endpoints_ask_for_the_token_like_chat(tmp_path):
    app, provider = app_with(tmp_path, auth_token="s3cret")
    client = TestClient(app)
    assert client.get("/proactive/today").status_code == 401
    assert client.post("/proactive/refresh").status_code == 401
    assert provider.calls == []
    assert client.get("/proactive/today", headers={"Authorization": "Bearer s3cret"}).status_code == 200


def test_an_unknown_agent_and_a_failing_run_answer_cleanly(tmp_path):
    app, _ = app_with(tmp_path, proactive_agent="nobody")
    assert TestClient(app).get("/proactive/today").status_code == 404
    app, _ = app_with(tmp_path, Scripted("  "))
    assert TestClient(app).get("/proactive/today").status_code == 503
