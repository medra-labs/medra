"""One app as the app maker works on it: a scratch copy of the app and its data, its files, and what has been checked.

The maker never works on the person's app. A change starts from a copy of the app's file, its data and its live
snapshot in the job's own folder, read through an AppBook of its own; a new app is made there first. Everything the
maker writes, tries or renders happens on that copy. Only `deliver` touches the person's apps, and only the one app
of the job, through the same verified calls the other tools use (create, update, set_screen, set_widget).

The screen is kept with its free-form parts as separate files: `{{part.<name>}}` in the screen stands for the part
of that name, and the parts are written into the screen as string literals when it is saved, so the maker edits HTML
as HTML. Every change bumps a version; delivery needs the checks to have passed on the current version and the maker
to have looked at it.
"""

import json
import re
import shutil
from pathlib import Path
from typing import Any

from medra import capabilities
from medra.apps import icons
from medra.apps.book import AppBook, Instance, shows
from medra.apps.sandbox import sandbox_faults
from medra.apps.template import AppError, literal
from medra.apps.versions import authored
from medra.check import Reader, faults_in
from medra.icons import app_icon_faults, drawable, icon_faults
from medra.maker.checks import Found, rules_of, split
from medra.maker.design import fingerprint, fitting, generic_faults, picture_faults, template_fits
from medra.maker.pieces import FIGURES, shows_something, widget_leaves
from medra.maker.words import say
from medra.settings import MakerMeasure, Settings
from medra.tools.routines import every_ref
from medra.wake.routines import RoutineBook

PART = re.compile(r"\{\{part\.([A-Za-z0-9_]+)\}\}")
INLINE = re.compile(r'^(\s*([A-Za-z_][A-Za-z0-9_]*)\s*=\s*Sandbox\(\s*)("(?:[^"\\]|\\.)*")', re.M)


class Refused(Exception):
    """What the maker asked for cannot be done; the message tells it why, so it can do something else."""


class Workspace:
    def __init__(self, settings: Settings, real: AppBook, folder: Path, reader: Reader | None, known_tools: set[str], app_id: str | None = None, kind: str | None = None, subject: str = ""):
        self.settings = settings
        self.subject = subject  # what the plan says the app is about, which its own icon is judged against
        self.kind = kind  # the kind of app the plan's design names (app_kinds), or None without a planner
        self.real = real
        self.folder = folder
        self.reader = reader
        self.known = known_tools
        # The scratch copy keeps no versions: only what is delivered becomes one, in the person's app.
        scratch = settings.model_copy(update={"apps_dir": folder / "apps", "notes_dir": folder / "notes", "max_apps": 0, "app_versions_keep": 0})
        self.book = AppBook(scratch, templates=real.templates, today=real.today, clock=real.clock)
        self.target = app_id  # the person's app this job changes, or None for a new one
        self.app: str | None = None  # the app's id in the scratch copy
        self.screen: str | None = None
        self.widget: str | None = None
        self.parts: dict[str, str] = {}
        self.tools: list[str] = []
        self.given: dict[str, Any] = {}  # params named in this job
        self.widget_on: bool | None = None
        self.fields: list[dict[str, Any]] | None = None  # fields its records add to the template's
        self.icon: str | None = None  # the icon app_icon set, given to the real app on delivery
        self.screen_written = self.widget_written = False
        self.version = 0
        self.checked = -1
        self.looked = -1
        self.delivered: dict[str, Any] | None = None
        self.summary: str | None = None  # the line the delivered version is summed up by; None, the words for a new app
        self.renders: list[Path] = []  # every picture the maker looked at, in order
        self.look_faults: list[str] = []  # what the last look found that stops delivery (tools.blocking)
        self.notes: list[str] = []  # what the last check points out without stopping delivery (a setting set to warn)
        self._others: dict[str, list[str]] | None = None
        if app_id is not None:
            self._copy(app_id)

    def said(self, key: str, **values: Any) -> str:
        """The text [key] of prompts.app_maker_texts, with [values] filled in."""
        return say(self.settings.prompts.app_maker_texts, key, **values)

    # --- starting ---------------------------------------------------------------------------------------------

    def _copy(self, app_id: str) -> None:
        """Copies the person's app, its data and its live snapshot into the job's folder."""
        app = self.real.instance(app_id)
        self.real.copy_into(app.id, self.book)
        self.app = app.id
        self._load(self.book.instance(app.id))

    def _load(self, app: Instance) -> None:
        template = self.book.template(app.template)
        self.parts = dict(template.part_html)
        self.screen, self.parts = split_parts(app.screen or template.screen, self.parts)
        self.widget = app.widget_screen or template.widget
        self.tools = list(app.tools)

    def new(self, template: str, params: dict[str, Any], widget: bool, language: str | None) -> dict[str, Any]:
        """Starts the new app in the scratch copy from a template. Starting again throws the earlier start away."""
        if self.target is not None:
            raise Refused(self.said("only_change"))
        found = self.real.templates.get(template)
        if found is not None and not template_fits(found, self.kind):
            bases = ", ".join(fitting(self.real.templates, self.kind))
            raise Refused(self.said("template_misfit", template=template, fits=", ".join(found.fits) or self.said("template_own_kind"), kind=self.kind, bases=bases))
        if self.app is not None:
            shutil.rmtree(self.folder / "apps", ignore_errors=True)
            shutil.rmtree(self.folder / "notes", ignore_errors=True)
        try:
            made = self.book.create(template, params, widget, language, strict=True)
        except AppError as error:
            raise Refused(self.said("not_started", error=error)) from error
        self.app = made["id"]
        self.given = dict(params)
        self.widget_on = widget
        self.icon = None
        self.screen_written = self.widget_written = False
        self._load(self.book.instance(self.app))
        self.bump()
        return made

    def need(self) -> str:
        if self.app is None:
            raise Refused(self.said("no_app"))
        return self.app

    def bump(self) -> None:
        self.version += 1

    # --- reading and writing ----------------------------------------------------------------------------------

    def read(self, what: str, name: str | None = None) -> str:
        app_id = self.need()
        app = self.book.instance(app_id)
        if what == "screen":
            return self.screen or ""
        if what == "part":
            if not name or name not in self.parts:
                raise Refused(self.said("no_part", name=name, parts=", ".join(self.parts) or self.said("no_parts")))
            return self.parts[name]
        if what == "widget":
            return self.widget or ""
        shown = self.book.get(app_id)
        if what == "data":
            data = shown["data"]
            return json.dumps({"figures": data.get("summary"), "entries": latest(data.get("entries") or [], self.settings.app_maker_limits.data_entries_read)}, ensure_ascii=False, default=str)
        starter = self.book.starter(app.template, app.lang)
        return json.dumps(
            {
                "app": {"id": app_id, "name": app.name, "template": app.template, "language": app.lang, "widget": app.widget, "params": app.params, "tools": self.tools},
                "placeholders": {"data": starter["data"], "param": starter["params"], "text": starter["texts"]},
                "parts": {n: f"{len(h)} characters" for n, h in self.parts.items()},
                "screen": self.screen,
                "widget": self.widget,
            },
            ensure_ascii=False,
            default=str,
        )

    def write(self, target: str, content: str, name: str | None = None) -> str:
        self.need()
        if target == "screen":
            self.screen, self.parts = split_parts(content, self.parts)
            self.screen_written = True
        elif target == "part":
            if not name or not re.fullmatch(r"[A-Za-z0-9_]+", name):
                raise Refused(self.said("part_name"))
            self.parts[name] = content
            self.screen_written = True
        elif target == "widget":
            self.widget = content
            self.widget_written = True
        else:
            raise Refused(self.said("write_target"))
        self.bump()
        return self.said("written", chars=len(content), version=self.version)

    def patch(self, target: str, find: str, replace: str, name: str | None = None) -> str:
        current = {"screen": self.screen, "widget": self.widget, "part": self.parts.get(name or "")}.get(target)
        if current is None:
            raise Refused(self.said("nothing_to_patch", target=target, called=self.said("patch_called", name=name) if name else ""))
        count = current.count(find) if find else 0
        if count != 1:
            raise Refused(self.said("patch_count", count=count, target=target))
        return self.write(target, current.replace(find, replace, 1), name)

    def set_params(self, params: dict[str, Any], widget: bool | None, fields: list[dict[str, Any]] | None = None) -> str:
        """The app's params, its widget and the fields its records add to the template's."""
        app_id = self.need()
        try:
            if params:
                self.book.update(app_id, params, strict=True)
            if widget is not None:
                self.book.set_state(app_id, widget=widget)
            if fields is not None:
                self.book.set_fields(app_id, fields)
        except (AppError, ValueError) as error:
            raise Refused(self.said("not_changed", error=error)) from error
        self.given.update(params)
        if widget is not None:
            self.widget_on = widget
        if fields is not None:
            self.fields = fields
        self.bump()
        return self.said("params_changed") + self.read("app")

    def find_icon(self, query: str) -> str:
        """The icons of the whole Lucide set that fit [query], by name and tags."""
        found = icons.search(query, self.settings.app_icon_search)
        if not found:
            return self.said("icon_none", query=query)
        return self.said("icon_found", query=query, found="; ".join(f"{f['name']}: {', '.join(f['tags'])}" for f in found))

    def set_icon(self, name: str) -> str:
        """The app's icon on the scratch copy, kept for delivery. The real app gets it only when it is delivered."""
        app_id = self.need()
        try:
            shown = self.book.change(app_id, icon=name)
        except AppError as error:
            raise Refused(self.said("not_changed", error=error)) from error
        self.icon = str(shown["icon"])
        return self.said("icon_set", icon=self.icon)

    def set_tools(self, tools: list[str]) -> str:
        self.need()
        self.tools = list(dict.fromkeys(t for t in tools if isinstance(t, str)))
        self.screen_written = True
        self.bump()
        return self.said("tools_set", tools=", ".join(self.tools) or self.said("tools_none"))

    # --- what the person would see --------------------------------------------------------------------------

    def program(self) -> str | None:
        """The screen as it is saved: each {{part.x}} written as the part's HTML."""
        return self.with_parts(self.screen)

    def widget_program(self) -> str | None:
        """The widget as it is saved: like the screen, each {{part.x}} written as the part's HTML."""
        return self.with_parts(self.widget)

    def with_parts(self, program: str | None) -> str | None:
        if program is None:
            return None
        missing = sorted({m for m in PART.findall(program) if m not in self.parts})
        if missing:
            raise Refused(self.said("missing_part", parts=", ".join(f"{{{{part.{m}}}}}" for m in missing)))
        return PART.sub(lambda m: literal(self.parts[m.group(1)]), program)

    def sync(self) -> dict[str, Any]:
        """Puts the files into the scratch copy, as delivery would put them into the person's app, and reads it back."""
        app_id = self.need()
        try:
            if self.screen_written:
                self.book.set_screen(app_id, self.program(), self.tools)
            if self.widget_written:
                self.book.set_widget(app_id, self.widget_program())
            return self.book.get(app_id)
        except AppError as error:
            raise Refused(self.said("cannot_show", error=error)) from error

    def check(self) -> list[str]:
        """Every fault of the current version: the library's reader on the screen and the widget, the walls on each
        part, the tools the parts declare, and whether the widget's figures fit its sizes. Empty means it passes."""
        try:
            shown = self.sync()
        except Refused as error:
            return [str(error)]
        s = self.settings
        faults: list[str] = []
        widget_notes: list[str] = []
        if self.screen_written and self.screen is not None and not shows(shown["program"], self.program() or ""):
            faults.append(self.said("screen_not_shown"))
        on = {c.id for c in capabilities.on(s)}
        reach = sandbox_faults("", s.sandbox_max_chars, self.tools, s.sandbox_max_domains, self.known, apps=self.other_apps(), max_reads=s.app_reads_max, capabilities=on, routines=self.routines(), max_routines=s.app_routines_max)
        faults += [f"tools: {f}" for f in reach if "characters" not in f and "empty" not in f]
        if self.reader is None:
            faults.append(self.said("no_reader"))
            return faults
        screen = self.reader(shown["program"])
        if screen is None:
            return faults + [self.said("reader_no_screen")]
        faults += [f"screen: {f}" for f in faults_in(screen, s.sandbox_max_chars, s.sandbox_max_domains, s.sandbox_fault_quote_chars, s.sandbox_fault_quotes)]
        if shown.get("widget_program"):
            widget = self.reader(shown["widget_program"])
            if widget is None:
                faults.append(self.said("reader_no_widget"))
            else:
                faults += [f"widget: {f}" for f in faults_in(widget, s.sandbox_max_chars, s.sandbox_max_domains, s.sandbox_fault_quote_chars, s.sandbox_fault_quotes)]
                found: list[Found] = [("widget_fit", f) for f in widget_faults(widget.get("tree"), widget.get("state") or {}, s.app_maker_widget_sizes, s.app_maker_measure, s.prompts.app_maker_texts)]
                if self.widget_written:
                    found += [("icon_meaning", f"widget: {f}") for f in icon_faults(widget.get("tree"), s.app_icon_meanings, s.prompts.app_maker_texts, drawable())]
                fits, widget_notes = split(rules_of(s), found)
                faults += fits
        faults += self.design_faults(screen.get("tree"))
        self.notes += widget_notes
        icon_blocks, icon_notes = split(rules_of(s), [("icon_meaning", f) for f in self.app_icon_faults()])
        faults += icon_blocks
        self.notes += icon_notes
        if not faults:
            self.checked = self.version
        return faults

    def app_icon_faults(self) -> list[str]:
        """The app's own icon against its name and the plan's subject (icons.app_icon_faults), on a new app or when this
        job set the icon. An app the job changes keeps the icon the person has, so it is not judged again."""
        s = self.settings
        if rules_of(s)["icon_meaning"] == "off" or (self.target is not None and self.icon is None):
            return []
        app = self.book.instance(self.need())
        template = self.book.templates.get(app.template)
        return app_icon_faults(app.icon, [app.name, self.subject], template.icon if template else None, s.app_icon_meanings, s.prompts.app_maker_texts, drawable())

    def routines(self) -> set[str]:
        """The person's routines as <agent>/<id>, which this app's parts may declare to run (routine:<agent>/<id>)."""
        return set(every_ref(RoutineBook(self.settings)))

    def other_apps(self) -> set[str]:
        """The ids of the person's other apps, which this app's parts may declare to read (app:<id>)."""
        return {a for a in self.real.ids() if a != self.target}

    def others(self) -> dict[str, list[str]]:
        """The structure of each of the person's other apps' screens, by name, read once per job."""
        if self._others is None:
            self._others = {}
            for row in self.real.listing():
                if row["id"] == self.target or self.reader is None:
                    continue
                try:
                    verdict = self.reader(self.real.get(row["id"])["program"]) or {}
                except AppError:
                    continue
                self._others[row["name"]] = fingerprint(verdict.get("tree"))
        return self._others

    def design_faults(self, tree: Any) -> list[str]:
        """What the screen this job wrote owes its design: a screen of its own on the blank template, no image slot left
        empty, and a structure that is not the generic skeleton or another app's. A setting at warn puts a fault in
        [notes] instead; off leaves it out. A screen the job did not write (a change of params) is not judged."""
        s = self.settings
        out: list[str] = []
        self.notes = []
        app = self.book.instance(self.need())
        if self.target is None and self.book.template(app.template).view == "canvas" and not self.screen_written:
            out.append(self.said("canvas_empty"))
        if not self.screen_written:
            return out

        rules = rules_of(s)
        found: list[Found] = [("pictures", f) for f in picture_faults(self.parts, s.app_picture_placeholders, s.prompts.app_maker_texts)]
        if rules["icon_meaning"] != "off":
            found += [("icon_meaning", f) for f in icon_faults(tree, s.app_icon_meanings, s.prompts.app_maker_texts, drawable())]
        if rules["generic"] != "off":
            others = self.others() if s.app_generic_compare_apps else {}
            found += [("generic", f) for f in generic_faults(fingerprint(tree), others, s.app_generic_skeletons, s.app_generic_threshold, s.prompts.app_maker_texts)]
        blocks, self.notes = split(rules, found)
        return out + blocks

    def context(self, shown: dict[str, Any], state: dict[str, Any]) -> dict[str, Any]:
        """What window.medra.ready gives a part of this app, from the scratch data."""
        return {
            "app": {"id": shown["id"], "name": shown["name"]},
            "params": shown.get("params"),
            "data": {"summary": shown["data"].get("summary"), "entries": shown["data"].get("entries")},
            "words": shown.get("words"),
            "vars": state,
            "reminder": shown.get("reminder"),
            "color": shown.get("color"),
            "grants": [],
            "reducedMotion": False,
            "sound": False,
            "locale": shown.get("lang"),
            "lang": shown.get("lang"),
            "tools": [{"name": "app_data", "permission": "allow"}],
        }

    # --- delivering -------------------------------------------------------------------------------------------

    def ready(self) -> str | None:
        """Why the current version cannot be delivered yet, or None."""
        if self.app is None:
            return self.said("ready_no_app")
        if self.checked != self.version:
            return self.said("ready_unchecked")
        if self.looked != self.version:
            return self.said("ready_unseen")
        if self.look_faults:
            return self.said("ready_look", faults="; ".join(self.look_faults[: self.settings.app_maker_limits.refused_faults_told]))
        return None

    def deliver(self) -> dict[str, Any]:
        """Saves the job into the person's apps, through the verified calls, and gives the app as the list has it."""
        why = self.ready()
        if why:
            raise Refused(self.said("not_delivered", why=why))
        scratch = self.book.instance(self.need())
        try:
            # Everything delivery changes is one version of the person's app, made by the maker.
            with authored("maker"), self.real.one_version(self.summary):
                app_id, _ = self._save_into(scratch)
        except (AppError, Refused) as error:
            raise Refused(self.said("not_delivered", why=error)) from error
        self.delivered = self.real.row(app_id)
        return self.delivered

    def _save_into(self, scratch: Instance) -> tuple[str, bool]:
        """The job saved into the person's apps through the verified calls. A new app that cannot be saved whole is
        taken away again. Gives the app's id and whether it was made now."""
        made_now = False
        app_id = self.target or ""
        try:
            if self.target is None:
                made = self.real.create(scratch.template, self.given, bool(scratch.widget), scratch.lang, strict=True)
                app_id, made_now = made["id"], True
            else:
                app_id = self.target
                if self.given:
                    self.real.update(app_id, self.given, strict=True)
                if self.widget_on is not None:
                    self.real.set_state(app_id, widget=self.widget_on)
            if self.icon is not None:
                self.real.change(app_id, icon=self.icon)
            if self.fields is not None:
                self.real.set_fields(app_id, self.fields)
            if self.screen_written:
                self.real.set_screen(app_id, self.program(), self.tools)
            if self.widget_written:
                self.real.set_widget(app_id, self.widget_program())
        except (AppError, Refused):
            if made_now:
                self._undo_new(app_id)
            raise
        return app_id, made_now

    def _undo_new(self, app_id: str) -> None:
        """A new app that could not be saved whole leaves nothing behind, not even its empty data."""
        self.real.delete(app_id, keep_data=False)


def latest(entries: list[Any], count: int) -> list[Any]:
    """The last [count] of [entries]; none for 0."""
    return entries[-count:] if count > 0 else []


def split_parts(program: str, parts: dict[str, str]) -> tuple[str, dict[str, str]]:
    """The screen with each inline Sandbox's HTML taken out into a part named after its statement."""
    found = dict(parts)

    def take(match: re.Match[str]) -> str:
        name = match.group(2)
        try:
            found[name] = json.loads(match.group(3))
        except ValueError:
            return match.group(0)
        return match.group(1) + "{{part." + name + "}}"

    return INLINE.sub(take, program), found


def widget_faults(tree: dict[str, Any] | None, state: dict[str, Any], sizes: dict[str, list[int]], measure: MakerMeasure | None = None, words: dict[str, str] | None = None) -> list[str]:
    """What the widget's program shows, judged before it is drawn: something beyond a label (a figure, a text, a
    picture, a part), and figures that are figures. A widget is free, written with the same pieces and parts as a screen,
    so only what a program alone tells is judged here: a figure (a Stat's or Metric's value, a Ring's label) must fit the
    narrowest size on one line at Medra's smallest figure size, and its label on two lines, or it is a sentence put where
    a number goes (a quote in a Stat draws nothing). The render measures every size exactly (app_look). [measure] gives
    the sizes of the estimate; without it, their defaults."""
    m = measure or MakerMeasure()
    leaves = widget_leaves(tree, state)
    if not any(shows_something(leaf) for leaf in leaves):
        return [say(words, "widget_empty")]
    faults = []
    narrowest = min(w for w, _ in sizes.values()) - m.widget_padding_dp
    for leaf in leaves:
        name, p = leaf.get("typeName"), leaf.get("props") or {}
        if name not in FIGURES:
            continue
        figure = str((p.get("label") if name == "Ring" else p.get("value")) or "")
        if len(figure) * m.widget_char_share * m.widget_figure_px > narrowest:
            faults.append(say(words, "widget_figure", figure=figure[:40], size=m.widget_figure_px))
        for word in ("sub",) if name == "Ring" else ("label",):
            text = str(p.get(word) or "")
            if len(text) * m.widget_char_share * m.widget_line_px > narrowest * 2:
                faults.append(say(words, "widget_long", text=text[:40]))
    return faults
