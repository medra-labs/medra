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
import re
import shutil
import signal
import tempfile
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

from medra.apps.sandbox import hosts_of, web_hosts
from medra.maker.pieces import CSS, screen_body
from medra.settings import ROOT, MakerMeasure, Settings

SANDBOX = ROOT / "packages" / "contract" / "sandbox"
REPORT_ID = "__medra_report"

# The stand-in host: answers the bridge the way the phone does, from the context it is given, records what the part
# asks for and what goes wrong, taps what it is told to, and measures the page. It runs before bridge.js.
HOST_JS = r"""
(function () {
  var CTX = __CTX__, TAPS = __TAPS__, WAIT = __WAIT__, GROUND = __GROUND__, IMAGES = __IMAGES__, M = __MEASURE__;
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
      // Another app's data is never read while the app is tried: the part gets what it gets before the person allows it.
      var other = a.args && a.args.app && CTX.app && a.args.app !== CTX.app.id;
      if (a.name === "app_data" && other) return answer(m.id, false, { error: "another app's data is not read while the app is tried" });
      if (a.name === "app_data") return answer(m.id, true, { context: CTX });
      return answer(m.id, false, { error: a.name + " is not reached while the app is tried" });
    }
    if (m.op === "image") {
      // Pictures were found on the server before this render (maker/pictures.py); a query not seen yet is asked for by
      // the next render, and one that found nothing stays empty, which the measure reports.
      var key = String(a.find || "").trim().toLowerCase();
      return answer(m.id, true, { value: Object.prototype.hasOwnProperty.call(IMAGES, key) ? IMAGES[key] : null });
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
  var PICTURE = /(photo|image|img|avatar|cover|thumb|poster|picture|portrait)/i;
  // An image slot that shows no picture: an <img> with no source or one that did not load from inline data, an element
  // whose data-find found nothing, or a box named as a picture with nothing in it (the grey box a placeholder leaves).
  function emptyPicture(el, cs, r) {
    if (el.hasAttribute("data-find-missing")) return "found no picture for \"" + el.getAttribute("data-find") + "\"";
    if (el.tagName === "IMG") {
      var src = el.getAttribute("src") || "";
      if (!src.trim()) return el.hasAttribute("data-find") ? "is still waiting for \"" + el.getAttribute("data-find") + "\"" : "has no source";
      if (/^(data|blob):/.test(src) && el.complete && !el.naturalWidth) return "did not load";
      return null;
    }
    var name = (typeof el.className === "string" ? el.className : "") + " " + (el.id || "");
    if (r.width >= 32 && r.height >= 32 && PICTURE.test(name) && cs.backgroundImage === "none" && !el.querySelector("img,svg,canvas,video") && !(el.textContent || "").trim()) return "is an empty picture box";
    return null;
  }
  function ownText(el) { for (var n = el.firstChild; n; n = n.nextSibling) if (n.nodeType === 3 && n.textContent.trim()) return true; return false; }
  // The box the glyphs of [el]'s own text take, tighter than the element's (a flex column's label is as wide as the column).
  function textBox(el) {
    var box = null, range = document.createRange();
    for (var n = el.firstChild; n; n = n.nextSibling) {
      if (n.nodeType !== 3 || !n.textContent.trim()) continue;
      range.selectNodeContents(n);
      var r = range.getBoundingClientRect(); if (r.width < 1 || r.height < 1) continue;
      box = box ? { left: Math.min(box.left, r.left), top: Math.min(box.top, r.top), right: Math.max(box.right, r.right), bottom: Math.max(box.bottom, r.bottom) } : { left: r.left, top: r.top, right: r.right, bottom: r.bottom };
    }
    return box;
  }
  // How much of [box] shows: inside a part, the part's own frame cuts it (the phone gives the part the height it asked
  // for and does not scroll it); everywhere, an ancestor that hides what overflows it. A scrolling ancestor does not cut:
  // what lies below it is reached by scrolling, so neither the part's height nor a box around the scroller cuts it.
  function scroller(el) {
    for (var up = el.parentElement; up && up !== document.documentElement; up = up.parentElement) {
      var y = getComputedStyle(up).overflowY;
      if ((y === "auto" || y === "scroll") && up.scrollHeight > up.clientHeight + 1) return up;
    }
    return null;
  }
  function shown(el, box) {
    var v = { left: box.left, top: box.top, right: box.right, bottom: box.bottom }, by = null, scrolls = scroller(el);
    if (window.__medraPart && !scrolls) { if (v.bottom > window.innerHeight) by = "the part's height"; v.top = Math.max(v.top, 0); v.bottom = Math.min(v.bottom, window.innerHeight); }
    for (var up = el.parentElement; up && up !== document.documentElement && up !== scrolls; up = up.parentElement) {
      var cs = getComputedStyle(up), hy = cs.overflowY === "hidden" || cs.overflowY === "clip", hx = cs.overflowX === "hidden" || cs.overflowX === "clip";
      if (!hy && !hx) continue;
      var r = up.getBoundingClientRect();
      if (hy) { if (v.bottom > r.bottom + 0.5 || v.top < r.top - 0.5) by = by || label(up); v.top = Math.max(v.top, r.top); v.bottom = Math.min(v.bottom, r.bottom); }
      if (hx) { v.left = Math.max(v.left, r.left); v.right = Math.min(v.right, r.right); }
    }
    return { box: v, by: by };
  }
  window.__medraMeasure = function () {
    var W = window.innerWidth, H = window.innerHeight, de = document.documentElement;
    var out = { width: W, height: Math.max(de.scrollHeight, document.body ? document.body.scrollHeight : 0), viewport: H, overflowX: de.scrollWidth > W + 1, wide: [], clipped: [], cut: [], overlap: [], faint: [], palette: [], empty_pictures: [], texts: 0, drawn: 0 };
    var boxes = [];
    // The lowest edge of what shows (a text seen whole, a picture in view), for the room left empty under it (foot).
    var low = null;
    var all = document.body ? document.body.querySelectorAll("*") : [];
    for (var i = 0; i < all.length; i++) {
      var el = all[i], tag = el.tagName;
      if (tag === "SCRIPT" || tag === "STYLE") continue;
      var r = el.getBoundingClientRect(); if (r.width < 1 || r.height < 1) continue;
      var cs = getComputedStyle(el); if (cs.visibility === "hidden" || cs.display === "none" || Number(cs.opacity) === 0) continue;
      if (tag === "CANVAS" || tag === "svg" || tag === "SVG" || tag === "IMG" || tag === "IFRAME") {
        out.drawn++;
        if (r.top < H && r.left < W && r.right > 0) low = Math.max(low === null ? 0 : low, Math.min(r.bottom, H));
      }
      // A picture set as a box's background (a poster behind its words) is drawn too.
      else if (/url\(/.test(cs.backgroundImage || "") && r.width >= 32 && r.height >= 32) out.drawn++;
      var hole = emptyPicture(el, cs, r);
      if (hole && out.empty_pictures.length < M.items) out.empty_pictures.push(label(el) + (el.getAttribute("alt") ? " (" + el.getAttribute("alt").slice(0, 30) + ")" : "") + " " + hole);
      var right = r.right;
      for (var up = el.parentElement; up && up !== document.body; up = up.parentElement) {
        var ov = getComputedStyle(up).overflowX; if (ov !== "visible") right = Math.min(right, up.getBoundingClientRect().right);
      }
      if (right > W + 1 && out.wide.length < M.items && cs.position !== "fixed") out.wide.push(label(el) + " reaches " + Math.round(r.right) + " dp of " + W);
      if (ownText(el)) {
        out.texts++;
        var clips = cs.overflowX === "hidden" || cs.overflowX === "clip" || cs.textOverflow === "ellipsis";
        if (clips && el.scrollWidth > el.clientWidth + 1 && out.clipped.length < M.items) out.clipped.push(label(el));
        var tb = textBox(el);
        if (tb) {
          var s = shown(el, tb), tall = tb.bottom - tb.top, seen = Math.max(0, s.box.bottom - s.box.top);
          var wideEnough = s.box.right - s.box.left > 0;
          if (s.by && wideEnough && seen < tall - 1 && (seen > 0 || s.by === "the part's height") && out.cut.length < M.items)
            out.cut.push(label(el) + (seen > 0 ? " shows " + Math.round(seen) + " of its " + Math.round(tall) + " dp" : " is below") + ", cut by " + s.by);
          if (seen >= tall - 1) {
            boxes.push({ el: el, box: tb });
            if (wideEnough) low = Math.max(low === null ? 0 : low, s.box.bottom);
          }
        }
        var fg = rgba(cs.color), bg = window.__medraTop && !window.__medraPart ? null : ground(el);
        if (fg && out.palette.length < M.palette) out.palette.push(cs.color + " on " + own(el));
        if (fg && bg) {
          // What the eye gets: the text's colour, faded by its own alpha and every ancestor's opacity, over its ground.
          var alpha = fg[3];
          for (var o = el; o && o.nodeType === 1; o = o.parentElement) alpha *= Number(getComputedStyle(o).opacity);
          var seen = [0, 1, 2].map(function (k) { return fg[k] * alpha + bg[k] * (1 - alpha); });
          var a = lum(seen), b = lum(bg), ratio = (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
          var big = parseFloat(cs.fontSize) >= M.large_px;
          if (ratio < (big ? M.contrast_large : M.contrast) && out.faint.length < M.items) out.faint.push(label(el) + " has contrast " + ratio.toFixed(1) + ":1");
        }
      }
    }
    out.foot = low === null ? null : Math.max(0, Math.round(H - low));
    // Two texts drawn over each other: neither reads. Nested elements share their box on purpose, so they do not count,
    // nor do a few dp of touching line boxes.
    for (var a = 0; a < boxes.length && a < M.boxes && out.overlap.length < M.items; a++) {
      for (var b = a + 1; b < boxes.length && b < M.boxes; b++) {
        var p = boxes[a], q = boxes[b];
        if (p.el.contains(q.el) || q.el.contains(p.el)) continue;
        var w = Math.min(p.box.right, q.box.right) - Math.max(p.box.left, q.box.left), h = Math.min(p.box.bottom, q.box.bottom) - Math.max(p.box.top, q.box.top);
        if (w < 2 || h < 3) continue;
        var small = Math.min((p.box.right - p.box.left) * (p.box.bottom - p.box.top), (q.box.right - q.box.left) * (q.box.bottom - q.box.top));
        if (w * h > M.overlap * small) { out.overlap.push(label(p.el) + " and " + label(q.el)); if (out.overlap.length >= M.items) break; }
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
  // Brings every document of the page to rest before it is measured and drawn, as Playwright's screenshots do with
  // animations "disabled": fonts and pictures get up to M.settle ms to load, then each animation and transition that ends
  // jumps to its end and an endless one is cancelled, so a picture shows where the page ends up and not a frame on the
  // way there (a glass drawn full at 0 ml because its fill was still going down). What starts later ends as it starts.
  var settled = { finished: 0, endless: 0, still_loading: 0 };
  function documents() {
    var out = [document], frames = document.querySelectorAll("iframe");
    for (var i = 0; i < frames.length; i++) { try { if (frames[i].contentDocument) out.push(frames[i].contentDocument); } catch (e) {} }
    return out;
  }
  function still(animation) {
    try {
      if (animation.playState === "finished") return;
      if (animation.effect && animation.effect.getComputedTiming().endTime === Infinity) { animation.cancel(); settled.endless++; }
      else { animation.finish(); settled.finished++; }
    } catch (e) {}
  }
  function rest(doc) {
    if (!doc.getAnimations) return;
    doc.getAnimations().forEach(still);
    if (doc.__medraAtRest) return;
    doc.__medraAtRest = true;
    ["transitionrun", "animationstart"].forEach(function (kind) { doc.addEventListener(kind, function () { doc.getAnimations().forEach(still); }, true); });
  }
  function loading(doc) {
    var waits = [];
    if (doc.fonts && doc.fonts.status !== "loaded") waits.push(doc.fonts.ready);
    Array.prototype.forEach.call(doc.images || [], function (img) {
      if (!img.complete) waits.push(new Promise(function (done) { img.addEventListener("load", done); img.addEventListener("error", done); }));
    });
    return waits;
  }
  function settle(then) {
    var waits = [], over = false;
    documents().forEach(function (doc) { waits = waits.concat(loading(doc)); });
    function go(late) {
      if (over) return;
      over = true;
      if (late) documents().forEach(function (doc) { settled.still_loading += loading(doc).length; });
      documents().forEach(rest);
      then();
    }
    if (!waits.length) return go(false);
    Promise.all(waits).then(function () { go(false); });
    setTimeout(function () { go(true); }, M.settle);
  }
  window.__medraSettled = settled;
  function report() {
    var kids = [];
    var frames = document.querySelectorAll("iframe");
    for (var i = 0; i < frames.length; i++) {
      try { var w = frames[i].contentWindow; kids.push({ title: frames[i].title, faults: w.__medraFaults || [], calls: w.__medraCalls || [], measure: w.__medraMeasure ? w.__medraMeasure() : null }); }
      catch (e) { kids.push({ title: frames[i].title, faults: ["could not be read: " + e.message], calls: [], measure: null }); }
    }
    var s = document.getElementById("__REPORT__") || document.createElement("script");
    s.type = "application/json"; s.id = "__REPORT__";
    s.textContent = JSON.stringify({ faults: faults, calls: calls, measure: window.__medraMeasure(), parts: kids, title: document.title, widget: window.__medraWidgetMeasure ? window.__medraWidgetMeasure(kids) : null, settled: settled });
    (document.body || document.documentElement).appendChild(s);
  }
  window.addEventListener("load", function () {
    var at = M.tap_start;
    TAPS.forEach(function (sel) { setTimeout(function () { tap(sel); }, at); at += M.tap_gap; });
    if (window.__medraTop) setTimeout(function () { settle(report); }, Math.max(at + 100, WAIT - 150 - M.settle));
  });
})();
""".replace("__REPORT__", REPORT_ID)

def stylesheet(css: str | None = None) -> str:
    """Medra's stylesheet for the parts: [css] when given (the server's, settings.sandbox_stylesheet), or the repository's."""
    return css if css is not None else (SANDBOX / "medra.css").read_text()


def grounds(css: str | None = None) -> dict[str, str]:
    """The ground of each theme as `rgb(...)`, read from Medra's stylesheet (`--ground`), so the contrast is measured on
    the colour the phone paints and there is one place to change it."""
    css = stylesheet(css)
    out: dict[str, str] = {}
    for theme, selector in (("light", r":where\(:root\)"), ("dark", r":where\(:root\[data-theme=\"dark\"\]\)")):
        block = re.search(selector + r"\s*\{([^}]*)\}", css)
        tone = re.search(r"--ground:\s*#([0-9a-fA-F]{6})", block.group(1)) if block else None
        if tone is None:
            raise ValueError(f"medra.css has no --ground for {theme}")
        r, g, b = (int(tone.group(1)[i : i + 2], 16) for i in (0, 2, 4))
        out[theme] = f"rgb({r}, {g}, {b})"
    return out


def measure_js(measure: MakerMeasure | None) -> str:
    """The thresholds the page's measure uses (app_maker_measure), as the host script reads them."""
    m = measure or MakerMeasure()
    return json.dumps({
        "items": m.items_listed, "palette": m.palette_samples, "large_px": m.large_text_px, "contrast": m.contrast_min,
        "contrast_large": m.contrast_large_min, "boxes": m.overlap_boxes, "overlap": m.overlap_share, "tap_start": m.tap_start_ms, "tap_gap": m.tap_gap_ms,
        "settle": m.settle_ms,
    })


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


def host_js(context: dict[str, Any], taps: list[str], wait: int, theme: str, images: dict[str, str | None] | None = None, measure: MakerMeasure | None = None, css: str | None = None) -> str:
    return (
        HOST_JS.replace("__CTX__", json.dumps(context, ensure_ascii=False))
        .replace("__TAPS__", json.dumps(taps))
        .replace("__WAIT__", str(wait))
        .replace("__GROUND__", json.dumps(grounds(css)[theme]))
        .replace("__MEASURE__", measure_js(measure))
        .replace("__IMAGES__", json.dumps({k.strip().lower(): v for k, v in (images or {}).items()}))
    )


def shell(fragment: str, context: dict[str, Any], theme: str, tools: list[str], taps: list[str], wait: int, network: bool, top: bool, images: dict[str, str | None] | None = None, measure: MakerMeasure | None = None, css: str | None = None) -> str:
    """A free-form part in the real sandbox shell, with the stand-in host before the bridge."""
    template = (SANDBOX / "shell.html").read_text()
    hosts = web_hosts(hosts_of(tools))  # the hosts a part reads from the page; a port or a change (network:<host>:write) goes through the server
    allowed = " ".join(f"https://{h}" for h in hosts) if network else ""
    host = host_js(context, taps, wait, theme, images, measure, css)
    head = ("window.__medraTop = true;" if top else "") + "window.__medraPart = true;"
    values = {
        "theme": theme,
        "motion": "full",
        "lang": html.escape(str(context.get("lang") or "en")),
        "hosts": (" " + allowed) if allowed else "",
        "connect": allowed or "'none'",
        "css": stylesheet(css) + hue_css(context.get("color"), theme),
        "bridge": head + host + "\n" + (SANDBOX / "bridge.js").read_text(),
        "fragment": fragment,
    }
    out = template
    for key, value in values.items():
        out = out.replace("{{" + key + "}}", value)
    return out


def hue_css(color: Any, theme: str) -> str:
    """The app's own colour as a part's `--data`, after Medra's stylesheet, as the phone puts it (SandboxDocument.hueCss)."""
    tone = color.get("dark" if theme == "dark" else "light") if isinstance(color, dict) else None
    if not isinstance(tone, str) or not re.fullmatch(r"#[0-9a-fA-F]{6}", tone):
        return ""
    return f'\n:where(:root, :root[data-theme="dark"]) {{ --data: {tone}; }}'


def page(body: str, theme: str, title: str, context: dict[str, Any], wait: int, measure: MakerMeasure | None = None, css: str | None = None) -> str:
    """A page of catalogue pieces in Medra's tones, with the app's bar on top and the measuring host."""
    host = "window.__medraTop = true;" + host_js(context, [], wait, theme, None, measure, css)
    css = stylesheet(css)
    return (
        f'<!doctype html><html data-theme="{theme}" lang="{html.escape(str(context.get("lang") or "en"))}"><head><meta charset="utf-8">'
        f'<meta name="viewport" content="width=device-width, initial-scale=1"><title>{html.escape(title)}</title>'
        f"<style>{css}{CSS} body {{ background: var(--ground); }}</style><script>{host}</script></head><body>{body}</body></html>"
    )


# The height of the app's bar drawn above the screen: the `.bar` of pieces.CSS, the approximation of the phone's own bar.
BAR_DP = 56


def app_bar(name: str) -> str:
    return f'<div class="bar"><i></i><span>{html.escape(name)}</span></div>'


# How long a killed browser gets to let go of its output. Not a setting: it only bounds a cleanup nobody waits on.
STOP_GRACE_SECONDS = 5.0


async def stop_browser(process: asyncio.subprocess.Process) -> None:
    """Kills a browser and everything it started, and never waits for it without end.

    Killing only the browser's own process is not enough: its renderer and helpers keep its stdout and stderr open, and
    on Python 3.12 `process.wait()` returns only once every pipe is closed, so a render that timed out on a busy machine
    could hang the server (and the test suite) for good."""
    try:
        os.killpg(process.pid, signal.SIGKILL)
    except (ProcessLookupError, PermissionError):
        try:
            process.kill()
        except ProcessLookupError:
            pass
    try:
        await asyncio.wait_for(asyncio.shield(process.wait()), STOP_GRACE_SECONDS)
    except TimeoutError:
        # Something outside the group still holds a pipe. Let go of it rather than wait.
        for stream in (process.stdout, process.stderr):
            transport = getattr(stream, "_transport", None)
            if transport is not None:
                transport.close()


def screen_vars(state: dict[str, Any], context: dict[str, Any]) -> dict[str, Any]:
    """What a part reads as `vars`, as the phone gives it: the program's `$variables` by name without the `$`, then what
    the context already has."""
    return {**{str(k).lstrip("$"): v for k, v in (state or {}).items()}, **(context.get("vars") or {})}


class Renderer:
    """Renders one app's screen and widget, and runs its parts, with the browser found in the settings."""

    def __init__(self, settings: Settings, folder: Path, browser: str | None = None, pictures: Any = None):
        self.settings = settings
        self.folder = folder
        self.browser = browser if browser is not None else find_browser(settings)
        self.pictures = pictures  # maker/pictures.py: finds what a part asks medra.image for, between two renders
        self.images: dict[str, str | None] = {}  # what a part asked for, by query, as data: addresses (None: nothing found)
        self.found: dict[str, str | None] = {}  # what a catalogue piece's find shows, set before a render (tools.look)
        # The browsers that run at once (app_maker_render_parallel): the themes and widget sizes are drawn side by side.
        self.gate = asyncio.Semaphore(settings.app_maker_render_parallel)
        # The stylesheet the phone gets from this server (GET /sandbox/medra.css), so a render looks as the phone draws.
        try:
            self.css: str | None = settings.sandbox_stylesheet.read_text()
        except OSError:
            self.css = None

    @property
    def available(self) -> bool:
        return self.browser is not None

    async def _browser(self, file: Path, width: int, height: int, out: Path | None, dark: bool = False) -> str:
        """Runs the browser once on [file]: a picture into [out], or the page's DOM as text when [out] is None."""
        assert self.browser is not None
        async with self.gate:
            return await self._browser_now(file, width, height, out, dark)

    async def _browser_now(self, file: Path, width: int, height: int, out: Path | None, dark: bool = False) -> str:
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
                # A dark render answers prefers-color-scheme as the phone does in Medra's dark (PieceSandbox.sandboxContext).
                *(["--force-dark-mode"] if dark else []),
                *([] if s.app_maker_render_network else ["--host-resolver-rules=MAP * ~NOTFOUND"]),
                *s.app_maker_browser_args,
                f"--screenshot={out}" if out else "--dump-dom",
                file.resolve().as_uri(),
            ]
            # Its own session, so a render that runs out of time takes the renderer and helper processes with it.
            process = await asyncio.create_subprocess_exec(*args, stdout=asyncio.subprocess.PIPE, stderr=asyncio.subprocess.PIPE, start_new_session=True)
            try:
                stdout, _ = await asyncio.wait_for(process.communicate(), s.app_maker_render_timeout_seconds)
            except BaseException:
                await stop_browser(process)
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

    async def shot(self, name: str, theme: str, document: Any, width: int, height: int, grow: bool) -> Render:
        """Measures the page, then takes its picture. [document] is the page, or a call that builds it again with the
        pictures known so far: when a part asked medra.image for one not found yet, it is found and the page measured
        again. [grow] makes the picture as tall as the page."""
        build = document if callable(document) else (lambda: document)
        file = self.folder / f"{name}-{theme}.html"
        # What this page was built with: another theme drawn at the same time may find pictures meanwhile, and this page
        # still has to be drawn again with them.
        known = set(self.images)
        file.write_text(build())
        try:
            dark = theme == "dark"
            report = self.report_of(await self._browser(file, width, height, None, dark))
            asked = [str((c.get("args") or {}).get("find") or "") for part in report.get("parts") or [] for c in part.get("calls") or [] if c.get("op") == "image"]
            new = [q for q in dict.fromkeys(asked) if q.strip() and q.strip().lower() not in known]
            if new and self.pictures is not None and callable(document):
                for query, url in (await self.pictures.many(new)).items():
                    self.images[query.strip().lower()] = url
                file.write_text(build())
                report = self.report_of(await self._browser(file, width, height, None, dark))
            tall = height
            if grow:
                tall = max(height, min(int((report.get("measure") or {}).get("height") or height) + 8, height * self.settings.app_maker_measure.max_screens))
            picture = self.folder / f"{name}-{theme}.png"
            await self._browser(file, width, tall, picture, dark)
            return Render(name, theme, picture if picture.exists() else None, report, None if picture.exists() else "no picture was written")
        except (OSError, TimeoutError) as error:
            return Render(name, theme, None, {}, f"the browser failed: {type(error).__name__}")

    def part_frame(self, props: dict[str, Any], context: dict[str, Any], theme: str, tools: list[str], wait: int, height: int | None = None) -> str:
        m = self.settings.app_maker_measure
        document = shell(str(props.get("html") or ""), context, theme, tools + list(props.get("tools") or []), [], wait, self.settings.app_maker_render_network, False, self.images, m, self.css)
        size = height or int(props.get("height") or m.part_height_dp)
        style = f"height:{size}px" if (props.get("layout") or "box") != "background" else "position:fixed;inset:0;height:100%;z-index:-1"
        return f'<iframe title="{html.escape(str(props.get("title") or "part"))}" style="{style}" srcdoc="{html.escape(document, quote=True)}"></iframe>'

    async def screen(self, tree: dict[str, Any] | None, state: dict[str, Any], context: dict[str, Any], tools: list[str], name: str) -> tuple[list[Render], dict[str, Any]]:
        """The app's screen in light and dark, at app_maker_width_dp, and what the drawing approximated."""
        s = self.settings
        width, height, wait = s.app_maker_width_dp, s.app_maker_height_dp, s.app_maker_render_wait_ms

        async def one(theme: str) -> tuple[Render, dict[str, Any]]:
            ctx = {**context, "theme": theme, "vars": screen_vars(state, context)}

            def build() -> tuple[str, Any, Any]:
                body, drawn, full = screen_body(tree, state, lambda p, n: self.part_frame(p, ctx, theme, tools, wait), self.found)
                if full is not None:
                    return page(app_bar(name) + self.part_frame(full, ctx, theme, tools, wait, height - BAR_DP), theme, name, ctx, wait, s.app_maker_measure, self.css), drawn, full
                return page(app_bar(name) + f'<div class="page">{body}</div>', theme, name, ctx, wait, s.app_maker_measure, self.css), drawn, None

            _, drawn, full = build()
            render = await self.shot("screen", theme, lambda: build()[0], width, height, full is None)
            if full is not None:
                return render, {"full_screen_part": True, "approximated": [], "boxed": []}
            return render, {"full_screen_part": False, "approximated": sorted(drawn.approximated), "boxed": sorted(drawn.boxed), "parts": drawn.parts}

        # The themes are drawn side by side (up to app_maker_render_parallel browsers); the renders keep their order.
        done = await asyncio.gather(*(one(theme) for theme in s.app_maker_themes))
        return [r for r, _ in done], (done[-1][1] if done else {})

    async def widget(
        self, tree: dict[str, Any] | None, state: dict[str, Any], name: str, lang: str, context: dict[str, Any] | None = None, tools: list[str] | None = None, wallpapers: dict[str, str] | None = None
    ) -> list[Render]:
        """The widget at every size of app_maker_widget_sizes, light and dark, drawn as Medra's home draws it: the same
        pieces and parts as a screen, in a box of that size, a full part edge to edge. The measure says what reaches past
        the box or is cut, and whether it shows anything beyond a label (widget_measure). With [wallpapers] (a picture as
        a data: URL, by theme) a widget with no background is drawn as the home draws it then: with no surface, over that
        picture."""
        s = self.settings
        wait = s.app_maker_render_wait_ms
        jobs = []
        for size, (w, h) in s.app_maker_widget_sizes.items():
            for theme in s.app_maker_themes:
                ctx = {**(context or {}), "lang": lang, "theme": theme, "vars": screen_vars(state, context or {})}

                def build(w: int = w, h: int = h, theme: str = theme, ctx: dict[str, Any] = ctx, size: str = size) -> str:
                    body, _, full = screen_body(tree, state, lambda p, n: self.part_frame(p, ctx, theme, tools or [], wait), self.found)
                    inner = self.part_frame(full, ctx, theme, tools or [], wait, h) if full is not None else body
                    box = widget_box(inner, w, h, full is not None, s.app_maker_measure, (wallpapers or {}).get(theme))
                    return page(box, theme, f"{name} {size}", ctx, wait, s.app_maker_measure, self.css)

                jobs.append(self.shot(f"widget-{size}", theme, build, w + 2 * WIDGET_MARGIN_DP, h + 2 * WIDGET_MARGIN_DP, False))
        # Every size and theme side by side, in the order they are listed.
        return list(await asyncio.gather(*jobs))

    async def run_part(self, props: dict[str, Any], context: dict[str, Any], tools: list[str], taps: list[str]) -> dict[str, Any]:
        """Runs one free-form part on its own, taps what [taps] names, and gives back its faults and the calls it made."""
        s = self.settings
        theme = s.app_maker_themes[0]
        document = shell(str(props.get("html") or ""), {**context, "theme": theme}, theme, tools + list(props.get("tools") or []), taps, s.app_maker_render_wait_ms, s.app_maker_render_network, True, self.images, s.app_maker_measure, self.css)
        file = self.folder / "try.html"
        file.write_text(document)
        height = s.app_maker_height_dp if props.get("layout") == "full" else int(props.get("height") or s.app_maker_measure.part_height_dp)
        try:
            return self.report_of(await self._browser(file, s.app_maker_width_dp, height, None, theme == "dark"))
        except (OSError, TimeoutError) as error:
            return {"faults": [f"the browser failed: {type(error).__name__}"]}


# The room round a widget in its picture, in dp, so its rounded corners show.
WIDGET_MARGIN_DP = 12

WIDGET_CSS = """
.wbox { box-sizing: border-box; margin: 12px; border-radius: 24px; background: var(--surface); overflow: hidden; position: relative;
  transform: translateZ(0); display: flex; flex-direction: column; }
.wbox > .wpad { box-sizing: border-box; padding: var(--wpad); display: flex; flex-direction: column; gap: 12px; min-height: 0; }
.wbox > iframe { flex: none; }
"""

# Measures the widget once the page is at rest (the host's report calls it, with what each part measured): every text
# that reaches past the widget's box or is cut, and how much it shows. Text and pictures inside a part are counted by the
# part's own measure; the part's frame itself is not a picture.
WIDGET_JS = r"""
window.__medraWidgetMeasure = function (kids) {
  var box = document.querySelector(".wbox"), b = box.getBoundingClientRect(), out = { cut: [], texts: 0, drawn: 0, empty: false };
  var LIMIT = __ITEMS__, LABEL = __LABEL__;
  function name(el) { var t = (el.textContent || "").trim().replace(/\s+/g, " ").slice(0, 40); return el.tagName.toLowerCase() + (t ? ' "' + t + '"' : ""); }
  var all = box.querySelectorAll("*");
  for (var i = 0; i < all.length; i++) {
    var el = all[i], tag = el.tagName;
    if (tag === "SCRIPT" || tag === "STYLE" || tag === "IFRAME") continue;
    var r = el.getBoundingClientRect(); if (r.width < 1 || r.height < 1) continue;
    var cs = getComputedStyle(el); if (cs.visibility === "hidden" || cs.display === "none" || Number(cs.opacity) === 0) continue;
    if (tag === "IMG" || tag === "CANVAS" || tag === "svg" || tag === "SVG") out.drawn++;
    else if (/url\(/.test(cs.backgroundImage || "") && r.width >= 32 && r.height >= 32) out.drawn++;
    var own = false;
    for (var n = el.firstChild; n; n = n.nextSibling) if (n.nodeType === 3 && n.textContent.trim()) own = true;
    if (!own) continue;
    out.texts++;
    var range = document.createRange(), past = false;
    for (var m = el.firstChild; m; m = m.nextSibling) {
      if (m.nodeType !== 3 || !m.textContent.trim()) continue;
      range.selectNodeContents(m);
      var t = range.getBoundingClientRect();
      if (t.bottom > b.bottom + 1 || t.right > b.right + 1 || t.top < b.top - 1 || t.left < b.left - 1) past = true;
    }
    var clips = (cs.overflowX === "hidden" || cs.overflowX === "clip" || cs.textOverflow === "ellipsis") && el.scrollWidth > el.clientWidth + 1;
    if ((past || clips) && out.cut.length < LIMIT) out.cut.push(name(el) + (past ? " reaches past the widget's edge" : " is cut"));
  }
  (kids || []).forEach(function (k) { var m = k.measure || {}; out.texts += m.texts || 0; out.drawn += m.drawn || 0; });
  out.empty = out.drawn === 0 && out.texts <= LABEL;
  return out;
};
"""


def widget_box(inner: str, width: int, height: int, full: bool, measure: MakerMeasure | None = None, wallpaper: str | None = None) -> str:
    """One widget size as Medra's home draws it: a rounded box of [width] by [height] dp on the surface, its pieces inside
    the home's padding, or a full part edge to edge ([full]). What does not fit is hidden by the box, and measured. With
    [wallpaper] (a data: URL) there is no surface: the box is drawn over that picture, as a widget with no background."""
    m = measure or MakerMeasure()
    script = WIDGET_JS.replace("__ITEMS__", str(m.items_listed)).replace("__LABEL__", str(m.widget_label_texts))
    content = inner if full else f'<div class="wpad">{inner}</div>'
    ground = ""
    if wallpaper and wallpaper.startswith("data:image/"):
        ground = f"<style>html, body {{ background: url('{wallpaper}') center / cover no-repeat !important; }} .wbox {{ background: transparent; }}</style>"
    return f'<style>{WIDGET_CSS}</style>{ground}<div class="wbox" style="width:{width}px;height:{height}px;--wpad:{m.widget_padding_dp // 2}px">{content}</div><script>{script}</script>'


def data_url(path: Path) -> str:
    return "data:image/png;base64," + base64.b64encode(path.read_bytes()).decode()
