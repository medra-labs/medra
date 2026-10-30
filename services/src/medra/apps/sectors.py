"""The views of the apps made for one kind of thing: water, a habit, meditation, a mood, a workout.

Each one works like the views in views.py (seed, entries, summary), and reads the note as it stands. What makes them
different is what the best apps of each kind show (docs/APPS.md): a glass that fills with the person's own cups, a
streak that counts only the days a habit is due, a session timer with a breathing pace, faces with activities, sets
with last time's figures. The tunable figures (millilitres a kilo asks for, the weight a new exercise starts at) are
the template's `numbers`.
"""

import calendar as months
import re
from datetime import date, timedelta
from typing import Any

from medra.apps.template import AppError, clean_text, number_of, time_of
from medra.apps.views import Context, Entries, View, chart_max, given_date, labels_of, last_days, tracker_seed
from medra.apps.units import amount as unit_amount, converted
from medra.apps.words import when

ICON_WATER = "glass-water"


def items_of(value: Any, limit: int) -> list[str]:
    """A list the person named, as its pieces: "250, 330, 500" or "Trabajo; Deporte"."""
    parts = [clean_text(p, limit) for p in re.split(r"[,;\n]+", str(value or ""))]
    return list(dict.fromkeys(p for p in parts if p))


def numbers_of(value: Any) -> list[float]:
    """The positive numbers of a list the person named, whole ones written whole (250, not 250.0)."""
    found = [n for n in (number_of(p) for p in items_of(value, 40)) if n is not None and n > 0]
    return [int(n) if float(n).is_integer() else n for n in found]


def entry_time(values: dict[str, Any], ctx: Context) -> str:
    return time_of(values.get("time", "")) or ctx.clock


def month_of(per_day: dict[date, float], ctx: Context, scores: dict[date, float] | None = None) -> dict[str, Any]:
    """This month as the Calendar piece takes it: a share per day, the weekday of the 1st, today, the title and the weekdays."""
    first = ctx.today.replace(day=1)
    days = months.monthrange(first.year, first.month)[1]
    dates = [first + timedelta(days=i) for i in range(days)]
    names = [m.strip() for m in ctx.shared.month_names.split(",")]
    label = names[first.month - 1] if len(names) == 12 else first.strftime("%B")
    out: dict[str, Any] = {
        "month_values": [round(min(max(per_day.get(d, 0.0), 0.0), 1.0), 3) for d in dates],
        "month_first": first.weekday(),
        "month_today": ctx.today.day - 1,
        "month_label": label,
        "weekdays": weekday_names(ctx),
    }
    if scores is not None:
        out["month_scores"] = [round(scores.get(d, 0.0), 3) for d in dates]
    return out


def weekday_names(ctx: Context) -> list[str]:
    names = [w.strip() for w in ctx.words.get("weekdays", "M,T,W,T,F,S,S").split(",")]
    return names if len(names) == 7 else ["M", "T", "W", "T", "F", "S", "S"]


def streaks(done: set[date], today: date, due: set[int] | None = None) -> tuple[int, int]:
    """The streak alive now and the best one, counting only the days that are due (weekday 1 is Monday): a day off
    neither adds to a streak nor breaks it. Today keeps the streak alive while it is not over."""
    due = due or set(range(1, 8))
    if not done:
        return 0, 0
    best = run = 0
    day = min(done)
    while day <= today:
        if day.isoweekday() in due:
            if day in done:
                run += 1
                best = max(best, run)
            elif day != today:
                run = 0
        day += timedelta(days=1)
    streak = 0
    day = today if today in done else today - timedelta(days=1)
    for _ in range(3700):
        if day.isoweekday() not in due:
            day -= timedelta(days=1)
            continue
        if day not in done:
            break
        streak += 1
        day -= timedelta(days=1)
    return streak, best


def days_text(n: int, ctx: Context) -> str:
    return ctx.plural(n, "day", "days")


def recent_of(entries: Entries, ctx: Context, title, text=None, limit: int = 12, icon: str | None = None) -> list[dict[str, str]]:
    """The latest entries newest first, as List items, with "today 11:20" style times."""
    out = []
    ordered = sorted(entries, key=lambda e: (e["date"], e.get("time", "")))  # a line added by hand for an earlier day sorts into its place
    for e in reversed(ordered[-limit:]):
        item = {"title": title(e)}
        detail = text(e) if text else None
        if detail:
            item["text"] = detail
        moment = when(e["date"], ctx.today, ctx.shared)
        item["meta"] = f"{moment} {e['time']}" if e.get("time") and e["date"] != ctx.today else (e.get("time") or moment)
        if icon:
            item["icon"] = icon
        out.append(item)
    return out


def week_of(per_day: dict[date, float], ctx: Context, goal: float = 0) -> dict[str, Any]:
    days = last_days(ctx)
    week = [round(per_day.get(d, 0.0), 2) for d in days]
    return {"week": week, "week_labels": labels_of(days, ctx), "week_max": chart_max(week, goal), "goal_line": goal if goal > 0 else None, "highlight": len(days) - 1}


# --- hydration: a glass that fills with the person's own cups ----------------------------------------------------------

def hydration_goal(params: dict[str, Any], ctx: Context) -> tuple[float, str]:
    """The day's goal in the app's unit, and how it was set: named by the person, worked out from their weight and how
    active they are, or the default."""
    n = ctx.numbers
    per_oz = n.get("ml_per_oz", 29.5735)
    to_unit = (lambda ml: ml / per_oz) if params.get("unit") == "oz" else (lambda ml: ml)
    step = n.get("round_oz", 2) if params.get("unit") == "oz" else n.get("round_ml", 50)
    named = float(params.get("goal", 0) or 0)
    if named > 0:
        return named, "named"
    extra = n.get(f"extra_{params.get('activity', 'moderate')}_ml", 0) - n.get("extra_moderate_ml", 0)
    weight = float(params.get("weight", 0) or 0)
    if weight > 0:
        ml = weight * n.get("ml_per_kg", 33) + n.get(f"extra_{params.get('activity', 'moderate')}_ml", 0)
        return round(to_unit(ml) / step) * step, "weight"
    return round(to_unit(n.get("default_goal_ml", 2000) + extra) / step) * step, "default"


def hydration_entries(values: dict[str, Any], params: dict[str, Any], current: Entries, ctx: Context) -> Entries:
    value = number_of(values.get("value"))
    if value is None or value <= 0:
        raise AppError("an amount to add must be a number above zero, such as one of the cups")
    return [{"date": given_date(values, ctx), "time": entry_time(values, ctx), "value": converted(value, values.get("unit"), params.get("unit", "ml"))}]


def hydration_summary(entries: Entries, params: dict[str, Any], ctx: Context) -> dict[str, Any]:
    unit = str(params.get("unit", "ml"))
    goal, source = hydration_goal(params, ctx)
    per_day: dict[date, float] = {}
    for e in entries:
        per_day[e["date"]] = per_day.get(e["date"], 0) + e["value"]
    today = per_day.get(ctx.today, 0)
    cups = numbers_of(params.get("cups")) or numbers_of(ctx.words.get(f"cups_{unit}", "250, 330, 500"))
    met = {d for d, v in per_day.items() if v >= goal}
    streak, best = streaks(met, ctx.today)
    last = last_days(ctx)
    logged = [per_day[d] for d in last if d in per_day]
    left = goal - today
    amount = lambda v: unit_amount(round(v, 1), {"unit": unit}, ctx.shared)  # noqa: E731
    return {
        "entries": len(entries),
        "today": today,
        "progress": round(min(today / goal, 1), 3) if goal > 0 else 0.0,
        "today_text": amount(today),
        "goal_sub": ctx.words["of_goal"].format(goal=amount(goal)),
        "left_text": ctx.words["left_to_go"].format(left=amount(left)) if left > 0 else ctx.words["goal_met"],
        "goal_text": amount(goal),
        "goal_note": ctx.words[f"goal_{source}"],
        "cups": [{"label": amount(c), "value": c} for c in cups],
        "cup_values": cups,
        "first_cup": cups[0],
        "first_cup_label": "+" + amount(cups[0]),
        "today_heading": ctx.words["today"] if today > 0 else ctx.words["nothing_today"],
        "today_log": recent_of([e for e in entries if e["date"] == ctx.today], ctx, lambda e: amount(e["value"]), icon=ICON_WATER, limit=50),
        "streak": streak,
        "streak_text": days_text(streak, ctx),
        "best_note": ctx.words["best_is"].format(best=days_text(best, ctx)),
        "avg_text": amount(round(sum(logged) / len(logged))) if logged else "-",
        "week_label": ctx.words["week_label"].format(avg=amount(round(sum(logged) / len(logged)))) if logged else ctx.words["week_none"],
        **week_of(per_day, ctx, goal),
        **month_of({d: v / goal for d, v in per_day.items()} if goal > 0 else {}, ctx),
    }


# --- habit: done on the days it is due ---------------------------------------------------------------------------------

WEEKDAY_WORDS = {
    "mon": 1, "tue": 2, "wed": 3, "thu": 4, "fri": 5, "sat": 6, "sun": 7,
    "lun": 1, "mar": 2, "mié": 3, "mie": 3, "jue": 4, "vie": 5, "sáb": 6, "sab": 6, "dom": 7,
}


def due_days(value: Any) -> set[int]:
    """The weekdays a habit is due, 1 (Monday) to 7, from "1,2,3,4,5" or "lun, mié, vie". Nothing readable is every day."""
    found: set[int] = set()
    for part in re.split(r"[,;\s]+", str(value or "").lower()):
        if part.isdigit() and 1 <= int(part) <= 7:
            found.add(int(part))
        elif part[:3] in WEEKDAY_WORDS:
            found.add(WEEKDAY_WORDS[part[:3]])
    return found or set(range(1, 8))


def habit_entries(values: dict[str, Any], params: dict[str, Any], current: Entries, ctx: Context) -> Entries:
    value = number_of(values.get("value", 1))
    if value is None or value <= 0:
        raise AppError("a count to add must be a number above zero")
    return [{"date": given_date(values, ctx), "value": value}]


def habit_summary(entries: Entries, params: dict[str, Any], ctx: Context) -> dict[str, Any]:
    goal = max(float(params.get("goal", 1) or 1), 1)
    due = due_days(params.get("days"))
    totals: dict[date, float] = {}
    for e in entries:
        totals[e["date"]] = totals.get(e["date"], 0) + e["value"]
    done = {d for d, v in totals.items() if v >= goal}
    streak, best = streaks(done, ctx.today, due)
    today = totals.get(ctx.today, 0)
    first = ctx.today.replace(day=1)
    month_days = [first + timedelta(days=i) for i in range(ctx.today.day)]
    due_so_far = [d for d in month_days if d.isoweekday() in due and (d < ctx.today or d in done)]
    rate = round(100 * sum(1 for d in due_so_far if d in done) / len(due_so_far)) if due_so_far else 0
    is_due = ctx.today.isoweekday() in due
    if today >= goal:
        ring_label, ring_sub = ctx.words["done_today"], ctx.words["tap_again"] if goal > 1 else ctx.words["see_you"]
    else:
        ring_label = f"{ctx.n(today)} / {ctx.n(goal)}" if goal > 1 else ctx.words["tap_to_do"]
        ring_sub = ctx.words["due_today"] if is_due else ctx.words["day_off"]
    month = month_of({d: min(v / goal, 1) for d, v in totals.items()}, ctx)
    days_in_month = len(month["month_values"])
    return {
        "entries": len(entries),
        "today": today,
        "today_text": f"{ctx.n(today)} / {ctx.n(goal)}",
        "progress": round(min(today / goal, 1), 3),
        "ring_label": ring_label,
        "ring_sub": ring_sub,
        "streak": streak,
        "streak_text": days_text(streak, ctx),
        "best_text": days_text(best, ctx),
        "rate_text": f"{rate}%",
        "goal": goal,
        "week_due": [d.isoweekday() in due for d in last_days(ctx)],
        "total": sum(totals.values()),
        "recent": recent_of(entries, ctx, lambda e: f"+{ctx.n(e['value'])}"),
        "month_off": [i for i in range(days_in_month) if (first + timedelta(days=i)).isoweekday() not in due],
        **month,
        **week_of(totals, ctx, goal),
    }


# --- meditation: sessions of a length, with a breathing pace -----------------------------------------------------------

def minutes_text(minutes: float, ctx: Context) -> str:
    hours, rest = divmod(round(minutes), 60)
    if hours:
        return ctx.words["hours_minutes"].format(h=hours, m=rest) if rest else ctx.words["hours"].format(h=hours)
    return ctx.words["minutes"].format(m=ctx.n(round(minutes, 1)))


def meditation_entries(values: dict[str, Any], params: dict[str, Any], current: Entries, ctx: Context) -> Entries:
    minutes = number_of(values.get("minutes", values.get("value")))
    if minutes is None or minutes <= 0:
        raise AppError("a session needs its minutes, a number above zero")
    return [{"date": given_date(values, ctx), "time": entry_time(values, ctx), "minutes": minutes}]


def meditation_summary(entries: Entries, params: dict[str, Any], ctx: Context) -> dict[str, Any]:
    lengths = sorted(set(numbers_of(params.get("lengths")))) or [1, 5, 10]
    chosen = float(params.get("length", 0) or 0)
    if entries and entries[-1]["minutes"] in lengths:
        chosen = entries[-1]["minutes"]
    index = lengths.index(chosen) if chosen in lengths else 0
    goal = float(params.get("goal", 0) or 0)
    per_day: dict[date, float] = {}
    for e in entries:
        per_day[e["date"]] = per_day.get(e["date"], 0) + e["minutes"]
    sat = {d for d, v in per_day.items() if v >= (goal or 0.01)}
    streak, best = streaks(sat, ctx.today)
    days = last_days(ctx)
    week_total = sum(per_day.get(d, 0) for d in days)
    return {
        "entries": len(entries),
        "lengths": [max(1, round(m * 60)) for m in lengths],
        "length_minutes": lengths,
        "length_index": index,
        "bell": params.get("bell", "on") == "on",
        "phrases": [p.strip() for p in str(params.get("phrases") or "").split("|") if p.strip()],
        "today_text": minutes_text(per_day.get(ctx.today, 0), ctx),
        "total_text": minutes_text(sum(per_day.values()), ctx),
        "sessions_text": ctx.plural(len(entries), "session", "sessions"),
        "week_text": minutes_text(week_total, ctx),
        "today_note": ctx.words["today_note"].format(today=minutes_text(per_day.get(ctx.today, 0), ctx)),
        "streak": streak,
        "streak_text": days_text(streak, ctx),
        "best_note": ctx.words["best_is"].format(best=days_text(best, ctx)),
        "recent": recent_of(entries, ctx, lambda e: minutes_text(e["minutes"], ctx), icon="wind"),
        **week_of(per_day, ctx, goal),
        **month_of({d: (min(v / goal, 1) if goal else 1.0) for d, v in per_day.items()}, ctx),
    }


# --- mood: a face, what you did, a note --------------------------------------------------------------------------------

def faces_of(params: dict[str, Any], ctx: Context) -> list[str]:
    found = items_of(params.get("faces"), 24)
    return found if len(found) >= 2 else items_of(ctx.words["faces"], 24)


def face_score(index: int, count: int) -> float:
    return round(index / (count - 1), 3) if count > 1 else 1.0


def mood_entries(values: dict[str, Any], params: dict[str, Any], current: Entries, ctx: Context) -> Entries:
    faces = faces_of(params, ctx)
    raw = values.get("mood")
    label = None
    if isinstance(raw, int | float) and not isinstance(raw, bool) and 0 <= int(raw) < len(faces):
        label = faces[int(raw)]
    elif isinstance(raw, str):
        found = [f for f in faces if f.lower() == raw.strip().lower()]
        label = found[0] if found else (faces[int(raw)] if raw.strip().isdigit() and int(raw) < len(faces) else None)
    if label is None:
        raise AppError("pick a face first: mood is one of " + ", ".join(faces))
    acts = values.get("activities") or []
    acts_text = ", ".join(clean_text(a, 40) for a in acts if str(a).strip()) if isinstance(acts, list) else clean_text(acts, ctx.max_text)
    note = clean_text(values.get("note") or "", ctx.max_text)
    return [{"date": given_date(values, ctx), "time": entry_time(values, ctx), "mood": label, "activities": acts_text, "note": note}]


def mood_summary(entries: Entries, params: dict[str, Any], ctx: Context) -> dict[str, Any]:
    faces = faces_of(params, ctx)
    lower = [f.lower() for f in faces]
    scored = [(e, lower.index(e["mood"].lower())) for e in entries if e["mood"].lower() in lower]
    per_day: dict[date, list[float]] = {}
    for e, i in scored:
        per_day.setdefault(e["date"], []).append(face_score(i, len(faces)))
    first = ctx.today.replace(day=1)
    counts = [0] * len(faces)
    for e, i in scored:
        if e["date"] >= first:
            counts[i] += 1
    month_scores = [s for e, i in scored if e["date"] >= first for s in [face_score(i, len(faces))]]
    average = sum(month_scores) / len(month_scores) if month_scores else None
    streak, best = streaks(set(per_day), ctx.today)
    today = [e for e, _ in scored if e["date"] == ctx.today]
    activities = items_of(params.get("activities"), 30) or items_of(ctx.words["activities"], 30)
    days = last_days(ctx)
    day_scores = {d: sum(v) / len(v) for d, v in per_day.items()}
    return {
        "entries": len(entries),
        "faces": [{"label": f, "score": face_score(i, len(faces))} for i, f in enumerate(faces)],
        "face_labels": faces,
        "face_scores": [face_score(i, len(faces)) for i in range(len(faces))],
        "activities": activities,
        "today_text": today[-1]["mood"] if today else "-",
        "today_note": ctx.words["logged_at"].format(time=today[-1]["time"]) if today else ctx.words["not_yet_today"],
        # The widget's face: 1 when today has a mood, with its score on the better-or-worse scale.
        "today_logged": 1 if today else 0,
        "today_score": round(day_scores.get(ctx.today, 0.5), 3),
        # The week as tiles: a day with a mood is 1 and coloured by its score; a day without stays empty.
        "week_logged": [1 if d in day_scores else 0 for d in days],
        "week_scores": [round(day_scores.get(d, 0.0), 3) for d in days],
        "week_labels": labels_of(days, ctx),
        "highlight": len(days) - 1,
        "average_text": faces[round(average * (len(faces) - 1))] if average is not None else "-",
        "counts": counts,
        "count_max": chart_max([float(c) for c in counts], 0),
        "top": max(range(len(counts)), key=lambda i: counts[i]) if any(counts) else len(counts) - 1,
        "streak": streak,
        "streak_text": days_text(streak, ctx),
        "best_note": ctx.words["best_is"].format(best=days_text(best, ctx)),
        "recent": recent_of(entries, ctx, lambda e: e["mood"], lambda e: " · ".join(p for p in (e["activities"], e["note"]) if p), icon="smile"),
        **month_of({d: 1.0 for d in per_day}, ctx, {d: sum(v) / len(v) for d, v in per_day.items()}),
    }


# --- workout: sets with last time's figures ----------------------------------------------------------------------------

def workout_entries(values: dict[str, Any], params: dict[str, Any], current: Entries, ctx: Context) -> Entries:
    exercise = clean_text(values.get("exercise") or "", 60)
    weight = number_of(values.get("weight", 0))
    reps = number_of(values.get("reps"))
    if not exercise:
        raise AppError("a set needs its exercise")
    if weight is None or weight < 0 or reps is None or reps <= 0:
        raise AppError("a set needs a weight of zero or more and reps above zero")
    return [{"date": given_date(values, ctx), "time": entry_time(values, ctx), "exercise": exercise, "weight": weight, "reps": int(reps)}]


def workout_summary(entries: Entries, params: dict[str, Any], ctx: Context) -> dict[str, Any]:
    unit = str(params.get("unit", "kg"))
    names = items_of(params.get("exercises"), 60)
    for e in entries:  # an exercise logged by hand joins the list
        if e["exercise"].lower() not in {n.lower() for n in names}:
            names.append(e["exercise"])
    if not names:
        names = items_of(ctx.words["exercises"], 60)
    last: dict[str, dict[str, Any]] = {}
    for e in entries:
        last[e["exercise"].lower()] = e
    start_w, start_r = ctx.numbers.get("start_weight", 20), int(ctx.numbers.get("start_reps", 10))
    set_text = lambda e: ctx.words["set"].format(weight=f"{ctx.n(e['weight'])} {unit}", reps=int(e["reps"]))  # noqa: E731
    exercises = []
    for n in names:
        e = last.get(n.lower())
        item: dict[str, Any] = {"name": n, "weight": e["weight"] if e else start_w, "reps": int(e["reps"]) if e else start_r}
        if e:
            item["last"] = f"{set_text(e)}, {when(e['date'], ctx.today, ctx.shared)}"
        exercises.append(item)
    current = next((i for i, n in enumerate(names) if entries and n.lower() == entries[-1]["exercise"].lower()), 0)
    volume: dict[date, float] = {}
    for e in entries:
        volume[e["date"]] = volume.get(e["date"], 0) + e["weight"] * e["reps"]
    today = [e for e in entries if e["date"] == ctx.today]
    days = last_days(ctx)
    trained = sum(1 for d in days if d in volume)
    return {
        "entries": len(entries),
        "exercises": exercises,
        "names": names,
        "current": current,
        "weight": exercises[current]["weight"],
        "reps": exercises[current]["reps"],
        "today_sets": recent_of(today, ctx, lambda e: e["exercise"], set_text, limit=60),
        "best": {n: max((e["weight"] for e in entries if e["exercise"].lower() == n.lower()), default=0) for n in names},
        "volume_text": f"{ctx.n(round(volume.get(ctx.today, 0)))} {unit}",
        "sets_text": ctx.plural(len(today), "set_one", "sets"),
        "days_text": ctx.words["days_of"].format(n=trained, of=len(days)),
        "week_volume_text": f"{ctx.n(round(sum(volume.get(d, 0) for d in days)))} {unit}",
        "last_text": ctx.words["last_session"].format(set=f"{entries[-1]['exercise']} {set_text(entries[-1])}", when=when(entries[-1]["date"], ctx.today, ctx.shared)) if entries else ctx.words["no_sets"],
        "unit": unit,
        **week_of(volume, ctx),
    }


SECTOR_VIEWS: dict[str, View] = {
    "hydration": View(tracker_seed, hydration_entries, hydration_summary),
    "counter": View(tracker_seed, habit_entries, habit_summary),
    "meditation": View(tracker_seed, meditation_entries, meditation_summary),
    "mood": View(tracker_seed, mood_entries, mood_summary),
    "workout": View(tracker_seed, workout_entries, workout_summary),
}
