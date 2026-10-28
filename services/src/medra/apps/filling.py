"""The link between routines and the apps they fill, as the server runs it (docs/plans/agent-filled-apps.md).

`Filling` joins the app book (apps/book.py, the fills it keeps), the routine book (`Routine.fills`, the one source of
the link) and the waker (wake/waker.py, every run goes through its gate). It answers for each app which routines fill it
and when they run next, refuses a link that cannot be, gives a filling turn its guidance, marks an app as failed when a
run wrote nothing, sends the notification by the routine's `notify` mode, wakes a routine when its app is opened or
pulled to refresh, and pauses the routines of an app nobody opens.
"""

import asyncio
import contextvars
import logging
from collections.abc import Callable
from datetime import datetime, timedelta
from typing import Any

from medra.apps.book import AppBook
from medra.apps.fills import moment, should_notify
from medra.apps.template import AppError
from medra.settings import Settings
from medra.wake.api import next_slot
from medra.wake.fill import window_for
from medra.wake.routines import UNOPENED, Routine, RoutineBook, RoutineError
from medra.wake.waker import Waker

log = logging.getLogger("medra")


class FillingError(Exception):
    """A refresh that cannot be done now. The message is safe to show; `status` is its HTTP code, `facts` what the phone
    needs to ask the person (the next time it is written)."""

    def __init__(self, message: str, status: int = 409, facts: dict[str, Any] | None = None):
        super().__init__(message)
        self.status = status
        self.facts = facts or {}


class Filling:
    def __init__(self, settings: Settings, apps: AppBook, routines: RoutineBook, waker: Waker):
        self.settings = settings
        self.apps = apps
        self.routines = routines
        self.waker = waker
        # Sends a fill's notification as its routine's agent, opening the app: (routine, title, line, app id). The
        # server gives it, under the agent's notify grant, the person's mute, the quiet hours and the daily cap.
        self.notify: Callable[[Routine, str, str, str], dict[str, Any] | None] | None = None
        self._hand: dict[str, datetime] = {}
        self._tasks: set[asyncio.Task] = set()

    def attach(self) -> "Filling":
        """Hooks itself into the books and the waker, so every way in goes through it."""
        self.apps.fill_routines = self.routines_of
        self.apps.after_fill = self.after_fill
        self.apps.deleted = self.routines.app_gone
        self.routines.fillable = self.fillable
        self.waker.fill_guidance = self.guidance
        self.waker.after_fill_turn = self.turn_ended
        return self

    # --- the link ------------------------------------------------------------------------------------------------

    def routines_of(self, app_id: str) -> list[dict[str, Any]]:
        """The routines that fill [app_id], as its page says them: whose, its name, when it runs next, and whether and
        why it is paused."""
        now = self.waker.now()
        out = []
        for r in self.routines.filling(app_id):
            nxt = next_slot(r, now, self.settings.wake_quiet_hours, self.waker.sources, self.settings.routines.look_ahead_days)
            out.append({"id": r.id, "agent": r.agent, "name": r.name, "next": nxt, "paused": r.paused, "paused_for": list(r.paused_for), "on_open": r.fill.on_open})
        return out

    def fillable(self, routine: Routine, others: list[Routine]) -> str | None:
        """Why [routine] cannot fill the app it names, or None: the app must exist and be a filled one, and the person's
        filled apps stay within `fill.max_apps`."""
        try:
            app = self.apps.instance(str(routine.fills))
        except AppError:
            return f"there is no app {routine.fills} to fill"
        if not self.apps.is_filled(app):
            return f"{app.name} is not an app a routine fills; make one from the filled template first"
        filled = {r.fills for r in others if r.fills and not r.paused}
        if not routine.paused and routine.fills not in filled and len(filled) >= self.settings.fill.max_apps:
            return f"routines already fill {self.settings.fill.max_apps} apps; stop one of them first"
        return None

    def guidance(self, routine: Routine, fill: dict[str, Any]) -> str:
        """What a filling turn is told after its prompt: the app, the kinds of section it draws, the period and until when."""
        app = self.apps.instance(str(routine.fills))
        template = self.apps.template(app.template)
        kinds = "; ".join(f"{kind} ({', '.join(fields)})" for kind, fields in template.sections.items())
        until = datetime.fromisoformat(str(fill["valid_until"]))
        now = self.waker.now()
        shown = until.strftime("%H:%M") if until.date() == now.date() else until.strftime("%Y-%m-%d %H:%M")
        return self.settings.prompts.fill.format(name=app.name, app=app.id, kinds=kinds, about=fill["about"], until=shown, line_chars=self.settings.fill.line_chars, language=app.lang)

    # --- after a run -----------------------------------------------------------------------------------------------

    def turn_ended(self, routine: Routine, row: dict[str, Any]) -> None:
        """A filling turn ended: when it wrote nothing into its app, the app keeps its last good fill and says the run
        failed; a turn that ended in an error says why."""
        app_id = str(routine.fills)
        started = moment(row.get("at"))
        newest = (self.apps.fills_of(app_id) or [None])[-1]
        made = moment(newest.get("made_at")) if newest else None
        if newest and newest.get("routine") == routine.id and made is not None and started is not None and made >= started:
            return
        reason = str(row.get("error") or row.get("summary") or row.get("outcome") or "") or "the routine wrote nothing"
        if row.get("outcome") == "done":
            reason = "the routine wrote nothing"
        try:
            self.apps.fill_failed(app_id, reason[:200], "empty" if row.get("outcome") == "done" else "failed")
        except (AppError, OSError):
            log.exception("recording that %s was not filled failed", app_id)

    def after_fill(self, app_id: str, previous: dict[str, Any] | None, fill: dict[str, Any]) -> None:
        """A fill was kept: its notification goes out when the routine's `notify` mode says so (apps/fills.py)."""
        if self.notify is None:
            return
        try:
            routine = self.routines.get(str(fill.get("agent")), str(fill.get("routine")))
        except RoutineError:
            return
        mode = routine.fill.notify or self.settings.fill.notify_default
        if not should_notify(mode, previous, fill, routine.fill.important):
            return
        app = self.apps.instance(app_id)
        try:
            self.notify(routine, app.name, str(fill.get("line") or app.name), app_id)
        except Exception:
            log.exception("sending the notification of %s failed", app_id)

    # --- opening and refreshing --------------------------------------------------------------------------------

    def _woken(self, routine: Routine, trigger: dict[str, Any]) -> None:
        try:
            loop = asyncio.get_running_loop()
        except RuntimeError:
            return
        task = loop.create_task(self.waker.wake(routine, trigger), context=contextvars.Context())
        self._tasks.add(task)
        task.add_done_callback(self._tasks.discard)

    def opened(self, app_id: str, wake: bool = True) -> list[str]:
        """The person opened [app_id] ([wake]) or its widget was drawn: it counts as used, and each routine set to fill it
        on open is woken when its newest fill is older than `fill.on_open_after_minutes` and its window is still open. The
        gate decides each wake. Returns the routines woken."""
        app = self.apps.instance(app_id)
        if not self.apps.is_filled(app):
            return []
        self.apps.fill_opened(app_id)
        if not wake or app.state != "active":
            return []
        now = self.waker.now()
        fills = self.apps.fills_of(app_id)
        if self.apps.fills_today(app_id) >= self.settings.fill.max_per_app_per_day:
            return []
        woken = []
        for routine in self.routines.filling(app_id):
            if routine.paused or not routine.fill.on_open:
                continue
            mine = [f for f in fills if f.get("routine") == routine.id]
            made = moment(mine[-1].get("made_at")) if mine else None
            if made is not None and now - made < timedelta(minutes=self.settings.fill.on_open_after_minutes):
                continue
            if self.waker.runs.running(routine.conversation) or window_for(routine, {"kind": "opened"}, now, self.settings, self.waker.sources) is None:
                continue
            self._woken(routine, {"kind": "opened", "detail": {"app": app_id}})
            woken.append(routine.id)
        return woken

    async def by_hand(self, app_id: str, outside: bool = False) -> dict[str, Any]:
        """The person pulled [app_id] to refresh: the routine whose window is open now is woken. Outside every window it
        is woken only with [outside] (the person said to write about now); otherwise a FillingError says when it is
        written next, so the phone can ask. Limited by `fill.manual_min_seconds` and `fill.max_per_app_per_day`."""
        app = self.apps.instance(app_id)
        if not self.apps.is_filled(app):
            raise FillingError(f"{app.name} is not filled by a routine", 400)
        now = self.waker.now()
        last = self._hand.get(app_id)
        if last is not None and (now - last).total_seconds() < self.settings.fill.manual_min_seconds:
            wait = int(self.settings.fill.manual_min_seconds - (now - last).total_seconds()) + 1
            raise FillingError("it was refreshed a moment ago", 429, {"retry_after": wait})
        if self.apps.fills_today(app_id) >= self.settings.fill.max_per_app_per_day:
            raise FillingError(f"{app.name} was already filled {self.settings.fill.max_per_app_per_day} times today", 429)
        routines = self.routines.filling(app_id)
        if not routines:
            raise FillingError(f"nothing fills {app.name}", 409, {"reason": "none"})
        inside = [r for r in routines if window_for(r, {"kind": "manual"}, now, self.settings, self.waker.sources) is not None]
        if not inside and not outside:
            nexts = sorted(n for r in routines if (n := next_slot(r, now, self.settings.wake_quiet_hours, self.waker.sources)) is not None)
            raise FillingError("its time has passed: write it about now, or wait for its next time", 409, {"reason": "outside_window", "next": nexts[0] if nexts else None})
        routine = (inside or routines)[0]
        self._hand[app_id] = now
        trigger: dict[str, Any] = {"kind": "manual", **({"outside": "now"} if not inside else {})}
        return await self.waker.wake(routine, trigger)

    # --- apps nobody opens -----------------------------------------------------------------------------------------

    def sweep(self) -> list[str]:
        """Pauses the routines of every filled app not opened (nor its widget drawn) in `fill.pause_unopened_days`, each
        saying why on its card and on the app. Returns the routines paused."""
        now = self.waker.now()
        limit = timedelta(days=self.settings.fill.pause_unopened_days)
        paused = []
        for app in self.apps.filled_apps():
            seen = self.apps.opened_at(app.id)
            since = seen or datetime.combine(app.created, datetime.min.time(), tzinfo=now.tzinfo)
            if now - since < limit:
                continue
            for routine in self.routines.filling(app.id):
                if routine.paused:
                    continue
                try:
                    self.routines.end(routine.agent, routine.id, why=[UNOPENED])
                    paused.append(routine.id)
                except (RoutineError, OSError):
                    log.exception("pausing a routine of an app nobody opens failed")
        return paused

    async def run(self, sleep: Callable[[float], Any] = asyncio.sleep) -> None:
        """Every `app_schedule_minutes`, the routines of apps nobody opens pause."""
        while True:
            await sleep(self.settings.app_schedule_minutes * 60)
            try:
                self.sweep()
            except Exception:
                log.exception("the filled apps sweep failed")
