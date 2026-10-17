"""Asking the person. A turn that needs an answer waits here, and the app's answer arrives on another request."""

import asyncio
import secrets
from dataclasses import dataclass


@dataclass(frozen=True)
class Approval:
    id: str
    tool: str
    title: str
    detail: str


class Approvals:
    def __init__(self, limit: int = 16) -> None:
        self._pending: dict[str, asyncio.Future[bool]] = {}
        self._limit = limit

    def new_id(self) -> str:
        """Unguessable, so another client on the network cannot answer a question that is not its own."""
        return "ask_" + secrets.token_urlsafe(16)

    async def wait(self, approval: Approval, seconds: float) -> bool:
        """True when the person allows it. No answer in time, or too many questions waiting, counts as no.

        If the turn is cancelled (the client went away) the question is dropped with it."""
        if len(self._pending) >= self._limit:
            return False
        future: asyncio.Future[bool] = asyncio.get_running_loop().create_future()
        self._pending[approval.id] = future
        try:
            return await asyncio.wait_for(future, seconds)
        except TimeoutError:
            return False
        finally:
            self._pending.pop(approval.id, None)

    def answer(self, approval_id: str, allow: bool) -> bool:
        """False when nothing waits under that id: it was answered, or it timed out."""
        future = self._pending.get(approval_id)
        if future is None or future.done():
            return False
        future.set_result(allow)
        return True

    def waiting(self) -> int:
        return len(self._pending)
