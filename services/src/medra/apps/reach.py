"""Which of the person's apps a caller reaches, and what it may do there: the one rule for every caller and every way in.

Two answers make it, each kept where the person gives it:

- **Reach, per agent.** Each agent reaches all of the person's apps or only the ones chosen for it (`AgentManifest.apps`,
  kept by `AgentBook.apps_of`). Medra reaches all of them by default (`core_agent_apps`); a hired agent reaches the ones
  chosen when it was hired (`hired_agent_apps` when none were). An app the agent does not reach is never read or changed
  by it, whatever else it was granted.
- **Changes, per app.** For an agent that reaches the app, reading it is free, and changing its data (logging, undoing,
  its params, its reminder) is free or asks each time, as the person said in the app's menu (`app_data_changes` until
  they do). Changing the app itself (`change_app`) follows the agent's own grants, since its plan card is where the
  person decides.

An app's own free-form part is not an agent: it reaches its own data only, under its own grants.

`app_permission` is called by every tool that reaches an app (through `ToolEntry.owner`, in `registry.decide_entry`), so
the turn loop, a routine, the bridge and the phone's question cards all get the same answer.
"""

from enum import StrEnum
from typing import Any

from medra.harness.manifest import AppCaller, Permission


class AppAction(StrEnum):
    READ = "read"  # its figures and records
    CHANGE = "change"  # its data: an entry, undo, its params, its reminder
    REBUILD = "rebuild"  # the app itself, through change_app


def reaches(caller: Any, app_id: str) -> bool:
    """Whether [caller] reaches the app at all: an app only itself, an agent the apps chosen for it (None is all)."""
    if isinstance(caller, AppCaller):
        return caller.id == app_id
    chosen = getattr(caller, "apps", None)
    return chosen is None or app_id in chosen


def app_permission(caller: Any, app_id: str, action: AppAction, changes: Permission) -> Permission | None:
    """The permission a call by [caller] on app [app_id] gets for [action], where [changes] is the person's answer for
    changes to that app's data (allow or ask). None means the caller's own grants and autonomy decide (registry.decide_call)."""
    if isinstance(caller, AppCaller) and caller.id == app_id:
        return None
    if not reaches(caller, app_id):
        return Permission.DENY
    if action is AppAction.READ:
        return Permission.ALLOW
    if action is AppAction.CHANGE:
        return Permission.ALLOW if changes is Permission.ALLOW else Permission.ASK
    return None
