"""Which model each role uses, and the person's choices of it.

A role is a job a model does: each agent the person talks to (`agent:<id>`), the routines, the day card, live apps, the app
planner and builder, the titler, the writer of a page opened by a tap, the one that sums up each conversation at night (`memory`), the one that decides the router's grey zone (`router`) and the one that checks a step on the phone screen that commits (`checker`), and the one that explains a word selected in Medra (`explainer`). Each has a default from the settings or the agent's manifest, and the person may choose
another model for it on the phone (`GET /models`, `POST /models/roles/{role}`), kept in `model_choices_file`. `model_for`
is the one function that answers which model a role uses, for every kind of role; the order is always the person's choice,
then the role's default. A role whose default lives in a setting (`app_planner_model`, `app_maker_model`, `title_model`, `memory_model`, `router_model`, `checker_model`, `explain_model`) has
the answer written back into that setting, so the code that reads the setting follows the person's choice.
"""

import json
import logging
from collections.abc import Callable
from dataclasses import dataclass
from typing import Any, Literal

from medra.atomic import write_atomic
from medra.harness.manifest import AgentManifest
from medra.providers.fallback import ProviderOf, Route, chain, route_for
from medra.settings import Settings

log = logging.getLogger("medra")

Kind = Literal["agent", "routines", "day_card", "app_live", "app_planner", "app_builder", "titler", "page", "memory", "router", "checker", "explainer"]


@dataclass(frozen=True)
class RoleKind:
    """One kind of role. [setting] names the setting that holds its default; [runs_as] names the setting that holds the
    agent it runs as, whose model is then its default; a role with neither is an agent's own (its manifest's model)."""

    kind: Kind
    setting: str | None = None
    runs_as: str | None = None
    # Only for roles that run as whichever agent woke (the routines): its default is that agent's model.
    each_agent: bool = False


# Every kind of role, in the order the phone lists them. A new role is one line here.
KINDS: dict[str, RoleKind] = {
    "routines": RoleKind("routines", each_agent=True),
    "day_card": RoleKind("day_card", runs_as="proactive_agent"),
    "app_live": RoleKind("app_live", runs_as="app_live_agent"),
    "app_planner": RoleKind("app_planner", setting="app_planner_model"),
    "app_builder": RoleKind("app_builder", setting="app_maker_model"),
    "titler": RoleKind("titler", setting="title_model"),
    "page": RoleKind("page", setting="page_model"),
    "memory": RoleKind("memory", setting="memory_model"),
    "router": RoleKind("router", setting="router_model"),
    "checker": RoleKind("checker", setting="checker_model"),
    "explainer": RoleKind("explainer", setting="explain_model"),
}


def kind_of(role: str) -> RoleKind | None:
    if role.startswith("agent:") and len(role) > len("agent:"):
        return RoleKind("agent")
    return KINDS.get(role)


def in_roles(names: list[str], role: str) -> bool:
    """Whether [role] is among [names], by its id and then its kind: the one rule for every setting that lists which roles
    take something (the learned form, the notes on how to talk)."""
    if role in names:
        return True
    kind = kind_of(role)
    return kind is not None and kind.kind in names


class ModelRoles:
    """The roles, their defaults and the person's choices. [agent] finds an agent by id (the person's own version when
    they hired it); [agents] lists the ids of the agents the person has now."""

    def __init__(self, settings: Settings, agent: Callable[[str], AgentManifest | None], agents: Callable[[], list[str]]):
        self.settings = settings
        self.agent = agent
        self.agents = agents
        # The defaults of the roles kept in a setting, as configured, before any choice is written over them.
        self.defaults = {name: getattr(settings, k.setting) for name, k in KINDS.items() if k.setting}
        self.choices = self._read()
        self._apply()

    def _read(self) -> dict[str, str]:
        file = self.settings.model_choices_file
        try:
            raw = json.loads(file.read_text()) if file.exists() else {}
        except (OSError, json.JSONDecodeError):
            log.warning("the model choices in %s could not be read; the defaults are used", file)
            return {}
        return {k: v for k, v in raw.items() if isinstance(k, str) and isinstance(v, str)} if isinstance(raw, dict) else {}

    def _apply(self) -> None:
        for name, k in KINDS.items():
            if k.setting:
                setattr(self.settings, k.setting, self.model_for(name))

    def default_for(self, role: str, agent: AgentManifest | None = None) -> str | None:
        """The model [role] uses when the person chose none. None for the routines without an [agent]: each uses its agent's."""
        k = kind_of(role)
        if k is None:
            raise KeyError(role)
        if k.setting:
            return self.defaults[role]
        if k.each_agent:
            return self.model_for(f"agent:{agent.id}", agent) if agent else None
        if k.runs_as:
            runner = getattr(self.settings, k.runs_as)
            return self.model_for(f"agent:{runner}", agent if agent and agent.id == runner else None)
        found = agent if agent and role == f"agent:{agent.id}" else self.agent(role.removeprefix("agent:"))
        return found.model if found else "default"

    def model_for(self, role: str, agent: AgentManifest | None = None) -> str | None:
        """The model [role] uses: the person's choice when it names a configured model, or else the role's default. [agent]
        is the agent the role runs as, when the caller has it (the routines need it)."""
        chosen = self.choices.get(role)
        if chosen in self.settings.models:
            return chosen
        return self.default_for(role, agent)

    def chain(self, role: str, agent: AgentManifest | None = None) -> list[str]:
        primary = self.model_for(role, agent) or "default"
        return chain(self.settings, role, primary)

    def route(self, provider_of: ProviderOf, role: str, agent: AgentManifest | None = None) -> Route:
        return route_for(self.settings, provider_of, role, self.model_for(role, agent) or "default")

    def choose(self, role: str, model: str | None) -> dict[str, Any]:
        """Keeps the person's [model] for [role] (None goes back to the default), and returns the role as it is read again
        from disk, so what the phone shows is what the server will use."""
        if kind_of(role) is None or (role.startswith("agent:") and self.agent(role.removeprefix("agent:")) is None):
            raise KeyError(role)
        if model is not None and model not in self.settings.models:
            raise ValueError(model)
        choices = {**self._read(), role: model} if model else {k: v for k, v in self._read().items() if k != role}
        file = self.settings.model_choices_file
        write_atomic(file, json.dumps(choices, indent=2, ensure_ascii=False) + "\n")
        self.choices = self._read()
        self._apply()
        return self.row(role)

    def row(self, role: str) -> dict[str, Any]:
        k = kind_of(role)
        if k is None:
            raise KeyError(role)
        agent = self.agent(role.removeprefix("agent:")) if k.kind == "agent" else None
        chosen = self.choices.get(role)
        chosen = chosen if chosen in self.settings.models else None
        model = self.model_for(role, agent)
        return {
            "id": role,
            "kind": k.kind,
            "agent": agent.id if agent else None,
            "name": agent.name if agent else None,
            "model": model,
            "default": self.default_for(role, agent),
            "chosen": chosen,
            "fallbacks": chain(self.settings, role, model)[1:] if model else [],
        }

    def rows(self) -> list[dict[str, Any]]:
        return [self.row(f"agent:{a}") for a in self.agents()] + [self.row(name) for name in KINDS]

    def models(self) -> list[dict[str, Any]]:
        out = []
        for name, ref in self.settings.models.items():
            out.append(
                {
                    "name": name,
                    "label": ref.label or name,
                    "provider": ref.provider,
                    "model": ref.model,
                    "vision": ref.vision,
                    "cost": ref.cost.model_dump() if ref.cost else None,
                }
            )
        return out

