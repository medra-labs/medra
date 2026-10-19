from collections.abc import AsyncIterator
from dataclasses import dataclass
from typing import Any, Protocol

Message = dict[str, Any]


@dataclass(frozen=True)
class ToolCall:
    """The model asks for a tool. `arguments` is the JSON the model wrote, repaired when it could be (providers/arguments.py)
    and not yet checked against the tool. `broken` says why the arguments could not be read, and the tool does not run."""

    id: str
    name: str
    arguments: str
    broken: str | None = None


@dataclass(frozen=True)
class Reasoning:
    """What a model thought before it answered, when it says so (DeepSeek's thinking mode). It is never shown, but a
    provider that needs it back with the next request (DeepSeek refuses a tool round without it) gets it there."""

    text: str


# What a provider gives back while it streams: pieces of text, its reasoning, and tool calls once they are complete.
StreamItem = str | ToolCall | Reasoning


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
