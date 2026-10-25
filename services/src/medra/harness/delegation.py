"""Agents working together: an agent hands a task to another of the person's agents, as Claude Code hands work to a sub-agent.

`delegate(agent, task)` is a tool. The agent it names works on the task as itself, with its own model, tools, grants,
autonomy and memory (the line it last said), in a run of its own inside the calling turn (harness/runs.py, Scope.child):
its steps and questions go into the conversation's log with `parent` set, between a `work_start` that says who it is, with the short title the caller gave the task for the person to read, and
a `work_end` with how it went and its first line, so the phone shows its block nested under the call, with its avatar
and name. Its answer goes back to the calling agent, who answers the person.

Whether a hand-off may happen is one rule over every kind of target (`refusal`): an agent that is not the person's, a
sub-agent, a paused one, the caller itself, one already working further up (a loop) and a hand-off past
`delegation.max_depth` are each refused in words the calling agent can act on.
"""

import asyncio
import contextvars
import json
import logging
from collections.abc import Callable
from typing import Any

from medra.harness.agents import AgentBook, first_line
from medra.harness.asking import SPEAKER
from medra.harness.loop import run_turn
from medra.harness.manifest import AgentManifest, AgentState, Effect
from medra.harness.runs import CURRENT, Scope
from medra.providers.base import ModelProvider
from medra.settings import Settings
from medra.tools.registry import CALLING, Said, ToolEntry, Told, define

log = logging.getLogger("medra")

# The models an agent runs on, as its role says (roles.py): its own route, so a handed task keeps the agent's model choice and fallback.
RouteOf = Callable[[AgentManifest], ModelProvider]

TOOL = "delegate"

# The agents working on the current hand-off, outermost first. Empty for the agent the person talks to.
CHAIN: contextvars.ContextVar[tuple[str, ...]] = contextvars.ContextVar("medra_delegation", default=())


def team(book: AgentBook, agent_id: str) -> list[AgentManifest]:
    """The agents [agent_id] could hand a task to now: the person's own, active, not itself."""
    out = []
    for row in book.listing():
        if not row["hired"] or row["id"] == agent_id:
            continue
        found = book.get(str(row["id"]))
        if found is not None and found.state is not AgentState.PAUSED:
            out.append(found)
    return out


def team_names(agents: list[AgentManifest]) -> str:
    return "; ".join(f"{a.name} ({a.id}): {a.role}" for a in agents) or "none"


def with_team(agent: AgentManifest, book: AgentBook, settings: Settings) -> AgentManifest:
    """The agent as it works in a turn: when it has the delegate tool and there are others to ask, its instructions end with
    who they are and a light word on when to hand them a task. Every turn goes through here, whoever starts it."""
    if TOOL not in agent.tools or not settings.delegation.enabled:
        return agent
    others = [a for a in team(book, agent.id) if a.id not in CHAIN.get()]
    if not others:
        return agent
    told = settings.delegation.team.format(agents=team_names(others))
    return agent.model_copy(update={"instructions": (agent.instructions.strip() + "\n\n" + told).strip()})


def find(book: AgentBook, target: str) -> AgentManifest | None:
    """The person's agent [target] names, by id or by name, paused or not. None when they have no such agent."""
    wanted = target.strip().lower()
    found = book.get(wanted)
    if found is not None:
        return found
    row = next((r for r in book.listing() if r["hired"] and str(r["name"]).lower() == wanted), None)
    return book.get(str(row["id"])) if row else None


def sub_agents() -> set[str]:
    """The ids of the sub-agents that only work for other agents and are never the person's (the app maker, the titler)."""
    from medra.harness.agents import TEMPLATES

    return {p.stem for p in (TEMPLATES / "sub").glob("*.json")}


def refusal(settings: Settings, book: AgentBook, caller: AgentManifest, target: str, chain: tuple[str, ...]) -> str | None:
    """Why [caller] may not hand a task to [target] now, in words for the caller; None when it may. [chain] is the agents
    already working on this hand-off, outermost first (the caller last). One rule for every kind of target."""
    words = settings.delegation.refused
    path = chain or (caller.id,)
    if not settings.delegation.enabled:
        return words["off"]
    agent = find(book, target)
    if agent is None:
        wanted = target.strip().lower()
        kind = "sub" if wanted in sub_agents() else "not_hired" if wanted in book.templates else "unknown"
        return words[kind].format(target=target, agents=team_names(team(book, caller.id)))
    if agent.id == caller.id:
        return words["self"].format(name=agent.name)
    if agent.state is AgentState.PAUSED:
        return words["paused"].format(name=agent.name)
    if agent.id in path:
        return words["loop"].format(name=agent.name)
    if len(path) > settings.delegation.max_depth:
        return words["deep"].format(depth=settings.delegation.max_depth)
    return None


async def hand_over(
    settings: Settings,
    book: AgentBook,
    tools: dict[str, ToolEntry],
    route_of: RouteOf,
    caller: AgentManifest,
    target: AgentManifest,
    task: str,
    language: str | None,
    title: str = "",
) -> str:
    """[target] works on [task] for [caller], as a run nested in the calling one when there is one. Returns what the caller
    is told: the answer, or why there is none. Never raises for a hand-off that fails."""
    words = settings.delegation
    scope = CURRENT.get()
    child = scope.child() if scope is not None else None
    approvals = scope.runs.approvals if scope is not None else None
    chain = (CHAIN.get() or (caller.id,)) + (target.id,)
    if child is not None:
        await child.emit("work_start", json.dumps({"agent": target.id, "name": target.name, "icon": target.icon, "by": caller.id, "title": title or first_line(task, words.title_chars), "task": first_line(task, settings.report_max_chars)}, ensure_ascii=False))
    limited = settings.model_copy(
        update={"max_tool_rounds": words.max_steps, "approval_seconds": settings.run_approval_seconds if scope is not None else settings.approval_seconds}
    )
    message = words.task.format(caller=caller.name, task=task)
    answer = ""
    why = ""
    # The agent's own steps nest under its block; an agent it hands a task to nests under it in turn.
    tokens = [CHAIN.set(chain)]
    if child is not None:
        tokens.append(CURRENT.set(Scope(scope.runs, scope.conversation, child.id)))
        tokens.append(SPEAKER.set(child))
    agent = with_team(target, book, settings)
    book.started(target.id)
    try:
        provider = route_of(agent)
        async with asyncio.timeout(words.timeout_seconds):
            async for event in run_turn(agent, limited, provider, [], message, None, language, tools, approvals):
                if event.type == "done":
                    answer = event.text.strip()
                elif event.type in ("status", "ask", "answered", "app", "card", "offer", "steer_read") and child is not None:
                    await child.emit(event.type, event.text)
    except TimeoutError:
        why = f"it ran out of time ({words.timeout_seconds:.0f} s)"
    except Exception:  # a hand-off that fails says so to the caller; the cause stays in the log
        log.exception("a hand-off to %s failed", target.id)
        why = "it failed on the server"
    finally:
        book.finished(target.id)
        for var, token in zip((CHAIN, CURRENT, SPEAKER), tokens):
            var.reset(token)
    if answer:
        book.remember(target.id, answer)
    if child is not None:
        await child.emit("work_end", json.dumps({"agent": target.id, "ok": bool(answer), "said": first_line(answer, settings.report_max_chars)}, ensure_ascii=False))
    if not answer:
        return words.no_answer.format(name=target.name, why=why or "it gave no answer")
    return Told(words.result.format(name=target.name, answer=answer))


def delegation_tools(settings: Settings, book: AgentBook, tools: dict[str, ToolEntry], route_of: RouteOf) -> list[ToolEntry]:
    """delegate: what an agent calls to hand a task to another of the person's agents. [tools] is the whole registry, which
    the other agent's own list picks from; it may include this tool, so agents can ask each other in turn."""

    async def run(args: dict[str, Any]) -> str:
        calling = CALLING.get()
        if calling is None:
            return "Handing a task on works only inside an agent's turn."
        caller = calling.agent
        target = str(args.get("agent", ""))
        chain = CHAIN.get()
        why = refusal(settings, book, caller, target, chain)
        if why is not None:
            return why
        agent = find(book, target)
        if agent is None:  # refusal has checked it; kept for a type checker
            return settings.delegation.refused["unknown"].format(target=target, agents="none")
        task = " ".join(str(args.get("task", "")).split())[: settings.delegation.task_chars]
        title = first_line(" ".join(str(args.get("title") or "").split()), settings.delegation.title_chars)
        # The helper speaks in the person's conversation, so its lines ("Pensando") are in that conversation's language; the
        # language the model wrote is only a fallback.
        return await hand_over(settings, book, tools, route_of, caller, agent, task, calling.language or args.get("language"), title)

    def describe(args: dict[str, Any], language: str | None = None) -> Said:
        target = str(args.get("agent", ""))
        agent = find(book, target)
        return Said("delegate", {"agent": agent.name if agent else target}, [" ".join(str(args.get("task", "")).split())])

    return [
        define(
            TOOL,
            {"en": "Asking another agent", "es": "Pidiendo ayuda a otro agente"},
            "Hand a task to another of the person's agents, who does it with its own tools and memory and returns its answer to you. "
            "Give it everything it needs in the task: it does not see this conversation. Then answer the person with what it returns.",
            {
                "agent": {"type": "string", "maxLength": 64, "description": "The agent's id or name."},
                "title": {"type": "string", "minLength": 2, "maxLength": settings.delegation.title_chars, "description": settings.delegation.title},
                "task": {"type": "string", "minLength": 3, "maxLength": settings.delegation.task_chars, "description": "The task, with what the person said that it needs."},
                "language": {"type": "string", "maxLength": 8, "description": "The person's language as a code, such as es."},
            },
            Effect.READ,
            run,
            ["agent", "title", "task"],
            describe=describe,
        )
    ]
