"""Phone actions that wait for the phone (docs/DECISIONS.md, "Answers to the open questions of 2026-10-23").

Android lets Medra open another app's screen only while Medra is on screen. A phone action whose permission lets it go
(Siempre, or a yes to its question) is put here before it goes to the phone, with the time it stops being worth doing
(`until`). The call waits `phone_actions.answer_seconds` for the phone; when the phone is not following, the action stays
here and the agent is told it waits. The phone does it as soon as it can (Medra comes to the screen, or the person taps
the notification) and reports on `POST /approve` as for any phone action; a report that comes after the call stopped
waiting is kept in the conversation's log. An action past its time is dropped and closed in the log as expired.

`until` is one rule for every kind of action (`valid_until`): `queue_minutes` from now, and never after the action's own
time (an alarm that does not repeat, an event's start).
"""

import json
import logging
import os
import tempfile
from collections.abc import Callable
from datetime import date, datetime, timedelta
from pathlib import Path
from typing import Any
from zoneinfo import ZoneInfo

from medra.settings import Settings

log = logging.getLogger("medra")


def own_time(kind: str, params: dict[str, Any], now: datetime) -> datetime | None:
    """The time an action is about, past which doing it makes no sense, or None for one with no time of its own: an
    alarm that does not repeat rings at its next hour and minute; an event starts at its start (a whole day at its end)."""
    if kind == "alarm" and not params.get("days"):
        try:
            at = now.replace(hour=int(params["hour"]), minute=int(params["minute"]), second=0, microsecond=0)
        except (KeyError, TypeError, ValueError):
            return None
        return at if at > now else at + timedelta(days=1)
    if kind == "event":
        text = str(params.get("start") or "")
        try:
            if "T" in text or " " in text.strip():
                start = datetime.fromisoformat(text)
                return start if start.tzinfo else start.replace(tzinfo=now.tzinfo)
            day = date.fromisoformat(text)
        except ValueError:
            return None
        return datetime.combine(day + timedelta(days=1), datetime.min.time(), now.tzinfo)
    return None


def valid_until(settings: Settings, kind: str, params: dict[str, Any], now: datetime) -> datetime:
    """Until when an action of [kind] may still be done: the queue's minutes, and never past its own time."""
    until = now + timedelta(minutes=settings.phone_actions.queue_minutes)
    own = own_time(kind, params, now)
    return min(until, own) if own is not None else until


class PhoneQueue:
    """The actions that wait for the phone, kept in `phone_actions.dir/queue.json` by question id."""

    def __init__(self, settings: Settings, now: Callable[[], datetime] | None = None):
        self.settings = settings
        zone = ZoneInfo(settings.wake_timezone) if settings.wake_timezone else None
        self.now = now or (lambda: datetime.now(zone) if zone else datetime.now().astimezone())

    @property
    def file(self) -> Path:
        return self.settings.phone_actions.dir / "queue.json"

    def _read(self) -> dict[str, dict[str, Any]]:
        try:
            kept = json.loads(self.file.read_text())
        except (OSError, ValueError):
            return {}
        return {k: v for k, v in kept.items() if isinstance(v, dict)} if isinstance(kept, dict) else {}

    def _write(self, rows: dict[str, dict[str, Any]]) -> None:
        self.file.parent.mkdir(parents=True, exist_ok=True)
        fd, name = tempfile.mkstemp(dir=self.file.parent, suffix=".tmp")
        with os.fdopen(fd, "w") as out:
            out.write(json.dumps(rows, ensure_ascii=False, indent=1) + "\n")
        Path(name).replace(self.file)

    def add(self, row: dict[str, Any]) -> dict[str, Any]:
        """Keeps one action under its question id (`id`), with its conversation, run, kind, params, title and `until`."""
        rows = self._read()
        rows[row["id"]] = row
        self._write(rows)
        return row

    @staticmethod
    def _until(row: dict[str, Any]) -> datetime | None:
        try:
            return datetime.fromisoformat(str(row.get("until")))
        except ValueError:
            return None

    def _valid(self, row: dict[str, Any]) -> bool:
        until = self._until(row)
        return until is not None and self.now() < until

    def get(self, question_id: str) -> dict[str, Any] | None:
        """The action waiting under [question_id], or None when it is not here or its time has passed."""
        row = self._read().get(question_id)
        return row if row is not None and self._valid(row) else None

    def pending(self) -> list[dict[str, Any]]:
        """Every action still worth doing, oldest first."""
        return sorted((r for r in self._read().values() if self._valid(r)), key=lambda r: str(r.get("at", "")))

    def take(self, question_id: str) -> dict[str, Any] | None:
        """Takes the action out of the queue and gives it back, or None when it was not there. An action past its time
        is taken out too, and given back with `expired` set."""
        rows = self._read()
        row = rows.pop(question_id, None)
        if row is None:
            return None
        self._write(rows)
        return row if self._valid(row) else {**row, "expired": True}

    def sweep(self) -> list[dict[str, Any]]:
        """Takes out every action past its time and gives them back, for their questions to be closed in their logs."""
        rows = self._read()
        gone = [r for r in rows.values() if not self._valid(r)]
        if gone:
            self._write({k: v for k, v in rows.items() if self._valid(v)})
        return gone


# Why the person is told while away: a phone action asks (its permission is Preguntar), or one waits in the queue.
ASKS = "ask"
WAITS = "queued"


def tell_away(settings: Settings, notices: Any, pusher: Any, why: str, conversation: str | None, run: str | None, agent: str | None, action: str, until: str | None, language: str | None) -> dict[str, Any] | None:
    """One notification that opens the conversation, for a phone action while the person is away: [why] is ASKS or
    WAITS. It goes through the gate, the one rule for notifications (notify/book.NoticeBook.decide): the server's switch, the person's
    mute of that agent and the quiet hours. It is Medra's own question, so no grant or daily cap holds it."""
    from medra.harness.manifest import Permission
    from medra.notify.book import clip
    from medra.wake.gate import Because

    if notices is None:
        return None
    p = settings.phone_actions
    code = (language or settings.language or "en").split("-")[0].lower()
    words = p.away.get(code) or p.away.get("en") or {}
    shown = ""
    if until:
        try:
            at = datetime.fromisoformat(until)
            shown = f"{at.hour}:{at.minute:02d}"
        except ValueError:
            shown = ""
    title = words.get(why) or why
    line = action if why == ASKS else (words.get("queued_line") or "{action}").format(action=action, until=shown)
    verdict = notices.decide(
        agent=agent,
        because=Because.QUESTION,
        enabled=settings.notify_enabled,
        has_agent=True,
        permission=Permission.ALLOW,
        approved=True,
        muted=bool(agent) and notices.muted(agent),
        sent_today=0,
        cap=0,
        context={"conversation": conversation, "run": run, "from": "phone_" + why},
    )
    row = notices.record(
        {
            "agent": agent,
            "title": clip(title, settings.notify_title_max_chars),
            "line": clip(line, settings.notify_line_max_chars),
            "opens": {"kind": "conversation", "id": conversation} if conversation else {"kind": "home", "id": None},
            "importance": "normal",
            "conversation": conversation,
            "run": run,
            "routine": None,
            "from": "phone_" + why,
            "outcome": "sent" if verdict.send else "held",
            "reason": str(verdict.reason),
            "decision": verdict.decision,
        }
    )
    if verdict.send and pusher is not None:
        pusher.ping(notices.endpoints())
    return row
