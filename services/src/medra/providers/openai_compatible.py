from collections.abc import AsyncIterator
from typing import Any

from openai import AsyncOpenAI

from medra.providers.arguments import tool_call
from medra.providers.base import Message, Preparing, Reasoning, StreamItem
from medra.providers.fallback import Failure, ModelFailure
from medra.providers.leaked_calls import LeakedCalls
from medra.settings import Provider, Settings, secret


class OpenAICompatible:
    """Any service with the OpenAI chat format, DeepSeek included, reached through the official client."""

    def __init__(self, base_url: str, api_key: str, timeout: float = 60.0):
        # The client's own retries are off: whether a failed call is made again is a setting (providers/fallback.py).
        self.client = AsyncOpenAI(base_url=base_url, api_key=api_key, timeout=timeout, max_retries=0)

    async def stream(
        self,
        messages: list[Message],
        *,
        model: str,
        temperature: float | None = None,
        tools: list[dict[str, Any]] | None = None,
        max_tokens: int | None = None,
    ) -> AsyncIterator[StreamItem]:
        extra: dict[str, Any] = {}
        if temperature is not None:
            extra["temperature"] = temperature
        if max_tokens:
            extra["max_tokens"] = max_tokens
        if tools:
            extra["tools"] = tools
        response = await self.client.chat.completions.create(model=model, messages=messages, stream=True, **extra)  # type: ignore[arg-type]
        calls: dict[int, dict[str, str]] = {}
        leaked = LeakedCalls()
        async for chunk in response:
            if not chunk.choices:
                continue
            delta = chunk.choices[0].delta
            thought = getattr(delta, "reasoning_content", None)
            if thought:
                yield Reasoning(thought)
            if delta.content:
                # A tool call the model wrote as text is kept out of what the person reads (leaked_calls.py).
                readable = leaked.feed(delta.content)
                if readable:
                    yield readable
            # A tool call arrives in pieces: its name once, its arguments a few characters at a time.
            for piece in delta.tool_calls or []:
                call = calls.setdefault(piece.index, {"id": "", "name": "", "arguments": ""})
                call["id"] = piece.id or call["id"]
                if piece.function:
                    named = bool(call["name"])
                    call["name"] += piece.function.name or ""
                    call["arguments"] += piece.function.arguments or ""
                    if not named and call["name"]:
                        # Said once, as soon as the call has a name: what follows may be minutes of its arguments.
                        yield Preparing(call["name"])
        rest, written = leaked.finish()
        if leaked.unreadable:
            # The model wrote a call in its own markup and nothing could be read back: a failure of the model, not an answer.
            raise ModelFailure(Failure.LEAKED_MARKUP, "a tool call written as markup could not be read")
        if rest:
            yield rest
        for index in sorted(calls):
            call = calls[index]
            # Arguments that arrive broken are repaired here, or the call is marked so the model is told (arguments.py).
            yield tool_call(call["id"] or f"call_{index}", call["name"], call["arguments"])
        for call in written:
            yield call


def provider_for(settings: Settings, name: str) -> OpenAICompatible:
    config: Provider = settings.providers[name]
    key = secret(config.api_key_env)
    if key is None:
        raise ModelFailure(Failure.AUTH, f"{config.api_key_env} is not set: put it in the environment or in .env")
    return OpenAICompatible(config.base_url, key, settings.provider_timeout_seconds)
