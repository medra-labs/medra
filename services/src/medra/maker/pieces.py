"""A server-side approximation of the catalogue pieces, as HTML in Medra's tones, so the app maker can look at a screen.

The phone draws the pieces natively (Compose); this draws the same tree the library's reader gives (check.ts prints
it) with plain HTML and Medra's stylesheet, close enough to see the layout, the order, what overflows at 360 dp and
how light and dark read. It is not the phone's drawing: the report says which pieces were approximated and which were
drawn only as a labelled box. A free-form part is not approximated at all: it runs as itself in the real sandbox shell.
"""

import html
import json
import math
import re
from collections.abc import Callable
from functools import cache
from pathlib import Path
from typing import Any

from medra.settings import ROOT

LIBRARY = ROOT / "packages" / "library" / "generated" / "library.json"

# Pieces drawn closely enough to judge a layout by. Anything else is a labelled box.
DRAWN = {
    "Reply", "Card", "Group", "Detail", "Text", "Heading", "Stat", "Badge", "Button", "Progress", "Row", "Callout", "Choice",
    "Chips", "Tabs", "Tags", "Bars", "Line", "Ring", "Calendar", "Checklist", "Form", "Metric", "Hero", "Table", "Note",
    "Carousel", "Photo", "Shortcut", "Sandbox", "Scale", "Compare",
}

CSS = """
.page { padding: 8px 16px 24px; display: flex; flex-direction: column; gap: 14px; }
.bar { height: 56px; display: flex; align-items: center; gap: 10px; padding: 0 16px; font-size: var(--t16); font-weight: 500; }
.bar i { width: 28px; height: 28px; border-radius: 9px; background: var(--raised); display: inline-block; }
.col { display: flex; flex-direction: column; gap: 12px; } .row { display: flex; gap: 10px; flex-wrap: wrap; } .row > * { flex: 1 1 0; min-width: 0; }
.card { background: var(--surface); border-radius: var(--radius); padding: 16px; display: flex; flex-direction: column; gap: 12px; }
.t { font-size: var(--t16); color: var(--fg); overflow-wrap: anywhere; } .muted { color: var(--fg2); } .center { text-align: center; }
.h1 { font-size: var(--t28); font-weight: 600; } .h2 { font-size: var(--t20); font-weight: 600; }
.stat .l { font-size: var(--t12); color: var(--muted); } .stat .v { font-size: var(--t28); font-weight: 600; letter-spacing: -0.02em; } .stat .n { font-size: var(--t12); color: var(--fg2); }
.badge { display: inline-block; padding: 3px 10px; border-radius: 999px; background: var(--raised); font-size: var(--t12); }
.btn { align-self: flex-start; } .prog { height: 8px; border-radius: 4px; background: var(--raised); overflow: hidden; } .prog b { display: block; height: 100%; background: var(--data); }
.rowp { display: flex; gap: 12px; align-items: center; padding: 6px 0; } .rowp .ic { width: 36px; height: 36px; border-radius: 12px; background: var(--raised); flex: none; }
.rowp .icon { width: 20px; height: 20px; border-radius: 6px; border: 1.5px solid var(--fg2); flex: none; opacity: .7; }
.rowp img.ic, .rowp div.ic { width: 44px; height: 44px; border-radius: 14px; }
.cimg { width: 100%; aspect-ratio: 4/3; border-radius: 10px; background: var(--raised); display: block; margin-bottom: 6px; }
.pimg { width: 100%; aspect-ratio: 16/9; border-radius: var(--radius); background: var(--raised); display: block; }
.rowp .tx { flex: 1; min-width: 0; } .rowp .ti { font-size: var(--t16); } .rowp .de { font-size: var(--t14); color: var(--fg2); } .rowp .me { font-size: var(--t12); color: var(--muted); }
.chips { display: flex; gap: 8px; flex-wrap: wrap; } .chips span { padding: 8px 14px; border-radius: 999px; background: var(--raised); font-size: var(--t14); font-weight: 500; }
.chips span.on { background: var(--fill); color: var(--fill-ink); }
.bars { display: flex; align-items: flex-end; gap: 6px; height: 120px; position: relative; } .bars div { flex: 1; display: flex; flex-direction: column; align-items: center; gap: 4px; height: 100%; justify-content: flex-end; }
.bars b { width: 100%; border-radius: 6px 6px 3px 3px; background: var(--data); min-height: 3px; } .bars b.hi { background: var(--fill); } .bars small { font-size: var(--t12); color: var(--muted); }
.goal { position: absolute; left: 0; right: 0; border-top: 1.5px dashed var(--fg2); opacity: .6; }
.ring { display: flex; align-items: center; gap: 16px; } .ring svg { width: 120px; height: 120px; flex: none; }
.cal { display: grid; grid-template-columns: repeat(7, 1fr); gap: 4px; } .cal span { aspect-ratio: 1; border-radius: 8px; background: var(--raised); font-size: var(--t12); display: flex; align-items: center; justify-content: center; color: var(--fg2); }
.check { display: flex; gap: 10px; align-items: center; padding: 6px 0; } .check i { width: 20px; height: 20px; border-radius: 6px; background: var(--raised); flex: none; } .check.done span { text-decoration: line-through; color: var(--muted); }
.field { background: var(--surface); border-radius: var(--radius-s); padding: 10px 14px; } .field .l { font-size: var(--t12); color: var(--muted); }
.hero { border-radius: var(--radius); background: var(--surface); padding: 20px; } .hero .ti { font-size: var(--t20); font-weight: 600; }
.box { border-radius: var(--radius-s); background: var(--surface); padding: 10px 14px; font-size: var(--t12); color: var(--muted); }
.photo { border-radius: var(--radius); background: var(--raised); aspect-ratio: 16/9; display: flex; align-items: flex-end; padding: 10px; font-size: var(--t12); color: var(--fg2); }
.carousel { display: flex; gap: 10px; overflow: hidden; } .carousel > div { flex: 0 0 150px; border-radius: var(--radius-s); background: var(--surface); padding: 10px; }
table { border-collapse: collapse; width: 100%; font-size: var(--t14); } td, th { text-align: left; padding: 6px 4px; border-bottom: 1px solid var(--line); }
iframe { border: 0; width: 100%; display: block; background: transparent; }
"""


@cache
def signatures() -> dict[str, list[str]]:
    """Each piece's prop names in the order the library takes them, from its signature, for positional arguments."""
    try:
        components = json.loads(Path(LIBRARY).read_text())["components"]
    except (OSError, ValueError, KeyError):
        return {}
    out: dict[str, list[str]] = {}
    for name, spec in components.items():
        inside = spec.get("signature", "")[len(name) + 1 : -1]
        depth, names, current = 0, [], ""
        for ch in inside:
            depth += ch in "([{" and 1 or (-1 if ch in ")]}" else 0)
            if ch == "," and depth == 0:
                names.append(current)
                current = ""
            else:
                current += ch
        names.append(current)
        out[name] = [m.group(1) for n in names if (m := re.match(r"\s*(\w+)\??\s*:", n))]
    return out


class Evaluator:
    """Turns the reader's expressions (state, references, Each, Count, + and the like) into plain values."""

    def __init__(self, state: dict[str, Any]):
        self.state = dict(state)

    def value(self, v: Any, env: dict[str, Any] | None = None) -> Any:
        env = env or {}
        if isinstance(v, list):
            return [self.value(x, env) for x in v]
        if not isinstance(v, dict):
            return v
        if v.get("type") == "element":
            return {**v, "props": {k: self.value(x, env) for k, x in (v.get("props") or {}).items()}}
        kind = v.get("k")
        if kind is None:
            return {k: self.value(x, env) for k, x in v.items()}
        if kind in ("Str", "Num", "Bool"):
            return v.get("v")
        if kind == "Null":
            return None
        if kind == "Arr":
            return [self.value(x, env) for x in v.get("els", [])]
        if kind == "Obj":
            return {k: self.value(x, env) for k, x in v.get("entries", [])}
        if kind == "StateRef":
            return self.state.get(v.get("n"))
        if kind == "Ref":
            return env.get(v.get("n"))
        if kind == "Member":
            obj = self.value(v.get("obj"), env)
            return obj.get(v.get("field")) if isinstance(obj, dict) else None
        if kind == "BinOp":
            return self.binop(v.get("op"), self.value(v.get("left"), env), self.value(v.get("right"), env))
        if kind == "Comp":
            return self.comp(v, env)
        return None

    @staticmethod
    def binop(op: str, a: Any, b: Any) -> Any:
        try:
            if op == "+":
                return f"{'' if a is None else a}{'' if b is None else b}" if isinstance(a, str) or isinstance(b, str) else (a or 0) + (b or 0)
            table: dict[str, Callable[[Any, Any], Any]] = {
                "-": lambda x, y: x - y, "*": lambda x, y: x * y, "/": lambda x, y: x / y if y else 0, "==": lambda x, y: x == y,
                "!=": lambda x, y: x != y, ">": lambda x, y: x > y, "<": lambda x, y: x < y, ">=": lambda x, y: x >= y,
                "<=": lambda x, y: x <= y, "&&": lambda x, y: x and y, "||": lambda x, y: x or y,
            }
            return table[op](a, b) if op in table else None
        except TypeError:
            return None

    def comp(self, v: dict[str, Any], env: dict[str, Any]) -> Any:
        name, args = v.get("name"), v.get("args") or []
        if name == "Each" and len(args) >= 3:
            items = self.value(args[0], env) or []
            var = self.value(args[1], env)
            return [self.value(args[2], {**env, str(var): item}) for item in items] if isinstance(items, list) else []
        if name == "Count":
            items = self.value(args[0], env) if args else None
            return len(items) if isinstance(items, list) else 0
        names = signatures().get(name or "")
        if names is None:
            return None  # an action (ToAssistant and the like): nothing to draw
        mapped = v.get("mappedProps")
        props = {k: self.value(x, env) for k, x in mapped.items()} if isinstance(mapped, dict) else {n: self.value(a, env) for n, a in zip(names, args, strict=False)}
        return {"type": "element", "typeName": name, "props": props}


def esc(value: Any) -> str:
    return html.escape("" if value is None else str(value))


def number(value: Any) -> float:
    try:
        return float(value)
    except (TypeError, ValueError):
        return 0.0


class PieceRenderer:
    """Draws an evaluated tree. [part] turns a Sandbox's props into its HTML (an iframe with the real shell)."""

    def __init__(self, part: Callable[[dict[str, Any], int], str], found: dict[str, str | None] | None = None):
        self.part = part
        self.found = found or {}  # a piece's find, as the picture found for it (a data: address) or None
        self.approximated: set[str] = set()
        self.boxed: set[str] = set()
        self.parts = 0

    def children(self, value: Any) -> str:
        items = value if isinstance(value, list) else [value]
        out = []
        for item in items:
            if isinstance(item, list):
                out.append(self.children(item))
            elif isinstance(item, dict) and item.get("type") == "element":
                out.append(self.piece(item))
        return "".join(out)

    def piece(self, node: dict[str, Any]) -> str:
        name = node.get("typeName", "")
        p = node.get("props") or {}
        draw = getattr(self, f"p_{name.lower()}", None)
        if draw is None or name not in DRAWN:
            self.boxed.add(name)
            first = next((v for v in p.values() if isinstance(v, str)), "")
            return f'<div class="box">{esc(name)} · {esc(first[:60])}</div>'
        if name not in ("Reply", "Group", "Card", "Detail", "Sandbox"):
            self.approximated.add(name)
        return draw(p)

    def p_reply(self, p):
        return f'<div class="col">{self.children(p.get("children"))}</div>'

    def p_group(self, p):
        return f'<div class="{"row" if p.get("layout") == "row" else "col"}">{self.children(p.get("children"))}</div>'

    def p_card(self, p):
        title = f'<div class="h2">{esc(p.get("title"))}</div>' if p.get("title") else ""
        return f'<div class="card">{title}{self.children(p.get("children"))}</div>'

    def p_detail(self, p):
        kids = p.get("children") or []
        at = p.get("selected")
        return self.children(kids[int(at)]) if isinstance(at, (int, float)) and 0 <= int(at) < len(kids) else ""

    def p_text(self, p):
        cls = "t" + (" muted" if p.get("muted") else "") + (" center" if p.get("center") else "")
        return f'<div class="{cls}">{esc(p.get("text"))}</div>'

    def p_heading(self, p):
        return f'<div class="{"h1" if p.get("level", 1) == 1 else "h2"}{" center" if p.get("center") else ""}">{esc(p.get("text"))}</div>'

    def p_stat(self, p):
        note = f'<div class="n">{esc(p.get("note"))}</div>' if p.get("note") else ""
        delta = f' <span class="n">{esc(p.get("delta"))}</span>' if p.get("delta") else ""
        return f'<div class="stat"><div class="l">{esc(p.get("label"))}</div><div class="v">{esc(p.get("value"))}{delta}</div>{note}</div>'

    def p_metric(self, p):
        values = [number(v) for v in p.get("values") or []]
        return self.p_stat({"label": p.get("label"), "value": f'{p.get("value", "")} {p.get("unit") or ""}'.strip(), "note": p.get("note")}) + (self.p_line({"values": values}) if values else "")

    def p_badge(self, p):
        return f'<span class="badge">{esc(p.get("text"))}</span>'

    def p_button(self, p):
        return f'<button class="m-button btn{" soft" if p.get("kind") == "soft" else ""}">{esc(p.get("label"))}</button>'

    def p_progress(self, p):
        share = max(0.0, min(1.0, number(p.get("value"))))
        return f'<div class="col" style="gap:6px"><div class="t muted">{esc(p.get("label"))}</div><div class="prog"><b style="width:{share * 100:.0f}%"></b></div></div>'

    def picture(self, p: dict[str, Any], cls: str) -> str | None:
        """The picture a piece shows, as the phone picks it: its image, else what its find found. A find that found nothing
        is the empty square the phone would show; with neither, None."""
        image = p.get("image") if isinstance(p.get("image"), str) and str(p.get("image")).startswith("https://") else None
        find = p.get("find") if isinstance(p.get("find"), str) and p.get("find", "").strip() else None
        if image is None and find is None:
            return None
        src = self.found.get(find) if image is None else None
        if src:
            return f'<img class="{cls}" src="{esc(src)}" alt="{esc(p.get("title") or find)}" style="object-fit:cover">'
        # A web picture is not fetched in an offline render: a labelled tone stands for it.
        return f'<div class="{cls}" data-picture="{"web" if image else "missing"}"></div>'

    def p_row(self, p):
        detail = f'<div class="de">{esc(p.get("text"))}</div>' if p.get("text") else ""
        meta = f'<div class="me">{esc(p.get("meta"))}</div>' if p.get("meta") else ""
        lead = self.picture(p, "ic") or ('<i class="icon"></i>' if p.get("icon") or p.get("app") else "")
        return f'<div class="rowp">{lead}<div class="tx"><div class="ti">{esc(p.get("title"))}</div>{detail}</div>{meta}</div>'

    def p_callout(self, p):
        return f'<div class="card"><div class="t" style="font-weight:500">{esc(p.get("title"))}</div><div class="t muted">{esc(p.get("text"))}</div></div>'

    def chips(self, labels: list[Any], selected: Any) -> str:
        spans = "".join(f'<span class="{"on" if i == selected else ""}">{esc(label)}</span>' for i, label in enumerate(labels))
        return f'<div class="chips">{spans}</div>'

    def p_chips(self, p):
        options = p.get("options") or []
        chosen = p.get("selected")
        chosen = chosen if isinstance(chosen, int) else next((i for i, o in enumerate(options) if isinstance(o, dict) and o.get("selected")), -1)
        return self.chips([o.get("label") if isinstance(o, dict) else o for o in options], chosen)

    p_tabs = p_chips

    def p_choice(self, p):
        return f'<div class="t muted">{esc(p.get("label"))}</div>' + self.chips(p.get("options") or [], p.get("selected"))

    def p_tags(self, p):
        picked = p.get("picked") or []
        spans = "".join(f'<span class="{"on" if o in picked else ""}">{esc(o)}</span>' for o in p.get("options") or [])
        return f'<div class="chips">{spans}</div>'

    def p_scale(self, p):
        return self.chips(p.get("labels") or [], -1)

    def p_bars(self, p):
        values = [number(v) for v in p.get("values") or []]
        labels = p.get("labels") or []
        top = max([number(p.get("max")), number(p.get("goal")), *values, 1.0])
        goal = f'<div class="goal" style="bottom:{number(p.get("goal")) / top * 100:.0f}%"></div>' if p.get("goal") else ""
        hi = p.get("highlight")
        cols = "".join(
            f'<div><b class="{"hi" if i == hi else ""}" style="height:{v / top * 92:.0f}%"></b><small>{esc(labels[i] if i < len(labels) else "")}</small></div>' for i, v in enumerate(values)
        )
        label = f'<div class="t muted">{esc(p.get("label"))}</div>' if p.get("label") else ""
        return f'{label}<div class="bars">{goal}{cols}</div>'

    def p_line(self, p):
        values = [number(v) for v in p.get("values") or []] or [0.0]
        lo, hi = min(values), max(values)
        span = (hi - lo) or 1.0
        step = 300 / max(1, len(values) - 1)
        points = " ".join(f"{i * step:.1f},{90 - (v - lo) / span * 80:.1f}" for i, v in enumerate(values))
        label = f'<div class="t muted">{esc(p.get("label"))}</div>' if p.get("label") else ""
        return f'{label}<svg viewBox="0 0 300 100" style="width:100%;height:100px"><polyline points="{points}" fill="none" stroke="var(--data)" stroke-width="3" stroke-linecap="round"/></svg>'

    def p_ring(self, p):
        share = max(0.0, min(1.0, number(p.get("value"))))
        c = 2 * math.pi * 50
        sub = f'<div class="t muted">{esc(p.get("sub"))}</div>' if p.get("sub") else ""
        return (
            f'<div class="ring"><svg viewBox="0 0 120 120"><circle cx="60" cy="60" r="50" fill="none" stroke="var(--raised)" stroke-width="12"/>'
            f'<circle cx="60" cy="60" r="50" fill="none" stroke="var(--data)" stroke-width="12" stroke-linecap="round" stroke-dasharray="{c * share:.1f} {c:.1f}" transform="rotate(-90 60 60)"/></svg>'
            f'<div><div class="stat"><div class="v">{esc(p.get("label"))}</div></div>{sub}</div></div>'
        )

    def p_calendar(self, p):
        values = p.get("values") or []
        first = int(number(p.get("first")))
        days = "".join("<span></span>" for _ in range(first))
        for i, v in enumerate(values):
            tone = f"background: color-mix(in oklab, var(--data) {number(v) * 100:.0f}%, var(--raised))" if number(v) else ""
            days += f'<span style="{tone}">{i + 1}</span>'
        label = f'<div class="t muted">{esc(p.get("label"))}</div>' if p.get("label") else ""
        heads = "".join(f"<span style='background:none'>{esc(w)}</span>" for w in p.get("weekdays") or [])
        return f'{label}<div class="cal">{heads}{days}</div>'

    def p_checklist(self, p):
        rows = "".join(f'<div class="check{" done" if isinstance(i, dict) and i.get("done") else ""}"><i></i><span>{esc(i.get("text") if isinstance(i, dict) else i)}</span></div>' for i in p.get("items") or [])
        return f'<div class="col" style="gap:0">{rows}</div>'

    def p_form(self, p):
        out = []
        for f in p.get("fields") or []:
            if not isinstance(f, dict):
                continue
            value = f.get("value") if f.get("kind") != "switch" else ("on" if f.get("on") else "off")
            out.append(f'<div class="field"><div class="l">{esc(f.get("label"))}</div><div class="t">{esc(value)} {esc(f.get("unit") or "")}</div></div>')
        return f'<div class="col" style="gap:8px">{"".join(out)}</div>'

    def p_hero(self, p):
        return f'<div class="hero"><div class="ti">{esc(p.get("title"))}</div><div class="t muted">{esc(p.get("text"))}</div></div>'

    def p_table(self, p):
        head = "".join(f"<th>{esc(c)}</th>" for c in p.get("columns") or [])
        rows = "".join("<tr>" + "".join(f"<td>{esc(c)}</td>" for c in r) + "</tr>" for r in p.get("rows") or [] if isinstance(r, list))
        return f"<table><tr>{head}</tr>{rows}</table>"

    def p_compare(self, p):
        rows = [[r.get("label"), *(r.get("values") or [])] for r in p.get("rows") or [] if isinstance(r, dict)]
        return self.p_table({"columns": ["", *(p.get("columns") or [])], "rows": rows})

    def p_note(self, p):
        lines = "".join(f'<div class="t">{esc(line.get("text") if isinstance(line, dict) else line)}</div>' for line in p.get("lines") or [])
        return f'<div class="card"><div class="h2">{esc(p.get("title"))}</div>{lines}</div>'

    def p_carousel(self, p):
        items = "".join(f'<div>{self.picture(i, "cimg") or ""}<div class="t">{esc(i.get("title"))}</div><div class="t muted">{esc(i.get("text"))}</div></div>' for i in p.get("items") or [] if isinstance(i, dict))
        return f'<div class="carousel">{items}</div>'

    def p_photo(self, p):
        # A named photo is one of the app's own files, not drawn here: a labelled tone stands for it.
        picture = self.picture(p, "pimg") or f'<div class="photo">{esc(p.get("name"))}</div>'
        caption = f'<div class="t">{esc(p.get("title"))}</div>' if p.get("title") else ""
        return f'<div class="col" style="gap:6px">{picture}{caption}</div>'

    def p_shortcut(self, p):
        return self.p_row({"title": p.get("app"), "text": p.get("text")})

    def p_sandbox(self, p):
        self.parts += 1
        return self.part(p, self.parts)


def screen_body(tree: dict[str, Any] | None, state: dict[str, Any], part: Callable[[dict[str, Any], int], str], found: dict[str, str | None] | None = None) -> tuple[str, PieceRenderer, dict[str, Any] | None]:
    """The screen's HTML, the renderer (what it approximated), and the full-screen part when the screen is one."""
    renderer = PieceRenderer(part, found)
    if not tree:
        return "", renderer, None
    evaluated = Evaluator(state).value(tree)
    kids = (evaluated.get("props") or {}).get("children") or []
    kids = [k for k in (kids if isinstance(kids, list) else [kids]) if isinstance(k, dict)]
    full = next((k for k in kids if k.get("typeName") == "Sandbox" and (k.get("props") or {}).get("layout") == "full"), None)
    if full is not None:
        return "", renderer, full["props"]
    return renderer.piece(evaluated), renderer, None


def widget_body(tree: dict[str, Any] | None, state: dict[str, Any]) -> list[dict[str, Any]]:
    """What a widget's program means, as the phone's widget templates read it (references/widgets.md): the key figure,
    the one line, a second figure, the week, the next items, one button and an icon, each with how much it matters."""
    if not tree:
        return []
    evaluated = Evaluator(state).value(tree)
    flat: list[dict[str, Any]] = []

    def walk(node: Any) -> None:
        if isinstance(node, list):
            for n in node:
                walk(n)
        elif isinstance(node, dict) and node.get("type") == "element":
            name = node.get("typeName")
            if name in ("Reply", "Group", "Card"):
                walk((node.get("props") or {}).get("children"))
            else:
                flat.append(node)

    walk(evaluated)
    out: list[dict[str, Any]] = []
    key = next((n for n in flat if n["typeName"] in ("Ring", "Stat", "Metric", "Progress")), None)
    if key is not None:
        out.append({"role": "key", "piece": key["typeName"], "props": key["props"], "rank": 0})
    text = next((n for n in flat if n["typeName"] == "Text"), None)
    if text is not None:
        out.append({"role": "line", "piece": "Text", "props": text["props"], "rank": 2})
    second = next((n for n in flat if n["typeName"] == "Stat" and n is not key), None)
    if second is not None:
        out.append({"role": "second", "piece": "Stat", "props": second["props"], "rank": 3})
    week = next((n for n in flat if n["typeName"] in ("Bars", "Line")), None)
    if week is not None:
        out.append({"role": "week", "piece": week["typeName"], "props": week["props"], "rank": 4})
    items = next((n for n in flat if n["typeName"] == "Checklist"), None)
    if items is not None:
        out.append({"role": "items", "piece": "Checklist", "props": items["props"], "rank": 3})
    button = next((n for n in flat if n["typeName"] == "Button"), None)
    if button is not None:
        out.append({"role": "button", "piece": "Button", "props": button["props"], "rank": 5})
    hero = next((n for n in flat if n["typeName"] == "Hero"), None)
    if hero is not None:
        out.append({"role": "icon", "piece": "Hero", "props": hero["props"], "rank": 1})
    return out
