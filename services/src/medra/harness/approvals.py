"""Asking the person. A turn that needs an answer waits here, and the app's answer arrives on another request.

Two kinds of question wait here: a permission (yes or no to one call) and a question with an answer of its own (the
choices of an `ask_person` card, or what the person said to a plan), which `harness/asking.py` puts in the run's log."""

import asyncio
import secrets
from dataclasses import dataclass
from typing import Any


# The answer to a permission that keeps the yes for what the call reaches ("Siempre en Agua"): see ToolEntry.always.
ALWAYS = "always"


@dataclass(frozen=True)
class Approval:
    id: str
    tool: str
    title: str
    detail: str


class Approvals:
    def __init__(self, limit: int = 16) -> None:
        self._pending: dict[str, asyncio.Future[Any]] = {}
        self._limit = limit

    def new_id(self) -> str:
        """Unguessable, so another client on the network cannot answer a question that is not its own."""
        return "ask_" + secrets.token_urlsafe(16)

    async def wait(self, approval: Approval, seconds: float) -> bool:
        """True when the person allows it. No answer in time, or too many questions waiting, counts as no.

        If the turn is cancelled (the client went away) the question is dropped with it."""
        return await self.wait_answer(approval.id, seconds) is True

    async def wait_answer(self, question_id: str, seconds: float) -> Any:
        """What the person answered to the question [question_id]: True or False for a permission, an object for a
        question with an answer of its own. None when no answer came in time or too many questions wait already."""
        if len(self._pending) >= self._limit:
            return None
        future: asyncio.Future[Any] = asyncio.get_running_loop().create_future()
        self._pending[question_id] = future
        try:
            return await asyncio.wait_for(future, seconds)
        except TimeoutError:
            return None
        finally:
            self._pending.pop(question_id, None)

    def answer(self, approval_id: str, allow: bool | dict[str, Any]) -> bool:
        """False when nothing waits under that id: it was answered, or it timed out."""
        future = self._pending.get(approval_id)
        if future is None or future.done():
            return False
        future.set_result(allow)
        return True

    def waiting(self) -> int:
        return len(self._pending)
