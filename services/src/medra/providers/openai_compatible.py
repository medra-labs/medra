from collections.abc import AsyncIterator

from openai import AsyncOpenAI

from medra.providers.base import Message
from medra.settings import Provider, Settings, secret


class OpenAICompatible:
    """Any service with the OpenAI chat format, DeepSeek included, reached through the official client."""

    def __init__(self, base_url: str, api_key: str):
        self.client = AsyncOpenAI(base_url=base_url, api_key=api_key)

    async def stream(self, messages: list[Message], *, model: str, temperature: float | None = None) -> AsyncIterator[str]:
        extra = {} if temperature is None else {"temperature": temperature}
        response = await self.client.chat.completions.create(model=model, messages=messages, stream=True, **extra)  # type: ignore[arg-type]
        async for chunk in response:
            if chunk.choices and chunk.choices[0].delta.content:
                yield chunk.choices[0].delta.content


def provider_for(settings: Settings, name: str) -> OpenAICompatible:
    config: Provider = settings.providers[name]
    key = secret(config.api_key_env)
    if key is None:
        raise RuntimeError(f"{config.api_key_env} is not set: put it in the environment or in .env")
    return OpenAICompatible(config.base_url, key)
