"""Pictures for the app the builder is making: what each `find` (a catalogue piece's) and each `data-find` or
`medra.image(...)` (a part's) shows, found with the same image search as `GET /image` (images.py).

The builder's renders are offline, so a picture is fetched here and handed to the render as a `data:` address; the
phone finds the same picture through `GET /image`, from the same cache. A query that finds nothing is None, and the
checks turn it into a fault, so an empty image slot never ships.
"""

import base64
import logging
from collections.abc import Awaitable, Callable

import httpx

from medra.images import ImageFinder, ImageFindError, RateLimited
from medra.settings import Settings

log = logging.getLogger("medra")

Fetch = Callable[[str], Awaitable[tuple[bytes, str] | None]]


class Pictures:
    """Finds and fetches pictures by what they show. Never raises: a failure is a picture that is not there."""

    def __init__(self, settings: Settings, finder: ImageFinder | None = None, fetch: Fetch | None = None):
        self.settings = settings
        self.finder = finder
        self.fetch = fetch or self._fetch
        self.known: dict[str, str | None] = {}

    def _finder(self) -> ImageFinder | None:
        if self.finder is None and self.settings.image_find_enabled:
            try:
                self.finder = ImageFinder(self.settings)
            except Exception:  # no search provider configured: no pictures
                log.exception("the image search is not available to the builder")
        return self.finder

    async def _fetch(self, url: str) -> tuple[bytes, str] | None:
        try:
            async with httpx.AsyncClient(timeout=self.settings.image_find_timeout_seconds, follow_redirects=True) as client:
                reply = await client.get(url, headers={"User-Agent": "Medra"})
        except httpx.HTTPError:
            return None
        kind = reply.headers.get("content-type", "").split(";")[0].strip()
        if reply.status_code != 200 or not kind.startswith("image/") or len(reply.content) > self.settings.app_picture_max_bytes:
            return None
        return reply.content, kind

    async def one(self, query: str, ratio: str | None = None) -> str | None:
        """A data: address of the picture for [query], or None."""
        key = f"{query.strip().casefold()}|{ratio or ''}"
        if key in self.known:
            return self.known[key]
        found_url = None
        finder = self._finder()
        if finder is not None and len(query.strip()) >= 2:
            try:
                found = await finder.find(query, ratio)
            except (ImageFindError, RateLimited):
                found = None
            for url in [found.get("thumbnail_url"), found.get("image_url")] if found else []:
                if not url:
                    continue
                got = await self.fetch(url)
                if got:
                    data, kind = got
                    found_url = f"data:{kind};base64," + base64.b64encode(data).decode()
                    break
        self.known[key] = found_url
        return found_url

    async def many(self, queries: list[str]) -> dict[str, str | None]:
        return {q: await self.one(q) for q in dict.fromkeys(queries)}
