from collections.abc import AsyncIterator
from dataclasses import dataclass
from typing import Any, Protocol

Message = dict[str, Any]


@dataclass(frozen=True)
class ToolCall:
    """The model asks for a tool. `arguments` is the JSON the model wrote, not yet checked."""

    id: str
    name: str
    arguments: str


# What a provider gives back while it streams: pieces of text, and tool calls once they are complete.
StreamItem = str | ToolCall


class ModelProvider(Protocol):
    """The one interface the agent loop talks to. A provider turns messages into a stream of text and tool calls."""

    def stream(
        self,
        messages: list[Message],
        *,
        model: str,
        temperature: float | None = None,
        tools: list[dict[str, Any]] | None = None,
    ) -> AsyncIterator[StreamItem]: ...
