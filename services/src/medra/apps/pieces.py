"""Where a widget with no app of its own gets its data (apps/widget.json, docs/plans/agent-filled-apps.md "Every piece of
the home is a widget").

Each source is one function in `PIECES`, giving the `data.summary` its part draws: a greeting by the part of the day,
a field to ask, the person's agents, their latest conversations, or the widget's own words. The server's own lists (the
agents, the conversations) come in through `AppBook.sources`, as any view's do; without them a source gives an empty
list and its part says so. Every source goes through `piece_summary`; tests/test_widgets.py walks the whole table.
"""

from collections.abc import Callable
from typing import Any

from medra.settings import Settings

Source = Callable[[dict[str, str], dict[str, Callable[[], Any]], Settings, dict[str, Any]], dict[str, Any]]


def _listed(sources: dict[str, Callable[[], Any]], name: str) -> list[dict[str, Any]]:
    found = sources.get(name)
    if found is None:
        return []
    try:
        rows = found()
    except Exception:
        return []
    return [r for r in rows if isinstance(r, dict)] if isinstance(rows, list) else []


def greeting(words: dict[str, str], sources: dict[str, Callable[[], Any]], settings: Settings, params: dict[str, Any]) -> dict[str, Any]:
    """The greeting of each part of the day (fill.periods), with when it starts: the part picks by the phone's clock."""
    starts = sorted(settings.fill.periods.items(), key=lambda kv: kv[1])
    return {"greetings": [{"from": start, "period": name, "text": words.get(f"greet_{name}", "")} for name, start in starts]}


def ask(words: dict[str, str], sources: dict[str, Callable[[], Any]], settings: Settings, params: dict[str, Any]) -> dict[str, Any]:
    return {"placeholder": words.get("ask_placeholder", "")}


def agents(words: dict[str, str], sources: dict[str, Callable[[], Any]], settings: Settings, params: dict[str, Any]) -> dict[str, Any]:
    keep = ("id", "name", "icon", "state", "state_text")
    return {"agents": [{k: a.get(k) for k in keep if k in a} for a in _listed(sources, "agents")], "empty": words.get("agents_empty", ""), "see_all": words.get("see_all", "")}


def recent(words: dict[str, str], sources: dict[str, Callable[[], Any]], settings: Settings, params: dict[str, Any]) -> dict[str, Any]:
    rows = _listed(sources, "recent")[: settings.home.recent_max]
    return {"conversations": [{"id": r.get("id"), "title": r.get("title") or "", "at": r.get("at") or r.get("updated")} for r in rows], "empty": words.get("recent_empty", ""), "see_all": words.get("see_all", "")}


def own(words: dict[str, str], sources: dict[str, Callable[[], Any]], settings: Settings, params: dict[str, Any]) -> dict[str, Any]:
    return {"text": str(params.get("what") or "")}


PIECES: dict[str, Source] = {"none": own, "greeting": greeting, "ask": ask, "agents": agents, "recent": recent}


def piece_summary(source: str, words: dict[str, str], sources: dict[str, Callable[[], Any]], settings: Settings, params: dict[str, Any]) -> dict[str, Any]:
    """What a widget of [source] draws, with `variant` naming the program of its template that draws it."""
    found = PIECES.get(source, own)
    return {"variant": source if source in PIECES and source != "none" else None, **found(words, sources, settings, params)}
