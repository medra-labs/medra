"""The weather, from Open-Meteo: free and with no key. It reaches out to the web, so by default a call asks first.

`fetch_forecast` is the data itself, shared by the tool (which turns it into lines for the model) and by the weather
app (which turns it into a screen). Fields the service leaves out come back empty, never as a crash.
"""

from collections.abc import Awaitable, Callable
from typing import Any

import asyncio

import httpx

from medra.harness.manifest import Effect
from medra.settings import WeatherPlace
from medra.weather_place import coordinates
from medra.tools.registry import ToolEntry, define, says

GEOCODING = "https://geocoding-api.open-meteo.com/v1/search"
FORECAST = "https://api.open-meteo.com/v1/forecast"

# A place and its units in, the forecast out (None when no place has that name).
Forecast = Callable[[str, str], Awaitable[dict[str, Any] | None]]


async def get(http: httpx.AsyncClient, url: str, params: dict[str, Any], attempts: int = 3) -> httpx.Response:
    """A GET that tries again a couple of times when the free service is busy (429 or a server error)."""
    for attempt in range(attempts):
        response = await http.get(url, params=params)
        if response.status_code < 500 and response.status_code != 429:
            return response
        if attempt + 1 < attempts:
            await asyncio.sleep(0.5 * (attempt + 1))
    return response


async def town_of(http: httpx.AsyncClient, lat: float, lon: float, naming: WeatherPlace, language: str) -> str:
    """The town at [lat], [lon] (already rounded), as OpenStreetMap's Nominatim names it; "" when it cannot say."""
    if not naming.reverse_url:
        return ""
    try:
        reply = await http.get(
            naming.reverse_url,
            params={"lat": lat, "lon": lon, "format": "jsonv2", "zoom": naming.reverse_zoom, "accept-language": language},
            headers={"User-Agent": naming.user_agent},
        )
        reply.raise_for_status()
        found = reply.json()
    except (httpx.HTTPError, ValueError):
        return ""
    address = found.get("address") or {} if isinstance(found, dict) else {}
    for key in ("city", "town", "village", "municipality", "county"):
        if address.get(key):
            return str(address[key])
    return str(found.get("name") or "") if isinstance(found, dict) else ""


# What every read asks for: enough for the Tiempo app's cards (apps/tiempo.py), and what Tu día and the routines read.
CURRENT = "temperature_2m,apparent_temperature,weather_code,is_day,relative_humidity_2m,dew_point_2m,wind_speed_10m,wind_gusts_10m,uv_index,precipitation"
HOURLY = "temperature_2m,apparent_temperature,precipitation_probability,precipitation,weather_code,is_day,wind_speed_10m,wind_gusts_10m,uv_index,relative_humidity_2m,dew_point_2m"
DAILY = "weather_code,temperature_2m_max,temperature_2m_min,precipitation_sum,precipitation_probability_max,uv_index_max"


def forecaster(timeout: float = 10.0, transport: httpx.AsyncBaseTransport | None = None, naming: WeatherPlace | None = None, language: str = "en", days: int = 2) -> Forecast:
    naming = naming or WeatherPlace()
    towns: dict[str, str] = {}  # the name of each rounded place, asked once

    async def fetch_forecast(place_name: str, units: str = "celsius") -> dict[str, Any] | None:
        """[days] days from today in [place_name], a town or a geo URI (medra/weather_place.py): `{place, country, current,
        daily, hourly}` as Open-Meteo names its fields. A geo URI is not geocoded; its town is named once, and stays
        empty when it cannot be."""
        async with httpx.AsyncClient(timeout=timeout, transport=transport) as http:
            at = coordinates(place_name)
            if at is not None:
                if not towns.get(place_name):
                    towns[place_name] = await town_of(http, at[0], at[1], naming, language)
                place = {"name": towns[place_name], "latitude": at[0], "longitude": at[1], "country_code": ""}
            else:
                first = await get(http, GEOCODING, {"name": place_name, "count": 5})
                first.raise_for_status()
                found = first.json().get("results")
                if not found:
                    return None
                # The most populated match: "Lisboa" is the capital of Portugal, not a village elsewhere.
                place = max(found, key=lambda p: p.get("population") or 0)
            second = await get(
                http,
                FORECAST,
                {
                    "latitude": place["latitude"],
                    "longitude": place["longitude"],
                    "current": CURRENT,
                    "hourly": HOURLY,
                    "daily": DAILY,
                    "temperature_unit": "fahrenheit" if units == "fahrenheit" else "celsius",
                    "timezone": "auto",
                    "forecast_days": days,
                },
            )
            second.raise_for_status()
            data = second.json()
        return {
            "place": place.get("name", place_name) if at is None else place["name"],
            "country": place.get("country_code", ""),
            "units": "fahrenheit" if units == "fahrenheit" else "celsius",
            "current": data.get("current") or {},
            "daily": data.get("daily") or {},
            "hourly": data.get("hourly") or {},
        }

    return fetch_forecast


def weather_tools(timeout: float = 10.0, transport: httpx.AsyncBaseTransport | None = None) -> list[ToolEntry]:
    fetch = forecaster(timeout, transport)

    async def forecast(args: dict[str, Any]) -> str:
        data = await fetch(args["place"], "celsius")
        if data is None:
            return f"No place called {args['place']} was found."
        daily, hourly = data["daily"], data["hourly"]
        lines = [f"{data['place']}, {data['country']}"]
        for i, day in enumerate(daily.get("time", [])):
            lines.append(f"{day}: {daily['temperature_2m_min'][i]} to {daily['temperature_2m_max'][i]} C, {daily['precipitation_sum'][i]} mm of rain")
        lines.append("Hour by hour (time, C, chance of rain %):")
        first = (daily.get("time") or [""])[0]
        rows = zip(hourly.get("time", []), hourly.get("temperature_2m", []), hourly.get("precipitation_probability", []), strict=False)
        lines += [f"{t[-5:] if t[:10] == first else t[5:]} {temp} {rain}" for t, temp, rain in rows][:48]
        return "\n".join(lines)

    return [
        define(
            "weather_forecast",
            {"en": "Looking at the weather", "es": "Mirando el tiempo"},
            "The forecast for today and tomorrow in a place: temperatures, rain per day and hour by hour. Give the place by name.",
            {"place": {"type": "string", "maxLength": 100, "description": "A city or town, for example Vigo"}},
            Effect.EXTERNAL,
            forecast,
            ["place"],
            ["open-meteo"],
            describe=says("weather_forecast", {"place": "place"}),
        )
    ]
