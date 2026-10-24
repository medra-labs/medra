"""Conversation digests: a short summary of each finished conversation, the episodic layer of memory (docs/plans/
phase-1-memory.md, batch 4).

Once a night, inside learning's consolidation and after the learners, `Digests.night` reads the conversations with a
`done` since the last digested `seq` of each one (kept in `episodes/state.json`), within `memory_digest.look_back_days`.
It skips incognito ones (medra/incognito.py) whatever the settings say, those still running and those with fewer than
`memory_digest.min_messages` messages in the new part, sums each one up with the `memory` role (`memory_model`, the
titler's model unless the person chose another) and appends a line to `episodes/<day>.jsonl`:
`{conversation, agent, summary, from_seq, to_seq, at}`. Every conversation goes through the gate (`Kind.DIGEST`), which
holds the rest once `max_per_night` is reached; those wait for the next night. Nothing runs while `memory_digest.on` is off.

What was digested is kept per conversation, so a restart, a second run the same night or a failed summary never writes the
same part twice, and a conversation that goes on later gets a summary of its new part.

When the person deletes a conversation, `forget` takes every summary of it out of the day files and keeps its id in the
state as forgotten, so it is never summed up again.
"""

import asyncio
import json
import logging
from collections.abc import Callable
from dataclasses import dataclass
from datetime import datetime, timedelta
from pathlib import Path
from typing import Any

from medra.harness.runs import ID, Runs
from medra.incognito import is_incognito
from medra.learning.store import write_atomic
from medra.profile import profile_prompt
from medra.providers.fallback import Restart
from medra.settings import Settings
from medra.wake.gate import Because, Facts, Kind, rules

log = logging.getLogger("medra")


@dataclass(frozen=True)
class Part:
    """The part of a conversation not digested yet, up to its last `done`."""

    conversation: str
    agent: str | None
    from_seq: int
    to_seq: int
    messages: list[tuple[str, str]]  # (who, text): "person" or "medra"


def parse(value: Any) -> datetime | None:
    try:
        return datetime.fromisoformat(str(value))
    except (TypeError, ValueError):
        return None


def part_of(conversation: str, events: list[dict[str, Any]], after: int, since: datetime) -> Part | None:
    """The events after seq [after] that happened from [since] on, up to the last `done` among them, as the person's
    messages and the answers that closed them. None when no turn ended there."""
    fresh = [e for e in events if isinstance(e.get("seq"), int) and e["seq"] > after and (parse(e.get("at")) or since) >= since]
    last_done = next((e["seq"] for e in reversed(fresh) if e.get("type") == "done"), None)
    if last_done is None:
        return None
    fresh = [e for e in fresh if e["seq"] <= last_done]
    messages: list[tuple[str, str]] = []
    agent = None
    for e in fresh:
        if e.get("type") == "message" and not e.get("parent"):
            messages.append(("person", str(e.get("text") or "")))
            agent = e.get("agent") if isinstance(e.get("agent"), str) and e.get("agent") else agent
        elif e.get("type") == "done" and not e.get("parent"):
            messages.append(("medra", str(e.get("text") or "")))
    if agent is None:  # the new part goes on a conversation started before it: its first message says whose it is
        agent = next((e.get("agent") for e in events if e.get("type") == "message" and isinstance(e.get("agent"), str) and e.get("agent")), None)
    return Part(conversation, agent, fresh[0]["seq"], last_done, messages)


class Digests:
    """The digests of the conversations kept in [runs]' folder, written in [folder] (`memory_digest.dir`, or `episodes`
    inside memory_dir). [provider_of] gives the `memory` role's route; None means nothing is summed up."""

    def __init__(self, settings: Settings, runs: Runs, folder: Path, provider_of: Callable[[], Any] | None, now: Callable[[], datetime], gate: Any = None):
        self.settings = settings
        self.runs = runs
        self.folder = folder
        self.provider_of = provider_of
        self.now = now
        self.gate = gate
        self.lock = asyncio.Lock()

    # --- what was digested ----------------------------------------------------------------------------------------

    @property
    def on(self) -> bool:
        return self.settings.memory_digest.on

    def _state_file(self) -> dict[str, Any]:
        try:
            data = json.loads((self.folder / "state.json").read_text())
        except (OSError, ValueError):
            return {}
        return data if isinstance(data, dict) else {}

    def state(self) -> dict[str, int]:
        """The last digested seq of each conversation."""
        seqs = self._state_file().get("seq")
        return {k: v for k, v in seqs.items() if isinstance(k, str) and isinstance(v, int)} if isinstance(seqs, dict) else {}

    def forgotten(self) -> set[str]:
        """The conversations the person deleted: never summed up again."""
        gone = self._state_file().get("forgotten")
        return {c for c in gone if isinstance(c, str)} if isinstance(gone, list) else set()

    def _save_state(self, seqs: dict[str, int], forgotten: set[str]) -> None:
        self.folder.mkdir(parents=True, exist_ok=True)
        write_atomic(self.folder / "state.json", json.dumps({"seq": seqs, "forgotten": sorted(forgotten)}, indent=1, sort_keys=True) + "\n")

    def _mark(self, conversation: str, seq: int) -> None:
        seqs = self.state()
        seqs[conversation] = max(seq, seqs.get(conversation, 0))
        self._save_state(seqs, self.forgotten())

    def forget(self, conversation: str) -> int:
        """The person deleted [conversation]: every summary of it leaves the day files, and it is never summed up again.
        Returns how many summaries went."""
        gone = 0
        for path in sorted(self.folder.glob("*.jsonl")) if self.folder.is_dir() else []:
            try:
                lines = path.read_text(encoding="utf-8").splitlines()
            except OSError:
                continue
            kept = []
            for line in lines:
                try:
                    row = json.loads(line)
                except ValueError:
                    row = None
                if isinstance(row, dict) and row.get("conversation") == conversation:
                    gone += 1
                else:
                    kept.append(line)
            if len(kept) != len(lines):
                if kept:
                    write_atomic(path, "\n".join(kept) + "\n")
                else:
                    path.unlink(missing_ok=True)
        seqs = self.state()
        seqs.pop(conversation, None)
        if ID.match(conversation):
            self._save_state(seqs, self.forgotten() | {conversation})
        return gone

    def recent(self, days: int) -> list[dict[str, Any]]:
        """The summaries written in the last [days] days, oldest first."""
        today = self.now().date()
        out: list[dict[str, Any]] = []
        for back in range(days - 1, -1, -1):
            out += self.episodes((today - timedelta(days=back)).isoformat())
        return out

    def day_file(self, day: str) -> Path:
        return self.folder / f"{day}.jsonl"

    def episodes(self, day: str) -> list[dict[str, Any]]:
        """The digests written on [day]."""
        out = []
        try:
            lines = self.day_file(day).read_text().splitlines()
        except OSError:
            return out
        for line in lines:
            try:
                row = json.loads(line)
            except ValueError:
                continue
            if isinstance(row, dict):
                out.append(row)
        return out

    # --- which conversations ----------------------------------------------------------------------------------------

    def pending(self) -> list[Part]:
        """The parts to digest now, oldest first: never an incognito conversation, one still running or one whose new part
        has fewer than `min_messages` messages."""
        folder = self.runs.folder
        if not folder.is_dir():
            return []
        d = self.settings.memory_digest
        since = self.now() - timedelta(days=d.look_back_days)
        seqs = self.state()
        forgotten = self.forgotten()
        found: list[tuple[int, Part]] = []
        for path in folder.glob("*/events.jsonl"):
            conversation = path.parent.name
            if not ID.match(conversation) or conversation in forgotten or is_incognito(folder, conversation) or self.runs.running(conversation) is not None:
                continue
            events = Runs._read(path)
            part = part_of(conversation, events, seqs.get(conversation, 0), since)
            if part is None or len(part.messages) < d.min_messages:
                continue
            ended = next((parse(e.get("at")) for e in events if e.get("seq") == part.to_seq), None)
            found.append((int(ended.timestamp()) if ended else 0, part))
        return [p for _, p in sorted(found, key=lambda x: (x[0], x[1].conversation))]

    # --- the night's work -------------------------------------------------------------------------------------------

    async def night(self, by_hand: bool = False) -> dict[str, Any]:
        """Digests what is pending, each conversation decided by the gate, until the night's cap. Returns what was written
        and what was held for the next night."""
        if not self.on:
            return {"digested": [], "held": 0, "failed": []}
        async with self.lock:
            cap = self.settings.memory_digest.max_per_night
            digested: list[str] = []
            failed: list[str] = []
            parts = self.pending()
            held = 0
            for i, part in enumerate(parts):
                if not self.decide(part, len(digested), cap, by_hand):
                    held = len(parts) - i
                    break
                if is_incognito(self.runs.folder, part.conversation):  # checked again: it may have turned so since
                    continue
                summary = await self.summarise(part)
                if summary is None:
                    failed.append(part.conversation)
                    continue
                if part.conversation in self.forgotten():  # deleted while it was being summed up
                    continue
                self.write(part, summary)
                digested.append(part.conversation)
            return {"digested": digested, "held": held, "failed": failed}

    def decide(self, part: Part, count: int, cap: int, by_hand: bool) -> bool:
        """Whether [part] is digested now, by the gate's rules for a digest (off, the night's cap). Without a gate, the same rules."""
        facts = Facts(enabled=self.on, count_today=count, cap=cap)
        if self.gate is None:
            return rules(Kind.DIGEST, facts, by_hand).go
        verdict = self.gate.decide(
            Kind.DIGEST,
            facts,
            agent=None,
            subject="digest",
            because=Because.HAND if by_hand else Because.SCHEDULE,
            by_hand=by_hand,
            context={"routine": "learning", "conversation": part.conversation, "messages": len(part.messages)},
        )
        return verdict.go

    def transcript(self, part: Part) -> str:
        """The part as the model reads it, its latest end kept when it is longer than `max_chars`."""
        words = self.settings.memory_digest.speakers
        text = "\n\n".join(f"{words.get(who, who)}: {said.strip()}" for who, said in part.messages if said.strip())
        limit = self.settings.memory_digest.max_chars
        return text if len(text) <= limit else text[-limit:]

    async def summarise(self, part: Part) -> str | None:
        """The `memory` role's summary of [part], or None when there is no model, it fails, takes too long or says nothing."""
        if self.provider_of is None:
            return None
        s = self.settings
        try:
            ref = s.models[s.memory_model]
            provider = self.provider_of()
            messages = [{"role": "system", "content": "\n\n".join(p for p in (s.prompts.digest, profile_prompt(s, "memory")) if p)}, {"role": "user", "content": self.transcript(part)}]
            text = ""
            async with asyncio.timeout(s.memory_digest.timeout_seconds):
                async for item in provider.stream(messages, model=ref.model, temperature=ref.temperature):
                    if isinstance(item, str):
                        text += item
                    elif isinstance(item, Restart):
                        text = ""
        except Exception:
            log.warning("summing up the conversation %s failed", part.conversation, exc_info=True)
            return None
        text = " ".join(text.split())
        return text or None

    def write(self, part: Part, summary: str) -> dict[str, Any]:
        """Appends the digest to the day's file, once: a line for the same part already there (a restart between writing it
        and marking it) is not written again. Then the part is marked digested."""
        now = self.now()
        day = now.date().isoformat()
        row = {"conversation": part.conversation, "agent": part.agent, "summary": summary, "from_seq": part.from_seq, "to_seq": part.to_seq, "at": now.isoformat(timespec="seconds")}
        if not any(r.get("conversation") == part.conversation and r.get("to_seq") == part.to_seq for r in self.episodes(day)):
            self.folder.mkdir(parents=True, exist_ok=True)
            with self.day_file(day).open("a", encoding="utf-8") as out:
                out.write(json.dumps(row, ensure_ascii=False) + "\n")
        self._mark(part.conversation, part.to_seq)
        return row
