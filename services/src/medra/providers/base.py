from collections.abc import AsyncIterator
from typing import Protocol

Message = dict[str, str]


class ModelProvider(Protocol):
    """The one interface the agent loop talks to. A provider turns messages into a stream of text."""

    def stream(self, messages: list[Message], *, model: str, temperature: float | None = None) -> AsyncIterator[str]: ...
