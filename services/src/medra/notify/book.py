"""Notifications an agent sends to the person's phone (docs/DECISIONS.md, "Agents and routines can send notifications").

An agent calls the `notify` tool (tools/notify.py). One function, `decide_notice`, says whether it goes out: the agent's
grant for the tool, the person's mute for that agent, the waking quiet hours and a daily cap per agent. Every notification,
sent or held, is a line in a log with who sent it, from which routine or conversation, and why it went out or did not.

There is no push service in between: each paired phone asks for what it has not had yet (`pending`) and says what it showed
(`delivered`), so every phone shows each notification once. A phone may also give a UnifiedPush address on the person's
own push server (a self-hosted ntfy); then each notification sent pushes a small "check now" there (notify/push.py).
"""

import json
import secrets
from collections.abc import Callable
from dataclasses import dataclass
from datetime import datetime, timedelta
from enum import StrEnum
from typing import Any
from zoneinfo import ZoneInfo

from medra.form import holds_notice
from medra.harness.manifest import Permission
from medra.settings import Settings
from medra.wake.gate import Because, Facts, Gate, Kind, rules
from medra.wake.waker import quiet

# A device that is not a paired phone (the admin token, an open development server) fetches under this key.
NO_DEVICE = "open"


class Held(StrEnum):
    """Why a notification did not go out. Each is logged as the row's `reason`."""

    OFF = "off"  # notifications are turned off on the server
    NOT_GRANTED = "not_granted"  # the agent may not use notify, or the person said no to this call
    MUTED = "muted"  # the person muted this agent
    QUIET = "quiet"  # the waking quiet hours
    CAP = "cap"  # the agent sent as many as it may today
    NO_AGENT = "no_agent"  # nobody called it from a turn: only agents notify
    INTERRUPT = "interrupt"  # the learned form says the person prefers fewer interruptions now (medra/form.py)


SENT = "sent"


@dataclass(frozen=True)
class Verdict:
    send: bool
    reason: str  # SENT, or one of Held
    decision: str | None = None  # the gate's decision in its log


def decide_notice(
    *,
    enabled: bool,
    has_agent: bool,
    permission: Permission,
    approved: bool,
    muted: bool,
    now: datetime,
    quiet_hours: str | None,
    sent_today: int,
    cap: int,
    interrupt: bool = False,
) -> Verdict:
    """Whether one notification goes out, and why not when it does not, by the gate's rules for notices (wake/gate.py,
    `RULES[Kind.NOTICE]`), in this order: the server's switch, an agent behind the call, the agent's grant (a call that
    asked goes out only if the person said yes), the person's mute, the quiet hours, then the agent's cap for the day (0 is
    no cap), and last the learned form's wish not to be interrupted now. `NoticeBook.decide` is the same and also logs the decision."""
    verdict = rules(Kind.NOTICE, notice_facts(enabled, has_agent, permission, approved, muted, now, quiet_hours, sent_today, cap, interrupt))
    return Verdict(verdict.go, SENT if verdict.go else Held(str(verdict.rule)))


def notice_facts(enabled: bool, has_agent: bool, permission: Permission, approved: bool, muted: bool, now: datetime, quiet_hours: str | None, sent_today: int, cap: int, interrupt: bool = False) -> Facts:
    return Facts(
        interrupt=interrupt,
        enabled=enabled,
        has_agent=has_agent,
        granted=not (permission is Permission.DENY or (permission is Permission.ASK and not approved)),
        muted=muted,
        quiet=quiet(now, quiet_hours),
        quiet_hours=quiet_hours,
        count_today=sent_today,
        cap=cap,
    )


def clip(text: str, limit: int) -> str:
    """One line, at most [limit] characters, cut at a word with an ellipsis."""
    line = " ".join(str(text).split())
    if len(line) <= limit:
        return line
    cut = line[: limit - 1].rsplit(" ", 1)[0] if " " in line[: limit - 1] else line[: limit - 1]
    return cut.rstrip(" ,.;:") + "…"


class NoticeBook:
    """The log of every notification, the agents the person muted, and the phones' push addresses, in `notify_dir`."""

    def __init__(self, settings: Settings, now: Callable[[], datetime] | None = None):
        self.settings = settings
        zone = ZoneInfo(settings.wake_timezone) if settings.wake_timezone else None
        self.now = now or (lambda: datetime.now(zone) if zone else datetime.now().astimezone())
        self.folder = settings.notify_dir
        self.file = self.folder / "log.jsonl"
        self._written = 0
        # Every notice is decided by the gate, which logs it; the server gives the waker's gate here.
        self.gate = Gate(settings, self.now, notices=self.rows)

    def decide(
        self,
        *,
        agent: str | None,
        because: Because,
        enabled: bool,
        has_agent: bool,
        permission: Permission,
        approved: bool,
        muted: bool,
        sent_today: int,
        cap: int,
        context: dict[str, Any] | None = None,
    ) -> Verdict:
        """Whether one notification goes out, through the gate (logged with what was known then)."""
        now = self.now()
        # The learned form may hold a notice the other rules let through, never a question waiting for the person.
        interrupt = because not in (Because.QUESTION, Because.HAND) and holds_notice(self.settings, now)
        facts = notice_facts(enabled, has_agent, permission, approved, muted, now, self.settings.wake_quiet_hours, sent_today, cap, interrupt)
        verdict = self.gate.decide(Kind.NOTICE, facts, agent=agent, subject="notice", because=because, context=context)
        return Verdict(verdict.go, SENT if verdict.go else Held(str(verdict.rule)), verdict.id)

    # --- the log -----------------------------------------------------------------------------------------------------

    def _merged(self) -> dict[str, dict[str, Any]]:
        """Every notification by id. A later line with the same id adds to it: `delivered` lines add the phone that showed it."""
        out: dict[str, dict[str, Any]] = {}
        if not self.file.exists():
            return out
        for line in self.file.read_text().splitlines():
            try:
                row = json.loads(line)
            except json.JSONDecodeError:
                continue
            if not isinstance(row, dict) or not isinstance(row.get("id"), str):
                continue
            kept = out.setdefault(row["id"], {})
            delivered = {**kept.get("delivered", {}), **(row.get("delivered") or {})}
            kept.update(row)
            kept["delivered"] = delivered
        return {k: v for k, v in out.items() if "at" in v}

    def _write(self, row: dict[str, Any]) -> None:
        self.folder.mkdir(parents=True, exist_ok=True)
        with self.file.open("a") as out:
            out.write(json.dumps(row, ensure_ascii=False) + "\n")
        self._written += 1
        if self._written >= self.settings.notify_log_keep:
            self._compact()

    def _compact(self) -> None:
        self._written = 0
        rows = sorted(self._merged().values(), key=lambda r: r.get("at", ""))[-self.settings.notify_log_keep :]
        temporary = self.file.with_suffix(".tmp")
        temporary.write_text("".join(json.dumps(r, ensure_ascii=False) + "\n" for r in rows))
        temporary.replace(self.file)

    def rows(self, agent: str | None = None, limit: int = 100) -> list[dict[str, Any]]:
        """The log, newest first."""
        # Two in the same second keep the order they were written in.
        found = [r for _, r in sorted(enumerate(self._merged().values()), key=lambda p: (p[1].get("at", ""), p[0]), reverse=True)]
        return [r for r in found if not agent or r.get("agent") == agent][:limit]

    def get(self, notice_id: str) -> dict[str, Any] | None:
        return self._merged().get(notice_id)

    def sent_today(self, agent: str) -> int:
        today = self.now().date().isoformat()
        return sum(1 for r in self._merged().values() if r.get("agent") == agent and r.get("outcome") == SENT and str(r.get("at", "")).startswith(today))

    def cap(self, agent: str) -> int:
        return self.settings.notify_max_per_day_by_agent.get(agent, self.settings.notify_max_per_day)

    def record(self, row: dict[str, Any]) -> dict[str, Any]:
        """Writes a new notification with its verdict and returns it as the log now has it."""
        row = {"id": "n" + secrets.token_hex(6), "at": self.now().isoformat(timespec="seconds"), **row, "delivered": {}}
        self._write(row)
        return self.get(row["id"]) or row

    # --- what a phone fetches ----------------------------------------------------------------------------------------

    def pending(self, device: str, paired: float | None = None) -> list[dict[str, Any]]:
        """What [device] has not shown yet, oldest first: sent, recent enough, and not from before the phone was [paired]."""
        now = self.now()
        since = now - timedelta(hours=self.settings.notify_deliver_hours)
        if paired is not None:
            since = max(since, datetime.fromtimestamp(paired, now.tzinfo))
        out = []
        for row in sorted(self._merged().values(), key=lambda r: r.get("at", "")):
            if row.get("outcome") != SENT or device in row.get("delivered", {}):
                continue
            try:
                at = datetime.fromisoformat(row["at"])
            except ValueError:
                continue
            if at >= since:
                out.append(row)
        return out[: self.settings.notify_fetch_max]

    def delivered(self, device: str, ids: list[str]) -> list[str]:
        """Marks [ids] shown on [device], so it never gets them again. Returns the ids that were known."""
        known = self._merged()
        marked = []
        for notice_id in dict.fromkeys(ids):
            row = known.get(notice_id)
            if row is None:
                continue
            if device not in row.get("delivered", {}):
                self._write({"id": notice_id, "delivered": {device: self.now().isoformat(timespec="seconds")}})
            marked.append(notice_id)
        return marked

    # --- mutes -------------------------------------------------------------------------------------------------------

    def _read(self, name: str, default: Any) -> Any:
        try:
            return json.loads((self.folder / name).read_text())
        except (OSError, json.JSONDecodeError):
            return default

    def _save(self, name: str, value: Any) -> None:
        self.folder.mkdir(parents=True, exist_ok=True)
        temporary = self.folder / (name + ".tmp")
        temporary.write_text(json.dumps(value, indent=2, ensure_ascii=False))
        temporary.replace(self.folder / name)

    def muted_agents(self) -> set[str]:
        found = self._read("mutes.json", [])
        return {str(a) for a in found} if isinstance(found, list) else set()

    def muted(self, agent: str) -> bool:
        return agent in self.muted_agents()

    def mute(self, agent: str, muted: bool) -> bool:
        """Mutes or unmutes [agent] and returns whether it is muted now, as read back."""
        now = self.muted_agents()
        now = now | {agent} if muted else now - {agent}
        self._save("mutes.json", sorted(now))
        return self.muted(agent)

    def muted_routines(self) -> set[str]:
        """The routines whose notifications the person turned off, as `agent:routine`. The routine itself keeps running."""
        found = self._read("routine_mutes.json", [])
        return {str(r) for r in found} if isinstance(found, list) else set()

    def routine_muted(self, agent: str, routine: str | None) -> bool:
        return bool(routine) and f"{agent}:{routine}" in self.muted_routines()

    def mute_routine(self, agent: str, routine: str, muted: bool) -> bool:
        """Mutes or unmutes one routine's notifications and returns whether they are muted now, as read back."""
        key = f"{agent}:{routine}"
        now = self.muted_routines()
        now = now | {key} if muted else now - {key}
        self._save("routine_mutes.json", sorted(now))
        return self.routine_muted(agent, routine)

    # --- push addresses ----------------------------------------------------------------------------------------------

    def endpoints(self) -> dict[str, str]:
        found = self._read("push.json", {})
        return {str(k): str(v) for k, v in found.items()} if isinstance(found, dict) else {}

    def set_endpoint(self, device: str, endpoint: str | None) -> None:
        now = self.endpoints()
        if endpoint:
            now[device] = endpoint
        else:
            now.pop(device, None)
        self._save("push.json", now)
