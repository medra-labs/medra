"""The agents a person has: the one that is always there, the ones they hired, and the ones that could be hired.

Templates ship with the backend (`services/agents`). Hiring copies one into the person's own folder with an end date,
so what the person changes about a hire never touches the template. Pausing keeps everything; letting go removes the hire.

Agents the system made (adapt/) are templates too, kept in the person's data (`adapting.dir/agents`), and an agent's
instructions and skills changed that way come from its history (adapt/versions.py) over its manifest, for the agent that
is always there as for a hire.

The level each agent has in each of the person's apps is kept apart (apps/access.py), for the agent that is always there
as for a hire, and set on every agent this book hands out (`AgentManifest.access`; the rule is apps/reach.py).
"""

import json
import re
from collections.abc import Callable
from datetime import date, timedelta
from pathlib import Path
from typing import Any

from medra.adapt.versions import Versions
from medra.atomic import write_atomic
from medra.apps.access import AccessBook, AccessError
from medra.harness.manifest import AgentManifest, AgentState, AppAccess, Grant, AppLevel, Effect, Runs, given, tool_meta
from medra.harness.skills import skills_of
from medra.settings import Settings
from medra.tools.registry import ToolEntry, language_code
from medra.tools.screen import KEY as SCREEN_KEY
from medra.tools.screen import TOOLS as SCREEN_TOOLS

TEMPLATES = Path(__file__).parents[3] / "agents"


class AgentError(Exception):
    """Something the person asked of an agent that cannot be done. The message is safe to show."""


def load_templates(folder: Path = TEMPLATES) -> dict[str, AgentManifest]:
    found = [AgentManifest.model_validate_json(f.read_text()) for f in sorted(folder.glob("*.json"))]
    return {a.id: a for a in found}


def has_tool(agent: AgentManifest, tool: str) -> bool:
    """Whether the person can keep a choice for [tool] on [agent]: a tool it has, or an app on the screen
    (`screen:<package>`) for an agent that can use the screen."""
    if tool.startswith(SCREEN_KEY):
        return len(tool) > len(SCREEN_KEY) and any(t in agent.tools for t in SCREEN_TOOLS.values())
    return tool in agent.tools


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
        # What the logs say of each agent's runs (heard): whose each conversation is, the questions a run of an agent waits
        # on, by conversation, and the agents whose last run ended in an error.
        self._whose: dict[str, str] = {}
        self._asking: dict[str, set[str]] = {}
        self._failed: set[str] = set()
        # The conversation each agent's latest event came from: where it works now while it works.
        self._latest: dict[str, str] = {}
        self.shipped = load_templates() if templates is None else templates
        self.today = today
        self.access = AccessBook(settings)
        self.versions = Versions(settings.adapting.dir / "history")

    @property
    def made_dir(self) -> Path:
        """Where the agents the system made are kept as templates; `archived/` holds the ones undone."""
        return self.settings.adapting.dir / "agents"

    @property
    def templates(self) -> dict[str, AgentManifest]:
        """What the person can have: the shipped templates, then the agents the system made for them, read now."""
        made = load_templates(self.made_dir) if self.made_dir.is_dir() else {}
        return {**self.shipped, **{k: v for k, v in made.items() if k not in self.shipped}}

    def taken(self, agent_id: str) -> bool:
        """Whether an id is already used by a template, a hire or an agent made and archived, so a new one never reuses it."""
        return agent_id in self.templates or agent_id in self._hired() or (self.made_dir / "archived" / f"{agent_id}.json").exists()

    def skill_choice(self, agent: AgentManifest) -> dict[str, Any]:
        """What the person (or a change) chose of [agent]'s skills, as its history keeps it: the ones given (`skills`), the
        ones taken away (`skills_off`) and whether it has every other skill (`skills_others`, `agent_other_skills` until
        someone chose)."""
        now = self.versions.current(f"agent:{agent.id}") or {}
        others = now.get("skills_others")
        return {
            "skills": [str(s) for s in now.get("skills", agent.skills)],
            "skills_off": [str(s) for s in now.get("skills_off", [])],
            "skills_others": others if isinstance(others, bool) else self.settings.agent_other_skills,
        }

    def skill_access(self, agent: AgentManifest) -> dict[str, Any]:
        """[agent]'s skills as the phone shows them, the same shape for every kind given one by one: the person's choice
        for each skill they set (`levels`, `on` or `off`) and the one for every other skill (`others`)."""
        choice = self.skill_choice(agent)
        levels = {n: "on" for n in choice["skills"]} | {n: "off" for n in choice["skills_off"] if n not in choice["skills"]}
        return {"levels": levels, "others": "on" if choice["skills_others"] else "off"}

    def edited(self, agent: AgentManifest) -> AgentManifest:
        """[agent] with the instructions and skills its history says now. The skills it has are the ones given, and with
        `skills_others` every other skill not taken away (manifest.given). An agent with skills can read them."""
        now = self.versions.current(f"agent:{agent.id}") or {}
        choice = self.skill_choice(agent)
        skills: list[str] = list(choice["skills"])
        if choice["skills_others"]:
            off = set(choice["skills_off"])
            skills += [n for n in skills_of(self.settings) if given(n, skills, off, True) and n not in skills]
        if not now and skills == agent.skills:
            return agent
        tools = agent.tools if not skills or "skill_read" in agent.tools else [*agent.tools, "skill_read"]
        return agent.model_copy(update={"instructions": str(now.get("instructions", agent.instructions)), "skills": skills, "tools": tools})

    def _today(self) -> date:
        return self.today or date.today()

    def _file(self, agent_id: str) -> Path:
        return self.settings.agents_dir / f"{Path(agent_id).name}.json"

    def _hired(self) -> dict[str, AgentManifest]:
        folder = self.settings.agents_dir
        found = [AgentManifest.model_validate_json(f.read_text()) for f in sorted(folder.glob("*.json"))] if folder.exists() else []
        return {a.id: a for a in found}

    def access_of(self, agent_id: str) -> AppAccess:
        """The agent's level in each app: the person's choice, or the default for the core agent or a hire."""
        return self.access.of(agent_id)

    def set_level(self, agent_id: str, app_id: str, level: str | None) -> AgentManifest:
        """Keeps the agent's level in one app (None takes it away, so the app follows the level for every other app) and
        returns the agent as it is read back."""
        if self.get(agent_id) is None:
            raise AgentError("that agent is not yours")
        try:
            if level is None:
                self.access.unset_level(agent_id, app_id)
            else:
                self.access.set_level(agent_id, app_id, level)
        except AccessError as error:
            raise AgentError(str(error)) from error
        agent = self.get(agent_id)
        assert agent is not None
        return agent

    def set_others(self, agent_id: str, level: str) -> AgentManifest:
        """Keeps the agent's level in every app the person did not set one by one, and returns the agent as read back."""
        if self.get(agent_id) is None:
            raise AgentError("that agent is not yours")
        try:
            self.access.set_others(agent_id, level)
        except AccessError as error:
            raise AgentError(str(error)) from error
        agent = self.get(agent_id)
        assert agent is not None
        return agent

    def mine(self) -> list[str]:
        """The ids of the person's agents, the one that is always there first, then every hire on file."""
        return [self.settings.core_agent, *[a for a in self._hired() if a != self.settings.core_agent]]

    def _reaching(self, agent: AgentManifest) -> AgentManifest:
        """[agent] as it works now: its history's edits, its level in each app, and the person's choice for single tools
        (AccessBook.tool_choices) as grants before its own, so decide_call reads them like any grant."""
        choices = self.access.tool_choices(agent.id)
        grants = [Grant(tool=t, permission=p) for t, p in choices.items()] + [g for g in agent.grants if g.tool not in choices]
        return self.edited(agent).model_copy(update={"access": self.access_of(agent.id), "grants": grants})

    def set_tool(self, agent_id: str, tool: str, permission: str | None) -> AgentManifest:
        """Keeps the person's Siempre, Preguntar or Nunca for one tool the agent has (None gives it back to the agent's
        own grants and autonomy) and returns the agent as it is read back."""
        agent = self.get(agent_id)
        if agent is None:
            raise AgentError("that agent is not yours")
        if not has_tool(agent, tool):
            raise AgentError("that agent does not have that tool")
        try:
            self.access.set_tool(agent_id, tool, permission)
        except AccessError as error:
            raise AgentError(str(error)) from error
        read = self.get(agent_id)
        assert read is not None
        return read

    def move_grants(self, moves_of: Callable[[list[str]], dict[str, str]]) -> list[str]:
        """Renames grants the way [moves_of] says for each agent's list (net_rule.grant_moves), in the person's choices for
        single tools and in a hire's own grants, keeping each answer. A grant already there under the new name stays as it
        is. Gives back what moved, as `<agent>: <old> -> <new>`, read back."""
        moved = []
        for agent_id in self.mine():
            choices = self.access.tool_choices(agent_id)
            for old, new in moves_of(list(choices)).items():
                if new not in choices:
                    self.access.set_tool(agent_id, new, choices[old])
                self.access.set_tool(agent_id, old, None)
                moved.append(f"{agent_id}: {old} -> {new}")
        for agent_id, hired in self._hired().items():
            moves = moves_of([g.tool for g in hired.grants])
            if not moves:
                continue
            names = {g.tool for g in hired.grants}
            grants = [g.model_copy(update={"tool": moves[g.tool]}) if g.tool in moves else g for g in hired.grants if not (g.tool in moves and moves[g.tool] in names)]
            changed = hired.model_copy(update={"grants": grants})
            write_atomic(self._file(agent_id), json.dumps(json.loads(changed.model_dump_json(exclude={"access"})), indent=2, ensure_ascii=False) + "\n")
            if any(g.tool in moves for g in self._hired()[agent_id].grants):
                raise AgentError("the grants were saved but the agent does not show them")
            moved += [f"{agent_id}: {old} -> {new}" for old, new in moves.items()]
        return moved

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
                    "waiting": self.is_waiting(shown.id) if mine else False,
                    "at": self.at(shown.id) if mine else None,
                    "failed": shown.id in self._failed if mine else False,
                    "said": self.said(shown.id) if mine else None,
                    "access": self.access_of(shown.id).model_dump(mode="json") if mine else None,
                    "skills": self.skill_access(mine) if mine else None,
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

    def is_waiting(self, agent_id: str) -> bool:
        """A run of the agent waits for the person's answer to a question it asked (a permission, a question card, a plan)."""
        return any(self._whose.get(c) == agent_id and asked for c, asked in self._asking.items())

    def at(self, agent_id: str) -> str | None:
        """The conversation the agent is busy in, for whatever shows it at work (Open apps' card opens it and shows its
        picture): the one where it waits for the person's answer, else the one its latest event came from while it works.
        None while it rests, or when its run is not in a log (a stream with no conversation)."""
        waits = [c for c, asked in self._asking.items() if asked and self._whose.get(c) == agent_id]
        if waits:
            return waits[-1]
        return self._latest.get(agent_id) if self.is_working(agent_id) else None

    def whose(self, conversation: str) -> str | None:
        """The agent a conversation is with, as its logs said since the server started, or None."""
        return self._whose.get(conversation)

    def heard(self, conversation: str, event: dict) -> None:
        """Every event of every log passes here (Runs.listeners), so the list can say when an agent waits for the person
        and when its last run failed. A message says whose the conversation is; a question waits until it is answered or
        the run ends; an error marks the agent until one of its runs ends well."""
        kind = event.get("type")
        if kind == "message" and event.get("agent"):
            self._whose[conversation] = str(event["agent"])
            self._latest[str(event["agent"])] = conversation
            self._asking.pop(conversation, None)
            return
        agent = self._whose.get(conversation)
        if agent is None:
            return
        self._latest[agent] = conversation
        if kind in ("ask", "answered"):
            try:
                asked = json.loads(event.get("text") or "{}").get("id")
            except (ValueError, AttributeError):
                asked = None
            if asked:
                waiting = self._asking.setdefault(conversation, set())
                (waiting.add if kind == "ask" else waiting.discard)(str(asked))
        elif kind in ("done", "error", "stopped"):
            self._asking.pop(conversation, None)
            if kind == "error":
                self._failed.add(agent)
            else:
                self._failed.discard(agent)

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
        write_atomic(self._said_file(agent_id), line + "\n")

    def hire(self, template_id: str, days: int | None = None, apps: dict[str, str] | None = None, others: str | None = None) -> AgentManifest:
        """Hires [template_id] for [days] (the default term when None), with the level in each app chosen as it is hired
        ([apps], by app id); every other app takes [others], or the default for a hire (hired_agent_apps)."""
        template = self.templates.get(template_id)
        if template is None:
            raise AgentError("there is no such agent to hire")
        if self.is_core(template_id) or self.get(template_id):
            raise AgentError("that agent is already yours")
        term = days if days is not None else self.settings.default_hire_days
        autonomy = self.settings.autonomy_modes[self.settings.default_autonomy_mode]
        hired = template.model_copy(update={"state": AgentState.ACTIVE, "autonomy": autonomy, "ends": self._today() + timedelta(days=term) if term else None})
        self.settings.agents_dir.mkdir(parents=True, exist_ok=True)
        try:
            levels = {app: AppLevel(level) for app, level in (apps or {}).items()}
            rest = AppLevel(others) if others is not None else None
        except ValueError as error:
            raise AgentError("a level is none, read or change") from error
        write_atomic(self._file(template_id), json.dumps(json.loads(hired.model_dump_json(exclude={"access"})), indent=2, ensure_ascii=False) + "\n")
        self.access.forget(template_id)
        if levels or rest is not None:
            self.access.set_all(template_id, levels, rest)
        return self._reaching(hired)

    def _change(self, agent_id: str, state: AgentState) -> AgentManifest:
        agent = self.get(agent_id)
        if self.is_core(agent_id):
            raise AgentError("that agent is always there")
        if agent is None:
            raise AgentError("that agent is not yours")
        changed = agent.model_copy(update={"state": state})
        write_atomic(self._file(agent_id), json.dumps(json.loads(changed.model_dump_json(exclude={"access"})), indent=2, ensure_ascii=False) + "\n")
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
        write_atomic(self._file(agent_id), json.dumps(json.loads(changed.model_dump_json(exclude={"access"})), indent=2, ensure_ascii=False) + "\n")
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
        self.access.forget(agent_id)
