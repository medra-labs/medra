"""Note proposals: from each conversation summary, the model proposes changes to the person's notes, and the person decides
(docs/plans/phase-1-memory.md, batch 5; docs/USER_MODEL.md, "Dimensions and notes").

Once a night, after the summaries (memory/digest.py), `NoteProposals.night` reads each summary not read yet, within
`memory_proposals.look_back_days`, gathers the lines of the notes that may touch it (the words of the summary, searched in
the notes as `notes_search` does) and asks the `memory` role for Mem0's four operations as JSON: `add` a line, `update` a
line, `invalidate` a line, or `none`. Each one left after the checks is kept in `proposals.json` (`memory_proposals.file`):
`{id, op, note, line, new, reason, source: {conversation, seq, agent}, untrusted, state, made}`. Nothing is written to a
note until the person accepts it (`accept`, with their own words if they changed it), and then it goes through the memory
book as a line that came from the proposal, read back before it is reported. A rejected proposal is never proposed again.
A conversation whose turns used a tool that brings in outside content (the web, a file, a connection: mail, notifications)
marks its proposals `untrusted`.

With `talk_notes.on` the model may also propose lines for the note on how to talk to the person (talk_notes.py), the same
way and with the same origin. No proposed line, for any note, may say what the person believes or wants to hear
(`refused_line`). With `talk_notes.annotate` and the learned form on, the model may also read an ambiguous signal of the
conversation into a dimension (`{"op": "signal", ...}`): that goes to the form's update path (`FormStore.annotate`), never
to the profile, and not from a conversation marked untrusted.

Every summary goes through the gate (`Kind.PROPOSAL`), which holds the rest once the night's `max_per_night` proposals are
made; those wait for the next night. A proposal waits `expire_days` for the person and then is no longer shown. When the
person deletes a conversation (`forget`), its proposals go, and only a hash of what they rejected stays, so it is not
proposed again.
"""

import asyncio
import fnmatch
import hashlib
import json
import logging
import re
import secrets
from collections.abc import Callable
from datetime import datetime, timedelta
from pathlib import Path
from typing import Any

from medra.harness.runs import Runs
from medra.learning.store import write_atomic
from medra.memory.book import PROPOSAL, MemoryBook, NoteError, plain
from medra.form import person_prompt
from medra.talk_notes import refused_line
from medra.providers.fallback import Restart
from medra.settings import Settings
from medra.wake.gate import Because, Facts, Kind, rules

log = logging.getLogger("medra")

ADD = "add"
UPDATE = "update"
INVALIDATE = "invalidate"
NONE = "none"
SIGNAL = "signal"  # a reading of an ambiguous signal into a dimension of the learned form, not a change to a note
OPS = (ADD, UPDATE, INVALIDATE)
# Other names a model may use for the same operations (Mem0's own words among them).
ALIASES = {"delete": INVALIDATE, "remove": INVALIDATE, "noop": NONE, "nothing": NONE, "edit": UPDATE}

WAITING = "proposed"
ACCEPTED = "accepted"
REJECTED = "rejected"
EXPIRED = "expired"
ANSWERS = {"accept": ACCEPTED, "reject": REJECTED}


class ProposalError(Exception):
    def __init__(self, message: str, status: int = 400):
        super().__init__(message)
        self.status = status


def key_of(op: str, note: str, line: str | None, new: str | None) -> str:
    """What makes two proposals the same one: the operation, the note and the lines as compared (`plain`)."""
    text = "|".join((op, note.strip().lower(), plain(line or ""), plain(new or "")))
    return hashlib.sha256(text.encode()).hexdigest()[:20]


def answer_of(text: str) -> list[dict[str, Any]]:
    """The proposals in the model's answer: `{"proposals": [...]}` or a bare list, inside a code fence or not. Nothing
    when it is not JSON."""
    text = text.strip()
    fenced = re.search(r"```(?:json)?\s*(.*?)```", text, re.S)
    if fenced:
        text = fenced.group(1).strip()
    starts = [i for i in (text.find("{"), text.find("[")) if i >= 0]
    if not starts:
        return []
    try:
        data, _ = json.JSONDecoder().raw_decode(text[min(starts) :])
    except ValueError:
        return []
    rows = data.get("proposals") if isinstance(data, dict) else data
    return [r for r in rows if isinstance(r, dict)] if isinstance(rows, list) else []


def used_outside(events: list[dict[str, Any]], patterns: list[str]) -> bool:
    """Whether a step in [events] used a tool whose name matches one of [patterns] (`memory_proposals.untrusted_tools`)."""
    for event in events:
        if event.get("type") != "step":
            continue
        try:
            tool = json.loads(event.get("text") or "{}").get("tool")
        except (ValueError, AttributeError):
            continue
        if isinstance(tool, str) and any(fnmatch.fnmatchcase(tool, p) for p in patterns):
            return True
    return False


class NoteProposals:
    """The proposals for the notes in [memory], made from the summaries [digests] keeps. [provider_of] gives the `memory`
    role's route; None means nothing is proposed. [left_out] names the notes nothing is proposed for (the facts' note,
    which the learners keep)."""

    def __init__(
        self,
        settings: Settings,
        memory: MemoryBook,
        digests: Any,
        provider_of: Callable[[], Any] | None,
        now: Callable[[], datetime],
        gate: Any = None,
        left_out: Callable[[], set[str]] = lambda: set(),
        note_written: Callable[[str], None] = lambda name: None,
        annotate: Callable[..., list[str]] | None = None,
    ):
        self.settings = settings
        self.memory = memory
        self.digests = digests
        self.provider_of = provider_of
        self.now = now
        self.gate = gate
        self.left_out = left_out
        self.note_written = note_written
        # The learned form's update for a reading of an ambiguous signal (FormStore.annotate); None reads nothing.
        self.annotate = annotate
        self.lock = asyncio.Lock()

    @property
    def on(self) -> bool:
        return self.settings.memory_proposals.on

    @property
    def file(self) -> Path:
        return self.settings.memory_proposals.file or self.memory.meta_dir / "proposals.json"

    # --- what is kept -----------------------------------------------------------------------------------------------

    def _read(self) -> dict[str, Any]:
        try:
            data = json.loads(self.file.read_text(encoding="utf-8"))
        except (OSError, ValueError):
            data = {}
        data = data if isinstance(data, dict) else {}
        rows = data.get("proposals")
        seen = data.get("seen")
        refused = data.get("refused")
        return {
            "proposals": [r for r in rows if isinstance(r, dict)] if isinstance(rows, list) else [],
            "seen": {k: v for k, v in seen.items() if isinstance(k, str) and isinstance(v, int)} if isinstance(seen, dict) else {},
            "refused": [k for k in refused if isinstance(k, str)] if isinstance(refused, list) else [],
        }

    def _save(self, data: dict[str, Any]) -> None:
        keep = self.settings.memory_proposals.keep_decided
        decided = [p.get("id") for p in data["proposals"] if p.get("state") != WAITING]
        dropped = set(decided[: max(0, len(decided) - keep)])
        data["proposals"] = [p for p in data["proposals"] if p.get("state") == WAITING or p.get("id") not in dropped]
        data["refused"] = data["refused"][-keep:] if keep else []
        write_atomic(self.file, json.dumps(data, ensure_ascii=False, indent=1) + "\n")

    def _expire(self, data: dict[str, Any]) -> bool:
        """Proposals that waited longer than `expire_days` stop waiting. True when any did."""
        limit = self.now() - timedelta(days=self.settings.memory_proposals.expire_days)
        changed = False
        for p in data["proposals"]:
            made = _parse(p.get("made"))
            if p.get("state") == WAITING and made is not None and made < limit:
                p["state"], p["decided"] = EXPIRED, self.now().isoformat(timespec="seconds")
                changed = True
        return changed

    def listing(self) -> list[dict[str, Any]]:
        """The proposals waiting for the person, newest first."""
        data = self._read()
        if self._expire(data):
            self._save(data)
        return sorted((p for p in data["proposals"] if p.get("state") == WAITING), key=lambda p: str(p.get("made") or ""), reverse=True)

    def get(self, id: str) -> dict[str, Any] | None:
        return next((p for p in self._read()["proposals"] if p.get("id") == id), None)

    def expires(self, proposal: dict[str, Any]) -> str | None:
        made = _parse(proposal.get("made"))
        return (made + timedelta(days=self.settings.memory_proposals.expire_days)).isoformat(timespec="seconds") if made else None

    # --- what the model reads -----------------------------------------------------------------------------------------

    def notes(self) -> list[str]:
        """The notes a proposal may be for: the person's memory, without an app's data or the notes left out."""
        out = self.left_out()
        return [row["name"] for row in self.memory.listing() if row["name"] not in out]

    def related(self, summary: str, notes: list[str]) -> list[tuple[str, str]]:
        """The lines of [notes] with a word that starts as a word of [summary] does (its first `min_word_chars` letters, so
        "training" finds "trains"), at most `max_related`."""
        config = self.settings.memory_proposals
        size = config.min_word_chars
        stems = {w[:size] for w in re.findall(r"\w+", summary.lower()) if len(w) >= size}
        found: list[tuple[str, str]] = []
        for name in notes:
            for line in self.memory.read(name).splitlines():
                if len(found) >= config.max_related:
                    return found
                if line.strip() and any(w[:size] in stems for w in re.findall(r"\w+", line.lower()) if len(w) >= size):
                    found.append((name, line.strip()))
        return found

    def told(self, summary: str) -> list[dict[str, str]]:
        """What the model is given for one summary."""
        s = self.settings
        notes = self.notes()
        lines = self.related(summary, notes)
        shown = s.prompts.memory_proposals_input.format(
            summary=summary.strip(),
            notes=", ".join(notes) or "-",
            lines="\n".join(f"- {name}: {line}" for name, line in lines) or "-",
        )
        return [{"role": "system", "content": "\n\n".join(p for p in (s.prompts.memory_proposals, *self.also_told(), person_prompt(s, "memory")) if p)}, {"role": "user", "content": shown}]

    def reads_signals(self) -> bool:
        s = self.settings
        return self.annotate is not None and s.talk_notes.annotate and s.form.on and s.talk_notes.max_annotations > 0

    def also_told(self) -> list[str]:
        """What the model is told besides the proposals to the notes: the note on how to talk to the person, and the
        dimensions it may read an ambiguous signal into, each only while it is on."""
        s = self.settings
        out = []
        if s.talk_notes.on:
            out.append(s.prompts.memory_proposals_talk.replace("{note}", s.talk_notes.note))
        if self.reads_signals():
            dims = "; ".join(f"{d.id} (high: {d.high})" for d in s.form.dimensions)
            out.append(s.prompts.memory_proposals_signals.replace("{dimensions}", dims))
        return out

    async def ask(self, summary: str) -> list[dict[str, Any]] | None:
        """The model's proposals for [summary], or None when there is no model, it fails or takes too long."""
        if self.provider_of is None:
            return None
        s = self.settings
        try:
            ref = s.models[s.memory_model]
            provider = self.provider_of()
            text = ""
            async with asyncio.timeout(s.memory_proposals.timeout_seconds):
                async for item in provider.stream(self.told(summary), model=ref.model, temperature=ref.temperature):
                    if isinstance(item, str):
                        text += item
                    elif isinstance(item, Restart):
                        text = ""
        except Exception:
            log.warning("proposing changes to the notes failed", exc_info=True)
            return None
        return answer_of(text)

    # --- which proposals are kept -----------------------------------------------------------------------------------

    def check(self, raw: dict[str, Any], data: dict[str, Any]) -> dict[str, Any] | None:
        """[raw] as a proposal, or None when it is nothing, says nothing new, names a note or a line that is not there,
        brings back what the person removed, or was proposed (or rejected) before."""
        config = self.settings.memory_proposals
        op = str(raw.get("op") or "").strip().lower()
        op = ALIASES.get(op, op)
        if op not in OPS:
            return None
        note = str(raw.get("note") or "").strip()
        if not note or self.memory.path(note) is None or note in self.left_out() or note in self.memory.hidden():
            return None
        new = " ".join(str(raw.get("new") or "").split()) or None
        line = " ".join(str(raw.get("line") or "").split()) or None
        if op in (ADD, UPDATE) and (new is None or len(new) > config.max_line_chars or refused_line(self.settings, new)):
            return None
        lines = self.memory.read(note).splitlines() if self.memory.exists(note) else []
        keys = {plain(kept): kept for kept in lines if plain(kept)}
        removed = {r["plain"] for r in self.memory.person_removed(note)}
        if op in (UPDATE, INVALIDATE):
            if line is None or plain(line) not in keys:
                return None
            line = keys[plain(line)].strip()
        else:
            line = None
        if op == ADD and (plain(new) in keys or plain(new) in removed):
            return None
        if op == UPDATE and (plain(new) == plain(line) or plain(new) in removed or plain(new) in keys):
            return None
        key = key_of(op, note, line, new)
        if key in data["refused"] or any(p.get("key") == key and p.get("state") in (WAITING, ACCEPTED) for p in data["proposals"]):
            return None
        reason = " ".join(str(raw.get("reason") or "").split())[: config.max_line_chars] or None
        return {"op": op, "note": note, "line": line, "new": new if op != INVALIDATE else None, "reason": reason, "key": key}

    # --- the night's work -------------------------------------------------------------------------------------------

    def pending(self) -> list[dict[str, Any]]:
        """The summaries not read for proposals yet, oldest first."""
        seen = self._read()["seen"]
        forgotten = self.digests.forgotten()
        rows = self.digests.recent(self.settings.memory_proposals.look_back_days)
        return [r for r in rows if isinstance(r.get("conversation"), str) and isinstance(r.get("to_seq"), int) and r["conversation"] not in forgotten and r["to_seq"] > seen.get(r["conversation"], 0)]

    def untrusted(self, row: dict[str, Any]) -> bool:
        """Whether the part of the conversation [row] sums up used a tool that brings in outside content."""
        runs: Runs = self.digests.runs
        path = runs.folder / row["conversation"] / "events.jsonl"
        if not path.is_file():
            return False
        lo, hi = int(row.get("from_seq") or 0), int(row["to_seq"])
        events = [e for e in Runs._read(path) if isinstance(e.get("seq"), int) and lo <= e["seq"] <= hi]
        return used_outside(events, self.settings.memory_proposals.untrusted_tools)

    async def night(self, by_hand: bool = False) -> dict[str, Any]:
        """Reads each new summary, decided by the gate, until the night's cap of proposals. Returns the ids proposed, how
        many summaries were read, how many were held and which conversations failed."""
        if not self.on:
            return {"proposed": [], "read": 0, "held": 0, "failed": [], "annotated": []}
        async with self.lock:
            cap = self.settings.memory_proposals.max_per_night
            proposed: list[str] = []
            failed: list[str] = []
            annotated: list[str] = []
            read = 0
            rows = self.pending()
            held = 0
            for i, row in enumerate(rows):
                if not self.decide(row, len(proposed), cap, by_hand):
                    held = len(rows) - i
                    break
                answer = await self.ask(str(row.get("summary") or ""))
                if answer is None:
                    failed.append(row["conversation"])
                    continue
                if row["conversation"] in self.digests.forgotten():  # deleted while the model read it
                    continue
                read += 1
                untrusted = self.untrusted(row)
                if not untrusted:
                    annotated += self.read_signals(row, answer)
                data = self._read()
                for raw in answer:
                    if len(proposed) >= cap:
                        break
                    checked = self.check(raw, data)
                    if checked is None:
                        continue
                    proposal = {
                        "id": "np" + secrets.token_hex(6),
                        **checked,
                        "source": {"conversation": row["conversation"], "seq": row["to_seq"], "agent": row.get("agent")},
                        "untrusted": untrusted,
                        "state": WAITING,
                        "made": self.now().isoformat(timespec="seconds"),
                    }
                    data["proposals"].append(proposal)
                    proposed.append(proposal["id"])
                data["seen"][row["conversation"]] = max(row["to_seq"], data["seen"].get(row["conversation"], 0))
                self._save(data)
            return {"proposed": proposed, "read": read, "held": held, "failed": failed, "annotated": annotated}

    def read_signals(self, row: dict[str, Any], answer: list[dict[str, Any]]) -> list[str]:
        """The model's readings of ambiguous signals in [row]'s conversation, through the learned form's update, at most
        `talk_notes.max_annotations` and one per dimension. Returns the dimensions moved."""
        if not self.reads_signals():
            return []
        moved: list[str] = []
        for raw in answer:
            if len(moved) >= self.settings.talk_notes.max_annotations:
                break
            if str(raw.get("op") or "").strip().lower() != SIGNAL:
                continue
            dimension = str(raw.get("dimension") or "").strip()
            if dimension in moved:
                continue
            seen = f"annotation|{row['conversation']}|{row['to_seq']}|{dimension}"
            moved += self.annotate(dimension, str(raw.get("toward") or "").strip().lower(), raw.get("confidence"), self.now(), seen)
        return moved

    def decide(self, row: dict[str, Any], count: int, cap: int, by_hand: bool) -> bool:
        """Whether [row] is read now, by the gate's rules for a proposal (off, the night's cap). Without a gate, the same rules."""
        facts = Facts(enabled=self.on, count_today=count, cap=cap)
        if self.gate is None:
            return rules(Kind.PROPOSAL, facts, by_hand).go
        verdict = self.gate.decide(
            Kind.PROPOSAL,
            facts,
            agent=None,
            subject="proposal",
            because=Because.HAND if by_hand else Because.SCHEDULE,
            by_hand=by_hand,
            context={"routine": "learning", "conversation": row["conversation"]},
        )
        return verdict.go

    # --- what the person decides ------------------------------------------------------------------------------------

    def decide_proposal(self, id: str, answer: str, text: str | None = None) -> dict[str, Any]:
        """The person's answer to proposal [id]: `accept` (with [text], their own words for the new line) or `reject`."""
        if answer not in ANSWERS:
            raise ProposalError("the answer is accept or reject", 404)
        if text is not None and not isinstance(text, str):
            raise ProposalError("text is text")
        return self.accept(id, text) if answer == "accept" else self.reject(id)

    def _waiting(self, data: dict[str, Any], id: str) -> dict[str, Any]:
        self._expire(data)
        found = next((p for p in data["proposals"] if p.get("id") == id), None)
        if found is None:
            raise ProposalError("there is no such proposal", 404)
        if found.get("state") != WAITING:
            raise ProposalError(f"that proposal is {found.get('state')} already", 409)
        return found

    def accept(self, id: str, text: str | None = None) -> dict[str, Any]:
        """Writes proposal [id] to its note through the memory book, as a line that came from it, and answers with the
        proposal once the note reads back as changed."""
        data = self._read()
        p = self._waiting(data, id)
        new = p.get("new")
        if text is not None:
            if p["op"] == INVALIDATE:
                raise ProposalError("a line that no longer holds takes no new words")
            new = " ".join(text.split())
            if not new:
                raise ProposalError("a line needs some text")
            if len(new) > self.settings.memory_proposals.max_line_chars:
                raise ProposalError("the line is too long")
        note = p["note"]
        before = self.memory.read(note).splitlines() if self.memory.exists(note) else []
        if p["op"] == ADD and any(plain(kept) == plain(new) for kept in before):
            applied = next(kept for kept in before if plain(kept) == plain(new))  # already there: nothing to write
        else:
            try:
                applied = self.memory.proposal_applies(note, p["op"], p.get("line"), new, id)
            except NoteError as error:
                raise ProposalError(str(error), error.status) from None
            self._read_back(p, applied)
            self.note_written(note)
        p.update({"state": ACCEPTED, "decided": self.now().isoformat(timespec="seconds"), "applied": applied, **({"edited": True} if text is not None and new != p.get("new") else {})})
        self._save(data)
        return p

    def _read_back(self, p: dict[str, Any], applied: str | None) -> None:
        """The note as it is on disk shows the change, with the proposal as the line's origin."""
        note = self.memory.note(p["note"])
        if p["op"] == INVALIDATE:
            ok = all(plain(kept) != plain(p["line"]) for kept in note["lines"]) and any(h.get("plain") == plain(p["line"]) for h in note["history"])
        else:
            at = next((i for i, kept in enumerate(note["lines"]) if kept == applied), None)
            origin = note["origins"][at] if at is not None else None
            ok = at is not None and (origin is None or (origin.get("source") or {}).get("kind") == PROPOSAL)
        if not ok:
            raise ProposalError("the note was changed but does not show it", 500)

    def reject(self, id: str) -> dict[str, Any]:
        """The person rejects proposal [id]: nothing is written, and the same change is never proposed again."""
        data = self._read()
        p = self._waiting(data, id)
        p.update({"state": REJECTED, "decided": self.now().isoformat(timespec="seconds")})
        if p.get("key") and p["key"] not in data["refused"]:
            data["refused"].append(p["key"])
        self._save(data)
        return p

    def forget(self, conversation: str) -> int:
        """The person deleted [conversation]: every proposal made from it goes, decided or not. What they rejected stays as
        a hash only, so it is not proposed again. Returns how many went."""
        data = self._read()
        kept = [p for p in data["proposals"] if (p.get("source") or {}).get("conversation") != conversation]
        gone = len(data["proposals"]) - len(kept)
        if not gone and conversation not in data["seen"]:
            return 0
        data["proposals"] = kept
        data["seen"].pop(conversation, None)
        self._save(data)
        return gone


def _parse(value: Any) -> datetime | None:
    try:
        return datetime.fromisoformat(str(value))
    except (TypeError, ValueError):
        return None
