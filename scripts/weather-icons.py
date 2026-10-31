#!/usr/bin/env python3
"""Writes the icons the Tiempo app draws into its two parts, from Iconify's API (docs/DECISIONS.md "Tiempo is an app of its
own, apart from Tu día").

- Meteocons by Bas Milius (MIT, https://github.com/basmilius/weather-icons): the colour weather icons of the sky now, the
  hours and the days. Their SMIL animation is kept; the parts take it out where a drawing should stand still.
- Phosphor fill (MIT, https://github.com/phosphor-icons/core): the clothes and the four cards' solid icons.
- MingCute coat-fill (Apache-2.0, https://github.com/Richard9394/MingCute): the jacket.
- Lucide (ISC, https://lucide.dev): the place's pin, add and remove.

Each icon becomes a `<symbol>` with its ids prefixed by its own name, so two icons never share a gradient, and an
animation that begins after another's end names the right one (Iconify renames the ids but not those references). The
symbols go between the `icons:start` and `icons:end` markers of each part. Run it again to update:
`python3 scripts/weather-icons.py`. It only downloads JSON and writes text.
"""

import json
import re
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
PARTS = ROOT / "services/apps/parts"
API = "https://api.iconify.design"

METEOCONS = [
    "clear-day-fill", "clear-night-fill", "partly-cloudy-day-fill", "partly-cloudy-night-fill", "cloudy-fill",
    "fog-day-fill", "fog-night-fill", "drizzle-fill", "rain-fill", "partly-cloudy-day-rain-fill",
    "partly-cloudy-night-rain-fill", "snow-fill", "thunderstorms-day-fill", "thunderstorms-night-fill",
]
SOLID = {"ph": ["t-shirt-fill", "hoodie-fill", "drop-fill", "drop-half-fill", "wind-fill", "sun-fill"], "mingcute": ["coat-fill"]}
LINE = {"lucide": ["map-pin", "plus", "x", "clock"]}

# Each set's mark before its icons' names: w-clear-day-fill, p-t-shirt-fill, c-coat-fill, l-map-pin.
MARKS = {"meteocons": "w", "ph": "p", "mingcute": "c", "lucide": "l"}

# Which part gets which sets: the widget draws only the sky.
WANTS = {"weather-app.html": ("meteocons", "ph", "mingcute", "lucide"), "weather-widget.html": ("meteocons", "lucide")}
LICENSES = {
    "meteocons": "Meteocons by Bas Milius, MIT",
    "ph": "Phosphor Icons (fill), MIT",
    "mingcute": "MingCute coat-fill, Apache-2.0",
    "lucide": "Lucide, ISC",
}


def fetch(prefix: str, names: list[str]) -> dict:
    request = urllib.request.Request(f"{API}/{prefix}.json?icons={','.join(names)}", headers={"User-Agent": "medra-weather-icons"})
    with urllib.request.urlopen(request, timeout=30) as reply:
        data = json.load(reply)
    missing = data.get("not_found") or []
    if missing:
        raise SystemExit(f"{prefix} has no {', '.join(missing)}")
    return data


def symbol(prefix: str, name: str, body: str, width: int, height: int) -> str:
    own = f"{MARKS[prefix]}-{name}"
    ids = re.findall(r'id="([^"]+)"', body)
    for old in ids:
        body = re.sub(rf'(["#(;\s]){re.escape(old)}([").;\s])', rf"\g<1>{own}-{old}\g<2>", body)

    # An animation that begins again after its own end ("x1.end"): Iconify renamed its id but not the reference.
    def again(match: re.Match[str]) -> str:
        element = match.group(0)
        found = re.search(r'id="([^"]+)"', element)
        return re.sub(r"\b[xy]\d+\.end", f"{found.group(1)}.end", element) if found else element

    body = re.sub(r"<animate(?:Transform)?\b[^>]*>", again, body)
    return f'<symbol id="{own}" viewBox="0 0 {width} {height}">{body}</symbol>'


def sprite(prefixes: tuple[str, ...]) -> str:
    sets = {"meteocons": METEOCONS, **SOLID, **LINE}
    lines = [f"<!-- Icons from Iconify, written by scripts/weather-icons.py: {'; '.join(LICENSES[p] for p in prefixes)}. -->"]
    for prefix in prefixes:
        data = fetch(prefix, sets[prefix])
        for name in sets[prefix]:
            icon = data["icons"][name]
            lines.append(symbol(prefix, name, icon["body"], icon.get("width", data.get("width", 24)), icon.get("height", data.get("height", 24))))
    return '<svg id="sprite" width="0" height="0" style="position:absolute" aria-hidden="true"><defs>\n' + "\n".join(lines) + "\n</defs></svg>"


def main() -> None:
    for part, prefixes in WANTS.items():
        path = PARTS / part
        text = path.read_text(encoding="utf-8")
        start, end = "<!-- icons:start -->", "<!-- icons:end -->"
        if start not in text or end not in text:
            raise SystemExit(f"{part} has no icons:start and icons:end markers")
        head, rest = text.split(start, 1)
        _, tail = rest.split(end, 1)
        path.write_text(f"{head}{start}\n{sprite(prefixes)}\n{end}{tail}", encoding="utf-8")
        print(f"{part}: {len(path.read_text(encoding='utf-8'))} characters")


if __name__ == "__main__":
    main()
