"""A build that fails says what failed and offers to try again. In Jose's conversation "Hazme una app para guardar los
libros que leo" the builder patched, tried and looked at the app until its 30 steps ran out, never reached app_deliver,
and Medra said only that "the service failed", after calling it a second time on its own. The builder is now told when
its steps are running out, and a failure carries its reason to the calling agent and into the log."""

import json
from datetime import date

import pytest

from medra.apps.book import AppBook
from medra.check import library_reader
from medra.harness.loop import run_turn
from medra.harness.runs import CURRENT, Runs, Scope
from medra.maker import agent as maker_agent
from medra.maker.agent import delegate_tools, run_job
from medra.providers.base import ToolCall
from medra.server import load_agents
from medra.settings import Settings

from tests.test_loop import Scripted
from tests.test_maker import StubRenderer

pytestmark = pytest.mark.skipif(library_reader(Settings()) is None, reason="the builder's checks need Node and the library's bundle")


def call(tool, **args) -> ToolCall:
    return ToolCall(tool, tool, json.dumps(args, ensure_ascii=False))


def settings(tmp_path, **kw) -> Settings:
    return Settings(
        apps_dir=tmp_path / "apps",
        notes_dir=tmp_path / "notes",
        agents_dir=tmp_path / "agents",
        app_maker_dir=tmp_path / "maker",
        conversations_dir=tmp_path / "conversations",
        app_plan="never",
        **kw,
    )


# The builder as it went in Jose's logs: it starts the app, checks, tries and looks, and keeps changing it.
POLISHING = [
    call("app_new", template="checklist", params={"what": "Libros"}, language="es"),
    call("app_check"),
    call("app_patch", target="screen", old="x", new="y"),
    call("app_look"),
    call("app_patch", target="screen", old="y", new="z"),
    call("app_try", calls=[]),
]


@pytest.mark.anyio
async def test_the_builder_is_told_when_its_steps_run_out(tmp_path):
    cfg = settings(tmp_path, app_maker_max_steps=6, app_maker_steps_warning=2)
    provider = Scripted(*POLISHING, "Casi está.")
    job = await run_job(cfg, AppBook(cfg, today=date(2026, 10, 19)), lambda s, n: provider, library_reader(cfg), set(), "una app para los libros", "es", renderer=StubRenderer())
    told = [m["content"] for m in provider.calls[4] if m["role"] == "tool"]
    assert "2 more tool steps" in told[-1]
    # Only once, and not before.
    assert not any("more tool steps" in m["content"] for m in provider.calls[3] if m["role"] == "tool")
    assert sum("more tool steps" in (m.get("content") or "") for m in provider.calls[-1] if m["role"] == "tool") == 1
    assert job.app is None and job.why == "steps"


@pytest.mark.anyio
async def test_a_turn_that_ran_out_of_steps_says_so_when_it_ends():
    provider = Scripted(call("nothing_here"), "Sin pasos.")
    events = [e async for e in run_turn(load_agents()["general"], Settings(max_tool_rounds=1), provider, [], "hola")]
    assert events[-1].type == "done" and events[-1].cause == "steps"
    plain = [e async for e in run_turn(load_agents()["general"], Settings(), Scripted("Hola."), [], "hola")]
    assert plain[-1].cause == ""


@pytest.mark.anyio
@pytest.mark.parametrize(
    "why, kw, script, says",
    [
        ("steps", {"app_maker_max_steps": 3}, [*POLISHING[:3], "Me faltó entregarla."], "used all its 3 steps"),
        ("not_delivered", {}, [POLISHING[0], "Lo dejo aquí."], "stopped without delivering"),
        ("error", {}, [RuntimeError("boom")], "failed on the server (RuntimeError)"),
    ],
    ids=["steps", "not-delivered", "error"],
)
async def test_a_failed_build_says_what_failed_and_offers_to_try_again(tmp_path, monkeypatch, why, kw, script, says):
    cfg = settings(tmp_path, **kw)
    book = AppBook(cfg, today=date(2026, 10, 19))

    class Failing(Scripted):
        async def stream(self, messages, **kwargs):
            if isinstance(self.answers[0], Exception):
                raise self.answers.pop(0)
            async for item in super().stream(messages, **kwargs):
                yield item

    provider = Failing(*script)
    monkeypatch.setattr(maker_agent, "Renderer", lambda s, f: StubRenderer())
    runs = Runs(cfg.conversations_dir)
    await runs.append("c1", "message", "Hazme una app para guardar los libros que leo", "r1")
    token = CURRENT.set(Scope(runs, "c1", "r1"))
    try:
        make = {e.tool.name: e for e in delegate_tools(cfg, book, lambda s, n: provider, library_reader(cfg), set())}["make_app"]
        told = await make.run({"request": "una app para guardar los libros que leo", "language": "es"})
    finally:
        CURRENT.reset(token)
    assert says in told
    assert "offer to try again" in told and "unless they say yes" in told
    assert getattr(told, "facts", None) is None and book.listing() == []
    end = [json.loads(e["text"]) for e in runs.events("c1") if e["type"] == "work_end"][-1]
    assert end["ok"] is False and end["why"] == why
