"""Renders an app to pictures for the app maker, with a headless browser: its screen and its widget sizes, light and dark.

Free-form parts run as themselves, inside the real sandbox shell (`packages/contract/sandbox/shell.html`, its stylesheet
and its bridge), with a stand-in host behind `window.medra` that answers from the app's scratch data and writes down
every call the part makes and every error it throws. Catalogue pieces are drawn by `pieces.py`, an approximation of the
phone's native pieces. Each render also measures the page (what reaches past the edge, what is clipped, text that is
hard to read on its background), so a model that cannot see pictures can still judge them from words.

The browser is the system's or Playwright's Chromium, run as a command (`--screenshot`, `--dump-dom`) with no
dependency added; renders are offline unless `app_maker_render_network` is on.
"""

import asyncio
import base64
import glob
import html
import json
import os
import shutil
import tempfile
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

from medra.maker.pieces import CSS, screen_body, widget_body
from medra.settings import ROOT, Settings

SANDBOX = ROOT / "packages" / "contract" / "sandbox"
REPORT_ID = "__medra_report"

# The stand-in host: answers the bridge the way the phone does, from the context it is given, records what the part
# asks for and what goes wrong, taps what it is told to, and measures the page. It runs before bridge.js.
HOST_JS = r"""
(function () {
  var CTX = __CTX__, TAPS = __TAPS__, WAIT = __WAIT__, GROUND = __GROUND__;
  var faults = [], calls = [];
  window.__medraFaults = faults; window.__medraCalls = calls;
  window.addEventListener("error", function (e) { faults.push("error: " + (e.message || "a script failed") + (e.lineno ? " (line " + e.lineno + ")" : "")); });
  window.addEventListener("unhandledrejection", function (e) { var r = e.reason; faults.push("a promise failed: " + (r && r.message ? r.message : String(r))); });
  var original = console.error;
  console.error = function () { faults.push("console.error: " + Array.prototype.map.call(arguments, String).join(" ")); original.apply(console, arguments); };
  function answer(id, ok, payload) {
    setTimeout(function () { if (window.__medraReceive) window.__medraReceive(JSON.stringify(Object.assign({ id: id, ok: ok }, payload))); }, 5);
  }
  window.MedraHost = { post: function (raw) {
    var m; try { m = JSON.parse(raw); } catch (e) { faults.push("the bridge sent something that is not JSON"); return; }
    var a = m.args || {};
    calls.push({ op: m.op, args: a });
    if (m.op === "hello") return answer(m.id, true, { context: CTX });
    if (m.op === "tools") return answer(m.id, true, { value: CTX.tools || [] });
    if (m.op === "tool") {
      if (a.name === "app_data") return answer(m.id, true, { context: CTX });
      return answer(m.id, false, { error: a.name + " is not reached while the app is tried" });
    }
    if (m.op === "set") { CTX.vars = Object.assign({}, CTX.vars || {}); CTX.vars[a.name] = a.value; return answer(m.id, true, { context: CTX }); }
    return answer(m.id, true, { value: null });
  } };
  function label(el) {
    var t = (el.textContent || "").trim().replace(/\s+/g, " ").slice(0, 40);
    return el.tagName.toLowerCase() + (el.className && typeof el.className === "string" ? "." + el.className.split(" ")[0] : "") + (t ? ' "' + t + '"' : "");
  }
  function rgba(c) { var m = /rgba?\(([^)]+)\)/.exec(c || ""); if (!m) return null; var p = m[1].split(/[ ,\/]+/).filter(Boolean).map(Number); return [p[0], p[1], p[2], p.length > 3 ? p[3] : 1]; }
  function lum(c) { var a = [c[0], c[1], c[2]].map(function (v) { v /= 255; return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4); }); return 0.2126 * a[0] + 0.7152 * a[1] + 0.0722 * a[2]; }
  function ground(el) {
    for (var e = el; e && e.nodeType === 1; e = e.parentElement) {
      var cs = getComputedStyle(e);
      if (cs.backgroundImage && cs.backgroundImage !== "none") return null;
      var c = rgba(cs.backgroundColor); if (c && c[3] > 0.6) return c;
    }
    return rgba(GROUND);
  }
  // The background a part paints itself behind [el], ignoring the host's ground: what changes with the theme if the part follows it.
  function own(el) {
    for (var e = el; e && e.nodeType === 1; e = e.parentElement) {
      var cs = getComputedStyle(e);
      if (cs.backgroundImage && cs.backgroundImage !== "none") return cs.backgroundImage.slice(0, 80);
      var c = rgba(cs.backgroundColor); if (c && c[3] > 0) return cs.backgroundColor;
    }
    return "the host's ground";
  }
  function ownText(el) { for (var n = el.firstChild; n; n = n.nextSibling) if (n.nodeType === 3 && n.textContent.trim()) return true; return false; }
  window.__medraMeasure = function () {
    var W = window.innerWidth, H = window.innerHeight, de = document.documentElement;
    var out = { width: W, height: Math.max(de.scrollHeight, document.body ? document.body.scrollHeight : 0), viewport: H, overflowX: de.scrollWidth > W + 1, wide: [], clipped: [], faint: [], palette: [], texts: 0, drawn: 0 };
    var all = document.body ? document.body.querySelectorAll("*") : [];
    for (var i = 0; i < all.length; i++) {
      var el = all[i], tag = el.tagName;
      if (tag === "SCRIPT" || tag === "STYLE") continue;
      var r = el.getBoundingClientRect(); if (r.width < 1 || r.height < 1) continue;
      var cs = getComputedStyle(el); if (cs.visibility === "hidden" || cs.display === "none" || Number(cs.opacity) === 0) continue;
      if (tag === "CANVAS" || tag === "svg" || tag === "SVG" || tag === "IMG" || tag === "IFRAME") out.drawn++;
      var right = r.right;
      for (var up = el.parentElement; up && up !== document.body; up = up.parentElement) {
        var ov = getComputedStyle(up).overflowX; if (ov !== "visible") right = Math.min(right, up.getBoundingClientRect().right);
      }
      if (right > W + 1 && out.wide.length < 8 && cs.position !== "fixed") out.wide.push(label(el) + " reaches " + Math.round(r.right) + " dp of " + W);
      if (ownText(el)) {
        out.texts++;
        var clips = cs.overflowX === "hidden" || cs.overflowX === "clip" || cs.textOverflow === "ellipsis";
        if (clips && el.scrollWidth > el.clientWidth + 1 && out.clipped.length < 8) out.clipped.push(label(el));
        var fg = rgba(cs.color), bg = window.__medraTop && !window.__medraPart ? null : ground(el);
        if (fg && out.palette.length < 16) out.palette.push(cs.color + " on " + own(el));
        if (fg && bg) {
          // What the eye gets: the text's colour, faded by its own alpha and every ancestor's opacity, over its ground.
          var alpha = fg[3];
          for (var o = el; o && o.nodeType === 1; o = o.parentElement) alpha *= Number(getComputedStyle(o).opacity);
          var seen = [0, 1, 2].map(function (k) { return fg[k] * alpha + bg[k] * (1 - alpha); });
          var a = lum(seen), b = lum(bg), ratio = (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
          var big = parseFloat(cs.fontSize) >= 20;
          if (ratio < (big ? 3 : 4.5) && out.faint.length < 8) out.faint.push(label(el) + " has contrast " + ratio.toFixed(1) + ":1");
        }
      }
    }
    return out;
  };
  function tap(sel) {
    var el = document.querySelector(sel);
    if (!el) { faults.push("tap: nothing matches " + sel); return; }
    ["pointerdown", "pointerup"].forEach(function (t) { el.dispatchEvent(new PointerEvent(t, { bubbles: true })); });
    el.click();
  }
  function report() {
    var kids = [];
    var frames = document.querySelectorAll("iframe");
    for (var i = 0; i < frames.length; i++) {
      try { var w = frames[i].contentWindow; kids.push({ title: frames[i].title, faults: w.__medraFaults || [], calls: w.__medraCalls || [], measure: w.__medraMeasure ? w.__medraMeasure() : null }); }
      catch (e) { kids.push({ title: frames[i].title, faults: ["could not be read: " + e.message], calls: [], measure: null }); }
    }
    var s = document.getElementById("__REPORT__") || document.createElement("script");
    s.type = "application/json"; s.id = "__REPORT__";
    s.textContent = JSON.stringify({ faults: faults, calls: calls, measure: window.__medraMeasure(), parts: kids, title: document.title, widget: window.__medraWidget || null });
    (document.body || document.documentElement).appendChild(s);
  }
  window.addEventListener("load", function () {
    var at = 300;
    TAPS.forEach(function (sel) { setTimeout(function () { tap(sel); }, at); at += 250; });
    if (window.__medraTop) setTimeout(report, Math.max(at + 100, WAIT - 150));
  });
})();
""".replace("__REPORT__", REPORT_ID)

GROUNDS = {"light": "rgb(236, 238, 241)", "dark": "rgb(11, 12, 14)"}


def find_browser(settings: Settings) -> str | None:
    """The first browser of `app_maker_browsers` that exists, or None."""
    for candidate in settings.app_maker_browsers:
        expanded = os.path.expanduser(candidate)
        if "/" not in expanded:
            found = shutil.which(expanded)
            if found:
                return found
            continue
        for path in sorted(glob.glob(expanded), reverse=True):
            if os.access(path, os.X_OK):
                return path
    return None


@dataclass
class Render:
    """One picture of the app, and what was measured on it."""

    name: str
    theme: str
    path: Path | None
    report: dict[str, Any] = field(default_factory=dict)
    error: str | None = None


def shell(fragment: str, context: dict[str, Any], theme: str, tools: list[str], taps: list[str], wait: int, network: bool, top: bool) -> str:
    """A free-form part in the real sandbox shell, with the stand-in host before the bridge."""
    template = (SANDBOX / "shell.html").read_text()
    hosts = [t[len("network:") :] for t in tools if t.startswith("network:")]
    allowed = " ".join(f"https://{h}" for h in hosts) if network else ""
    host = HOST_JS.replace("__CTX__", json.dumps(context, ensure_ascii=False)).replace("__TAPS__", json.dumps(taps)).replace("__WAIT__", str(wait)).replace("__GROUND__", json.dumps(GROUNDS[theme]))
    head = ("window.__medraTop = true;" if top else "") + "window.__medraPart = true;"
    values = {
        "theme": theme,
        "motion": "full",
        "lang": html.escape(str(context.get("lang") or "en")),
        "hosts": (" " + allowed) if allowed else "",
        "connect": allowed or "'none'",
        "css": (SANDBOX / "medra.css").read_text(),
        "bridge": head + host + "\n" + (SANDBOX / "bridge.js").read_text(),
        "fragment": fragment,
    }
    out = template
    for key, value in values.items():
        out = out.replace("{{" + key + "}}", value)
    return out


def page(body: str, theme: str, title: str, context: dict[str, Any], wait: int) -> str:
    """A page of catalogue pieces in Medra's tones, with the app's bar on top and the measuring host."""
    css = (SANDBOX / "medra.css").read_text()
    host = "window.__medraTop = true;" + HOST_JS.replace("__CTX__", json.dumps(context, ensure_ascii=False)).replace("__TAPS__", "[]").replace("__WAIT__", str(wait)).replace("__GROUND__", json.dumps(GROUNDS[theme]))
    return (
        f'<!doctype html><html data-theme="{theme}" lang="{html.escape(str(context.get("lang") or "en"))}"><head><meta charset="utf-8">'
        f'<meta name="viewport" content="width=device-width, initial-scale=1"><title>{html.escape(title)}</title>'
        f"<style>{css}{CSS} body {{ background: var(--ground); }}</style><script>{host}</script></head><body>{body}</body></html>"
    )


def app_bar(name: str) -> str:
    return f'<div class="bar"><i></i><span>{html.escape(name)}</span></div>'


class Renderer:
    """Renders one app's screen and widget, and runs its parts, with the browser found in the settings."""

    def __init__(self, settings: Settings, folder: Path, browser: str | None = None):
        self.settings = settings
        self.folder = folder
        self.browser = browser if browser is not None else find_browser(settings)

    @property
    def available(self) -> bool:
        return self.browser is not None

    async def _browser(self, file: Path, width: int, height: int, out: Path | None) -> str:
        """Runs the browser once on [file]: a picture into [out], or the page's DOM as text when [out] is None."""
        assert self.browser is not None
        s = self.settings
        with tempfile.TemporaryDirectory(prefix="medra-render-") as profile:
            args = [
                self.browser,
                "--headless",
                "--hide-scrollbars",
                "--mute-audio",
                "--disable-gpu",
                "--no-first-run",
                "--no-default-browser-check",
                f"--user-data-dir={profile}",
                f"--window-size={width},{height}",
                f"--force-device-scale-factor={s.app_maker_scale}",
                f"--virtual-time-budget={s.app_maker_render_wait_ms}",
                "--run-all-compositor-stages-before-draw",
                *([] if s.app_maker_render_network else ["--host-resolver-rules=MAP * ~NOTFOUND"]),
                *s.app_maker_browser_args,
                f"--screenshot={out}" if out else "--dump-dom",
                file.resolve().as_uri(),
            ]
            process = await asyncio.create_subprocess_exec(*args, stdout=asyncio.subprocess.PIPE, stderr=asyncio.subprocess.PIPE)
            try:
                stdout, _ = await asyncio.wait_for(process.communicate(), s.app_maker_render_timeout_seconds)
            except TimeoutError:
                process.kill()
                await process.wait()
                raise
            return stdout.decode("utf-8", errors="replace")

    @staticmethod
    def report_of(dom: str) -> dict[str, Any]:
        start = dom.find(f'id="{REPORT_ID}"')
        if start < 0:
            return {"faults": ["the page did not finish: no report came back"]}
        body = dom[dom.index(">", start) + 1 : dom.index("</script>", start)]
        try:
            return json.loads(body)
        except ValueError:
            return {"faults": ["the page's report could not be read"]}

    async def shot(self, name: str, theme: str, document: str, width: int, height: int, grow: bool) -> Render:
        """Measures [document], then takes its picture. [grow] makes the picture as tall as the page."""
        file = self.folder / f"{name}-{theme}.html"
        file.write_text(document)
        try:
            report = self.report_of(await self._browser(file, width, height, None))
            tall = height
            if grow:
                tall = max(height, min(int((report.get("measure") or {}).get("height") or height) + 8, height * 4))
            picture = self.folder / f"{name}-{theme}.png"
            await self._browser(file, width, tall, picture)
            return Render(name, theme, picture if picture.exists() else None, report, None if picture.exists() else "no picture was written")
        except (OSError, TimeoutError) as error:
            return Render(name, theme, None, {}, f"the browser failed: {type(error).__name__}")

    def part_frame(self, props: dict[str, Any], context: dict[str, Any], theme: str, tools: list[str], wait: int, height: int | None = None) -> str:
        document = shell(str(props.get("html") or ""), context, theme, tools + list(props.get("tools") or []), [], wait, self.settings.app_maker_render_network, False)
        size = height or int(props.get("height") or 240)
        style = f"height:{size}px" if (props.get("layout") or "box") != "background" else "position:fixed;inset:0;height:100%;z-index:-1"
        return f'<iframe title="{html.escape(str(props.get("title") or "part"))}" style="{style}" srcdoc="{html.escape(document, quote=True)}"></iframe>'

    async def screen(self, tree: dict[str, Any] | None, state: dict[str, Any], context: dict[str, Any], tools: list[str], name: str) -> tuple[list[Render], dict[str, Any]]:
        """The app's screen in light and dark, at app_maker_width_dp, and what the drawing approximated."""
        s = self.settings
        width, height, wait = s.app_maker_width_dp, s.app_maker_height_dp, s.app_maker_render_wait_ms
        renders: list[Render] = []
        about: dict[str, Any] = {}
        for theme in ("light", "dark"):
            ctx = {**context, "theme": theme}
            body, drawn, full = screen_body(tree, state, lambda p, n, ctx=ctx, theme=theme: self.part_frame(p, ctx, theme, tools, wait))
            if full is not None:
                inner = self.part_frame(full, ctx, theme, tools, wait, height - 56)
                document = page(app_bar(name) + inner, theme, name, ctx, wait)
                renders.append(await self.shot("screen", theme, document, width, height, False))
                about = {"full_screen_part": True, "approximated": [], "boxed": []}
            else:
                document = page(app_bar(name) + f'<div class="page">{body}</div>', theme, name, ctx, wait)
                renders.append(await self.shot("screen", theme, document, width, height, True))
                about = {"full_screen_part": False, "approximated": sorted(drawn.approximated), "boxed": sorted(drawn.boxed), "parts": drawn.parts}
        return renders, about

    async def widget(self, tree: dict[str, Any] | None, state: dict[str, Any], name: str, lang: str) -> list[Render]:
        """The widget at every size of app_maker_widget_sizes, light and dark, laid out as the phone's templates do."""
        items = widget_body(tree, state)
        renders = []
        for size, (w, h) in self.settings.app_maker_widget_sizes.items():
            for theme in ("light", "dark"):
                document = page(widget_html(items, size, w, h), theme, f"{name} {size}", {"lang": lang, "theme": theme}, self.settings.app_maker_render_wait_ms)
                renders.append(await self.shot(f"widget-{size}", theme, document, w + 24, h + 24, False))
        return renders

    async def run_part(self, props: dict[str, Any], context: dict[str, Any], tools: list[str], taps: list[str]) -> dict[str, Any]:
        """Runs one free-form part on its own, taps what [taps] names, and gives back its faults and the calls it made."""
        s = self.settings
        document = shell(str(props.get("html") or ""), {**context, "theme": "light"}, "light", tools + list(props.get("tools") or []), taps, s.app_maker_render_wait_ms, s.app_maker_render_network, True)
        file = self.folder / "try.html"
        file.write_text(document)
        height = s.app_maker_height_dp if props.get("layout") == "full" else int(props.get("height") or 240)
        try:
            return self.report_of(await self._browser(file, s.app_maker_width_dp, height, None))
        except (OSError, TimeoutError) as error:
            return {"faults": [f"the browser failed: {type(error).__name__}"]}


WIDGET_CSS = """
.w { box-sizing: border-box; margin: 12px; border-radius: 22px; background: var(--surface); padding: 16px; overflow: hidden;
  display: flex; flex-direction: column; gap: 6px; align-items: flex-start; }
.w .fit { white-space: nowrap; max-width: 100%; overflow: hidden; } .w .wrap { white-space: normal; display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; }
.w .lab { color: var(--muted); } .w .fig { font-weight: 600; letter-spacing: -0.02em; } .w .ln { color: var(--fg2); }
.w .wk { display: flex; align-items: flex-end; gap: 4px; height: 56px; width: 100%; flex: none; } .w .wk b { flex: 1; background: var(--data); border-radius: 4px; min-height: 3px; }
.w svg { flex: none; }
"""

WIDGET_JS = r"""
window.addEventListener("load", function () {
  var sizes = [28, 20, 16, 14, 12], box = document.querySelector(".w"), out = { cut: [], left_out: [] };
  document.querySelectorAll(".w [data-max]").forEach(function (el) {
    var max = Number(el.dataset.max), ok = false;
    for (var i = 0; i < sizes.length; i++) {
      if (sizes[i] > max) continue;
      el.style.fontSize = sizes[i] + "px";
      if (el.scrollWidth <= el.clientWidth + 1 && el.scrollHeight <= el.clientHeight + 1) { ok = true; break; }
    }
    if (!ok) out.cut.push((el.dataset.role || "text") + ' "' + el.textContent.trim().slice(0, 40) + '"');
  });
  var items = Array.prototype.slice.call(box.children).sort(function (a, b) { return Number(b.dataset.rank) - Number(a.dataset.rank); });
  for (var i = 0; i < items.length && box.scrollHeight > box.clientHeight + 1; i++) {
    if (Number(items[i].dataset.rank) === 0) break;
    items[i].style.display = "none";
    out.left_out.push(items[i].dataset.role + (items[i].textContent.trim() ? ' "' + items[i].textContent.trim().slice(0, 30) + '"' : ""));
  }
  if (box.scrollHeight > box.clientHeight + 1) out.cut.push("the key figure does not fit the widget's height");
  window.__medraWidget = out;
});
"""


def widget_html(items: list[dict[str, Any]], size: str, width: int, height: int) -> str:
    """One widget size, left-aligned, every text at the largest of Medra's sizes at which it fits, the least important
    things left out whole when there is no room (references/widgets.md). An approximation of the phone's planWidget."""
    esc = lambda v: html.escape("" if v is None else str(v))  # noqa: E731
    small = size == "small"
    parts = []
    for item in items:
        p, role, rank = item["props"], item["role"], item["rank"]
        if role == "key":
            if item["piece"] == "Ring":
                share = max(0.0, min(1.0, float(p.get("value") or 0)))
                ring = f'<svg width="44" height="44" viewBox="0 0 44 44"><circle cx="22" cy="22" r="18" fill="none" stroke="var(--raised)" stroke-width="6"/><circle cx="22" cy="22" r="18" fill="none" stroke="var(--data)" stroke-width="6" stroke-dasharray="{113 * share:.0f} 113" transform="rotate(-90 22 22)"/></svg>'
                parts.append(f'<div data-role="key" data-rank="0" style="display:flex;flex-direction:column;gap:2px;max-width:100%">{ring}<div class="fit fig" data-role="figure" data-max="28">{esc(p.get("label"))}</div><div class="fit lab" data-role="label" data-max="14">{esc(p.get("sub"))}</div></div>')
            else:
                value = p.get("value") if item["piece"] != "Progress" else f'{round(float(p.get("value") or 0) * 100)} %'
                parts.append(f'<div data-role="key" data-rank="0" style="max-width:100%"><div class="fit lab" data-role="label" data-max="14">{esc(p.get("label"))}</div><div class="fit fig" data-role="figure" data-max="28">{esc(value)}</div></div>')
        elif role == "line":
            parts.append(f'<div class="fit wrap ln" data-role="line" data-rank="{rank}" data-max="14">{esc(p.get("text"))}</div>')
        elif role == "second" and not small:
            parts.append(f'<div class="fit ln" data-role="second figure" data-rank="{rank}" data-max="14">{esc(p.get("label"))} · {esc(p.get("value"))}</div>')
        elif role == "week" and size == "large" or (role == "week" and size == "medium" and not any(i["role"] == "second" for i in items)):
            values = [float(v or 0) for v in p.get("values") or []]
            top = max([*values, float(p.get("goal") or 0), 1.0])
            bars = "".join(f'<b style="height:{v / top * 100:.0f}%"></b>' for v in values)
            parts.append(f'<div class="wk" data-role="week" data-rank="{rank}">{bars}</div>')
        elif role == "items" and not small:
            rows = "".join(f'<div class="fit" data-role="item" data-max="14">{esc(i.get("text") if isinstance(i, dict) else i)}</div>' for i in (p.get("items") or []) if not (isinstance(i, dict) and i.get("done")))
            parts.append(f'<div data-role="items" data-rank="{rank}" style="max-width:100%">{rows}</div>')
        elif role == "button" and not small:
            parts.append(f'<button class="m-button" data-role="button" data-rank="{rank}" style="padding:8px 14px">{esc(p.get("label"))}</button>')
        elif role == "icon":
            parts.append(f'<div data-role="icon" data-rank="{rank}" style="width:32px;height:32px;border-radius:10px;background:var(--raised)"></div>')
    if not items:
        parts.append('<div class="ln" data-role="empty" data-rank="0">(no key figure)</div>')
    return f'<style>{WIDGET_CSS}</style><div class="w" style="width:{width}px;height:{height}px">{"".join(parts)}</div><script>{WIDGET_JS}</script>'


def data_url(path: Path) -> str:
    return "data:image/png;base64," + base64.b64encode(path.read_bytes()).decode()
