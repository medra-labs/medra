"""The app maker's own tools, like a coding agent's, all bound to the one app of its job (workspace.py).

None of them takes an app's name or id: they reach only the job's scratch copy, and `app_deliver` saves that one app
into the person's apps once it has passed the checks and been looked at. Their effects are what they do to the scratch
copy (read or write); the person approved the job itself when the calling agent asked for it.
"""

import json
import shutil
from collections.abc import Awaitable, Callable
from typing import Any

from medra.apps.template import AppError
from medra.harness.manifest import Effect
from medra.harness.skills import Skill
from medra.maker.checks import CHECKS, Found, rules_of, split
from medra.maker.design import find_faults, finds_in, fingerprint
from medra.maker.render import Render, Renderer, data_url
from medra.maker.workspace import Refused, Workspace
from medra.settings import Rule, Settings
from medra.tools.registry import Told, ToolEntry, define
from medra.tools.skills import skill_tools


class Seen(str):
    """A tool's answer with pictures the model looks at next (harness/loop.py sends them as the next message)."""

    def __new__(cls, text: str, pictures: dict[str, Any] | None = None):
        seen = super().__new__(cls, text)
        seen.pictures = pictures
        return seen


def sandboxes(node: Any) -> list[dict[str, Any]]:
    """The props of every Sandbox in a tree the reader gave."""
    found: list[dict[str, Any]] = []
    if isinstance(node, list):
        for n in node:
            found += sandboxes(n)
    elif isinstance(node, dict):
        if node.get("type") == "element" and node.get("typeName") == "Sandbox":
            found.append(node.get("props") or {})
        for value in node.values():
            found += sandboxes(value)
    return found


def said(render: Render, rules: dict[str, Rule] | None = None) -> list[str]:
    """What one render shows that needs fixing, in words. A check that is off in [rules] (checks.py) is left out."""

    def on(check: str) -> bool:
        return (rules or {}).get(check, "block") != "off"

    r = render.report
    m = r.get("measure") or {}
    out = []
    if render.error:
        out.append(render.error)
    if m.get("overflowX") and on("sideways"):
        out.append("the page scrolls sideways")
    out += [f"past the edge: {w}" for w in m.get("wide") or []]
    out += [f"clipped: {c}" for c in m.get("clipped") or []]
    if on("script"):
        out += [f"script: {f}" for f in r.get("faults") or []]
    for part in r.get("parts") or []:
        pm = part.get("measure") or {}
        title = part.get("title") or "part"
        if on("script"):
            out += [f"part {title!r}: {f}" for f in part.get("faults") or []]
        out += [f"part {title!r} past its edge: {w}" for w in pm.get("wide") or []]
        out += [f"part {title!r} clipped: {c}" for c in pm.get("clipped") or []]
        if on("text_cut"):
            out += [f"part {title!r} {c}" for c in text_cut(pm)]
        if on("contrast"):
            out += [f"part {title!r} hard to read: {c}" for c in pm.get("faint") or []]
        if on("pictures"):
            out += [f"part {title!r} shows no picture: {c}" for c in pm.get("empty_pictures") or []]
        if pm and not pm.get("texts") and not pm.get("drawn"):
            out.append(f"part {title!r} shows nothing")
    widget = r.get("widget") or {}
    out += [f"does not fit: {c}" for c in widget.get("cut") or []]
    out += [f"left out for room: {c}" for c in widget.get("left_out") or []]
    return out


def text_cut(measure: dict[str, Any]) -> list[str]:
    """Text in a part that does not show whole: cut by the part's height or a box that hides what overflows it, or drawn
    over other text. Both are easy to miss when the rest of the screen looks right."""
    def told(kind: str, found: list[str]) -> list[str]:
        # A row of labels cut the same way is one fault: the first says how, the count says how many.
        return [f"{kind}: {found[0]}" + (f" (and {len(found) - 1} more like it)" if len(found) > 1 else "")] if found else []

    return told("has text cut", measure.get("cut") or []) + told("has text drawn over other text", measure.get("overlap") or [])


def measured(renders: list[Render], picture_theme: str = "light") -> list[Found]:
    """Every fault the renders show that a check judges (checks.py), with that check, in the order they are told: the
    parts that ignore the theme, then for each render a page that scrolls sideways, and each part's script errors, text
    too faint to read, text cut or drawn over other text and, on [picture_theme], image slots that show no picture."""
    out: list[Found] = [("theme", f) for f in ignored_theme(renders)]
    for render in renders:
        r, m = render.report, render.report.get("measure") or {}
        if m.get("overflowX"):
            out.append(("sideways", f"{render.name} ({render.theme}) scrolls sideways at {m.get('width')} dp"))
        for part in r.get("parts") or []:
            title = part.get("title") or "part"
            pm = part.get("measure") or {}
            out += [("script", f"part {title!r} ({render.theme}): {f}") for f in part.get("faults") or []]
            out += [("contrast", f"part {title!r} ({render.theme}) has text too faint to read: {f}") for f in pm.get("faint") or []]
            out += [
                ("text_cut", f"part {title!r} ({render.theme}) {c}. Give the part the height its content needs (its last argument), or lay it out to fit")
                for c in text_cut(pm)
            ]
            if render.theme == picture_theme:
                out += [
                    ("pictures", f"part {title!r} shows no picture where one should be: {f}. Name what it shows in data-find (or medra.image) so a picture is found, or take the slot out")
                    for f in pm.get("empty_pictures") or []
                ]
    return out


def blocking(renders: list[Render], theme_blocks: bool = True, pictures_block: bool = True, cut_blocks: bool = True, rules: dict[str, Rule] | None = None) -> list[str]:
    """What the renders show that stops delivery, by [rules] (checks.py). Without them every check blocks, but for the
    ones the flags turn off. The rest is for the maker to judge."""
    if rules is None:
        rules = {check: "block" for check in CHECKS}
        rules.update({"theme": "block" if theme_blocks else "off", "pictures": "block" if pictures_block else "off", "text_cut": "block" if cut_blocks else "off"})
    return split(rules, measured(renders))[0]


def ignored_theme(renders: list[Render]) -> list[str]:
    """Parts that look the same in light and dark. An app may be dark on purpose (a feed, a night reader), so whether this
    stops delivery is a setting (app_maker_theme_ignored)."""
    out: list[str] = []
    by_name: dict[str, dict[str, Render]] = {}
    for render in renders:
        by_name.setdefault(render.name, {})[render.theme] = render
    for name, themes in by_name.items():
        if "light" not in themes or "dark" not in themes:
            continue
        light, dark = (themes[t].report.get("parts") or [] for t in ("light", "dark"))
        for a, b in zip(light, dark, strict=False):
            pa, pb = (a.get("measure") or {}).get("palette"), (b.get("measure") or {}).get("palette")
            if pa and pa == pb:
                out.append(
                    f"part {a.get('title') or 'part'!r} in {name} looks the same in light and dark, so it ignores the theme: "
                    "draw ink and surfaces with Medra's CSS variables (--fg, --surface, --ground...) and keep fixed colours for data only"
                )
    return out


def maker_tools(ws: Workspace, renderer: Renderer, settings: Settings, vision: bool, skill: Skill | None, catalogue: str, pictures: Any = None) -> dict[str, ToolEntry]:
    look_on = settings.app_maker_look and renderer.available
    limits = settings.app_maker_limits

    def guarded(run: Callable[[dict[str, Any]], Awaitable[str]]) -> Callable[[dict[str, Any]], Awaitable[str]]:
        async def go(args: dict[str, Any]) -> str:
            try:
                return await run(args)
            except Refused as error:
                return f"{error}."

        return go

    async def new(args: dict[str, Any]) -> str:
        made = ws.new(str(args.get("template", "")), args.get("params") or {}, bool(args.get("widget", False)), args.get("language"))
        return f"Started {made['name']} from the {made['template']} template in your scratch copy. " + ws.read("app")

    async def read(args: dict[str, Any]) -> str:
        return ws.read(str(args.get("what") or "app"), args.get("name"))

    async def write(args: dict[str, Any]) -> str:
        return ws.write(str(args.get("target")), str(args.get("content") or ""), args.get("name"))

    async def patch(args: dict[str, Any]) -> str:
        return ws.patch(str(args.get("target")), str(args.get("find") or ""), str(args.get("replace") or ""), args.get("name"))

    async def params(args: dict[str, Any]) -> str:
        return ws.set_params(args.get("params") or {}, args.get("widget"), args.get("fields"))

    async def tools_(args: dict[str, Any]) -> str:
        return ws.set_tools(list(args.get("tools") or []))

    async def check(_: dict[str, Any]) -> str:
        faults = ws.check()
        notes = ("\nWorth a look, it does not stop delivery:\n- " + "\n- ".join(ws.notes[: limits.notes_told])) if ws.notes else ""
        if faults:
            return f"Version {ws.version} has {len(faults)} faults; fix each and check again:\n- " + "\n- ".join(faults[: limits.check_faults_told]) + notes
        return f"Version {ws.version} passes every check (the reader, the parts' walls, the tools, the widget's plan, the design). Look at it with app_look before you deliver." + notes

    async def look(_: dict[str, Any]) -> str:
        shown = ws.sync()
        if not look_on or ws.reader is None:
            why = "rendering is turned off (app_maker_look)" if not settings.app_maker_look else "no headless browser was found on this server" if not renderer.available else "the reader is missing"
            ws.looked = ws.version
            return f"No pictures were made: {why}. Judge the screen from the program and app_check alone, and say so in your report.\n{ws.read('screen')}"
        folder = ws.folder / f"look-v{ws.version}"
        shutil.rmtree(folder, ignore_errors=True)
        folder.mkdir(parents=True)
        renderer.folder = folder
        verdict = ws.reader(shown["program"]) or {}
        context = ws.context(shown, verdict.get("state") or {})
        finds = finds_in(verdict.get("tree"))
        found = await pictures.many([f["find"] for f in finds]) if finds and pictures is not None else {}
        renderer.found = found
        missing = find_faults(finds, found) if pictures is not None else []
        renders, about = await renderer.screen(verdict.get("tree"), verdict.get("state") or {}, context, ws.tools, shown["name"])
        if shown.get("widget_program"):
            widget = ws.reader(shown["widget_program"]) or {}
            renders += await renderer.widget(widget.get("tree"), widget.get("state") or {}, shown["name"], shown.get("lang") or "en")
        ws.looked = ws.version
        lines = [f"Rendered version {ws.version} at {settings.app_maker_width_dp} dp wide, {' and '.join(settings.app_maker_themes)}. "]
        lines.append("Its structure, top to bottom: " + (" > ".join(fingerprint(verdict.get("tree"))) or "nothing"))
        if finds:
            lines.append(f"Pictures named with find: {sum(1 for f in finds if found.get(f['find']))} of {len(finds)} found.")
        if about.get("full_screen_part"):
            lines.append("The screen is one full-screen part, run as itself in the real sandbox shell with your scratch data.")
        else:
            lines.append(
                f"Catalogue pieces are drawn by a server-side approximation of the phone's pieces ({', '.join(about.get('approximated') or []) or 'none'})"
                + (f"; drawn only as labelled boxes: {', '.join(about['boxed'])}" if about.get("boxed") else "")
                + f". {about.get('parts', 0)} free-form part(s) ran as themselves in the real sandbox shell."
            )
        rules = rules_of(settings)
        problems = 0
        for render in renders:
            m = render.report.get("measure") or {}
            issues = said(render, rules)
            problems += len(issues)
            ws.renders.extend([render.path] if render.path else [])
            size = f"{m.get('width')}x{m.get('height')} dp" if m else ""
            lines.append(f"- {render.name} ({render.theme}) {size}: " + ("; ".join(issues) if issues else "nothing past an edge, nothing clipped, no script errors"))
        ws.look_faults, _ = split(rules, measured(renders, settings.app_maker_themes[0]) + [("pictures", f) for f in missing])
        if rules["pictures"] == "warn" and missing:
            lines.append("Pictures that found nothing (they do not stop delivery):\n- " + "\n- ".join(missing[: limits.notes_told]))
        if ws.look_faults:
            lines.append("These stop delivery until they are fixed:\n- " + "\n- ".join(ws.look_faults[: limits.look_faults_told]))
        if rules["theme"] == "warn" and (theme := ignored_theme(renders)):
            lines.append("Worth a look, it does not stop delivery (fine if the app is meant to look the same in both):\n- " + "\n- ".join(theme[: limits.theme_notes_told]))
        lines.append(f"{problems} things to look at." if problems else "Nothing to fix was measured; still judge the pictures against the guide.")
        text = "\n".join(lines)
        if vision:
            urls = [data_url(r.path) for r in renders if r.path]
            return Seen(text + "\nThe pictures follow, in the order above.", {"type": "pictures", "text": "The renders of app_look, in order: " + ", ".join(f"{r.name} {r.theme}" for r in renders if r.path), "urls": urls})
        return text

    async def try_(args: dict[str, Any]) -> str:
        app_id = ws.need()
        out = []
        for call in args.get("calls") or []:
            out.append(apply(app_id, call))
        shown = ws.sync()
        if renderer.available and ws.reader is not None:
            verdict = ws.reader(shown["program"]) or {}
            context = ws.context(shown, verdict.get("state") or {})
            folder = ws.folder / "try"
            folder.mkdir(parents=True, exist_ok=True)
            renderer.folder = folder
            for n, part in enumerate(sandboxes(verdict.get("tree")), start=1):
                report = await renderer.run_part(part, context, ws.tools, list(args.get("taps") or []))
                title = part.get("title") or f"part {n}"
                faults = report.get("faults") or []
                bridge = [c for c in report.get("calls") or [] if c.get("op") not in ("hello",)]
                out.append(f"Part {title!r} ran: " + ("; ".join(faults) if faults else "no script errors") + f"; it called the bridge {len(bridge)} time(s).")
                for c in bridge:
                    a = c.get("args") or {}
                    if c.get("op") == "tool" and a.get("name") == "app_data":
                        out.append("  through the bridge: " + apply(app_id, a.get("args") or {}))
                    else:
                        out.append(f"  {c.get('op')} {json.dumps(a, ensure_ascii=False)[: limits.bridge_call_chars]}")
        else:
            out.append("The parts were not run: no headless browser on this server.")
        data = ws.book.get(app_id)["data"]
        out.append("The scratch data now: " + json.dumps(data.get("summary"), ensure_ascii=False, default=str)[: limits.data_told_chars])
        return "\n".join(out)

    def apply(app_id: str, call: dict[str, Any]) -> str:
        """One call of app_data on the scratch copy, as a part's medra.add would make it. Never the person's data."""
        action = str(call.get("action") or "add")
        try:
            if action == "add":
                values = call.get("values")
                if not isinstance(values, dict) or not values:
                    return "add: values must be an object with the entry's fields"
                ws.book.append(app_id, values)
            elif action == "undo":
                ws.book.append(app_id, {"undo": True})
            elif action == "params":
                ws.book.update(app_id, call.get("params") or {}, strict=True)
            elif action == "reminder":
                ws.book.set_reminder(app_id, call.get("reminder") or {})
            else:
                return f"{action}: the actions are add, undo, params and reminder"
        except AppError as error:
            return f"{action}: refused, {error}"
        return f"{action}: done"

    async def deliver(_: dict[str, Any]) -> str:
        row = ws.deliver()
        return Told(
            f"Delivered: {row['name']} (id {row['id']}) is in the person's apps now. Write your report.",
            facts={"app": row},
        )

    entries = [
        define("app_new", {"en": "Starting the app", "es": "Empezando la app"}, "Start the new app from a template, in your scratch copy. Templates: " + catalogue,
               {"template": {"type": "string", "maxLength": 40}, "params": {"type": "object"}, "widget": {"type": "boolean"}, "language": {"type": "string", "maxLength": 8}},
               Effect.WRITE, guarded(new), ["template", "language"]),
        define("app_read", {"en": "Reading the app", "es": "Leyendo la app"},
               "Read the app: what=app (its template, params, placeholders it can use, its screen with {{part.x}} for each free-form part, its widget), screen, part (with name), widget or data (its figures and latest entries).",
               {"what": {"type": "string", "enum": ["app", "screen", "part", "widget", "data"]}, "name": {"type": "string", "maxLength": 60}}, Effect.READ, guarded(read)),
        define("app_write", {"en": "Writing the app", "es": "Escribiendo la app"},
               "Write a whole file: target screen (an OpenUI program, root = Reply([...]), with {{data.x}}, {{param.x}}, {{text.x}} placeholders and {{part.<name>}} for the HTML of a Sandbox), part (the HTML, CSS and JS of the part called name) or widget (its OpenUI program).",
               {"target": {"type": "string", "enum": ["screen", "part", "widget"]}, "name": {"type": "string", "maxLength": 60}, "content": {"type": "string", "maxLength": limits.write_chars}},
               Effect.WRITE, guarded(write), ["target", "content"]),
        define("app_patch", {"en": "Changing the app", "es": "Cambiando la app"},
               "Change part of a file by find and replace: find must appear exactly once in the target.",
               {"target": {"type": "string", "enum": ["screen", "part", "widget"]}, "name": {"type": "string", "maxLength": 60}, "find": {"type": "string", "maxLength": limits.patch_find_chars}, "replace": {"type": "string", "maxLength": limits.write_chars}},
               Effect.WRITE, guarded(patch), ["target", "find", "replace"]),
        define("app_params", {"en": "Setting the app up", "es": "Ajustando la app"},
               "Change the app's params by the template's names (a goal, a unit, its cups), turn its widget on or off, and declare "
               "fields its entries keep beyond the template's ({\"name\": \"rounds\", \"kind\": \"number\"}; kinds date, number, text, check, time).",
               {"params": {"type": "object"}, "widget": {"type": "boolean"},
                "fields": {"type": "array", "maxItems": limits.fields_max, "items": {"type": "object"}}}, Effect.WRITE, guarded(params)),
        define("app_tools", {"en": "Choosing what the app reaches", "es": "Eligiendo a qué llega la app"},
               "Set the tools the app's parts use beyond its own data: network:<host> for each https host they fetch. The person allows each one on the phone.",
               {"tools": {"type": "array", "items": {"type": "string", "maxLength": 300}, "maxItems": limits.tools_max}}, Effect.WRITE, guarded(tools_), ["tools"]),
        define("app_check", {"en": "Checking the app", "es": "Comprobando la app"},
               "Check the current version: the library's reader on the screen and the widget, the walls on each part, the tools, and whether the widget's plan fits.",
               {}, Effect.READ, guarded(check)),
        define("app_look", {"en": "Looking at the app", "es": "Mirando la app"},
               "Render the current version to pictures, light and dark, the screen at 360 dp and each widget size, and say what was measured on them: what reaches past the edge, what is clipped, text cut by a part's height or drawn over other text, script errors, text that is hard to read.",
               {}, Effect.READ, guarded(look)),
        define("app_try", {"en": "Trying the app", "es": "Probando la app"},
               "Use the app with sample data, on the scratch copy only: calls are app_data calls as a part makes them ({action: add, values: {...}}, undo, params, reminder); taps are CSS selectors clicked in each free-form part, in order, after it starts. Gives the faults and what each part sent through the bridge.",
               {"calls": {"type": "array", "items": {"type": "object"}, "maxItems": limits.try_calls}, "taps": {"type": "array", "items": {"type": "string", "maxLength": 200}, "maxItems": limits.try_taps}},
               Effect.WRITE, guarded(try_)),
        define("app_deliver", {"en": "Delivering the app", "es": "Entregando la app"},
               "Save the app into the person's apps. Refused unless the current version passed app_check and you looked at it with app_look.",
               {}, Effect.WRITE, guarded(deliver)),
    ]
    if skill is not None:
        entries += skill_tools({skill.name: skill})
    return {e.tool.name: e for e in entries}
