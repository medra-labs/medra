"""The language the person's phone last said it speaks, for what the server writes with nobody asking in a language (the
home's defaults, a step's line, the words of a list) when `language` is not set.

The phone says its language when it asks for the home, the notification sources or a turn; `heard` keeps it in
`heard_language_file`. Before this file, the morning summary kept the same language in its choice
(`morning.dir/choice.json`); while nothing was heard here yet, that one is read once and kept here.
"""

import json
from typing import Any

from medra.atomic import write_atomic
from medra.settings import Settings
from medra.tools.registry import language_code


def _read(path: Any) -> dict[str, Any]:
    try:
        found = json.loads(path.read_text())
    except (OSError, ValueError):
        return {}
    return found if isinstance(found, dict) else {}


class HeardLanguage:
    def __init__(self, settings: Settings):
        self.settings = settings
        self.file = settings.heard_language_file

    def last(self) -> str | None:
        """The language code the phone last said, or None when no phone said one yet."""
        kept = _read(self.file).get("language")
        if isinstance(kept, str) and kept:
            return kept
        older = language_code(str(_read(self.settings.morning.dir / "choice.json").get("language") or ""))
        if older:
            self.heard(older)
            return older
        return None

    def heard(self, language: str | None) -> None:
        """A phone that speaks [language] asked: what is written for it next is in it."""
        code = language_code(language)
        if code and _read(self.file).get("language") != code:
            write_atomic(self.file, json.dumps({"language": code}, ensure_ascii=False) + "\n")

    def of(self, asked: str | None = None) -> str | None:
        """The language to write in: [asked], else `language`, else the one the phone last said."""
        return asked or self.settings.language or self.last()
