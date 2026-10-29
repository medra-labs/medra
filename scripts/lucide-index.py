#!/usr/bin/env python3
"""Builds Medra's Lucide indexes from one Lucide release on npm.

- services/src/medra/apps/lucide.json: every icon's name and tags, and the old names that still mean an icon (aliases),
  so the app maker can search the whole set by meaning.
- packages/contract/src/lucide.ts: every icon name and alias, which the pieces' icon contract accepts.
- apps/android/app/src/main/assets/lucide/icons.json: every icon's drawing as SVG path strings on Lucide's 24-unit grid
  (a filled shape starts with "!"), and the same aliases, so the phone draws any icon the server names.
- services/src/medra/apps/lucide-paths.json: the same drawings, for the server's own free-HTML parts that draw an icon
  the settings name (Tu día's weather, apps/day_weather.py).

All three come from the same release, so the server and the reader only ever take icons the phone can draw. Run it again with another
version to update: `python3 scripts/lucide-index.py 1.61.0`. It only downloads and reads JSON and text; nothing from the
packages is run.
"""

import io
import json
import re
import sys
import tarfile
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SERVER = ROOT / "services/src/medra/apps/lucide.json"
PHONE = ROOT / "apps/android/app/src/main/assets/lucide"
CONTRACT = ROOT / "packages/contract/src/lucide.ts"
SERVER_PATHS = ROOT / "services/src/medra/apps/lucide-paths.json"


def package(name: str, version: str) -> tarfile.TarFile:
    url = f"https://registry.npmjs.org/{name}/-/{name}-{version}.tgz"
    with urllib.request.urlopen(url, timeout=60) as reply:
        return tarfile.open(fileobj=io.BytesIO(reply.read()), mode="r:gz")


def member(tar: tarfile.TarFile, path: str) -> str:
    found = tar.extractfile(path)
    if found is None:
        raise SystemExit(f"{path} is not in the package")
    return found.read().decode("utf-8")


def kebab(pascal: str) -> str:
    """Lucide's PascalCase export name as its kebab-case icon name: AArrowDown is a-arrow-down, Building2 building-2."""
    s = re.sub(r"([A-Z])([A-Z][a-z])", r"\1-\2", pascal)
    s = re.sub(r"([a-z])([A-Z])", r"\1-\2", s)
    s = re.sub(r"([a-zA-Z])(\d)", r"\1-\2", s)
    s = re.sub(r"(\d)([A-Z])", r"\1-\2", s)
    return s.lower()


def num(value: str) -> float:
    return float(value)


def fmt(value: float) -> str:
    return f"{value:g}"


def shape_path(tag: str, attrs: dict[str, str]) -> str:
    """One SVG element of an icon as a path string, so the phone needs to know only paths."""
    if tag == "path":
        return attrs["d"]
    if tag == "circle":
        cx, cy, r = num(attrs["cx"]), num(attrs["cy"]), num(attrs["r"])
        return f"M{fmt(cx - r)} {fmt(cy)}a{fmt(r)} {fmt(r)} 0 1 0 {fmt(2 * r)} 0a{fmt(r)} {fmt(r)} 0 1 0 {fmt(-2 * r)} 0"
    if tag == "ellipse":
        cx, cy, rx, ry = num(attrs["cx"]), num(attrs["cy"]), num(attrs["rx"]), num(attrs["ry"])
        return f"M{fmt(cx - rx)} {fmt(cy)}a{fmt(rx)} {fmt(ry)} 0 1 0 {fmt(2 * rx)} 0a{fmt(rx)} {fmt(ry)} 0 1 0 {fmt(-2 * rx)} 0"
    if tag == "line":
        return f"M{attrs['x1']} {attrs['y1']}L{attrs['x2']} {attrs['y2']}"
    if tag in ("polyline", "polygon"):
        points = [p for p in re.split(r"[\s,]+", attrs["points"].strip()) if p]
        pairs = [f"{points[i]} {points[i + 1]}" for i in range(0, len(points) - 1, 2)]
        return "M" + "L".join(pairs) + ("Z" if tag == "polygon" else "")
    if tag == "rect":
        x, y, w, h = num(attrs.get("x", "0")), num(attrs.get("y", "0")), num(attrs["width"]), num(attrs["height"])
        rx = num(attrs.get("rx", attrs.get("ry", "0")))
        ry = num(attrs.get("ry", attrs.get("rx", "0")))
        rx, ry = min(rx, w / 2), min(ry, h / 2)
        if rx == 0 or ry == 0:
            return f"M{fmt(x)} {fmt(y)}h{fmt(w)}v{fmt(h)}h{fmt(-w)}Z"
        return (
            f"M{fmt(x + rx)} {fmt(y)}h{fmt(w - 2 * rx)}a{fmt(rx)} {fmt(ry)} 0 0 1 {fmt(rx)} {fmt(ry)}v{fmt(h - 2 * ry)}"
            f"a{fmt(rx)} {fmt(ry)} 0 0 1 {fmt(-rx)} {fmt(ry)}h{fmt(-(w - 2 * rx))}a{fmt(rx)} {fmt(ry)} 0 0 1 {fmt(-rx)} {fmt(-ry)}"
            f"v{fmt(-(h - 2 * ry))}a{fmt(rx)} {fmt(ry)} 0 0 1 {fmt(rx)} {fmt(-ry)}Z"
        )
    raise SystemExit(f"an icon uses <{tag}>, which this script does not know")


def main(version: str) -> None:
    static = package("lucide-static", version)
    nodes: dict[str, list] = json.loads(member(static, "package/icon-nodes.json"))
    tags: dict[str, list[str]] = json.loads(member(static, "package/tags.json"))
    licence = member(static, "package/LICENSE")
    exports = member(package("lucide", version), "package/dist/esm/iconsAndAliases.mjs")

    aliases: dict[str, str] = {}
    misses = 0
    for line in exports.splitlines():
        found = re.match(r"export \{ (.*) \} from '\./icons/([a-z0-9-]+)\.mjs';", line)
        if not found:
            continue
        target = found.group(2)
        names = re.findall(r"default as (\w+)", found.group(1))
        canonical = [n for n in names if kebab(n) == target]
        misses += not canonical
        for n in names:
            old = kebab(n)
            if old != target and old not in nodes:
                aliases[old] = target
    if misses:
        print(f"{misses} icons whose export name does not turn into their file name", file=sys.stderr)

    SERVER.write_text(
        json.dumps({"version": version, "icons": {n: tags.get(n, []) for n in sorted(nodes)}, "aliases": dict(sorted(aliases.items()))}, ensure_ascii=False, separators=(",", ":")) + "\n"
    )
    drawn = {}
    for name in sorted(nodes):
        drawn[name] = [("!" if attrs.get("fill") not in (None, "none") else "") + shape_path(tag, attrs) for tag, attrs in nodes[name]]
    PHONE.mkdir(parents=True, exist_ok=True)
    drawings = json.dumps({"version": version, "icons": drawn, "aliases": dict(sorted(aliases.items()))}, separators=(",", ":")) + "\n"
    (PHONE / "icons.json").write_text(drawings)
    SERVER_PATHS.write_text(drawings)
    (PHONE / "LICENSE").write_text(licence)
    CONTRACT.write_text(
        "// Written by scripts/lucide-index.py from Lucide " + version + ": every icon name, and the old names that still mean one.\n"
        "// The server's index and the phone's drawings come from the same release.\n"
        "export const LUCIDE_VERSION = " + json.dumps(version) + ";\n"
        "export const LUCIDE_ICONS: readonly string[] = " + json.dumps(sorted(nodes)) + ";\n"
        "export const LUCIDE_ALIASES: Readonly<Record<string, string>> = " + json.dumps(dict(sorted(aliases.items()))) + ";\n"
    )
    print(f"Lucide {version}: {len(nodes)} icons, {len(aliases)} aliases")


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else "1.61.0")
