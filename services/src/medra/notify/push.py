"""The optional push: a small "check now" to each phone's UnifiedPush address on the person's own push server.

The push carries no words of the notification, only that there is something to fetch: the phone then asks the server with
its token, as it does when it fetches on its own. A UnifiedPush address is a URL on the distributor's server (a self-hosted
ntfy) and a POST to it reaches the phone. Only addresses on `notify_push_server` are accepted, so the server never posts to
a host the person did not set up.
"""

import asyncio
import logging
from urllib.parse import urlsplit

import httpx

from medra.settings import Settings

log = logging.getLogger("medra")

# What the phone receives. It is not read: any message means "fetch now".
CHECK = b'{"medra":"check"}'


def accepted(endpoint: str, server: str | None) -> bool:
    """Whether [endpoint] is an address on the person's push [server]: the same scheme and host (and port)."""
    if not server or not endpoint or len(endpoint) > 2000:
        return False
    given, ours = urlsplit(endpoint.strip()), urlsplit(server.strip())
    return given.scheme in ("https", "http") and given.scheme == ours.scheme and given.netloc.lower() == ours.netloc.lower() and bool(given.path.strip("/"))


class Pusher:
    def __init__(self, settings: Settings, post=None):
        self.settings = settings
        self._post = post
        self._tasks: set[asyncio.Task] = set()

    async def _send(self, endpoint: str) -> bool:
        try:
            if self._post is not None:
                return bool(await self._post(endpoint, CHECK))
            async with httpx.AsyncClient(timeout=self.settings.notify_push_timeout_seconds) as client:
                answer = await client.post(endpoint, content=CHECK, headers={"TTL": "86400", "Content-Type": "application/json"})
            return answer.is_success
        except Exception as error:  # a push that fails only means the phone fetches at its next pass
            log.warning("a push to %s failed: %s", urlsplit(endpoint).netloc, type(error).__name__)
            return False

    def ping(self, endpoints: dict[str, str]) -> None:
        """Pushes "check now" to every address on the push server, in the background: the tool never waits for it."""
        targets = [e for e in endpoints.values() if accepted(e, self.settings.notify_push_server)]
        if not targets:
            return
        try:
            loop = asyncio.get_running_loop()
        except RuntimeError:
            return
        for endpoint in targets:
            task = loop.create_task(self._send(endpoint))
            self._tasks.add(task)
            task.add_done_callback(self._tasks.discard)

    async def settle(self) -> None:
        """Waits for the pushes under way (for tests)."""
        while self._tasks:
            await asyncio.gather(*list(self._tasks), return_exceptions=True)
