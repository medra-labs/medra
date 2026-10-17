"""One turn of an agent: the model writes a screen as a stream, and a screen the reader finds faults in is sent back."""

import json
import re
from collections.abc import AsyncIterator, Callable
from dataclasses import dataclass
from typing import Literal

from medra.harness.manifest import AgentManifest
from medra.providers.base import Message, ModelProvider
from medra.settings import Settings


@dataclass(frozen=True)
class Event:
    # `delta` is text of the screen being written. `retry` says the screen so far is discarded and a corrected
    # one follows. `done` closes the turn with the whole text.
    type: Literal["delta", "retry", "done"]
    text: str = ""

    def sse(self) -> str:
        return f"data: {json.dumps({'type': self.type, 'text': self.text})}\n\n"


# Reads a finished screen and returns what is wrong with it, in words the model can act on. None means nobody checks.
Check = Callable[[str], list[str]]


FENCE = re.compile(r"```[^\n]*\n.*?(```|\Z)", re.DOTALL)


def trim_screens(history: list[Message], settings: Settings) -> list[Message]:
    """Older screens become a marker. The model sees only the latest ones in full, so it does not copy them into new answers."""
    keep = settings.keep_screens
    seen = 0
    out: list[Message] = []
    for message in reversed(history):
        if message["role"] == "assistant" and FENCE.search(message["content"]):
            seen += 1
            if seen > keep:
                message = {**message, "content": FENCE.sub(settings.prompts.screen_marker, message["content"])}
        out.append(message)
    return out[::-1]


def system_prompt(agent: AgentManifest, settings: Settings, locale: str | None = None, edit: bool = False) -> str:
    words = settings.prompts
    if settings.language:
        language = words.fixed_language.format(language=settings.language)
    else:
        language = words.follow_language + (" " + words.phone_language.format(locale=locale) if locale else "")
    parts = (settings.library_prompt.read_text().strip(), agent.instructions.strip(), language, words.edit if edit else "")
    return "\n\n".join(p for p in parts if p)


async def run_turn(
    agent: AgentManifest,
    settings: Settings,
    provider: ModelProvider,
    history: list[Message],
    message: str,
    check: Check | None = None,
    locale: str | None = None,
    edit: bool = False,
) -> AsyncIterator[Event]:
    ref = settings.models[agent.model]
    messages: list[Message] = [{"role": "system", "content": system_prompt(agent, settings, locale, edit)}]
    messages += trim_screens(history[-settings.history_turns * 2 :], settings)
    messages.append({"role": "user", "content": message})
    for attempt in range(settings.repair_attempts + 1):
        text = ""
        async for delta in provider.stream(messages, model=ref.model, temperature=ref.temperature):
            text += delta
            yield Event("delta", delta)
        faults = check(text) if check else []
        if not faults or attempt == settings.repair_attempts:
            yield Event("done", text)
            return
        yield Event("retry")
        messages += [
            {"role": "assistant", "content": text},
            {"role": "user", "content": "The reader found these faults:\n- " + "\n- ".join(faults) + "\nWrite the whole screen again, corrected."},
        ]
