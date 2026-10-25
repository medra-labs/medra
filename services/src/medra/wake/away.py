"""What agents did in the background since the person last looked: the home's "Mientras no estabas" block.

Eight kinds of source feed it, each read by its own function in `READERS`: a routine's wake (from the wake log), a turn the
person started that now waits for their yes or failed, work handed to another agent that finished, an app an agent made or
changed, a note an agent kept, a change the system proposed or made to its own pieces (adapt/), with approve and
decline, or undo, in place, how many changes to the person's notes wait for their answer (memory/proposals.py), and how
many of the person's places wait for a name (learning/naming.py). Each gives entries with a `status`: `approval` (it waits for the person's yes before
anything goes out), `failed`, `done` or `info`.

One function, `assemble`, decides what the block shows and in which order, for every kind alike: what waits for approval
first, then what failed, then what was done, then what is only worth knowing; newest first within each. An entry the person
has seen leaves the block (`Seen`), except one that waits for approval, which stays until it is answered. Entries the
person has seen are still listed in the wake log, under "already seen" (`earlier`).

Every entry says what a tap opens (`opens`): the conversation where it happened, the routine (for a routine of fixed
steps, or one an agent proposed), the app, the note, or the home. One that
waits for a permission carries the question (`ask`), so the phone can answer it in place with POST /approve.
"""

import hashlib
import json
from collections.abc import Callable
from dataclasses import dataclass, field
from datetime import datetime, timedelta
from enum import StrEnum
from typing import Any

from medra.plural import plural
from medra.harness.agents import AgentBook
from medra.harness.runs import ENDS, Runs, RunError
from medra.notify.book import clip
from medra.settings import Settings
from medra.tools.registry import language_code
from medra.wake.routines import RoutineBook
from medra.wake.waker import Waker

# The wake log's routine id for the morning summary (morning.py), which is not a routine of RoutineBook.
MORNING = "morning"
# The wake log's routine id for learning's daily consolidation (learning/consolidate.py): its result is "Lo que sé de ti", not news.
LEARNING = "learning"


class Source(StrEnum):
    """What can put an entry in the block."""

    ROUTINE = "routine"  # a routine woke: its latest wake
    RUN = "run"  # a turn the person started, which now waits for their yes or failed
    DELEGATED = "delegated"  # work handed to another agent finished
    APP = "app"  # an agent made or changed an app
    NOTE = "note"  # an agent kept something in a note
    CHANGE = "change"  # an agent proposed or made a change to an agent or a skill
    PROPOSAL = "proposal"  # changes to the person's notes wait for their answer, as one count
    PLACE = "place"  # the person's places wait for a name, as one count


class Status(StrEnum):
    """How much an entry needs the person. The block shows them in this order."""

    APPROVAL = "approval"  # waits for their yes (or their answer) before it goes on
    FAILED = "failed"
    DONE = "done"
    INFO = "info"  # worth knowing, nothing to do


ORDER = list(Status)


@dataclass
class World:
    """Where every kind of source is kept, and the person's words."""

    settings: Settings
    waker: Waker
    runs: Runs
    routines: RoutineBook
    agents: AgentBook
    title_of: Callable[[str], str | None]
    words: dict[str, str] = field(default_factory=dict)
    # The system's changes to its own pieces (adapt/book.ChangeBook), and the language the block is read in.
    changes: Any = None
    language: str | None = None
    # The changes proposed to the person's notes (memory/proposals.NoteProposals).
    proposals: Any = None
    # Everything Medra knows about the person (memory/view.MemoryView), whose places may wait for a name.
    known: Any = None

    def since(self) -> datetime:
        return self.waker.now() - timedelta(hours=self.settings.wake_away_hours)

    def face(self, agent_id: str) -> dict[str, str]:
        agent = self.agents.get(agent_id)
        return {"agent": agent_id, "agent_name": agent.name if agent else agent_id, "agent_icon": agent.icon if agent else "bot"}

    def say(self, key: str, **values: Any) -> str:
        # A count is said in the form its number takes ("1 cambio espera", "2 cambios esperan"; medra/plural.py).
        text = plural(self.words.get(key, key), values)
        return clip(text.format_map(_Blank({k: "" if v is None else v for k, v in values.items()})), self.settings.away.line_chars)


class _Blank(dict):
    def __missing__(self, key: str) -> str:
        return ""


def entry(source: Source, status: Status, key: str, title: str, line: str, at: str, face: dict[str, str], opens: dict[str, Any], **more: Any) -> dict[str, Any]:
    # The status is part of the id: a wake seen while it waited, or while it worked, is news again once it ends.
    return {"id": f"{source.value}:{key}:{status.value}", "source": source.value, "status": status.value, "title": title, "line": line, "at": at, **face, "opens": opens, **more}


def moment(text: Any) -> datetime | None:
    try:
        return datetime.fromisoformat(str(text))
    except ValueError:
        return None


def data_of(event: dict[str, Any]) -> dict[str, Any]:
    try:
        found = json.loads(event.get("text") or "{}")
    except json.JSONDecodeError:
        return {}
    return found if isinstance(found, dict) else {}


def why_failed(events: list[dict[str, Any]]) -> str:
    """Why a run ended without doing its work, as a key of the block's words: a question nobody answered in time
    (`expired`), a restart of the server (`restart`), or anything else (`failed`)."""
    for e in events:
        if e.get("type") == "answered":
            expired = data_of(e).get("expired")
            if expired:
                return "restart" if expired == "restart" else "expired"
    if any(e.get("type") == "error" and e.get("cause") == "interrupted" for e in events):
        return "restart"
    return "failed"


def pending_ask(events: list[dict[str, Any]], run: str | None) -> dict[str, Any] | None:
    """The question [run] waits on, when it waits for the person: the last `ask` with no `answered` after it. Everything after
    the run's message is the run's, an agent it handed work to included, since a conversation has one run at a time."""
    mine = run_events(events, run)
    answered = {data_of(e).get("id") for e in mine if e.get("type") == "answered"}
    for e in reversed(mine):
        if e.get("type") == "ask":
            asked = data_of(e)
            return None if asked.get("id") in answered else asked
    return None


def ask_of(asked: dict[str, Any]) -> dict[str, Any]:
    """The question as the block shows it. A permission (no `kind`) can be answered in place with yes or no; a question with
    answers of its own (a question card, a plan) opens its conversation."""
    return {"id": asked.get("id"), "title": asked.get("title") or "", "detail": asked.get("detail") or "", "kind": asked.get("kind"), "in_place": not asked.get("kind")}


def last_run(events: list[dict[str, Any]]) -> str | None:
    return next((e.get("run") for e in reversed(events) if e.get("type") == "message" and e.get("run")), None)


# --- each kind ---------------------------------------------------------------------------------------------------------


def routine_entries(world: World) -> list[dict[str, Any]]:
    """The latest wake of each routine in the window: the conversation holds the ones before it."""
    latest: dict[str, dict[str, Any]] = {}
    for row in world.waker.rows(ran=True, hours=world.settings.wake_away_hours, limit=500):
        latest.setdefault(str(row.get("routine")), row)
    out = []
    for row in latest.values():
        face = world.face(str(row.get("agent")))
        outcome = row.get("outcome")
        conversation = row.get("conversation") or ""
        if row.get("routine") == LEARNING:
            continue
        if row.get("routine") == MORNING:
            # The summary has its own block; only a failed one is news here.
            if outcome in ("error", "interrupted"):
                out.append(entry(Source.ROUTINE, Status.FAILED, str(row["id"]), row.get("name") or "", world.say("morning_failed"), row["at"], face, {"kind": "home", "id": None}))
            continue
        if row.get("silent"):
            # Its turn had nothing worth telling (wake/turn.py): the run is in the log and shows nowhere.
            continue
        opens = {"kind": "conversation", "id": conversation}
        retry = {"agent": row.get("agent"), "routine": row.get("routine")}
        common = {"conversation": conversation, "routine": row.get("routine")}
        if row.get("steps_run"):
            out += steps_entries(world, row, face, retry, common)
            continue
        if outcome == "waiting":
            try:
                asked = pending_ask(world.runs.events(conversation), row.get("run"))
            except RunError:
                asked = None
            question = (asked or {}).get("title") or row.get("question") or ""
            key = "waiting" if asked is None or not asked.get("kind") else "asking"
            out.append(entry(Source.ROUTINE, Status.APPROVAL, str(row["id"]), row.get("name") or "", world.say(key, question=question), row["at"], face, opens, ask=ask_of(asked) if asked else None, **common))
        elif outcome == "running":
            out.append(entry(Source.ROUTINE, Status.INFO, str(row["id"]), row.get("name") or "", world.say("working"), row["at"], face, opens, **common))
        else:
            try:
                events = run_events(world.runs.events(conversation), row.get("run"))
            except RunError:
                events = []
            why = "restart" if outcome == "interrupted" else why_failed(events)
            # When it ended, so a conversation opened while it still worked does not hide how it ended.
            ended = row.get("ended") or row["at"]
            if outcome == "done" and why == "failed":
                out.append(entry(Source.ROUTINE, Status.DONE, str(row["id"]), row.get("name") or "", clip(row.get("summary") or world.say("done"), world.settings.away.line_chars), ended, face, opens, **common))
            else:
                # A run that ended well but skipped what waited for a yes nobody gave did not do its work: it failed, and says why.
                out.append(entry(Source.ROUTINE, Status.FAILED, str(row["id"]), row.get("name") or "", world.say(why), ended, face, opens, retry=retry, **common))
    return out + proposed_entries(world)


def steps_entries(world: World, row: dict[str, Any], face: dict[str, str], retry: dict[str, Any], common: dict[str, Any]) -> list[dict[str, Any]]:
    """A run of a routine's fixed steps (medra/steps.py): shown when it fails, with the step that failed, and when it ends
    well only if the routine (or `steps.away`) says always. A tap opens the routine, where its runs are."""
    try:
        routine = world.routines.get(str(row.get("agent")), str(row.get("routine")))
        choice = routine.away or world.settings.steps.away
    except Exception:
        choice = world.settings.steps.away
    outcome = row.get("outcome")
    opens = {"kind": "routine", "id": row.get("routine")}
    title = row.get("name") or ""
    ended = row.get("ended") or row["at"]
    if outcome == "running":
        return [entry(Source.ROUTINE, Status.INFO, str(row["id"]), title, world.say("working"), row["at"], face, opens, **common)] if choice == "always" else []
    if outcome == "done":
        return [entry(Source.ROUTINE, Status.DONE, str(row["id"]), title, world.say("steps_done"), ended, face, opens, **common)] if choice == "always" else []
    failed = row.get("failed") or []
    line = world.say("steps_failed", step=failed[0].get("line")) if failed else world.say("restart" if outcome == "interrupted" else "failed")
    return [entry(Source.ROUTINE, Status.FAILED, str(row["id"]), title, line, ended, face, opens, retry=retry, **common)]


def proposed_entries(world: World) -> list[dict[str, Any]]:
    """Routines an agent proposed that wait for the person's Activar or Ahora no. They stay until answered."""
    out = []
    for routine in world.routines.every():
        if routine.proposed:
            at = routine.created.isoformat(timespec="seconds")
            # One proposed by Medra on seeing a repeat says how often it saw it (wake/repeats.py): "Lo has hecho 9 de las
            # últimas 10 noches".
            origin = routine.origin
            line = world.say(f"routine_repeat_{origin.period}", seen=origin.seen, of=origin.of, place=origin.place) if origin else world.say("routine_proposed", name=routine.name)
            out.append(entry(Source.ROUTINE, Status.APPROVAL, f"proposed-{routine.id}", routine.name, line, at, world.face(routine.agent), {"kind": "routine", "id": routine.id}, routine=routine.id))
    return out


def run_events(events: list[dict[str, Any]], run: str | None) -> list[dict[str, Any]]:
    """Everything after [run]'s message: the run's own events and those of the agents it handed work to."""
    start = next((i for i, e in enumerate(events) if e.get("type") == "message" and e.get("run") == run), None) if run else None
    if start is None:
        return []
    end = next((i for i in range(start + 1, len(events)) if events[i].get("type") == "message"), len(events))
    return events[start:end]


def recent_conversations(world: World, with_routines: bool) -> list[tuple[str, list[dict[str, Any]]]]:
    """The conversations changed in the window, with their events. The routines' own are left out unless [with_routines]."""
    folder = world.runs.folder
    since = world.since().timestamp()
    theirs = {r.conversation for r in world.routines.every()}
    out = []
    for path in folder.glob("*/events.jsonl") if folder.exists() else []:
        conversation = path.parent.name
        try:
            if path.stat().st_mtime < since or (conversation in theirs and not with_routines):
                continue
            out.append((conversation, world.runs.events(conversation)))
        except (OSError, RunError):
            continue
    return out


def run_entries(world: World) -> list[dict[str, Any]]:
    """A turn the person started that waits for their answer, or whose last run failed. One that just ended well is not news:
    they asked for it and saw it, or will see it in the conversation."""
    out = []
    since = world.since()
    for conversation, events in recent_conversations(world, with_routines=False):
        run = last_run(events)
        if run is None:
            continue
        mine = run_events(events, run)
        end = next((e for e in reversed(mine) if e.get("type") in ENDS and e.get("run") == run), None)
        at = next((e.get("at") for e in reversed(mine) if e.get("at")), None)
        if at is None or (moment(at) or since) < since:
            continue
        title = world.title_of(conversation) or ""
        face = world.face(world.settings.core_agent)
        opens = {"kind": "conversation", "id": conversation}
        if end is None and world.runs.running(conversation):
            asked = pending_ask(events, run)
            if asked is not None:
                key = "asking" if asked.get("kind") else "waiting"
                out.append(entry(Source.RUN, Status.APPROVAL, f"{conversation}:{run}", title, world.say(key, question=asked.get("title") or ""), at, face, opens, ask=ask_of(asked), conversation=conversation))
        elif end is not None and (end.get("type") == "error" or why_failed(mine) != "failed"):
            out.append(entry(Source.RUN, Status.FAILED, f"{conversation}:{run}", title, world.say(why_failed(mine)), at, face, opens, conversation=conversation))
    return out


def delegated_entries(world: World) -> list[dict[str, Any]]:
    """Work one agent handed to another that ended in the window: who did it, the short title it was given, and how it went."""
    out = []
    since = world.since()
    for conversation, events in recent_conversations(world, with_routines=True):
        started = {e.get("run"): data_of(e) for e in events if e.get("type") == "work_start"}
        for e in events:
            if e.get("type") != "work_end" or (moment(e.get("at")) or since) < since or not e.get("at"):
                continue
            done, begun = data_of(e), started.get(e.get("run"), {})
            agent = str(done.get("agent") or begun.get("agent") or "")
            face = world.face(agent)
            if world.agents.get(agent) is None and begun.get("name"):
                # Let go since: the name and face it worked under.
                face = {"agent": agent, "agent_name": str(begun["name"]), "agent_icon": str(begun.get("icon") or "bot")}
            title = begun.get("title") or begun.get("task") or ""
            ok = bool(done.get("ok"))
            line = world.say("delegated" if ok else "delegated_failed", agent=face["agent_name"], title=title)
            out.append(entry(Source.DELEGATED, Status.DONE if ok else Status.FAILED, f"{conversation}:{e['seq']}", title or face["agent_name"], line, e["at"], face, {"kind": "conversation", "id": conversation, "seq": e["seq"]}, conversation=conversation))
    return out


def owner_of(world: World, conversation: str) -> str:
    """Whose conversation it is: a routine's agent, or the agent the person talks to first."""
    found = next((r for r in world.routines.every() if r.conversation == conversation), None)
    return found.agent if found else world.settings.core_agent


def app_entries(world: World) -> list[dict[str, Any]]:
    """An app an agent made or changed in the window. Logging an entry is the person's own doing and is left out."""
    out = []
    since = world.since()
    for conversation, events in recent_conversations(world, with_routines=True):
        for e in events:
            if e.get("type") != "app" or not e.get("at") or (moment(e.get("at")) or since) < since:
                continue
            app = data_of(e)
            if app.get("action") not in ("made", "changed") or not app.get("id"):
                continue
            face = world.face(owner_of(world, conversation))
            line = world.say("app_made" if app["action"] == "made" else "app_changed", app=app.get("name") or app["id"])
            out.append(entry(Source.APP, Status.INFO, f"{conversation}:{e['seq']}", str(app.get("name") or app["id"]), line, e["at"], face, {"kind": "app", "id": app["id"]}, conversation=conversation, icon=app.get("icon")))
    return out


def note_entries(world: World) -> list[dict[str, Any]]:
    """Something an agent kept in a note in the window."""
    out = []
    since = world.since()
    for conversation, events in recent_conversations(world, with_routines=True):
        for e in events:
            if e.get("type") != "card" or not e.get("at") or (moment(e.get("at")) or since) < since:
                continue
            card = data_of(e)
            if card.get("kind") != "note" or not card.get("name"):
                continue
            face = world.face(owner_of(world, conversation))
            line = world.say("note_made", note=card["name"]) if card.get("made") else world.say("note_kept", note=card["name"], line=card.get("added") or card.get("line") or "")
            out.append(entry(Source.NOTE, Status.INFO, f"{conversation}:{e['seq']}", str(card["name"]), line, e["at"], face, {"kind": "note", "id": card["name"], "at": card.get("at")}, conversation=conversation))
    return out


def change_entries(world: World) -> list[dict[str, Any]]:
    """A change that waits for the person's yes, whenever it was proposed, and one an agent made by itself in the window,
    which can be undone in place. What the person decided themselves is not news."""
    if world.changes is None:
        return []
    out = []
    since = world.since()
    for change in world.changes.every():
        state = change.get("state")
        made_by_agent = state == "applied" and change.get("decided_by") not in (None, "person")
        if state != "proposed" and not (made_by_agent and (moment(change.get("decided")) or since) >= since):
            continue
        shown = world.changes.shown(change, world.language)
        face = world.face(str(change.get("by") or world.settings.core_agent))
        conversation = change.get("conversation")
        opens = {"kind": "conversation", "id": conversation} if conversation else {"kind": "home", "id": None}
        status = Status.APPROVAL if state == "proposed" else Status.DONE
        at = str(change.get("made") if state == "proposed" else change.get("decided"))
        line = clip(shown["why"] or shown["title"], world.settings.away.line_chars)
        more = {"change": {"id": shown["id"], "kind": shown["kind"], "actions": shown["actions"]}}
        out.append(entry(Source.CHANGE, status, str(change["id"]), shown["title"], line, at, face, opens, **({"conversation": conversation} if conversation else {}), **more))
    return out


def proposal_entries(world: World) -> list[dict[str, Any]]:
    """One quiet entry while changes proposed to the person's notes wait: how many, opening "Lo que sé de ti", where they
    are answered one by one. A new proposal makes it news again, even after the person saw the count."""
    if world.proposals is None:
        return []
    waiting = world.proposals.listing()
    if not waiting:
        return []
    newest = waiting[0]
    count = len(waiting)
    face = world.face(world.settings.core_agent)
    line = world.say("proposal_one" if count == 1 else "proposals", count=count)
    at = str(newest.get("made") or world.waker.now().isoformat(timespec="seconds"))
    return [entry(Source.PROPOSAL, Status.INFO, str(newest["id"]), world.say("proposals_title"), line, at, face, {"kind": "known", "id": "proposals"}, count=count)]


def place_entries(world: World) -> list[dict[str, Any]]:
    """One quiet entry while Medra asks about places: how many wait for a name, opening "Lo que sé de ti", where each is
    answered. Only the questions Medra brings now count (`learning.places.ask`: as they come, on the weekly review's day,
    or never), and a new question makes it news again."""
    if world.known is None:
        return []
    asking = [i for i in world.known.items("place", world.language) if i["context"].get("asking")]
    if not asking:
        return []
    count = len(asking)
    key = hashlib.sha256(",".join(sorted(i["id"] for i in asking)).encode()).hexdigest()[:12]
    at = max((str(i.get("valid_from") or "") for i in asking), default="") or world.waker.now().isoformat(timespec="seconds")
    line = world.say("place_one" if count == 1 else "places", count=count)
    return [entry(Source.PLACE, Status.INFO, key, world.say("places_title"), line, at, world.face(world.settings.core_agent), {"kind": "known", "id": "places"}, count=count)]


READERS: dict[Source, Callable[[World], list[dict[str, Any]]]] = {
    Source.ROUTINE: routine_entries,
    Source.RUN: run_entries,
    Source.DELEGATED: delegated_entries,
    Source.APP: app_entries,
    Source.NOTE: note_entries,
    Source.CHANGE: change_entries,
    Source.PROPOSAL: proposal_entries,
    Source.PLACE: place_entries,
}


# --- what the person has seen ------------------------------------------------------------------------------------------


class Seen:
    """What the person has seen of the block: entries by id, and conversations up to a moment (they opened it then, so what
    happened in it before is seen). Kept in the wake folder."""

    def __init__(self, settings: Settings, now: Callable[[], datetime]):
        self.settings = settings
        self.file = settings.wake_dir / "away_seen.json"
        self.now = now

    def _read(self) -> dict[str, Any]:
        try:
            found = json.loads(self.file.read_text())
        except (OSError, json.JSONDecodeError):
            return {"ids": [], "conversations": {}}
        if not isinstance(found, dict):
            return {"ids": [], "conversations": {}}
        return {"ids": [str(i) for i in found.get("ids") or []], "conversations": {str(k): str(v) for k, v in (found.get("conversations") or {}).items()}}

    def _save(self, data: dict[str, Any]) -> None:
        self.file.parent.mkdir(parents=True, exist_ok=True)
        temporary = self.file.with_suffix(".tmp")
        temporary.write_text(json.dumps(data, indent=2, ensure_ascii=False))
        temporary.replace(self.file)

    def has(self, item: dict[str, Any], data: dict[str, Any] | None = None) -> bool:
        data = data or self._read()
        if item["id"] in data["ids"]:
            return True
        upto = data["conversations"].get(item.get("conversation") or "")
        return bool(upto) and str(item.get("at", "")) <= upto

    def mark(self, ids: list[str], conversation: str | None = None) -> dict[str, Any]:
        """The person saw [ids], or opened [conversation] now. The oldest ids go once there are more than `seen_keep`."""
        data = self._read()
        data["ids"] = list(dict.fromkeys([*data["ids"], *ids]))[-self.settings.away.seen_keep :]
        if conversation:
            data["conversations"][conversation] = self.now().isoformat(timespec="seconds")
            data["conversations"] = dict(sorted(data["conversations"].items(), key=lambda p: p[1])[-self.settings.away.seen_keep :])
        self._save(data)
        return data


# --- the block ---------------------------------------------------------------------------------------------------------


def assemble(entries: list[dict[str, Any]], seen: Callable[[dict[str, Any]], bool], limit: int) -> list[dict[str, Any]]:
    """What the block shows and in which order, for every kind of source: an entry the person has seen leaves, unless it
    waits for their approval (it stays until it is answered); then what waits for approval, what failed, what was done and
    what is only worth knowing, in that order, newest first within each; at most [limit]."""
    kept = [e for e in dict((e["id"], e) for e in entries).values() if e["status"] == Status.APPROVAL or not seen(e)]
    kept.sort(key=lambda e: str(e.get("at", "")), reverse=True)
    kept.sort(key=lambda e: ORDER.index(Status(e["status"])))
    return kept[: max(limit, 0)]


def gather(world: World) -> list[dict[str, Any]]:
    """Every entry of every kind the settings let in, through READERS."""
    out: list[dict[str, Any]] = []
    for source in Source:
        if source.value in world.settings.away.sources:
            out += READERS[source](world)
    return out


def words_in(settings: Settings, language: str | None) -> dict[str, str]:
    table = settings.away.words
    return {**table.get("en", {}), **table.get(language_code(language), {})}


def block(world: World, seen: Seen) -> dict[str, Any]:
    """The block as the home draws it: `entries` to show, and `earlier`, what the person has seen in the window (the wake
    log lists them under "already seen")."""
    everything = gather(world)
    data = seen._read()
    shown = assemble(everything, lambda e: seen.has(e, data), world.settings.wake_away_max)
    shown_ids = {e["id"] for e in shown}
    earlier = [e for e in assemble(everything, lambda e: False, len(everything)) if e["id"] not in shown_ids and seen.has(e, data)]
    return {"entries": shown, "earlier": earlier[: world.settings.away.earlier_max]}
