"""Finding the picture a screen asks for.

The model writes only what it wants to see (`find: "Alfama Lisbon"`), never a link. The app asks `GET /image`, and this
module resolves it with the same image search the `image_search` tool uses (`tools/web.py`), so there is one provider
and one set of filters. A lookup is remembered in memory and on disk, misses included, so a screen that is drawn again
does not search again.

Why not Wikipedia first, as the reference does: tried on real queries, its lead photo is right for places but wrong
for products (the search for an Everlast glove returned the Adidas logo) and empty for most films, so the image
search is the only source.
"""

import asyncio
import json
import os
import time
from collections import deque
from pathlib import Path
from typing import Any

from medra.settings import Settings
from medra.tools.web import SearchProvider, clean, providers, shape_images

RATIOS = ("wide", "square", "cover")
CANDIDATES = 4


class ImageFindError(Exception):
    """The search failed or took too long. Nothing from the service goes further than the name."""

    def __init__(self, name: str, status: int = 502):
        super().__init__(name)
        self.status = status


class RateLimited(Exception):
    def __init__(self, wait: int):
        super().__init__("too many pictures asked for")
        self.wait = wait


def fits(candidate: dict[str, Any], ratio: str | None) -> bool:
    """Whether a picture's shape suits the slot. A picture of unknown size suits any."""
    w, h = candidate.get("w"), candidate.get("h")
    if not ratio or not w or not h:
        return True
    shape = w / h
    return {"wide": shape >= 1.2, "square": 0.8 <= shape <= 1.25, "cover": shape <= 1.0}[ratio]


class ImageFinder:
    def __init__(self, settings: Settings, provider: SearchProvider | None = None, clock: Any = time.time, monotonic: Any = time.monotonic):
        self.settings = settings
        self.provider = provider or providers(settings)[settings.web_provider]
        self.clock, self.monotonic = clock, monotonic
        self.memory: dict[str, dict[str, Any]] = {}
        self.calls: deque[float] = deque()
        self.path = settings.image_find_cache_dir / "image_find.json"
        if settings.image_find_cache_enabled:
            self.load()

    def normalise(self, query: str) -> str:
        return clean(query, self.settings.image_find_max_query_chars)

    def load(self) -> None:
        try:
            data = json.loads(self.path.read_text())
            if isinstance(data, dict):
                self.memory = {k: v for k, v in data.items() if isinstance(v, dict) and isinstance(v.get("at"), (int, float)) and isinstance(v.get("found"), list)}
        except (OSError, ValueError):
            self.memory = {}

    def save(self) -> None:
        try:
            self.path.parent.mkdir(parents=True, exist_ok=True)
            tmp = self.path.with_suffix(".tmp")
            tmp.write_text(json.dumps(self.memory))
            os.replace(tmp, self.path)
        except OSError:
            pass  # the cache is a convenience; a disk that refuses must not fail a lookup

    def fresh(self, entry: dict[str, Any] | None) -> bool:
        return entry is not None and self.clock() - entry["at"] < self.settings.image_find_cache_ttl_seconds

    def throttle(self) -> None:
        limit = self.settings.image_find_rate_per_minute
        if not limit:
            return
        now = self.monotonic()
        while self.calls and now - self.calls[0] >= 60:
            self.calls.popleft()
        if len(self.calls) >= limit:
            raise RateLimited(int(60 - (now - self.calls[0])) + 1)
        self.calls.append(now)

    async def search(self, query: str) -> list[dict[str, Any]]:
        try:
            raw = await asyncio.wait_for(self.provider.images(query, CANDIDATES + 4), self.settings.image_find_timeout_seconds)
        except asyncio.TimeoutError as error:
            raise ImageFindError("timeout", 504) from error
        except Exception as error:
            raise ImageFindError(type(error).__name__) from error
        found = []
        for item in raw:
            for row in shape_images([item], self.settings, 1):
                found.append({"image_url": row["image_url"], "thumbnail_url": row["thumbnail_url"], "source_url": row["source_url"], "w": _int(item.get("width")), "h": _int(item.get("height"))})
        return found[:CANDIDATES]

    async def find(self, query: str, ratio: str | None = None) -> dict[str, str] | None:
        """The picture for [query], or None when nothing was found. Raises ImageFindError or RateLimited."""
        key = self.normalise(query).casefold()
        entry = self.memory.get(key) if self.settings.image_find_cache_enabled else None
        if not self.fresh(entry):
            self.throttle()
            found = await self.search(self.normalise(query))
            entry = {"at": self.clock(), "found": found}
            if self.settings.image_find_cache_enabled:
                self.memory[key] = entry
                while len(self.memory) > self.settings.image_find_cache_max_entries:
                    self.memory.pop(min(self.memory, key=lambda k: self.memory[k]["at"]))
                self.save()
        found = entry["found"]
        pick = next((c for c in found if fits(c, ratio)), found[0] if found else None)
        return {k: pick[k] for k in ("image_url", "thumbnail_url", "source_url")} if pick else None


def _int(value: Any) -> int | None:
    return value if isinstance(value, int) and value > 0 else None
