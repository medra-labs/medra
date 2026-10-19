"""What the builder is held to beyond the walls: an app designed for what it is, not the same skeleton every time.

The model that builds apps cannot see pictures, so these are measured from the program, and each is one function that
every way of making an app goes through:

- `template_fits`: a template is a base only for the kinds of app it says it fits. A character guide does not start
  from the checklist template, whatever the model picks.
- `fingerprint` and `generic_faults`: a screen's structure as a sequence of piece kinds and part layouts, compared with
  the skeletons that read as generic (`app_generic_skeletons`) and with the person's other apps. Too close is a fault.
- `picture_faults`: an image slot with no picture is a fault. A part's `<img>` needs a source or a `data-find` the bridge
  fills (`medra.image`); stand-in hosts are refused; a catalogue piece's `find` must find something (`find_faults`).
"""

import re
from difflib import SequenceMatcher
from typing import Any

from medra.apps.template import AppTemplate
from medra.maker.pieces import Evaluator, signatures

# Pieces that only hold others: the structure is what they hold.
CONTAINERS = {"Reply", "Group", "Card", "Detail"}

# What a free-form part does, read from its HTML, CSS and JS: two parts with the same layout and the same ways of
# moving read as the same design.
FEATURES = {
    "snap": re.compile(r"scroll-snap", re.I),
    "grid": re.compile(r"display\s*:\s*grid|grid-template", re.I),
    "canvas": re.compile(r"<canvas|getContext\(", re.I),
    "svg": re.compile(r"<svg|createElementNS", re.I),
    "picture": re.compile(r"<img|data-find|medra\.image|createElement\(\s*['\"]img", re.I),
    "drag": re.compile(r"touchstart|touchmove|pointermove|pointerdown|swipe", re.I),
    "motion": re.compile(r"@keyframes|requestAnimationFrame|\.animate\(|transition\s*:", re.I),
    "input": re.compile(r"<input|<textarea|<select|contenteditable", re.I),
    "sound": re.compile(r"AudioContext|medra\.bell", re.I),
    "timer": re.compile(r"setInterval", re.I),
}

IMG = re.compile(r"<img\b([^>]*)>", re.I)
ATTR = re.compile(r"""([\w-]+)\s*=\s*("[^"]*"|'[^']*'|[^\s>]+)""")


def template_fits(template: AppTemplate, kind: str | None) -> bool:
    """Whether [template] is a base for an app of [kind]. With no kind named (no planner), any template may start it."""
    if not kind:
        return True
    return "*" in template.fits or kind in template.fits


def fitting(templates: dict[str, AppTemplate], kind: str | None) -> list[str]:
    return [t.id for t in templates.values() if template_fits(t, kind)]


def part_token(props: dict[str, Any]) -> str:
    html = str(props.get("html") or "")
    found = [name for name, pattern in FEATURES.items() if pattern.search(html)]
    return f"Sandbox:{props.get('layout') or 'box'}[{'+'.join(found)}]"


def fingerprint(tree: Any) -> list[str]:
    """The screen's structure: the kinds of its pieces in order, containers left out, a run of the same kind counted
    once, and each free-form part as its layout and what it does. Taken from the program, not the data, so a list over
    entries counts as one row even while there are none."""
    out: list[str] = []
    ev = Evaluator({})

    def emit(token: str) -> None:
        if not out or out[-1] != token:
            out.append(token)

    def walk(node: Any) -> None:
        if isinstance(node, list):
            for n in node:
                walk(n)
            return
        if not isinstance(node, dict):
            return
        if node.get("type") == "element":
            name = node.get("typeName") or ""
            props = node.get("props") or {}
            if name == "Sandbox":
                emit(part_token({k: ev.value(v) for k, v in props.items() if k in ("html", "layout")}))
                return
            if name not in CONTAINERS:
                emit(name)
            for value in props.values():
                walk(value)
            return
        if node.get("k") == "Comp":
            name, args = node.get("name"), node.get("args") or []
            if name == "Each" and len(args) >= 3:
                walk(args[2])
                return
            if name in signatures() and name not in CONTAINERS:
                emit(name)
            for a in args:
                walk(a)
            return
        for value in node.values():
            walk(value)

    walk(tree)
    return out


def similarity(a: list[str], b: list[str]) -> float:
    if not a or not b:
        return 0.0
    return SequenceMatcher(None, a, b, autojunk=False).ratio()


def generic_faults(mine: list[str], others: dict[str, list[str]], skeletons: list[list[str]], threshold: float) -> list[str]:
    """Faults when [mine] is too close to a generic skeleton or to another app of the person's ([others] by name)."""
    faults: list[str] = []
    if len(mine) < 2:
        return faults  # a screen that is one part, or one piece, is judged by its part's design, not by a skeleton
    closest = max(skeletons, key=lambda s: similarity(mine, s), default=None)
    if closest is not None and similarity(mine, closest) >= threshold:
        faults.append(
            f"design: the screen is the generic skeleton ({' > '.join(mine)}, {similarity(mine, closest):.0%} like {' > '.join(closest)}). "
            "Design it from the plan's design idea: make its main experience the one interaction the plan names, as a part of its own if no piece draws it, and keep pieces for the standard bits"
        )
    for name, theirs in others.items():
        if len(theirs) >= 2 and similarity(mine, theirs) >= threshold:
            faults.append(f"design: the screen has the same structure as the person's app {name} ({similarity(mine, theirs):.0%} alike). Give this app a design of its own")
    return faults


def picture_faults(parts: dict[str, str], placeholders: list[str]) -> list[str]:
    """Image slots in the parts' HTML that would show no picture: an <img> with no source and no data-find, an empty
    data-find, or a stand-in host."""
    faults: list[str] = []
    for name, html in parts.items():
        for match in IMG.finditer(html):
            attrs = {k.lower(): v.strip("\"'") for k, v in ATTR.findall(match.group(1))}
            src, find = attrs.get("src"), attrs.get("data-find")
            if "data-find" in attrs and not (find or "").strip():
                faults.append(f"pictures: part {name} has an <img> with an empty data-find; name what it shows (\"Kakashi Hatake anime\")")
            elif not (src or "").strip() and "data-find" not in attrs and ":src" not in attrs:
                faults.append(f"pictures: part {name} has an <img> with no picture; give it data-find=\"what it shows\" and the bridge fills it, or take the slot out")
            elif (src or "").strip() in ("#", "about:blank"):
                faults.append(f"pictures: part {name} has an <img> whose source is {src!r}; give it data-find or take the slot out")
        lowered = html.lower()
        for host in placeholders:
            if host.lower() in lowered:
                faults.append(f"pictures: part {name} uses stand-in pictures from {host}; use data-find with what each picture shows")
                break
    return faults


def finds_in(tree: Any) -> list[dict[str, str]]:
    """Every catalogue piece that names a picture to find (a Row, a Carousel item, a Photo), with what it is called.
    A find inside a list over entries is not known until the data is there, so it is left out."""
    out: list[dict[str, str]] = []
    ev = Evaluator({})

    def walk(node: Any, piece: str = "") -> None:
        if isinstance(node, list):
            for n in node:
                walk(n, piece)
            return
        if not isinstance(node, dict):
            return
        if node.get("type") == "element":
            name = node.get("typeName") or ""
            props = {k: ev.value(v) for k, v in (node.get("props") or {}).items()}
            if isinstance(props.get("find"), str) and props["find"].strip() and not props.get("image"):
                out.append({"piece": name, "title": str(props.get("title") or props.get("name") or ""), "find": props["find"].strip()})
            for item in props.get("items") or [] if name == "Carousel" else []:
                if isinstance(item, dict) and isinstance(item.get("find"), str) and item["find"].strip() and not item.get("image"):
                    out.append({"piece": "Carousel item", "title": str(item.get("title") or ""), "find": item["find"].strip()})
            for key, value in (node.get("props") or {}).items():
                if key != "items":
                    walk(value, name)
            return
        if node.get("k") == "Comp" and node.get("name") == "Each":
            return
        for value in node.values():
            walk(value, piece)

    walk(tree)
    return out


def find_faults(finds: list[dict[str, str]], found: dict[str, Any]) -> list[str]:
    """The pieces whose find found nothing: on the phone each would be an empty grey square."""
    return [
        f"pictures: {f['piece']} {f['title']!r} names find {f['find']!r}, which finds no picture, so it would show an empty square; "
        "name the thing more plainly (its full name and what it is), or drop the picture"
        for f in finds
        if not found.get(f["find"])
    ]
