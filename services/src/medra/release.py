"""The Android app's latest build, which the backend serves so a phone can update itself without a cable.

Two files sit in a folder the deployment writes to: the APK and a small JSON file with its version (`version_code`,
`version_name`, optional `notes`). The size and the SHA-256 are worked out from the APK itself, so they always match what
is sent, and are remembered until the file changes.
"""

import hashlib
import json
from dataclasses import dataclass
from pathlib import Path


class ReleaseMissing(Exception):
    """There is no build to offer: no APK, no version file, or a version file that cannot be read."""


@dataclass(frozen=True)
class Release:
    version_code: int
    version_name: str
    size: int
    sha256: str
    notes: str

    def as_json(self) -> dict[str, object]:
        return {
            "version_code": self.version_code,
            "version_name": self.version_name,
            "size": self.size,
            "sha256": self.sha256,
            "notes": self.notes,
        }


class Releases:
    def __init__(self, apk: Path, info: Path) -> None:
        self.apk = apk
        self.info = info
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
        return Release(code, name, stat.st_size, self._sha256((stat.st_mtime_ns, stat.st_size)), notes)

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
