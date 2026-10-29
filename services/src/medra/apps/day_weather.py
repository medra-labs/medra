"""The weather a filled app draws first (Tu día, docs/DECISIONS.md "Tu día puts the weather first, with no background").

A filled app with its `weather` param on keeps a forecast of its own beside its fills, in the same file a live app keeps
its last result (`apps_dir/live/<id>.json`): `{made_at, place, forecast}`, plus `failed_at` when the latest read failed,
so the last forecast stays with the time it was read. The forecast is the server's own (tools/weather.fetch_forecast,
no model call) for the person's place, the one the routine's weather read uses (`morning.place`, else their weather
app's place), and it is read again every `fill.weather_minutes` (apps/live.py) or when that place changes.

`day_weather` turns it into what the widget draws, in the app's language: the place and when it was read, the sky now as
a Lucide icon with its drawing, the temperature, the day's high and low, the next hours with their chance of rain when it
is at least `fill.weather_rain_percent`, and tomorrow. Missing fields give nothing, never an error.
"""

from datetime import datetime
from typing import Any

from medra.apps.icons import paths
from medra.apps.template import AppTemplate, date_of
from medra.apps.weather import at, condition_of
from medra.apps.words import number, short_date
from medra.settings import AppWords, Settings


def degrees(value: Any, words: AppWords) -> str:
    return f"{number(round(value), words)}°" if isinstance(value, int | float) else ""


def percent(value: Any, words: AppWords) -> str:
    return f"{number(round(value), words)} %" if isinstance(value, int | float) else ""


def drawn(settings: Settings, meaning: str) -> dict[str, Any] | None:
    """The icon of [meaning] (app_icon_meanings) with its drawing: the first of its icons that has one."""
    for name in settings.app_icon_meanings.icons.get(meaning, []):
        found = paths(name)
        if found:
            return {"name": name, "paths": found}
    return None


def sky(settings: Settings, template: AppTemplate, code: Any, night: bool) -> tuple[dict[str, Any] | None, str]:
    """The icon and the condition's key for a WMO code, at night when [night]."""
    cond = condition_of(template, code)
    meaning = cond.night_meaning if night and cond.night_meaning else cond.meaning
    return drawn(settings, meaning) or drawn(settings, cond.meaning), cond.key


def day_weather(snap: dict[str, Any] | None, template: AppTemplate, lang: str, now: datetime, settings: Settings, words: AppWords, texts: dict[str, str]) -> dict[str, Any] | None:
    """What the widget draws of the weather, from a filled app's kept forecast ([snap]); None when there is none yet.
    [template] is the weather template (its conditions and their words), [texts] the filled app's own words."""
    forecast = (snap or {}).get("forecast")
    if not isinstance(forecast, dict):
        return None
    cond_words = template.words(lang)
    current = forecast.get("current") or {}
    daily = forecast.get("daily") or {}
    hourly = forecast.get("hourly") or {}
    local = now.replace(tzinfo=None)
    days = [date_of(d) for d in daily.get("time") or []]
    today = days.index(local.date()) if local.date() in days else 0

    code = current.get("weather_code", at(daily.get("weather_code"), today))
    icon, key = sky(settings, template, code, current.get("is_day") == 0)
    temp = current.get("temperature_2m")
    stamps = [str(s) for s in hourly.get("time") or []]
    if not isinstance(temp, int | float):
        hour = local.strftime("%Y-%m-%dT%H:00")
        temp = at(hourly.get("temperature_2m"), stamps.index(hour)) if hour in stamps else None

    hours = []
    step = max(settings.fill.weather_hour_step, 1)
    ahead = [i for i, s in enumerate(stamps) if s[:13] > local.strftime("%Y-%m-%dT%H")]
    for i in ahead[::step][: settings.fill.weather_hours]:
        t = at(hourly.get("temperature_2m"), i)
        if not isinstance(t, int | float):
            continue
        rain = at(hourly.get("precipitation_probability"), i)
        hour_code = at(hourly.get("weather_code"), i)
        day_code = at(daily.get("weather_code"), today)
        hour_icon, _ = sky(settings, template, hour_code if hour_code is not None else day_code, at(hourly.get("is_day"), i) == 0)
        shown = isinstance(rain, int | float) and rain >= settings.fill.weather_rain_percent
        hours.append({"label": stamps[i][11:13], "icon": hour_icon, "temp": degrees(t, words), "rain": percent(rain, words) if shown else ""})

    tomorrow = None
    if len(days) > today + 1:
        i = today + 1
        t_icon, t_key = sky(settings, template, at(daily.get("weather_code"), i), False)
        rain = at(daily.get("precipitation_probability_max"), i)
        tomorrow = {
            "label": texts.get("weather_tomorrow", ""),
            "icon": t_icon,
            "condition_text": cond_words.get(f"cond_{t_key}", ""),
            "high": degrees(at(daily.get("temperature_2m_max"), i), words),
            "low": degrees(at(daily.get("temperature_2m_min"), i), words),
            "rain": percent(rain, words) if isinstance(rain, int | float) and rain >= settings.fill.weather_rain_percent else "",
        }

    made = moment(snap.get("made_at")) if snap else None
    updated = ""
    if made is not None:
        made_local = made.astimezone(now.tzinfo) if now.tzinfo and made.tzinfo else made
        clock = made_local.strftime("%H:%M")
        updated = (texts.get("weather_updated", "") if made_local.date() == now.date() else texts.get("weather_updated_day", "")).format(time=clock, date=short_date(made_local.date(), now.date(), words))
    return {
        "place": str(forecast.get("place") or ""),
        "place_icon": drawn(settings, "place"),
        "updated_text": updated,
        "failed": bool(snap.get("failed_at")) if snap else False,
        "icon": icon,
        "now_text": degrees(temp, words),
        "condition_text": cond_words.get(f"cond_{key}", ""),
        "high": degrees(at(daily.get("temperature_2m_max"), today), words),
        "low": degrees(at(daily.get("temperature_2m_min"), today), words),
        "hours": hours,
        "tomorrow": tomorrow,
    }


def moment(value: Any) -> datetime | None:
    try:
        return datetime.fromisoformat(str(value)) if value else None
    except ValueError:
        return None
