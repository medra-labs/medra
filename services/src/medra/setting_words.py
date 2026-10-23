"""The words the phone's Avanzado shows for each server setting, in the person's language.

A setting's name and its description in settings.py are English, for whoever edits medra.toml. The person reads them on
the phone in their own language: each language has a catalog in `words/settings.<code>.json`, with a title and a
description per setting. A setting the catalog lacks keeps its English description and no title (the phone then shows
its name in words); tests/test_person_words.py fails when one is missing, so none reaches the person in English.
"""

import json
from functools import cache
from pathlib import Path
from typing import Any

from medra.tools.registry import language_code

FOLDER = Path(__file__).parent / "words"


@cache
def catalog(code: str) -> dict[str, dict[str, str]]:
    """The settings catalog of one language, by setting name. Empty for English (settings.py has its words) and for a
    language with no catalog."""
    if not code or code == "en" or not code.isalpha():
        return {}
    path = FOLDER / f"settings.{code}.json"
    try:
        data = json.loads(path.read_text())
    except (OSError, ValueError):
        return {}
    return data if isinstance(data, dict) else {}


def setting_words(row: dict[str, Any], language: str | None) -> dict[str, Any]:
    """[row] with its title and description in [language], where the catalog has them."""
    words = catalog(language_code(language)).get(row["name"])
    if not isinstance(words, dict):
        return row
    out = dict(row)
    if words.get("title"):
        out["title"] = words["title"]
    if "description" in words and (words["description"] or not row.get("description")):
        out["description"] = words["description"]
    return out


@cache
def skill_catalog(code: str) -> dict[str, dict[str, str]]:
    """The words of the skills that ship with Medra in one language (`words/skills.<code>.json`), by skill name: the
    title the phone shows and what it does. English has a catalog too, since a skill's name is not a title."""
    if not code or not code.isalpha():
        return {}
    try:
        data = json.loads((FOLDER / f"skills.{code}.json").read_text())
    except (OSError, ValueError):
        return {}
    return data if isinstance(data, dict) else {}


def shipped_skill_words(name: str, description: str, shipped: str | None, language: str | None) -> tuple[str | None, str]:
    """A skill's title and description as the person reads them in [language]. A skill that ships with Medra has words per
    language: its title always, and its description while it is still the shipped one ([shipped]); a description the
    person wrote is theirs and shown as they wrote it. Any other skill has no title (the phone makes one of its name)."""
    if shipped is None:
        return None, description
    words = skill_catalog(language_code(language)).get(name) or skill_catalog("en").get(name) or {}
    shown = words.get("description") if description.strip() == shipped.strip() and words.get("description") else description
    return words.get("title") or None, shown
