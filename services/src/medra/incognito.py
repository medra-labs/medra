"""Incognito conversations (docs/DECISIONS.md, "Incognito conversations"): a conversation that keeps nothing.

A conversation is incognito from its first turn, and stays so: its folder holds an `incognito` mark. Every turn of it goes
through [with_incognito], so its agent has none of the tools that write what Medra keeps about the person
(every tool of the registry that writes, `tools_out`) and is told the conversation keeps nothing. While its turn runs, [INCOGNITO] is set, so reading a
note does not mark which agent read it. The server leaves no last words on the agent's card, wakes no routine when it
ends, gives it no title and never lists it. The phone deletes it when it closes it ([forget]); one the phone could not
delete is deleted at the next start ([sweep]).
"""

import logging
import shutil
from pathlib import Path

from medra.harness.manifest import AgentManifest, Effect, effect_of, tool_meta
from medra.harness.manifest import Runs as ToolRuns
from medra.harness.runs import ID, Runs
from medra.settings import Settings
from medra.tools.registry import INCOGNITO, ToolEntry

__all__ = ["INCOGNITO", "MARK", "forget", "is_incognito", "keeps", "mark_incognito", "sweep", "tools_out", "with_incognito"]

log = logging.getLogger("medra")

MARK = "incognito"


def is_incognito(folder: Path, conversation: str | None) -> bool:
    return bool(conversation) and ID.match(conversation or "") is not None and (folder / str(conversation) / MARK).exists()


def mark_incognito(folder: Path, conversation: str) -> None:
    where = folder / conversation
    where.mkdir(parents=True, exist_ok=True)
    (where / MARK).touch()


def keeps(entry: ToolEntry) -> bool:
    """Whether a call to [entry] writes something Medra keeps: a tool of Medra's own, run on the server, that writes (a
    note, a skill, an app's data, an app, a routine, a notice). A connector's tools change things elsewhere and a phone
    action happens on the phone, so neither counts."""
    meta = tool_meta(entry.tool)
    return meta is not None and effect_of(entry.tool) is Effect.WRITE and meta.runs is ToolRuns.BACKEND and meta.origin == "builtin"


def tools_out(settings: Settings, tools: dict[str, ToolEntry]) -> set[str]:
    """The one rule for what an agent does not get in an incognito conversation: every tool of the registry that keeps
    something, the ones `incognito.tools_out` adds, but the ones `incognito.tools_in` keeps."""
    return ({name for name, entry in tools.items() if keeps(entry)} | set(settings.incognito.tools_out)) - set(settings.incognito.tools_in)


def with_incognito(agent: AgentManifest, settings: Settings, tools: dict[str, ToolEntry]) -> AgentManifest:
    """[agent] as it works in an incognito conversation: without the tools that write what Medra keeps, and told so."""
    out = tools_out(settings, tools)
    told = settings.incognito.instruction.strip()
    return agent.model_copy(update={"tools": [t for t in agent.tools if t not in out], "instructions": (agent.instructions.strip() + "\n\n" + told).strip()})


def forget(runs: Runs, conversation: str) -> bool:
    """Deletes an incognito conversation's folder and what the server holds of it in memory. False when it is not one."""
    if not is_incognito(runs.folder, conversation):
        return False
    runs._logs.pop(conversation, None)
    shutil.rmtree(runs.folder / conversation, ignore_errors=True)
    return True


def sweep(runs: Runs) -> list[str]:
    """Deletes every incognito conversation left on disk, as at a start, when nothing of them runs."""
    gone = []
    for mark in sorted(runs.folder.glob(f"*/{MARK}")) if runs.folder.exists() else []:
        conversation = mark.parent.name
        if ID.match(conversation) and runs.running(conversation) is None and forget(runs, conversation):
            gone.append(conversation)
    return gone
