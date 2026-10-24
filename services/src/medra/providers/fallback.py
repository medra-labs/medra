"""What happens when a model call fails: try the same model again, move to the next model of the role, or give up.

A role (the general agent, the titler, the app builder...) has a chain of models: the one chosen for it, then its fallbacks
(`model_fallbacks`). A `Route` streams from the first model of the chain and, when a call fails, asks `next_step` what to do.
`next_step` is the one place that decides, for every kind of failure, with the retries of each kind as settings
(`model_retries`). With a single model and no fallbacks a route only retries, which is the same as a plain provider when
the retries are zero.

While a route streams it may yield two things besides the provider's own items: `Restart`, when text already given out
must be thrown away because the call is made again (the loop turns it into its `retry` event), and `Switched`, when the
rest of the work goes on with another model (the loop shows it as a quiet line when `model_fallback_notice` is on).
"""

import asyncio
import logging
from collections.abc import AsyncIterator, Callable
from dataclasses import dataclass, field
from enum import StrEnum
from typing import Any, Literal

import httpx
import openai

from medra.providers.base import Message, ModelProvider, StreamItem
from medra.providers.failures import cause_of
from medra.settings import ModelRef, Settings, provider_secrets

log = logging.getLogger("medra")


class Failure(StrEnum):
    """Why a model call failed, in kinds that call for different answers."""

    TIMEOUT = "timeout"  # no reply in provider_timeout_seconds
    CONNECTION = "connection"  # the provider could not be reached
    RATE_LIMIT = "rate_limit"  # too many requests (429)
    SERVER = "server"  # the provider failed on its side (5xx)
    AUTH = "auth"  # the key is missing, wrong or not allowed this model (401, 403)
    MISSING = "missing"  # the model is not there (404)
    REFUSED = "refused"  # the request was refused as it is (400, 422): a retry sends the same thing
    LEAKED_MARKUP = "leaked_markup"  # the model wrote a tool call as its own markup and it could not be read back
    INVALID_CALLS = "invalid_calls"  # the model kept calling tools in ways that cannot run (the loop counts it)


Step = Literal["retry", "fallback", "give_up"]


class ModelFailure(Exception):
    """A failure a provider or the loop names itself, such as markup that could not be read or a key that is not set."""

    def __init__(self, kind: Failure, detail: str = ""):
        super().__init__(detail or kind.value)
        self.kind = kind


@dataclass(frozen=True)
class Restart:
    """What the route gave out so far is thrown away: the call is made again from the start. [cause] says what failed,
    with nothing secret in it (providers/failures.py), for the `retry` event's text."""

    cause: str = ""


@dataclass(frozen=True)
class Retrying:
    """The same model is called again after a failure that may pass; the person waiting is told in a quiet line."""

    cause: str = ""


@dataclass(frozen=True)
class Switched:
    """The route moved from one model to the next, and why. The rest of the turn uses `to`."""

    role: str
    previous: str
    to: str
    kind: Failure

    def card(self) -> dict[str, Any]:
        """The quiet line a conversation shows for it (harness/cards.py describes the `card` event)."""
        return {"type": "card", "kind": "model", "from": self.previous, "to": self.to, "reason": self.kind.value, "role": self.role}


RouteItem = StreamItem | Restart | Retrying | Switched


def classify(error: BaseException) -> Failure | None:
    """The kind of a failed call, or None for an error that is not the model's (a bug, a cancelled turn), which is raised."""
    if isinstance(error, ModelFailure):
        return error.kind
    if isinstance(error, (openai.APITimeoutError, httpx.TimeoutException)):
        return Failure.TIMEOUT
    if isinstance(error, (openai.APIConnectionError, httpx.TransportError)):
        return Failure.CONNECTION
    if isinstance(error, openai.RateLimitError):
        return Failure.RATE_LIMIT
    if isinstance(error, (openai.AuthenticationError, openai.PermissionDeniedError)):
        return Failure.AUTH
    if isinstance(error, openai.NotFoundError):
        return Failure.MISSING
    if isinstance(error, (openai.BadRequestError, openai.UnprocessableEntityError)):
        return Failure.REFUSED
    if isinstance(error, openai.APIStatusError):
        return Failure.SERVER if error.status_code >= 500 or error.status_code in (408, 409) else Failure.REFUSED
    if isinstance(error, openai.APIError):
        return Failure.SERVER
    return None


def next_step(kind: Failure, tries: int, settings: Settings, has_next: bool) -> Step:
    """What to do after the [tries]-th failure of [kind] on one model: call it again while the kind's retries last, then
    move to the next model of the role when there is one, or give up. The only place that decides it."""
    if tries < settings.model_retries.get(kind.value, 0):
        return "retry"
    return "fallback" if has_next else "give_up"


def without_pictures(messages: list[Message]) -> list[Message]:
    """The messages with their pictures left out and their words kept, for a model that cannot see."""
    out = []
    for message in messages:
        content = message.get("content")
        if isinstance(content, list):
            words = " ".join(p.get("text", "") for p in content if isinstance(p, dict) and p.get("type") == "text")
            message = {**message, "content": words}
        out.append(message)
    return out


@dataclass
class Link:
    name: str
    ref: ModelRef
    make: Callable[[], ModelProvider]
    _provider: ModelProvider | None = None

    def provider(self) -> ModelProvider:
        if self._provider is None:
            self._provider = self.make()
        return self._provider


@dataclass
class Route:
    """The models a role tries in order. It remembers where it is, so a turn that moved on keeps the model it moved to."""

    settings: Settings
    role: str
    links: list[Link]
    current: int = 0
    switches: list[Switched] = field(default_factory=list)

    @property
    def name(self) -> str:
        return self.links[self.current].name

    @property
    def ref(self) -> ModelRef:
        return self.links[self.current].ref

    def fall_back(self, kind: Failure) -> Switched | None:
        """Moves to the next model, when there is one, and says so. Logged with why."""
        if self.current + 1 >= len(self.links):
            return None
        previous = self.name
        self.current += 1
        switched = Switched(self.role, previous, self.name, kind)
        self.switches.append(switched)
        log.warning("model %s failed for %s (%s): going on with %s", previous, self.role, kind.value, self.name)
        return switched

    async def stream(
        self,
        messages: list[Message],
        *,
        model: str | None = None,
        temperature: float | None = None,
        tools: list[dict[str, Any]] | None = None,
        max_tokens: int | None = None,
    ) -> AsyncIterator[RouteItem]:
        """Streams one call from the current model, trying again or moving on as `next_step` says. [model] and
        [temperature] are those of the route's own models; they are taken so a route can stand where a provider did.
        [max_tokens] caps the answer and reaches the provider only when given."""
        cap = {"max_tokens": max_tokens} if max_tokens else {}
        tries = 0
        while True:
            link = self.links[self.current]
            given = False
            try:
                sent = messages if link.ref.vision else without_pictures(messages)
                async for item in link.provider().stream(sent, model=link.ref.model, temperature=link.ref.temperature, tools=tools, **cap):
                    given = True
                    yield item
                return
            except asyncio.CancelledError:
                raise
            except Exception as error:
                kind = classify(error)
                if kind is None:
                    raise
                step = next_step(kind, tries, self.settings, self.current + 1 < len(self.links))
                cause = cause_of(error, provider_secrets(self.settings))
                log.warning("model %s failed for %s (%s, try %d): %s; %s", link.name, self.role, kind.value, tries + 1, step, cause)
                if step == "give_up":
                    raise  # the error as it came, so the run keeps its cause (harness/runs.py)
                if given:
                    yield Restart(cause)
                if step == "retry":
                    tries += 1
                    yield Retrying(cause)
                    await asyncio.sleep(self.settings.model_retry_wait_seconds * tries)
                elif step == "fallback":
                    tries = 0
                    switched = self.fall_back(kind)
                    if switched:
                        yield switched


def chain(settings: Settings, role: str, primary: str) -> list[str]:
    """The models [role] tries in order: [primary], then its fallbacks (`model_fallbacks[role]`, or else `["*"]`), each
    once and only those configured in `models`."""
    fallbacks = settings.model_fallbacks.get(role, settings.model_fallbacks.get("*", []))
    names = [primary, *fallbacks]
    return [n for i, n in enumerate(names) if n in settings.models and n not in names[:i]] or [primary]


ProviderOf = Callable[[Settings, str], ModelProvider]


def route_for(settings: Settings, provider_of: ProviderOf, role: str, primary: str) -> Route:
    """The route of [role] starting at the model [primary], each provider made only when it is first called."""
    links = [Link(name, settings.models[name], lambda name=name: provider_of(settings, settings.models[name].provider)) for name in chain(settings, role, primary)]
    return Route(settings, role, links)


def single(settings: Settings, name: str, provider: ModelProvider) -> Route:
    """A route of one model with a provider already made: it only retries. What the loop uses when it is given a provider."""
    return Route(settings, name, [Link(name, settings.models[name], lambda: provider, provider)])
