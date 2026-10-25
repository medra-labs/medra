"""The person's own figures as apps: sleep, workouts, code, the home and correlations (docs/plans/v1-and-phase-6.md, P6).

One rule for the five views. `PanelSources.figures(view, params, numbers)` reads a view's figures from what Medra keeps
or reaches, and `summary(view, figures, ...)` turns them into the `{{data.x}}` of its template. A panel app is a live app
(apps/live.py): opening it reads the figures again once they are older than `panel.refresh_minutes[view]`, and
`GET /panel/{view}` gives the same figures, so a day can be checked against the brainserver panel.

- sleep: nights from the inferred store; for each morning, the first model of `panel.night_models` that has one.
- workouts: visit rows labelled as a workout (an import), and visits to the gym the person named.
- code: commits per day from the GitHub connector's tool, for the repositories the person named. With no connector, a
  state that says the app waits for one.
- home: the sensors the person chose, through the Home Assistant connection. The token stays in the vault. Read only.
- correlations: sleep on days with and without a workout, and commits after a long and a short night.

Figures are plain JSON, kept in the app's snapshot. A source that cannot answer says why in `state`, never with a guess.
"""

import json
from collections import Counter
from collections.abc import Callable
from dataclasses import dataclass
from datetime import date, datetime, timedelta
from typing import Any

from medra.apps.template import AppError, AppTemplate, number_of
from medra.apps.views import Context, chart_max, labels_of
from medra.apps.words import is_one, short_date, when
from medra.harness.manifest import Permission
from medra.learning.importer import gyms, near
from medra.learning.inferred import InferredStore
from medra.learning.learners import circular_median, clock
from medra.learning.visits import VISIT_MODEL
from medra.settings import PANEL_VIEWS, Settings

OK = "ok"


class PanelError(AppError):
    pass


def moment(text: Any) -> datetime | None:
    try:
        return datetime.fromisoformat(str(text))
    except (TypeError, ValueError):
        return None


def days_param(params: dict[str, Any], numbers: dict[str, float], key: str, fallback: float, limit: int) -> int:
    """How many days back a read covers: the app's param, else its template's number, at most [limit]."""
    raw = number_of(params.get(key)) if params.get(key) not in (None, "") else None
    days = int(raw if raw and raw > 0 else numbers.get(key, fallback))
    return max(1, min(days, limit))


# --- the pure parts: rows into figures -------------------------------------------------------------------------------

def nights_of(rows: list[dict[str, Any]], models: list[str]) -> list[dict[str, Any]]:
    """One night per morning, from the first model in [models] that has it, oldest first. A gap row is no night."""
    best: dict[str, tuple[int, dict[str, Any]]] = {}
    for r in rows:
        value = r.get("value") or {}
        model = r.get("model")
        start, end = moment(r.get("start")), moment(r.get("end"))
        if r.get("state", "inferred") != "inferred" or value.get("label") != "sleep" or model not in models or start is None or end is None:
            continue
        morning = str(value.get("morning") or end.date().isoformat())[:10]
        rank = models.index(model)
        if morning not in best or rank < best[morning][0]:
            best[morning] = (rank, r)
    out = []
    for morning in sorted(best):
        r = best[morning][1]
        start, end = moment(r["start"]), moment(r["end"])
        assert start is not None and end is not None
        hours = number_of((r.get("value") or {}).get("hours"))
        out.append({
            "morning": morning,
            "hours": round(hours if hours is not None else (end - start).total_seconds() / 3600, 2),
            "bed": start.strftime("%H:%M"),
            "wake": end.strftime("%H:%M"),
            "model": r["model"],
        })
    return out


def workouts_of(rows: list[dict[str, Any]], gym_places: set[tuple[str, int]], labels: list[str], min_minutes: float, same_minutes: int) -> list[dict[str, Any]]:
    """The visits that are workouts, oldest first: one labelled as such (an import), or a stay at the gym the person
    named that lasted [min_minutes]. Two that start within [same_minutes] of each other are one."""
    kept: list[dict[str, Any]] = []
    out = []
    for r in sorted(rows, key=lambda r: str(r.get("start"))):
        value = r.get("value") or {}
        start, end = moment(r.get("start")), moment(r.get("end"))
        if r.get("state", "inferred") != "inferred" or start is None or end is None:
            continue
        labelled = value.get("label") in labels
        at_gym = r.get("model") == VISIT_MODEL and (str(value.get("place")), int(value.get("group", 0) or 0)) in gym_places
        if not (labelled or at_gym):
            continue
        minutes = number_of(value.get("minutes"))
        minutes = minutes if minutes is not None else (end - start).total_seconds() / 60
        if minutes < min_minutes or near(r, kept, same_minutes):
            continue
        kept.append(r)
        out.append({"day": start.date().isoformat(), "start": start.strftime("%H:%M"), "minutes": int(round(minutes)), "activity": str(value.get("activity") or ""), "model": r.get("model")})
    return out


def repos_of(value: Any, limit: int) -> list[tuple[str, str]]:
    """The repositories the person named, as owner and name: "JoseEstevez520/medra, JoseEstevez520/elastic-ui"."""
    out: list[tuple[str, str]] = []
    for piece in str(value or "").replace(";", ",").replace("\n", ",").split(","):
        owner, _, repo = piece.strip().removeprefix("https://github.com/").strip("/").partition("/")
        if owner and repo and "/" not in repo and (owner, repo) not in out:
            out.append((owner, repo))
    return out[:limit]


def commit_moments(text: str) -> list[datetime] | None:
    """When each commit in a list_commits answer was made: its author's date, else its committer's. None when the
    answer is not a list of commits (an error from the tool)."""
    try:
        found = json.loads(text)
    except (TypeError, ValueError):
        return None
    if isinstance(found, dict):
        found = found.get("commits", found.get("items"))
    if not isinstance(found, list):
        return None
    out = []
    for item in found:
        if not isinstance(item, dict):
            continue
        commit = item.get("commit") if isinstance(item.get("commit"), dict) else item
        for who in ("author", "committer"):
            person = commit.get(who) if isinstance(commit.get(who), dict) else {}
            at = moment(str(person.get("date", "")).replace("Z", "+00:00"))
            if at is not None:
                out.append(at)
                break
        else:
            at = moment(str(item.get("date", "")).replace("Z", "+00:00"))
            if at is not None:
                out.append(at)
    return out


def average(values: list[float]) -> float | None:
    return round(sum(values) / len(values), 2) if values else None


def correlate(nights: list[dict[str, Any]], workouts: list[dict[str, Any]], commits: dict[str, int] | None, numbers: dict[str, float]) -> dict[str, Any]:
    """Two comparisons over the same mornings. Sleep: the nights of a morning whose day (moved `workout_night_offset`
    days) had a workout, against the rest. Commits: the day after a night of `good_sleep_hours` or more, against the
    day after a shorter one, only when the commits are known."""
    offset = int(numbers.get("workout_night_offset", 0))
    trained = {w["day"] for w in workouts}
    good = float(numbers.get("good_sleep_hours", 6))
    with_w, without_w, long_c, short_c = [], [], [], []
    for n in nights:
        day = (date.fromisoformat(n["morning"]) - timedelta(days=offset)).isoformat()
        (with_w if day in trained else without_w).append(n["hours"])
        if commits is not None:
            (long_c if n["hours"] >= good else short_c).append(float(commits.get(n["morning"], 0)))
    out: dict[str, Any] = {
        "sleep_by_workout": {"with": {"avg": average(with_w), "n": len(with_w)}, "without": {"avg": average(without_w), "n": len(without_w)}},
    }
    if commits is not None:
        out["commits_by_sleep"] = {"long": {"avg": average(long_c), "n": len(long_c)}, "short": {"avg": average(short_c), "n": len(short_c)}}
    return out


# --- reading them: one source per view, all through `figures` --------------------------------------------------------

@dataclass
class PanelSources:
    """Where the views read from. Each piece may be missing (a test, a server without learning or Home Assistant): the
    view that needs it then says so in `state`."""

    settings: Settings
    inferred: InferredStore | None = None
    home: Any = None  # home_assistant.Home
    connectors: Any = None  # connectors.Connectors
    tools: dict[str, Any] | None = None  # the tool registry, where a connector's tools are
    now: Callable[[], datetime] | None = None

    def today(self) -> date:
        return (self.now() if self.now else datetime.now().astimezone()).date()

    async def figures(self, view: str, params: dict[str, Any], numbers: dict[str, float]) -> dict[str, Any]:
        """The figures of [view], as its app and GET /panel/{view} show them. The one way in for every view."""
        source = SOURCES.get(view)
        if source is None:
            raise PanelError(f"there is no panel view called {view}", 404)
        today = self.today()
        return {"view": view, "today": today.isoformat(), **await source(self, params, numbers, today)}

    # the pieces the views share

    def _nights(self, since: date, today: date) -> list[dict[str, Any]]:
        if self.inferred is None:
            return []
        return [n for n in nights_of(self.inferred.read("night", since - timedelta(days=1), today), self.settings.panel.night_models) if since.isoformat() <= n["morning"] <= today.isoformat()]

    def _workouts(self, since: date, today: date, numbers: dict[str, float]) -> tuple[list[dict[str, Any]], bool]:
        """The workouts from [since] to [today], and whether a gym is named at all."""
        if self.inferred is None:
            return [], False
        c = self.settings.learning.brain_tracker
        oldest = today - timedelta(days=self.settings.learning.inferred.retention_days)
        places = gyms(c, self.inferred, oldest, today)
        rows = self.inferred.read("visit", since, today)
        found = workouts_of(rows, places, self.settings.panel.workout_labels, float(numbers.get("min_minutes", 0)), c.duplicate_minutes)
        return [w for w in found if since.isoformat() <= w["day"] <= today.isoformat()], bool(places)

    def _code_connector(self) -> tuple[str, Any] | None:
        if self.connectors is None:
            return None
        wanted = self.settings.panel.code_catalog
        return next(((name, live) for name, live in self.connectors.live.items() if name == wanted or getattr(live.config, "catalog", None) == wanted), None)

    async def _commits(self, params: dict[str, Any], since: date, today: date) -> dict[str, Any]:
        """Commits per day from the connector, or the state that says why there are none."""
        p = self.settings.panel
        found = self._code_connector()
        if found is None:
            return {"state": "no_connector"}
        name, live = found
        if not self.connectors.enabled(name) or str(getattr(live.state, "value", live.state)) != "connected":
            return {"state": "connector_off", "connector": name}
        entry = (self.tools or {}).get(tool_for(name, p.code_tool))
        if entry is None:
            return {"state": "no_tool", "connector": name}
        if self.connectors.chosen(name, p.code_tool) is Permission.DENY:
            return {"state": "denied", "connector": name}
        repos = repos_of(params.get("repos"), p.code_max_repos)
        if not repos:
            return {"state": "no_repos", "connector": name}
        zone = (self.now() if self.now else datetime.now().astimezone()).tzinfo
        per_day: Counter[str] = Counter()
        per_repo: dict[str, int] = {}
        failed = []
        author = str(params.get("author") or "").strip()
        for owner, repo in repos:
            args: dict[str, Any] = {"owner": owner, "repo": repo, "perPage": p.code_per_page, **({"author": author} if author else {})}
            try:
                moments = commit_moments(str(await entry.run(args)))
            except Exception:  # the connector says its own state; this repository is counted as failed
                moments = None
            if moments is None:
                failed.append(f"{owner}/{repo}")
                continue
            days = [(m.astimezone(zone) if zone else m).date() for m in moments]
            kept = [d.isoformat() for d in days if since <= d <= today]
            per_day.update(kept)
            per_repo[f"{owner}/{repo}"] = len(kept)
        if len(failed) == len(repos):
            return {"state": "failed", "connector": name, "failed": failed}
        return {"state": OK, "connector": name, "per_repo": p.code_per_page, "days": [{"day": d, "commits": per_day[d]} for d in sorted(per_day)], "repos": [{"repo": r, "commits": n} for r, n in per_repo.items()], "failed": failed}


def tool_for(connector: str, tool: str) -> str:
    from medra.connectors import tool_name

    return tool_name(connector, tool)


async def sleep_source(s: PanelSources, params: dict[str, Any], numbers: dict[str, float], today: date) -> dict[str, Any]:
    span = days_param(params, numbers, "days", max(numbers.get("month_days", 30), 2 * numbers.get("week_days", 7)), s.settings.panel.max_days)
    nights = s._nights(today - timedelta(days=span - 1), today)
    return {"state": OK if nights else "empty", "days": span, "nights": nights}


async def workouts_source(s: PanelSources, params: dict[str, Any], numbers: dict[str, float], today: date) -> dict[str, Any]:
    span = days_param(params, numbers, "days", numbers.get("weeks", 8) * 7, s.settings.panel.max_days)
    found, gym = s._workouts(today - timedelta(days=span - 1), today, numbers)
    return {"state": OK if found else "empty", "days": span, "gym_named": gym, "workouts": found}


async def code_source(s: PanelSources, params: dict[str, Any], numbers: dict[str, float], today: date) -> dict[str, Any]:
    span = days_param(params, numbers, "days", numbers.get("month_days", 30), s.settings.panel.max_days)
    return {"days": span, **await s._commits(params, today - timedelta(days=span - 1), today)}


async def home_source(s: PanelSources, params: dict[str, Any], numbers: dict[str, float], today: date) -> dict[str, Any]:
    from medra.home_assistant import HomeError

    classes = s.settings.panel.home_device_classes
    chosen = {k: str(params.get(k) or "").strip() for k in classes}
    if s.home is None:
        return {"state": "not_connected", "readings": {}, "candidates": []}
    try:
        rows = await s.home.entities([])
    except HomeError as error:
        return {"state": "not_connected" if error.reason == "not_connected" else "failed", "reason": error.reason, "readings": {}, "candidates": []}
    by_id = {r["entity_id"]: r for r in rows}
    readings = {}
    for key, entity in chosen.items():
        if entity:
            row = by_id.get(entity)
            readings[key] = {"entity_id": entity, "missing": True} if row is None else {k: row[k] for k in ("entity_id", "name", "state", "unit") if k in row}
    wanted = set(classes.values())
    candidates = [{k: r[k] for k in ("entity_id", "name", "state", "unit", "device_class") if k in r} for r in rows if r.get("device_class") in wanted]
    return {"state": OK if readings else "not_chosen", "readings": readings, "candidates": candidates}


async def correlations_source(s: PanelSources, params: dict[str, Any], numbers: dict[str, float], today: date) -> dict[str, Any]:
    span = days_param(params, numbers, "days", 60, s.settings.panel.max_days)
    since = today - timedelta(days=span - 1)
    nights = s._nights(since, today)
    workouts, _ = s._workouts(since, today, numbers)
    code = await s._commits(params, since, today)
    commits = {d["day"]: d["commits"] for d in code.get("days", [])} if code["state"] == OK else None
    return {
        "state": OK if nights else "empty",
        "days": span,
        "nights": len(nights),
        "workout_days": len({w["day"] for w in workouts}),
        "code_state": code["state"],
        **correlate(nights, workouts, commits, numbers),
    }


SOURCES = {"sleep": sleep_source, "workouts": workouts_source, "code": code_source, "home": home_source, "correlations": correlations_source}


def template_of(templates: dict[str, AppTemplate], view: str) -> AppTemplate | None:
    """The template that shows [view]; its numbers are the view's tunable figures, in the app and in GET /panel."""
    return next((t for t in templates.values() if t.view == view), None)


# --- the figures as words: the `{{data.x}}` of each template ---------------------------------------------------------

def duration(hours: float, ctx: Context) -> str:
    """"7 h 25 min", "8 h"."""
    h, m = divmod(int(round(hours * 60)), 60)
    return ctx.words["hours_minutes"].format(h=h, m=m) if m else ctx.words["hours_only"].format(h=h)


def span_days(today: date, n: int) -> list[date]:
    return [today - timedelta(days=k) for k in range(n - 1, -1, -1)]


def waiting(ctx: Context, key: str, **values: Any) -> dict[str, Any]:
    return {"variant": "waiting", "status_text": ctx.words[key].format(**values), "candidates": []}


def sleep_summary(fig: dict[str, Any], params: dict[str, Any], ctx: Context) -> dict[str, Any]:
    w, n = ctx.words, ctx.numbers
    nights = {x["morning"]: x for x in fig.get("nights") or []}
    if not nights:
        return waiting(ctx, "empty")
    goal = float(params.get("goal", 0) or 0)
    week_days, month_days = int(n.get("week_days", 7)), int(n.get("month_days", 30))
    week = span_days(ctx.today, week_days)
    month = span_days(ctx.today, month_days)
    before = span_days(ctx.today - timedelta(days=week_days), week_days)

    def hours(days: list[date]) -> list[float]:
        return [round(nights[d.isoformat()]["hours"], 2) if d.isoformat() in nights else 0 for d in days]

    def slept(days: list[date]) -> list[dict[str, Any]]:
        return [nights[d.isoformat()] for d in days if d.isoformat() in nights]

    def scores(values: list[float]) -> list[float] | None:
        return [round(min(v / goal, 1), 3) for v in values] if goal > 0 else None

    last = nights[max(nights)]
    last_day = date.fromisoformat(last["morning"])
    this_week, last_week, this_month = slept(week), slept(before), slept(month)
    week_avg = average([x["hours"] for x in this_week])
    prev_avg = average([x["hours"] for x in last_week])
    month_avg = average([x["hours"] for x in this_month])
    delta = None
    if week_avg is not None and prev_avg is not None:
        minutes = int(round((week_avg - prev_avg) * 60))
        delta = w["delta_minutes"].format(sign="+" if minutes >= 0 else "−", m=abs(minutes))
    week_values, month_values = hours(week), hours(month)
    beds = [m for m in (minutes_of(x["bed"]) for x in this_month) if m is not None]
    wakes = [m for m in (minutes_of(x["wake"]) for x in this_month) if m is not None]
    return {
        "variant": None,
        "last_label": w["last_night"] if last_day == ctx.today else w["night_of"].format(date=when(last_day, ctx.today, ctx.shared)),
        "last_text": duration(last["hours"], ctx),
        "last_note": w["span"].format(bed=last["bed"], wake=last["wake"]),
        "week_avg_text": duration(week_avg, ctx) if week_avg is not None else "-",
        "week_note": w["nights_of"].format(n=len(this_week), days=week_days),
        "week_delta": delta,
        "vs_text": w["vs_last_week"],
        "month_avg_text": duration(month_avg, ctx) if month_avg is not None else "-",
        "month_note": w["nights_of"].format(n=len(this_month), days=month_days),
        "bed_text": clock(circular_median(beds)) if beds else "-",
        "wake_text": clock(circular_median(wakes)) if wakes else "-",
        "week": week_values,
        "week_labels": labels_of(week, ctx),
        "week_scores": scores(week_values),
        "week_max": chart_max(week_values, goal),
        "month": month_values,
        "month_labels": [str(d.day) for d in month],
        "month_scores": scores(month_values),
        "month_max": chart_max(month_values, goal),
        "goal_line": goal if goal > 0 else None,
        "highlight_week": week_days - 1,
        "highlight_month": month_days - 1,
        "recent": [{"title": when(date.fromisoformat(x["morning"]), ctx.today, ctx.shared), "text": w["span"].format(bed=x["bed"], wake=x["wake"]), "meta": duration(x["hours"], ctx)} for x in sorted(nights.values(), key=lambda x: x["morning"], reverse=True)[: int(n.get("recent", 7))]],
    }


def minutes_of(text: str) -> int | None:
    try:
        h, m = text.split(":")
        return int(h) * 60 + int(m)
    except (AttributeError, ValueError):
        return None


def workouts_summary(fig: dict[str, Any], params: dict[str, Any], ctx: Context) -> dict[str, Any]:
    w, n = ctx.words, ctx.numbers
    found = fig.get("workouts") or []
    if not found:
        return waiting(ctx, "empty" if fig.get("gym_named") else "empty_no_gym")
    weeks = int(n.get("weeks", 8))
    monday = ctx.today - timedelta(days=ctx.today.weekday())
    starts = [monday - timedelta(weeks=k) for k in range(weeks - 1, -1, -1)]
    counts = [sum(1 for x in found if s.isoformat() <= x["day"] < (s + timedelta(days=7)).isoformat()) for s in starts]
    month_start = ctx.today.replace(day=1)
    this_month = [x for x in found if x["day"] >= month_start.isoformat()]
    minutes = [x["minutes"] for x in found if x["day"] >= starts[0].isoformat()]
    last = found[-1]
    last_day = date.fromisoformat(last["day"])

    def title(x: dict[str, Any]) -> str:
        return x["activity"] or w["workout"]

    return {
        "variant": None,
        "week_text": str(counts[-1]),
        "week_note": w["workout_one"] if is_one(counts[-1]) else w["workouts"],
        "month_text": str(len(this_month)),
        "month_note": w["this_month"],
        "minutes_text": f"{ctx.n(round(sum(minutes) / len(minutes)))} min" if minutes else "-",
        "minutes_note": w["per_workout"],
        "last_text": when(last_day, ctx.today, ctx.shared),
        "last_note": f"{title(last)}{ctx.shared.separator}{last['start']}",
        "weeks": counts,
        "week_labels": [short_date(s, ctx.today, ctx.shared) for s in starts],
        "weeks_max": chart_max([float(c) for c in counts], 0),
        "weeks_label": w["per_week"],
        "highlight": weeks - 1,
        "recent": [{"title": title(x), "text": f"{when(date.fromisoformat(x['day']), ctx.today, ctx.shared)}{ctx.shared.separator}{x['start']}", "meta": f"{x['minutes']} min"} for x in reversed(found[-int(n.get("recent", 10)):])],
    }


def code_summary(fig: dict[str, Any], params: dict[str, Any], ctx: Context) -> dict[str, Any]:
    w, n = ctx.words, ctx.numbers
    if fig.get("state") != OK:
        return waiting(ctx, f"state_{fig.get('state', 'no_connector')}", connector=fig.get("connector", ""))
    per_day = {d["day"]: d["commits"] for d in fig.get("days") or []}
    week_days, month_days = int(n.get("week_days", 7)), int(n.get("month_days", 30))
    week, month = span_days(ctx.today, week_days), span_days(ctx.today, month_days)
    week_values = [float(per_day.get(d.isoformat(), 0)) for d in week]
    month_values = [float(per_day.get(d.isoformat(), 0)) for d in month]
    failed = fig.get("failed") or []
    footnote = w["some_failed"].format(repos=", ".join(failed)) if failed else w["counted_from"].format(n=fig.get("per_repo", ""))
    return {
        "variant": None,
        "week_text": ctx.n(sum(week_values)),
        "week_note": w["commits_week"],
        "month_text": ctx.n(sum(month_values)),
        "month_note": w["active_days"].format(n=sum(1 for v in month_values if v), days=month_days),
        "week": week_values,
        "week_labels": labels_of(week, ctx),
        "week_max": chart_max(week_values, 0),
        "month": month_values,
        "month_labels": [str(d.day) for d in month],
        "month_max": chart_max(month_values, 0),
        "highlight_week": week_days - 1,
        "highlight_month": month_days - 1,
        "repos": [{"title": r["repo"], "meta": ctx.plural(r["commits"], "commit_one", "commits")} for r in fig.get("repos") or []],
        "footnote": footnote,
    }


def home_summary(fig: dict[str, Any], params: dict[str, Any], ctx: Context) -> dict[str, Any]:
    w = ctx.words
    state = fig.get("state", "not_connected")
    candidates = [{"title": c.get("name") or c["entity_id"], "text": c["entity_id"], "meta": reading_text(c, ctx)} for c in fig.get("candidates") or []]
    if state != OK:
        return {**waiting(ctx, f"state_{state}"), "candidates": candidates[: int(ctx.numbers.get("candidates", 12))]}
    out: dict[str, Any] = {"variant": None}
    for key in ("temperature", "humidity", "power"):
        row = (fig.get("readings") or {}).get(key)
        if row is None:
            out[f"{key}_text"], out[f"{key}_note"] = "-", w["not_chosen"]
        elif row.get("missing"):
            out[f"{key}_text"], out[f"{key}_note"] = "-", w["not_found"].format(entity=row["entity_id"])
        else:
            out[f"{key}_text"], out[f"{key}_note"] = reading_text(row, ctx), row.get("name") or row["entity_id"]
    return out


def reading_text(row: dict[str, Any], ctx: Context) -> str:
    """A sensor's state with its unit, as a person writes it: "21,3 °C", "54 %". A state that is no number is a dash."""
    try:
        value = float(str(row.get("state", "")))
    except ValueError:
        return "-"
    if value != value or value in (float("inf"), float("-inf")):
        return "-"
    unit = str(row.get("unit") or "")
    return f"{ctx.n(round(value, 1))} {unit}".strip()


def correlations_summary(fig: dict[str, Any], params: dict[str, Any], ctx: Context) -> dict[str, Any]:
    w, n = ctx.words, ctx.numbers
    if not fig.get("nights"):
        return waiting(ctx, "empty")
    least = int(n.get("min_days", 5))
    pairs, short = [], []
    sleep = fig.get("sleep_by_workout") or {}
    a, b = sleep.get("with") or {}, sleep.get("without") or {}
    if min(a.get("n", 0), b.get("n", 0)) >= least:
        values = [a["avg"], b["avg"]]
        pairs.append({
            "values": values, "label": w["sleep_label"], "labels": [w["with_workout"], w["without_workout"]],
            "highlight": 0 if values[0] >= values[1] else 1, "max": chart_max(values, 0), "unit": "h",
            "line": w["sleep_line"].format(a=duration(a["avg"], ctx), b=duration(b["avg"], ctx), na=a["n"], nb=b["n"]),
        })
    else:
        short.append({"text": w["sleep_short"].format(na=a.get("n", 0), nb=b.get("n", 0), least=least)})
    commits = fig.get("commits_by_sleep")
    if commits is None:
        short.append({"text": w[f"code_{fig.get('code_state', 'no_connector')}"] if f"code_{fig.get('code_state')}" in w else w["code_waiting"]})
    else:
        a, b = commits.get("long") or {}, commits.get("short") or {}
        hours = ctx.n(float(n.get("good_sleep_hours", 6)))
        if min(a.get("n", 0), b.get("n", 0)) >= least:
            values = [a["avg"], b["avg"]]
            pairs.append({
                "values": values, "label": w["commits_label"], "labels": [w["long_night"].format(h=hours), w["short_night"].format(h=hours)],
                "highlight": 0 if values[0] >= values[1] else 1, "max": chart_max(values, 0), "unit": "",
                "line": w["commits_line"].format(a=ctx.n(a["avg"]), b=ctx.n(b["avg"]), h=hours, na=a["n"], nb=b["n"]),
            })
        else:
            short.append({"text": w["commits_short"].format(na=a.get("n", 0), nb=b.get("n", 0), least=least, h=hours)})
    return {
        "variant": None,
        "intro": w["intro"].format(days=fig.get("days", 0), nights=fig.get("nights", 0), workouts=fig.get("workout_days", 0)),
        "pairs": pairs,
        "short": short,
        "headline": pairs[0]["line"] if pairs else short[0]["text"],
    }


SUMMARIES = {"sleep": sleep_summary, "workouts": workouts_summary, "code": code_summary, "home": home_summary, "correlations": correlations_summary}


def summary(view: str, fig: dict[str, Any], params: dict[str, Any], ctx: Context) -> dict[str, Any]:
    """The `{{data.x}}` of [view]'s screen from its figures. Odd figures give dashes, never an error."""
    return SUMMARIES[view](fig, params, ctx)


# --- over HTTP -------------------------------------------------------------------------------------------------------

def add_panel_routes(app: Any, sources: PanelSources, templates: Callable[[], dict[str, AppTemplate]], authorize: Callable[..., Any]) -> None:
    from fastapi import Depends, HTTPException, Request

    @app.get("/panel/{view}", dependencies=[Depends(authorize)])
    async def panel_figures(view: str, request: Request) -> dict[str, Any]:
        """The figures of one panel view (sleep, workouts, code, home, correlations) as its app reads them, with the
        query as the app's params (`days`, `repos`, `author`, `temperature`...). The same numbers as the app, so a day
        can be checked against another panel."""
        template = template_of(templates(), view)
        if view not in SOURCES or template is None:
            raise HTTPException(404, f"there is no panel view called {view}")
        return await sources.figures(view, dict(request.query_params), template.numbers)
