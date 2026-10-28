"""An app's versions: what its screen looked like after each build, so the person can go back to one.

Only a change of the screen is a version: the app made or copied, a build of the app maker (AppBook.one_version, with
whatever settings it changed), a screen or widget screen of its own, the fields its records add, a rollback. A change of
a setting by itself (a goal, a reminder, the name, the icon, the colour, the widget turned on or off) is not, so the list
shows what the app maker built. A version keeps the app's look and manifest (its screen with its free-form parts written
into it, its widget, its params, name, icon, colour, the tools its parts declare and the fields its records add), when it
was made, who made it (the app maker, the person or one of their agents) and a one-line summary. It never keeps the
data: the records live in the app's store (apps/store.py) and a rollback leaves them as they are, so going back to an
earlier look keeps every entry made since. What is the person's and not the look's (whether it is paused, the
conversation opened from it, the answers they gave for its tools) is not versioned either.

The versions of an app are one JSON file, `apps_dir/versions/<id>.json`, newest last, at most `app_versions_keep`. A
rollback is a new version like any other, so it can be undone by rolling back again.

Who made a change is told by whoever starts it (`authored`): the app maker around its delivery, the server's endpoints
for the person. A change made inside an agent's turn is the agent's (`CALLING`); anything else is the person's.
"""

import contextvars
import json
import secrets
from collections.abc import Iterator
from contextlib import contextmanager
from datetime import datetime
from pathlib import Path
from typing import Any

from medra.apps.store import lock_for, write_atomic
from medra.tools.registry import CALLING

# What a version keeps of an app (apps/book.Instance): its look and manifest, never its data.
LOOK = ("template", "lang", "name", "own_name", "icon", "params", "widget", "screen", "widget_screen", "tools", "fields", "color", "look", "widgets")
# What a rollback puts back. The template stays: an app's records are typed by it.
RESTORED = tuple(k for k in LOOK if k != "template")

KINDS = ("maker", "person", "agent")

AUTHOR: contextvars.ContextVar[dict[str, str] | None] = contextvars.ContextVar("medra_app_author", default=None)


@contextmanager
def authored(kind: str, who: str | None = None) -> Iterator[None]:
    """Every version made inside is [kind]'s (maker, person or agent), with [who] (the agent's id) when there is one."""
    token = AUTHOR.set({"kind": kind, **({"id": who} if who else {})})
    try:
        yield
    finally:
        AUTHOR.reset(token)


def author() -> dict[str, str]:
    """Who makes the change that is being made now."""
    said = AUTHOR.get()
    if said is not None:
        return dict(said)
    calling = CALLING.get()
    agent = getattr(calling, "agent", None) if calling is not None else None
    if agent is not None:
        return {"kind": "agent", "id": str(getattr(agent, "id", "") or "")}
    return {"kind": "person"}


def look_of(app: Any) -> dict[str, Any]:
    """The part of an app a version keeps, as JSON keeps it."""
    dumped = app.model_dump(mode="json")
    return {k: dumped.get(k) for k in LOOK}


class Versions:
    """The versions of the apps in [folder], one file per app, at most [keep] each. [keep] 0 keeps none."""

    def __init__(self, folder: Path, keep: int):
        self.folder = folder
        self.keep = keep

    def _file(self, app_id: str) -> Path:
        return self.folder / f"{Path(app_id).name}.json"

    def list(self, app_id: str) -> list[dict[str, Any]]:
        """The app's versions, oldest first."""
        try:
            found = json.loads(self._file(app_id).read_text(encoding="utf-8"))
        except (OSError, ValueError):
            return []
        rows = found.get("versions") if isinstance(found, dict) else None
        return [r for r in rows if isinstance(r, dict) and isinstance(r.get("n"), int) and isinstance(r.get("look"), dict)] if isinstance(rows, list) else []

    def get(self, app_id: str, n: int) -> dict[str, Any] | None:
        return next((v for v in self.list(app_id) if v["n"] == n), None)

    def record(self, app_id: str, before: dict[str, Any] | None, after: dict[str, Any], summary: str, by: dict[str, str], at: datetime, earlier: str) -> dict[str, Any] | None:
        """Keeps [after] as the app's newest version, unless it looks the same as the newest one. An app with no history
        yet that had a look before ([before], an app from before versions) gets that look first, summed up as [earlier],
        so its first change can be undone too. Gives the version kept, or None."""
        if self.keep <= 0:
            return None
        file = self._file(app_id)
        with lock_for(file):
            rows = self.list(app_id)
            if rows and rows[-1]["look"] == after:
                return None
            n = rows[-1]["n"] + 1 if rows else 1
            if not rows and before is not None and before != after:
                rows.append({"n": n, "at": at.isoformat(timespec="seconds"), "by": None, "summary": earlier, "look": before})
                n += 1
            made = {"n": n, "at": at.isoformat(timespec="seconds"), "by": by, "summary": summary, "look": after}
            rows = [*rows, made][-self.keep :]
            write_atomic(file, json.dumps({"app": app_id, "versions": rows}, ensure_ascii=False, indent=1) + "\n")
        return made

    def discard(self, app_id: str, keep_in: Path | None) -> None:
        """Takes the app's versions away with it: into [keep_in] when its data is kept there too."""
        file = self._file(app_id)
        if not file.is_file():
            return
        if keep_in is None:
            file.unlink(missing_ok=True)
            return
        # A folder of their own, so they never mix with the stores kept beside them, and a new name each time an app of
        # the same id is deleted.
        folder = keep_in / "versions"
        folder.mkdir(parents=True, exist_ok=True)
        file.replace(folder / f"{file.stem}-{secrets.token_hex(3)}.json")


def listed(rows: list[dict[str, Any]]) -> list[dict[str, Any]]:
    """The versions as a client lists them, newest first, without their looks; the newest is the one the app shows."""
    out = []
    for i, row in enumerate(reversed(rows)):
        look = row["look"]
        out.append(
            {
                "n": row["n"],
                "at": row.get("at"),
                "by": row.get("by"),
                "summary": row.get("summary") or "",
                "current": i == 0,
                "name": look.get("name"),
                "icon": look.get("icon"),
                "own_screen": bool(look.get("screen")),
                "widget": bool(look.get("widget")),
            }
        )
    return out
