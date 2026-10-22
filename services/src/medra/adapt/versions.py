"""The history of each piece the system may change: an agent's instructions and skills, a skill's text.

A subject is `agent:<id>` or `skill:<name>`. Its file keeps every version, oldest first, each with its content, when, by
whom, why and the change it came from. Going back to an earlier version adds a new one with that content, so nothing in the
history is ever lost. The last version is what counts.
"""

import json
import re
from datetime import datetime
from pathlib import Path
from typing import Any

SUBJECT = re.compile(r"^(agent|skill):[a-z0-9][a-z0-9_-]{0,63}$")


class VersionError(Exception):
    """A subject or a version that does not exist. The message is safe to show."""


class Versions:
    def __init__(self, folder: Path):
        self.folder = folder

    def _file(self, subject: str) -> Path:
        if not SUBJECT.match(subject):
            raise VersionError(f"there is no piece called {subject}")
        return self.folder / (subject.replace(":", ".", 1) + ".json")

    def history(self, subject: str) -> list[dict[str, Any]]:
        try:
            found = json.loads(self._file(subject).read_text())
        except (OSError, json.JSONDecodeError):
            return []
        return [v for v in found if isinstance(v, dict)] if isinstance(found, list) else []

    def current(self, subject: str) -> dict[str, Any] | None:
        """The content that counts now, or None when the piece was never changed this way."""
        found = self.history(subject)
        return found[-1]["content"] if found else None

    def push(self, subject: str, content: dict[str, Any], by: str, why: str = "", change: str | None = None, note: str = "applied", original: dict[str, Any] | None = None) -> dict[str, Any]:
        """Adds a version and gives it back as read from disk. [original] is the content before the first change, kept as
        version 0 so the piece can always go back to how it was."""
        found = self.history(subject)
        now = datetime.now().astimezone().isoformat(timespec="seconds")
        if not found and original is not None:
            found.append({"version": 0, "content": original, "at": now, "by": "medra", "why": "", "change": None, "note": "original"})
        found.append({"version": len(found), "content": content, "at": now, "by": by, "why": why, "change": change, "note": note})
        file = self._file(subject)
        file.parent.mkdir(parents=True, exist_ok=True)
        temporary = file.with_suffix(".tmp")
        temporary.write_text(json.dumps(found, indent=2, ensure_ascii=False) + "\n")
        temporary.replace(file)
        return self.history(subject)[-1]

    def version(self, subject: str, number: int) -> dict[str, Any]:
        found = self.history(subject)
        if not 0 <= number < len(found):
            raise VersionError(f"{subject} has no version {number}")
        return found[number]
