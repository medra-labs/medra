"""The apps a person has. Each is made from a template, keeps its data in one Markdown note, and can be paused or deleted.

An app is a small file in `apps_dir` (which template, the params, whether it has a widget, paused or not). What it
knows lives in the note, which is the person's: deleting the app leaves the note where it is, and a note edited by
hand is read as it stands. Offers the person turned down are remembered in `declined.json` next to the apps.
"""

import json
import re
import unicodedata
from collections.abc import Callable
from datetime import date, datetime, timedelta
from pathlib import Path
from typing import Any

from pydantic import BaseModel, ConfigDict

from medra.apps.note import parse, render
from medra.apps.template import AppError, AppTemplate, clean_text, fill, load_templates, resolve_params, title_of
from medra.apps.views import VIEWS, Context
from medra.apps.weather import weather_summary
from medra.apps.words import app_words, short_date
from medra.proactive import write_json
from medra.settings import Settings
from medra.tools.notes import NAME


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
    note: str = ""  # a live app keeps no note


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


class AppBook:
    def __init__(self, settings: Settings, templates: dict[str, AppTemplate] | None = None, today: date | None = None, clock: Callable[[], datetime] | None = None):
        self.settings = settings
        self.templates = load_templates(settings.app_templates_dir) if templates is None else templates
        self.today = today
        self.clock = clock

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
                found.append(Instance.model_validate_json(f.read_text()))
            except ValueError:
                continue  # a file that is not an app, or was edited into one that is not, is left alone
        return sorted(found, key=lambda a: (a.created, a.id))

    def _instance(self, app_id: str) -> Instance:
        file = self._file(app_id)
        try:
            return Instance.model_validate_json(file.read_text())
        except (OSError, ValueError):
            raise AppError("there is no such app", 404) from None

    def _save(self, app: Instance) -> None:
        self.settings.apps_dir.mkdir(parents=True, exist_ok=True)
        self._file(app.id).write_text(app.model_dump_json(indent=2) + "\n")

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
            "description": template.description if template else "",
            "state": app.state,
            "widget": app.widget,
            "note": app.note,
            "created": app.created.isoformat(),
        }

    def find(self, template_id: str, params: dict[str, Any]) -> Instance | None:
        """An app of this template about the same subject, if the person already has one."""
        template = self.template(template_id)
        subject = str(params.get(template.params[0].name, ""))
        # A live screen's name is free words ("Precio del bitcoin", "Precio del oro"): only the same name is the same app.
        same = (lambda a, b: slug(a) == slug(b)) if template.kind == "live" else same_subject
        return next((a for a in self._all() if a.template == template_id and same(subject, str(a.params.get(template.params[0].name, "")))), None)

    # --- the note --------------------------------------------------------------------------------------------

    def _note_path(self, name: str) -> Path:
        if not NAME.match(name) or ".." in name:
            raise AppError("that is not a valid note name")
        folder = self.settings.notes_dir
        path = folder / f"{name}.md"
        if path.is_symlink() or (path.exists() and path.resolve().parent != folder.resolve()):
            raise AppError("that note cannot be used", 409)
        return path

    def _note_name(self, title: str) -> str:
        plain = re.sub(r"\.{2,}", ".", re.sub(r"[^\w .-]+", " ", self.settings.app_note_pattern.format(name=title)))
        base = re.sub(r"\s+", " ", plain).strip(" .-")[:90] or "App"
        name, n = base, 1
        taken = {a.note for a in self._all()}
        while name in taken or self._note_path(name).exists():
            n += 1
            name = f"{base} {n}"
        return name

    def _read(self, path: Path) -> str:
        if not path.is_file():
            return ""
        with path.open("rb") as handle:
            return handle.read(self.settings.max_note_bytes).decode("utf-8", errors="replace")

    def _append(self, path: Path, lines: list[str], header: str = "") -> None:
        existing = path.read_text(encoding="utf-8", errors="replace") if path.is_file() else ""
        if not existing:
            existing = header
        addition = ("\n" if existing and not existing.endswith("\n") else "") + "".join(line + "\n" for line in lines)
        if len((existing + addition).encode()) > self.settings.max_note_bytes:
            raise AppError("the note is full, so nothing was added", 409)
        self.settings.notes_dir.mkdir(parents=True, exist_ok=True)
        path.write_text(existing + addition, encoding="utf-8")

    # --- making, reading, changing ---------------------------------------------------------------------------

    def _context(self, app: Instance, template: AppTemplate) -> Context:
        lang = app.lang if app.lang in template.texts else (self.settings.app_default_language if self.settings.app_default_language in template.texts else "en")
        return Context(self._today(), app.created, self.settings.app_chart_days, template.words(lang), self.settings.app_max_entry_chars, app_words(self.settings, app.lang))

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
        app = Instance(id=app_id, template=template.id, name=title, icon=template.icon, params=resolved, widget=widget, lang=language, created=self._today(), note=self._note_name(title))
        ctx = self._context(app, template)
        seed = [render(e, template.entry, ctx.max_text) for e in VIEWS[template.view].seed(resolved, ctx)]
        header = f"# {title}\n\n{ctx.words['note_intro']}\n\n"
        self._append(self._note_path(app.note), seed, header)
        self._save(app)
        return self.get(app.id)

    def _entries(self, app: Instance, template: AppTemplate) -> tuple[list[dict[str, Any]], int]:
        return parse(self._read(self._note_path(app.note)), template.entry, self.settings.app_max_entries)

    def get(self, app_id: str) -> dict[str, Any]:
        app = self._instance(app_id)
        template = self.template(app.template)
        ctx = self._context(app, template)
        if template.kind == "live":
            return self._get_live(app, template, ctx)
        entries, ignored = self._entries(app, template)
        summary = VIEWS[template.view].summary(entries, app.params, ctx)
        parts = {"params": app.params, "data": summary, "words": ctx.words, "app": {"id": app.id, "name": app.name}}
        programs = template.program(summary.get("variant"))
        shown = entries[-self.settings.app_entries_returned :] if self.settings.app_entries_returned else []
        return {
            **self._row(app),
            "params": app.params,
            "lang": app.lang,
            "inputs": [{**i.model_dump(exclude_none=True), "label": template.input_label(i.name, app.lang)} for i in template.inputs],
            "program": fill(programs.screen, **parts),
            "widget_program": fill(programs.widget, **parts) if app.widget else None,
            "data": {"entries": [{k: v.isoformat() if isinstance(v, date) else v for k, v in e.items()} for e in shown], "ignored_lines": ignored, "summary": summary},
        }

    def append(self, app_id: str, values: dict[str, Any]) -> dict[str, Any]:
        """Writes what the person logged as lines in the note, then returns the app as it is now."""
        app = self._instance(app_id)
        template = self.template(app.template)
        if template.kind == "live":
            raise AppError("a live app has no entries: it reads its data by itself. Refresh it instead (POST /apps/{id}/refresh)", 409)
        if app.state == "paused":
            raise AppError("that app is paused", 409)
        ctx = self._context(app, template)
        entries, _ = self._entries(app, template)
        made = VIEWS[template.view].entries(values, app.params, entries, ctx)
        header = f"# {app.name}\n\n{ctx.words['note_intro']}\n\n"
        self._append(self._note_path(app.note), [render(e, template.entry, ctx.max_text) for e in made], header)
        return self.get(app_id)

    def update(self, app_id: str, params: dict[str, Any] | None, strict: bool = False) -> dict[str, Any]:
        """Changes some params of an app (a goal, a unit), checked as when it is made. What is not named stays.

        The app keeps its id and its note, so its data stays; a new subject gives it a new name."""
        app = self._instance(app_id)
        template = self.template(app.template)
        if not params:
            raise AppError("name at least one param to change")
        resolved = self.changed_params(app, params, strict)
        self._save(app.model_copy(update={"params": resolved, "name": title_of(template, resolved, app.lang)}))
        if template.kind == "live" and resolved != app.params:
            self._live_file(app.id).unlink(missing_ok=True)  # another place or instruction: the last screen is not about it
        return self.get(app_id)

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
        change: dict[str, Any] = {}
        if paused is not None:
            change["state"] = "paused" if paused else "active"
        if widget is not None:
            change["widget"] = widget
        self._save(app.model_copy(update=change))
        return self.get(app_id)

    def delete(self, app_id: str) -> None:
        """Removes the app. Its note stays: it is the person's."""
        self._instance(app_id)
        self._file(app_id).unlink(missing_ok=True)
        self._live_file(app_id).unlink(missing_ok=True)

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
            summary = weather_summary(snap["forecast"], template, ctx, now, s.app_weather_rain_percent, s.app_weather_hour_step)
            parts = {**parts, "data": summary}
            screen, widget = fill(template.screen, **parts), fill(template.widget, **parts)
            icon = summary["icon"]
        elif template.view == "live" and isinstance(snap.get("screen"), str) and snap["screen"]:
            screen = snap["screen"]
            widget = snap.get("widget") or widget
            summary = {}  # the agent's screen carries its own figures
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


def moment(value: Any) -> datetime | None:
    """A time kept as ISO text, or None."""
    try:
        return datetime.fromisoformat(str(value)) if value else None
    except ValueError:
        return None
