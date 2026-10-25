"""One view of everything Medra knows about the person ("Lo que sé de ti", docs/plans/phase-1-memory.md, batch 2): the
facts the learners found, the preferences the person gave, the lines of their notes, what is proposed to them and the
dimensions of the learned form (each a slider: where it stands, how sure, why and in which contexts), each with where it
came from and while it held.

Every item has one shape, made by one function (`item_of`): `{kind, id, text, origin, valid_from, valid_until, state,
actions, context}`. `origin` is `{kind, id, agent}` with a kind of `memory.book.SOURCES`; `context` holds what only that
kind has (the note and group of a line, the value of a fact). What an item offers comes from one table (`OFFERS`), by kind
and state, and every change goes through `apply`, which routes it to the memory book, the fact book or the profile and
answers with the item as it is read back from disk.

Ids: a fact and a preference keep their own; a note line is `<note>:<hash of its plain>`, so a line in the note and the
same line in its history share one id (and two lines with the same `plain` share one, as they share one record).
"""

import hashlib
from collections.abc import Callable
from datetime import datetime, timedelta
from typing import Any

from medra.plural import plural
from medra.learning.facts import FACT_KINDS, FactBook, FactError
from medra.learning.naming import CONFIRMED, FORGOTTEN, NAME_MODEL, NOT_PLACE, PlacesError, answer_place, asks_now
from medra.learning.visits import PLACE_MODEL
from medra.memory.book import CONVERSATION, PERSON, PROPOSAL, SIGNAL, MemoryBook, NoteError, keep_mark, plain, plain_heading
from medra.form import ACCEPTED, DISMISSED, FormError, FormStore, context_at, form_source, keys_of
from medra.profile import Profile, ProfileError
from medra.settings import FormDimension, Settings
from medra.tools.registry import in_language, language_code

FACT = "fact"
PREFERENCE = "preference"
NOTE = "note"
PROPOSED = "proposal"
NOTE_PROPOSAL = "note_proposal"
PLACE = "place"
DIMENSION = "dimension"
KINDS = (FACT, PREFERENCE, NOTE, PROPOSED, NOTE_PROPOSAL, PLACE, DIMENSION)

# Each section of the view and the kinds of item it holds, in order. `dimensions` are the learned form's (medra/form.py).
SECTIONS: dict[str, tuple[str, ...]] = {"facts": (FACT,), "preferences": (PREFERENCE,), "notes": (NOTE,), "proposals": (PROPOSED, NOTE_PROPOSAL), "places": (PLACE,), "dimensions": (DIMENSION,)}

CORRECT = "correct"
INVALIDATE = "invalidate"
RESTORE = "restore"
FORGET = "forget"
NOT_A_PLACE = "not_place"
ACCEPT = "accept"
DISMISS = "dismiss"
ACTIONS = (CORRECT, INVALIDATE, RESTORE, FORGET, NOT_A_PLACE, ACCEPT, DISMISS)

# An item's state: it holds now, it is what was learned and the person has not said (a preference), it stopped holding
# and stays in a history, it is proposed and not decided, or nothing is known of it yet (a dimension).
HOLDS = "holds"
LEARNED = "learned"
INVALIDATED = "invalidated"
WAITING = "proposed"
UNKNOWN = "unknown"

# What each kind of item offers, by its state. A line of a note is corrected or said to no longer hold; a fact is
# corrected or forgotten (forgotten, it is not learned again); a preference is corrected or forgotten (what was learned or
# the default counts again). What stopped holding can be brought back. Proposals, of a preference or of a change to a note,
# are decided in their own place (`/profile/proposals`, `/memory/proposals`). A place (learning/visits.py, named by
# learning/naming.py) is shown as it is: named by the person (holds), by Medra (learned) or waiting for a name. Whatever
# its state, the person can name it (one of the options or their own words), say it is not a place, or forget it. A
# dimension of the learned form is a slider: moving it (correct, with a value from 0 to 1) makes the value the person's,
# forgetting it lets what was learned count again, and a large change learning proposes is accepted or dismissed here.
OFFERS: dict[str, dict[str, tuple[str, ...]]] = {
    NOTE: {HOLDS: (CORRECT, INVALIDATE), INVALIDATED: (RESTORE,)},
    FACT: {HOLDS: (CORRECT, FORGET), INVALIDATED: (RESTORE,)},
    PREFERENCE: {HOLDS: (CORRECT, FORGET), LEARNED: (CORRECT,), INVALIDATED: (RESTORE,)},
    PROPOSED: {WAITING: ()},
    NOTE_PROPOSAL: {WAITING: ()},
    PLACE: {HOLDS: (CORRECT, NOT_A_PLACE, FORGET), LEARNED: (CORRECT, NOT_A_PLACE, FORGET), WAITING: (CORRECT, NOT_A_PLACE, FORGET)},
    DIMENSION: {HOLDS: (CORRECT, FORGET), LEARNED: (CORRECT,), WAITING: (CORRECT, ACCEPT, DISMISS), UNKNOWN: (CORRECT,)},
}

# A place's name, by its status in naming.py, as the state of its item. A place not looked up yet has no name row.
# What the person said holds; a forgotten place is not shown at all.
PLACE_STATES = {CONFIRMED: HOLDS, NOT_PLACE: HOLDS, "named": LEARNED, "ask": WAITING, "unnamed": WAITING}
# The choice a question about a home offers: the place is the person's home.
HOME = "home"


class ViewError(Exception):
    def __init__(self, message: str, status: int = 400):
        super().__init__(message)
        self.status = status


def actions_of(kind: str, state: str) -> list[str]:
    """What an item of [kind] in [state] offers: the one rule every item goes through."""
    return list(OFFERS.get(kind, {}).get(state, ()))


def offered(kind: str, action: str) -> bool:
    """Whether [action] is something a [kind] ever takes, in any state."""
    return any(action in actions for actions in OFFERS.get(kind, {}).values())


def line_id(note: str, line: str) -> str:
    return f"{note}:{hashlib.sha256(plain(line).encode()).hexdigest()[:12]}"


def origin(kind: str, id: str | None = None, agent: str | None = None) -> dict[str, Any]:
    return {"kind": kind, "id": id, "agent": agent}


def via_origin(via: Any) -> dict[str, Any]:
    """Where a value the person holds came from: a proposal they accepted (`proposal:<id>`), else themselves."""
    if isinstance(via, str) and via.startswith("proposal:"):
        return origin(PROPOSAL, via.removeprefix("proposal:"))
    return origin(PERSON)


class MemoryView:
    def __init__(
        self,
        settings: Settings,
        memory: MemoryBook,
        facts: FactBook,
        profile: Profile,
        language: Callable[[str | None], str | None] = lambda lang: lang,
        facts_changed: Callable[[str | None], None] = lambda lang: None,
        note_written: Callable[[str], None] = lambda name: None,
        proposals: Any = None,
        inferred: Any = None,
        form: FormStore | None = None,
    ):
        self.settings = settings
        # The learned form (medra/form.py): its dimensions, each a slider, while `form.on`.
        self.form = form
        self.memory = memory
        self.facts = facts
        self.profile = profile
        # The language to say things in when the phone does not say one.
        self.language = language
        # After a fact changes its note is written again, and after a note changes a routine listening to it wakes.
        self.facts_changed = facts_changed
        self.note_written = note_written
        # The changes to the notes proposed from each conversation (memory/proposals.py), when there are any.
        self.proposals = proposals
        # What was inferred from the signals (learning/inferred.py): the person's places and their names, when there are any.
        self.inferred = inferred

    # --- one shape ----------------------------------------------------------------------------------------------

    def item_of(self, kind: str, raw: dict[str, Any], lang: str | None = None) -> dict[str, Any]:
        """The one place an item is made, for every kind, from what its book keeps ([raw])."""
        if kind == NOTE:
            entry = raw.get("history")
            line = str(entry.get("line") if entry else raw["line"])
            record = entry if entry else (raw.get("record") or {})
            state = INVALIDATED if entry else HOLDS
            item = {
                "id": line_id(raw["note"], line),
                "text": plain_heading(line),
                "origin": record.get("source"),
                "valid_from": record.get("valid_from"),
                "valid_until": record.get("valid_until"),
                "state": state,
                "context": {"note": raw["note"], "group": raw["group"], "group_title": self._group_title(raw["group"], lang), "line": line, "heading": line.lstrip().startswith("#"), **({"reason": self._reason(entry.get("reason"), lang), "by": entry.get("by")} if entry else {})},
            }
        elif kind == FACT:
            state = INVALIDATED if "valid_until" in raw else HOLDS
            item = {
                "id": raw["id"],
                "text": raw["text"],
                "origin": origin(SIGNAL, None, FACT_KINDS.get(raw["kind"])),
                "valid_from": raw.get("valid_from") if state == INVALIDATED else raw.get("first_seen"),
                "valid_until": raw.get("valid_until"),
                "state": state,
                "context": {"fact": raw["kind"], "from": raw.get("from"), "value": raw.get("value"), "confidence": raw.get("confidence"), "sources": raw.get("sources"), "last_seen": raw.get("last_seen"), "corrected": raw.get("corrected"), **({"reason": self._reason(raw.get("reason"), lang)} if state == INVALIDATED else {})},
            }
        elif kind == PREFERENCE:
            if "preference" in raw:  # a replaced value, from the history
                pref_id, value, state = raw["preference"], raw.get("value"), INVALIDATED
                said_origin, valid_from, valid_until = via_origin(raw.get("via")), raw.get("valid_from"), raw.get("valid_until")
            else:
                pref_id, value = raw["id"], raw["value"]
                state = HOLDS if raw["source"] == "person" else LEARNED
                said_origin = via_origin(raw.get("via")) if state == HOLDS else origin(SIGNAL, None, "learning")
                valid_from, valid_until = raw.get("changed"), None
            item = {
                "id": pref_id,
                "text": self._said(pref_id, value, lang),
                "origin": said_origin,
                "valid_from": valid_from,
                "valid_until": valid_until,
                "state": state,
                "context": {"preference": pref_id, "value": value, **({"confidence": raw.get("confidence")} if state == LEARNED else {})},
            }
        elif kind == PROPOSED:
            item = {
                "id": raw["id"],
                "text": self._said(raw["preference"], raw.get("value"), lang),
                "origin": origin(SIGNAL, None, "learning"),
                "valid_from": raw.get("made"),
                "valid_until": None,
                "state": WAITING,
                "context": {"preference": raw["preference"], "value": raw.get("value"), "confidence": raw.get("confidence"), "reason": raw.get("reason")},
            }
        elif kind == NOTE_PROPOSAL:
            source = raw.get("source") or {}
            note = raw["note"]
            item = {
                "id": raw["id"],
                "text": plain_heading(raw.get("new") or raw.get("line") or ""),
                "origin": origin(CONVERSATION, source.get("conversation"), source.get("agent")),
                "valid_from": raw.get("made"),
                "valid_until": None,
                "state": WAITING,
                "context": {
                    "op": raw["op"],
                    "note": note,
                    "line": raw.get("line"),
                    "new": raw.get("new"),
                    "reason": raw.get("reason"),
                    "untrusted": bool(raw.get("untrusted")),
                    "seq": source.get("seq"),
                    "new_note": not self.memory.exists(note),
                    "expires": self.proposals.expires(raw) if self.proposals is not None else None,
                },
            }
        elif kind == PLACE:
            place, name = raw["place"], raw.get("name") or {}
            where, named = place.get("value") or {}, name.get("value") or {}
            group = int(named.get("group", 0))
            status = str(named.get("status") or "unnamed")
            visits = next((g.get("visits") for g in where.get("groups") or [] if int(g.get("group", 0)) == group), None)
            state = PLACE_STATES.get(status, WAITING)
            item = {
                "id": f"{where['place']}.{group}",
                # The name as the provider or the person gave it; a place without one is said in words by the phone.
                "text": str(named.get("name") or ""),
                "origin": origin(PERSON) if named.get("source") == PERSON else origin(SIGNAL, None, "places"),
                "valid_from": name.get("start") or place.get("start"),
                "valid_until": None,
                "state": state,
                "context": {
                    "place": str(where["place"]),
                    "group": group,
                    "status": status,
                    "why": named.get("why"),
                    "category": named.get("category"),
                    "confidence": name.get("confidence"),
                    "options": [str(a["value"]["name"]) for a in name.get("alternatives") or [] if (a.get("value") or {}).get("name")],
                    # The question, when Medra brings it now (`learning.places.ask`): the best options to tap, each by its ref.
                    "asking": state == WAITING and asks_now(self.settings.learning.places, self._now()),
                    "choices": self._choices(named, name, lang) if state != HOLDS else [],
                    "visits": visits if visits is not None else where.get("visits"),
                    "days": where.get("days"),
                    "habitual": bool(where.get("habitual")),
                    "last": name.get("end") or place.get("end"),
                },
            }
        elif kind == DIMENSION:
            dim: FormDimension = raw["dim"]
            person, learned, proposal = raw.get("person"), raw.get("learned"), raw.get("proposal")
            state = HOLDS if person else WAITING if proposal else LEARNED if learned else UNKNOWN
            profile = raw.get("profile")
            item = {
                "id": dim.id,
                "text": in_language(dim.titles, lang) or dim.id,
                "origin": origin(PERSON) if person else origin(SIGNAL, None, "form"),
                "valid_from": person.get("changed") if person else None,
                "valid_until": None,
                "state": state,
                "context": {
                    "dimension": dim.id,
                    # Where it stands now and where that comes from (form.form_source): the person, the profile or learning.
                    "source": raw.get("source"),
                    "value": raw.get("value"),
                    "person": person.get("value") if person else None,
                    "learned": learned[0] if learned else None,
                    "confidence": 1.0 if person else round(learned[2].confidence, 4) if learned else None,
                    "low": in_language(dim.low_words, lang) or "",
                    "high": in_language(dim.high_words, lang) or dim.high,
                    "profile": self._said(dim.profile, profile.get("value"), lang) if profile and dim.profile else None,
                    "why": self._why(raw.get("counts") or [], lang),
                    "contexts": [{**c, "where": self._where(c["key"], lang)} for c in raw.get("contexts") or []],
                    "proposal": {**{k: proposal.get(k) for k in ("id", "value", "from", "key", "made")}, "where": self._where(str(proposal.get("key")), lang)} if proposal else None,
                },
            }
        else:
            raise ViewError(f"the kind is one of: {', '.join(KINDS)}", 404)
        return {"kind": kind, **item, "actions": actions_of(kind, item["state"])}

    def _dimension(self, dim: FormDimension) -> dict[str, Any]:
        """What the form keeps of [dim], as `item_of` takes it: where it stands now in the person's context and why."""
        assert self.form is not None
        now = self.form.now()
        context = context_at(self.settings, now, None, self.form.signals)
        said = {r["id"]: r for r in self.profile.rows() if r["source"] == "person"}
        source, value = form_source(self.form, said, dim, context, now)
        waiting = self.form.proposals(dim.id)
        order = keys_of(self.settings, context)
        # The proposal for the context the person is in, the most specific first; else the oldest.
        proposal = min(waiting, key=lambda p: order.index(p["key"]) if p.get("key") in order else len(order)) if waiting else None
        return {
            "dim": dim,
            "source": source,
            "value": value,
            "person": self.form.person(dim.id),
            "learned": self.form.in_use(dim.id, context, now),
            "proposal": proposal,
            "profile": said.get(dim.profile) if dim.profile else None,
            "counts": self.form.counts(dim.id),
            "contexts": self.form.contexts(dim.id, now),
        }

    def _why(self, counts: list[tuple[str, int]], lang: str | None) -> list[str]:
        """Why a dimension stands where it does, in the person's words: one line per kind of signal (`form.reasons`)."""
        out = []
        for signal, n in counts:
            words = in_language(self.settings.form.reasons.get(signal, {}), lang)
            if words:
                out.append(plural(words, {"n": n}).replace("{n}", str(n)))
        return out

    def _where(self, key: str, lang: str | None) -> str:
        """A context key in the person's words ("mañanas entre semana, móvil"); "" for no context at all."""
        shown = self.settings.form.shown_words.get(language_code(lang), {})
        parts = [p for p in key.split("|") if "=" in p]
        return ", ".join(shown.get(w) or self.settings.form.words.get(w) or w.split(".", 1)[1] for w in (p.replace("=", ".", 1) for p in parts))

    def _now(self) -> datetime:
        return self.inferred.now() if self.inferred is not None else datetime.now().astimezone()

    def _choices(self, named: dict[str, Any], name: dict[str, Any], lang: str | None) -> list[dict[str, Any]]:
        """What a question about a place offers to tap: its best options, or, for a home, that it is the person's home."""
        out = [{"ref": str(v["ref"]), "name": str(v["name"]), "category": v.get("category")} for a in name.get("alternatives") or [] if (v := a.get("value") or {}).get("name") and v.get("ref")]
        if named.get("why") == HOME or named.get("category") == HOME:
            out.append({"ref": HOME, "name": in_language(self.settings.learning.places.home_name, self.language(lang)) or HOME, "category": HOME})
        return out

    def _reason(self, reason: Any, lang: str | None) -> Any:
        """Why a line or a fact stopped holding, as the person reads it: a reason Medra recorded by itself in their words
        (`memory_view.reasons`), one the person or an agent wrote as written."""
        said = self.settings.memory_view.reasons.get(reason) if isinstance(reason, str) else None
        return (in_language(said, self.language(lang)) or reason) if said else reason

    def _group_title(self, group: str, lang: str | None) -> str:
        found = next((g for g in self.settings.memory_groups if g.id == group), None)
        return (in_language(found.titles, lang) if found else None) or group

    def _said(self, pref_id: str, value: Any, lang: str | None) -> str:
        """A preference's value as the person reads it: a choice in their words, a text as they wrote it."""
        pref = self.profile.preferences.get(pref_id)
        if pref is None or value is None:
            return "" if value is None else str(value)
        if pref.kind == "choice":
            code = language_code(lang)
            shown = (pref.shown_choices.get(code) if code not in ("", "en") else None) or pref.choices
            return str(shown.get(value) or pref.choices.get(value, value))
        return str(value)

    # --- reading ------------------------------------------------------------------------------------------------

    def items(self, kind: str, lang: str | None = None, group: str | None = None) -> list[dict[str, Any]]:
        """Every item of [kind]: what holds first, then what stopped holding, newest first. [group] narrows note lines."""
        if kind == FACT:
            listing = self.facts.listing(self.language(lang))
            return [self.item_of(FACT, f, lang) for f in [*listing["facts"], *listing["history"]]]
        if kind == PREFERENCE:
            rows = [r for r in self.profile.rows() if r["source"] in ("person", "learned")]
            return [self.item_of(PREFERENCE, r, lang) for r in rows] + [self.item_of(PREFERENCE, h, lang) for h in self.profile.history() if h.get("preference") in self.profile.preferences]
        if kind == NOTE:
            facts_note = self.facts.note_name(self.language(lang))
            order = [g.id for g in self.settings.memory_groups]
            notes = [n for n in self.memory.listing() if n["name"] != facts_note and (group is None or n["group"] == group)]
            notes.sort(key=lambda n: order.index(n["group"]) if n["group"] in order else len(order))
            holding: list[dict[str, Any]] = []
            gone: list[dict[str, Any]] = []
            for row in notes:
                note = self.memory.note(row["name"])
                for line, record in zip(note["lines"], note["origins"]):
                    if line.strip():
                        holding.append(self.item_of(NOTE, {"note": row["name"], "group": row["group"], "line": line, "record": record}, lang))
                for entry in note["history"]:
                    gone.append(self.item_of(NOTE, {"note": row["name"], "group": row["group"], "history": entry}, lang))
            return holding + gone
        if kind == PROPOSED:
            return [self.item_of(PROPOSED, p, lang) for p in self.profile.proposals()]
        if kind == NOTE_PROPOSAL:
            return [self.item_of(NOTE_PROPOSAL, p, lang) for p in self.proposals.listing()] if self.proposals is not None else []
        if kind == PLACE:
            return [self.item_of(PLACE, raw, lang) for raw in self._places()]
        if kind == DIMENSION:
            if self.form is None or not self.settings.form.on:
                return []
            return [self.item_of(DIMENSION, self._dimension(dim), lang) for dim in self.settings.form.dimensions]
        raise ViewError(f"the kind is one of: {', '.join(KINDS)}", 404)

    def _places(self) -> list[dict[str, Any]]:
        """Each group of each place found last, with its name row when it has one: the named first, then those waiting,
        the most visited first inside each. A place with no name row yet shows once, as waiting."""
        if self.inferred is None:
            return []
        today = self.inferred.now().date()
        since = today - timedelta(days=self.settings.learning.inferred.retention_days)
        places: dict[str, dict[str, Any]] = {}
        for row in self.inferred.read("place", since, today, PLACE_MODEL):
            value = row.get("value") or {}
            if row.get("state", "inferred") == "inferred" and value.get("place"):
                places[str(value["place"])] = row  # oldest first, so the newest row of a place wins
        names: dict[str, dict[int, dict[str, Any]]] = {}
        for row in self.inferred.read("place_name", since, today, NAME_MODEL):
            value = row.get("value") or {}
            if row.get("state", "inferred") == "inferred" and str(value.get("place")) in places:
                names.setdefault(str(value["place"]), {})[int(value.get("group", 0))] = row
        raws = [{"place": row, "name": name} for pid, row in places.items() for name in (list(names.get(pid, {}).values()) or [None])]
        raws = [r for r in raws if ((r["name"] or {}).get("value") or {}).get("status") != FORGOTTEN]
        order = {HOLDS: 0, LEARNED: 1, WAITING: 2}

        def rank(raw: dict[str, Any]) -> tuple[int, int]:
            status = str(((raw["name"] or {}).get("value") or {}).get("status") or "unnamed")
            return order[PLACE_STATES.get(status, WAITING)], -int((raw["place"].get("value") or {}).get("visits") or 0)

        return sorted(raws, key=rank)

    def sections(self, lang: str | None = None, section: str | None = None, group: str | None = None, offset: int = 0) -> list[dict[str, Any]]:
        """The view's sections in `memory_view.sections` order, each with at most `memory_view.max_items` items from
        [offset], how many there are in all and whether more follow. [section] asks for one, [group] narrows the notes."""
        config = self.settings.memory_view
        if section is not None and section not in config.sections:
            raise ViewError(f"the section is one of: {', '.join(config.sections)}", 404)
        if group is not None and group not in self.memory.groups:
            raise ViewError(f"the group is one of: {', '.join(self.memory.groups)}", 404)
        out = []
        for name in config.sections:
            if section is not None and name != section:
                continue
            kinds = SECTIONS[name]
            every = [item for kind in kinds for item in self.items(kind, lang, group)]
            shown = every[offset : offset + config.max_items]
            out.append({"id": name, "kind": kinds[0] if kinds else None, "kinds": list(kinds), "title": in_language(config.titles.get(name, {}), lang) or name, "items": shown, "total": len(every), "more": offset + len(shown) < len(every)})
        return out

    def find(self, kind: str, id: str, lang: str | None = None) -> tuple[dict[str, Any] | None, dict[str, Any] | None]:
        """The item [id] of [kind] as it is now: the one that holds (or is learned or proposed), and the newest one in its
        history."""
        group = None
        if kind == NOTE:
            note = id.rsplit(":", 1)[0]
            group = self.memory.group_of(self.memory.meta(note)) if self.memory.exists(note) else None
            if group is None:
                return None, None
        every = [i for i in self.items(kind, lang, group) if i["id"] == id]
        now = next((i for i in every if i["state"] != INVALIDATED), None)
        was = next((i for i in every if i["state"] == INVALIDATED), None)
        return now, was

    # --- changing -----------------------------------------------------------------------------------------------

    def apply(self, kind: str, id: str, action: str, body: dict[str, Any] | None = None, lang: str | None = None) -> dict[str, Any] | None:
        """Does [action] to the item [id] of [kind], through the book that keeps it, and answers with the item as it is
        read back: the one that holds after a correction or a restore, the one in the history (or none, when no history
        is kept) after an invalidation or a forget. Refuses a pair the kind never takes (405) and an action the item does
        not offer in its state (409)."""
        body = body or {}
        if kind not in KINDS:
            raise ViewError(f"the kind is one of: {', '.join(KINDS)}", 404)
        if action not in ACTIONS:
            raise ViewError(f"the action is one of: {', '.join(ACTIONS)}", 404)
        if not offered(kind, action):
            raise ViewError(f"a {kind} cannot be {action}ed here", 405)
        now, was = self.find(kind, id, lang)
        target = was if action == RESTORE else now
        if target is None:
            if (was if action != RESTORE else now) is not None:
                raise ViewError(f"that {kind} cannot be {action}ed in its state", 409)
            raise ViewError(f"there is no such {kind}", 404)
        if action not in target["actions"]:
            raise ViewError(f"that {kind} cannot be {action}ed in its state", 409)
        text, value, reason = body.get("text"), body.get("value"), body.get("reason")
        if any(v is not None and not isinstance(v, str) for v in (text, reason)):
            raise ViewError("text and reason are text")
        try:
            new_id = self._route(kind, target, action, text, value, reason, lang)
        except (NoteError, FactError, ProfileError, FormError) as error:
            raise ViewError(str(error), error.status) from None
        return self._read_back(kind, new_id, action, text, value, lang)

    def _route(self, kind: str, item: dict[str, Any], action: str, text: str | None, value: Any, reason: str | None, lang: str | None) -> str:
        """The change, in the book that keeps [kind]. Returns the id the item has after it."""
        if kind == NOTE:
            note, line = item["context"]["note"], item["context"]["line"]
            if action == CORRECT:
                if not text or not text.strip():
                    raise ViewError("a line needs some text")
                new = keep_mark(line, text)
                lines = self.memory.note(note)["lines"]
                self.memory.person_changes(note, "edit", lines.index(line), new, line, reason)
                self.note_written(note)
                return line_id(note, new)
            if action == INVALIDATE:
                lines = self.memory.note(note)["lines"]
                self.memory.person_changes(note, "invalidate", lines.index(line), None, line, reason)
            else:
                self.memory.person_changes(note, "restore", None, line)
            self.note_written(note)
            return item["id"]
        if kind == FACT:
            if action == CORRECT:
                if text is None and value is None:
                    raise ViewError("a correction needs text or value")
                self.facts.correct(item["id"], text, value)
            elif action == FORGET:
                self.facts.forget(item["id"])
            else:
                self.facts.restore(item["id"])
            self.facts_changed(lang)
            return item["id"]
        if kind == PREFERENCE:
            if action == CORRECT:
                given = value if value is not None else text
                if given is None or given == "":
                    raise ViewError("a correction needs a value; forget it instead")
                self.profile.set(item["id"], given)
            elif action == FORGET:
                self.profile.set(item["id"], None)
            else:
                self.profile.restore(item["id"])
            return item["id"]
        if kind == PLACE:
            if self.inferred is None:
                raise ViewError("there is no such place", 404)
            answer = self._place_answer(item, action, text, value)
            try:
                answer_place(self.settings, self.inferred, item["context"]["place"], int(item["context"]["group"]), answer, self._now())
            except PlacesError as error:
                raise ViewError(str(error), 404) from None
            return item["id"]
        if kind == DIMENSION and self.form is not None:
            if action == CORRECT:
                given = value if value is not None else text
                if given is None or given == "":
                    raise ViewError("a dimension needs a value from 0 to 1; forget it instead")
                self.form.set_person(item["id"], given)
            elif action == FORGET:
                self.form.set_person(item["id"], None)
            else:
                # The proposal the item shows, or the one named by [value].
                pid = value if isinstance(value, str) and value else (item["context"].get("proposal") or {}).get("id")
                if pid not in {p["id"] for p in self.form.proposals(item["id"])}:
                    raise ViewError("there is no such proposal", 404)
                decided = self.form.decide(pid, action == ACCEPT)
                applied = next((c["value"] for c in self.form.contexts(item["id"]) if c["key"] == decided["key"]), None)
                if decided["state"] != (ACCEPTED if action == ACCEPT else DISMISSED) or (action == ACCEPT and applied != decided["value"]):
                    raise ViewError(f"the {kind} was changed but does not show it", 500)
            return item["id"]
        raise ViewError(f"a {kind} cannot be {action}ed here", 405)

    def _place_answer(self, item: dict[str, Any], action: str, text: str | None, value: Any) -> dict[str, Any]:
        """The person's answer about a place: a name (one of its choices by `value`, its ref, or their own `text`), that it
        is not a place, or that it is forgotten."""
        if action == NOT_A_PLACE:
            return {"status": NOT_PLACE}
        if action == FORGET:
            return {"status": FORGOTTEN}
        if value is not None and not isinstance(value, str):
            raise ViewError("a place's value is the ref of one of its choices")
        words = " ".join(text.split()) if text else ""
        if value is not None:
            choice = next((c for c in item["context"].get("choices") or [] if c["ref"] == value), None)
            if choice is None:
                raise ViewError("that is not one of the place's choices")
            return {"status": CONFIRMED, "name": words or choice["name"], "category": choice.get("category"), "ref": choice["ref"]}
        if not words:
            raise ViewError("a place needs a name")
        return {"status": CONFIRMED, "name": words, "category": None}

    def _read_back(self, kind: str, id: str, action: str, text: str | None, value: Any, lang: str | None) -> dict[str, Any] | None:
        """The item as it is on disk after [action], checked to be what the person will see."""
        now, was = self.find(kind, id, lang)
        if action in (CORRECT, RESTORE):
            ok = now is not None and now["state"] == HOLDS
            if ok and action == CORRECT and kind == FACT and text and text.strip():
                ok = now["text"] == " ".join(text.split())
            if ok and action == CORRECT and kind == PREFERENCE:
                ok = now["context"]["value"] == self.profile.row(id)["value"]
            if ok and action == CORRECT and kind == PLACE:
                ok = now["context"]["status"] == CONFIRMED and bool(now["text"]) and (not text or not text.strip() or now["text"] == " ".join(text.split()))
            if ok and action == CORRECT and kind == DIMENSION:
                # The slider shows the person's value, and it is the one that counts now.
                given = round(float(value if value is not None else str(text)), 4)
                ok = now["context"]["person"] == given and now["context"]["source"] == "person" and now["context"]["value"] == given
            if not ok:
                raise ViewError(f"the {kind} was changed but does not show it", 500)
            return now
        if action == NOT_A_PLACE:
            if now is None or now["state"] != HOLDS or now["context"]["status"] != NOT_PLACE:
                raise ViewError(f"the {kind} was changed but does not show it", 500)
            return now
        if action in (ACCEPT, DISMISS):
            # Checked where it was decided (`_route`): the proposal is decided, and an accepted value is the one in use.
            if now is None:
                raise ViewError(f"the {kind} was changed but does not show it", 500)
            return now
        # Invalidated or forgotten: it no longer holds as the person's (a preference may fall back to what was learned).
        if now is not None and now["state"] == HOLDS:
            raise ViewError(f"the {kind} was {action}ed but still holds", 500)
        return was if was is not None else now
