"""The weather, from Open-Meteo: free and with no key. It reaches out to the web, so by default a call asks first."""

from typing import Any

import asyncio

import httpx

from medra.harness.manifest import Effect
from medra.tools.registry import ToolEntry, define

GEOCODING = "https://geocoding-api.open-meteo.com/v1/search"
FORECAST = "https://api.open-meteo.com/v1/forecast"


async def get(http: httpx.AsyncClient, url: str, params: dict[str, Any], attempts: int = 3) -> httpx.Response:
    """A GET that tries again a couple of times when the free service is busy (429 or a server error)."""
    for attempt in range(attempts):
        response = await http.get(url, params=params)
        if response.status_code < 500 and response.status_code != 429:
            return response
        if attempt + 1 < attempts:
            await asyncio.sleep(0.5 * (attempt + 1))
    return response


def weather_tools(timeout: float = 10.0, transport: httpx.AsyncBaseTransport | None = None) -> list[ToolEntry]:
    async def forecast(args: dict[str, Any]) -> str:
        async with httpx.AsyncClient(timeout=timeout, transport=transport) as http:
            first = await get(http, GEOCODING, {"name": args["place"], "count": 5})
            first.raise_for_status()
            found = first.json().get("results")
            if not found:
                return f"No place called {args['place']} was found."
            # The most populated match: "Lisboa" is the capital of Portugal, not a village elsewhere.
            place = max(found, key=lambda p: p.get("population") or 0)
            second = await get(
                http,
                FORECAST,
                {
                    "latitude": place["latitude"],
                    "longitude": place["longitude"],
                    "hourly": "temperature_2m,precipitation_probability",
                    "daily": "temperature_2m_max,temperature_2m_min,precipitation_sum",
                    "timezone": "auto",
                    "forecast_days": 2,
                },
            )
            second.raise_for_status()
            data = second.json()
        daily, hourly = data["daily"], data["hourly"]
        lines = [f"{place['name']}, {place.get('country_code', '')}"]
        for i, day in enumerate(daily["time"]):
            lines.append(f"{day}: {daily['temperature_2m_min'][i]} to {daily['temperature_2m_max'][i]} C, {daily['precipitation_sum'][i]} mm of rain")
        lines.append("Hour by hour (time, C, chance of rain %):")
        lines += [f"{t[-5:] if t[:10] == daily['time'][0] else t[5:]} {temp} {rain}" for t, temp, rain in zip(hourly["time"], hourly["temperature_2m"], hourly["precipitation_probability"], strict=True)][:48]
        return "\n".join(lines)

    return [
        define(
            "weather_forecast",
            "Looking at the weather",
            "The forecast for today and tomorrow in a place: temperatures, rain per day and hour by hour. Give the place by name.",
            {"place": {"type": "string", "maxLength": 100, "description": "A city or town, for example Vigo"}},
            Effect.EXTERNAL,
            forecast,
            ["place"],
            ["open-meteo"],
        )
    ]
