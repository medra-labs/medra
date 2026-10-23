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
from collections.abc import Callable
from datetime import date, datetime, timedelta
from pathlib import Path
from typing import Any

from pydantic import BaseModel, ConfigDict, Field, model_validator

from medra.apps.store import AppStore, write_atomic
from medra.harness.manifest import AppCaller, Grant, Permission
from medra.apps import icons
from medra.apps.template import AppError, AppTemplate, Piece, clean_text, fill, load_templates, resolve_params, title_of
from medra.apps.sectors import SECTOR_VIEWS, due_days
from medra.apps.views import VIEWS as NOTE_VIEWS
from medra.apps.views import Context
from medra.apps.weather import weather_summary
from medra.apps.words import app_words, short_date
from medra.proactive import write_json
from medra.settings import Settings
from medra.tools.notes import NAME


# The habit view of views.py is replaced by the one that knows the days a habit is due.
VIEWS = {**NOTE_VIEWS, **SECTOR_VIEWS}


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
        self.store = AppStore(settings.apps_dir / "data", settings.app_store_max_bytes)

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

    def listing(self) -> list[dict[str, object]]:
        return [self._row(a) for a in self._all()]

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
        return Context(self._today(), app.created, self.settings.app_chart_days, template.words(lang), self.settings.app_max_entry_chars, app_words(self.settings, app.lang), clock, template.numbers)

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
            self._save(Instance(id=app_id, template=template.id, name=title, icon=template.icon, params=resolved, widget=widget, lang=language, created=self._today()))
            return self.get(app_id)
        app = Instance(id=app_id, template=template.id, name=title, icon=template.icon, params=resolved, widget=widget, lang=language, created=self._today(), store=self.new_store_key(app_id))
        ctx = self._context(app, template)
        self.store.create(app.store, self.fields_of(app, template), VIEWS[template.view].seed(resolved, ctx), ctx.max_text)
        try:
            self._save(app)
        except OSError:
            self.store.discard(app.store, None)
            raise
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
        app = self._instance(app_id)
        template = self.template(app.template)
        ctx = self._context(app, template)
        if template.kind == "live":
            return self._get_live(app, template, ctx)
        app = self._stored(app, template)
        entries = self._entries(app, template)
        summary = VIEWS[template.view].summary(entries, app.params, ctx)
        parts = {"params": app.params, "data": summary, "words": ctx.words, "app": {"id": app.id, "name": app.name}, "parts": template.part_html}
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
            "data": {"entries": [{k: v.isoformat() if isinstance(v, date) else v for k, v in e.items()} for e in shown], "ignored_lines": 0, "summary": summary},
            "fields": [f.model_dump() for f in self.fields_of(app, template)],
            "reminder": reminder_of(template, app, ctx),
            "words": ctx.words,
            "tools": self.declared(app),
            "grants": [g.model_dump() for g in app.grants],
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
        own = f"app:{app.id}"
        grants = [Grant(tool=own, permission=Permission.ALLOW)] + [g for g in app.grants if g.tool != own]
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
        data = VIEWS[template.view].summary([], params, ctx) if template.kind == "note" else {}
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
        if template.kind == "live" and resolved != app.params:
            self._live_file(app.id).unlink(missing_ok=True)  # another place or instruction: the last screen is not about it
        try:
            shown = self.get(app_id)
        except AppError:
            self._save(app)
            raise
        faults = unseen(shown, update)
        if faults:
            self._save(app)
            raise AppError(f"the change was saved but the app does not show it ({'; '.join(faults)}); nothing was changed. Say so to the person instead of saying it is done")
        return shown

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
        keep = self.settings.app_keep_deleted_data if keep_data is None else keep_data
        if app.store:
            self.store.discard(app.store, self.settings.apps_dir / "deleted" if keep else None)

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
        return self.get(app_id)

    # --- live apps: what their source last gave ---------------------------------------------------------------

    def _live_file(self, app_id: str) -> Path:
        return self.settings.apps_dir / "live" / f"{Path(app_id).name}.json"

    def instance(self, app_id: str) -> Instance:
        return self._instance(app_id)

    def is_live(self, app: Instance) -> bool:
        template = self.templates.get(app.template)
        return template is not None and template.kind == "live"

    def live_apps(self) -> list[Instance]:
        return [a for a in self._all() if self.is_live(a)]

    def snapshot(self, app_id: str) -> dict[str, Any] | None:
        """The last thing a live app's source gave: `{made_at, ...}`, plus `failed_at` and `error` when the latest try failed."""
        try:
            found = json.loads(self._live_file(app_id).read_text())
        except (OSError, ValueError):
            return None
        return found if isinstance(found, dict) else None

    def save_snapshot(self, app_id: str, snap: dict[str, Any]) -> None:
        write_json(self._live_file(app_id), snap)

    def every(self, app: Instance) -> float:
        """How old a live app's screen may be, in minutes, before it is made again."""
        template = self.template(app.template)
        if template.view == "weather":
            return float(self.settings.app_weather_refresh_minutes)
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
        waiting = template.program("unavailable")
        summary: dict[str, Any] = {"status_text": status}
        parts = {"params": app.params, "data": summary, "words": ctx.words, "app": {"id": app.id, "name": app.name}}
        screen, widget = fill(waiting.screen, **parts), fill(waiting.widget, **parts)
        if template.view == "weather" and isinstance(snap.get("forecast"), dict):
            s = self.settings
            summary = weather_summary(snap["forecast"], template, ctx, now, s.app_weather_rain_percent, s.app_weather_hour_step, s.app_icon_meanings, s.app_weather_icon_fallback)
            parts = {**parts, "data": summary}
            screen, widget = fill(template.screen, **parts), fill(template.widget, **parts)
            icon = summary["app_icon"]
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
            "data": {"entries": [], "ignored_lines": 0, "summary": summary},
            "live": {
                "source": "weather" if template.view == "weather" else "agent",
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
        self.settings.apps_dir.mkdir(parents=True, exist_ok=True)
        self._declined_file().write_text(json.dumps(rows, indent=2, ensure_ascii=False) + "\n")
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
