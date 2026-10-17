"""Asking the person. A turn that needs an answer waits here, and the app's answer arrives on another request."""

import asyncio
import itertools
from dataclasses import dataclass


@dataclass(frozen=True)
class Approval:
    id: str
    tool: str
    title: str
    detail: str


class Approvals:
    def __init__(self) -> None:
        self._pending: dict[str, asyncio.Future[bool]] = {}
        self._ids = itertools.count(1)

    def new_id(self) -> str:
        return f"ask{next(self._ids)}"

    async def wait(self, approval: Approval, seconds: float) -> bool:
        """True when the person allows it. No answer in time counts as no."""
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
