"""One way to write a file that a stop can cut halfway (a deploy, a crash, the power): to a temporary file in the same
folder, flushed to disk, then renamed over the old one. A reader, or the next start, sees the old file or the new one,
never half of either."""

import os
import tempfile
from pathlib import Path


def append_line(path: Path, line: str) -> None:
    """Adds one line to a JSON Lines file. A line a stop cut halfway is left as it is (readers skip it), and the new line
    starts on a line of its own, so the cut never takes the next one with it."""
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("ab") as out:
        if out.tell() > 0:
            with path.open("rb") as tail:
                tail.seek(-1, os.SEEK_END)
                if tail.read(1) != b"\n":
                    out.write(b"\n")
        out.write(line.encode("utf-8") + b"\n")
        out.flush()


def write_atomic(path: Path, data: str | bytes, mode: int | None = None) -> None:
    """Writes [data] to [path] whole or not at all. [mode] sets the file's permissions (0o600 for a secret)."""
    path.parent.mkdir(parents=True, exist_ok=True)
    fd, name = tempfile.mkstemp(dir=path.parent, prefix=f".{path.name}-", suffix=".tmp")
    try:
        with os.fdopen(fd, "wb") as out:
            out.write(data.encode("utf-8") if isinstance(data, str) else data)
            out.flush()
            os.fsync(out.fileno())
        if mode is not None:
            os.chmod(name, mode)
        os.replace(name, path)
    except BaseException:
        Path(name).unlink(missing_ok=True)
        raise
