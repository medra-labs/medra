"""'Lo que sé de ti': the facts the learners found, each with a stable id, where it came from, how sure, and when it was
first and last seen, kept in `learning.dir/facts.json`.

The person can correct a fact (its words or its value: theirs wins from then on, and the learners only bring its "last
seen" up to date) or forget it. A forgotten fact is deleted and its id is kept as forgotten, so the learners do not find it
again until the person allows it; forgetting a whole kind does the same for every fact of that kind.

The facts are also written into one note (`learning.note_names`, in the memory group `learning.note_group`), so every
agent reads them with the notes tools it already has. The note goes through the memory book: what the person changes in
it from Memory counts too. A line they delete forgets its fact, and a line they rewrite corrects it, before the note is
written again (`sync_note`).
"""

import json
import logging
from datetime import datetime, timedelta
from pathlib import Path
from typing import Any

from medra.plural import plural
from medra.learning.store import write_atomic
from medra.memory.book import MemoryBook, NoteError, plain
from medra.settings import Settings
from medra.tools.registry import in_language, language_code

log = logging.getLogger("medra")

FACT_KINDS = {"sleep": "sleep", "routine": "routines", "app": "apps", "day": "day"}  # fact kind: its learner
WRITER = "learning"
SEPARATOR = " · "


class FactError(Exception):
    def __init__(self, message: str, status: int = 400):
        super().__init__(message)
        self.status = status


def words_for(settings: Settings, language: str | None) -> dict[str, str]:
    code = language_code(language)
    return {**settings.learning.words.get("en", {}), **settings.learning.words.get(code, {})}


def joined(items: list[str], last: str) -> str:
    return items[0] if len(items) == 1 else ", ".join(items[:-1]) + last + items[-1]


def hours_text(hours: float) -> str:
    whole = int(hours)
    rest = int(round((hours - whole) * 60))
    if rest == 60:
        whole, rest = whole + 1, 0
    return f"{whole} h {rest:02d}" if rest else f"{whole} h"


def say(fact: dict[str, Any], words: dict[str, str]) -> str:
    """A fact in words, from its value (the person's own words when they corrected them)."""
    person = fact.get("person") or {}
    if person.get("text"):
        return str(person["text"])
    value = {**fact.get("value", {}), **(person.get("value") or {})}
    kind = fact.get("kind")
    try:
        if kind == "sleep":
            return words["sleep"].format(start=value["start"], end=value["end"], hours=hours_text(float(value["hours"])))
        if kind == "routine":
            names = words["weekdays"].split(",")
            slots = [words["slot"].format(days=joined([names[d] for d in s["days"]], words["and"]), time=s["time"]) for s in value["slots"]]
            return words["routine"].format(place=value["place"], slots=joined(slots, words["and"]))
        if kind == "app":
            hours = value.get("hours")
            span = words["hours_range"].format(start=f"{hours[0]:02d}:00", end=f"{hours[1]:02d}:00") if hours else ""
            return words["app"].format(app=value.get("label") or value["app"], minutes=value["minutes"], hours=span).rstrip(", ")
        if kind == "day":
            busy = value["busy"]
            span = words["hours_range"].format(start=f"{busy[0]:02d}:00", end=f"{busy[1]:02d}:00")
            if value.get("weekday_start") and value.get("weekend_start"):
                return words["day"].format(weekday_start=value["weekday_start"], weekend_start=value["weekend_start"], busy=span)
            return words["day_one"].format(start=value.get("weekday_start") or value.get("weekend_start"), busy=span)
    except (KeyError, IndexError, TypeError, ValueError):
        log.warning("the fact %s could not be said", fact.get("id"))
    return str(fact.get("id"))


def said_from(fact: dict[str, Any], words: dict[str, str]) -> str:
    count = fact.get("evidence", 0)
    what = plural(words.get(f"what.{fact.get('kind')}", ""), {"count": count})
    return plural(words["from"], {"count": count}).format(count=count, what=what)


def now_iso(now: datetime) -> str:
    return now.isoformat(timespec="seconds")


class FactBook:
    def __init__(self, settings: Settings, now=None):
        self.settings = settings
        self.path: Path = settings.learning.dir / "facts.json"
        self.now = now or (lambda: datetime.now().astimezone())

    def _read(self) -> dict[str, Any]:
        try:
            raw = json.loads(self.path.read_text())
        except (OSError, ValueError):
            raw = {}
        raw = raw if isinstance(raw, dict) else {}
        return {
            "facts": raw.get("facts") if isinstance(raw.get("facts"), dict) else {},
            "forgotten": raw.get("forgotten") if isinstance(raw.get("forgotten"), dict) else {},
            "forgotten_kinds": raw.get("forgotten_kinds") if isinstance(raw.get("forgotten_kinds"), dict) else {},
            "note": raw.get("note") if isinstance(raw.get("note"), dict) else {},
            "history": [h for h in raw.get("history") or [] if isinstance(h, dict)] if isinstance(raw.get("history"), list) else [],
        }

    def _write(self, data: dict[str, Any]) -> None:
        data["history"] = data.get("history", [])[-self.settings.memory_history_max :]
        write_atomic(self.path, json.dumps(data, indent=2, ensure_ascii=False) + "\n")

    # --- the learners ------------------------------------------------------------------------------------------

    def blocked(self, fact_id: str, kind: str, data: dict[str, Any] | None = None) -> bool:
        data = data or self._read()
        return fact_id in data["forgotten"] or kind in data["forgotten_kinds"]

    def consolidate(self, candidates: list[dict[str, Any]]) -> dict[str, list[str]]:
        """Takes what the learners found: a new fact is added, one already known is brought up to date (the person's
        correction stays), a forgotten one is left out, and a learned fact not seen for `forget_after_days` is dropped."""
        data = self._read()
        now = self.now()
        out: dict[str, list[str]] = {"added": [], "updated": [], "kept_out": [], "dropped": []}
        for c in candidates:
            if self.blocked(c["id"], c["kind"], data):
                out["kept_out"].append(c["id"])
                continue
            old = data["facts"].get(c["id"])
            fact = {**c, "first_seen": old.get("first_seen") if old else now_iso(now), "last_seen": now_iso(now)}
            if old and old.get("person"):
                fact["person"] = old["person"]
            data["facts"][c["id"]] = fact
            out["updated" if old else "added"].append(c["id"])
        oldest = now - timedelta(days=self.settings.learning.forget_after_days)
        for fact_id, fact in list(data["facts"].items()):
            if fact.get("person"):
                continue
            try:
                # A fact the person brought back counts as seen then, so it is not dropped again the same night.
                seen = datetime.fromisoformat(fact.get("restored") or fact.get("last_seen", ""))
            except ValueError:
                seen = oldest - timedelta(days=1)
            if seen < oldest:
                self._retire(data, fact_id, "not_seen")
                out["dropped"].append(fact_id)
        self._write(data)
        return out

    def _retire(self, data: dict[str, Any], fact_id: str, reason: str) -> None:
        """The fact no longer holds. With `memory_invalidate` it goes to the history, with since when it held
        (`valid_from`, when it was first seen), until when (`valid_until`) and why; without, it is deleted."""
        fact = data["facts"].pop(fact_id, None)
        if fact is not None and self.settings.memory_invalidate:
            data["history"].append({**fact, "valid_from": fact.get("first_seen"), "valid_until": now_iso(self.now()), "reason": reason})

    # --- the person ------------------------------------------------------------------------------------------

    def get(self, fact_id: str) -> dict[str, Any]:
        fact = self._read()["facts"].get(fact_id)
        if fact is None:
            raise FactError("there is no such fact", 404)
        return fact

    def correct(self, fact_id: str, text: Any = None, value: Any = None) -> dict[str, Any]:
        """The person's words for a fact, or their value for some of its fields (each one it already has, of the same kind).
        Either wins over what is learned from then on. Empty text and no value goes back to what was learned."""
        data = self._read()
        fact = data["facts"].get(fact_id)
        if fact is None:
            raise FactError("there is no such fact", 404)
        person: dict[str, Any] = {}
        if text is not None:
            if not isinstance(text, str):
                raise FactError("text is text")
            cleaned = " ".join(text.split())
            if len(cleaned) > 300:
                raise FactError("text takes at most 300 characters")
            if cleaned:
                person["text"] = cleaned
        if value is not None:
            if not isinstance(value, dict) or not value:
                raise FactError("value is an object of the fact's fields")
            for key, new in value.items():
                if key not in fact["value"]:
                    raise FactError(f"the fact has no field {key}")
                if type(new) is not type(fact["value"][key]) and not (isinstance(new, (int, float)) and isinstance(fact["value"][key], (int, float))):
                    raise FactError(f"{key} takes the same kind of value it has")
            person["value"] = value
        if person:
            fact["person"] = {**person, "at": now_iso(self.now())}
        else:
            fact.pop("person", None)
        self._write(data)
        return fact

    def forget(self, fact_id: str) -> None:
        """Takes the fact out (to the history, with `memory_invalidate`) and keeps its id as forgotten: it is not learned
        again until the person allows it."""
        data = self._read()
        if fact_id not in data["facts"] and fact_id not in data["forgotten"]:
            raise FactError("there is no such fact", 404)
        self._retire(data, fact_id, "forgotten")
        data["forgotten"][fact_id] = now_iso(self.now())
        self._write(data)

    def restore(self, fact_id: str) -> dict[str, Any]:
        """Brings the fact back from the history as it was when it stopped holding, and it may be learned again. Refused
        while its whole kind is forgotten: the kind is allowed first."""
        data = self._read()
        at = next((i for i in range(len(data["history"]) - 1, -1, -1) if data["history"][i].get("id") == fact_id), None)
        if at is None or fact_id in data["facts"]:
            raise FactError("that fact is not in the history", 404)
        entry = data["history"][at]
        if entry.get("kind") in data["forgotten_kinds"]:
            raise FactError("every fact of that kind is forgotten; allow the kind first", 409)
        data["history"].pop(at)
        fact = {k: v for k, v in entry.items() if k not in ("valid_from", "valid_until", "reason")}
        fact["restored"] = now_iso(self.now())
        data["facts"][fact_id] = fact
        data["forgotten"].pop(fact_id, None)
        self._write(data)
        return fact

    def forget_kind(self, kind: str) -> list[str]:
        if kind not in FACT_KINDS:
            raise FactError(f"the kind is one of: {', '.join(FACT_KINDS)}", 404)
        data = self._read()
        gone = [i for i, f in data["facts"].items() if f.get("kind") == kind]
        for fact_id in gone:
            self._retire(data, fact_id, "forgotten")
        data["forgotten_kinds"][kind] = now_iso(self.now())
        self._write(data)
        return gone

    def allow(self, fact_id: str) -> None:
        """The person allows a forgotten fact again: the next consolidation may learn it."""
        data = self._read()
        if data["forgotten"].pop(fact_id, None) is None:
            raise FactError("that fact is not forgotten", 404)
        self._write(data)

    def allow_kind(self, kind: str) -> None:
        if kind not in FACT_KINDS:
            raise FactError(f"the kind is one of: {', '.join(FACT_KINDS)}", 404)
        data = self._read()
        data["forgotten_kinds"].pop(kind, None)
        self._write(data)

    # --- reading -----------------------------------------------------------------------------------------------

    def row(self, fact: dict[str, Any], words: dict[str, str]) -> dict[str, Any]:
        person = fact.get("person") or {}
        return {
            "id": fact["id"],
            "kind": fact["kind"],
            "text": say(fact, words),
            "from": said_from(fact, words),
            "value": {**fact.get("value", {}), **(person.get("value") or {})},
            "learned_value": fact.get("value", {}),
            "confidence": fact.get("confidence"),
            "sources": sorted(fact.get("sources", {})),
            "evidence": fact.get("evidence"),
            "first_seen": fact.get("first_seen"),
            "last_seen": fact.get("last_seen"),
            "corrected": bool(person),
        }

    def listing(self, language: str | None = None) -> dict[str, Any]:
        data = self._read()
        words = words_for(self.settings, language)
        order = list(FACT_KINDS)
        facts = sorted(data["facts"].values(), key=lambda f: (order.index(f["kind"]) if f.get("kind") in order else 99, f["id"]))
        return {
            "facts": [self.row(f, words) for f in facts],
            "forgotten": sorted(data["forgotten"]),
            "forgotten_kinds": sorted(data["forgotten_kinds"]),
            # The facts that no longer hold, newest first, each with until when it held and why.
            "history": [{**self.row(f, words), "valid_from": f.get("valid_from"), "valid_until": f.get("valid_until"), "reason": f.get("reason")} for f in reversed(data["history"]) if f.get("id") and f.get("kind")],
        }

    # --- the note ---------------------------------------------------------------------------------------------

    def note_name(self, language: str | None, data: dict[str, Any] | None = None) -> str:
        data = data or self._read()
        return data["note"].get("name") or in_language(self.settings.learning.note_names, language) or "What I know about you"

    def sync_note(self, memory: MemoryBook, language: str | None) -> str:
        """Takes in what the person changed in the note from Memory (a deleted line forgets its fact, a rewritten one
        corrects it), then writes the note again from the facts. Returns the note's name."""
        data = self._read()
        name = self.note_name(language, data)
        written: dict[str, str] = data["note"].get("lines") or {}
        by_line = {plain(line): fact_id for fact_id, line in written.items()}
        settled: set[str] = set()
        for change in memory.person_removed(name):
            fact_id = by_line.get(change.get("plain", ""))
            if fact_id is None:
                continue
            settled.add(change["plain"])
            try:
                if change.get("now") is None:
                    self.forget(fact_id)
                else:
                    text = str(change["now"]).strip().removeprefix("- ").removeprefix("* ")
                    self.correct(fact_id, text=text.rsplit(SEPARATOR, 1)[0] if SEPARATOR in text else text)
            except FactError:
                continue
        memory.settle_removed(name, settled)
        data = self._read()
        rows = self.listing(language)["facts"]
        lines = {r["id"]: f"- {r['text']}{SEPARATOR}{r['from']}" for r in rows}
        if not lines and not memory.exists(name):
            return name
        try:
            memory.agent_sets(name, list(lines.values()), WRITER, self.settings.learning.note_group, ids=list(lines))
        except NoteError:
            log.warning("the note of facts %s could not be written", name)
            return name
        data["note"] = {"name": name, "lines": lines, "language": language_code(language) or None}
        self._write(data)
        return name
