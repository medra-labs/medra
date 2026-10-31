"""The apps a person has. Each is made from a template, keeps its data in its own store, and can be paused or deleted.

An app is a small file in `apps_dir` (which template, the params, whether it has a widget, paused or not). What it
knows lives in its store (`apps/store.py`), a file of typed records in `apps_dir/data`: the app's own, as in any
app. Apps made before the store kept their data in a Markdown note; the first time such an app is read, or when the
server starts, its note is moved into a store (`apps/migrate.py`). Offers the person turned down are remembered in
`declined.json` next to the apps.

This book is the one data API: the phone's bridge, the app-data tool, widgets, summaries and the app maker all read
and write an app's data through it. Whether an agent may is decided by apps/reach.py, from the level the person gave
that agent in the app (apps/access.py).
"""

import json
import re
import secrets
import unicodedata
from collections.abc import Callable, Iterator
from contextlib import contextmanager
from datetime import date, datetime, timedelta
from pathlib import Path
from typing import Any

from pydantic import BaseModel, ConfigDict, Field, model_validator

from medra.apps.store import AppStore, write_atomic
from medra.apps.fills import FillError, FillFile, age_text, clean_fill, state_of
from medra.apps.fills import moment as fill_moment
from medra.apps.fills import shown as fill_shown
from medra.apps.versions import RESTORED, Versions, author, listed, look_of
from medra.harness.manifest import AppCaller, Grant, Permission
from medra.apps import icons
from medra.apps.reach import AppAction, declared_app, scope_key
from medra.apps.template import WRITTEN_VIEWS, AppError, AppTemplate, Piece, clean_text, fill, load_templates, resolve_params, title_of
from medra.apps.alarm import ALARM_VIEWS
from medra.apps.sectors import SECTOR_VIEWS, due_days
from medra.apps.views import VIEWS as NOTE_VIEWS
from medra.apps.views import Context
from medra.apps.day_weather import day_weather
from medra.apps.weather import weather_summary
from medra.apps.tiempo import tiempo_places
from medra.weather_place import saved_places
from medra.apps.panel import summary as panel_summary
from medra.settings import PANEL_VIEWS
from medra.apps.words import app_words, short_date
from medra.apps.widgets import MAIN, WIDGET_ID, ExtraWidget, WidgetLook
from medra.apps.pieces import piece_summary
from medra.apps.widgets import row as widget_row
from medra.maker.widget_templates import fill as widget_fill
from medra.settings import Settings
from medra.tools.notes import NAME


# The habit view of views.py is replaced by the one that knows the days a habit is due.
VIEWS = {**NOTE_VIEWS, **SECTOR_VIEWS, **ALARM_VIEWS}


def summary_of(view: str, entries: list[dict[str, Any]], params: dict[str, Any], ctx: Any) -> dict[str, Any]:
    """What a stored app's screen and widget read (data.summary): its view's figures, and whether Undo has something to
    take back (it removes the last record, apps/store.py). Every app that offers Undo shows it only then, so an app with
    nothing logged has no Undo that does nothing."""
    return {**VIEWS[view].summary(entries, params, ctx), "undoable": bool(entries)}


class Instance(BaseModel):
    model_config = ConfigDict(extra="forbid")

    id: str
    template: str
    name: str
    icon: str
    params: dict[str, str | int | float]
    widget: bool = False
    lang: str = "en"
    state: str = "active"
    created: date
    note: str = ""  # the note an app made before the store kept its data in; kept as part of what tells two apps apart
    store: str = ""  # its own store's key in apps_dir/data; empty for a live app and for one whose note is not moved yet
    fields: list[Piece] = Field(default_factory=list)  # fields its own screen adds to its template's entry; always optional
    agents: Permission | None = None  # from before levels per agent: the person's answer for changes by agents, read once by apps/access.py
    conversation: str | None = None  # the latest conversation with Medra opened from inside it, taken up again when it opens
    screen: str | None = None  # a screen the agent wrote for this app instead of the template's, with the same placeholders
    widget_screen: str | None = None  # likewise for its widget
    tools: list[str] = Field(default_factory=list)  # the tools its parts declare beyond its own data
    own_name: str = ""  # a name the person gave it; empty, its name comes from its template's title and its params
    color: str = ""  # its own hue, one of app_colors by name; empty, app_color_default
    grants: list[Grant] = Field(default_factory=list)  # the person's answers, per tool
    standalone: bool = False  # a widget with no app of its own: no full screen, and the list of apps leaves it out (apps/widgets.py)
    look: WidgetLook = Field(default_factory=WidgetLook)  # how its first widget sits on the home and what a tap does
    widgets: list[ExtraWidget] = Field(default_factory=list)  # its widgets after the first

    @model_validator(mode="before")
    @classmethod
    def _older(cls, data: Any) -> Any:
        """A file from before access was set per agent: its own agent's switch goes, and "never" for agents and its data
        reads as asking before each change. What is left in `agents` is moved into each agent's level by apps/access.py."""
        if isinstance(data, dict):
            data = {k: v for k, v in data.items() if k != "agent"}
            if data.get("agents") == "deny":
                data["agents"] = "ask"
        return data


def slug(text: str) -> str:
    plain = unicodedata.normalize("NFKD", text).encode("ascii", "ignore").decode()
    return re.sub(r"[^a-z0-9]+", "-", plain.lower()).strip("-")[:40] or "app"


def subject_of(template: AppTemplate, params: dict[str, Any]) -> str:
    """What the app is about, for telling whether two are the same thing: the template's first param, as plain letters."""
    first = params.get(template.params[0].name, "")
    return slug(str(first))


def words_of(text: str) -> set[str]:
    """The stems of the words of a subject (their first four letters, words of three letters or more), to tell that
    "correr" and "salidas a correr" are the same thing."""
    return {w[:4] for w in slug(text).split("-") if len(w) >= 3}


def same_subject(a: str, b: str) -> bool:
    return slug(a) == slug(b) or bool(words_of(a) & words_of(b))


def kind_name(template: Any, lang: str) -> str:
    """What the person reads as an app's kind, under its name: its template's name in [lang], or nothing when the
    template's name is the builder's word and not theirs (the canvas, a blank base). The list, the app's page and the
    chat's app cards all read it from the app's row."""
    return template.name_in(lang) if template is not None and template.named else ""


class AppBook:
    def __init__(self, settings: Settings, templates: dict[str, AppTemplate] | None = None, today: date | None = None, clock: Callable[[], datetime] | None = None):
        self.settings = settings
        self.templates = load_templates(settings.app_templates_dir) if templates is None else templates
        self.today = today
        self.clock = clock
        # Told when the person or an agent adds an entry (medra/wake/signals.py); none in a book on its own.
        self.signals = None
        # The server's own sources a view reads, by name (views.Context.sources); the server sets them, a book on its own has none.
        self.sources: dict[str, Callable[[], Any]] = {}
        self.store =AppStore(settings.apps_dir / "data", settings.app_store_max_bytes)
        self.versions = Versions(settings.apps_dir / "versions", settings.app_versions_keep)
        # What the routines that fill an app write (apps/fills.py), kept beside it.
        self.fills = FillFile(settings.apps_dir / "fills", settings.fill.keep)
        # The routines that fill an app, as its page says them: [{id, agent, name, next, paused, paused_for}]. The server
        # sets it from the routine book; a book on its own knows of none.
        self.fill_routines: Callable[[str], list[dict[str, Any]]] = lambda app_id: []
        # Told after a fill is kept, with the app, the newest fill before it and the new one (the notification).
        self.after_fill: Callable[[str, dict[str, Any] | None, dict[str, Any]], None] | None = None
        # Told when an app is deleted, by every way of deleting one (the routines that filled it pause).
        self.deleted: Callable[[str], None] | None = None
        # While one_version holds: the apps changed inside it, each with its look from before the first change.
        self._held: dict[str, dict[str, Any] | None] | None = None

    def _today(self) -> date:
        return self.today or (self.clock().date() if self.clock else date.today())

    def now(self) -> datetime:
        return self.clock() if self.clock else datetime.now().astimezone()

    # --- the instances ---------------------------------------------------------------------------------------

    def _file(self, app_id: str) -> Path:
        return self.settings.apps_dir / f"{Path(app_id).name}.json"

    def _all(self) -> list[Instance]:
        folder = self.settings.apps_dir
        found: list[Instance] = []
        for f in sorted(folder.glob("*.json")) if folder.exists() else []:
            if f.name == "declined.json":
                continue
            try:
                found.append(self._load(f))
            except ValueError:
                continue  # a file that is not an app, or was edited into one that is not, is left alone
        return sorted(found, key=lambda a: (a.created, a.id))

    def _instance(self, app_id: str) -> Instance:
        file = self._file(app_id)
        try:
            return self._load(file)
        except (OSError, ValueError):
            raise AppError("there is no such app", 404) from None

    def _load(self, file: Path) -> Instance:
        """An app as its file keeps it, with the template's defaults for params its template gained after it was made, so
        an app made before a template grew (a reminder, a goal) opens as if it had been made with them left out."""
        app = Instance.model_validate_json(file.read_text())
        template = self.templates.get(app.template)
        if template is None or all(p.name in app.params for p in template.params):
            return app
        defaults = self.resolve(template.id, {}, app.lang)
        return app.model_copy(update={"params": {**defaults, **app.params}})

    def _save(self, app: Instance) -> None:
        write_atomic(self._file(app.id), app.model_dump_json(indent=2) + "\n")

    def template(self, template_id: str) -> AppTemplate:
        found = self.templates.get(template_id)
        if found is None:
            raise AppError(f"there is no template called {template_id}; the templates are: {', '.join(self.templates)}")
        return found

    def language(self, lang: str | None) -> str:
        """A language code from what a client or the model sends: "es", "es-ES" and "ES" are all "es"."""
        code = re.split(r"[-_]", (lang or "").strip().lower(), maxsplit=1)[0]
        return re.sub(r"[^a-z]", "", code)[:8] or self.settings.app_default_language

    def resolve(self, template_id: str, params: dict[str, Any] | None, lang: str | None = None, strict: bool = False) -> dict[str, str | float]:
        """The params an app of this template would get, checked, with defaults for what was left out."""
        language = self.language(lang)
        return resolve_params(
            self.template(template_id),
            params,
            self._today(),
            self.settings.app_max_param_chars,
            self.settings.app_max_list_chars,
            language,
            app_words(self.settings, language).leading_words,
            strict,
        )

    def listing(self, standalone: bool = False) -> list[dict[str, object]]:
        """The person's apps as the list shows them. A widget with no app of its own is left out, unless [standalone]."""
        return [self._row(a) for a in self._all() if standalone or not a.standalone]

    def row(self, app_id: str) -> dict[str, object]:
        """One app as the list shows it: what a card that opens it needs (its id, name, icon and template)."""
        return self._row(self._instance(app_id))

    def _row(self, app: Instance) -> dict[str, object]:
        template = self.templates.get(app.template)
        return {
            "id": app.id,
            "kind": "app",
            "name": app.name,
            "icon": app.icon,
            "template": app.template,
            "template_name": template.name_in(app.lang) if template else app.template,
            "template_kind": template.kind if template else "note",
            "kind_name": kind_name(template, app.lang),
            # The kind's own icon: when the app kept it, the icon already says the kind and the phone leaves the word out.
            "template_icon": template.icon if template else "",
            "description": template.description if template else "",
            "state": app.state,
            "widget": app.widget,
            "color": self.color_of(app),
            "note": app.note,
            "store": app.store,
            "created": app.created.isoformat(),
            "standalone": app.standalone,
            # Whether the person answered something for its parts (a host, a tool): its icon's menu offers to forget it.
            "has_grants": bool(app.grants),
        }

    def find(self, template_id: str, params: dict[str, Any]) -> Instance | None:
        """An app of this template about the same subject, if the person already has one."""
        template = self.template(template_id)
        subject = str(params.get(template.params[0].name, ""))
        # A live screen's name is free words ("Precio del bitcoin", "Precio del oro"): only the same name is the same app.
        same = (lambda a, b: slug(a) == slug(b)) if template.kind == "live" else same_subject
        return next((a for a in self._all() if a.template == template_id and same(subject, str(a.params.get(template.params[0].name, "")))), None)

    # --- the store --------------------------------------------------------------------------------------------

    def note_path(self, name: str) -> Path:
        """The note an app made before the store kept its data in. Only moving it into a store reads it."""
        if not NAME.match(name) or ".." in name:
            raise AppError("that is not a valid note name")
        folder = self.settings.notes_dir
        path = folder / f"{name}.md"
        if path.is_symlink() or (path.exists() and path.resolve().parent != folder.resolve()):
            raise AppError("that note cannot be used", 409)
        return path

    def new_store_key(self, app_id: str) -> str:
        """A store of its own for each app ever made, so an app made again under the same id never reads the old one's data."""
        while True:
            key = f"{Path(app_id).name}-{secrets.token_hex(3)}"
            if not self.store.exists(key):
                return key

    def fields_of(self, app: Instance, template: AppTemplate) -> list[Piece]:
        """The fields an app's records have: its template's entry, then the ones its own screen adds."""
        base = list(template.entry.fields) if template.entry else []
        names = {f.name for f in base}
        return base + [f.model_copy(update={"optional": True}) for f in app.fields if f.name not in names]

    def _stored(self, app: Instance, template: AppTemplate) -> Instance:
        """The app with its data in its store: one whose data is still in a note is moved first (apps/migrate.py)."""
        if template.kind != "note" or app.store:
            return app
        from medra.apps.migrate import migrate_app

        return migrate_app(self, app)

    # --- making, reading, changing ---------------------------------------------------------------------------

    def _context(self, app: Instance, template: AppTemplate) -> Context:
        lang = app.lang if app.lang in template.texts else (self.settings.app_default_language if self.settings.app_default_language in template.texts else "en")
        clock = self.now().strftime("%H:%M") if self.today is None or self.clock else "12:00"  # a test that fixes the day and not the clock gets noon
        return Context(self._today(), app.created, self.settings.app_chart_days, template.words(lang), self.settings.app_max_entry_chars, app_words(self.settings, app.lang), clock, template.numbers, self.sources)

    def create(self, template_id: str, params: dict[str, Any] | None = None, widget: bool = False, lang: str | None = None, strict: bool = False) -> dict[str, Any]:
        template = self.template(template_id)
        if self.settings.max_apps and len(self._all()) >= self.settings.max_apps:
            raise AppError("there are already as many apps as are allowed", 409)
        language = self.language(lang)
        resolved = self.resolve(template_id, params, language, strict)
        title = title_of(template, resolved, language)
        base = slug(title)
        taken = {a.id for a in self._all()}
        app_id, n = base, 1
        while app_id in taken:
            n += 1
            app_id = f"{base}-{n}"
        if template.kind == "live":
            self._save(Instance(id=app_id, template=template.id, name=title, icon=template.icon, params=resolved, widget=widget, lang=language, created=self._today(), look=WidgetLook(background=template.widget_background)))
            self._version(app_id, None, app_words(self.settings, language).version_made)
            return self.get(app_id)
        app = Instance(id=app_id, template=template.id, name=title, icon=template.icon, params=resolved, widget=widget, lang=language, created=self._today(), store=self.new_store_key(app_id), look=WidgetLook(background=template.widget_background))
        ctx = self._context(app, template)
        self.store.create(app.store, self.fields_of(app, template), VIEWS[template.view].seed(resolved, ctx), ctx.max_text)
        try:
            self._save(app)
        except OSError:
            self.store.discard(app.store, None)
            raise
        self._version(app.id, None, app_words(self.settings, language).version_made)
        return self.get(app.id)

    def _entries(self, app: Instance, template: AppTemplate) -> list[dict[str, Any]]:
        return self.store.records(app.store, self.fields_of(app, template), self.settings.app_max_entries)

    def records(self, app_id: str) -> list[dict[str, Any]]:
        """Every record of an app, oldest first, as JSON keeps them."""
        app = self._instance(app_id)
        template = self.template(app.template)
        app = self._stored(app, template)
        return [{k: v.isoformat() if isinstance(v, date) else v for k, v in e.items()} for e in self._entries(app, template)] if app.store else []

    def get(self, app_id: str) -> dict[str, Any]:
        """The app as every reader gets it (GET /apps/{id}, the tools, the widgets), with its widgets (`shown_widgets`)."""
        shown = self._get(app_id)
        app = self._instance(app_id)
        return {**shown, "widgets": self.shown_widgets(app, shown)}

    def shown_widgets(self, app: Instance, shown: dict[str, Any]) -> list[dict[str, Any]]:
        """The one list of an app's widgets, as the phone draws them: its first (when it is on) and every other, each
        program filled with the app's figures, words and parts as its screen is."""
        template = self.templates.get(app.template)
        out = []
        if app.widget and shown.get("widget_program"):
            out.append(widget_row(shown, MAIN, app.look, shown["widget_program"], bool(shown.get("widget_written")), app.standalone))
        if app.widgets and template is not None:
            words = shown.get("words") or template.words(app.lang)
            parts = {"params": app.params, "data": (shown.get("data") or {}).get("summary") or {}, "words": words, "app": {"id": app.id, "name": app.name}}
            for extra in app.widgets:
                out.append(widget_row(shown, extra.id, extra, fill(extra.program, **parts, parts=self.parts_of(template)), True, app.standalone))
        return out

    def parts_of(self, template: AppTemplate) -> dict[str, str]:
        """A template's parts as its programs take them, with the widget sizes filled in."""
        return {name: widget_fill(html, self.settings) for name, html in template.part_html.items()}

    def _widget_look(self, app: Instance, widget_id: str) -> WidgetLook:
        if widget_id == MAIN:
            return app.look
        found = next((w for w in app.widgets if w.id == widget_id), None)
        if found is None:
            raise AppError(f"{app.name} has no widget {widget_id}", 404)
        return found

    def add_widget(self, app_id: str, program: str, look: dict[str, Any] | None = None, widget_id: str | None = None) -> dict[str, Any]:
        """Gives an app one more widget, with its own program and look, and reads it back: refused, with nothing kept,
        unless the app now shows it."""
        app = self._instance(app_id)
        taken = {MAIN, *(w.id for w in app.widgets)}
        base = slug(widget_id or (look or {}).get("name") or "widget")[:30] or "widget"
        new_id, n = base, 2
        while new_id in taken:
            new_id, n = f"{base}-{n}", n + 1
        if not WIDGET_ID.match(new_id):
            raise AppError("a widget's id is lowercase letters, digits and dashes")
        if self.settings.app_max_widgets and len(app.widgets) + 1 >= self.settings.app_max_widgets:
            raise AppError(f"an app has at most {self.settings.app_max_widgets} widgets", 409)
        try:
            extra = ExtraWidget(id=new_id, program=program, **(look or {}))
        except ValueError as error:
            raise AppError(f"that widget cannot be kept: {error}") from error
        return self._keep_widgets(app, app.model_copy(update={"widgets": [*app.widgets, extra]}), new_id)

    def change_widget(self, app_id: str, widget_id: str, look: dict[str, Any] | None = None, program: str | None = None) -> dict[str, Any]:
        """Changes one widget's look (its name, size, background, what a tap does) and, for any but the first, its
        program; the first one's program is the maker's (`set_widget`). Read back like every change."""
        app = self._instance(app_id)
        now = self._widget_look(app, widget_id)
        try:
            changed = now.model_validate({**now.model_dump(), **(look or {}), **({"program": program} if program and widget_id != MAIN else {})})
        except ValueError as error:
            raise AppError(f"that widget cannot be kept: {error}") from error
        if widget_id == MAIN:
            after = app.model_copy(update={"look": changed, "widget": True})
        else:
            after = app.model_copy(update={"widgets": [changed if w.id == widget_id else w for w in app.widgets]})
        return self._keep_widgets(app, after, widget_id)

    def remove_widget(self, app_id: str, widget_id: str) -> dict[str, Any]:
        """Takes one widget away: the first is turned off (its program stays for when it comes back), any other goes."""
        app = self._instance(app_id)
        self._widget_look(app, widget_id)
        after = app.model_copy(update={"widget": False}) if widget_id == MAIN else app.model_copy(update={"widgets": [w for w in app.widgets if w.id != widget_id]})
        self._save(after)
        shown = self.get(app_id)
        if any(w["id"] == widget_id for w in shown["widgets"]):
            self._save(app)
            raise AppError("the widget was taken away but the app still shows it; nothing was changed", 500)
        self._version(app_id, app, app_words(self.settings, app.lang).version_widget)
        return shown

    def _keep_widgets(self, before: Instance, after: Instance, widget_id: str) -> dict[str, Any]:
        """Saves [after] and reads the app back: the widget must show as kept, or the app goes back to [before]."""
        self._save(after)
        try:
            shown = self.get(after.id)
        except AppError:
            self._save(before)
            raise
        found = next((w for w in shown["widgets"] if w["id"] == widget_id), None)
        look = self._widget_look(after, widget_id)
        if found is None or (found["columns"], found["rows"], found["background"]) != (look.columns, look.rows, look.background):
            self._save(before)
            raise AppError("the widget was saved but the app does not show it; nothing was changed", 500)
        self._version(after.id, before, app_words(self.settings, after.lang).version_widget)
        return shown

    def _get(self, app_id: str) -> dict[str, Any]:
        app = self._instance(app_id)
        template = self.template(app.template)
        ctx = self._context(app, template)
        if template.view == "filled":
            return self._get_filled(app, template, ctx)
        if template.view == "widget":
            return self._get_piece(app, template, ctx)
        if template.kind == "live":
            return self._get_live(app, template, ctx)
        app = self._stored(app, template)
        entries = self._entries(app, template)
        summary = summary_of(template.view, entries, app.params, ctx)
        parts = {"params": app.params, "data": summary, "words": ctx.words, "app": {"id": app.id, "name": app.name}, "parts": {name: widget_fill(html, self.settings) for name, html in template.part_html.items()}}
        programs = template.program(summary.get("variant"))
        shown_screen = self._shown(app, programs.screen)
        shown = entries[-self.settings.app_entries_returned :] if self.settings.app_entries_returned else []
        return {
            **self._row(app),
            "params": app.params,
            "lang": app.lang,
            "inputs": [{**i.model_dump(exclude_none=True), "label": template.input_label(i.name, app.lang)} for i in template.inputs],
            "program": fill(shown_screen, **parts),
            "widget_program": fill(self._shown(app, programs.widget, widget=True), **parts) if app.widget else None,
            # A widget written for this app (by the app maker), not its template's: Medra's home draws it live.
            "widget_written": bool(app.widget_screen),
            "data": {"entries": [{k: v.isoformat() if isinstance(v, date) else v for k, v in e.items()} for e in shown], "ignored_lines": 0, "summary": summary},
            "fields": [f.model_dump() for f in self.fields_of(app, template)],
            "reminder": reminder_of(template, app, ctx),
            "words": ctx.words,
            "tools": self.declared(app),
            "grants": [g.model_dump() for g in app.grants],
            "reads": self.reads_shown(app),
            "writes": self.reads_shown(app, write=True),
            **self._agent_facts(app),
        }

    def append(self, app_id: str, values: dict[str, Any]) -> dict[str, Any]:
        """Writes what the person logged as lines in the note, then returns the app as it is now."""
        app = self._instance(app_id)
        template = self.template(app.template)
        if template.kind == "live":
            raise AppError("a live app has no entries: it reads its data by itself. Refresh it instead (POST /apps/{id}/refresh)", 409)
        if app.state == "paused":
            raise AppError("that app is paused", 409)
        app = self._stored(app, template)
        if values.get("undo") is True:
            self.store.remove_last(app.store)
            return self.get(app_id)
        ctx = self._context(app, template)
        entries = self._entries(app, template)
        made = VIEWS[template.view].entries(values, app.params, entries, ctx)
        own = {f.name for f in self.fields_of(app, template)} - {f.name for f in (template.entry.fields if template.entry else [])}
        extra = {k: v for k, v in values.items() if k in own}  # the fields its own screen adds go with each record it makes
        self.store.add(app.store, self.fields_of(app, template), [{**extra, **e} for e in made], ctx.max_text)
        if self.signals is not None:
            self.signals.emit("app_entry", app=app.id)
        return self.get(app_id)

    # --- what the app may do: its tools and the person's grants ----------------------------------------------

    def declared(self, app: Instance) -> list[str]:
        """The tools an app's parts use beyond its own data: the template's and the ones its own screen declares."""
        template = self.templates.get(app.template)
        return list(dict.fromkeys([*(template.tools if template else []), *app.tools]))

    def caller(self, app_id: str) -> AppCaller:
        """The app as a caller of tools: its own data (app_data, scoped app:<id>) is granted to it, the rest is what the person said."""
        app = self._instance(app_id)
        own = [scope_key(app.id, AppAction.READ), scope_key(app.id, AppAction.CHANGE)]
        grants = [Grant(tool=key, permission=Permission.ALLOW) for key in own] + [g for g in app.grants if g.tool not in own]
        return AppCaller(id=app.id, tools=["app_data", *self.declared(app)], grants=grants)

    def grant(self, app_id: str, tool: str, permission: str | None) -> dict[str, Any]:
        """Remembers the person's answer for one tool of an app; None forgets it, so the next call asks again."""
        app = self._instance(app_id)
        kept = [g for g in app.grants if g.tool != tool]
        if permission is not None:
            if tool not in self.declared(app):
                raise AppError(f"the app does not use {tool}", 400)
            kept.append(Grant(tool=tool, permission=Permission(permission)))
        self._save(app.model_copy(update={"grants": kept}))
        return self.get(app_id)

    def starter(self, template_id: str, lang: str | None = None) -> dict[str, Any]:
        """What the model needs to write its own screen for an app of this template: the template's screen as written,
        with its placeholders, the HTML of its free-form parts, the figures its data gives ({{data.x}}) and its words."""
        template = self.template(template_id)
        language = self.language(lang)
        params = self.resolve(template_id, {}, language)
        probe = Instance(id="starter", template=template.id, name=template.name, icon=template.icon, params=params, lang=language, created=self._today())
        ctx = self._context(probe, template)
        data = summary_of(template.view, [], params, ctx) if template.kind == "note" else {}
        return {
            "template": template.id,
            "screen": template.screen,
            "parts": template.part_html,
            "data": sorted(data),
            "params": sorted(params),
            "texts": sorted(ctx.words),
            "tools": template.tools,
        }

    @staticmethod
    def _shown(app: Instance, made: str, widget: bool = False) -> str:
        """The one rule for which screen an app shows, for every kind of app: the screen the agent wrote for it, when it
        has one, wins over what its template or its live source made ([made]). Every way of reading an app goes through
        here, so a new kind cannot forget it. [widget] asks the same of its widget."""
        return (app.widget_screen if widget else app.screen) or made

    def set_screen(self, app_id: str, screen: str | None, tools: list[str] | None = None) -> dict[str, Any]:
        """Gives an app a screen of its own, written for this person, or takes it back to the template's (None). It reads
        the app back and refuses the change unless that screen is what the app now shows, so the agent can only say it
        is done when the person will see it."""
        app = self._instance(app_id)
        previous = app
        self._save(app.model_copy(update={"screen": screen, "tools": list(dict.fromkeys(tools or []))}))
        try:
            shown = self.get(app_id)
        except AppError:
            self._save(previous)  # a screen that names a figure the template does not have is not kept
            raise
        if screen and not shows(shown["program"], screen):
            self._save(previous)
            raise AppError("the new screen was saved but the app does not show it; nothing was changed. Say so to the person instead of saying it is done")
        words = app_words(self.settings, app.lang)
        self._version(app_id, previous, words.version_screen if screen else words.version_screen_back)
        return shown

    def set_widget(self, app_id: str, program: str | None) -> dict[str, Any]:
        """Gives an app's widget a program of its own, or takes it back to the template's (None), and turns the widget on
        when it gets one. Like set_screen, it reads the app back and refuses the change unless the widget shows it."""
        app = self._instance(app_id)
        previous = app
        self._save(app.model_copy(update={"widget_screen": program, "widget": True if program else app.widget}))
        try:
            shown = self.get(app_id)
        except AppError:
            self._save(previous)
            raise
        if program and not shows(shown.get("widget_program") or "", program):
            self._save(previous)
            raise AppError("the new widget was saved but the app does not show it; nothing was changed")
        self._version(app_id, previous, app_words(self.settings, app.lang).version_widget)
        return shown

    def reminder(self, app_id: str) -> dict[str, Any] | None:
        """The app's reminder as its page gives it to the phone, without working out the rest of the page. None when it has none."""
        app = self._instance(app_id)
        template = self.templates.get(app.template)
        if template is None or template.reminder is None:
            return None
        return reminder_of(template, app, self._context(app, template))

    def set_reminder(self, app_id: str, given: dict[str, Any]) -> dict[str, Any]:
        """Turns the reminder on or off or moves it, by the template's reminder params."""
        app = self._instance(app_id)
        template = self.template(app.template)
        r = template.reminder
        if r is None:
            raise AppError("this app has no reminder")
        change: dict[str, Any] = {}
        if "on" in given and given["on"] is not None:
            change[r.switch] = "on" if given["on"] else "off"
        for key in ("at", "start", "end", "every"):
            name = getattr(r, key)
            if name and given.get(key) is not None:
                change[name] = given[key]
        if not change:
            raise AppError("say on, or a time to move it to")
        return self.update(app_id, change, strict=True)

    def update(self, app_id: str, params: dict[str, Any] | None, strict: bool = False) -> dict[str, Any]:
        """Changes some params of an app (a goal, a unit), checked as when it is made. What is not named stays.

        The app keeps its id and its note, so its data stays; a new subject gives it a new name, unless the person named it."""
        if not params:
            raise AppError("name at least one param to change")
        return self.change(app_id, params, strict=strict)

    def color_of(self, app: Instance) -> dict[str, str]:
        """The app's own hue as a client paints it: its name and its light and dark tones."""
        colors = self.settings.app_colors
        name = app.color if app.color in colors else self.settings.app_color_default
        return {"name": name, "light": colors[name].light, "dark": colors[name].dark}

    def color_named(self, said: Any) -> str:
        """The palette's name for a colour as a call gives it ("green", "verde"), or AppError with the ones there are."""
        wanted = slug(str(said))
        for key, color in self.settings.app_colors.items():
            if wanted == key or wanted in {slug(n) for n in color.names.values()}:
                return key
        raise AppError(f"{clean_text(said, 40)!r} is not one of the colours an app can take: {', '.join(self.settings.app_colors)}")

    def change(
        self,
        app_id: str,
        params: dict[str, Any] | None = None,
        *,
        name: str | None = None,
        icon: str | None = None,
        widget: bool | None = None,
        color: str | None = None,
        strict: bool = False,
    ) -> dict[str, Any]:
        """The one way an app's settings change: its params, its name, its icon, its widget and its colour. Everything is
        checked before anything is written, written at once, and read back; a change the app does not show is undone and
        refused, so whoever called can only say it is done when the person will see it. Its data is never touched."""
        app = self._instance(app_id)
        template = self.template(app.template)
        resolved = self.changed_params(app, params, strict) if params else app.params
        own = app.own_name if name is None else clean_text(name, self.settings.app_max_param_chars)
        update: dict[str, Any] = {"params": resolved, "own_name": own, "name": own or title_of(template, resolved, app.lang)}
        if icon is not None:
            found = icons.canonical(icon)
            if found is None:
                near = icons.near(icon, self.settings.app_icon_near)
                raise AppError(f"{clean_text(icon, 40)!r} is not a Lucide icon" + (f"; near it: {', '.join(near)}" if near else ""))
            update["icon"] = found
        if widget is not None:
            update["widget"] = bool(widget)
        if color is not None:
            update["color"] = self.color_named(color)
        self._save(app.model_copy(update=update))
        if template.kind == "live" and resolved != app.params and template.view != "weather":
            self._live_file(app.id).unlink(missing_ok=True)  # another place or instruction: the last screen is not about it
        # The weather keeps the places it read: the ones still wanted show at once, and the new ones are read on the next
        # open (LiveApps.weather_moved).
        try:
            shown = self.get(app_id)
        except AppError:
            self._save(app)
            raise
        faults = unseen(shown, update)
        if faults:
            self._save(app)
            raise AppError(f"the change was saved but the app does not show it ({'; '.join(faults)}); nothing was changed. Say so to the person instead of saying it is done")
        # A setting (a goal, a reminder, the name, the icon, the colour, the widget on or off) is not a version by itself:
        # only a change of the screen is (apps/versions.py). Inside a build it is part of the build's one version.
        if self._held is not None:
            self._version(app_id, app, self._changed_words(app, template, update))
        return shown

    def _changed_words(self, app: Instance, template: AppTemplate, update: dict[str, Any]) -> str:
        """"Cambios en Meta, Color": the settings a change made different, by the names the person reads them by."""
        labels = self.settings.app_setting_labels
        names = [template.param_label(k, app.lang) for k, v in update["params"].items() if app.params.get(k) != v]
        for key in ("name", "icon", "widget", "color"):
            if key in update and getattr(app, key) != update[key]:
                names.append((labels.get(key) or {}).get(app.lang) or (labels.get(key) or {}).get("en") or key)
        words = app_words(self.settings, app.lang)
        return words.version_changed.format(what=", ".join(dict.fromkeys(names))) if names else words.version_changed.format(what="-")

    def changed_params(self, app: Instance, params: dict[str, Any], strict: bool = False) -> dict[str, str | float]:
        """The params an app would have with [params] changed, checked as when it is made."""
        template = self.template(app.template)
        merged = {**app.params, **params}
        for p in template.params:
            if p.singular_of and p.singular_of in params and p.name not in params:
                merged.pop(p.name, None)  # a new unit brings its own singular
        if strict:
            self.resolve(template.id, params, app.lang, strict=True)  # a name the template does not have is refused, not ignored
        return self.resolve(template.id, merged, app.lang)

    def match(self, name: str) -> Instance:
        """The app the person or the model means: by id, then by name, then by what it is about."""
        apps = self._all()
        wanted = slug(name)
        for test in (lambda a: a.id == name, lambda a: slug(a.name) == wanted or a.id == wanted, lambda a: same_subject(name, a.name)):
            found = [a for a in apps if test(a)]
            if len(found) == 1:
                return found[0]
            if len(found) > 1:
                raise AppError(f"more than one app could be {name}: {', '.join(a.id for a in found)}. Use its id")
        listed = ", ".join(f"{a.id} ({a.name})" for a in apps) or "none"
        raise AppError(f"there is no app called {name}; the person's apps are: {listed}", 404)

    def named(self, name: str) -> Instance | None:
        """The one app whose whole name (or id) is [name], ignoring case and accents, or None. Unlike `match`, nothing is
        guessed from what an app is about: "abre Spotify" must never open an app about music."""
        wanted = slug(name)
        found = [a for a in self._all() if wanted and (slug(a.name) == wanted or a.id == wanted)]
        return found[0] if len(found) == 1 else None

    def set_state(self, app_id: str, paused: bool | None = None, widget: bool | None = None) -> dict[str, Any]:
        app = self._instance(app_id)
        if paused is not None:
            self._save(app.model_copy(update={"state": "paused" if paused else "active"}))
        if widget is not None:
            return self.change(app_id, widget=widget)
        return self.get(app_id)

    def delete(self, app_id: str, keep_data: bool | None = None) -> None:
        """Removes the app and its data, which goes to `apps_dir/deleted` when app_keep_deleted_data is on (or [keep_data]
        says so). Notes stay, including one the app kept its data in before the store: notes are the person's."""
        app = self._instance(app_id)
        self._file(app_id).unlink(missing_ok=True)
        self._live_file(app_id).unlink(missing_ok=True)
        self.fills.discard(app_id)
        if self.deleted is not None:
            self.deleted(app_id)
        keep = self.settings.app_keep_deleted_data if keep_data is None else keep_data
        if app.store:
            self.store.discard(app.store, self.settings.apps_dir / "deleted" if keep else None)
        self.versions.discard(app.id, self.settings.apps_dir / "deleted" if keep else None)

    def copy_into(self, app_id: str, other: "AppBook") -> None:
        """Copies an app, its data and its live snapshot into another book (the app maker's scratch copy)."""
        app = self._instance(app_id)
        template = self.templates.get(app.template)
        if template is not None:
            app = self._stored(app, template)
        other._save(app)
        if app.store and self.store.exists(app.store):
            write_atomic(other.store.path(app.store), self.store.path(app.store).read_text(encoding="utf-8"))
        snap = self.snapshot(app.id)
        if snap is not None:
            other.save_snapshot(app.id, snap)
        self.fills.copy(app.id, other.fills)

    # --- versions: its look after each build or change, never its data ------------------------------------------

    def _version(self, app_id: str, before: Instance | None, summary: str) -> None:
        """Keeps the app as it is now as its newest version, by whoever makes the change (apps/versions.author). Inside
        one_version, only the look from before is noted, and the version is kept once the whole change is done."""
        if self._held is not None:
            self._held.setdefault(app_id, look_of(before) if before is not None else None)
            return
        try:
            now = self._instance(app_id)
        except AppError:
            return
        words = app_words(self.settings, now.lang)
        cut = clean_text(summary, self.settings.app_version_summary_chars)
        self.versions.record(app_id, look_of(before) if before is not None else None, look_of(now), cut, author(), self.now(), words.version_earlier)

    @contextmanager
    def one_version(self, summary: str | None = None) -> Iterator[None]:
        """Every change made inside is one version per app, summed up as [summary] (or by the first change's words when
        None): a build that sets params, fields, a screen and a widget is one step back, not four. Nothing is kept when
        the block fails."""
        if self._held is not None:  # already inside one: the outer one keeps the version
            yield
            return
        self._held = {}
        try:
            yield
        except BaseException:
            self._held = None
            raise
        held, self._held = self._held, None
        for app_id, before in held.items():
            try:
                now = self._instance(app_id)
            except AppError:
                continue
            words = app_words(self.settings, now.lang)
            said = summary or (words.version_made if before is None else words.version_changed.format(what="-"))
            self.versions.record(app_id, before, look_of(now), clean_text(said, self.settings.app_version_summary_chars), author(), self.now(), words.version_earlier)

    def versions_of(self, app_id: str) -> list[dict[str, Any]]:
        """The app's versions, newest first: when, who, what changed, and which one it shows now."""
        self._instance(app_id)
        return listed(self.versions.list(app_id))

    def restore(self, app_id: str, n: int) -> dict[str, Any]:
        """Takes the app back to how version [n] looked and gives it back as the person now sees it. Its data stays as it
        is now, and so do the answers the person gave for its tools and whether it is paused. The rollback is a version of
        its own, so it can be undone. Refused, with nothing changed, when the app would not show that version."""
        app = self._instance(app_id)
        found = self.versions.get(app_id, n)
        if found is None:
            raise AppError(f"the app has no version {n}", 404)
        look = found["look"]
        if look.get("template") not in (None, app.template):
            raise AppError("that version is of another kind of app, so its data could not be read with it", 409)
        try:
            back = Instance.model_validate({**app.model_dump(mode="json"), **{k: look[k] for k in RESTORED if k in look}})
        except ValueError:
            raise AppError("that version cannot be read; nothing was changed", 409) from None
        template = self.template(app.template)
        self._save(back)
        if template.kind == "live" and back.params != app.params:
            self._live_file(app.id).unlink(missing_ok=True)
        try:
            shown = self.get(app_id)
        except AppError:
            self._save(app)
            raise
        faults = restore_faults(shown, back, self.color_of(back)["name"])
        if faults:
            self._save(app)
            raise AppError(f"the version was put back but the app does not show it ({'; '.join(faults)}); nothing was changed")
        self._version(app_id, app, app_words(self.settings, app.lang).version_restored.format(n=n))
        return shown

    # --- copies -----------------------------------------------------------------------------------------------

    def copy_name(self, name: str, lang: str) -> str:
        """"Agua (copia)", or "Agua (copia 2)" when that is taken: a copy's name in [lang]."""
        words = app_words(self.settings, lang)
        taken = {slug(a.name) for a in self._all()}
        made, n = words.copy_name.format(name=name), 2
        while slug(made) in taken:
            made, n = words.copy_name_more.format(name=name, n=n), n + 1
        return made

    def duplicate(self, app_id: str, data: bool | None = None, lang: str | None = None) -> dict[str, Any]:
        """A new app made as a copy of this one: the same look, params and tools, a new id and the name of a copy in the
        person's language ([lang], or the app's). Its records come too when [data] says so (app_copy_data when None);
        otherwise it starts as a new app of its kind would. It keeps the answers the person gave for the original's
        tools (each host, each app it reads or writes to, allowed or refused), so a copy asks nothing the original did
        not; only a grant on the original's own data is left, since every app has its own. Its history starts with the
        copy."""
        app = self._instance(app_id)
        template = self.template(app.template)
        if self.settings.max_apps and len(self._all()) >= self.settings.max_apps:
            raise AppError("there are already as many apps as are allowed", 409)
        app = self._stored(app, template)
        with_data = self.settings.app_copy_data if data is None else bool(data)
        language = self.language(lang) if lang else app.lang
        name = self.copy_name(app.name, language)
        taken = {a.id for a in self._all()}
        base = slug(name)
        new_id, n = base, 1
        while new_id in taken:
            n += 1
            new_id = f"{base}-{n}"
        kept = [g for g in app.grants if (declared_app(g.tool) or ("", False))[0] != app.id]
        copy = app.model_copy(update={"id": new_id, "name": name, "own_name": name, "created": self._today(), "conversation": None, "grants": kept, "state": "active", "note": "", "store": "", "agents": None})
        if app.store:
            copy = copy.model_copy(update={"store": self.new_store_key(new_id)})
            ctx = self._context(copy, template)
            fields = self.fields_of(copy, template)
            if with_data and self.store.exists(app.store):
                # The file as it is, so every record comes whole, values of fields the app no longer declares included.
                write_atomic(self.store.path(copy.store), self.store.path(app.store).read_text(encoding="utf-8"))
            else:
                self.store.create(copy.store, fields, VIEWS[template.view].seed(copy.params, ctx), ctx.max_text)
        try:
            self._save(copy)
        except OSError:
            if copy.store:
                self.store.discard(copy.store, None)
            raise
        snap = self.snapshot(app.id) if template.kind == "live" else None
        if snap is not None:
            self.save_snapshot(new_id, snap)
        try:
            shown = self.get(new_id)
        except AppError:
            self.delete(new_id, keep_data=False)
            raise
        faults = restore_faults(shown, copy, self.color_of(copy)["name"])
        if faults:
            self.delete(new_id, keep_data=False)
            raise AppError(f"the copy was made but it does not show as the app does ({'; '.join(faults)}); nothing was made")
        self._version(new_id, None, app_words(self.settings, language).version_copied.format(name=app.name))
        return shown

    # --- another app's data, read by this one's parts -------------------------------------------------------

    @staticmethod
    def reads(app: Instance, write: bool = False) -> list[str]:
        """The other apps whose data this app's parts read (`app:<id>` among its tools), or with [write] add to or change
        (`app:<id>:write`), by id."""
        found = [declared_app(t) for t in app.tools]
        return [d[0] for d in found if d is not None and d[1] is write and d[0] != app.id]

    def reads_shown(self, app: Instance, write: bool = False) -> list[dict[str, Any]]:
        """Each app this one reads (or with [write], writes to), as the phone asks about it: its id and name, the tool to
        grant, and the person's answer (allow, deny, or ask when they have not said). An app that is gone is left out."""
        out = []
        for other in self.reads(app, write):
            try:
                name = self._instance(other).name
            except AppError:
                continue
            tool = scope_key(other, AppAction.CHANGE if write else AppAction.READ)
            said = next((g.permission.value for g in app.grants if g.tool == tool), "ask")
            out.append({"app": other, "name": name, "tool": tool, "permission": said})
        return out

    # --- agents and this app's data -----------------------------------------------------------------------------

    def ids(self) -> list[str]:
        return [app.id for app in self._all()]

    def legacy_changes(self) -> dict[str, Permission]:
        """The answers for changes by agents kept in apps from before levels per agent (apps/access.py moves them)."""
        return {app.id: app.agents for app in self._all() if app.agents is not None}

    def forget_legacy_changes(self) -> None:
        for app in self._all():
            if app.agents is not None:
                self._save(app.model_copy(update={"agents": None}))

    def is_note(self, app: Instance) -> bool:
        template = self.templates.get(app.template)
        return template is not None and template.kind == "note"

    def _agent_facts(self, app: Instance) -> dict[str, Any]:
        return {"conversation": app.conversation}

    def set_conversation(self, app_id: str, conversation: str | None) -> None:
        """Remembers the latest conversation with Medra opened from inside the app, so the app takes it up again."""
        app = self._instance(app_id)
        if app.conversation != conversation:
            self._save(app.model_copy(update={"conversation": conversation}))

    def set_fields(self, app_id: str, fields: list[dict[str, Any]]) -> dict[str, Any]:
        """Declares the fields an app's own screen adds to its template's entry (a boxing app's rounds). They are always
        optional, so the records it already has stay valid. A field its template already has cannot be declared again."""
        app = self._instance(app_id)
        template = self.template(app.template)
        if template.kind != "note":
            raise AppError("a live app has no records")
        given = [Piece.model_validate(f) for f in fields]
        taken = {f.name for f in template.entry.fields} if template.entry else set()
        clash = [f.name for f in given if f.name in taken]
        if clash:
            raise AppError(f"{', '.join(clash)} is already one of the template's fields")
        self._save(app.model_copy(update={"fields": [f.model_copy(update={"optional": True}) for f in given]}))
        shown = self.get(app_id)
        self._version(app_id, app, app_words(self.settings, app.lang).version_fields)
        return shown

    # --- live apps: what their source last gave ---------------------------------------------------------------

    def _live_file(self, app_id: str) -> Path:
        return self.settings.apps_dir / "live" / f"{Path(app_id).name}.json"

    def instance(self, app_id: str) -> Instance:
        return self._instance(app_id)

    def is_live(self, app: Instance) -> bool:
        template = self.templates.get(app.template)
        return template is not None and template.kind == "live"

    def refreshes(self, app: Instance) -> bool:
        """Whether a live app's source is read again on open and on a schedule: not for a filled app (its routines write
        it) nor for a widget (its source is read each time it is drawn)."""
        template = self.templates.get(app.template)
        return template is not None and template.kind == "live" and template.view not in WRITTEN_VIEWS

    def live_apps(self) -> list[Instance]:
        return [a for a in self._all() if self.refreshes(a)]

    # --- filled apps: what the routines that fill them wrote (apps/fills.py) ----------------------------------

    def is_filled(self, app: Instance) -> bool:
        template = self.templates.get(app.template)
        return template is not None and template.view == "filled"

    def filled_apps(self) -> list[Instance]:
        return [a for a in self._all() if self.is_filled(a)]

    def fills_of(self, app_id: str) -> list[dict[str, Any]]:
        """The app's fills, oldest first."""
        return list(self.fills.read(app_id)["fills"])

    def fills_today(self, app_id: str) -> int:
        now = self.now()
        made = [fill_moment(f.get("made_at")) for f in self.fills_of(app_id)]
        return sum(1 for m in made if m is not None and (m.astimezone(now.tzinfo) if now.tzinfo else m).date() == now.date())

    def add_fill(self, app_id: str, raw: Any, routine: str, agent: str, about: str, valid_until: datetime, tools_used: list[str] | None = None) -> dict[str, Any]:
        """Keeps what a routine wrote into the app it fills, checked against the kinds its template draws and the
        `fill.*` limits, and gives the app back as the person now sees it. Refused, with nothing kept, when the app is
        not a filled one, is paused, was filled `fill.max_per_app_per_day` times today, or does not show the new fill."""
        app = self._instance(app_id)
        template = self.template(app.template)
        if template.view != "filled":
            raise AppError(f"{app.name} is not filled by a routine: log an entry with add instead")
        if app.state == "paused":
            raise AppError("that app is paused", 409)
        if self.fills_today(app_id) >= self.settings.fill.max_per_app_per_day:
            raise AppError(f"{app.name} was already filled {self.settings.fill.max_per_app_per_day} times today", 429)
        try:
            clean = clean_fill(raw, template.sections, self.settings)
        except FillError as error:
            raise AppError(str(error)) from error
        now = self.now()
        previous = (self.fills_of(app_id) or [None])[-1]
        record = {
            **clean,
            "for": about,
            "valid_until": valid_until.isoformat(timespec="minutes"),
            "routine": routine,
            "agent": agent,
            "made_at": now.isoformat(timespec="seconds"),
            "tools_used": list(dict.fromkeys(tools_used or [])),
        }
        self.fills.add(app_id, record)
        shown = self.get(app_id)
        if (self.fills_of(app_id) or [None])[-1] != record:
            raise AppError("the fill was written but the app does not show it; say so instead of saying it is done", 500)
        if self.after_fill is not None:
            self.after_fill(app_id, previous, record)
        return shown

    def fill_failed(self, app_id: str, error: str, key: str = "failed") -> None:
        """The latest run that should have filled the app did not: its last good fill stays, with when and why."""
        self.fills.failed(app_id, self.now(), error, key)

    def fill_opened(self, app_id: str) -> None:
        """The person opened the app or its widget was drawn: it counts as used (`fill.pause_unopened_days`)."""
        self.fills.opened(app_id, self.now())

    def opened_at(self, app_id: str) -> datetime | None:
        return fill_moment(self.fills.read(app_id).get("opened_at"))

    def _waiting_text(self, app: Instance, routines: list[dict[str, Any]], words: Any) -> str:
        """What a filled app says while it has nothing current: when it is written next, that it is paused for not being
        opened, or that nothing fills it any more."""
        now = self.now()
        nexts = sorted(n for r in routines if not r.get("paused") and (n := fill_moment(r.get("next"))) is not None)
        if nexts:
            at = nexts[0].astimezone(now.tzinfo) if now.tzinfo else nexts[0]
            clock = at.strftime("%H:%M")
            if at.date() == now.date():
                return words.filled_waiting.format(name=app.name, time=clock)
            day = words.tomorrow if (at.date() - now.date()).days == 1 else short_date(at.date(), now.date(), words)
            return words.filled_waiting_day.format(name=app.name, date=day, time=clock)
        if any("unopened" in (r.get("paused_for") or []) for r in routines):
            return words.filled_paused.format(days=self.settings.fill.pause_unopened_days)
        return words.filled_none.format(name=app.name)

    def filled_summary(self, app: Instance) -> dict[str, Any]:
        """What a filled app's screen and widget draw (data.summary): the state of its newest fill, its content newest per
        section, the line, and the one status line for that state."""
        data = self.fills.read(app.id)
        fills = list(data["fills"])
        now = self.now()
        words = app_words(self.settings, app.lang)
        newest = fills[-1] if fills else None
        state = state_of(newest, now, self.settings)
        groups = fill_shown(fills, now, self.settings) if state in ("current", "stale") else []
        for group in groups:
            when = fill_moment(group.get("made_at"))
            group["updated_text"] = self.updated_text(when, app.lang) if when else ""
            group["age_text"] = age_text(when, now, words, self.settings, short_date) if when else ""
        routines = self.fill_routines(app.id)
        made = fill_moment(newest.get("made_at")) if newest else None
        failed = fill_moment(data.get("failed_at"))
        if state == "current":
            status = self.updated_text(made, app.lang) if made else ""
        elif state == "stale":
            status = age_text(made, now, words, self.settings, short_date) if made else ""
        else:
            status = self._waiting_text(app, routines, words)
        failed_local = (failed.astimezone(now.tzinfo) if now.tzinfo else failed) if failed else None
        weather = self.shows_weather(app)
        return {
            # Weather first (apps/day_weather.py): its own widget, the forecast it keeps, and the line under it.
            "variant": "weather" if weather else None,
            "weather": self.day_weather(app) if weather else None,
            "app_icon": {"name": app.icon, "paths": icons.paths(app.icon)} if weather else None,
            "state": state,
            "status_text": status,
            "line": newest.get("line", "") if newest and state in ("current", "stale") else "",
            "groups": groups,
            "sections": [s for g in groups for s in g["sections"]],
            "failed": failed is not None,
            "failed_text": words.filled_failed.format(time=failed_local.strftime("%H:%M")) if failed_local else "",
            "made_at": newest.get("made_at") if newest else None,
            "valid_until": newest.get("valid_until") if newest else None,
            "routines": routines,
        }

    def shows_weather(self, app: Instance) -> bool:
        """Whether a filled app draws the weather first (its `weather` param, on for Tu día): it keeps a forecast of its
        own, read again on its own interval (apps/live.py)."""
        return self.is_filled(app) and app.params.get("weather") == "on"

    def day_weather(self, app: Instance) -> dict[str, Any] | None:
        """What a filled app's widget draws of the weather, from the forecast it keeps; None before the first one."""
        weather = self.templates.get("weather")
        if weather is None:
            return None
        texts = self.template(app.template).words(app.lang)
        return day_weather(self.snapshot(app.id), weather, app.lang, self.now(), self.settings, app_words(self.settings, app.lang), texts)

    def _get_piece(self, app: Instance, template: AppTemplate, ctx: Context) -> dict[str, Any]:
        """A widget with no app of its own (apps/widget.json) as GET /apps/{id} sends it: its source read now (apps/pieces.py)
        and drawn by its template's program for that source, or by the one the maker wrote for it."""
        summary = piece_summary(str(app.params.get("source") or "none"), ctx.words, self.sources, self.settings, app.params)
        parts = {"params": app.params, "data": summary, "words": ctx.words, "app": {"id": app.id, "name": app.name}, "parts": self.parts_of(template)}
        programs = template.program(summary.get("variant"))
        return {
            **self._row(app),
            "params": app.params,
            "lang": app.lang,
            "inputs": [],
            "program": fill(self._shown(app, programs.screen), **parts),
            "widget_program": fill(self._shown(app, programs.widget, widget=True), **parts) if app.widget else None,
            # Its template's widgets are free parts, so Medra's home draws them live like one the maker wrote.
            "widget_written": True,
            "data": {"entries": [], "ignored_lines": 0, "summary": summary},
            "words": ctx.words,
            "tools": self.declared(app),
            "grants": [g.model_dump() for g in app.grants],
            "reads": self.reads_shown(app),
            "writes": self.reads_shown(app, write=True),
            **self._agent_facts(app),
        }

    def make_widget(self, source: str, name: str, lang: str | None = None, look: dict[str, Any] | None = None, program: str | None = None) -> dict[str, Any]:
        """A widget with no app of its own: an app of the widget template with no full screen, left out of the list of
        apps, its widget on, with [look] and, when given, a program of its own. Read back like any app."""
        made = self.create("widget", {"what": name, "source": source}, widget=True, lang=lang, strict=True)
        app = self._instance(made["id"])
        try:
            self._save(app.model_copy(update={"standalone": True, "look": WidgetLook(**{"name": name, **(look or {})})}))
            if program:
                self.set_widget(app.id, program)
            shown = self.get(app.id)
        except (AppError, ValueError) as error:
            self.delete(app.id, keep_data=False)
            raise AppError(f"that widget cannot be made: {error}") from error
        if not shown["standalone"] or not shown["widgets"]:
            self.delete(app.id, keep_data=False)
            raise AppError("the widget was made but it does not show; nothing was made", 500)
        return shown

    def every_widget(self) -> list[dict[str, Any]]:
        """Every widget of every app, the ones with no app of their own included, as the phone draws them. An app that
        cannot be read is left out."""
        out = []
        for app in self._all():
            if app.state != "active" or not (app.widget or app.widgets):
                continue
            try:
                out += self.get(app.id)["widgets"]
            except AppError:
                continue
        return out

    def _get_filled(self, app: Instance, template: AppTemplate, ctx: Context) -> dict[str, Any]:
        """A filled app as GET /apps/{id} sends it: the template's screen (or the maker's) drawing what its routines wrote.
        Nothing is made here."""
        summary = self.filled_summary(app)
        parts = {"params": app.params, "data": summary, "words": ctx.words, "app": {"id": app.id, "name": app.name}, "parts": self.parts_of(template)}
        programs = template.program(summary.get("variant"))
        screen = fill(self._shown(app, programs.screen), **parts)
        widget = fill(self._shown(app, programs.widget, widget=True), **parts)
        data = self.fills.read(app.id)
        failed = fill_moment(data.get("failed_at"))
        made = fill_moment(summary.get("made_at"))
        return {
            **self._row(app),
            "params": app.params,
            "lang": app.lang,
            "inputs": [],
            "program": screen,
            "widget_program": widget if app.widget else None,
            # Its template's widget is a free part too, so Medra's home draws it live like one the maker wrote.
            "widget_written": True,
            "data": {"entries": [], "ignored_lines": 0, "summary": summary},
            "words": ctx.words,
            "tools": self.declared(app),
            "grants": [g.model_dump() for g in app.grants],
            "reads": self.reads_shown(app),
            "writes": self.reads_shown(app, write=True),
            "live": {
                "source": "routine",
                "state": summary["state"],
                "updated_at": made.isoformat(timespec="seconds") if made else None,
                "updated_text": summary["status_text"],
                "valid_until": summary["valid_until"],
                "stale": summary["state"] != "current",
                "failed": failed is not None,
                "failed_at": failed.isoformat(timespec="seconds") if failed else None,
                "error": data.get("error") if failed else None,
                "routines": summary["routines"],
            },
            **self._agent_facts(app),
        }

    def snapshot(self, app_id: str) -> dict[str, Any] | None:
        """The last thing a live app's source gave: `{made_at, ...}`, plus `failed_at` and `error` when the latest try failed."""
        try:
            found = json.loads(self._live_file(app_id).read_text())
        except (OSError, ValueError):
            return None
        return found if isinstance(found, dict) else None

    def save_snapshot(self, app_id: str, snap: dict[str, Any]) -> None:
        write_atomic(self._live_file(app_id), json.dumps(snap, ensure_ascii=False, indent=2))

    def every(self, app: Instance) -> float:
        """How old a live app's screen may be, in minutes, before it is made again."""
        template = self.template(app.template)
        if template.view == "weather":
            return float(self.settings.app_weather_refresh_minutes)
        if template.view == "filled":
            return float(self.settings.fill.weather_minutes)
        if template.view in PANEL_VIEWS:
            return float(self.settings.panel.refresh_minutes[template.view])
        return float(app.params.get("every") or template.param("every").default)

    def due(self, app: Instance, snap: dict[str, Any] | None = None, now: datetime | None = None) -> bool:
        """Whether opening the app should make its screen again: never made, or older than its interval, and not
        right after a failed try (that waits `app_live_retry_seconds`)."""
        snap = self.snapshot(app.id) if snap is None else snap
        now = now or self.now()
        failed = moment(snap.get("failed_at")) if snap else None
        if failed and (now - failed).total_seconds() < self.settings.app_live_retry_seconds:
            return False
        made = moment(snap.get("made_at")) if snap else None
        return made is None or now - made >= timedelta(minutes=self.every(app))

    def updated_text(self, made: datetime, lang: str) -> str:
        """"Actualizado a las 10:30", "Updated Oct 18 at 22:10": when the screen was made, in the app's language."""
        words = app_words(self.settings, lang)
        now = self.now()
        local = made.astimezone(now.tzinfo) if now.tzinfo else made
        clock = local.strftime("%H:%M")
        if local.date() == now.date():
            return words.updated_today.format(time=clock)
        return words.updated_on.format(date=short_date(local.date(), now.date(), words), time=clock)

    def _get_live(self, app: Instance, template: AppTemplate, ctx: Context) -> dict[str, Any]:
        """A live app as GET /apps/{id} sends it: the last screen its source gave, and when it was made. Nothing is made here."""
        snap = self.snapshot(app.id) or {}
        now = self.now()
        made = moment(snap.get("made_at"))
        failed = moment(snap.get("failed_at"))
        status = ctx.words["failed"] if failed else ctx.words.get("making", ctx.words["failed"])
        if failed and snap.get("error_key") == "not_found" and "not_found" in ctx.words:
            status = ctx.words["not_found"].format(place=app.params.get(template.params[0].name, ""))
        icon = app.icon
        panel = template.view in PANEL_VIEWS
        waiting = template.program("waiting" if panel else "unavailable")
        summary: dict[str, Any] = {"status_text": status, **({"candidates": []} if panel else {})}
        parts = {"params": app.params, "data": summary, "words": ctx.words, "app": {"id": app.id, "name": app.name}, "parts": self.parts_of(template)}
        screen, widget = fill(waiting.screen, **parts), fill(waiting.widget, **parts)
        if template.view == "weather" and isinstance(snap.get("forecast"), dict):
            s = self.settings
            summary = weather_summary(snap["forecast"], template, ctx, now, s.app_weather_rain_percent, s.app_weather_hour_step, s.app_icon_meanings, s.app_weather_icon_fallback)
            # Tiempo's pages, where the person is first (apps/tiempo.py); the keys above are the first place's.
            # A saved place the person took away since the last read is not shown.
            saved = {p.casefold() for p in saved_places(app.params.get("place"))}
            shown = {**snap, "places": [p for p in snap.get("places") or [] if p.get("here") or str(p.get("asked") or "").casefold() in saved]} if "places" in snap else snap
            summary["places"] = tiempo_places(shown, template, ctx, now, s.weather_app, made, lambda day: short_date(day, now.date(), ctx.shared))
            parts = {**parts, "data": summary}
            screen, widget = fill(template.screen, **parts), fill(template.widget, **parts)
            icon = summary["app_icon"]
        elif template.view == "weather" and snap.get("places") == [] and made:
            # No place yet (none saved and none known where the person is): the app's own page asks for one.
            summary = {"variant": None, "places": [], "status_text": ctx.words.get("no_place", status)}
            parts = {**parts, "data": summary}
            screen, widget = fill(template.screen, **parts), fill(template.widget, **parts)
        elif panel and isinstance(snap.get("panel"), dict):
            summary = panel_summary(template.view, snap["panel"], app.params, ctx)
            parts = {**parts, "data": summary}
            programs = template.program(summary.get("variant"))
            screen, widget = fill(programs.screen, **parts), fill(programs.widget, **parts)
        elif template.view == "live" and isinstance(snap.get("screen"), str) and snap["screen"]:
            screen = snap["screen"]
            widget = snap.get("widget") or widget
            summary = {}  # the agent's screen carries its own figures
        if app.screen:  # the live source's screen is already filled; the agent's is filled here
            screen = fill(self._shown(app, screen), **parts)
        if app.widget_screen:
            widget = fill(self._shown(app, widget, widget=True), **parts)
        every = self.every(app)
        return {
            **self._row(app),
            "icon": icon,
            "params": app.params,
            "lang": app.lang,
            "inputs": [],
            "program": screen,
            "widget_program": widget if app.widget else None,
            # The weather's widget is a free part, so Medra's home draws it live like one the maker wrote.
            "widget_written": bool(app.widget_screen) or template.view == "weather",
            "data": {"entries": [], "ignored_lines": 0, "summary": summary},
            # Its words, for a part that draws them (the weather's).
            "words": ctx.words,
            "reads": self.reads_shown(app),
            "writes": self.reads_shown(app, write=True),
            "live": {
                "source": "weather" if template.view == "weather" else "panel" if panel else "agent",
                "every_minutes": every,
                "updated_at": made.isoformat(timespec="seconds") if made else None,
                "updated_text": self.updated_text(made, app.lang) if made else None,
                "next_at": (made + timedelta(minutes=every)).isoformat(timespec="seconds") if made else None,
                "stale": made is None or now - made >= timedelta(minutes=every),
                "failed": failed is not None,
                "failed_at": failed.isoformat(timespec="seconds") if failed else None,
                "error": snap.get("error") if failed else None,
                "tools_used": snap.get("tools_used", []),
            },
        }

    # --- offers the person turned down -----------------------------------------------------------------------

    def offer_id(self, template_id: str, params: dict[str, Any]) -> str:
        template = self.template(template_id)
        return f"offer-{template.id}-{subject_of(template, params)}"

    def _declined_file(self) -> Path:
        return self.settings.apps_dir / "declined.json"

    def declined(self) -> list[dict[str, str]]:
        try:
            raw = json.loads(self._declined_file().read_text())
        except (OSError, ValueError):
            return []
        return [r for r in raw if isinstance(r, dict) and isinstance(r.get("id"), str)] if isinstance(raw, list) else []

    def is_declined(self, template_id: str, params: dict[str, Any]) -> bool:
        template = self.template(template_id)
        subject = str(params.get(template.params[0].name, ""))
        return any(r.get("template") == template_id and same_subject(subject, str(r.get("subject", ""))) for r in self.declined())

    def decline(self, template_id: str, params: dict[str, Any] | None = None) -> str:
        """Remembers that the person said no to this offer, so it is not made again unless they ask for the app."""
        template = self.template(template_id)
        resolved = self.resolve(template_id, params)
        offer = self.offer_id(template_id, resolved)
        rows = [r for r in self.declined() if r["id"] != offer]
        rows.append({"id": offer, "template": template_id, "subject": clean_text(resolved[template.params[0].name], 80), "at": self._today().isoformat()})
        if self.settings.app_offers_remembered:
            rows = rows[-self.settings.app_offers_remembered :]
        write_atomic(self._declined_file(), json.dumps(rows, indent=2, ensure_ascii=False) + "\n")
        return offer


def reminder_times(start: str, end: str, every: float) -> list[str]:
    """The times of the day a reminder goes off every [every] hours from [start] to [end], both included when they fall on the step."""
    def minutes(t: str) -> int:
        h, m = t.split(":")
        return int(h) * 60 + int(m)

    first, last, step = minutes(start), minutes(end), max(int(round(every * 60)), 15)
    if last < first:
        last += 24 * 60
    return [f"{(t // 60) % 24:02d}:{t % 60:02d}" for t in range(first, last + 1, step)]


def reminder_of(template: AppTemplate, app: Instance, ctx: Context) -> dict[str, Any] | None:
    """When the phone should remind the person, worked out from the app's params, with the words of the notification.
    The phone keeps the schedule and asks for nothing: changing it is changing these params (POST /apps/{id}/params)."""
    r = template.reminder
    if r is None:
        return None
    p = app.params
    times = [str(p[r.at])] if r.at else reminder_times(str(p[r.start]), str(p[r.end]), float(p[r.every]))
    return {
        "on": p.get(r.switch) == "on",
        "times": times,
        "days": sorted(due_days(p.get(r.days))) if r.days else list(range(1, 8)),
        "title": ctx.words["remind_title"].format(name=app.name),
        "text": ctx.words["remind_text"].format(name=app.name),
        "params": {k: v for k, v in {"switch": r.switch, "every": r.every, "start": r.start, "end": r.end, "at": r.at}.items() if v},
        "every": p.get(r.every) if r.every else None,
        "start": p.get(r.start) if r.start else None,
        "end": p.get(r.end) if r.end else None,
        "at": p.get(r.at) if r.at else None,
    }


def moment(value: Any) -> datetime | None:
    """A time kept as ISO text, or None."""
    try:
        return datetime.fromisoformat(str(value)) if value else None
    except ValueError:
        return None


def shows(program: str, screen: str) -> bool:
    """Whether a filled program is [screen]: its first statement (the root line) is the screen's, since filling only
    changes the values of the slots."""
    first = lambda text: next((line.strip() for line in text.splitlines() if line.strip()), "")
    return first(program) == first(screen)


def paints(shown: dict[str, Any]) -> bool:
    """Whether an app as it is shown draws anything in its own hue: a free-form part that reads `--data`, which the
    stylesheet every part gets sets to the app's colour."""
    return any("var(--data)" in (shown.get(k) or "") for k in ("program", "widget_program"))


def unseen(shown: dict[str, Any], change: dict[str, Any]) -> list[str]:
    """What of [change] the app as [shown] does not show. Empty when the person will see all of it."""
    params = change.get("params") or {}
    faults = [f"{k} is {shown['params'].get(k)!r}, not {v!r}" for k, v in params.items() if shown["params"].get(k) != v]
    for key in ("name", "icon"):
        if key in change and shown.get(key) != change[key]:
            faults.append(f"its {key} is {shown.get(key)!r}")
    if "widget" in change and (bool(shown.get("widget")) != change["widget"] or (change["widget"] and not shown.get("widget_program"))):
        faults.append("its widget is not " + ("on" if change["widget"] else "off"))
    if "color" in change:
        if (shown.get("color") or {}).get("name") != change["color"]:
            faults.append("its colour did not change")
        elif not paints(shown):
            faults.append("its screen draws nothing in its own colour")
    return faults


def restore_faults(shown: dict[str, Any], app: Instance, color: str) -> list[str]:
    """What of [app]'s look the app as [shown] does not show: its params, its name, its colour, its widget and its own
    screen. Empty when the person sees it as [app] says."""
    faults = [f"{k} is {shown['params'].get(k)!r}, not {v!r}" for k, v in app.params.items() if shown["params"].get(k) != v]
    if shown.get("name") != app.name:
        faults.append(f"its name is {shown.get('name')!r}")
    if (shown.get("color") or {}).get("name") != color:
        faults.append("its colour is not the version's")
    if bool(shown.get("widget")) != app.widget or (app.widget and not shown.get("widget_program")):
        faults.append("its widget is not " + ("on" if app.widget else "off"))
    if app.screen and not shows(shown.get("program") or "", app.screen):
        faults.append("its screen is not the version's")
    return faults
