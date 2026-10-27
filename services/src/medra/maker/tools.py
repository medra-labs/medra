"""The app maker's own tools, like a coding agent's, all bound to the one app of its job (workspace.py).

None of them takes an app's name or id: they reach only the job's scratch copy, and `app_deliver` saves that one app
into the person's apps once it has passed the checks and been looked at. Their effects are what they do to the scratch
copy (read or write); the person approved the job itself when the calling agent asked for it.
"""

import asyncio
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
from medra.maker.words import say
from medra.maker.workspace import Refused, Workspace
from medra.settings import Rule, Settings
from medra.tools.registry import Told, ToolEntry, define
from medra.maker.widget_templates import widget_fills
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


def said(render: Render, rules: dict[str, Rule] | None = None, words: dict[str, str] | None = None) -> list[str]:
    """What one render shows that needs fixing, in [words] (prompts.app_maker_texts). A check that is off in [rules]
    (checks.py) is left out."""

    def on(check: str) -> bool:
        return (rules or {}).get(check, "block") != "off"

    r = render.report
    m = r.get("measure") or {}
    out = []
    if render.error:
        out.append(render.error)
    if m.get("overflowX") and on("sideways"):
        out.append(say(words, "said_sideways"))
    out += [say(words, "said_wide", what=w) for w in m.get("wide") or []]
    out += [say(words, "said_clipped", what=c) for c in m.get("clipped") or []]
    if on("script"):
        out += [say(words, "said_script", what=f) for f in r.get("faults") or []]
    for part in r.get("parts") or []:
        pm = part.get("measure") or {}
        title = part.get("title") or say(words, "part")
        if on("script"):
            out += [say(words, "said_part_fault", title=title, what=f) for f in part.get("faults") or []]
        out += [say(words, "said_part_wide", title=title, what=w) for w in pm.get("wide") or []]
        out += [say(words, "said_part_clipped", title=title, what=c) for c in pm.get("clipped") or []]
        if on("text_cut"):
            out += [say(words, "said_part_cut", title=title, what=c) for c in text_cut(pm, words)]
        if on("contrast"):
            out += [say(words, "said_faint", title=title, what=c) for c in pm.get("faint") or []]
        if on("pictures"):
            out += [say(words, "said_no_picture", title=title, what=c) for c in pm.get("empty_pictures") or []]
        if pm and not pm.get("texts") and not pm.get("drawn"):
            out.append(say(words, "said_nothing", title=title))
    widget = r.get("widget") or {}
    if on("widget_fit"):
        out += [say(words, "said_widget_cut", what=c) for c in widget.get("cut") or []]
        if widget.get("empty"):
            out.append(say(words, "said_widget_empty"))
    return out


def text_cut(measure: dict[str, Any], words: dict[str, str] | None = None) -> list[str]:
    """Text in a part that does not show whole: cut by the part's height or a box that hides what overflows it, or drawn
    over other text. Both are easy to miss when the rest of the screen looks right."""
    def told(kind: str, found: list[str]) -> list[str]:
        # A row of labels cut the same way is one fault: the first says how, the count says how many.
        return [f"{say(words, kind)}: {found[0]}" + (say(words, "cut_more", more=len(found) - 1) if len(found) > 1 else "")] if found else []

    return told("cut_text", measure.get("cut") or []) + told("cut_overlap", measure.get("overlap") or [])


def measured(renders: list[Render], picture_theme: str = "light", words: dict[str, str] | None = None) -> list[Found]:
    """Every fault the renders show that a check judges (checks.py), with that check, in the order they are told: the
    parts that ignore the theme, then for each render a page that scrolls sideways, and each part's script errors, text
    too faint to read, text cut or drawn over other text and, on [picture_theme], image slots that show no picture."""
    out: list[Found] = [("theme", f) for f in ignored_theme(renders, words)]
    for render in renders:
        r, m = render.report, render.report.get("measure") or {}
        if m.get("overflowX"):
            out.append(("sideways", say(words, "fault_sideways", name=render.name, theme=render.theme, width=m.get("width"))))
        # A widget at one size: text past its edge or cut, and a widget that shows nothing beyond a label.
        widget = r.get("widget") or {}
        out += [("widget_fit", say(words, "fault_widget_cut", name=render.name, theme=render.theme, what=c)) for c in widget.get("cut") or []]
        if widget.get("empty"):
            out.append(("widget_fit", say(words, "fault_widget_empty", name=render.name, theme=render.theme)))
        for part in r.get("parts") or []:
            title = part.get("title") or say(words, "part")
            pm = part.get("measure") or {}
            out += [("script", say(words, "fault_script", title=title, theme=render.theme, what=f)) for f in part.get("faults") or []]
            out += [("contrast", say(words, "fault_faint", title=title, theme=render.theme, what=f)) for f in pm.get("faint") or []]
            out += [("text_cut", say(words, "fault_cut", title=title, theme=render.theme, what=c)) for c in text_cut(pm, words)]
            if render.theme == picture_theme:
                out += [("pictures", say(words, "fault_picture", title=title, what=f)) for f in pm.get("empty_pictures") or []]
    return out


def blocking(renders: list[Render], theme_blocks: bool = True, pictures_block: bool = True, cut_blocks: bool = True, rules: dict[str, Rule] | None = None) -> list[str]:
    """What the renders show that stops delivery, by [rules] (checks.py). Without them every check blocks, but for the
    ones the flags turn off. The rest is for the maker to judge."""
    if rules is None:
        rules = {check: "block" for check in CHECKS}
        rules.update({"theme": "block" if theme_blocks else "off", "pictures": "block" if pictures_block else "off", "text_cut": "block" if cut_blocks else "off"})
    return split(rules, measured(renders))[0]


def ignored_theme(renders: list[Render], words: dict[str, str] | None = None) -> list[str]:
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
                out.append(say(words, "fault_theme", title=a.get("title") or say(words, "part"), name=name))
    return out


def maker_tools(ws: Workspace, renderer: Renderer, settings: Settings, vision: bool, skill: Skill | None, catalogue: str, pictures: Any = None) -> dict[str, ToolEntry]:
    look_on = settings.app_maker_look and renderer.available
    limits = settings.app_maker_limits
    texts, tools_words = settings.prompts.app_maker_texts, settings.prompts.app_maker_tools

    def guarded(run: Callable[[dict[str, Any]], Awaitable[str]]) -> Callable[[dict[str, Any]], Awaitable[str]]:
        async def go(args: dict[str, Any]) -> str:
            try:
                return await run(args)
            except Refused as error:
                return f"{error}."

        return go

    async def new(args: dict[str, Any]) -> str:
        made = ws.new(str(args.get("template", "")), args.get("params") or {}, bool(args.get("widget", False)), args.get("language"))
        return say(texts, "started", name=made["name"], template=made["template"]) + ws.read("app")

    async def read(args: dict[str, Any]) -> str:
        return ws.read(str(args.get("what") or "app"), args.get("name"))

    async def write(args: dict[str, Any]) -> str:
        return ws.write(str(args.get("target")), str(args.get("content") or ""), args.get("name"))

    async def patch(args: dict[str, Any]) -> str:
        return ws.patch(str(args.get("target")), str(args.get("find") or ""), str(args.get("replace") or ""), args.get("name"))

    async def params(args: dict[str, Any]) -> str:
        return ws.set_params(args.get("params") or {}, args.get("widget"), args.get("fields"))

    async def icon(args: dict[str, Any]) -> str:
        if args.get("icon"):
            return ws.set_icon(str(args["icon"]))
        if args.get("search"):
            return ws.find_icon(str(args["search"]))
        return say(texts, "icon_ask")

    async def tools_(args: dict[str, Any]) -> str:
        return ws.set_tools(list(args.get("tools") or []))

    async def check(_: dict[str, Any]) -> str:
        faults = ws.check()
        notes = (say(texts, "check_notes") + "\n- ".join(ws.notes[: limits.notes_told])) if ws.notes else ""
        if faults:
            return say(texts, "check_faults", version=ws.version, count=len(faults)) + "\n- ".join(faults[: limits.check_faults_told]) + notes
        return say(texts, "check_passed", version=ws.version) + notes

    async def look(_: dict[str, Any]) -> str:
        # A version not checked yet is checked first, here: a fault the checks find costs no render, and the builder needs
        # no step of its own for app_check before every look.
        checked = ""
        if ws.checked != ws.version:
            faults = ws.check()
            if faults:
                return say(texts, "look_unchecked", version=ws.version, count=len(faults)) + "\n- ".join(faults[: limits.check_faults_told])
            checked = say(texts, "look_checked", version=ws.version) + "\n"
        shown = ws.sync()
        if not look_on or ws.reader is None:
            why = say(texts, "look_off" if not settings.app_maker_look else "look_no_browser" if not renderer.available else "look_no_reader")
            ws.looked = ws.version
            return checked + say(texts, "look_none", why=why, screen=ws.read("screen"))
        folder = ws.folder / f"look-v{ws.version}"
        shutil.rmtree(folder, ignore_errors=True)
        folder.mkdir(parents=True)
        renderer.folder = folder
        verdict = ws.reader(shown["program"]) or {}
        context = ws.context(shown, verdict.get("state") or {})
        # The widget is drawn with the same pieces as the screen, so the pictures its pieces find are looked for too.
        widget = (ws.reader(shown["widget_program"]) or {}) if shown.get("widget_program") else None
        finds = finds_in(verdict.get("tree")) + (finds_in(widget.get("tree")) if widget else [])
        found = await pictures.many(list(dict.fromkeys(f["find"] for f in finds))) if finds and pictures is not None else {}
        renderer.found = found
        missing = find_faults(finds, found, texts) if pictures is not None else []
        # The screen and the widget are drawn at the same time (the renderer caps how many browsers run).
        drawing = [renderer.screen(verdict.get("tree"), verdict.get("state") or {}, context, ws.tools, shown["name"])]
        if widget is not None:
            drawing.append(renderer.widget(widget.get("tree"), widget.get("state") or {}, shown["name"], shown.get("lang") or "en", context, ws.tools))
        drawn = await asyncio.gather(*drawing)
        renders, about = drawn[0]
        for more in drawn[1:]:
            renders = renders + list(more)
        ws.looked = ws.version
        lines = [checked + say(texts, "look_rendered", version=ws.version, width=settings.app_maker_width_dp, themes=say(texts, "look_and").join(settings.app_maker_themes))]
        lines.append(say(texts, "look_structure", structure=" > ".join(fingerprint(verdict.get("tree"))) or say(texts, "look_empty")))
        if finds:
            lines.append(say(texts, "look_finds", found=sum(1 for f in finds if found.get(f["find"])), count=len(finds)))
        if about.get("full_screen_part"):
            lines.append(say(texts, "look_full"))
        else:
            lines.append(
                say(texts, "look_pieces", pieces=", ".join(about.get("approximated") or []) or say(texts, "look_no_pieces"))
                + (say(texts, "look_boxed", pieces=", ".join(about["boxed"])) if about.get("boxed") else "")
                + say(texts, "look_parts", parts=about.get("parts", 0))
            )
        rules = rules_of(settings)
        problems = 0
        for render in renders:
            m = render.report.get("measure") or {}
            issues = said(render, rules, texts)
            problems += len(issues)
            ws.renders.extend([render.path] if render.path else [])
            size = f"{m.get('width')}x{m.get('height')} dp" if m else ""
            lines.append(say(texts, "look_render", name=render.name, theme=render.theme, size=size, issues="; ".join(issues) if issues else say(texts, "look_clean")))
        ws.look_faults, _ = split(rules, measured(renders, settings.app_maker_themes[0], texts) + [("pictures", f) for f in missing])
        if rules["pictures"] == "warn" and missing:
            lines.append(say(texts, "look_missing_warn") + "\n- ".join(missing[: limits.notes_told]))
        if ws.look_faults:
            lines.append(say(texts, "look_blocks") + "\n- ".join(ws.look_faults[: limits.look_faults_told]))
        if rules["theme"] == "warn" and (theme := ignored_theme(renders, texts)):
            lines.append(say(texts, "look_theme_warn") + "\n- ".join(theme[: limits.theme_notes_told]))
        lines.append(say(texts, "look_problems", count=problems) if problems else say(texts, "look_fine"))
        text = "\n".join(lines)
        if vision:
            urls = [data_url(r.path) for r in renders if r.path]
            return Seen(text + say(texts, "look_follow"), {"type": "pictures", "text": say(texts, "look_pictures", renders=", ".join(f"{r.name} {r.theme}" for r in renders if r.path)), "urls": urls})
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
                title = part.get("title") or say(texts, "try_part", n=n)
                faults = report.get("faults") or []
                bridge = [c for c in report.get("calls") or [] if c.get("op") not in ("hello",)]
                out.append(say(texts, "try_ran", title=title, faults="; ".join(faults) if faults else say(texts, "try_clean"), count=len(bridge)))
                for c in bridge:
                    a = c.get("args") or {}
                    if c.get("op") == "tool" and a.get("name") == "app_data":
                        out.append(say(texts, "try_bridge", result=apply(app_id, a.get("args") or {})))
                    else:
                        out.append(say(texts, "try_call", op=c.get("op"), args=json.dumps(a, ensure_ascii=False)[: limits.bridge_call_chars]))
        else:
            out.append(say(texts, "try_no_browser"))
        data = ws.book.get(app_id)["data"]
        out.append(say(texts, "try_data", data=json.dumps(data.get("summary"), ensure_ascii=False, default=str)[: limits.data_told_chars]))
        return "\n".join(out)

    def apply(app_id: str, call: dict[str, Any]) -> str:
        """One call of app_data on the scratch copy, as a part's medra.add would make it. Never the person's data."""
        action = str(call.get("action") or "add")
        try:
            if action == "add":
                values = call.get("values")
                if not isinstance(values, dict) or not values:
                    return say(texts, "apply_values")
                ws.book.append(app_id, values)
            elif action == "undo":
                ws.book.append(app_id, {"undo": True})
            elif action == "params":
                ws.book.update(app_id, call.get("params") or {}, strict=True)
            elif action == "reminder":
                ws.book.set_reminder(app_id, call.get("reminder") or {})
            else:
                return say(texts, "apply_actions", action=action)
        except AppError as error:
            return say(texts, "apply_refused", action=action, error=error)
        return say(texts, "apply_done", action=action)

    async def deliver(_: dict[str, Any]) -> str:
        row = ws.deliver()
        return Told(say(texts, "delivered", name=row["name"], id=row["id"]), facts={"app": row})

    def tool(name: str, params: dict[str, Any], effect: Effect, run: Callable[[dict[str, Any]], Awaitable[str]], required: list[str] | None = None, after: str = "") -> ToolEntry:
        """One of the builder's tools, with its title (app_maker_titles) and its description (prompts.app_maker_tools)."""
        return define(name, settings.app_maker_titles[name], tools_words[name] + after, params, effect, guarded(run), required)

    look_text = tools_words["app_look"].format(themes=say(texts, "look_and").join(settings.app_maker_themes), width=settings.app_maker_width_dp)
    entries = [
        tool("app_new", {"template": {"type": "string", "maxLength": 40}, "params": {"type": "object"}, "widget": {"type": "boolean"}, "language": {"type": "string", "maxLength": 8}},
             Effect.WRITE, new, ["template", "language"], after=catalogue),
        tool("app_read", {"what": {"type": "string", "enum": ["app", "screen", "part", "widget", "data"]}, "name": {"type": "string", "maxLength": 60}}, Effect.READ, read),
        tool("app_write", {"target": {"type": "string", "enum": ["screen", "part", "widget"]}, "name": {"type": "string", "maxLength": 60}, "content": {"type": "string", "maxLength": limits.write_chars}},
             Effect.WRITE, write, ["target", "content"]),
        tool("app_patch", {"target": {"type": "string", "enum": ["screen", "part", "widget"]}, "name": {"type": "string", "maxLength": 60}, "find": {"type": "string", "maxLength": limits.patch_find_chars}, "replace": {"type": "string", "maxLength": limits.write_chars}},
             Effect.WRITE, patch, ["target", "find", "replace"]),
        tool("app_params", {"params": {"type": "object"}, "widget": {"type": "boolean"}, "fields": {"type": "array", "maxItems": limits.fields_max, "items": {"type": "object"}}}, Effect.WRITE, params),
        tool("app_icon", {"search": {"type": "string", "maxLength": 80}, "icon": {"type": "string", "maxLength": 60}}, Effect.WRITE, icon),
        tool("app_tools", {"tools": {"type": "array", "items": {"type": "string", "maxLength": 300}, "maxItems": limits.tools_max}}, Effect.WRITE, tools_, ["tools"]),
        tool("app_check", {}, Effect.READ, check),
        define("app_look", settings.app_maker_titles["app_look"], look_text, {}, Effect.READ, guarded(look)),
        tool("app_try", {"calls": {"type": "array", "items": {"type": "object"}, "maxItems": limits.try_calls}, "taps": {"type": "array", "items": {"type": "string", "maxLength": 200}, "maxItems": limits.try_taps}},
             Effect.WRITE, try_),
        tool("app_deliver", {}, Effect.WRITE, deliver),
    ]
    if skill is not None:
        entries += skill_tools({skill.name: skill}, fills=lambda: widget_fills(settings))
    return {e.tool.name: e for e in entries}
