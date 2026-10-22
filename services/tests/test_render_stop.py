"""A render that runs out of time stops, even when the browser left helpers holding its output. On a busy machine a
render timed out, the browser was killed but its renderer kept the pipes open, and `process.wait()` never returned:
the whole test suite hung."""

import asyncio
import os
import stat
import time

import pytest

from medra.maker import render
from medra.maker.render import Renderer
from medra.settings import Settings

# A stand-in for the browser: it starts a helper that keeps stdout open, then never answers. With `escape`, the helper
# leaves the browser's session, as a crash reporter might, so killing the session cannot reach it.
BROWSER = """#!/bin/sh
{helper} sleep 60 &
echo $! > "{pids}"
sleep 60
"""


def fake_browser(tmp_path, escape: bool) -> tuple[str, os.PathLike]:
    pids = tmp_path / "helper.pid"
    path = tmp_path / ("escaping-browser" if escape else "browser")
    path.write_text(BROWSER.format(helper="setsid" if escape else "", pids=pids))
    path.chmod(path.stat().st_mode | stat.S_IXUSR)
    return str(path), pids


def alive(pid: int) -> bool:
    try:
        os.kill(pid, 0)
    except ProcessLookupError:
        return False
    # A killed child that nobody reaped yet is gone too.
    with open(f"/proc/{pid}/stat") as f:
        return f.read().split(") ", 1)[1][0] != "Z"


@pytest.mark.anyio
@pytest.mark.parametrize("escape", [False, True], ids=["helper in the session", "helper that left the session"])
async def test_a_render_that_runs_out_of_time_stops_and_takes_its_helpers(tmp_path, monkeypatch, escape):
    monkeypatch.setattr(render, "STOP_GRACE_SECONDS", 0.5)
    browser, pids = fake_browser(tmp_path, escape)
    renderer = Renderer(Settings(app_maker_dir=tmp_path, app_maker_render_timeout_seconds=0.5), tmp_path, browser=browser)
    page = tmp_path / "page.html"
    page.write_text("<p>hola</p>")
    started = time.monotonic()
    with pytest.raises(TimeoutError):
        # The outer bound only keeps this test from hanging if the fix breaks.
        await asyncio.wait_for(renderer._browser(page, 360, 640, None), 15)
    assert time.monotonic() - started < 5
    helper = int(pids.read_text())
    try:
        assert alive(helper) is escape  # one in the session is killed with the browser
    finally:
        if escape:
            os.kill(helper, 9)
