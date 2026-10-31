"""What the Tiempo app draws for each of its places (docs/DECISIONS.md "Tiempo is an app of its own, apart from Tu día",
docs/mockups/interactions/tiempo-y-tu-dia.html): the same pieces in the same order at any hour.

The app keeps one forecast per place (apps/live.py): where the person is first, then the places they saved. `place_view`
turns one forecast into what its page draws: the sky now (a condition's key and whether it is night, which the part turns
into its colours and its Meteocons drawing), the temperature, high, low and feels-like, what to wear in the next three
parts of the day, the next hours from the current one as a temperature line with rain bars, four cards (rain, wind, UV,
humidity) each with a five-step bar, and the next days. Every figure the forecast gives is kept; a missing one gives
nothing, never an error.

Two rules live here and nowhere else, each with a table test (tests/test_tiempo.py): `wear_of`, what to wear from how
warm it feels, the rain and the wind, and `level_of`, how many of a card's five steps a figure lights. Their thresholds
are settings (`weather_app`).
"""

from datetime import date, datetime, timedelta
from typing import Any

from medra.apps.template import AppTemplate, date_of
from medra.apps.views import Context, labels_of
from medra.apps.weather import at, condition_of
from medra.settings import WeatherApp, Wear


def num(value: Any) -> float | None:
    return float(value) if isinstance(value, int | float) and not isinstance(value, bool) else None


def level_of(value: float | None, levels: list[float]) -> int:
    """How many of a card's five steps [value] lights: one for each threshold in [levels] it reaches. None lights none."""
    return 0 if value is None else sum(1 for step in levels if value >= step)


def wear_of(feels: float | None, rain_chance: float | None, rain_mm: float | None, wind: float | None, wear: Wear) -> dict[str, Any]:
    """What to wear in a part of the day: a t-shirt from `tee_from` of feels-like, else a sweatshirt, and a jacket over it
    when it feels colder than `jacket_below`, rain is likely (`rain_percent`, or `rain_mm` in an hour) or the wind reaches
    `wind_kmh`. `why` says what the jacket is for (rain first, then wind, then cold), None when there is none. With no
    feels-like there is nothing to say."""
    if feels is None:
        return {"items": [], "jacket": False, "why": None}
    base = "tee" if feels >= wear.tee_from else "hoodie"
    rain = (rain_chance is not None and rain_chance >= wear.rain_percent) or (rain_mm is not None and rain_mm >= wear.rain_mm)
    windy = wind is not None and wind >= wear.wind_kmh
    cold = feels < wear.jacket_below
    why = "rain" if rain else "wind" if windy else "cold" if cold else None
    return {"items": [base, "jacket"] if why else [base], "jacket": why is not None, "why": why}


def degrees(value: float | None, ctx: Context) -> str:
    return f"{ctx.n(round(value))}°" if value is not None else ""


def amount_mm(value: float, ctx: Context) -> str:
    """Rain as a person reads it: one decimal under 10 mm (0,4 mm), whole above."""
    return f"{ctx.n(round(value, 1) if value < 10 else round(value))} mm"


class Hours:
    """The forecast's hours, by their local stamp ("2026-10-31T11:00"), with each field read by name."""

    def __init__(self, hourly: dict[str, Any]):
        self.hourly = hourly
        self.stamps = [str(s) for s in hourly.get("time") or []]

    def value(self, field: str, i: int) -> float | None:
        return num(at(self.hourly.get(field), i))

    def index(self, moment: datetime) -> int | None:
        stamp = moment.strftime("%Y-%m-%dT%H:00")
        return self.stamps.index(stamp) if stamp in self.stamps else None

    def moment(self, i: int) -> datetime | None:
        try:
            return datetime.fromisoformat(self.stamps[i])
        except (IndexError, ValueError):
            return None


def local_now(forecast: dict[str, Any], now: datetime) -> datetime:
    """The time at the place: the forecast's own `current.time` (Open-Meteo gives it in the place's zone), else [now]."""
    stamp = (forecast.get("current") or {}).get("time")
    try:
        return datetime.fromisoformat(str(stamp)) if stamp else now.replace(tzinfo=None)
    except ValueError:
        return now.replace(tzinfo=None)


def card(value: str, level: int, note: str, title: str = "") -> dict[str, Any]:
    return {"value": value, "level": level, "note": note, "title": title}


def wear_view(hours: Hours, start: int, here: datetime, s: WeatherApp, ctx: Context) -> list[dict[str, Any]]:
    """What to wear in each part of the day (`periods`), the next time each comes: today while it lasts, else tomorrow."""
    out = []
    for key, (first, last) in s.periods.items():
        day = here.date() if here.hour < last else here.date() + timedelta(days=1)
        picked = []
        for i in range(start, len(hours.stamps)):
            moment = hours.moment(i)
            if moment and moment.date() == day and first <= moment.hour < last:
                picked.append(i)
        feels = [v for i in picked if (v := hours.value("apparent_temperature", i) if hours.value("apparent_temperature", i) is not None else hours.value("temperature_2m", i)) is not None]
        chance = [v for i in picked if (v := hours.value("precipitation_probability", i)) is not None]
        mm = [v for i in picked if (v := hours.value("precipitation", i)) is not None]
        wind = [v for i in picked if (v := hours.value("wind_speed_10m", i)) is not None]
        coldest = min(feels) if feels else None
        worn = wear_of(coldest, max(chance) if chance else None, max(mm) if mm else None, max(wind) if wind else None, s.wear)
        if not worn["items"]:
            continue
        label = ctx.words["wear_jacket"] if worn["jacket"] else ctx.words[f"wear_{worn['items'][0]}"]
        why = ctx.words[f"why_{worn['why']}"] if worn["why"] in ("rain", "wind") else degrees(coldest, ctx)
        out.append((day, first, {"period": key, "period_text": ctx.words.get(f"period_{key}", key), "items": worn["items"], "label": label, "why": why, "feels": round(coldest, 1) if coldest is not None else None}))
    return [row for _, _, row in sorted(out, key=lambda r: (r[0], r[1]))]


def rain_note(hours: Hours, start: int, count: int, s: WeatherApp, ctx: Context) -> str:
    """When the rain of the next hours starts, or until when it lasts if it rains now; that there is none, else."""
    wet = [(hours.value("precipitation", i) or 0) >= s.rain_mm and (hours.value("precipitation", i) or 0) > 0 for i in range(start, min(start + count, len(hours.stamps)))]
    if not any(wet):
        return ctx.words["rain_none"]
    if wet[0]:
        dry = next((n for n, w in enumerate(wet) if not w), None)
        moment = hours.moment(start + dry) if dry is not None else None
        return ctx.words["rain_until"].format(time=moment.strftime("%H:%M")) if moment else ctx.words["rain_all"]
    first = hours.moment(start + wet.index(True))
    return ctx.words["rain_from"].format(time=first.strftime("%H:%M")) if first else ""


def place_view(forecast: dict[str, Any], template: AppTemplate, ctx: Context, now: datetime, s: WeatherApp) -> dict[str, Any]:
    """One place's page of the Tiempo app, from its forecast as tools/weather.fetch_forecast gives it."""
    current = forecast.get("current") or {}
    daily = forecast.get("daily") or {}
    hours = Hours(forecast.get("hourly") or {})
    here = local_now(forecast, now)
    days = [date_of(d) for d in daily.get("time") or []]
    today = days.index(here.date()) if here.date() in days else 0
    start = hours.index(here)
    if start is None:  # the current hour is not in the forecast: the first one after it
        hour = here.replace(minute=0, second=0, microsecond=0)
        start = next((i for i in range(len(hours.stamps)) if (m := hours.moment(i)) and m >= hour), len(hours.stamps))

    def now_value(field: str) -> float | None:
        found = num(current.get(field))
        return found if found is not None else hours.value(field, start)

    code = current.get("weather_code", hours.value("weather_code", start) if start < len(hours.stamps) else at(daily.get("weather_code"), today))
    night = (current.get("is_day") if "is_day" in current else hours.value("is_day", start)) == 0
    cond = condition_of(template, code)
    temp = now_value("temperature_2m")
    feels = now_value("apparent_temperature")

    line = []
    for n, i in enumerate(range(start, min(start + s.hours, len(hours.stamps)))):
        t = hours.value("temperature_2m", i)
        moment = hours.moment(i)
        if t is None or moment is None:
            continue
        chance = hours.value("precipitation_probability", i)
        hour_code = hours.value("weather_code", i)
        line.append({
            "label": ctx.words["now"] if n == 0 else moment.strftime("%H"),
            "temp": round(t, 1),
            "temp_text": degrees(t, ctx),
            "rain": round(chance) if chance is not None else None,
            "bar": chance is not None and chance >= s.rain_percent,
            "mm": hours.value("precipitation", i),
            "cond": condition_of(template, hour_code if hour_code is not None else code).key,
            "night": hours.value("is_day", i) == 0,
            "show_temp": n % s.hour_label_step == 0,
            "axis": n % s.axis_step == 0,
        })

    count = s.hours
    total = sum(v for i in range(start, min(start + count, len(hours.stamps))) if (v := hours.value("precipitation", i)) is not None)
    wind = now_value("wind_speed_10m")
    gusts = now_value("wind_gusts_10m")
    wind_words = [w.strip() for w in ctx.words["wind_levels"].split(",")]
    wind_level = level_of(wind, s.wind_levels_kmh)
    wind_note = wind_words[max(wind_level, 1) - 1] if wind is not None and len(wind_words) == 5 else ""
    if gusts is not None and gusts >= s.gust_show_kmh:
        wind_note = " · ".join(p for p in (wind_note, ctx.words["gusts"].format(speed=ctx.n(round(gusts)))) if p)
    uv_words = [w.strip() for w in ctx.words["uv_levels"].split(",")]
    uv = now_value("uv_index") if not night else num(at(daily.get("uv_index_max"), today + 1))
    uv_level = level_of(uv, s.uv_levels)
    humidity = now_value("relative_humidity_2m")
    dew = now_value("dew_point_2m")
    cards = {
        "rain": card(amount_mm(total, ctx), level_of(total, s.rain_levels_mm), rain_note(hours, start, count, s, ctx), ctx.words["card_rain"]),
        "wind": card(f"{ctx.n(round(wind))} km/h" if wind is not None else "", wind_level, wind_note, ctx.words["card_wind"]),
        "uv": card(ctx.n(round(uv)) if uv is not None else "", uv_level, uv_words[max(uv_level, 1) - 1] if uv is not None and len(uv_words) == 5 else "", ctx.words["card_uv_tomorrow" if night else "card_uv"]),
        "humidity": card(f"{ctx.n(round(humidity))} %" if humidity is not None else "", level_of(humidity, s.humidity_levels), ctx.words["dew"].format(temp=degrees(dew, ctx)) if dew is not None else "", ctx.words["card_humidity"]),
    }

    labels = labels_of([d or here.date() for d in days], ctx)
    week = []
    for i in range(today, len(days)):
        low, high = num(at(daily.get("temperature_2m_min"), i)), num(at(daily.get("temperature_2m_max"), i))
        chance = num(at(daily.get("precipitation_probability_max"), i))
        week.append({
            "label": ctx.words["today"] if i == today else labels[i],
            "cond": condition_of(template, at(daily.get("weather_code"), i)).key,
            "low": round(low, 1) if low is not None else None,
            "high": round(high, 1) if high is not None else None,
            "low_text": degrees(low, ctx),
            "high_text": degrees(high, ctx),
            "rain": f"{ctx.n(round(chance))} %" if chance is not None and chance >= s.rain_percent else "",
        })

    high, low = num(at(daily.get("temperature_2m_max"), today)), num(at(daily.get("temperature_2m_min"), today))
    return {
        "place": str(forecast.get("place") or ""),
        "cond": cond.key,
        "night": night,
        "sky": f"{cond.scene or cond.key}-{'night' if night else 'day'}",
        "condition_text": ctx.words.get(f"cond_{cond.key}", ""),
        "now_text": degrees(temp, ctx),
        "high_text": degrees(high, ctx),
        "low_text": degrees(low, ctx),
        "feels_text": ctx.words["feels"].format(temp=degrees(feels, ctx)) if feels is not None else "",
        "wear": wear_view(hours, start, here, s, ctx),
        "hours": line,
        "cards": cards,
        "days": week,
    }


def updated_text(made: datetime | None, now: datetime, ctx: Context, short: Any) -> str:
    """"Actualizado 10:42", or with its day when it is from another."""
    if made is None:
        return ""
    local = made.astimezone(now.tzinfo) if now.tzinfo and made.tzinfo else made
    clock = local.strftime("%H:%M")
    return ctx.words["updated"].format(time=clock) if local.date() == now.date() else ctx.words["updated_day"].format(date=short(local.date()), time=clock)


def tiempo_places(snap: dict[str, Any], template: AppTemplate, ctx: Context, now: datetime, s: WeatherApp, made: datetime | None, short: Any) -> list[dict[str, Any]]:
    """Every page of the app, where the person is first: each place's view, when it was read, and Medra's line on the
    first page when the weather meets the calendar there."""
    pages = []
    kept = snap.get("places")
    if not isinstance(kept, list):
        kept = [{"asked": "", "here": False, "forecast": snap.get("forecast")}] if isinstance(snap.get("forecast"), dict) else []
    for n, page in enumerate(p for p in kept if isinstance(p, dict) and isinstance(p.get("forecast"), dict)):
        view = place_view(page["forecast"], template, ctx, now, s)
        read = page.get("made_at")
        try:
            when = datetime.fromisoformat(str(read)) if read else made
        except ValueError:
            when = made
        line = snap.get("line") or {}
        view.update({
            "here": bool(page.get("here")),
            "saved": not page.get("here"),
            "asked": str(page.get("asked") or ""),
            "updated_text": updated_text(when, now, ctx, short),
            "failed": bool(page.get("failed_at")),
            "line": str(line.get("text") or "") if n == 0 and s.line else "",
        })
        pages.append(view)
    return pages


# --- the line from Medra: the weather meets the calendar ----------------------------------------------------------------


def moment_of(value: Any) -> datetime | None:
    try:
        return datetime.fromisoformat(str(value)) if value else None
    except ValueError:
        return None


def meets(events: list[dict[str, Any]], forecast: dict[str, Any], now: datetime, s: WeatherApp) -> str | None:
    """The facts for Medra's line when the weather meets an event of the next `line_hours`: the first event (not all day)
    whose time, from `line_before_minutes` before it to its end, has rain (the wear rule's chance or amount), wind from
    `wear.wind_kmh` or a feels-like under `line_cold_below`; None when none does. In English, for the model."""
    hours = Hours(forecast.get("hourly") or {})
    here = local_now(forecast, now)
    for event in sorted(events, key=lambda e: str(e.get("start") or "")):
        start, end = moment_of(event.get("start")), moment_of(event.get("end"))
        if event.get("all_day") or start is None:
            continue
        zone = now.tzinfo
        start_local = (start.astimezone(zone) if zone and start.tzinfo else start).replace(tzinfo=None)
        end_local = ((end.astimezone(zone) if zone and end.tzinfo else end).replace(tzinfo=None)) if end else start_local + timedelta(hours=1)
        if not here <= start_local <= here + timedelta(hours=s.line_hours):
            continue
        window = [i for i in range(len(hours.stamps)) if (m := hours.moment(i)) and start_local - timedelta(minutes=s.line_before_minutes) - timedelta(hours=1) < m <= end_local]
        if not window:
            continue
        rain = [i for i in window if (hours.value("precipitation_probability", i) or 0) >= s.wear.rain_percent or (hours.value("precipitation", i) or 0) >= s.wear.rain_mm]
        wind = max((hours.value("wind_speed_10m", i) or 0) for i in window)
        feels = min((v for i in window if (v := hours.value("apparent_temperature", i)) is not None), default=None)
        found = []
        if rain:
            first = hours.moment(rain[0])
            chance = max((hours.value("precipitation_probability", i) or 0) for i in rain)
            found.append(f"rain from {first.strftime('%H:%M') if first else '?'} ({round(chance)} % chance)")
        if wind >= s.wear.wind_kmh:
            found.append(f"wind up to {round(wind)} km/h")
        if feels is not None and feels < s.line_cold_below:
            found.append(f"it feels like {round(feels)} °C")
        if not found:
            continue
        day = "today" if start_local.date() == here.date() else "tomorrow" if start_local.date() == here.date() + timedelta(days=1) else start_local.date().isoformat()
        title = str(event.get("title") or "an event").strip()[:120]
        return f"Event: {title}, {day} from {start_local.strftime('%H:%M')} to {end_local.strftime('%H:%M')}. Weather then: {', '.join(found)}."
    return None


def tidy_line(text: str, max_chars: int) -> str:
    """The model's answer as one line: no quotes or line breaks, cut at its last whole word under [max_chars]."""
    line = " ".join(text.replace("\n", " ").split()).strip().strip('"“”«»').strip()
    if len(line) <= max_chars:
        return line
    cut = line[:max_chars].rsplit(" ", 1)[0].rstrip(",;:·-")
    return cut + "…"


def calendar_days(now: datetime, s: WeatherApp) -> tuple[date, date]:
    """The days the calendar is read for the line: today until the end of `line_hours`."""
    return now.date(), (now + timedelta(hours=s.line_hours)).date()
