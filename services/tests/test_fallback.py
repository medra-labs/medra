import json

import httpx
import openai
import pytest

from medra.harness.loop import run_turn
from medra.providers.base import ToolCall
from medra.providers.fallback import Failure, ModelFailure, Restart, Retrying, Switched, chain, classify, next_step, route_for
from medra.providers.leaked_calls import LeakedCalls
from medra.server import load_agents
from medra.settings import ModelRef, Provider, Settings

REQUEST = httpx.Request("POST", "https://models.example/v1/chat/completions")


def status(cls, code: int) -> Exception:
    return cls("failed", response=httpx.Response(code, request=REQUEST), body=None)


def settings(**change) -> Settings:
    base = {
        "providers": {"a": Provider(base_url="https://a.example", api_key_env="A_KEY"), "b": Provider(base_url="https://b.example", api_key_env="B_KEY")},
        "models": {"main": ModelRef(provider="a", model="big"), "spare": ModelRef(provider="b", model="small"), "eyes": ModelRef(provider="b", model="seer", vision=True)},
        "model_fallbacks": {"*": ["spare"]},
        "model_retry_wait_seconds": 0,
    }
    return Settings(**{**base, **change})


# Every kind of failure: how an error is read, and what the one decision says before and after its retries, with and
# without a next model. The retries are the shipped defaults.
TABLE = [
    # kind, an error of that kind, the default retries
    (Failure.TIMEOUT, openai.APITimeoutError(request=REQUEST), 1),
    (Failure.CONNECTION, openai.APIConnectionError(request=REQUEST), 2),
    (Failure.RATE_LIMIT, status(openai.RateLimitError, 429), 2),
    (Failure.SERVER, status(openai.InternalServerError, 503), 1),
    (Failure.AUTH, status(openai.AuthenticationError, 401), 0),
    (Failure.MISSING, status(openai.NotFoundError, 404), 0),
    (Failure.REFUSED, status(openai.BadRequestError, 400), 0),
    (Failure.LEAKED_MARKUP, ModelFailure(Failure.LEAKED_MARKUP), 1),
    (Failure.INVALID_CALLS, ModelFailure(Failure.INVALID_CALLS), 0),
]


def test_the_table_covers_every_kind_of_failure_and_its_shipped_retries():
    assert {row[0] for row in TABLE} == set(Failure)
    assert set(Settings().model_retries) == {k.value for k in Failure}


@pytest.mark.parametrize(("kind", "error", "retries"), TABLE)
def test_each_failure_is_read_and_decided_in_one_place(kind, error, retries):
    s = Settings()
    assert classify(error) is kind
    for tries in range(retries):
        assert next_step(kind, tries, s, has_next=True) == "retry"
        assert next_step(kind, tries, s, has_next=False) == "retry"
    assert next_step(kind, retries, s, has_next=True) == "fallback"
    assert next_step(kind, retries, s, has_next=False) == "give_up"


def test_the_retries_are_a_setting():
    s = Settings(model_retries={"auth": 3})
    assert next_step(Failure.AUTH, 2, s, has_next=True) == "retry"
    assert next_step(Failure.TIMEOUT, 0, s, has_next=True) == "fallback"  # a kind not listed is not retried


def test_an_error_that_is_not_the_models_is_not_a_failure_of_it():
    assert classify(RuntimeError("a bug")) is None
    assert classify(KeyError("x")) is None


def test_a_key_that_is_not_set_is_a_failure_the_role_can_move_past(monkeypatch):
    from medra.providers.openai_compatible import provider_for

    monkeypatch.delenv("A_KEY", raising=False)
    with pytest.raises(ModelFailure) as caught:
        provider_for(settings(), "a")
    assert caught.value.kind is Failure.AUTH


def test_the_chain_is_the_roles_model_then_its_fallbacks_each_once_and_only_configured_ones():
    s = settings(model_fallbacks={"*": ["spare", "nowhere", "main"], "titler": ["eyes"]})
    assert chain(s, "agent:general", "main") == ["main", "spare"]
    assert chain(s, "titler", "main") == ["main", "eyes"]
    assert chain(s, "agent:general", "spare") == ["spare", "main"]
    # One model and no fallbacks: nothing to move to.
    one = Settings(models={"default": ModelRef(provider="deepseek", model="x")})
    assert chain(one, "agent:general", "default") == ["default"]


class Flaky:
    """A provider that fails with the errors it is given, one per call, then answers."""

    def __init__(self, *outcomes):
        self.outcomes = list(outcomes)
        self.models: list[str] = []
        self.seen: list[list[dict]] = []

    async def stream(self, messages, *, model, temperature=None, tools=None):
        self.models.append(model)
        self.seen.append(messages)
        outcome = self.outcomes.pop(0)
        if isinstance(outcome, tuple):  # text, then the error: a stream that breaks half way
            yield outcome[0]
            raise outcome[1]
        if isinstance(outcome, BaseException):
            raise outcome
        if isinstance(outcome, ToolCall):
            yield outcome
            return
        yield outcome


def providers(**by_name):
    return lambda s, name: by_name[name]


async def drain(route, messages=None):
    return [item async for item in route.stream(messages or [{"role": "user", "content": "hola"}])]


@pytest.mark.anyio
async def test_a_timeout_is_tried_again_on_the_same_model_and_then_answers():
    a = Flaky(openai.APITimeoutError(request=REQUEST), "hola")
    route = route_for(settings(), providers(a=a, b=Flaky()), "agent:general", "main")
    assert [type(i) for i in await drain(route)] == [Retrying, str]
    assert a.models == ["big", "big"]


@pytest.mark.anyio
async def test_a_model_that_keeps_failing_gives_way_to_the_next_and_says_why():
    a = Flaky(status(openai.InternalServerError, 500), status(openai.InternalServerError, 500))
    b = Flaky("hola")
    route = route_for(settings(), providers(a=a, b=b), "agent:general", "main")
    items = await drain(route)
    assert [i for i in items if not isinstance(i, Retrying)] == [Switched("agent:general", "main", "spare", Failure.SERVER), "hola"]
    assert route.name == "spare" and b.models == ["small"]


@pytest.mark.anyio
async def test_a_wrong_key_moves_on_at_once():
    a = Flaky(status(openai.AuthenticationError, 401))
    b = Flaky("hola")
    items = await drain(route_for(settings(), providers(a=a, b=b), "agent:general", "main"))
    assert items[0].kind is Failure.AUTH and len(a.models) == 1


@pytest.mark.anyio
async def test_text_given_out_before_a_failure_is_thrown_away():
    a = Flaky(("Hol", openai.APIConnectionError(request=REQUEST)), "Hola")
    items = await drain(route_for(settings(), providers(a=a, b=Flaky()), "agent:general", "main"))
    assert items[0] == "Hol" and isinstance(items[1], Restart) and items[1].cause.startswith("APIConnectionError")
    assert isinstance(items[2], Retrying) and items[3] == "Hola"


@pytest.mark.anyio
async def test_with_one_model_a_failure_is_only_retried_and_then_raised():
    one = Settings(models={"default": ModelRef(provider="a", model="x")}, providers={"a": Provider(base_url="https://a.example", api_key_env="A_KEY")}, model_retry_wait_seconds=0)
    a = Flaky(status(openai.InternalServerError, 500), status(openai.InternalServerError, 500))
    with pytest.raises(openai.InternalServerError):
        await drain(route_for(one, providers(a=a), "agent:general", "default"))
    assert len(a.models) == 2  # the shipped one retry for a server error, then nothing to move to


@pytest.mark.anyio
async def test_a_bug_is_raised_as_it_is():
    a = Flaky(RuntimeError("a bug"))
    with pytest.raises(RuntimeError):
        await drain(route_for(settings(), providers(a=a, b=Flaky("x")), "agent:general", "main"))


@pytest.mark.anyio
async def test_a_model_that_cannot_see_gets_the_words_of_a_message_with_pictures():
    a = Flaky(status(openai.InternalServerError, 500), status(openai.InternalServerError, 500))
    b = Flaky("vale")
    pictures = [{"role": "user", "content": [{"type": "text", "text": "The renders."}, {"type": "image_url", "image_url": {"url": "data:x"}}]}]
    vision = settings(models={"main": ModelRef(provider="a", model="big", vision=True), "spare": ModelRef(provider="b", model="small")})
    await drain(route_for(vision, providers(a=a, b=b), "app_builder", "main"), pictures)
    assert a.seen[0] == pictures
    assert b.seen[0] == [{"role": "user", "content": "The renders."}]


def test_markup_that_holds_no_readable_call_is_a_failure_not_an_empty_answer():
    leaked = LeakedCalls()
    leaked.feed("Lo hago. <｜｜DSML｜｜ calls> something broken")
    _, calls = leaked.finish()
    assert calls == [] and leaked.unreadable
    fine = LeakedCalls()
    fine.feed("hola")
    fine.finish()
    assert not fine.unreadable


@pytest.mark.anyio
async def test_a_turn_shows_one_quiet_line_when_it_goes_on_with_another_model():
    a = Flaky(status(openai.AuthenticationError, 401))
    b = Flaky("hola")
    route = route_for(settings(), providers(a=a, b=b), "agent:general", "main")
    events = [e async for e in run_turn(load_agents()["general"], settings(), route, [], "hola")]
    cards = [json.loads(e.text) for e in events if e.type == "card"]
    assert cards == [{"type": "card", "kind": "model", "from": "main", "to": "spare", "reason": "auth", "role": "agent:general"}]
    assert events[-1].type == "done" and events[-1].text == "hola"
    quiet = settings(model_fallback_notice=False)
    route = route_for(quiet, providers(a=Flaky(status(openai.AuthenticationError, 401)), b=Flaky("hola")), "agent:general", "main")
    assert not [e async for e in run_turn(load_agents()["general"], quiet, route, [], "hola") if e.type == "card"]


@pytest.mark.anyio
async def test_a_model_that_keeps_calling_tools_that_cannot_run_gives_way_to_the_next():
    bad = ToolCall("c1", "no_such_tool", "{}")
    a = Flaky(bad, bad)
    b = Flaky("hecho")
    s = settings(model_invalid_calls_limit=2)
    route = route_for(s, providers(a=a, b=b), "agent:general", "main")
    events = [e async for e in run_turn(load_agents()["general"], s, route, [], "hola", tools={})]
    assert len(a.models) == 2 and b.models == ["small"]
    assert [json.loads(e.text)["reason"] for e in events if e.type == "card"] == ["invalid_calls"]
    assert events[-1].text == "hecho"


@pytest.mark.anyio
async def test_with_nothing_to_move_to_bad_calls_go_on_as_before():
    bad = ToolCall("c1", "no_such_tool", "{}")
    a = Flaky(bad, bad, "al final")
    one = Settings(models={"default": ModelRef(provider="a", model="x")}, providers={"a": Provider(base_url="https://a.example", api_key_env="A_KEY")})
    route = route_for(one, providers(a=a), "agent:general", "default")
    events = [e async for e in run_turn(load_agents()["general"].model_copy(update={"model": "default"}), one, route, [], "hola", tools={})]
    assert events[-1].text == "al final" and not [e for e in events if e.type == "card"]
