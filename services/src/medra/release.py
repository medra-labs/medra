"""The Android app's latest build, which the backend serves so a phone can update itself without a cable.

Two files sit in a folder the deployment writes to: the APK and a small JSON file with its version (`version_code`,
`version_name`, optional `notes` and optional `whats_new`). The size and the SHA-256 are worked out from the APK itself,
so they always match what is sent, and are remembered until the file changes.

`whats_new` is what the release brings, as the phone shows it: a `title`, `items` (each an `icon`, a Lucide name, and a
`text`) and `images` (file names in the notes folder, served at `/app/notes/<name>`). Anything else in it is left out, and
an image that is not there is not offered.
"""

import hashlib
import json
import re
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

# A picture of the release notes: a plain file name with a picture's extension, nothing that leaves the folder.
IMAGE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._-]{0,99}\.(png|jpg|jpeg|webp)$")
ICON = re.compile(r"^[a-z0-9-]{1,40}$")


class ReleaseMissing(Exception):
    """There is no build to offer: no APK, no version file, or a version file that cannot be read."""


@dataclass(frozen=True)
class Release:
    version_code: int
    version_name: str
    size: int
    sha256: str
    notes: str
    whats_new: dict[str, Any] | None = field(default=None)

    def as_json(self) -> dict[str, object]:
        out: dict[str, object] = {
            "version_code": self.version_code,
            "version_name": self.version_name,
            "size": self.size,
            "sha256": self.sha256,
            "notes": self.notes,
        }
        if self.whats_new:
            out["whats_new"] = self.whats_new
        return out


def text(value: Any, limit: int) -> str:
    return " ".join(value.split())[:limit] if isinstance(value, str) else ""


def whats_new(raw: Any, folder: Path, max_items: int = 8) -> dict[str, Any] | None:
    """The release notes as the phone gets them, or None when there are none worth showing."""
    if not isinstance(raw, dict):
        return None
    items = []
    for item in raw.get("items") or []:
        if not isinstance(item, dict) or not text(item.get("text"), 300):
            continue
        icon = item.get("icon")
        items.append({"icon": icon if isinstance(icon, str) and ICON.match(icon) else "sparkles", "text": text(item.get("text"), 300)})
    images = [
        f"/app/notes/{name}"
        for name in raw.get("images") or []
        if isinstance(name, str) and IMAGE.match(name) and (folder / name).is_file()
    ]
    title = text(raw.get("title"), 120)
    if not title and not items:
        return None
    return {"title": title, "items": items[:max_items], "images": images}


def notes_image(folder: Path, name: str) -> Path | None:
    """A picture of the release notes by its name, or None for a name that is not one or a file that is not there."""
    if not IMAGE.match(name):
        return None
    path = folder / name
    return path if path.is_file() and path.resolve().parent == folder.resolve() else None


class Releases:
    def __init__(self, apk: Path, info: Path, notes: Path | None = None, max_items: int = 8) -> None:
        self.apk = apk
        self.info = info
        self.notes = notes or apk.parent / "notes"
        self.max_items = max_items
        self._digest: tuple[tuple[int, int], str] | None = None

    def latest(self) -> Release:
        if not self.apk.is_file() or not self.info.is_file():
            raise ReleaseMissing("there is no build to offer")
        try:
            raw = json.loads(self.info.read_text())
            code = int(raw["version_code"])
            name = str(raw.get("version_name") or code)
            notes = str(raw.get("notes") or "")
        except (ValueError, KeyError, TypeError) as error:
            raise ReleaseMissing("the version file cannot be read") from error
        stat = self.apk.stat()
        return Release(code, name, stat.st_size, self._sha256((stat.st_mtime_ns, stat.st_size)), notes, whats_new(raw.get("whats_new"), self.notes, self.max_items))

    def _sha256(self, key: tuple[int, int]) -> str:
        if self._digest is not None and self._digest[0] == key:
            return self._digest[1]
        digest = hashlib.sha256()
        with self.apk.open("rb") as f:
            for block in iter(lambda: f.read(1 << 20), b""):
                digest.update(block)
        value = digest.hexdigest()
        self._digest = (key, value)
        return value
