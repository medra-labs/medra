"""The person's data as a whole: a copy of the data folder each night, everything as one archive for the person, and
deleting everything Medra knows about them (batch V9 of docs/plans/v1-and-phase-6.md).

Every place the server keeps something is a row of one table (`PLACES`), with its kind; what each kind of place goes
into is one rule (`does`): the nightly copy, the export, the deletion. A file belongs to the deepest place that holds it
(`owner`), so the notes' search inside the notes' folder stays a cache that rebuilds.

The copy is of the whole data folder, so a file no row names yet is still copied; only the places that rebuild by
themselves, the copies, `backup.exclude` and incognito conversations are left out. The server is not stopped for it: every file is written whole
or not at all (medra/atomic.py), so each file is read as one open file, at the size it had when it was opened, and a
line a stop cut halfway in a log is skipped by its readers as it would be after a crash. Two files written in the same
instant may come from either side of it.

tests/test_backup.py walks the table: every setting that names a folder of data has its row, each row is in the copy,
the export and the deletion as its kind says, and the server works, empty, after the deletion.
"""

import argparse
import asyncio
import fnmatch
import json
import logging
import os
import secrets
import shutil
import signal
import sys
import tarfile
import tempfile
import time
import zipfile
from collections.abc import Callable, Iterator
from dataclasses import dataclass
from datetime import datetime
from pathlib import Path
from typing import Any, Literal

from fastapi import Body, Depends, FastAPI, HTTPException
from fastapi.responses import FileResponse
from starlette.background import BackgroundTask

from medra.atomic import write_atomic
from medra.harness.runs import ID
from medra.incognito import MARK
from medra.schedule import latest_slot, missed
from medra.settings import Settings

log = logging.getLogger("medra")

Kind = Literal["person", "setup", "secret", "cache", "server", "copies"]
What = Literal["backup", "export", "forget"]

# What each kind of place goes into. person: what Medra knows about the person. setup: how the person set Medra up (their
# settings, their connectors), kept by the deletion so the server still works as they set it. secret: the paired phones,
# copied but never handed out. cache: rebuilt from the person's data, so not copied but deleted with it. server: the
# model and the app's build, fetched again, and the copy's own mark, neither copied nor deleted. copies: the nightly copies themselves.
KINDS: dict[Kind, dict[What, bool]] = {
    "person": {"backup": True, "export": True, "forget": True},
    "setup": {"backup": True, "export": True, "forget": False},
    "secret": {"backup": True, "export": False, "forget": False},
    "cache": {"backup": False, "export": False, "forget": True},
    "server": {"backup": False, "export": False, "forget": False},
    "copies": {"backup": False, "export": False, "forget": True},
}

ARCHIVE = "medra-*.tar.gz"
# What a file is called while it is written: medra/atomic.py's temporaries and a copy being made.
TEMPORARY = (".tmp", ".part")


@dataclass(frozen=True)
class Place:
    id: str
    path: Callable[[Settings], Path]
    kind: Kind
    # Names inside it the deletion leaves, each with its reason in the table.
    keep: tuple[str, ...] = ()
    # Only files with names like this are its own (the copies' folder may be a shared disk).
    match: str | None = None


def memory_dir(s: Settings) -> Path:
    return s.memory_dir or s.notes_dir / ".memory"


PLACES: tuple[Place, ...] = (
    Place("notes", lambda s: s.notes_dir, "person"),
    Place("memory", memory_dir, "person"),
    Place("digests", lambda s: s.memory_digest.dir or memory_dir(s) / "episodes", "person"),
    Place("proposals", lambda s: s.memory_proposals.file or memory_dir(s) / "proposals.json", "person"),
    Place("search", lambda s: s.memory_search.dir or memory_dir(s) / "search", "cache"),
    Place("profile", lambda s: s.profile_file, "person"),
    Place("learning", lambda s: s.learning.dir, "person"),
    Place("brain_tracker_import", lambda s: s.learning.brain_tracker.db, "person"),
    Place("offers", lambda s: s.offers.dir, "person"),
    Place("form", lambda s: s.form.dir, "person"),
    Place("conversations", lambda s: s.conversations_dir, "person"),
    Place("agents", lambda s: s.agents_dir, "person"),
    Place("apps", lambda s: s.apps_dir, "person"),
    Place("adapting", lambda s: s.adapting.dir, "person"),
    Place("own_skills", lambda s: s.adapting.skills_dir, "person"),
    Place("morning", lambda s: s.morning.dir, "person"),
    Place("day_cards", lambda s: s.proactive_dir, "person"),
    Place("heard_language", lambda s: s.heard_language_file, "person"),
    Place("wakes", lambda s: s.wake_dir, "person"),
    Place("steps", lambda s: s.steps.dir or s.wake_dir / "steps", "person"),
    Place("router", lambda s: s.router.file or s.wake_dir / "router.json", "person"),
    Place("gate", lambda s: s.gate.dir, "person"),
    Place("phone_actions", lambda s: s.phone_actions.dir, "person"),
    Place("sycophancy", lambda s: s.sycophancy.dir, "person"),
    Place("alarm_clock", lambda s: s.alarm_clock.dir, "person"),
    # The phones' push addresses are how the server reaches the phone, not something known about the person.
    Place("notifications", lambda s: s.notify_dir, "person", keep=("push.json",)),
    Place("settings", lambda s: s.settings_overrides_file, "setup"),
    Place("model_choices", lambda s: s.model_choices_file, "setup"),
    Place("connectors", lambda s: s.connectors_dir, "setup"),
    # What a connector's own server wrote to its error log (connectors.py): written again as it runs, not set up.
    Place("connector_logs", lambda s: s.connectors_dir, "cache", match="*.log"),
    Place("devices", lambda s: s.devices_file, "secret"),
    Place("pairing", lambda s: s.pairing_file, "secret"),
    Place("images", lambda s: s.image_find_cache_dir, "cache"),
    Place("maker", lambda s: s.app_maker_dir, "cache"),
    Place("mcp_copies", lambda s: s.mcp_server.copies_dir, "cache"),
    Place("models", lambda s: s.memory_search.models_dir, "server"),
    Place("app_release", lambda s: s.app_release_apk, "server"),
    Place("app_release_info", lambda s: s.app_release_info, "server"),
    Place("app_release_notes", lambda s: s.app_release_notes_dir, "server"),
    Place("backups", lambda s: s.backup.dir, "copies", match=ARCHIVE),
    Place("backup_mark", lambda s: s.backup.dir / "state.json", "server"),
    # Not the person's: an id that tells the phones the data went. The deletion writes a new one.
    Place("epoch", lambda s: s.forget.epoch_file, "server"),
    Place("before_restore", lambda s: s.backup.aside_dir, "copies"),
)
BY_ID = {p.id: p for p in PLACES}


def incognito(settings: Settings, path: Path) -> bool:
    """Whether [path] is inside an incognito conversation's folder (medra/incognito.py): one that holds the mark."""
    for folder in path.parents:
        if folder == settings.backup.data_dir or folder == folder.parent:
            return False
        if ID.match(folder.name) and (folder / MARK).is_file():
            return True
    return False


def does(settings: Settings, place: Place | None, what: What, path: Path | None = None) -> bool:
    """The one rule: whether [place] goes into the copy, the export or the deletion, and [path] of it when it is given.
    None is a file no row names: copied, so nothing new is lost, but never handed out or deleted. An incognito
    conversation keeps nothing, so none of its files is copied or handed out; the deletion still takes it."""
    if path is not None and what != "forget" and incognito(settings, path):
        return False
    if place is None:
        return what == "backup"
    if what == "forget" and place.kind == "copies" and not settings.forget.backups:
        return False
    return KINDS[place.kind][what]


def finished(name: str) -> str:
    """The name a half-written file will have: `x.tar.gz.part` is `x.tar.gz`, so it belongs where the whole one would."""
    for suffix in TEMPORARY:
        name = name.removesuffix(suffix)
    return name


def owner(settings: Settings, path: Path) -> Place | None:
    """The deepest place that holds [path], or None for a file no row names. Of two places at the same folder, the one
    that names its files (`match`) holds the ones it names."""
    best: tuple[int, int, Place] | None = None
    for place in PLACES:
        root = place.path(settings)
        if path == root or path.is_relative_to(root):
            if place.match and path != root and not fnmatch.fnmatch(finished(path.name), place.match):
                continue
            rank = (len(root.parts), 1 if place.match else 0)
            if best is None or rank > best[:2]:
                best = (*rank, place)
    return best[2] if best else None


def files_under(root: Path, temporaries: bool = False) -> Iterator[Path]:
    """Every regular file at or under [root], symbolic links left out, and half-written temporaries unless [temporaries]
    (the deletion takes them too)."""
    if root.is_symlink():
        return
    if root.is_file():
        yield root
        return
    if not root.is_dir():
        return
    for folder, dirs, names in os.walk(root):
        dirs.sort()
        for name in sorted(names):
            path = Path(folder) / name
            if not path.is_symlink() and path.is_file() and (temporaries or not name.endswith(TEMPORARY)):
                yield path


def place_files(settings: Settings, place: Place, temporaries: bool = False) -> list[Path]:
    """The files that are [place]'s own: under it and held by no deeper place."""
    return [f for f in files_under(place.path(settings), temporaries) if owner(settings, f) is place]


def add_file(archive: tarfile.TarFile | zipfile.ZipFile, path: Path, name: str) -> bool:
    """Adds [path] as it is when opened: a file written over atomically meanwhile is read whole from before, a log that
    grows is read up to where it was. False when it went away before it could be read."""
    try:
        source = path.open("rb")
    except OSError:
        return False
    with source:
        st = os.fstat(source.fileno())
        if isinstance(archive, tarfile.TarFile):
            info = tarfile.TarInfo(name)
            info.size, info.mtime, info.mode = st.st_size, int(st.st_mtime), st.st_mode & 0o777
            archive.addfile(info, source)
        else:
            info = zipfile.ZipInfo(name, time.localtime(st.st_mtime)[:6])
            info.compress_type = zipfile.ZIP_DEFLATED
            with archive.open(info, "w") as out:
                shutil.copyfileobj(_limited(source, st.st_size), out)
    return True


class _limited:
    def __init__(self, source: Any, size: int):
        self.source, self.left = source, size

    def read(self, n: int = -1) -> bytes:
        n = self.left if n < 0 else min(n, self.left)
        chunk = self.source.read(n)
        self.left -= len(chunk)
        return chunk


# --- the nightly copy ------------------------------------------------------------------------------------------------


def backup_files(settings: Settings) -> list[Path]:
    """The files the copy holds: every file of the data folder whose place (or none) goes into it, by `does`, but the
    copies' folder and `backup.exclude`."""
    root = settings.backup.data_dir
    copies = settings.backup.dir
    out = []
    for path in files_under(root):
        rel = path.relative_to(root).as_posix()
        if path.is_relative_to(copies) or not does(settings, owner(settings, path), "backup", path):
            continue
        if any(fnmatch.fnmatch(rel, pattern) or rel.startswith(pattern.rstrip("/") + "/") for pattern in settings.backup.exclude):
            continue
        out.append(path)
    return out


class BackupError(Exception):
    pass


class Backups:
    """The nightly copy: a job of medra/schedule.py's table, marked before it starts."""

    def __init__(self, settings: Settings, now: Callable[[], datetime] | None = None):
        self.settings = settings
        self.now = now or (lambda: datetime.now().astimezone())
        self.lock = asyncio.Lock()

    @property
    def folder(self) -> Path:
        return self.settings.backup.dir

    def state(self) -> dict[str, Any]:
        try:
            found = json.loads((self.folder / "state.json").read_text())
        except (OSError, json.JSONDecodeError):
            return {}
        return found if isinstance(found, dict) else {}

    def listing(self) -> list[dict[str, Any]]:
        """The copies kept, newest first."""
        if not self.folder.is_dir():
            return []
        rows = []
        for path in sorted(self.folder.glob(ARCHIVE), reverse=True):
            st = path.stat()
            rows.append({"name": path.name, "bytes": st.st_size, "made": datetime.fromtimestamp(st.st_mtime).astimezone().isoformat(timespec="seconds")})
        return rows

    def make(self) -> dict[str, Any]:
        """Writes one copy, checks it reads back with every file it should hold, then keeps only the newest `keep`."""
        root = self.settings.backup.data_dir
        self.folder.mkdir(parents=True, exist_ok=True)
        name = f"medra-{self.now().strftime('%Y-%m-%dT%H%M%S')}.tar.gz"
        part = self.folder / f"{name}.part"
        added = []
        try:
            with tarfile.open(part, "w:gz") as archive:
                for path in backup_files(self.settings):
                    rel = path.relative_to(root).as_posix()
                    if add_file(archive, path, rel):
                        added.append(rel)
            with tarfile.open(part, "r:gz") as archive:
                found = archive.getnames()
            if found != added:
                raise BackupError(f"the copy does not read back whole: {len(found)} of {len(added)} files")
            with part.open("rb") as out:
                os.fsync(out.fileno())
            os.replace(part, self.folder / name)
        except BaseException:
            part.unlink(missing_ok=True)
            raise
        dropped = []
        for old in sorted(self.folder.glob(ARCHIVE), reverse=True)[self.settings.backup.keep :]:
            old.unlink()
            dropped.append(old.name)
        return {"name": name, "files": len(added), "bytes": (self.folder / name).stat().st_size, "dropped": dropped}

    def slot(self, now: datetime) -> datetime | None:
        b = self.settings.backup
        if not b.on:
            return None
        return latest_slot(now, b.at, self.state().get("made"), b.every_days)

    async def night(self, slot: datetime) -> dict[str, Any] | None:
        """The copy for [slot], marked first so a restart in the middle never makes it twice (medra/schedule.py)."""
        async with self.lock:
            now = self.now()
            write_atomic(self.folder / "state.json", json.dumps({**self.state(), "made": slot.date().isoformat()}, indent=2))
            if missed(self.settings, "backup", now, slot):
                log.info("the copy of %s was missed while the server was down; the next one comes as usual", slot.date())
                return None
            made = await asyncio.to_thread(self.make)
            log.info("copied the data folder: %s, %d files", made["name"], made["files"])
            return made

    async def tick(self) -> dict[str, Any] | None:
        slot = self.slot(self.now())
        return None if slot is None else await self.night(slot)

    async def loop(self, sleep: Callable[[float], Any] = asyncio.sleep) -> None:
        """Looks every `wake_tick_seconds` whether the copy is due, so turning it on needs no restart."""
        while True:
            try:
                await self.tick()
            except Exception:
                log.exception("the copy of the data folder failed")
            await sleep(self.settings.wake_tick_seconds)


# --- restoring a copy ------------------------------------------------------------------------------------------------


def restore(archive: Path, settings: Settings, now: datetime | None = None) -> dict[str, Any]:
    """Puts [archive] back as the data folder, with the server stopped. What was there goes to `backup.aside_dir`, in a
    folder of its own, except the copies; then every file of the archive is checked on disk at its size."""
    root, aside_root, copies = settings.backup.data_dir, settings.backup.aside_dir, settings.backup.dir
    archive = archive.resolve()
    if not archive.is_file():
        raise BackupError(f"no copy at {archive}")
    with tarfile.open(archive, "r:gz") as tar:
        members = [m for m in tar.getmembers() if m.isfile()]
    stamp = (now or datetime.now().astimezone()).strftime("%Y-%m-%dT%H%M%S")
    aside = aside_root / stamp
    moved = []
    root.mkdir(parents=True, exist_ok=True)
    for entry in sorted(root.iterdir()):
        if entry in (copies, aside_root) or copies.is_relative_to(entry) or aside_root.is_relative_to(entry):
            if entry not in (copies, aside_root):
                raise BackupError(f"{entry} holds the copies; move them out of it before restoring")
            continue
        aside.mkdir(parents=True, exist_ok=True)
        shutil.move(str(entry), aside / entry.name)
        moved.append(entry.name)
    with tarfile.open(archive, "r:gz") as tar:
        tar.extractall(root, filter="data")
    wrong = [m.name for m in members if not (root / m.name).is_file() or (root / m.name).stat().st_size != m.size]
    if wrong:
        raise BackupError(f"these files did not come back as they are in the copy: {', '.join(wrong[:10])}")
    return {"restored": len(members), "aside": str(aside) if moved else None, "moved": moved}


# --- the person's data: export and deletion --------------------------------------------------------------------------


def export(settings: Settings, out: Path) -> dict[str, Any]:
    """Writes everything of the person's that the table hands out to [out], as a zip with one folder per place and a
    `medra-export.json` that lists them; checks it reads back whole before saying so."""
    listed: dict[str, list[str]] = {}
    names = []
    with zipfile.ZipFile(out, "w") as archive:
        for place in PLACES:
            if not does(settings, place, "export"):
                continue
            root = place.path(settings)
            for path in place_files(settings, place):
                if not does(settings, place, "export", path):
                    continue
                rel = path.name if path == root else path.relative_to(root).as_posix()
                name = f"{place.id}/{rel}"
                if add_file(archive, path, name):
                    listed.setdefault(place.id, []).append(rel)
                    names.append(name)
        manifest = {"made": datetime.now().astimezone().isoformat(timespec="seconds"), "places": listed}
        archive.writestr("medra-export.json", json.dumps(manifest, ensure_ascii=False, indent=2))
    with zipfile.ZipFile(out) as archive:
        if archive.testzip() is not None or sorted(archive.namelist()) != sorted([*names, "medra-export.json"]):
            raise BackupError("the export does not read back whole")
    return {"places": {k: len(v) for k, v in listed.items()}, "files": len(names)}


def forgettable(settings: Settings, place: Place) -> list[Path]:
    """What the deletion removes of [place]: its own files, half-written ones too (a copy cut halfway, a temporary a stop
    left), but the ones it keeps."""
    return [f for f in place_files(settings, place, temporaries=True) if f.name not in place.keep]


def data_epoch(settings: Settings) -> str:
    """The data epoch (`forget.epoch_file`), made the first time it is asked. It changes only when everything is deleted."""
    path = settings.forget.epoch_file
    try:
        epoch = str(json.loads(path.read_text()).get("epoch") or "")
    except (OSError, ValueError, AttributeError):
        epoch = ""
    return epoch or new_epoch(settings)


def new_epoch(settings: Settings) -> str:
    epoch = secrets.token_hex(8)
    settings.forget.epoch_file.parent.mkdir(parents=True, exist_ok=True)
    write_atomic(settings.forget.epoch_file, json.dumps({"epoch": epoch}))
    return epoch


def forget(settings: Settings) -> dict[str, Any]:
    """Deletes everything Medra knows about the person, then looks on disk that none of it is left. The data epoch changes,
    so each phone forgets what it kept of the server the next time it reaches it."""
    places = [p for p in PLACES if does(settings, p, "forget")]
    removed: dict[str, int] = {}
    for place in places:
        found = forgettable(settings, place)
        for path in found:
            path.unlink(missing_ok=True)
        removed[place.id] = len(found)
        root = place.path(settings)
        if root.is_dir() and place.match is None:
            # Empty folders go too, but the place's own, which the server expects to find. A place that names its files
            # shares its folder with another, whose folders are not its own.
            for folder, dirs, _ in sorted(os.walk(root), key=lambda w: -len(w[0])):
                if Path(folder) != root and not any(Path(folder).iterdir()):
                    Path(folder).rmdir()
    left = {p.id: [str(f) for f in forgettable(settings, p)] for p in places}
    left = {k: v for k, v in left.items() if v}
    if left:
        raise BackupError(f"some of it is still there: {left}")
    new_epoch(settings)
    return {"forgotten": [p.id for p in places], "files": removed, "kept": [p.id for p in PLACES if p not in places]}


def restart_server() -> None:
    """Stops this process as a deploy would; Docker's restart policy starts it again, with nothing of before in memory."""
    os.kill(os.getpid(), signal.SIGTERM)


class Confirmations:
    """The one confirmation the deletion waits for: asked first, valid for `forget.confirm_seconds`, used once."""

    def __init__(self, settings: Settings, clock: Callable[[], float] = time.monotonic):
        self.settings = settings
        self.clock = clock
        self.waiting: tuple[str, float] | None = None

    def ask(self) -> str:
        token = secrets.token_urlsafe(16)
        self.waiting = (token, self.clock() + self.settings.forget.confirm_seconds)
        return token

    def take(self, given: str) -> bool:
        waiting, self.waiting = self.waiting, None
        return bool(waiting and given and secrets.compare_digest(waiting[0], given) and self.clock() <= waiting[1])


def add_data_routes(app: FastAPI, settings: Settings, backups: Backups, authorize: Callable[..., Any], restart: Callable[[], None] | None = None) -> None:
    confirmations = Confirmations(settings)
    app.state.forget_confirmations = confirmations

    @app.get("/backups", dependencies=[Depends(authorize)])
    async def backups_list() -> dict[str, Any]:
        return {"on": settings.backup.on, "dir": str(settings.backup.dir), "keep": settings.backup.keep, "backups": backups.listing()}

    @app.post("/backups", dependencies=[Depends(authorize)])
    async def backups_make() -> dict[str, Any]:
        async with backups.lock:
            try:
                return await asyncio.to_thread(backups.make)
            except (OSError, BackupError) as error:
                raise HTTPException(500, f"the copy failed: {error}") from error

    @app.post("/export", dependencies=[Depends(authorize)])
    async def export_all() -> FileResponse:
        fd, name = tempfile.mkstemp(prefix="medra-export-", suffix=".zip")
        os.close(fd)
        out = Path(name)
        try:
            await asyncio.to_thread(export, settings, out)
        except (OSError, BackupError) as error:
            out.unlink(missing_ok=True)
            raise HTTPException(500, f"the export failed: {error}") from error
        stamp = datetime.now().astimezone().strftime("%Y-%m-%d")
        return FileResponse(out, media_type="application/zip", filename=f"medra-{stamp}.zip", background=BackgroundTask(out.unlink, missing_ok=True))

    @app.post("/forget-everything", dependencies=[Depends(authorize)])
    async def forget_everything(body: dict[str, Any] | None = Body(default=None)) -> dict[str, Any]:
        """Without `confirm`, says what would go and hands the confirmation; with it, deletes, and starts again."""
        given = str((body or {}).get("confirm") or "")
        if not given:
            return {
                "confirm": confirmations.ask(),
                "expires_in": settings.forget.confirm_seconds,
                "forgets": [p.id for p in PLACES if does(settings, p, "forget")],
                "keeps": [p.id for p in PLACES if not does(settings, p, "forget")],
            }
        if not confirmations.take(given):
            raise HTTPException(403, "the confirmation is wrong or has expired; ask for a new one")
        async with backups.lock:
            try:
                done = await asyncio.to_thread(forget, settings)
            except (OSError, BackupError) as error:
                raise HTTPException(500, f"deleting everything failed: {error}") from error
        done["restarting"] = settings.forget.restart
        if settings.forget.restart:
            # After the answer is sent: a moment, so it reaches the phone first.
            loop = asyncio.get_running_loop()
            loop.call_later(0.5, restart or restart_server)
        return done


def main(argv: list[str] | None = None) -> int:
    from medra.settings import load_settings

    parser = argparse.ArgumentParser(prog="python -m medra.backup", description="Copies of the server's data folder.")
    sub = parser.add_subparsers(dest="command", required=True)
    sub.add_parser("make", help="make a copy now")
    sub.add_parser("list", help="list the copies kept")
    back = sub.add_parser("restore", help="put a copy back as the data folder (stop the server first)")
    back.add_argument("archive", type=Path)
    args = parser.parse_args(argv)
    settings = load_settings()
    if args.command == "make":
        print(json.dumps(Backups(settings).make(), indent=2))
    elif args.command == "list":
        print(json.dumps(Backups(settings).listing(), indent=2))
    else:
        try:
            print(json.dumps(restore(args.archive, settings), indent=2))
        except BackupError as error:
            print(error, file=sys.stderr)
            return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
