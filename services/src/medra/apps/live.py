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
import hashlib
import logging
import re
from collections.abc import Awaitable, Callable
from datetime import date, datetime
from typing import Any

from medra.apps.book import AppBook, Instance, moment
from medra.apps.panel import PANEL_VIEWS, PanelSources
from medra.apps.template import AppError
from medra.apps.tiempo import calendar_days, local_now, meets, tidy_line
from medra.weather_place import saved_places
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
        # Where the person is, for the first page of Tiempo (`weather_app.here_sources`); the server gives it.
        self.here: Callable[[], str | None] = lambda: None
        # The phone's calendar between two days (learning/consolidate.py), and the cheap model that writes Tiempo's line.
        self.calendar: Callable[[date, date], list[dict[str, Any]]] | None = None
        self.line_writer: Callable[[str], Awaitable[str | None]] | None = None
        self.locks: dict[str, asyncio.Lock] = {}

    async def get(self, app_id: str) -> dict[str, Any]:
        """The app as GET /apps/{id} sends it, with a new result first when a live app's is missing or old."""
        app = self.book.instance(app_id)
        # An app with its own screen draws itself; asking its source for a new screen would only be thrown away.
        if self.book.refreshes(app) and app.state == "active" and not app.screen and (self.book.due(app) or self.weather_moved(app)):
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
            if force or self.book.due(app) or self.weather_moved(app):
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

    # --- Tiempo: where the person is and the saved places (apps/tiempo.py) ------------------------------------------

    def weather_wanted(self, app: Instance) -> list[tuple[str, bool]]:
        """The places a weather app reads, in order, each with whether it is where the person is: that place first, when
        `weather_app.here_sources` knows it, then the saved ones (its `place`, at most `weather_app.max_places`)."""
        here = self.here() if self.settings.weather_app.here_sources else None
        saved = saved_places(app.params.get("place"), self.settings.weather_app.max_places)
        return ([(here, True)] if here else []) + [(p, False) for p in saved]

    def weather_moved(self, app: Instance) -> bool:
        """Whether a weather app's places are not the ones it read last (the person added or took one away, or moved), and
        it did not just fail."""
        if self.book.template(app.template).view != "weather":
            return False
        snap = self.book.snapshot(app.id) or {}
        asked = [(str(p.get("asked") or ""), bool(p.get("here"))) for p in snap.get("wanted") or []] if "wanted" in snap else None
        return asked != [(a, h) for a, h in self.weather_wanted(app)] and not self._just_failed(snap)

    async def _weather(self, app: Instance) -> dict[str, Any]:
        """Every place's forecast, read one by one: one that fails keeps its last forecast and says when it failed; a saved
        place with the same name as where the person is is left out. Medra's line is worked out for the first."""
        wanted = self.weather_wanted(app)
        units = str(app.params.get("units") or "celsius")
        previous = self.book.snapshot(app.id) or {}
        kept = {(str(p.get("asked") or ""), bool(p.get("here"))): p for p in previous.get("places") or [] if isinstance(p, dict)}
        now = self.book.now().isoformat(timespec="seconds")
        pages, missing = [], []
        error: Exception | None = None
        for asked, here in wanted:
            try:
                found = await self.forecast(asked, units)
            except Exception as failed:
                error = failed
                log.warning("the weather of %s could not be read for %s", asked, app.id, exc_info=True)
                found = None
                old = kept.get((asked, here))
                if old and isinstance(old.get("forecast"), dict):
                    pages.append({**old, "failed_at": now})
                continue
            if found is None:
                missing.append(asked)
                continue
            pages.append({"asked": asked, "here": here, "made_at": now, "forecast": found})
        if pages and pages[0]["here"]:
            name = str(pages[0]["forecast"].get("place") or "").casefold()
            pages = pages[:1] + [p for p in pages[1:] if not name or str(p["forecast"].get("place") or "").casefold() != name]
        wanted_rows = [{"asked": a, "here": h} for a, h in wanted]
        if not wanted:
            return {"forecast": None, "places": [], "wanted": wanted_rows, "line": None}
        if pages and all(p.get("failed_at") == now for p in pages):
            # Nothing could be read: the whole app keeps what it had and says when it failed, with the cause.
            raise error if error is not None else LiveError("the forecast could not be read")
        if not pages and error is not None and not missing:
            raise error
        if not pages:
            raise LiveError(f"no place called {', '.join(missing)}" if missing else "the forecast could not be read", "not_found" if missing else "failed")
        line = await self._line(app, pages[0]["forecast"], previous.get("line"))
        return {"forecast": pages[0]["forecast"], "places": pages, "wanted": wanted_rows, "line": line}

    async def _line(self, app: Instance, forecast: dict[str, Any], previous: Any) -> dict[str, Any] | None:
        """Medra's line when the weather meets the calendar (apps/tiempo.py, `meets`), written by the cheap model only when
        what it meets changed; None when it is off, nothing meets or the model does not answer in time."""
        s = self.settings.weather_app
        if not s.line or self.calendar is None or self.line_writer is None:
            return None
        now = self.book.now()
        try:
            events = self.calendar(*calendar_days(now, s))
        except Exception:
            log.warning("the calendar could not be read for the weather's line", exc_info=True)
            return None
        facts = meets(events, forecast, now, s)
        if facts is None:
            return None
        key = hashlib.sha256(f"{app.lang}|{facts}".encode()).hexdigest()[:16]
        if isinstance(previous, dict) and previous.get("key") == key and previous.get("text"):
            return previous
        prompt = s.line_prompt.replace("{language}", app.lang).replace("{facts}", f"{facts} Now it is {local_now(forecast, now).strftime('%H:%M')}.")
        try:
            text = await asyncio.wait_for(self.line_writer(prompt), s.line_timeout_seconds)
        except Exception:
            log.warning("the weather's line could not be written", exc_info=True)
            return None
        line = tidy_line(text or "", s.line_max_chars)
        return {"key": key, "text": line, "made_at": now.isoformat(timespec="seconds")} if line else None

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
