"""Where each agent's level in each of the person's apps is kept: `agents_dir/apps/<agent>.json`.

A file holds the levels the person set, by app id, and may hold a level for every other app (`others`); without one,
every other app takes the default for that kind of agent (`core_agent_apps` for Medra, `hired_agent_apps` for a hire),
so a default changed in the settings reaches every app the person has not set. The rule that reads the levels is
apps/reach.py; the agent book sets them on every agent it hands out.

Before levels, a file said which apps an agent reached (`{"apps": null}` for all, or a list) and each app said whether
agents changed its data freely or asked (`Instance.agents`). `migrate` moves that into levels once, keeping what each
agent could do without asking: an app it reached is read and change where the app said "go ahead", and read where it
said ask. Medra keeps the new default (read and change) in apps where the person had not said anything.
"""

import json
from pathlib import Path
from typing import Any

from medra.harness.manifest import AppAccess, AppLevel, Permission
from medra.settings import Settings


class AccessError(Exception):
    """A level that cannot be kept. The message is safe to show."""


class AccessBook:
    def __init__(self, settings: Settings):
        self.settings = settings

    def _file(self, agent_id: str) -> Path:
        return self.settings.agents_dir / "apps" / f"{Path(agent_id).name}.json"

    def default(self, agent_id: str) -> AppLevel:
        """The level of an app the person has not set for this agent: the core agent's or a hire's default."""
        s = self.settings
        return AppLevel(s.core_agent_apps if agent_id == s.core_agent else s.hired_agent_apps)

    def _kept(self, agent_id: str) -> dict[str, Any]:
        try:
            kept = json.loads(self._file(agent_id).read_text())
        except (OSError, ValueError):
            return {}
        return kept if isinstance(kept, dict) else {}

    def of(self, agent_id: str) -> AppAccess:
        """The agent's levels as the person left them, with the default for every app they did not set."""
        kept = self._kept(agent_id)
        levels: dict[str, AppLevel] = {}
        for app, level in (kept.get("levels") or {}).items():
            try:
                levels[str(app)] = AppLevel(level)
            except ValueError:
                continue
        try:
            others = AppLevel(kept["others"]) if kept.get("others") else self.default(agent_id)
        except ValueError:
            others = self.default(agent_id)
        return AppAccess(levels=levels, others=others)

    def _write(self, agent_id: str, levels: dict[str, AppLevel], others: AppLevel | None) -> None:
        file = self._file(agent_id)
        file.parent.mkdir(parents=True, exist_ok=True)
        fresh = file.with_suffix(".tmp")
        # What else the file holds (the choice for every other connection) stays as it is.
        kept = {k: v for k, v in self._kept(agent_id).items() if k not in ("levels", "others", "apps")}
        body = {**kept, "levels": {k: v.value for k, v in levels.items()}, **({"others": others.value} if others is not None else {})}
        fresh.write_text(json.dumps(body, ensure_ascii=False) + "\n")
        fresh.replace(file)

    def set_level(self, agent_id: str, app_id: str, level: str | AppLevel) -> AppAccess:
        """Keeps the agent's level in one app and gives back its levels as they are read again. It fails unless the app
        now shows that level, so the caller reports only what will be used."""
        try:
            wanted = AppLevel(level)
        except ValueError as error:
            raise AccessError("a level is none, read or change") from error
        kept = self._kept(agent_id)
        now = self.of(agent_id)
        self._write(agent_id, {**now.levels, app_id: wanted}, AppLevel(kept["others"]) if kept.get("others") in {a.value for a in AppLevel} else None)
        read = self.of(agent_id)
        if read.level(app_id) is not wanted:
            raise AccessError("the level was saved but the agent does not show it")
        return read

    def unset_level(self, agent_id: str, app_id: str) -> AppAccess:
        """Takes the person's level in one app away, so the app follows [others] again, and gives back the levels as read."""
        kept = self._kept(agent_id)
        levels = {k: v for k, v in self.of(agent_id).levels.items() if k != app_id}
        self._write(agent_id, levels, AppLevel(kept["others"]) if kept.get("others") in {a.value for a in AppLevel} else None)
        read = self.of(agent_id)
        if app_id in read.levels:
            raise AccessError("the level was taken away but the agent still shows it")
        return read

    def set_others(self, agent_id: str, level: str | AppLevel) -> AppAccess:
        """Keeps the agent's level in every app the person did not set one by one, apps made later included."""
        try:
            wanted = AppLevel(level)
        except ValueError as error:
            raise AccessError("a level is none, read or change") from error
        self._write(agent_id, self.of(agent_id).levels, wanted)
        read = self.of(agent_id)
        if read.others is not wanted:
            raise AccessError("the level was saved but the agent does not show it")
        return read

    def other_connections(self, agent_id: str) -> bool:
        """Whether the agent has every connection the person did not give it or take from it one by one: the person's
        choice, or `agent_other_connections`."""
        kept = self._kept(agent_id).get("connections_others")
        return kept if isinstance(kept, bool) else self.settings.agent_other_connections

    def set_other_connections(self, agent_id: str, on: bool) -> bool:
        kept = self._kept(agent_id)
        file = self._file(agent_id)
        file.parent.mkdir(parents=True, exist_ok=True)
        fresh = file.with_suffix(".tmp")
        fresh.write_text(json.dumps({**kept, "connections_others": on}, ensure_ascii=False) + "\n")
        fresh.replace(file)
        if self.other_connections(agent_id) is not on:
            raise AccessError("the choice was saved but the agent does not show it")
        return on

    def tool_choices(self, agent_id: str) -> dict[str, Permission]:
        """The person's Siempre, Preguntar or Nunca for single tools of this agent, by tool name (a phone action answered
        "Siempre" or "Nunca" on its first question, or set on the agent's page). They come before the agent's own grants."""
        kept = self._kept(agent_id).get("tools")
        out: dict[str, Permission] = {}
        for tool, permission in (kept.items() if isinstance(kept, dict) else []):
            try:
                out[str(tool)] = Permission(permission)
            except ValueError:
                continue
        return out

    def set_tool(self, agent_id: str, tool: str, permission: str | Permission | None) -> dict[str, Permission]:
        """Keeps the person's choice for one tool of this agent (None gives it back to the agent's grants and autonomy) and
        gives back every choice as read again. It fails unless the choice now reads as kept."""
        try:
            wanted = Permission(permission) if permission is not None else None
        except ValueError as error:
            raise AccessError("a choice is allow, ask or deny") from error
        kept = self._kept(agent_id)
        tools = {k: v.value for k, v in self.tool_choices(agent_id).items() if k != tool}
        if wanted is not None:
            tools[tool] = wanted.value
        file = self._file(agent_id)
        file.parent.mkdir(parents=True, exist_ok=True)
        fresh = file.with_suffix(".tmp")
        fresh.write_text(json.dumps({**kept, "tools": tools}, ensure_ascii=False) + "\n")
        fresh.replace(file)
        read = self.tool_choices(agent_id)
        if read.get(tool) is not wanted:
            raise AccessError("the choice was saved but the agent does not show it")
        return read

    def set_all(self, agent_id: str, levels: dict[str, AppLevel], others: AppLevel | None = None) -> AppAccess:
        """Sets every level at once (a hire's apps), others following the default when None."""
        self._write(agent_id, dict(levels), others)
        return self.of(agent_id)

    def forget(self, agent_id: str) -> None:
        self._file(agent_id).unlink(missing_ok=True)

    def migrate(self, agents: list[str], apps: Any) -> bool:
        """Moves reach and the apps' answers for changes from before levels into levels, once. [agents] are the ids of
        the person's agents, the core one first; [apps] is the app book. True when anything was moved."""
        legacy: dict[str, Permission] = apps.legacy_changes()
        old: dict[str, list[str] | None] = {}
        for agent_id in agents:
            kept = self._kept(agent_id)
            if "apps" in kept and "levels" not in kept:
                value = kept["apps"]
                old[agent_id] = None if value is None else [str(a) for a in value] if isinstance(value, list) else []
        if not legacy and not old:
            return False
        every = apps.ids()
        core = self.settings.core_agent
        for agent_id in agents:
            is_core = agent_id == core
            if agent_id in old:
                reach = old[agent_id]
            elif not legacy:
                continue
            else:
                reach = None if is_core else []  # the defaults from before: Medra reached every app, a hire none
            levels: dict[str, AppLevel] = {}
            for app in every:
                said = legacy.get(app)
                if reach is not None and app not in reach:
                    level = AppLevel.NONE
                elif said is Permission.ALLOW:
                    level = AppLevel.CHANGE
                elif said is not None:
                    level = AppLevel.READ
                else:
                    level = None if is_core else AppLevel.READ  # Medra takes the new default where the person said nothing
                if level is not None and (agent_id in old or level is not self.default(agent_id)):
                    levels[app] = level
            # An agent that reached only chosen apps keeps not seeing new ones; a hire that reached all reads new ones.
            others = None if agent_id not in old else AppLevel.NONE if reach is not None else (None if is_core else AppLevel.READ)
            if agent_id in old or levels:
                self._write(agent_id, levels, others)
        apps.forget_legacy_changes()
        return True
