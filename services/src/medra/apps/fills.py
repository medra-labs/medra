"""What a routine writes into an app it fills (docs/plans/agent-filled-apps.md).

A routine with `fills` writes data, not a screen: one fill per run, through `app_data` with the action `fill`, under the
same grant and reach rule as every write. A fill is a list of sections, each with a `key` the routine owns (`weather`,
`calendar`), a title and a body in one of the kinds its app's template draws (`AppTemplate.sections`), a one-line
summary for the notification and the narrow widget, the period it is about (`for`), and until when it is current
(`valid_until`).

The fills of an app are kept beside it in `apps_dir/fills/<app>.json`, newest last, with the latest failure and when the
app was last opened. Only `AppBook` reads and writes this file, as it does the store.

Four rules live here, each one function every caller goes through:
- `clean_fill`: what a routine may write, checked against its app's kinds and the `fill.*` limits.
- `state_of`: current, stale, hidden or waiting, for every way of reading an app (its screen, its widget, the list).
- `shown`: the content drawn, newest per section key, grouped by the period it is about.
- `period_of`: which part of the day (`fill.periods`) a moment falls in.
"""

import json
import threading
from datetime import datetime, time, timedelta
from pathlib import Path
from typing import Any

from medra.atomic import write_atomic
from medra.settings import AppWords, Settings

STATES = ("current", "stale", "hidden", "waiting")
_LOCK = threading.Lock()


class FillError(Exception):
    """A fill that cannot be kept. The message is safe to show and says what to correct."""


def _clock(text: str) -> time:
    hours, minutes = text.split(":")
    return time(int(hours), int(minutes))


def period_of(at: datetime, settings: Settings) -> str:
    """The part of the day [at] falls in: the period whose start is the latest one not after its time."""
    starts = sorted(((_clock(v), k) for k, v in settings.fill.periods.items()), key=lambda x: x[0])
    found = starts[-1][1]  # before the first start, it is still the last period of the day before
    for start, name in starts:
        if at.time() >= start:
            found = name
    return found


def moment(value: Any) -> datetime | None:
    try:
        return datetime.fromisoformat(str(value)) if value else None
    except ValueError:
        return None


def _text(value: Any, limit: int, what: str) -> str:
    if value is None:
        return ""
    if isinstance(value, (int, float)) and not isinstance(value, bool):
        value = str(value)
    if not isinstance(value, str):
        raise FillError(f"{what} is a text")
    text = " ".join(value.split())
    if len(text) > limit:
        raise FillError(f"{what} is longer than {limit} characters; write it shorter")
    return text


def clean_fill(raw: Any, kinds: dict[str, list[str]], settings: Settings) -> dict[str, Any]:
    """The sections and line a routine wrote, as they are kept: every section with a key, a title and a body of one of
    [kinds] (the app template's), each piece a short text and a list a few of them. Raises FillError with what to fix."""
    limits = settings.fill
    if not isinstance(raw, dict):
        raise FillError('fill is an object: {"sections": [...], "line": "..."}')
    sections = raw.get("sections")
    if not isinstance(sections, list) or not sections:
        raise FillError("fill needs at least one section")
    if len(sections) > limits.max_sections:
        raise FillError(f"a fill has at most {limits.max_sections} sections")
    out: list[dict[str, Any]] = []
    seen: set[str] = set()
    for n, section in enumerate(sections, 1):
        if not isinstance(section, dict):
            raise FillError(f"section {n} is an object with key, title, kind and its fields")
        key = _text(section.get("key"), 40, f"section {n}'s key")
        if not key or not key.replace("_", "").replace("-", "").isalnum():
            raise FillError(f"section {n} needs a key of letters and digits, such as weather or calendar")
        if key in seen:
            raise FillError(f"two sections have the key {key}")
        seen.add(key)
        kind = section.get("kind")
        if kind not in kinds:
            raise FillError(f"section {key}'s kind is one of {', '.join(kinds)}")
        clean: dict[str, Any] = {"key": key, "title": _text(section.get("title"), limits.text_chars, f"section {key}'s title"), "kind": kind}
        for field in kinds[kind]:
            value = section.get(field)
            if field == "items":
                items = value or []
                if not isinstance(items, list) or len(items) > limits.list_items:
                    raise FillError(f"section {key}'s items are a list of at most {limits.list_items} texts")
                clean["items"] = [_text(i, limits.text_chars, f"an item of {key}") for i in items]
            else:
                clean[field] = _text(value, limits.text_chars, f"section {key}'s {field}")
        if not any(v for k, v in clean.items() if k not in ("key", "title", "kind")):
            raise FillError(f"section {key} is empty; leave it out instead")
        out.append(clean)
    line = _text(raw.get("line"), limits.line_chars, "line")
    return {"sections": out, "line": line}


def state_of(newest: dict[str, Any] | None, now: datetime, settings: Settings) -> str:
    """The one rule for what an app shows of its newest fill: `waiting` with none, `current` until its `valid_until`,
    `stale` (dimmed, with when it is from) until `fill.stale_hide_hours` after it was made, then `hidden` (the line that
    says when it is written next)."""
    if not newest:
        return "waiting"
    made = moment(newest.get("made_at"))
    until = moment(newest.get("valid_until"))
    if made is None:
        return "waiting"
    if until is not None and now < until:
        return "current"
    if now - made < timedelta(hours=settings.fill.stale_hide_hours):
        return "stale"
    return "hidden"


def age_text(made: datetime, now: datetime, words: AppWords, settings: Settings, short_date: Any) -> str:
    """When an old fill is from, in words: "De esta mañana", "De ayer", "Del 26 oct"."""
    local = made.astimezone(now.tzinfo) if now.tzinfo else made
    if local.date() == now.date():
        return words.filled_period.get(period_of(local, settings), words.filled_yesterday)
    if (now.date() - local.date()).days == 1:
        return words.filled_yesterday
    return words.filled_on.format(date=short_date(local.date(), now.date(), words))


def shown(fills: list[dict[str, Any]], now: datetime, settings: Settings) -> list[dict[str, Any]]:
    """The content an app draws: each section key from its newest fill, grouped by the period that fill is about, newest
    group first. A group whose fills are all past their `valid_until` is not current."""
    taken: set[str] = set()
    groups: dict[str, dict[str, Any]] = {}
    for fill in sorted(fills, key=lambda f: str(f.get("made_at") or ""), reverse=True):
        fresh = [s for s in fill.get("sections") or [] if s.get("key") not in taken]
        if not fresh:
            continue
        taken.update(s["key"] for s in fresh)
        about = str(fill.get("for") or "")
        until = moment(fill.get("valid_until"))
        group = groups.setdefault(about, {"for": about, "made_at": fill.get("made_at"), "valid_until": fill.get("valid_until"), "current": False, "sections": []})
        group["sections"].extend(fresh)
        group["current"] = group["current"] or (until is not None and now < until)
    return list(groups.values())


def changed(previous: dict[str, Any] | None, fill: dict[str, Any], important: list[str]) -> bool:
    """Whether [fill] says something new against [previous] (the newest fill before it): a section marked [important]
    whose content changed, or, with none marked, a fill about another period than the one before."""
    if previous is None:
        return True
    if not important:
        return previous.get("for") != fill.get("for")

    def of(f: dict[str, Any], key: str) -> Any:
        found = next((s for s in f.get("sections") or [] if s.get("key") == key), None)
        return {k: v for k, v in found.items() if k != "title"} if found else None

    return any(of(previous, key) != of(fill, key) for key in important)


def should_notify(mode: str, previous: dict[str, Any] | None, fill: dict[str, Any], important: list[str]) -> bool:
    """The one rule for whether a fill sends its notification: always, never, or only when it [changed]."""
    if mode == "always":
        return True
    if mode == "never":
        return False
    return changed(previous, fill, important)


class FillFile:
    """The fills of the apps in [folder], one file per app: `{fills, failed_at, error, error_key, opened_at}`."""

    def __init__(self, folder: Path, keep: int):
        self.folder = folder
        self.keep = keep

    def path(self, app_id: str) -> Path:
        return self.folder / f"{Path(app_id).name}.json"

    def read(self, app_id: str) -> dict[str, Any]:
        try:
            found = json.loads(self.path(app_id).read_text(encoding="utf-8"))
        except (OSError, ValueError):
            return {"fills": []}
        if not isinstance(found, dict) or not isinstance(found.get("fills"), list):
            return {"fills": []}
        return found

    def _write(self, app_id: str, data: dict[str, Any]) -> None:
        write_atomic(self.path(app_id), json.dumps(data, ensure_ascii=False, indent=1) + "\n")

    def update(self, app_id: str, change: Any) -> dict[str, Any]:
        """Reads, changes with [change] (a function of the data that returns it) and writes, under one lock."""
        with _LOCK:
            data = change(self.read(app_id))
            data["fills"] = data["fills"][-self.keep :]
            self._write(app_id, data)
            return data

    def add(self, app_id: str, fill: dict[str, Any]) -> dict[str, Any]:
        """Keeps [fill] as the newest; a failure recorded before it is over."""

        def change(data: dict[str, Any]) -> dict[str, Any]:
            rest = {k: v for k, v in data.items() if k not in ("failed_at", "error", "error_key")}
            return {**rest, "fills": [*data["fills"], fill]}

        return self.update(app_id, change)

    def failed(self, app_id: str, at: datetime, error: str, key: str) -> dict[str, Any]:
        return self.update(app_id, lambda data: {**data, "failed_at": at.isoformat(timespec="seconds"), "error": error, "error_key": key})

    def opened(self, app_id: str, at: datetime) -> None:
        self.update(app_id, lambda data: {**data, "opened_at": at.isoformat(timespec="seconds")})

    def discard(self, app_id: str) -> None:
        self.path(app_id).unlink(missing_ok=True)

    def copy(self, app_id: str, other: "FillFile") -> None:
        if self.path(app_id).is_file():
            write_atomic(other.path(app_id), self.path(app_id).read_text(encoding="utf-8"))
