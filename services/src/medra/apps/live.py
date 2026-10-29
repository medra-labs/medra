"""Live apps: their data comes from a source read again on a schedule, not from a note.

Three sources ship. The weather reads the forecast (no model call), and the app's screen is the template's own program
filled with it. The panel views (sleep, workouts, code, home, correlations) read the person's own figures through one
rule (apps/panel.py), also with no model call. A live screen runs the agent named in `app_live_agent`, with only the tools that read and that the
agent allows without asking (a quiet turn, harness/quiet.py), and keeps the screen and the widget it
wrote once the reader has passed them. Each app keeps its last good result, with the time it was made, in
`apps_dir/live/<id>.json`. A try that fails keeps that result and records when it failed, so the person sees the
last screen and when it was made, never an empty page.

A filled app with its weather on (Tu día, apps/day_weather.py) keeps a forecast the same way, for the person's place,
read again every `fill.weather_minutes` by the same schedule and on open, with no model call.

Opening an app (GET /apps/{id}) makes a new result when the last one is older than the app's interval; a forced
refresh makes one now. One run per app at a time, and a second request waits for the first and gets its result.
"""

import asyncio
import logging
import re
from collections.abc import Callable
from datetime import datetime
from typing import Any

from medra.apps.book import AppBook, Instance, moment
from medra.apps.panel import PANEL_VIEWS, PanelSources
from medra.apps.template import AppError
from medra.harness.loop import Check
from medra.harness.manifest import AgentManifest
from medra.harness.quiet import QuietError, quiet_turn, read_only
from medra.providers.base import ModelProvider
from medra.settings import Settings
from medra.tools.registry import ToolEntry
from medra.tools.weather import Forecast

log = logging.getLogger("medra")

BLOCKS = re.compile(r"```openui-lang\n(.*?)(?:```|\Z)", re.DOTALL)


class LiveError(Exception):
    """A refresh that produced nothing to show. The message is safe to show; `key` names the kind (not_found, failed)."""

    def __init__(self, message: str, key: str = "failed"):
        super().__init__(message)
        self.key = key


def blocks_of(text: str) -> list[str]:
    return [b.strip() for b in BLOCKS.findall(text) if b.strip()]


def screen_and_widget(check: Check | None) -> Check:
    """The reader for a live screen's answer: two blocks, the screen and the widget, each read by the library's reader,
    and a widget with a Stat in it. Its faults go back to the model like a chat screen's."""

    def read(text: str) -> list[str]:
        blocks = blocks_of(text)
        faults = []
        if len(blocks) < 2:
            faults.append(f"the answer has {len(blocks)} openui-lang blocks and needs two: the screen first, then the widget")
        if blocks[1:2] and "Stat(" not in blocks[1]:
            faults.append("widget: it needs one Stat with the figure that matters")
        if check:
            for name, block in zip(("screen", "widget"), blocks[:2], strict=False):
                faults += [f"{name}: {f}" for f in check(f"```openui-lang\n{block}\n```")]
        return faults

    return read


async def make_live_screen(
    settings: Settings,
    agent: AgentManifest,
    provider: ModelProvider,
    tools: dict[str, ToolEntry],
    check: Check | None,
    app: Instance,
    now: datetime,
) -> dict[str, Any]:
    """One run of the agent for a live screen: `{screen, widget, tools_used}`, or LiveError."""
    instruction = str(app.params.get("instruction") or "").strip() or app.name
    message = settings.prompts.live_app.format(name=app.name, instruction=instruction, date=now.date().isoformat(), time=now.strftime("%H:%M"), language=app.lang)
    allowed = read_only(agent, tools, settings.app_live_tools)
    reader = screen_and_widget(check)
    try:
        text, used = await quiet_turn(settings, agent, provider, message, allowed, reader, settings.app_live_max_rounds, settings.app_live_timeout_seconds, "the screen took too long", "app_live")
    except QuietError as error:
        raise LiveError(str(error)) from error
    blocks = blocks_of(text)
    if not blocks:
        raise LiveError("the agent wrote no screen")
    screen, widget = blocks[0], blocks[1] if len(blocks) > 1 else None
    if check and check(f"```openui-lang\n{screen}\n```"):
        raise LiveError("the screen still had faults after it was corrected")
    if widget is not None and (("Stat(" not in widget) or (check and check(f"```openui-lang\n{widget}\n```"))):
        widget = None  # the template's own widget stands in
    return {"screen": screen, "widget": widget, "tools_used": used}


class LiveApps:
    """Makes the results of live apps, on demand and on a schedule, and keeps them in the app book."""

    def __init__(
        self,
        settings: Settings,
        book: AppBook,
        forecast: Forecast,
        agent: Callable[[], AgentManifest | None],
        provider_of: Callable[[AgentManifest], ModelProvider],
        tools: dict[str, ToolEntry],
        check: Check | None,
        signals=None,
    ):
        self.settings = settings
        self.book = book
        self.forecast = forecast
        self.agent = agent
        self.provider_of = provider_of
        self.tools = tools
        self.check = check
        # Told when a live app made its screen again (medra/wake/signals.py).
        self.signals = signals
        # Where the panel views read their figures (apps/panel.py); the server gives it once learning is set up.
        self.panel: PanelSources | None = None
        # The person's place for a filled app that shows the weather (Tu día): the one the routines' weather read uses.
        self.place: Callable[[], str | None] = lambda: None
        self.locks: dict[str, asyncio.Lock] = {}

    async def get(self, app_id: str) -> dict[str, Any]:
        """The app as GET /apps/{id} sends it, with a new result first when a live app's is missing or old."""
        app = self.book.instance(app_id)
        # An app with its own screen draws itself; asking its source for a new screen would only be thrown away.
        if self.book.refreshes(app) and app.state == "active" and not app.screen and self.book.due(app):
            await self.refresh(app_id)
        elif self.weather_due(app):
            await self.refresh_weather(app_id)
        return self.book.get(app_id)

    # --- the weather a filled app draws first (apps/day_weather.py) ----------------------------------------------

    def weather_due(self, app: Instance) -> bool:
        """Whether a filled app that shows the weather should read its forecast again: none yet, older than
        `fill.weather_minutes`, or about another place than the person's now. Not right after a failed try."""
        if app.state != "active" or not self.book.shows_weather(app):
            return False
        snap = self.book.snapshot(app.id)
        place = self.place()
        if not place:
            return False
        moved = bool(snap) and snap.get("forecast") is not None and (snap or {}).get("asked") != place
        return self.book.due(app, snap) or (moved and not self._just_failed(snap))

    def _just_failed(self, snap: dict[str, Any] | None) -> bool:
        failed = moment((snap or {}).get("failed_at"))
        return failed is not None and (self.book.now() - failed).total_seconds() < self.settings.app_live_retry_seconds

    async def refresh_weather(self, app_id: str) -> dict[str, Any] | None:
        """Reads the forecast of a filled app that shows the weather, once at a time. A read that fails keeps the last
        forecast, with when it was read, and says when it failed. Gives back what is kept."""
        lock = self.locks.setdefault(app_id, asyncio.Lock())
        async with lock:
            app = self.book.instance(app_id)
            if not self.weather_due(app):
                return self.book.snapshot(app_id)
            previous = self.book.snapshot(app_id) or {}
            now = self.book.now()
            place = self.place() or ""
            try:
                found = await self.forecast(place, "celsius")
                if found is None:
                    raise LiveError(f"no place called {place}", "not_found")
            except LiveError as error:
                self._failed(app, previous, now, str(error), error.key)
                return self.book.snapshot(app_id)
            except Exception as error:
                log.exception("reading the weather of %s failed", app_id)
                self._failed(app, previous, now, type(error).__name__, "failed")
                return self.book.snapshot(app_id)
            kept = {"made_at": self.book.now().isoformat(timespec="seconds"), "asked": place, "forecast": found}
            self.book.save_snapshot(app_id, kept)
            return kept

    async def refresh(self, app_id: str, force: bool = False) -> dict[str, Any]:
        """A new result for a live app, unless [force] is off and another request made one while this one waited."""
        app = self.book.instance(app_id)
        if not self.book.refreshes(app):
            return self.book.get(app_id)
        lock = self.locks.setdefault(app_id, asyncio.Lock())
        async with lock:
            app = self.book.instance(app_id)
            if force or self.book.due(app):
                await self._make(app)
        return self.book.get(app_id)

    async def _make(self, app: Instance) -> None:
        previous = self.book.snapshot(app.id) or {}
        now = self.book.now()
        try:
            view = self.book.template(app.template).view
            if view == "weather":
                made = await self._weather(app)
            elif view in PANEL_VIEWS:
                made = await self._panel(app)
            else:
                made = await self._screen(app, now)
        except LiveError as error:
            self._failed(app, previous, now, str(error), error.key)
            return
        except Exception as error:  # a source that fails keeps the last result; the cause goes to the log
            log.exception("refreshing the app %s failed", app.id)
            self._failed(app, previous, now, type(error).__name__, "failed")
            return
        self.book.save_snapshot(app.id, {"made_at": self.book.now().isoformat(timespec="seconds"), **made})
        if self.signals is not None:
            self.signals.emit("live_app_refreshed", app=app.id)

    def _failed(self, app: Instance, previous: dict[str, Any], now: datetime, error: str, key: str) -> None:
        log.warning("the app %s could not be refreshed: %s", app.id, error)
        self.book.save_snapshot(app.id, {**previous, "failed_at": now.isoformat(timespec="seconds"), "error": error, "error_key": key})

    async def _weather(self, app: Instance) -> dict[str, Any]:
        place = str(app.params.get("place") or "")
        found = await self.forecast(place, str(app.params.get("units") or "celsius"))
        if found is None:
            raise LiveError(f"no place called {place}", "not_found")
        return {"forecast": found}

    async def _panel(self, app: Instance) -> dict[str, Any]:
        if self.panel is None:
            raise LiveError("the panel's sources are not set up on this server")
        template = self.book.template(app.template)
        return {"panel": await self.panel.figures(template.view, app.params, template.numbers)}

    async def _screen(self, app: Instance, now: datetime) -> dict[str, Any]:
        agent = self.agent()
        if agent is None:
            raise LiveError(f"there is no agent called {self.settings.app_live_agent}")
        return await make_live_screen(self.settings, agent, self.provider_of(agent), self.tools, self.check, app, now)

    async def refresh_due(self) -> list[str]:
        """What the schedule does: makes again the live apps that are due, only those with no model call (the weather and
        the panel views) unless `app_live_schedule` is on."""
        done = []
        for app in self.book.live_apps():
            cheap = self.book.template(app.template).view != "live"
            if app.state != "active" or not (cheap or self.settings.app_live_schedule) or not self.book.due(app):
                continue
            try:
                await self.refresh(app.id)
                done.append(app.id)
            except AppError:
                continue
        for app in self.book.filled_apps():
            if not self.weather_due(app):
                continue
            try:
                await self.refresh_weather(app.id)
                done.append(app.id)
            except AppError:
                continue
        return done


async def run_live_schedule(settings: Settings, live: LiveApps, sleep: Callable[[float], Any] = asyncio.sleep) -> None:
    """Every `app_schedule_minutes`, the live apps that are due are made again. A failure is logged and tried next time."""
    while True:
        await sleep(settings.app_schedule_minutes * 60)
        try:
            await live.refresh_due()
        except Exception:
            log.exception("the live apps schedule failed")
