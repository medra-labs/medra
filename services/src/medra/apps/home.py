"""The widgets Medra's home starts with (docs/DECISIONS.md, "Nothing on the home is fixed: every piece is a widget").

Medra ships its own pieces as default widgets, made the same way as any other (`home.widgets`): the greeting (words over
the wallpaper), the Ask bar, "Tu día" (an app a morning routine fills, apps/fills.py), the person's agents and their
recent conversations. `HomeDefaults.ensure` makes each one once and records it in `apps_dir/home_defaults.json`, so a
default the person removed is never made again and a second start makes nothing. A migration that already made "Tu día"
records it here first (apps/migrate.py), and no second one is made.

`HomeDefaults.home` is what the phone draws a new home from: each default still there, in order, at its size.
"""

import json
import logging
from collections.abc import Callable
from typing import Any

from medra.apps.book import AppBook
from medra.apps.template import AppError
from medra.atomic import write_atomic
from medra.settings import Settings
from medra.tools.registry import in_language
from medra.wake.routines import FillOptions, RoutineBook, RoutineChange, RoutineError, Schedule

log = logging.getLogger("medra")


class HomeDefaults:
    def __init__(self, settings: Settings, apps: AppBook, routines: RoutineBook):
        self.settings = settings
        self.apps = apps
        self.routines = routines
        self.file = settings.apps_dir / "home_defaults.json"
        # Whether "Tu día" waits for the morning summary to be moved into it (apps/migrate_morning.py): until then no
        # second one is made, so the morning is not written twice.
        self.hold_day: Callable[[], bool] = lambda: False

    def made(self) -> dict[str, str]:
        """The defaults made so far, by key: the app each one is."""
        try:
            found = json.loads(self.file.read_text())
        except (OSError, ValueError):
            return {}
        made = found.get("made") if isinstance(found, dict) else None
        return {str(k): str(v) for k, v in made.items()} if isinstance(made, dict) else {}

    def _kept(self) -> dict[str, Any]:
        try:
            found = json.loads(self.file.read_text())
        except (OSError, ValueError):
            return {}
        return found if isinstance(found, dict) else {}

    def record(self, key: str, app_id: str) -> None:
        write_atomic(self.file, json.dumps({**self._kept(), "made": {**self.made(), key: app_id}}, indent=2, ensure_ascii=False) + "\n")

    def settle_looks(self) -> list[str]:
        """Once, gives each default made before its look changed in `home.widgets` the background it has there now (the
        Ask field became words over the wallpaper, 2026-10-28), so a home made earlier looks like a new one. Recorded as
        `looks_settled` beside what was made; gives back the keys it changed."""
        kept = self._kept()
        if kept.get("looks_settled"):
            return []
        changed = []
        made = self.made()
        for spec in self.settings.home.widgets:
            app_id = made.get(spec.key)
            if not app_id:
                continue
            try:
                app = self.apps.instance(app_id)
                if app.widget and app.look.background != spec.background:
                    self.apps.change_widget(app_id, "main", {"background": spec.background})
                    changed.append(spec.key)
            except (AppError, ValueError, OSError):
                log.exception("settling the look of the home's default widget %s failed", spec.key)
        write_atomic(self.file, json.dumps({**self._kept(), "looks_settled": True}, indent=2, ensure_ascii=False) + "\n")
        return changed

    def removed(self) -> list[str]:
        """The defaults that were made and that the person took away since: the phone lets their old blocks go."""
        there = {row["key"] for row in self.home()}
        return [key for key in self.made() if key not in there]

    def name(self, key: str, lang: str) -> str:
        return in_language(self.settings.home.names.get(key) or {}, lang) or key

    def ensure(self, lang: str | None = None) -> dict[str, str]:
        """Makes every default not made before, in [lang], and gives back what each default is. One that cannot be made
        now is tried again at the next start."""
        language = self.apps.language(lang)
        for spec in self.settings.home.widgets:
            if spec.key in self.made() or (spec.source == "day" and self.hold_day()):
                continue
            look = {"columns": spec.columns, "rows": spec.rows, "background": spec.background, "tap": spec.tap}
            try:
                if spec.source == "day":
                    app_id = self._day(language, look)
                else:
                    app_id = self.apps.make_widget(spec.source, self.name(spec.key, language), language, look)["id"]
            except (AppError, RoutineError, OSError):
                log.exception("making the home's default widget %s failed", spec.key)
                continue
            self.record(spec.key, app_id)
        self.settle_looks()
        return self.made()

    def _day(self, language: str, look: dict[str, Any]) -> str:
        """"Tu día": a filled app with its widget at the home's size, and a morning routine that fills it."""
        home = self.settings.home
        made = self.apps.create("filled", {"what": self.name("day", language)}, widget=True, lang=language, strict=True)
        self.apps.change_widget(made["id"], "main", look)
        if home.day_routine:
            try:
                self.add_day_routine(language, made["id"])
            except RoutineError:
                # The app stays, waiting for a routine the person adds; it says so on itself.
                log.exception("the routine that fills %s could not be made", made["id"])
        return made["id"]

    def add_day_routine(self, lang: str | None = None, app_id: str | None = None) -> Any:
        """The morning routine that fills Tu día (`home.day_*`), into [app_id] or the home's Tu día (made when it is not
        there). What the offer "Tu día por la mañana" does when the person takes it."""
        home = self.settings.home
        language = self.apps.language(lang or self.settings.language)
        return self.routines.create(
            home.day_agent,
            RoutineChange(
                name=self.name("day", language),
                prompt=home.day_prompt,
                schedule=Schedule(kind="day", at=home.day_at),
                fills=app_id or self.fills_for("home:day", language),
                reads=list(home.day_reads),
                fill=FillOptions(until=home.day_until),
            ),
        )

    def has_day_routine(self) -> bool:
        """Whether a routine that is on fills the home's Tu día."""
        day = self.made().get("day")
        return bool(day) and any(not r.paused for r in self.routines.filling(day))

    def fills_for(self, said: str, lang: str | None = None) -> str:
        """The app a routine made from an idea fills (wake/templates.py, `filled_app`): `home:day` is the home's Tu día,
        made (with no routine of its own) and recorded when it is not there; `new:<name>` is the person's filled app of
        that name, or a new one. Any other value is an app's id already."""
        language = self.apps.language(lang or self.settings.language)
        if said == "home:day":
            day = self.made().get("day")
            if day:
                try:
                    self.apps.instance(day)
                    return day
                except AppError:
                    pass
            made = self.apps.create("filled", {"what": self.name("day", language)}, widget=True, lang=language, strict=True)["id"]
            self.record("day", made)
            return made
        if said.startswith("new:"):
            name = said[4:].strip()
            found = self.apps.named(name)
            if found is not None and self.apps.is_filled(found):
                return found.id
            return self.apps.create("filled", {"what": name}, widget=True, lang=language, strict=True)["id"]
        return said

    def home(self) -> list[dict[str, Any]]:
        """The defaults still there, in order, as the phone places them on a new home: which widget and at what size."""
        made = self.made()
        out = []
        for spec in self.settings.home.widgets:
            app_id = made.get(spec.key)
            if not app_id:
                continue
            try:
                app = self.apps.instance(app_id)
            except AppError:
                continue
            if not app.widget:
                continue
            out.append({"key": spec.key, "widget": f"{app_id}/main", "app": app_id, "columns": app.look.columns, "rows": app.look.rows})
        return out
