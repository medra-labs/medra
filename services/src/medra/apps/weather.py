"""How a forecast becomes the figures of the weather app's screen: the condition now, the day's temperature as a
line, today and tomorrow as rows, and one line that answers whether it will rain.

The forecast is what `tools/weather.fetch_forecast` returns, kept as it came, so the screen is worked out again on
every read and a change to the template shows at once. Missing fields give a dash, never an error.
"""

from datetime import date, datetime
from typing import Any

from medra.apps.template import AppTemplate, Condition, date_of
from medra.apps.views import Context
from medra.icons import drawable, icon_for
from medra.settings import IconMeanings


def condition_of(template: AppTemplate, code: Any) -> Condition:
    """The template's condition for a WMO code; the first one when no condition has it."""
    found = next((c for c in template.conditions if isinstance(code, int | float) and int(code) in c.codes), None)
    return found or template.conditions[0]


def at(values: Any, i: int) -> Any:
    return values[i] if isinstance(values, list) and i < len(values) else None


def degrees(value: Any, units: str, ctx: Context) -> str:
    if not isinstance(value, int | float):
        return "-"
    return f"{ctx.n(round(value))} °{'F' if units == 'fahrenheit' else 'C'}"


def percent(value: Any, ctx: Context) -> str:
    return f"{ctx.n(round(value))} %" if isinstance(value, int | float) else "-"


def chance_of(daily_max: Any, hours: list[float]) -> float | None:
    """A day's chance of rain: the service's own figure, or the highest hour when it gave none."""
    if isinstance(daily_max, int | float):
        return float(daily_max)
    return max(hours) if hours else None


def weather_summary(
    forecast: dict[str, Any], template: AppTemplate, ctx: Context, now: datetime, rain_percent: float, hour_step: int, icons: IconMeanings | None = None, fallback: str = "place"
) -> dict[str, Any]:
    """The `{{data.x}}` of the weather screen and widget. Every icon is the icon of a meaning in [icons] (the
    app_icon_meanings setting): the Hero's is the sky now, or [fallback]'s when the pieces cannot draw it; a day's row
    shows its sky, or none; the app's own icon may be any Lucide icon, so it is always the sky's."""
    icons = icons or IconMeanings()
    pieces = drawable() or None
    units = str(forecast.get("units", "celsius"))
    current = forecast.get("current") or {}
    daily = forecast.get("daily") or {}
    hourly = forecast.get("hourly") or {}
    days = [date_of(d) for d in daily.get("time") or []]
    today = days[0] if days and days[0] else now.date()
    tomorrow = days[1] if len(days) > 1 else None

    hours: dict[date, list[tuple[int, float | None, float | None]]] = {}
    for i, stamp in enumerate(hourly.get("time") or []):
        day = date_of(stamp)
        try:
            hour = int(str(stamp)[11:13])
        except ValueError:
            continue
        if day is not None:
            temp, rain = at(hourly.get("temperature_2m"), i), at(hourly.get("precipitation_probability"), i)
            hours.setdefault(day, []).append((hour, temp if isinstance(temp, int | float) else None, rain if isinstance(rain, int | float) else None))

    def rains(day: date | None, from_hour: int = 0) -> list[float]:
        return [r for h, _, r in hours.get(day, []) if r is not None and h >= from_hour] if day else []

    shown = [(h, t) for h, t, _ in hours.get(today, []) if t is not None and h % max(hour_step, 1) == 0]
    now_code = current.get("weather_code", at(daily.get("weather_code"), 0))
    cond = condition_of(template, now_code)
    night = current.get("is_day") == 0
    meaning = cond.night_meaning if night and cond.night_meaning else cond.meaning
    icon = icon_for(icons, meaning, pieces) or icon_for(icons, fallback, pieces) or icon_for(icons, meaning)
    scene = cond.scene or ("night" if night else "")
    now_temp = current.get("temperature_2m")
    if not isinstance(now_temp, int | float):
        now_temp = next((t for h, t, _ in hours.get(today, []) if h == now.hour and t is not None), None)

    def outlook(i: int, day: date | None) -> tuple[float | None, bool]:
        """The one rule for a day's rain, which the row, its tone and the line under it all read: its chance, and
        whether rain is likely. Today counts only the hours still to come, when the forecast has them: rain that fell
        in the night is not rain to expect. Any other day is the service's own figure, or its highest hour."""
        if day == today and now.date() == today and (ahead := rains(day, now.hour)):
            chance: float | None = max(ahead)
        else:
            chance = chance_of(at(daily.get("precipitation_probability_max"), i), rains(day))
        return chance, chance is not None and chance >= rain_percent

    def row(i: int, day: date | None) -> dict[str, Any]:
        low, high = at(daily.get("temperature_2m_min"), i), at(daily.get("temperature_2m_max"), i)
        chance, likely = outlook(i, day)
        rain_mm = at(daily.get("precipitation_sum"), i)
        # The day's amount is said only when rain is likely: next to a low chance it read as rain on its way.
        mm = f" · {ctx.n(round(rain_mm, 1))} mm" if likely and isinstance(rain_mm, int | float) and rain_mm > 0 else ""
        both = isinstance(low, int | float) and isinstance(high, int | float)
        sky = condition_of(template, at(daily.get("weather_code"), i))
        return {
            "range": f"{degrees(low, units, ctx)} – {degrees(high, units, ctx)}" if both else "-",
            "rain": f"{ctx.words['rain']} {percent(chance, ctx)}{mm}" if chance is not None else ctx.words["rain"] + " -",
            "icon": icon_for(icons, sky.dry_meaning if sky.dry_meaning and chance is not None and not likely else sky.meaning, pieces),
            "chance": percent(chance, ctx),
            "tone": "warn" if likely else "neutral",
            "value": chance,
            "likely": likely,
        }

    first, second = row(0, today), row(1, tomorrow)
    today_chance, tomorrow_chance = first["value"], second["value"] if tomorrow else None
    if first["likely"]:
        verdict = ctx.words["rain_today"].format(chance=percent(today_chance, ctx))
    elif tomorrow is not None and second["likely"]:
        verdict = ctx.words["rain_tomorrow"].format(chance=percent(tomorrow_chance, ctx))
    elif tomorrow is not None:
        verdict = ctx.words["dry"]
    else:
        verdict = ctx.words["dry_today"]
    place = str(forecast.get("place") or "")
    return {
        "variant": None,
        "place": place,
        "icon": icon,
        "app_icon": icon_for(icons, meaning) or icon,
        "scene": scene or None,
        "condition_text": ctx.words[f"cond_{cond.key}"],
        "now_text": degrees(now_temp, units, ctx),
        "hero_text": f"{place} · {degrees(now_temp, units, ctx)}" if place else degrees(now_temp, units, ctx),
        "range_text": first["range"],
        "rain_text": first["chance"],
        "hours": [round(t, 1) for _, t in shown] or [0],
        "hour_labels": [f"{h:02d}" for h, _ in shown] or ["-"],
        "unit": "°F" if units == "fahrenheit" else "°C",
        "today_text": first["range"],
        "today_meta": first["rain"],
        "today_icon": first["icon"],
        "today_tone": first["tone"],
        "tomorrow_text": second["range"],
        "tomorrow_meta": second["rain"],
        "tomorrow_icon": second["icon"],
        "tomorrow_tone": second["tone"],
        "verdict": verdict,
    }
