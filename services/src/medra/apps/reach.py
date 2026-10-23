"""What a caller may do in one of the person's apps without asking: the one rule for every caller and every way in.

Each of the person's agents has a level in each app (`AgentManifest.access`, kept by apps/access.py): nothing (it does
not see the app), read (its figures and records), or read and change (its data: an entry, undo, its params, its
reminder). With the level a call needs, the agent acts without asking, since it acts because the person asked or gave it
the task. Without it, the call asks the person with the normal question card, which also offers to keep the answer for
that app ("always in Agua", which raises the agent's level there). Medra has read and change on every app by default
(`core_agent_apps`); a hire has the apps given when it was hired and asks for the rest (`hired_agent_apps`).

Changing the app itself (`change_app`) is not decided here: its plan card is where the person sees what will be built,
so the agent's own grants decide it. An app's own free-form part is not an agent: it reaches its own data under its own
grants, and reads another app's data only when it declares that app and the person allowed the pair. An agent that is not the person's (a sub-agent, with no access set) follows its own grants too.

`app_permission` is called by every tool that reaches an app (through `ToolEntry.owner`, in `registry.decide_entry`), so
the turn loop, a routine, the bridge and the phone's question cards all get the same answer.
"""

from enum import StrEnum
from typing import Any

from medra.harness.manifest import AppAccess, AppCaller, AppLevel, Permission

READS = "app:"  # `app:<id>` among an app's tools: its parts read that other app's data


class AppAction(StrEnum):
    READ = "read"  # its figures and records
    CHANGE = "change"  # its data: an entry, undo, its params, its reminder
    REBUILD = "rebuild"  # the app itself, through change_app


# The level each action needs; the app itself needs none here (its plan card decides).
NEEDS: dict[AppAction, AppLevel | None] = {AppAction.READ: AppLevel.READ, AppAction.CHANGE: AppLevel.CHANGE, AppAction.REBUILD: None}


def access_of(caller: Any) -> AppAccess | None:
    access = getattr(caller, "access", None)
    return access if isinstance(access, AppAccess) else None


def level_of(caller: Any, app_id: str) -> AppLevel | None:
    """[caller]'s level in the app: an app has every level in itself and none in another; an agent has the one the person
    set. None for a caller whose own grants decide (an agent with no access set)."""
    if isinstance(caller, AppCaller):
        return AppLevel.CHANGE if caller.id == app_id else AppLevel.NONE
    access = access_of(caller)
    return access.level(app_id) if access is not None else None


def sees(caller: Any, app_id: str) -> bool:
    """Whether [caller] is told about the app on its own (its figures in context): any level above nothing."""
    level = level_of(caller, app_id)
    return level is None or level is not AppLevel.NONE


def app_permission(caller: Any, app_id: str, action: AppAction) -> Permission | None:
    """The permission a call by [caller] on app [app_id] gets for [action]: allow with the level it needs, ask without
    it. An app reaches its own data under its own grants; another app's data it only reads, only when its parts declare
    that app (`app:<id>` among its tools), and then the person's answer for that pair decides (asked until they say).
    It never changes another app's data or rebuilds one. None means the caller's own grants and autonomy decide
    (registry.decide_call)."""
    if isinstance(caller, AppCaller):
        if caller.id == app_id:
            return None
        return None if action is AppAction.READ and READS + app_id in caller.tools else Permission.DENY
    needed = NEEDS[action]
    level = level_of(caller, app_id)
    if needed is None or level is None:
        return None
    return Permission.ALLOW if level.rank >= needed.rank else Permission.ASK


def raised(access: AppAccess, app_id: str, action: AppAction) -> AppAccess:
    """[access] after the person said "always" to [action] in the app: its level there is at least what the action needs."""
    needed = NEEDS[action]
    if needed is None or access.level(app_id).rank >= needed.rank:
        return access
    return access.model_copy(update={"levels": {**access.levels, app_id: needed}})
