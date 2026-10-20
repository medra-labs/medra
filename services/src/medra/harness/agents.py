"""The agents a person has: the one that is always there, the ones they hired, and the ones that could be hired.

Templates ship with the backend (`services/agents`). Hiring copies one into the person's own folder with an end date,
so what the person changes about a hire never touches the template. Pausing keeps everything; letting go removes the hire.

Which of the person's apps each agent reaches is kept apart, in `agents_dir/apps/<id>.json`, for the agent that is always
there as for a hire, and set on every agent this book hands out (`AgentManifest.apps`; the rule is apps/reach.py).
"""

import json
import re
from datetime import date, timedelta
from pathlib import Path

from medra.harness.manifest import AgentManifest, AgentState, Effect, Runs, tool_meta
from medra.settings import Settings
from medra.tools.registry import ToolEntry, language_code

TEMPLATES = Path(__file__).parents[3] / "agents"


class AgentError(Exception):
    """Something the person asked of an agent that cannot be done. The message is safe to show."""


def load_templates(folder: Path = TEMPLATES) -> dict[str, AgentManifest]:
    found = [AgentManifest.model_validate_json(f.read_text()) for f in sorted(folder.glob("*.json"))]
    return {a.id: a for a in found}


def first_line(reply: str, max_chars: int) -> str:
    """The first line of what an agent said in words, without the screen it drew, cut to [max_chars]. Empty when it said none."""
    words = re.sub(r"```.*?(```|$)", "", reply, flags=re.S)
    line = next((ln.strip().strip("\"“”") for ln in words.splitlines() if ln.strip() and not re.match(r"\w+ = ", ln.strip())), "")
    return line[: max_chars - 1].rstrip() + "…" if len(line) > max_chars else line


class AgentBook:
    def __init__(self, settings: Settings, templates: dict[str, AgentManifest] | None = None, today: date | None = None, tools: dict[str, ToolEntry] | None = None):
        self.settings = settings
        self.tools = tools or {}
        self._working: dict[str, int] = {}
        self.templates = load_templates() if templates is None else templates
        self.today = today

    def _today(self) -> date:
        return self.today or date.today()

    def _file(self, agent_id: str) -> Path:
        return self.settings.agents_dir / f"{Path(agent_id).name}.json"

    def _hired(self) -> dict[str, AgentManifest]:
        folder = self.settings.agents_dir
        found = [AgentManifest.model_validate_json(f.read_text()) for f in sorted(folder.glob("*.json"))] if folder.exists() else []
        return {a.id: a for a in found}

    def _apps_file(self, agent_id: str) -> Path:
        return self.settings.agents_dir / "apps" / f"{Path(agent_id).name}.json"

    def apps_of(self, agent_id: str) -> list[str] | None:
        """The ids of the apps the agent reaches, or None for all of them: the person's choice, or else the default for
        the core agent (core_agent_apps) or a hire (hired_agent_apps)."""
        try:
            kept = json.loads(self._apps_file(agent_id).read_text())
        except (OSError, ValueError):
            kept = None
        if isinstance(kept, dict) and "apps" in kept and (kept["apps"] is None or isinstance(kept["apps"], list)):
            return None if kept["apps"] is None else [str(a) for a in kept["apps"]]
        default = self.settings.core_agent_apps if self.is_core(agent_id) else self.settings.hired_agent_apps
        return None if default == "all" else []

    def set_apps(self, agent_id: str, apps: list[str] | None) -> AgentManifest:
        """Keeps which apps the agent reaches ([apps], or None for all) and returns the agent as it is read back."""
        if self.get(agent_id) is None:
            raise AgentError("that agent is not yours")
        file = self._apps_file(agent_id)
        file.parent.mkdir(parents=True, exist_ok=True)
        fresh = file.with_suffix(".tmp")
        fresh.write_text(json.dumps({"apps": None if apps is None else list(dict.fromkeys(apps))}, ensure_ascii=False) + "\n")
        fresh.replace(file)
        agent = self.get(agent_id)
        assert agent is not None
        return agent

    def _reaching(self, agent: AgentManifest) -> AgentManifest:
        return agent.model_copy(update={"apps": self.apps_of(agent.id)})

    def is_core(self, agent_id: str) -> bool:
        return agent_id == self.settings.core_agent

    def ended(self, agent: AgentManifest) -> bool:
        return agent.ends is not None and agent.ends < self._today()

    def get(self, agent_id: str) -> AgentManifest | None:
        """An agent the person can talk to now, or None when it was never hired, ended or is gone."""
        if self.is_core(agent_id):
            core = self.templates.get(agent_id)
            return self._reaching(core) if core else None
        hired = self._hired().get(agent_id)
        return self._reaching(hired) if hired and not self.ended(hired) else None

    def role(self, agent: AgentManifest, language: str | None = None) -> str:
        """What the agent is, in [language] when its manifest says it there. A hire keeps a copy of the manifest from the
        day it was hired, so the template's words stand in for a copy made before roles had languages."""
        code = language_code(language)
        template = self.templates.get(agent.id)
        return agent.roles.get(code) or (template.roles.get(code) if template else None) or agent.role

    def listing(self, language: str | None = None) -> list[dict[str, object]]:
        """Everything the person has, and what they could hire, with its state, in [language] where it has words."""
        hired = {k: v for k, v in self._hired().items() if not self.ended(v)}
        rows: list[dict[str, object]] = []
        for agent in self.templates.values():
            mine = agent if self.is_core(agent.id) else hired.get(agent.id)
            shown = mine or agent
            rows.append(
                {
                    "id": shown.id,
                    "name": shown.name,
                    "icon": shown.icon,
                    "role": self.role(shown, language),
                    "hired": mine is not None,
                    "core": self.is_core(shown.id),
                    "state": (mine.state if mine else AgentState.ACTIVE).value,
                    "ends": mine.ends.isoformat() if mine and mine.ends else None,
                    "autonomy": self.mode(mine) if mine else None,
                    "working": self.is_working(shown.id) if mine else False,
                    "said": self.said(shown.id) if mine else None,
                    "apps": self.apps_of(shown.id) if mine else None,
                    "default_days": self.settings.default_hire_days,
                    **({} if mine else {"offer": self.facts(shown)}),
                }
            )
        return rows

    def facts(self, agent: AgentManifest) -> dict[str, object]:
        """What an agent reads, where it runs and what it keeps, as far as its tools say. Nothing is added that they do not back."""
        reads: list[str] = []
        writes: list[str] = []
        runs: set[str] = set()
        reaches_out = False
        for name in agent.tools:
            entry = self.tools.get(name)
            if entry is None:
                continue
            first = name.split("_")[0]
            source = self.settings.tool_sources.get(first, first)
            if not source:  # a tool that reads nothing of the person's, such as asking another agent
                continue
            meta = tool_meta(entry.tool)
            effect = meta.effect if meta else Effect.EXTERNAL
            runs.add((meta.runs if meta else Runs.BACKEND).value)
            if effect is Effect.WRITE and source not in writes:
                writes.append(source)
            if effect is Effect.EXTERNAL:
                reaches_out = True
            # A tool that writes reads nothing by itself (sending a notification): what it reads comes from the agent's read tools.
            if source not in reads and effect is not Effect.WRITE:
                reads.append(source)
        return {"reads": reads, "writes": writes, "runs": sorted(runs), "keeps": "reaches_out" if reaches_out else "stays"}

    def mode(self, agent: AgentManifest) -> str:
        """The name of the autonomy the agent has, or `custom` when it matches none of the settings' modes."""
        return next((name for name, autonomy in self.settings.autonomy_modes.items() if autonomy == agent.autonomy), "custom")

    def is_working(self, agent_id: str) -> bool:
        return self._working.get(agent_id, 0) > 0

    def started(self, agent_id: str) -> None:
        self._working[agent_id] = self._working.get(agent_id, 0) + 1

    def finished(self, agent_id: str) -> None:
        self._working[agent_id] = max(0, self._working.get(agent_id, 0) - 1)

    def _said_file(self, agent_id: str) -> Path:
        return self.settings.agents_dir / f"{Path(agent_id).name}.said"

    def said(self, agent_id: str) -> str | None:
        file = self._said_file(agent_id)
        return (file.read_text().strip() or None) if file.exists() else None

    def remember(self, agent_id: str, reply: str) -> None:
        """Keeps the first line of what the agent said in words, leaving out the screen it drew. A reply with no words keeps what was there."""
        line = first_line(reply, self.settings.report_max_chars)
        if not line or (not self.is_core(agent_id) and self.get(agent_id) is None):
            return
        self.settings.agents_dir.mkdir(parents=True, exist_ok=True)
        self._said_file(agent_id).write_text(line + "\n")

    def hire(self, template_id: str, days: int | None = None, apps: list[str] | None = None) -> AgentManifest:
        """Hires [template_id] for [days] (the default term when None), reaching the [apps] chosen as it is hired, or the
        default for a hire (hired_agent_apps) when none were chosen."""
        template = self.templates.get(template_id)
        if template is None:
            raise AgentError("there is no such agent to hire")
        if self.is_core(template_id) or self.get(template_id):
            raise AgentError("that agent is already yours")
        term = days if days is not None else self.settings.default_hire_days
        autonomy = self.settings.autonomy_modes[self.settings.default_autonomy_mode]
        hired = template.model_copy(update={"state": AgentState.ACTIVE, "autonomy": autonomy, "ends": self._today() + timedelta(days=term) if term else None})
        self.settings.agents_dir.mkdir(parents=True, exist_ok=True)
        self._file(template_id).write_text(json.dumps(json.loads(hired.model_dump_json(exclude={"apps"})), indent=2, ensure_ascii=False) + "\n")
        self._apps_file(template_id).unlink(missing_ok=True)
        return self.set_apps(template_id, apps) if apps is not None else self._reaching(hired)

    def _change(self, agent_id: str, state: AgentState) -> AgentManifest:
        agent = self.get(agent_id)
        if self.is_core(agent_id):
            raise AgentError("that agent is always there")
        if agent is None:
            raise AgentError("that agent is not yours")
        changed = agent.model_copy(update={"state": state})
        self._file(agent_id).write_text(json.dumps(json.loads(changed.model_dump_json(exclude={"apps"})), indent=2, ensure_ascii=False) + "\n")
        return changed

    def terms(self, agent_id: str, days: int | None = None, autonomy: str | None = None, change_term: bool = True) -> AgentManifest:
        """Changes a hire in place. Its term counts again from today for [days] (None means no end) unless [change_term] is off, and its autonomy becomes a named mode."""
        agent = self.get(agent_id)
        if self.is_core(agent_id):
            raise AgentError("that agent is always there")
        if agent is None:
            raise AgentError("that agent is not yours")
        change: dict[str, object] = {}
        if autonomy is not None:
            if autonomy not in self.settings.autonomy_modes:
                raise AgentError("there is no such autonomy")
            change["autonomy"] = self.settings.autonomy_modes[autonomy]
        if change_term:
            if days is not None and days < 1:
                raise AgentError("a term is at least a day")
            change["ends"] = self._today() + timedelta(days=days) if days else None
        changed = agent.model_copy(update=change)
        self._file(agent_id).write_text(json.dumps(json.loads(changed.model_dump_json(exclude={"apps"})), indent=2, ensure_ascii=False) + "\n")
        return changed

    def pause(self, agent_id: str) -> AgentManifest:
        return self._change(agent_id, AgentState.PAUSED)

    def resume(self, agent_id: str) -> AgentManifest:
        return self._change(agent_id, AgentState.ACTIVE)

    def release(self, agent_id: str) -> None:
        """Lets the agent go. What it made, such as notes, stays."""
        if self.is_core(agent_id):
            raise AgentError("that agent is always there")
        if self.get(agent_id) is None:
            raise AgentError("that agent is not yours")
        self._file(agent_id).unlink(missing_ok=True)
        self._said_file(agent_id).unlink(missing_ok=True)
        self._apps_file(agent_id).unlink(missing_ok=True)
