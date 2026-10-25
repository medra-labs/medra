"""How the entries of a note become the figures an app's screen shows, and how what the person logs becomes entries.

Each view has three functions: `seed` (the entries a new app starts with), `entries` (what a log from the phone
writes) and `summary` (the figures for the screen: the keys the template's programs read as `{{data.x}}`).
Entries are what `note.parse` returned, oldest first, so a note edited by hand and a note the app wrote are the
same here. Nothing in this file raises on odd data: a figure that cannot be worked out is a plain zero or a dash.
"""

from collections.abc import Callable
from dataclasses import dataclass, field
from datetime import date, timedelta
from typing import Any

from medra.apps.template import AppError, clean_text, date_of, number_of
from medra.apps.units import amount, amounts, converted
from medra.apps.words import counted, is_one, number, short_date, when
from medra.settings import AppWords

Entries = list[dict[str, Any]]


@dataclass(frozen=True)
class Context:
    today: date
    created: date
    chart_days: int
    words: dict[str, str]
    max_text: int
    shared: AppWords = field(default_factory=AppWords)
    clock: str = "12:00"  # the time now, HH:MM, for entries that keep their time
    numbers: dict[str, float] = field(default_factory=dict)  # the template's tunable figures
    # What the server itself knows that a view reads, by name (the Despertador's plan: apps/alarm.py). A book on its own has none.
    sources: dict[str, Callable[[], Any]] = field(default_factory=dict)

    def n(self, value: float) -> str:
        return number(value, self.shared)

    def plural(self, value: float, one: str, many: str) -> str:
        """A figure with the template's word for it that agrees with it: `day`/`days` gives "1 día", "2 días"."""
        return counted(value, self.words[one], self.words[many], self.shared)


def unit_text(value: float, params: dict[str, Any], ctx: Context) -> str:
    """A figure with the app's unit, in the step it reads best in (units.amount): "1,33 L", "3 vasos"."""
    return amount(value, params, ctx.shared)


def last_days(ctx: Context) -> list[date]:
    return [ctx.today - timedelta(days=n) for n in range(ctx.chart_days - 1, -1, -1)]


def labels_of(days: list[date], ctx: Context) -> list[str]:
    names = [w.strip() for w in ctx.words.get("weekdays", "M,T,W,T,F,S,S").split(",")]
    return [names[d.weekday()] if len(names) == 7 else d.strftime("%a")[:1] for d in days]


def chart_max(values: list[float], goal: float) -> float:
    """A little above the tallest bar or the goal line, so neither touches the top."""
    return round(max([*values, goal, 1]) * 1.2, 1)


def given_date(values: dict[str, Any], ctx: Context) -> date:
    """The day an entry is for: the one the person gave, or today."""
    return date_of(values.get("date")) or ctx.today


def count_text(n: int, ctx: Context) -> str:
    return ctx.plural(n, "day", "days")


# --- tracker: a value with a date -------------------------------------------------------------------------------

def tracker_seed(params: dict[str, Any], ctx: Context) -> Entries:
    return []


def tracker_entries(values: dict[str, Any], params: dict[str, Any], current: Entries, ctx: Context) -> Entries:
    value = number_of(values.get("value"))
    if value is None:
        raise AppError("a value to log must be a number")
    return [{"date": given_date(values, ctx), "value": converted(value, values.get("unit"), params.get("unit"))}]


def tracker_summary(entries: Entries, params: dict[str, Any], ctx: Context) -> dict[str, Any]:
    goal = float(params.get("goal", 0) or 0)
    adds = params.get("mode") != "latest"
    per_day: dict[date, float] = {}
    for e in entries:
        per_day[e["date"]] = per_day.get(e["date"], 0) + e["value"] if adds else e["value"]
    days = last_days(ctx)
    week = [round(per_day.get(d, 0), 2) for d in days]
    logged = [v for d, v in zip(days, week, strict=True) if d in per_day]
    current = per_day.get(ctx.today, 0) if adds else (entries[-1]["value"] if entries else 0)
    if goal <= 0:
        progress = 0.0
    elif adds:
        progress = min(current / goal, 1)
    else:
        progress = min(current, goal) / max(current, goal) if current > 0 else 0
    last = entries[-1] if entries else None
    if adds:
        current_note = ctx.shared.today
    else:
        current_note = when(last["date"], ctx.today, ctx.shared) if last else ctx.words["nothing_yet"]
    return {
        "variant": None if goal > 0 else "no_goal",
        "entries": len(entries),
        "current": current,
        "current_text": unit_text(current, params, ctx) if adds or last else "-",
        "current_note": current_note,
        "goal_text": unit_text(goal, params, ctx) if goal > 0 else "",
        "ring_sub": amounts(current, goal, params, ctx.shared) if goal > 0 else unit_text(current, params, ctx),
        "progress": round(progress, 3),
        "avg_text": unit_text(round(sum(logged) / len(logged), 2), params, ctx) if logged else "-",
        "logged_text": ctx.words["logged_days"].format(logged=len(logged), days=len(days)) if logged else ctx.words["nothing_yet"],
        "latest_text": unit_text(last["value"], params, ctx) if last else "-",
        "latest_note": when(last["date"], ctx.today, ctx.shared) if last else ctx.words["nothing_yet"],
        "week": week,
        "week_labels": labels_of(days, ctx),
        "week_max": chart_max(week, goal),
        "goal_line": goal if goal > 0 else None,
        "highlight": len(days) - 1,
        "recent": [{"title": unit_text(e["value"], params, ctx), "meta": when(e["date"], ctx.today, ctx.shared)} for e in sorted(entries, key=lambda e: e["date"], reverse=True)[:12]],
    }


# --- counter: taps in a day, a streak ---------------------------------------------------------------------------

def counter_entries(values: dict[str, Any], params: dict[str, Any], current: Entries, ctx: Context) -> Entries:
    value = number_of(values.get("value", 1))
    if value is None or value <= 0:
        raise AppError("a count to add must be a number above zero")
    return [{"date": given_date(values, ctx), "value": value}]


def run_lengths(totals: dict[date, float], goal: float, today: date) -> tuple[int, int]:
    """The streak that is alive now (today counts once it reaches the goal, yesterday keeps it alive) and the best ever."""
    met = sorted(d for d, v in totals.items() if v >= goal)
    best = run = 0
    previous: date | None = None
    for d in met:
        run = run + 1 if previous is not None and d - previous == timedelta(days=1) else 1
        best = max(best, run)
        previous = d
    streak, day = 0, today if today in met else today - timedelta(days=1)
    while day in totals and totals[day] >= goal:
        streak += 1
        day -= timedelta(days=1)
    return streak, best


def counter_summary(entries: Entries, params: dict[str, Any], ctx: Context) -> dict[str, Any]:
    goal = max(float(params.get("goal", 1) or 1), 1)
    totals: dict[date, float] = {}
    for e in entries:
        totals[e["date"]] = totals.get(e["date"], 0) + e["value"]
    streak, best = run_lengths(totals, goal, ctx.today)
    days = last_days(ctx)
    week = [totals.get(d, 0) for d in days]
    today = totals.get(ctx.today, 0)
    return {
        "entries": len(entries),
        "today": today,
        "today_text": f"{ctx.n(today)} / {ctx.n(goal)}",
        "progress": round(min(today / goal, 1), 3),
        "streak": streak,
        "streak_text": count_text(streak, ctx),
        "best_text": count_text(best, ctx),
        "total": sum(totals.values()),
        "week": week,
        "week_labels": labels_of(days, ctx),
        "week_max": chart_max(week, goal),
        "goal_line": goal,
        "highlight": len(days) - 1,
    }


# --- countdown: days to a date ----------------------------------------------------------------------------------

def countdown_seed(params: dict[str, Any], ctx: Context) -> Entries:
    target = date_of(params.get("date"))
    return [{"date": target}] if target else []


def countdown_entries(values: dict[str, Any], params: dict[str, Any], current: Entries, ctx: Context) -> Entries:
    target = date_of(values.get("date"))
    if target is None:
        raise AppError("a date must look like 2026-12-24")
    return [{"date": target}]


def countdown_summary(entries: Entries, params: dict[str, Any], ctx: Context) -> dict[str, Any]:
    target = entries[-1]["date"] if entries else date_of(params.get("date")) or ctx.today
    left = (target - ctx.today).days
    span = (target - ctx.created).days
    progress = min(max((ctx.today - ctx.created).days / span, 0), 1) if span > 0 else (1.0 if left <= 0 else 0.0)
    weeks, days = divmod(abs(left), 7)
    parts = ([ctx.plural(weeks, "week", "weeks")] if weeks else []) + ([ctx.plural(days, "day", "days")] if days or not weeks else [])
    if left == 0:
        state = ctx.words["today_is_the_day"]
    elif left > 0:
        state = ctx.words["day_left" if is_one(left) else "days_left"]
    else:
        state = ctx.words["day_ago" if is_one(left) else "days_ago"]
    return {
        "target": short_date(target, ctx.today, ctx.shared),
        "target_date": target.isoformat(),
        "days_left": left,
        "days_text": str(abs(left)),
        "state_text": state,
        "weeks_text": ctx.words["and"].join(parts),
        "progress": round(progress, 3),
    }


# --- checklist: items to tick -----------------------------------------------------------------------------------

def checklist_state(entries: Entries) -> dict[str, bool]:
    """Item by item, in the order each first appeared. The last line about an item says whether it is done."""
    state: dict[str, bool] = {}
    for e in entries:
        state[e["item"]] = e["done"]
    return state


def checklist_seed(params: dict[str, Any], ctx: Context) -> Entries:
    names = [clean_text(n, ctx.max_text) for n in str(params.get("items", "")).replace("\n", ",").split(",")]
    return [{"done": False, "item": n} for n in dict.fromkeys(n for n in names if n)]


def checklist_entries(values: dict[str, Any], params: dict[str, Any], current: Entries, ctx: Context) -> Entries:
    """A new item, and/or the ticks as the screen holds them now: only the items whose state changed are written."""
    state = checklist_state(current)
    out: Entries = []
    item = clean_text(values.get("item") or "", ctx.max_text)
    if item and item not in state:
        out.append({"done": bool(values.get("done", False)), "item": item})
        state[item] = out[-1]["done"]
    ticked = values.get("ticked")
    if isinstance(ticked, list):
        wanted = {clean_text(t, ctx.max_text) for t in ticked}
        out += [{"done": name in wanted, "item": name} for name, done in state.items() if done != (name in wanted)]
    elif item and item in state and "done" in values and not out:
        out.append({"done": bool(values["done"]), "item": item})
    if not out:
        raise AppError("nothing to write: give an item or the ticked ones")
    return out


def checklist_summary(entries: Entries, params: dict[str, Any], ctx: Context) -> dict[str, Any]:
    state = checklist_state(entries)
    total = len(state)
    done = sum(state.values())
    return {
        "items": [{"text": name, "done": ok} for name, ok in state.items()],
        "ticked": [name for name, ok in state.items() if ok],
        "total": total,
        "denom": max(total, 1),
        "done_count": done,
        "left_text": ctx.plural(total - done, "left_one", "left"),
        "done_word": ctx.words["done_one" if is_one(total) else "done"],  # "1 de 1 hecho", "2 de 5 hechos": it agrees with the total
        "progress": round(done / total, 3) if total else 0.0,
        "done_text": f"{done} {ctx.words['of']} {total} {ctx.words['done_one' if is_one(total) else 'done']}",
        # What the widget lists: the items still to do, in the list's order. The phone shows as many as fit.
        "next_items": [{"text": name} for name, ok in state.items() if not ok],
    }


# --- canvas: an app of its own, whose entries are whatever it keeps ----------------------------------------------

def canvas_entries(values: dict[str, Any], params: dict[str, Any], current: Entries, ctx: Context) -> Entries:
    """One thing the app keeps: a kind the app chooses ("libro", "favorito", "respuesta"), the item and an optional note."""
    item = clean_text(values.get("item", ""), ctx.max_text)
    if not item:
        raise AppError("an entry needs an item")
    kind = clean_text(values.get("kind", ""), 40) or ctx.words["entry_kind"]
    return [{"date": given_date(values, ctx), "kind": kind, "item": item, "note": clean_text(values.get("note", ""), ctx.max_text)}]


def canvas_summary(entries: Entries, params: dict[str, Any], ctx: Context) -> dict[str, Any]:
    """The entries as the app's own screen and parts read them, newest first, with a count by kind. No figure, chart or
    layout is implied: the app decides what to make of them."""
    ordered = sorted(reversed(entries), key=lambda e: e["date"], reverse=True)  # newest first, a later line first within a day
    kinds: dict[str, int] = {}
    for e in entries:
        kinds[e["kind"]] = kinds.get(e["kind"], 0) + 1
    return {
        "count": len(entries),
        "count_text": ctx.plural(len(entries), "entry_one", "entries"),
        "kinds": kinds,
        "items": [{"kind": e["kind"], "item": e["item"], "note": e.get("note") or "", "date": e["date"].isoformat(), "when": when(e["date"], ctx.today, ctx.shared)} for e in ordered[:200]],
        "latest": ordered[0]["item"] if ordered else "",
        "latest_note": when(ordered[0]["date"], ctx.today, ctx.shared) if ordered else ctx.words["nothing_yet"],
    }


@dataclass(frozen=True)
class View:
    seed: Callable[[dict[str, Any], Context], Entries]
    entries: Callable[[dict[str, Any], dict[str, Any], Entries, Context], Entries]
    summary: Callable[[Entries, dict[str, Any], Context], dict[str, Any]]


VIEWS: dict[str, View] = {
    "tracker": View(tracker_seed, tracker_entries, tracker_summary),
    "counter": View(tracker_seed, counter_entries, counter_summary),
    "countdown": View(countdown_seed, countdown_entries, countdown_summary),
    "checklist": View(checklist_seed, checklist_entries, checklist_summary),
    "canvas": View(tracker_seed, canvas_entries, canvas_summary),
}
