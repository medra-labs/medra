"""A `retry` in a conversation's log means text was discarded, and says why. Jose's logs had one with empty text after
every tool round, when there was nothing to discard. A call to the model that fails in passing is made again with a quiet
line for the person, and a run that fails keeps its cause in the log, never a secret."""

import asyncio
import json

import httpx
import openai
import pytest

from medra.harness.loop import run_turn
from medra.harness.runs import Runs
from medra.providers.base import ToolCall
from medra.providers.failures import cause_of, passing
from medra.server import load_agents
from medra.settings import Settings

REQUEST = httpx.Request("POST", "https://api.example.com/chat/completions")


class Scripted:
    """Answers from a list, one per call. A ToolCall is a call the model makes; an exception is raised where it stands,
    after the text before it in the same answer (a list) was streamed."""

    def __init__(self, *answers):
        self.answers = list(answers)
        self.calls = 0

    async def stream(self, messages, *, model, temperature=None, tools=None):
        self.calls += 1
        answer = self.answers.pop(0)
        for piece in answer if isinstance(answer, list) else [answer]:
            if isinstance(piece, BaseException):
                raise piece
            yield piece


def run(provider, check=None, locale=None, **kw):
    async def go():
        settings = Settings(model_retry_wait_seconds=0, **kw)
        return [e async for e in run_turn(load_agents()["general"], settings, provider, [], "hola", check, locale)]

    return asyncio.run(go())


def kinds(events):
    return [e.type for e in events if e.type != "delta"]


def test_a_tool_round_that_wrote_nothing_sends_no_retry():
    events = run(Scripted(ToolCall("c1", "nothing_here", "{}"), "Hecho."))
    assert "retry" not in kinds(events)
    assert events[-1].type == "done" and events[-1].text == "Hecho."


def test_text_written_before_a_tool_call_is_discarded_with_its_cause():
    events = run(Scripted(["Voy a mirar", ToolCall("c1", "nothing_here", "{}")], "Hecho."))
    retries = [e for e in events if e.type == "retry"]
    assert len(retries) == 1 and json.loads(retries[0].text) == {"cause": "tool"}


def test_a_screen_written_again_says_why_and_shows_a_quiet_line_in_the_persons_language():
    events = run(Scripted("root = Stat(1)", 'root = Text("ok")'), check=lambda t: ["Stat needs a label"] if "Stat" in t else [], locale="es-ES")
    assert kinds(events) == ["retry", "status", "done"]
    assert json.loads(events[[e.type for e in events].index("retry")].text) == {"cause": "faults", "faults": ["Stat needs a label"]}
    assert [e.text for e in events if e.type == "status"] == ["Retocando la pantalla"]


def test_a_stream_that_breaks_is_made_again_and_what_it_wrote_is_dropped():
    broken = openai.APIConnectionError(request=REQUEST)
    provider = Scripted(["Hola, ", broken], "Hola, ya está.")
    events = run(provider, locale="es-ES")
    assert provider.calls == 2
    assert kinds(events) == ["retry", "status", "done"]
    retry = json.loads(next(e.text for e in events if e.type == "retry"))
    assert retry["cause"] == "provider" and retry["error"].startswith("APIConnectionError")
    assert next(e.text for e in events if e.type == "status") == "El modelo no respondió, lo intento otra vez"
    assert events[-1].text == "Hola, ya está."


def test_a_call_that_fails_before_any_text_is_made_again_without_a_retry():
    busy = openai.InternalServerError("busy", response=httpx.Response(503, request=REQUEST), body=None)
    events = run(Scripted([busy], "Bien."))
    assert kinds(events) == ["status", "done"]


def test_the_number_of_tries_is_a_setting_and_a_refused_request_is_not_tried_again():
    broken = openai.APIConnectionError(request=REQUEST)
    with pytest.raises(openai.APIConnectionError):
        run(Scripted([broken], [broken], "never"), model_retries={"connection": 1})
    refused = openai.BadRequestError("bad", response=httpx.Response(400, request=REQUEST), body=None)
    provider = Scripted([refused], "never")
    with pytest.raises(openai.BadRequestError):
        run(provider)
    assert provider.calls == 1


def test_which_failures_may_pass():
    assert passing(openai.APIConnectionError(request=REQUEST))
    assert passing(openai.APITimeoutError(request=REQUEST))
    assert passing(openai.RateLimitError("slow", response=httpx.Response(429, request=REQUEST), body=None))
    assert passing(openai.APIError("stream broke", request=REQUEST, body=None))
    assert not passing(openai.AuthenticationError("no", response=httpx.Response(401, request=REQUEST), body=None))
    assert not passing(ValueError("a bug"))


def test_a_cause_names_the_failure_and_never_a_secret():
    key = "sk-live1234567890abcdef"
    error = openai.AuthenticationError(
        f"Incorrect API key provided: {key}. Bearer abc.def",
        response=httpx.Response(401, request=REQUEST),
        body={"error": {"code": "invalid_api_key", "message": "..."}},
    )
    cause = cause_of(error, [key])
    assert cause.startswith("AuthenticationError 401 (invalid_api_key): Incorrect API key provided")
    assert key not in cause and "sk-live" not in cause and "abc.def" not in cause
    assert len(cause_of(openai.APIError("x " * 1000, request=REQUEST, body=None))) <= 200
    # The key is masked by value even when it has no shape of a key.
    assert "plainsecret" not in cause_of(openai.APIError("using plainsecret here", request=REQUEST, body=None), ["plainsecret"])
    # Any other failure is named by its kind alone: its message may hold the server's insides.
    assert cause_of(RuntimeError("secret internals at /home/x with sk-123")) == "RuntimeError"


def test_a_run_that_fails_keeps_its_cause_in_the_log(tmp_path):
    secret = "my-very-secret-provider-key"

    async def go():
        runs = Runs(tmp_path, "Something went wrong.", secrets=[secret])

        async def turn(history, message):
            yield "status", "Pensando"
            raise openai.BadRequestError(
                f"The reasoning_content in the thinking mode must be passed back to the API (key {secret})",
                response=httpx.Response(400, request=REQUEST),
                body={"error": {"type": "invalid_request_error"}},
            )

        run_, _ = await runs.start("c1", "hola", turn)
        await run_.task
        return runs.events("c1")

    error = asyncio.run(go())[-1]
    assert error["type"] == "error" and error["text"] == "Something went wrong."
    assert error["cause"].startswith("BadRequestError 400 (invalid_request_error): The reasoning_content")
    assert secret not in error["cause"]
    # And on disk, as the phone and a person looking into it read it.
    line = json.loads((tmp_path / "c1" / "events.jsonl").read_text().splitlines()[-1])
    assert line["cause"] == error["cause"]


class Screens:
    """A reader that finds a fault in a screen that names Stat, fixes "glass-water" in Row's app by itself (review) and
    merges a patch the way OpenUI does, by statement name."""

    def __init__(self):
        self.merged: list[tuple[str, str]] = []

    def __call__(self, text):
        return self.review(text)[1]

    def review(self, text):
        text = text.replace('"neutral", "glass-water")', '"neutral", null, "glass-water")')
        return text, (["s (Stat): Stat needs a label"] if "Stat(1)" in text else [])

    def merge(self, text, patch):
        self.merged.append((text, patch))
        body = patch.split("```openui-lang\n", 1)[-1].split("```", 1)[0]
        lines = dict(line.split(" = ", 1) for line in text.split("```openui-lang\n", 1)[1].split("```", 1)[0].splitlines() if " = " in line)
        lines.update(dict(line.split(" = ", 1) for line in body.splitlines() if " = " in line))
        before, rest = text.split("```openui-lang\n", 1)
        return before + "```openui-lang\n" + "\n".join(f"{k} = {v}" for k, v in lines.items()) + "\n```" + rest.split("```", 1)[1]


SCREEN = 'Tu día.\n```openui-lang\nroot = Reply([w, s])\nw = Row("Agua", null, "1,5 l", "hoy", "neutral", "glass-water")\ns = Stat(1)\n```\nListo.'


def test_a_fault_with_one_obvious_fix_is_fixed_without_asking_the_model_again():
    provider = Scripted(SCREEN.replace("s = Stat(1)", 's = Text("ok")'))
    events = run(provider, check=Screens())
    assert provider.calls == 1 and kinds(events) == ["done"]
    assert '"neutral", null, "glass-water")' in events[-1].text


class Watching(Scripted):
    """A scripted model that keeps the last thing it was told before each answer."""

    def __init__(self, *answers):
        super().__init__(*answers)
        self.told: list[str] = []

    async def stream(self, messages, **kw):
        self.told.append(messages[-1]["content"])
        async for piece in super().stream(messages, **kw):
            yield piece


def test_the_model_corrects_only_the_faulty_statements_and_the_screen_goes_out_whole():
    provider = Watching(SCREEN, '```openui-lang\ns = Stat("Agua", "1,5 l")\n```')
    screens = Screens()
    events = run(provider, check=screens, locale="es-ES")
    assert kinds(events) == ["retry", "status", "done"]
    # What it writes while it corrects is not shown as it comes: the merged answer follows the retry at once, whole.
    after = [e for e in events[[e.type for e in events].index("retry") :] if e.type == "delta"]
    assert len(after) == 1 and after[0].text.startswith("Tu día.") and 's = Stat("Agua", "1,5 l")' in after[0].text
    assert events[-1].text == after[0].text and events[-1].text.endswith("```\nListo.")
    assert len(screens.merged) == 1
    assert provider.told[-1] == Settings().prompts.repair_statements.format(faults="s (Stat): Stat needs a label")


def test_with_patches_off_the_whole_screen_is_written_again():
    provider = Watching(SCREEN, SCREEN.replace("s = Stat(1)", 's = Text("ok")'))
    events = run(provider, check=Screens(), repair_patch=False)
    assert kinds(events) == ["retry", "status", "done"]
    assert provider.told[-1] == Settings().prompts.repair_whole.format(faults="s (Stat): Stat needs a label")
    # The whole screen streams again as it comes.
    assert sum(1 for e in events if e.type == "delta") == 2
