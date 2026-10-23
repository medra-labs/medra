import json
from pathlib import Path

import pytest
from mcp.types import Tool, ToolAnnotations
from pydantic import ValidationError

from medra.harness.manifest import (
    META_KEY,
    AgentManifest,
    Autonomy,
    Effect,
    Grant,
    Permission,
    agent_card,
    decide,
    effect_of,
)

CONTRACT = Path(__file__).parents[2] / "packages/contract/schema/scenario.schema.json"


def tool(name: str, effect: Effect | None = None, **extra) -> Tool:
    meta = {META_KEY: {"runs": "backend", "effect": effect.value}} if effect else None
    return Tool(name=name, input_schema={"type": "object"}, meta=meta, **extra)


def agent(**kw) -> AgentManifest:
    base = dict(id="general", name="Medra", icon="sparkles", description="General agent", tools=["notes.read", "notes.write", "web.search"])
    return AgentManifest(**{**base, **kw})


def test_autonomy_decides_by_what_the_call_does():
    a = agent()
    assert decide(a, tool("notes.read", Effect.READ)) is Permission.ALLOW
    assert decide(a, tool("notes.write", Effect.WRITE)) is Permission.ASK
    assert decide(a, tool("web.search", Effect.EXTERNAL)) is Permission.ASK


def test_an_agent_has_no_tool_outside_its_list():
    assert decide(agent(), tool("calendar.delete", Effect.READ)) is Permission.DENY


def test_a_grant_beats_autonomy_in_both_directions():
    a = agent(grants=[Grant(tool="notes.write", permission=Permission.ALLOW), Grant(tool="notes.read", permission=Permission.DENY)])
    assert decide(a, tool("notes.write", Effect.WRITE)) is Permission.ALLOW
    assert decide(a, tool("notes.read", Effect.READ)) is Permission.DENY


def test_the_autonomy_defaults_are_settings():
    a = agent(autonomy=Autonomy(write=Permission.ALLOW))
    assert decide(a, tool("notes.write", Effect.WRITE)) is Permission.ALLOW


def test_a_tool_that_claims_to_be_read_only_is_not_believed():
    claimed = tool("web.search", annotations=ToolAnnotations(read_only_hint=True))
    assert effect_of(claimed) is Effect.EXTERNAL
    assert decide(agent(), claimed) is Permission.ASK


def test_a_tool_comes_in_from_mcp_json_as_is():
    wire = {"name": "get_weather", "description": "Weather", "inputSchema": {"type": "object"}, "_meta": {META_KEY: {"runs": "phone", "effect": "read"}}}
    t = Tool.model_validate(wire)
    assert t.input_schema == {"type": "object"}
    assert effect_of(t) is Effect.READ


def test_an_unknown_field_is_rejected():
    with pytest.raises(ValidationError):
        AgentManifest(id="x", name="x", icon="bot", description="x", colour="red")


def test_every_icon_the_agents_use_is_a_contract_icon():
    from medra.apps.icons import canonical

    assert json.loads(CONTRACT.read_text())["properties"]["icon"]["type"] == "string"  # any Lucide icon
    assert canonical(agent().icon) is not None


def test_the_agent_is_an_a2a_card():
    card = agent_card(agent(), "http://localhost:8000")
    assert card.name == "Medra" and card.capabilities.streaming
