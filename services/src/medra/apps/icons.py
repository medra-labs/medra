"""The icons an app can have: every icon of the Lucide release the phone draws, searched by meaning.

`lucide.json` beside this file is written by `scripts/lucide-index.py` from the same Lucide release as the phone's
`assets/lucide/icons.json`, so a name found here is one the phone can draw. Each icon has its tags (droplet: water, wet,
liquid...), and old names that still mean an icon (smile is face-slightly-smiling) are kept as aliases.
"""

import json
import re
import unicodedata
from functools import lru_cache
from pathlib import Path
from typing import Any

INDEX = Path(__file__).with_name("lucide.json")


@lru_cache(maxsize=1)
def index() -> dict[str, Any]:
    return json.loads(INDEX.read_text(encoding="utf-8"))


def canonical(name: Any) -> str | None:
    """The icon's name as the set has it ("smile" is "face-slightly-smiling"), or None when there is no such icon."""
    wanted = str(name or "").strip().lower()
    found = index()
    if wanted in found["icons"]:
        return wanted
    alias = found["aliases"].get(wanted)
    return alias if alias in found["icons"] else None


def _words(text: str) -> list[str]:
    plain = unicodedata.normalize("NFKD", text.lower())
    plain = "".join(c for c in plain if not unicodedata.combining(c))
    return [w for w in re.split(r"[^a-z0-9]+", plain) if w]


def search(query: str, limit: int) -> list[dict[str, Any]]:
    """The icons that fit [query] best, by name and tags: a word that is a whole word of the name counts most, then a whole
    tag, then the start of one. Words are matched in English, the set's language. Ties keep the shorter, plainer name."""
    wanted = _words(query)
    if not wanted or limit <= 0:
        return []
    scored: list[tuple[float, str]] = []
    for name, tags in index()["icons"].items():
        parts = name.split("-")
        tag_words = [w for t in tags for w in _words(t)]
        score = 0.0
        for w in wanted:
            if w in parts:
                score += 3
            elif w in tag_words or w in tags:
                score += 2
            elif any(p.startswith(w) for p in parts) or any(t.startswith(w) for t in tag_words):
                score += 1
        if score:
            scored.append((score - len(parts) * 0.01, name))
    scored.sort(key=lambda s: (-s[0], s[1]))
    return [{"name": n, "tags": index()["icons"][n][:6]} for _, n in scored[:limit]]


def near(name: Any, limit: int) -> list[str]:
    """Icons whose names share words with an unknown [name], to say in a refusal."""
    return [found["name"] for found in search(str(name or "").replace("-", " "), limit)]


PATHS = Path(__file__).with_name("lucide-paths.json")


@lru_cache(maxsize=1)
def drawings() -> dict[str, Any]:
    return json.loads(PATHS.read_text(encoding="utf-8"))


def paths(name: Any) -> list[str]:
    """An icon's drawing as SVG path strings on Lucide's 24-unit grid (a filled shape starts with "!"), for a free-HTML
    part that draws an icon the settings name; [] when there is no such icon. The same drawings as the phone's
    (lucide-paths.json, written by scripts/lucide-index.py with lucide.json)."""
    found = drawings()
    wanted = canonical(name)
    return list(found["icons"].get(wanted or "", []))
