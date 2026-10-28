"""The card a conversation shows for what a tool did: an app made or changed, a note written, a reminder set, a search.

A tool says what it did as `facts` on its answer (`Told`), read back from what it changed, so a card shows what the person
will find and not what the tool meant to do. This module is the one place that turns those facts into a card, by tool:
`card_of` is called for every call a turn makes, and a tool that is not in `CARDS`, or that did nothing, shows none.

A card is a JSON object. `{"type": "app", "action": "made" | "changed" | "logged", ...the app's row}` keeps the shape the
app card always had; every other card is `{"type": "card", "kind": ..., ...}`:

- `note`: `name`, `line` (its first line of text), `made` (the note is new), and what the agent remembered: `added` (the
  first line it wrote) and `at` (where that line is in the note, from 0), so the phone opens the note at it.
- `reminder`: `app` (the app's row), `on`, `times` (HH:MM), `days` (1 is Monday) and the whole `reminder` as `GET /apps/{id}`
  has it, so the phone can set its alarm at once.
- `search`: `query` and `sources`, each a `title` and a `url`.
- `notification`: `title`, `line`, `sent` and, when it was held, `reason` (notify/book.py, `Held`).
- `connector`: a call to a connector's tool, which the phone can open: `connector` (the service's name), `tool` (in
  words), `asked` (what was asked, a line per argument), `answer` (what came back, cut at connector_card_chars), `cut`
  and `failed`.
- `change`: an agent proposed or made a change to Medra's own pieces (adapt/): `id`, `change_kind` (new_agent,
  agent_instructions, new_skill, skill_edit), `subject`, `name`, `why`, `diff` (`removed`, `added`, `more`) and `state` as
  it was kept; the phone reads its state now from `GET /changes/{id}` and approves, declines or undoes it in place.
- `connector_offer`: an agent suggests connecting a service from the catalog: `entry` (its catalog row, as
  `GET /connectors/catalog` has it) and `why`.

A connector's tools are named after the connector, so their facts name their card (`"card": "connector"`).
"""

from collections.abc import Callable
from typing import Any

Card = dict[str, Any]
Facts = dict[str, Any]


def app_card(action: str) -> Callable[[dict[str, Any], Facts], Card | None]:
    def card(_: dict[str, Any], facts: Facts) -> Card | None:
        app = facts.get("app")
        return {"type": "app", "action": action, **app} if isinstance(app, dict) and app.get("id") else None

    return card


def note_card(_: dict[str, Any], facts: Facts) -> Card | None:
    if not facts.get("name"):
        return None
    card = {"type": "card", "kind": "note", "name": facts["name"], "line": facts.get("line", ""), "made": bool(facts.get("made"))}
    if facts.get("added"):
        card |= {"added": facts["added"], "at": facts.get("at")}
    if facts.get("invalidated"):
        # A line that no longer holds: the card says which one, as it was.
        card |= {"invalidated": facts["invalidated"], "at": facts.get("at")}
    return card


def app_data_card(args: dict[str, Any], facts: Facts) -> Card | None:
    """A reminder set or moved is its own card; an entry logged or a setting changed is the app's card; a read is nothing."""
    action = args.get("action", "read")
    app = facts.get("app")
    if not isinstance(app, dict) or not app.get("id"):
        return None
    if action == "reminder":
        reminder = facts.get("reminder") or {}
        return {"type": "card", "kind": "reminder", "app": app, "on": bool(reminder.get("on")), "times": list(reminder.get("times") or []), "days": list(reminder.get("days") or []), "reminder": reminder}
    if action in ("add", "undo"):
        return {"type": "app", "action": "logged", **app}
    if action in ("set", "params"):
        return {"type": "app", "action": "changed", **app}
    return None


def search_card(args: dict[str, Any], facts: Facts) -> Card | None:
    sources = [{"title": s["title"], "url": s["url"]} for s in facts.get("sources") or [] if s.get("title") and s.get("url")]
    return {"type": "card", "kind": "search", "query": facts.get("query") or args.get("query", ""), "sources": sources} if sources else None


def notice_card(_: dict[str, Any], facts: Facts) -> Card | None:
    if not facts.get("id") or not facts.get("title"):
        return None
    sent = bool(facts.get("sent"))
    return {"type": "card", "kind": "notification", "title": facts["title"], "line": facts.get("line", ""), "sent": sent, **({} if sent else {"reason": facts.get("reason")})}


def connector_card(_: dict[str, Any], facts: Facts) -> Card | None:
    if not facts.get("connector") or not facts.get("tool"):
        return None
    return {
        "type": "card",
        "kind": "connector",
        "connector": facts["connector"],
        "tool": facts["tool"],
        "asked": [str(line) for line in facts.get("asked") or []],
        "answer": str(facts.get("answer", "")),
        "cut": bool(facts.get("cut")),
        "failed": bool(facts.get("failed")),
    }


def connector_offer_card(_: dict[str, Any], facts: Facts) -> Card | None:
    entry = facts.get("entry")
    if not isinstance(entry, dict) or not entry.get("id"):
        return None
    return {"type": "card", "kind": "connector_offer", "entry": entry, "why": str(facts.get("why", ""))}


def change_card(_: dict[str, Any], facts: Facts) -> Card | None:
    change = facts.get("change")
    if not isinstance(change, dict) or not change.get("id"):
        return None
    return {"type": "card", **{k: v for k, v in change.items() if k != "kind"}, "kind": "change", "change_kind": change.get("kind")}


# Every tool that changes something has a card here, and a search shows where its answer came from.
CARDS: dict[str, Callable[[dict[str, Any], Facts], Card | None]] = {
    "app_make": app_card("made"),
    "app_update": app_card("changed"),
    "make_app": app_card("made"),
    "change_app": app_card("changed"),
    "app_rollback": app_card("changed"),
    "app_copy": app_card("made"),
    "app_data": app_data_card,
    "notes_add": note_card,
    "notes_invalidate": note_card,
    "web_search": search_card,
    "notify": notice_card,
    "connector": connector_card,
    "suggest_connector": connector_offer_card,
    "agent_make": change_card,
    "instructions_edit": change_card,
    "skill_write": change_card,
    "routine_edit": change_card,
    # A routine's model turn keeps its text for the steps; nobody watches that turn, so there is nothing to show.
    "routine_prepare": lambda _args, _facts: None,
    # The notes show on the routine's card, not in the conversation (wake/turn.py).
    "routine_notes": lambda _args, _facts: None,
}


def card_of(tool: str, args: dict[str, Any], result: Any) -> Card | None:
    """The card for one call: what [tool] did with [args], from the facts its [result] carries. None when there is nothing to show."""
    facts = getattr(result, "facts", None)
    make = CARDS.get(tool) or (CARDS.get(str(facts.get("card"))) if isinstance(facts, dict) else None)
    if not isinstance(facts, dict) or make is None:
        return None
    return make(args, facts)
