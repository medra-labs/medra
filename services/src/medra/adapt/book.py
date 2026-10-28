"""Every change the system proposed or made to its own pieces, with what changes and why, and how each is undone.

A change has a kind (rule.Kind), a subject (the agent's id or the skill's name), the content it brings, a reason and a
summary the agent wrote in the person's language, a diff worked out here, where it came from (the agent, the conversation
and run) and a state: `proposed`, `applied`, `declined` or `undone`. Applying it adds a version to its piece's history
(versions.py) and, for a skill, writes the skill in the person's own folder; undoing it adds the version before it back,
lets go of an agent it made and archives that agent's template, or archives a skill it made. Nothing is ever deleted.

The person's choice for each kind (fixed, propose, adapt) is kept here too, over the defaults in `settings.adapting`.
"""

import difflib
import json
import re
import secrets
from datetime import datetime
from pathlib import Path
from typing import Any

from medra.atomic import write_atomic
from medra.adapt.rule import CallerKind, Kind, Who
from medra.adapt.versions import VersionError, Versions
from medra.harness.agents import AgentBook, AgentError
from medra.harness.manifest import AgentManifest, Autonomy, Grant, Permission
from medra.harness.skills import ARCHIVED, NAME, load_skills, skills_of
from medra.setting_words import shipped_skill_words
from medra.settings import Settings
from medra.tools.registry import language_code

STATES = ("proposed", "applied", "declined", "undone")
KINDS = [k.value for k in Kind]


class ChangeError(Exception):
    """A change that cannot be made, proposed or undone. The message is safe to show, and `status` is the HTTP one."""

    def __init__(self, message: str, status: int = 409):
        super().__init__(message)
        self.status = status


def slug(name: str) -> str:
    """An id from a name a person reads: "Entrevistas de trabajo" is `entrevistas-de-trabajo`."""
    plain = name.lower()
    for a, b in (("á", "a"), ("é", "e"), ("í", "i"), ("ó", "o"), ("ú", "u"), ("ü", "u"), ("ñ", "n"), ("ç", "c"), ("à", "a"), ("è", "e"), ("ò", "o")):
        plain = plain.replace(a, b)
    return re.sub(r"[^a-z0-9]+", "-", plain).strip("-")[:40] or "agent"


def diff_of(before: str, after: str, keep: int) -> dict[str, Any]:
    """What a text loses and gains, line by line, for a person: the lines taken out, the lines put in, and how many more
    there are past [keep]."""
    removed: list[str] = []
    added: list[str] = []
    for line in difflib.ndiff(before.splitlines(), after.splitlines()):
        if line.startswith("- ") and line[2:].strip():
            removed.append(line[2:])
        elif line.startswith("+ ") and line[2:].strip():
            added.append(line[2:])
    more = max(0, len(removed) + len(added) - keep)
    cut_removed = removed[: keep // 2] if len(added) > keep // 2 else removed[: max(keep - len(added), 0)]
    cut_added = added[: keep - len(cut_removed)]
    return {"removed": cut_removed, "added": cut_added, "more": more}


def skill_text(name: str, description: str, body: str) -> str:
    return f"---\nname: {name}\ndescription: {' '.join(description.split())}\n---\n\n{body.strip()}\n"


class ChangeBook:
    def __init__(self, settings: Settings, agents: AgentBook):
        self.settings = settings
        self.agents = agents
        self.versions: Versions = agents.versions
        self.folder = settings.adapting.dir
        self.file = self.folder / "changes.json"
        self.choices_file = self.folder / "choices.json"
        # The routines a routine edit changes (wake/routines.py); the server sets it. Unset, no routine can be edited.
        self.routines: Any = None
        # The person's apps, to find the routines that fill one by its name (apps/book.py); the server sets it.
        self.apps: Any = None

    # --- the person's choice per kind ------------------------------------------------------------------------------------

    def _choices(self) -> dict[str, str]:
        try:
            found = json.loads(self.choices_file.read_text())
        except (OSError, json.JSONDecodeError):
            return {}
        return {k: v for k, v in found.items() if k in KINDS and v in [w.value for w in Who]} if isinstance(found, dict) else {}

    def who(self, kind: Kind) -> Who:
        """Who may make a change of [kind] now: the person's choice, or the server's default."""
        return Who(self._choices().get(kind.value) or getattr(self.settings.adapting, kind.value))

    def rows(self) -> list[dict[str, str]]:
        """Each kind with who may change it now and the server's default, as the phone's Autonomía group shows them."""
        mine = self._choices()
        return [{"kind": k.value, "who": self.who(k).value, "base": getattr(self.settings.adapting, k.value), "source": "person" if k.value in mine else "default"} for k in Kind]

    def choose(self, kind: str, who: str | None) -> dict[str, str]:
        """The person's choice for [kind] (None gives it back to the default), answered as read back from disk."""
        if kind not in KINDS:
            raise ChangeError(f"there is no kind of change called {kind}", 404)
        if who is not None and who not in [w.value for w in Who]:
            raise ChangeError("who is fixed, propose or adapt", 422)
        mine = self._choices()
        if who is None:
            mine.pop(kind, None)
        else:
            mine[kind] = who
        self._write(self.choices_file, mine)
        return next(r for r in self.rows() if r["kind"] == kind)

    # --- the changes -----------------------------------------------------------------------------------------------------

    def _write(self, file: Path, data: Any) -> None:
        write_atomic(file, json.dumps(data, indent=2, ensure_ascii=False) + "\n")

    def every(self) -> list[dict[str, Any]]:
        try:
            found = json.loads(self.file.read_text())
        except (OSError, json.JSONDecodeError):
            return []
        return [c for c in found if isinstance(c, dict)] if isinstance(found, list) else []

    def get(self, change_id: str) -> dict[str, Any]:
        found = next((c for c in self.every() if c.get("id") == change_id), None)
        if found is None:
            raise ChangeError("there is no such change", 404)
        return found

    def _save(self, change: dict[str, Any]) -> dict[str, Any]:
        rows = [c for c in self.every() if c.get("id") != change["id"]] + [change]
        self._write(self.file, rows)
        return self.get(change["id"])

    def now(self) -> str:
        return datetime.now().astimezone().isoformat(timespec="seconds")

    # --- who calls ------------------------------------------------------------------------------------------------------

    def caller_kind(self, agent: Any, kind: Kind, subject: str, given_to: list[str] | None = None) -> CallerKind:
        """What [agent] is to the change: the agent that is always there, a hire changing its own piece, a hire changing
        anything else, or something that is not one of the person's agents. The one place that says what is a hire's own."""
        agent_id = getattr(agent, "id", None)
        if not agent_id or getattr(agent, "access", None) is None:
            return CallerKind.OTHER
        if self.agents.is_core(agent_id):
            return CallerKind.CORE
        if self.agents.get(agent_id) is None:
            return CallerKind.OTHER
        if kind is Kind.AGENT_INSTRUCTIONS and subject == agent_id:
            return CallerKind.HIRE_OWN
        if kind is Kind.ROUTINE_EDIT and subject.split("/", 1)[0] == agent_id:
            return CallerKind.HIRE_OWN
        if kind is Kind.NEW_SKILL and (given_to or [agent_id]) == [agent_id]:
            return CallerKind.HIRE_OWN
        if kind is Kind.SKILL_EDIT and subject in self.agents.get(agent_id).skills and not [a for a in self.agents.mine() if a != agent_id and subject in (self.agents.get(a).skills if self.agents.get(a) else [])]:
            return CallerKind.HIRE_OWN
        return CallerKind.HIRE

    # --- what each kind brings ------------------------------------------------------------------------------------------

    def prepare(self, kind: Kind, args: dict[str, Any], by: str) -> dict[str, Any]:
        """A change of [kind] from a tool's arguments, checked and with its diff, not yet kept. Raises ChangeError with what
        to correct."""
        limits = self.settings.adapting
        why = " ".join(str(args.get("why") or "").split())[: limits.why_chars]
        if not why:
            raise ChangeError("say why, in a sentence in the person's language", 422)
        if kind is Kind.NEW_AGENT:
            name = " ".join(str(args.get("name") or "").split())[:40]
            instructions = str(args.get("instructions") or "").strip()
            if not name or not instructions:
                raise ChangeError("a new agent needs a name and its instructions", 422)
            if len(instructions) > limits.instructions_chars:
                raise ChangeError(f"instructions are at most {limits.instructions_chars} characters", 422)
            base = slug(name)
            agent_id, n = base, 2
            while self.agents.taken(agent_id) or any(c.get("subject") == agent_id and c.get("state") == "proposed" for c in self.every()):
                agent_id, n = f"{base}-{n}", n + 1
            wanted = [str(t) for t in args.get("tools") or []]
            tools = [t for t in wanted if t in limits.new_agent_tools] or [t for t in limits.new_agent_tools if t.startswith("notes_")]
            role = " ".join(str(args.get("role") or "").split())[:60] or name
            manifest = {
                "id": agent_id,
                "name": name,
                "icon": str(args.get("icon") or limits.new_agent_icon)[:40],
                "role": role,
                "roles": {language_code(args.get("language")) or "es": role} if args.get("language") else {},
                "description": " ".join(str(args.get("description") or role).split())[:300],
                "instructions": instructions,
                "tools": tools,
            }
            AgentManifest.model_validate(manifest)
            left_out = [t for t in wanted if t not in limits.new_agent_tools]
            return {"kind": kind.value, "subject": agent_id, "name": name, "content": manifest, "why": why, "diff": diff_of("", instructions, limits.diff_lines), "left_out": left_out, "by": by}
        if kind is Kind.AGENT_INSTRUCTIONS:
            agent_id = str(args.get("agent") or by)
            agent = self.agents.get(agent_id)
            if agent is None:
                raise ChangeError(f"there is no agent {agent_id} among the person's", 422)
            instructions = str(args.get("instructions") or "").strip()
            if not instructions:
                raise ChangeError("give the whole new instructions", 422)
            if len(instructions) > limits.instructions_chars:
                raise ChangeError(f"instructions are at most {limits.instructions_chars} characters", 422)
            if instructions == agent.instructions.strip():
                raise ChangeError("those are its instructions already", 422)
            return {"kind": kind.value, "subject": agent_id, "name": agent.name, "content": {"instructions": instructions}, "why": why, "diff": diff_of(agent.instructions, instructions, limits.diff_lines), "by": by}
        if kind is Kind.ROUTINE_EDIT:
            return self._prepare_routine(args, why, by)
        # A skill: new when no skill has the name, an edit when one does.
        name = str(args.get("name") or "").strip()
        if not NAME.match(name):
            raise ChangeError("a skill's name is lowercase letters, digits and dashes, such as job-interviews", 422)
        description = " ".join(str(args.get("description") or "").split())
        body = str(args.get("body") or "").strip()
        if not description or not body:
            raise ChangeError("a skill needs a one-line description and its guide", 422)
        text = skill_text(name, description, body)
        if len(text) > limits.skill_chars:
            raise ChangeError(f"a skill is at most {limits.skill_chars} characters", 422)
        existing = skills_of(self.settings).get(name)
        given = [str(a) for a in args.get("agents") or ([] if by == "person" else [by])]
        if kind is Kind.NEW_SKILL:
            for agent_id in given:
                if self.agents.get(agent_id) is None:
                    raise ChangeError(f"there is no agent {agent_id} among the person's", 422)
            return {"kind": kind.value, "subject": name, "name": name, "content": {"text": text, "agents": given}, "why": why, "diff": diff_of("", text, limits.diff_lines), "by": by}
        before = existing.text() if existing else ""
        if text.strip() == before.strip():
            raise ChangeError("that is the skill as it is already", 422)
        return {"kind": kind.value, "subject": name, "name": name, "content": {"text": text}, "why": why, "diff": diff_of(before, text, limits.diff_lines), "by": by}

    # --- a routine's prompt, what it reads and how it fills its app ----------------------------------------------------

    ROUTINE_FIELDS = ("prompt", "reads", "fill")

    def _routine(self, subject: str) -> Any:
        if self.routines is None:
            raise ChangeError("routines cannot be changed on this server", 422)
        agent, _, routine_id = subject.partition("/")
        try:
            return self.routines.get(agent, routine_id)
        except Exception as error:
            raise ChangeError(f"there is no routine {subject}", 422) from error

    @staticmethod
    def routine_text(values: dict[str, Any]) -> str:
        """A routine's editable part as lines a person reads in a diff: its prompt, then what it reads and how it fills."""
        lines = [str(values.get("prompt") or "")]
        if values.get("reads"):
            lines.append("reads: " + ", ".join(values["reads"]))
        fill = {k: v for k, v in (values.get("fill") or {}).items() if v not in (None, [], False)}
        if fill:
            lines.append("fill: " + json.dumps(fill, ensure_ascii=False, sort_keys=True))
        return "\n".join(lines)

    def _routine_values(self, routine: Any) -> dict[str, Any]:
        dumped = json.loads(routine.model_dump_json())
        return {k: dumped[k] for k in self.ROUTINE_FIELDS}

    def _prepare_routine(self, args: dict[str, Any], why: str, by: str) -> dict[str, Any]:
        """A change to a routine's prompt, reads or fill options, checked as the routine book will check it."""
        from medra.wake.routines import RoutineChange, RoutineError

        subject = str(args.get("routine") or "")
        routine = self._routine(subject)
        before = self._routine_values(routine)
        after = {**before, **{k: args[k] for k in self.ROUTINE_FIELDS if args.get(k) is not None}}
        if after == before:
            raise ChangeError("that is the routine as it is already", 422)
        try:
            RoutineChange.model_validate({k: after[k] for k in self.ROUTINE_FIELDS})
            self.routines.check(routine.model_copy(update={"prompt": after["prompt"], "reads": after["reads"], "fill": routine.fill.model_validate(after["fill"])}))
        except (ValueError, RoutineError) as error:
            raise ChangeError(str(error), 422) from error
        diff = diff_of(self.routine_text(before), self.routine_text(after), self.settings.adapting.diff_lines)
        return {"kind": Kind.ROUTINE_EDIT.value, "subject": f"{routine.agent}/{routine.id}", "name": routine.name, "content": {"after": after, "before": before}, "why": why, "diff": diff, "by": by}

    def _set_routine(self, subject: str, values: dict[str, Any]) -> None:
        from medra.wake.routines import RoutineChange, RoutineError

        routine = self._routine(subject)
        try:
            self.routines.update(routine.agent, routine.id, RoutineChange.model_validate(values))
        except RoutineError as error:
            raise ChangeError(str(error), error.status) from error

    def kind_of_skill(self, name: str) -> Kind:
        """A skill that exists (shipped, the person's, or archived) is edited; any other is new."""
        own = self.settings.adapting.skills_dir / name / "SKILL.md"
        return Kind.SKILL_EDIT if name in skills_of(self.settings) or own.exists() else Kind.NEW_SKILL

    def record(self, prepared: dict[str, Any], state: str, where: dict[str, Any]) -> dict[str, Any]:
        """Keeps a prepared change as [state] (proposed, or applied once `apply` ran), with where it came from."""
        change = {"id": secrets.token_hex(4), **prepared, "state": state, "made": self.now(), **where}
        return self._save(change)

    def propose(self, prepared: dict[str, Any], where: dict[str, Any]) -> dict[str, Any]:
        return self.record(prepared, "proposed", where)

    def make(self, prepared: dict[str, Any], where: dict[str, Any]) -> dict[str, Any]:
        """Applies a change at once (the person chose adapt) and keeps it as applied."""
        change = self.record(prepared, "proposed", where)
        return self._apply(change, by=prepared["by"])

    # --- applying and undoing -------------------------------------------------------------------------------------------

    def _raw(self, agent_id: str) -> Any:
        """The agent's own manifest, before its history: the shipped one for the core agent, the hire's copy otherwise."""
        return self.agents.templates.get(agent_id) if self.agents.is_core(agent_id) else self.agents._hired().get(agent_id)

    def _agent_now(self, agent_id: str) -> dict[str, Any]:
        agent = self.agents.get(agent_id)
        raw = self._raw(agent_id)
        if agent is None or raw is None:
            raise ChangeError(f"the agent {agent_id} is not the person's any more")
        return {"instructions": agent.instructions, **self.agents.skill_choice(raw)}

    def _agent_original(self, agent_id: str) -> dict[str, Any]:
        """How an agent was before anything changed it this way: its manifest's own instructions and skills."""
        agent = self.agents.get(agent_id)
        assert agent is not None
        raw = self.agents.shipped.get(agent_id) if self.agents.is_core(agent_id) else self.agents._hired().get(agent_id)
        raw = raw or agent
        return {"instructions": raw.instructions, "skills": list(raw.skills)}

    def _push_agent(self, agent_id: str, content: dict[str, Any], by: str, why: str, change: str | None, note: str) -> dict[str, Any]:
        return self.versions.push(f"agent:{agent_id}", content, by, why, change, note, original=self._agent_original(agent_id))

    def _skill_folder(self, name: str) -> Path:
        return self.settings.adapting.skills_dir / name

    def _skill_now(self, name: str) -> dict[str, Any]:
        own = self._skill_folder(name)
        if (own / "SKILL.md").exists():
            return {"text": (own / "SKILL.md").read_text(encoding="utf-8"), "archived": (own / ARCHIVED).exists()}
        shipped = skills_of(self.settings).get(name)
        return {"text": shipped.text() if shipped else "", "archived": shipped is None}

    def _write_skill(self, name: str, content: dict[str, Any]) -> None:
        """Puts a skill's version in the person's folder: its SKILL.md, and the ARCHIVED mark when it is archived."""
        folder = self._skill_folder(name)
        folder.mkdir(parents=True, exist_ok=True)
        if content.get("text"):
            write_atomic(folder / "SKILL.md", str(content["text"]))
        mark = folder / ARCHIVED
        if content.get("archived"):
            write_atomic(mark, self.now() + "\n")
        elif mark.exists():
            mark.unlink()

    def _push_skill(self, name: str, content: dict[str, Any], by: str, why: str, change: str | None, note: str) -> dict[str, Any]:
        before = self._skill_now(name)
        version = self.versions.push(f"skill:{name}", content, by, why, change, note, original=before if before["text"] else None)
        self._write_skill(name, content)
        return version

    def _give_skill(self, agent_id: str, name: str, on: bool | None, by: str, why: str, change: str | None) -> None:
        """Gives [name] to the agent (on), takes it away (off) or leaves it to the agent's choice for every other skill
        (None), as a version of the agent. Taking one away from an agent that has every other skill keeps it out."""
        if self.agents.get(agent_id) is None:
            return
        now = self._agent_now(agent_id)
        skills = [s for s in now["skills"] if s != name] + ([name] if on else [])
        off = [s for s in now["skills_off"] if s != name] + ([name] if on is False and now["skills_others"] else [])
        if skills != now["skills"] or off != now["skills_off"]:
            note = "skill_added" if on else "skill_removed" if on is False else "skill_default"
            self._push_agent(agent_id, {**now, "skills": skills, "skills_off": off}, by, why, change, note)

    def _mine(self, agent_id: str) -> Any:
        agent = self.agents.get(agent_id)
        if agent is None or self._raw(agent_id) is None:
            raise ChangeError(f"there is no agent {agent_id} among the person's", 404)
        return agent

    def set_skill(self, agent_id: str, name: str, on: bool | None, by: str = "person") -> dict[str, Any]:
        """The person gives one skill to an agent, takes it away, or (None) leaves it to the agent's choice for every other
        skill. Kept as a version of the agent, like a change an agent makes, and answered as the agent shows it now."""
        self._mine(agent_id)
        if on is not None and name not in skills_of(self.settings):
            raise ChangeError(f"there is no skill called {name}", 404)
        self._give_skill(agent_id, name, on, by, "by_hand", None)
        has = name in self._mine(agent_id).skills
        if on is not None and has is not on:
            raise ChangeError("the skill was kept but the agent does not show it", 500)
        return self.agents.skill_access(self._raw(agent_id))

    def set_skill_others(self, agent_id: str, on: bool, by: str = "person") -> dict[str, Any]:
        """Whether the agent has every skill the person did not give or take away one by one, skills made later included."""
        self._mine(agent_id)
        now = self._agent_now(agent_id)
        if now["skills_others"] is not on:
            self._push_agent(agent_id, {**now, "skills_others": on}, by, "by_hand", None, "skills_others")
        if self.agents.skill_choice(self._raw(agent_id))["skills_others"] is not on:
            raise ChangeError("the choice was kept but the agent does not show it", 500)
        return self.agents.skill_access(self._raw(agent_id))

    def write_skill(self, name: str, description: str, body: str, agents: list[str] | None = None, language: str | None = None) -> dict[str, Any]:
        """A skill the person writes or edits by hand: new when no skill has the name, an edit otherwise (a shipped one gets
        the person's own copy, which wins over it). Recorded as a change made by the person, with its diff and history, as
        an agent's change is, and answered with the skill as it is read back."""
        kind = self.kind_of_skill(name)
        # A shipped skill's description shown in the person's language and left as it was is the shipped one: the agents
        # keep reading it as it ships, and only a description the person really changed becomes theirs.
        shipped = load_skills(self.settings.skills_dir).get(name)
        if shipped is not None and description.strip() == shipped_skill_words(name, shipped.description, shipped.description, language)[1].strip():
            current = skills_of(self.settings).get(name)
            description = current.description if current is not None else shipped.description
        why = self.words(language).get("by_hand", "by hand")
        prepared = self.prepare(kind, {"name": name, "description": description, "body": body, "why": why, "agents": agents or []}, "person")
        self.make(prepared, {})
        return self.skill(name)

    def _apply(self, change: dict[str, Any], by: str) -> dict[str, Any]:
        if change.get("state") != "proposed":
            raise ChangeError("that change was already decided")
        kind = Kind(change["kind"])
        subject = str(change["subject"])
        content = change["content"]
        why = str(change.get("why") or "")
        if kind is Kind.NEW_AGENT:
            if self.agents.taken(subject):
                raise ChangeError(f"there is already an agent called {subject}")
            manifest = AgentManifest.model_validate({**content, "autonomy": Autonomy(), "grants": [Grant(tool="weather_forecast", permission=Permission.ALLOW)] if "weather_forecast" in content.get("tools", []) else []})
            write_atomic(self.agents.made_dir / f"{subject}.json", manifest.model_dump_json(indent=2, exclude={"access"}) + "\n")
            try:
                self.agents.hire(subject)
            except AgentError as error:
                raise ChangeError(str(error)) from error
            version = self._push_agent(subject, {"instructions": manifest.instructions, "skills": list(manifest.skills)}, by, why, change["id"], "made")
        elif kind is Kind.AGENT_INSTRUCTIONS:
            now = self._agent_now(subject)
            version = self._push_agent(subject, {**now, "instructions": content["instructions"]}, by, why, change["id"], "applied")
        elif kind is Kind.ROUTINE_EDIT:
            # A routine keeps no history of its own: the change keeps what it was before, and undo puts that back.
            self._set_routine(subject, content["after"])
            version = {"version": None}
        elif kind is Kind.NEW_SKILL:
            if (self._skill_folder(subject) / "SKILL.md").exists() or subject in skills_of(self.settings):
                raise ChangeError(f"there is already a skill called {subject}")
            version = self._push_skill(subject, {"text": content["text"], "archived": False}, by, why, change["id"], "made")
            for agent_id in content.get("agents") or []:
                self._give_skill(agent_id, subject, True, by, why, change["id"])
        else:
            version = self._push_skill(subject, {"text": content["text"], "archived": False}, by, why, change["id"], "applied")
        change = {**change, "state": "applied", "decided": self.now(), "decided_by": by, "version": version["version"]}
        saved = self._save(change)
        self._check(saved)
        return saved

    def _check(self, change: dict[str, Any]) -> None:
        """What the person will see is what the change says: read back the piece it changed."""
        kind = Kind(change["kind"])
        subject = change["subject"]
        if kind is Kind.NEW_AGENT:
            ok = self.agents.get(subject) is not None
        elif kind is Kind.AGENT_INSTRUCTIONS:
            agent = self.agents.get(subject)
            ok = agent is not None and agent.instructions == change["content"]["instructions"]
        elif kind is Kind.ROUTINE_EDIT:
            ok = self._routine_values(self._routine(subject)) == change["content"]["after"]
        else:
            skill = skills_of(self.settings).get(subject)
            ok = skill is not None and skill.text() == change["content"]["text"]
        if not ok:
            raise ChangeError("the change was kept but the piece does not show it", 500)

    def decide(self, change_id: str, approve: bool) -> dict[str, Any]:
        """The person's answer to a proposal: approved, it applies now; declined, nothing changes and it stays declined."""
        change = self.get(change_id)
        if change.get("state") != "proposed":
            raise ChangeError("that change was already decided")
        if approve:
            return self._apply(change, by="person")
        return self._save({**change, "state": "declined", "decided": self.now(), "decided_by": "person"})

    def undo(self, change_id: str) -> dict[str, Any]:
        """Takes an applied change back: the piece returns to the version before it (added as a new version), an agent it
        made is let go and its template archived, a skill it made is archived. Nothing is deleted."""
        change = self.get(change_id)
        if change.get("state") != "applied":
            raise ChangeError("only a change that was made can be undone")
        kind = Kind(change["kind"])
        subject = str(change["subject"])
        why = f"undo:{change_id}"
        if kind is Kind.NEW_AGENT:
            if self.agents.get(subject) is not None:
                self.agents.release(subject)
            made = self.agents.made_dir / f"{subject}.json"
            if made.exists():
                archived = self.agents.made_dir / "archived"
                archived.mkdir(parents=True, exist_ok=True)
                made.replace(archived / made.name)
        elif kind is Kind.ROUTINE_EDIT:
            self._set_routine(subject, change["content"]["before"])
        elif kind is Kind.AGENT_INSTRUCTIONS:
            before = self.versions.version(f"agent:{subject}", max(int(change["version"]) - 1, 0))["content"]
            self._push_agent(subject, {**self._agent_now(subject), "instructions": before["instructions"]}, "person", why, change_id, "undo")
        elif kind is Kind.NEW_SKILL:
            self._push_skill(subject, {**self._skill_now(subject), "archived": True}, "person", why, change_id, "undo")
            for agent_id in change["content"].get("agents") or []:
                self._give_skill(agent_id, subject, False, "person", why, change_id)
        else:
            before = self.versions.version(f"skill:{subject}", max(int(change["version"]) - 1, 0))["content"]
            self._push_skill(subject, {"text": before["text"], "archived": bool(before.get("archived"))}, "person", why, change_id, "undo")
        return self._save({**change, "state": "undone", "undone": self.now()})

    # --- history -------------------------------------------------------------------------------------------------------

    def history(self, subject: str) -> list[dict[str, Any]]:
        try:
            return self.versions.history(subject)
        except VersionError as error:
            raise ChangeError(str(error), 404) from error

    def restore(self, subject: str, number: int) -> dict[str, Any]:
        """Takes a piece back to any earlier version, as a new version, so the history keeps everything."""
        try:
            content = self.versions.version(subject, number)["content"]
        except VersionError as error:
            raise ChangeError(str(error), 404) from error
        kind, name = subject.split(":", 1)
        if kind == "agent":
            if self.agents.get(name) is None:
                raise ChangeError(f"the agent {name} is not the person's any more")
            return self._push_agent(name, dict(content), "person", f"restore:{number}", None, "restored")
        return self._push_skill(name, {"text": content["text"], "archived": bool(content.get("archived"))}, "person", f"restore:{number}", None, "restored")

    def archive(self, name: str, by: str = "person") -> dict[str, Any]:
        """Archives a skill: no agent sees it, and it stays with its whole history."""
        now = self._skill_now(name)
        if not now["text"]:
            raise ChangeError(f"there is no skill called {name}", 404)
        return self._push_skill(name, {**now, "archived": True}, by, "archive", None, "archived")

    def _every_skill(self) -> tuple[dict[str, Any], dict[str, Any]]:
        shipped = load_skills(self.settings.skills_dir)
        return {**shipped, **load_skills(self.settings.adapting.skills_dir, archived=True)}, shipped

    def _skill_row(self, name: str, skill: Any, shipped: dict[str, Any], holders: dict[str, list[str]], language: str | None = None) -> dict[str, Any]:
        title, description = shipped_skill_words(name, skill.description, shipped[name].description if name in shipped else None, language)
        return {
            "name": name,
            "title": title,
            "description": description,
            "archived": (skill.folder / ARCHIVED).exists(),
            "own": skill.folder.is_relative_to(self.settings.adapting.skills_dir),
            "shipped": name in shipped,
            "agents": [a for a, has in holders.items() if name in has],
            "versions": len(self.versions.history(f"skill:{name}")),
        }

    def _holders(self) -> dict[str, list[str]]:
        return {a: (self.agents.get(a).skills if self.agents.get(a) else []) for a in self.agents.mine()}

    def skills(self, language: str | None = None) -> list[dict[str, Any]]:
        """Every skill, shipped or the person's, archived ones included, with who has it. `own` is one in the person's
        folder (theirs, or their copy of a shipped one), `shipped` one that ships with the server."""
        found, shipped = self._every_skill()
        holders = self._holders()
        return [self._skill_row(n, s, shipped, holders, language) for n, s in sorted(found.items())]

    def skill(self, name: str, language: str | None = None) -> dict[str, Any]:
        """One skill as the phone shows it to read and edit: its row and its guide (SKILL.md without the front matter)."""
        found, shipped = self._every_skill()
        skill = found.get(name)
        if skill is None:
            raise ChangeError(f"there is no skill called {name}", 404)
        return {**self._skill_row(name, skill, shipped, self._holders(), language), "body": skill.body()}

    # --- how a change reads to the person -------------------------------------------------------------------------------

    def words(self, language: str | None) -> dict[str, str]:
        table = self.settings.adapting.words
        return {**table.get("en", {}), **table.get(language_code(language), {})}

    def shown(self, change: dict[str, Any], language: str | None) -> dict[str, Any]:
        """A change as the phone shows it: its title in the person's words, why, the diff and what can be done with it."""
        words = self.words(language)
        name = change.get("name") or change["subject"]
        if change["kind"] in (Kind.NEW_SKILL.value, Kind.SKILL_EDIT.value):
            # A skill that ships with Medra is named by its title in the person's language ("Creador de apps").
            name = shipped_skill_words(str(change["subject"]), "", None if str(change["subject"]) not in load_skills(self.settings.skills_dir) else "", language)[0] or name
        title = words.get(change["kind"], change["kind"]).format(name=name)
        actions = ["approve", "decline"] if change["state"] == "proposed" else ["undo"] if change["state"] == "applied" else []
        agent = self.agents.get(str(change.get("by") or ""))
        return {
            "id": change["id"],
            "kind": change["kind"],
            "subject": change["subject"],
            "name": change.get("name"),
            "title": title,
            "why": change.get("why", ""),
            "diff": change.get("diff") or {"removed": [], "added": [], "more": 0},
            "state": change["state"],
            "actions": actions,
            "by": change.get("by"),
            "by_name": agent.name if agent else change.get("by"),
            "by_icon": agent.icon if agent else "bot",
            "made": change.get("made"),
            "decided": change.get("decided"),
            "conversation": change.get("conversation"),
        }

