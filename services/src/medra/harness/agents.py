"""The agents a person has: the one that is always there, the ones they hired, and the ones that could be hired.

Templates ship with the backend (`services/agents`). Hiring copies one into the person's own folder with an end date,
so what the person changes about a hire never touches the template. Pausing keeps everything; letting go removes the hire.
"""

import json
from datetime import date, timedelta
from pathlib import Path

from medra.harness.manifest import AgentManifest, AgentState
from medra.settings import Settings

TEMPLATES = Path(__file__).parents[3] / "agents"


class AgentError(Exception):
    """Something the person asked of an agent that cannot be done. The message is safe to show."""


def load_templates(folder: Path = TEMPLATES) -> dict[str, AgentManifest]:
    found = [AgentManifest.model_validate_json(f.read_text()) for f in sorted(folder.glob("*.json"))]
    return {a.id: a for a in found}


class AgentBook:
    def __init__(self, settings: Settings, templates: dict[str, AgentManifest] | None = None, today: date | None = None):
        self.settings = settings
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

    def is_core(self, agent_id: str) -> bool:
        return agent_id == self.settings.core_agent

    def ended(self, agent: AgentManifest) -> bool:
        return agent.ends is not None and agent.ends < self._today()

    def get(self, agent_id: str) -> AgentManifest | None:
        """An agent the person can talk to now, or None when it was never hired, ended or is gone."""
        if self.is_core(agent_id):
            return self.templates.get(agent_id)
        hired = self._hired().get(agent_id)
        return hired if hired and not self.ended(hired) else None

    def listing(self) -> list[dict[str, object]]:
        """Everything the person has, and what they could hire, with its state."""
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
                    "role": shown.role,
                    "hired": mine is not None,
                    "core": self.is_core(shown.id),
                    "state": (mine.state if mine else AgentState.ACTIVE).value,
                    "ends": mine.ends.isoformat() if mine and mine.ends else None,
                }
            )
        return rows

    def hire(self, template_id: str, days: int | None = None) -> AgentManifest:
        template = self.templates.get(template_id)
        if template is None:
            raise AgentError("there is no such agent to hire")
        if self.is_core(template_id) or self.get(template_id):
            raise AgentError("that agent is already yours")
        term = days if days is not None else self.settings.default_hire_days
        hired = template.model_copy(update={"state": AgentState.ACTIVE, "ends": self._today() + timedelta(days=term) if term else None})
        self.settings.agents_dir.mkdir(parents=True, exist_ok=True)
        self._file(template_id).write_text(json.dumps(json.loads(hired.model_dump_json()), indent=2, ensure_ascii=False) + "\n")
        return hired

    def _change(self, agent_id: str, state: AgentState) -> AgentManifest:
        agent = self.get(agent_id)
        if self.is_core(agent_id):
            raise AgentError("that agent is always there")
        if agent is None:
            raise AgentError("that agent is not yours")
        changed = agent.model_copy(update={"state": state})
        self._file(agent_id).write_text(json.dumps(json.loads(changed.model_dump_json()), indent=2, ensure_ascii=False) + "\n")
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
