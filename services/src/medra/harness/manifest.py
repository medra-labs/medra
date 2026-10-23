"""What an agent is, and what it may do; and what an app may do, by the same rules.

Tools are MCP tools and the agent's public face is an A2A Agent Card, so the standards carry what they already
define. This module holds the thin layer that has no standard: which model an agent uses, which tools it has,
and the permission each call needs. A tool's own annotations are untrusted (the MCP specification says so), so
they never loosen a permission here. Everything that a person could want to change is a field with a default.
"""

from collections.abc import Collection
from datetime import date
from enum import StrEnum
from typing import Any, Protocol

from a2a.types import AgentCapabilities, AgentCard, AgentInterface
from mcp.types import Tool
from pydantic import BaseModel, ConfigDict, Field

META_KEY = "dev.medra"


class Effect(StrEnum):
    """What a call does to the world. Reading changes nothing, writing changes the person's data, external reaches out."""

    READ = "read"
    WRITE = "write"
    EXTERNAL = "external"


class Runs(StrEnum):
    BACKEND = "backend"
    PHONE = "phone"


class Permission(StrEnum):
    ALLOW = "allow"
    ASK = "ask"
    DENY = "deny"


class Status(StrEnum):
    WORKING = "working"
    PAUSED = "paused"
    IDLE = "idle"


class AgentState(StrEnum):
    ACTIVE = "active"
    PAUSED = "paused"


class Strict(BaseModel):
    model_config = ConfigDict(extra="forbid")


class ToolMeta(Strict):
    """What Medra knows about a tool that MCP does not say. It travels in the tool's `_meta` under [META_KEY]."""

    runs: Runs
    effect: Effect
    connections: list[str] = Field(default_factory=list, description="Connections the tool reads or acts through.")
    undoable: bool = False
    origin: str = Field(default="builtin", alias="source", description="Where the tool comes from: builtin for the ones this backend ships, network for a host an app reaches. mcp:<name> for a connector's, which joins the same registry under the same grants.")
    choice: Permission | None = Field(
        default=None,
        description="The person's word for this one tool, for every agent (a connector's Always, Ask or Never). Never wins over everything; Always and Ask come before the agent's grants and autonomy. A connector's tool new to Medra carries Ask until the person answers it once.",
    )


class Autonomy(Strict):
    """The permission a call gets when the agent has no grant for that tool, by what the call does."""

    read: Permission = Permission.ALLOW
    write: Permission = Permission.ASK
    external: Permission = Permission.ASK

    def for_effect(self, effect: Effect) -> Permission:
        return getattr(self, effect.value)


class Grant(Strict):
    tool: str
    permission: Permission


class AppLevel(StrEnum):
    """What an agent may do in one of the person's apps without asking: nothing (it does not see the app), read its
    figures and records, or read and change its data. Ordered: each level holds the ones before it."""

    NONE = "none"
    READ = "read"
    CHANGE = "change"

    @property
    def rank(self) -> int:
        return list(AppLevel).index(self)


class AppAccess(Strict):
    """An agent's level in each of the person's apps: the ones the person set ([levels], by app id), and [others] for
    every other app, including apps made later."""

    levels: dict[str, AppLevel] = Field(default_factory=dict)
    others: AppLevel = AppLevel.NONE

    def level(self, app_id: str) -> AppLevel:
        return self.levels.get(app_id, self.others)


def given(key: str, on: Collection[str], off: Collection[str], others: bool) -> bool:
    """The one rule for what is given to an agent one by one with a choice for the rest, for every kind that works that
    way (a skill, a connection): one the person gave is had, one they took away is not, and any other follows [others]."""
    if key in on:
        return True
    if key in off:
        return False
    return others


class AgentManifest(Strict):
    id: str = Field(min_length=1)
    name: str = Field(min_length=1)
    icon: str = Field(description="One of the contract's icons: what the agent does, as a picture.")
    role: str = Field(default="Agent", description="What it is, in a few words, as the conversation's header shows it.")
    roles: dict[str, str] = Field(default_factory=dict, description="The role in other languages, by language code (es). One that is missing is said as `role`.")
    description: str
    instructions: str = Field(default="", description="What the agent is told about its job, added after the screen language.")
    version: str = "0.1.0"
    model: str = Field(default="default", description="A name from the model settings, never a vendor's model id.")
    tools: list[str] = Field(default_factory=list, description="Names of the tools the agent has. It has no others.")
    skills: list[str] = Field(default_factory=list)
    autonomy: Autonomy = Field(default_factory=Autonomy)
    grants: list[Grant] = Field(default_factory=list)
    access: AppAccess | None = Field(default=None, description="The agent's level in each of the person's apps (apps/reach.py). Kept apart by the agent book (apps/access.py), which sets it on every agent it hands out; None for an agent that is not the person's (a sub-agent), whose own grants decide.")
    routines: list[dict[str, Any]] = Field(default_factory=list, description="Routines it comes with when it is hired, each as POST /agents/{id}/routines takes it (name, prompt, schedule). The person can change or delete them like any other.")
    status: Status = Status.IDLE
    # Set when the person hires the agent: it works until `ends`, and pausing keeps everything it made.
    state: AgentState = AgentState.ACTIVE
    ends: date | None = None


class Caller(Protocol):
    """Whoever calls a tool: an agent, or an app made by one. Both have a list of tools, the person's grants and an autonomy."""

    tools: list[str]
    grants: list[Grant]
    autonomy: Autonomy


class AppCaller(Strict):
    """An app as a caller of tools. Its tools are the ones its screen declares, plus its own data, which is granted to it;
    everything else asks the person first unless they granted it. Grants are kept with the app, per tool."""

    id: str
    tools: list[str] = Field(default_factory=list)
    grants: list[Grant] = Field(default_factory=list)
    autonomy: Autonomy = Field(default_factory=lambda: Autonomy(read=Permission.ASK, write=Permission.ASK, external=Permission.ASK))


NETWORK = "network:"


def network_tool(host: str) -> Tool:
    """The direct connection to one https host, as a tool: what the person grants when an app wants to reach it."""
    meta = {"runs": Runs.PHONE.value, "effect": Effect.EXTERNAL.value, "connections": [host], "undoable": False, "source": "network"}
    return Tool(name=NETWORK + host, title=host, description=f"Connect to https://{host}", input_schema={"type": "object"}, meta={META_KEY: meta})


def tool_meta(tool: Tool) -> ToolMeta | None:
    raw = (tool.meta or {}).get(META_KEY)
    return ToolMeta.model_validate(raw) if raw is not None else None


def effect_of(tool: Tool) -> Effect:
    """A tool that does not say what it does is treated as reaching out: its annotations are not trusted to say otherwise."""
    meta = tool_meta(tool)
    return meta.effect if meta else Effect.EXTERNAL


def decide(agent: Caller, tool: Tool) -> Permission:
    """The permission a call by [agent] (or an app) to [tool] needs. A caller has no tool outside its list, and a grant beats autonomy."""
    return decide_call(agent, tool)


def decide_call(caller: Caller, tool: Tool, key: str | None = None) -> Permission:
    """The one rule for the permission a call needs. The caller must have the tool, or its scope ([key], such as
    network:<host>, app:<id> or mcp:<connector>). Then the person's choice for the tool itself (`ToolMeta.choice`, a
    connector's Always, Ask or Never): Never always wins, a grant that denies still denies, and Always or Ask come before
    the caller's other grants. Then a grant for the scope, then one for the tool, then the caller's autonomy for what
    the call does."""
    if tool.name not in caller.tools and (key is None or key not in caller.tools):
        return Permission.DENY
    wanted = [w for w in (key, tool.name) if w is not None]
    meta = tool_meta(tool)
    choice = meta.choice if meta else None
    if choice is not None:
        if choice is Permission.DENY or any(g.tool in wanted and g.permission is Permission.DENY for g in caller.grants):
            return Permission.DENY
        return choice
    for name in wanted:
        for grant in caller.grants:
            if grant.tool == name:
                return grant.permission
    return caller.autonomy.for_effect(effect_of(tool))


def agent_card(agent: AgentManifest, url: str) -> AgentCard:
    """The agent as an A2A Agent Card, so other agents can find it. Skills are added once they are described."""
    return AgentCard(
        name=agent.name,
        description=agent.description,
        version=agent.version,
        supported_interfaces=[AgentInterface(url=url, protocol_binding="JSONRPC", protocol_version="1.0")],
        capabilities=AgentCapabilities(streaming=True),
        default_input_modes=["text/plain"],
        default_output_modes=["text/plain"],
    )
