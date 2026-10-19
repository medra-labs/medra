"""Tool-call arguments that arrive broken are repaired before the tool runs, in one function every provider uses; what
cannot be repaired reaches the model as an error to retry, and the tool never runs with it."""

import json

import pytest

from medra.harness.loop import run_turn
from medra.harness.manifest import AgentManifest
from medra.providers.arguments import repair_arguments, tool_call
from medra.providers.base import ToolCall
from medra.providers.leaked_calls import parse
from medra.settings import Settings
from medra.harness.manifest import Effect
from medra.tools.registry import ToolEntry, define

# What a model wrote -> what the tool is given. None means it cannot be repaired.
REPAIRS = [
    ('{"name": "Compra", "text": "pan"}', {"name": "Compra", "text": "pan"}),
    ("", {}),
    ("   ", {}),
    (None, {}),
    ('{"name": "Compra", "text": "pan",}', {"name": "Compra", "text": "pan"}),
    ('{"items": [1, 2, 3,], }', {"items": [1, 2, 3]}),
    ("{'name': 'Compra', 'text': 'pan'}", {"name": "Compra", "text": "pan"}),
    ("{'text': 'he said \"hi\"'}", {"text": 'he said "hi"'}),
    ("{'text': 'it\\'s'}", {"text": "it's"}),
    ('```json\n{"name": "Compra"}\n```', {"name": "Compra"}),
    ('```\n{"name": "Compra"}\n```', {"name": "Compra"}),
    ('```json\n{"name": "Compra",}', {"name": "Compra"}),
    ('Here are the arguments: {"name": "Compra"}', {"name": "Compra"}),
    ('{"name": "Compra", "text": "pan y le', {"name": "Compra", "text": "pan y le"}),
    ('{"name": "Compra", "items": ["pan", "leche"', {"name": "Compra", "items": ["pan", "leche"]}),
    ('{"name": "Compra", "text"', {"name": "Compra"}),
    ('{"name": "Compra", "text":', {"name": "Compra"}),
    ('{"name": "Compra",', {"name": "Compra"}),
    ('{"a": {"b": 1', {"a": {"b": 1}}),
    ('{"done": True, "goal": None}', {"done": True, "goal": None}),
    ("{name: 'Compra', every: 3}", {"name": "Compra", "every": 3}),
    ('"{\\"name\\": \\"Compra\\"}"', {"name": "Compra"}),
    ('{"text": "line one\nline two"}', {"text": "line one\nline two"}),
    ('{"text": "a, b}"}', {"text": "a, b}"}),
    # Cannot be read without guessing.
    ("not json at all", None),
    ("[1, 2]", None),
    ("42", None),
    ('{"a": tru', None),
    ('{"a" "b"}', None),
]


@pytest.mark.parametrize(("raw", "expected"), REPAIRS)
def test_broken_arguments_are_repaired_or_refused(raw, expected):
    found = repair_arguments(raw)
    if expected is None:
        assert found.error, raw
    else:
        assert found.error is None, (raw, found.error)
        assert found.value == expected


@pytest.mark.parametrize(("raw", "expected"), REPAIRS)
def test_every_call_a_provider_makes_carries_plain_json_or_says_why_not(raw, expected):
    call = tool_call("c1", "notes_add", raw)
    if expected is None:
        assert call.broken
    else:
        assert call.broken is None
        assert json.loads(call.arguments) == expected


def test_a_call_written_as_text_goes_through_the_same_repair():
    markup = (
        '<｜｜DSML｜｜ calls><｜｜DSML｜｜ invoke name="app_update">'
        '<｜｜DSML｜｜ parameter name="params" string="false">{"every": 60, "what": "Filo",}</｜｜DSML｜｜ parameter>'
        '<｜｜DSML｜｜ parameter name="broken" string="false">{oops</｜｜DSML｜｜ parameter>'
        "</｜｜DSML｜｜ invoke></｜｜DSML｜｜ calls>"
    )
    [call] = parse(markup)
    args = json.loads(call.arguments)
    assert args["params"] == {"every": 60, "what": "Filo"}
    # A value that cannot be read stays text, as before.
    assert args["broken"] == "{oops"


class Provider:
    def __init__(self, *answers):
        self.answers = list(answers)
        self.seen: list[list[dict]] = []

    async def stream(self, messages, *, model, temperature=None, tools=None):
        self.seen.append(list(messages))
        answer = self.answers.pop(0)
        if isinstance(answer, ToolCall):
            yield answer
        else:
            yield answer


@pytest.mark.anyio
async def test_a_call_that_cannot_be_repaired_never_runs_and_the_model_is_told(tmp_path):
    ran: list[dict] = []

    async def note(args):
        ran.append(args)
        return "ok"

    entry: ToolEntry = define("notes_list", "Looking", "List notes.", {}, Effect.READ, note)
    agent = AgentManifest(id="a", name="A", icon="bot", role="", description="", instructions="", model="default", tools=["notes_list"])
    settings = Settings(check_enabled=False)
    provider = Provider(tool_call("c1", "notes_list", "{\"a\" \"b\"}"), "Done.")
    events = [e async for e in run_turn(agent, settings, provider, [], "hola", tools={"notes_list": entry})]
    assert ran == []
    assert events[-1].type == "done" and events[-1].text == "Done."
    second = provider.seen[1]
    assistant = next(m for m in second if m["role"] == "assistant")
    assert assistant["tool_calls"][0]["function"]["arguments"] == "{}"
    told = next(m for m in second if m["role"] == "tool")["content"]
    assert "did not run" in told and "not valid JSON" in told
