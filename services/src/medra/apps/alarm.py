"""The Despertador app's view (services/apps/alarm-clock.json): the server's own plan (medra/alarm_clock.py,
`AlarmClock.app_view`) said in the person's language, for its part and its widget.

It is a note view only in form: the note keeps nothing, and the time is changed through `alarm_clock_set`, which changes
Medra's own plan and reads it back. The figures come from `ctx.sources["alarm_clock"]`, which the server sets; a book on
its own has none, and the app then says it cannot reach the Despertador. Nothing here raises on odd data.
"""

from datetime import date
from typing import Any

from medra.apps.template import AppError
from medra.apps.views import Context, Entries, View

SOURCE = "alarm_clock"


def hm_minutes(value: Any) -> int | None:
    """HH:MM as minutes from midnight, or None."""
    try:
        h, m = (int(p) for p in str(value).split(":"))
    except (TypeError, ValueError):
        return None
    return h * 60 + m if 0 <= h < 24 and 0 <= m < 60 else None


def first(*values: int | None) -> int | None:
    """The first value that is not None (midnight is 0, and still a time)."""
    return next((v for v in values if v is not None), None)


def iso_day(value: Any) -> date | None:
    try:
        return date.fromisoformat(str(value))
    except ValueError:
        return None


def alarm_entries(values: dict[str, Any], params: dict[str, Any], current: Entries, ctx: Context) -> Entries:
    raise AppError("the Despertador's time is changed with alarm_clock_set, not written in the note", 400)


def duration_text(total: int, ctx: Context) -> str:
    h, m = divmod(max(total, 0), 60)
    return ctx.words["hours_minutes"].format(h=h, m=f"{m:02d}") if m else ctx.words["hours_only"].format(h=h)


def day_name(day: date, ctx: Context) -> str:
    names = [n.strip() for n in ctx.words["weekday_names"].split(",")]
    return names[day.weekday()] if len(names) == 7 else day.isoformat()


def short_day(day: date, ctx: Context) -> str:
    letters = [n.strip() for n in ctx.words["weekdays"].split(",")]
    return letters[day.weekday()] if len(letters) == 7 else day.isoformat()[5:]


def why_of(row: dict[str, Any], view: dict[str, Any], ctx: Context) -> tuple[str, str]:
    """Why the next morning's time is what it is, in the person's language: a sentence for the app and a few words for
    the widget. From the row's `source` and `because`, never from its English `why`."""
    w = ctx.words
    source, because, time = row.get("source"), row.get("because") or {}, row.get("time") or ""
    lead = w["why_holiday"].format(holiday=because["holiday"]) if because.get("holiday") else ""
    if source == "calendar":
        return w["why_calendar"].format(title=because.get("title") or "", time=time), w["short_calendar"].format(title=because.get("title") or "", time=time)
    if source == "first_event":
        said = {"title": because.get("title") or "", "event_at": because.get("event_at") or "", "lead": because.get("lead") or ""}
        return w["why_first_event"].format(**said), w["short_first_event"].format(**said)
    if source == "usual":
        return w["why_usual"], w["short_usual"]
    if source == "not_a_day":
        day = iso_day(row.get("for"))
        return w["why_not_a_day"].format(day=day_name(day, ctx) if day else ""), ""
    if source == "after_sleep":
        hours = duration_text(round(float(because.get("hours") or view.get("sleep_hours") or 0) * 60), ctx)
        text = lead + w["why_after_sleep"].format(off=because.get("off") or "", hours=hours, time=time)
        if because.get("capped"):
            text += w["why_capped"].format(latest=because["capped"])
        return text, w["short_after_sleep"].format(hours=hours)
    if source == "after_sleep_later":
        return lead + w["why_later"].format(plan_at=because.get("plan_at") or ""), w["short_later"].format(plan_at=because.get("plan_at") or "")
    if source == "cache":
        day = iso_day(because.get("from"))
        return w["why_cache"].format(day=day_name(day, ctx) if day else "", at=because.get("at") or ""), w["short_cache"].format(at=because.get("at") or "")
    if source == "passed":
        return lead + w["why_passed"], ""
    if source == "hand":
        was = because.get("rule_time")
        return (w["why_hand"].format(time=was) if was else w["why_hand_none"]), w["short_hand"]
    if source == "skipped":
        return w["why_skipped"], w["short_skipped"]
    return lead + w["why_nothing"], ""


def sleep_of(row: dict[str, Any], view: dict[str, Any], ctx: Context) -> tuple[str, str, int]:
    """How long the person would sleep before the next wake, and its step on the better-or-worse scale (1 to 4, 0 for
    none): from when the phone went off last night, or else the usual bedtime learned, against the night's sleep the
    rule counts (`alarm_clock.after_sleep.sleep_hours`)."""
    wake = hm_minutes(row.get("time"))
    if wake is None or row.get("source") == "skipped":
        return "", "", 0
    off = first(hm_minutes((row.get("because") or {}).get("off")), hm_minutes((view.get("sleep") or {}).get("start")))
    if off is None:
        return "", "", 0
    slept = (wake - off) % 1440
    target = float(view.get("sleep_hours") or 0) * 60
    n = ctx.numbers
    share = slept / target if target else 1.0
    level = 4 if share >= n.get("sleep_ok", 1.0) else 3 if share >= n.get("sleep_near", 0.9) else 2 if share >= n.get("sleep_short", 0.8) else 1
    hours = duration_text(slept, ctx)
    return ctx.words["sleep"].format(hours=hours), hours, level


def steps_of(row: dict[str, Any], view: dict[str, Any], ctx: Context) -> list[dict[str, Any]]:
    """What happens on the morning, in order: each step of `alarm_clock.steps` and the speech, at its time, and whether the
    routine has what that step needs (the template's `needs`)."""
    w = ctx.words
    routine = view.get("routine") or {}
    needs = routine.get("needs") or {}
    broken = bool(routine.get("error")) and not routine.get("missing")
    out = []
    for step in row.get("steps") or []:
        kind = str(step.get("kind") or "")
        key = f"step_{kind}"
        if key in w:
            out.append({"kind": kind, "label": w[key], "at": step.get("at") or "", "ready": not broken and not needs.get(kind)})
    speech = next((s for s in row.get("would") or [] if s.get("kind") == "model"), None)
    if speech is not None:
        out.append({"kind": "speech", "label": w["step_speech"], "at": speech.get("at") or "", "ready": not broken and not needs.get("speech")})
    return out


def routine_text(view: dict[str, Any], ctx: Context) -> str:
    routine = view.get("routine") or {}
    missing = len(routine.get("missing") or [])
    if routine.get("ready"):
        return ctx.words["routine_ready"]
    if missing:
        return ctx.words["routine_missing_one" if missing == 1 else "routine_missing"].format(n=missing)
    return ctx.words["routine_broken"]


def made_of(view: dict[str, Any], ctx: Context) -> list[dict[str, Any]]:
    """The latest rows: when each was worked out, how, and the time it gave."""
    out = []
    for r in view.get("made") or []:
        made = str(r.get("made") or "")
        day = iso_day(made[:10])
        by = ctx.words.get(f"made_{r.get('trigger')}", "")
        when = f"{short_day(day, ctx)} {day.day} · {made[11:16]}" if day else made[:16]
        out.append({"title": by, "text": r.get("time") or ctx.words["no_time"], "meta": when})
    return out


def week_of(view: dict[str, Any], ctx: Context) -> list[dict[str, Any]]:
    out = []
    for d in view.get("week") or []:
        day = iso_day(d.get("for"))
        if day is None:
            continue
        out.append({
            "day": short_day(day, ctx),
            "name": day_name(day, ctx),
            "time": d.get("time") or ctx.words["no_time"],
            "other": d.get("other") or "",
            "next": d.get("for") == view.get("morning"),
            "ahead": bool(d.get("ahead")),
            "skipped": d.get("source") == "skipped",
        })
    return out


def alarm_summary(entries: Entries, params: dict[str, Any], ctx: Context) -> dict[str, Any]:
    """The `{{data.x}}` of the Despertador's screen, part and widget."""
    w = ctx.words
    empty = {"state": "unlinked", "quiet_text": "", "when_text": "", "time_text": w["no_time"], "time": "", "rule_time": "", "morning": "", "hand": "",
             "why_text": w["unlinked"], "why_short": "", "sleep_text": "", "sleep_hours_text": "", "sleep_level": 0, "steps": [], "routine_text": "", "week": [], "has_other": False,
             "made": [], "base_minutes": int(ctx.numbers.get("default_wake", 420)), "step_minutes": int(ctx.numbers.get("adjust_step", 5)), "widget_note": w["unlinked"]}
    source = ctx.sources.get(SOURCE)
    try:
        view = source() if source is not None else None
    except Exception:
        view = None
    if not isinstance(view, dict):
        return empty
    if view.get("mode") == "off":
        return {**empty, "state": "off", "why_text": w["off"], "widget_note": w["off"]}
    row = view.get("next") or {}
    morning = iso_day(view.get("morning"))
    today = iso_day(view.get("today"))
    if morning is not None and today is not None:
        rel = w["today"] if morning == today else w["tomorrow"] if (morning - today).days == 1 else ""
        when = w["when"].format(when=rel, day=day_name(morning, ctx)) if rel else day_name(morning, ctx).capitalize()
    else:
        when = ""
    why, short = why_of(row, view, ctx)
    sleep, sleep_hours, level = sleep_of(row, view, ctx)
    hand = view.get("hand")
    rule_time = (row.get("by_rule") or {}).get("time") if row.get("by_rule") else row.get("time")
    base = first(hm_minutes(row.get("time")), hm_minutes(rule_time), hm_minutes((view.get("sleep") or {}).get("end")), int(ctx.numbers.get("default_wake", 420)))
    week = week_of(view, ctx)
    return {
        **empty,
        "state": "on",
        "quiet_text": w["trying"] if view.get("mode") in ("shadow", "active") else "",
        "when_text": when,
        "time_text": row.get("time") or w["no_time"],
        "time": row.get("time") or "",
        "rule_time": rule_time or "",
        "morning": view.get("morning") or "",
        "hand": ("skip" if hand.get("time") is None else "time") if isinstance(hand, dict) else "",
        "why_text": why,
        "why_short": short,
        "sleep_text": sleep,
        "sleep_hours_text": sleep_hours,
        "sleep_level": level,
        "steps": steps_of(row, view, ctx),
        "routine_text": routine_text(view, ctx),
        "week": week,
        "has_other": any(d["other"] for d in week),
        "made": made_of(view, ctx),
        "base_minutes": base,
        "widget_note": short or why,
    }


ALARM_VIEWS: dict[str, View] = {"alarm_clock": View(lambda params, ctx: [], alarm_entries, alarm_summary)}
