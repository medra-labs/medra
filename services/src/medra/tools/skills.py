"""The tool that loads a skill into the conversation: the whole guide, or one of its references.

A skill's text may name `{own_hosts}`: it is filled with the person's own hosts as they are now (name, address and the
paths each may reach, never its headers), so know-how for a service on the home network knows where it is. Other names a
skill uses for a setting (the widget templates' breakpoints, `{widget_short}`) come filled by [fills], so what a guide
says follows the settings as they are now."""

from collections.abc import Callable
from typing import Any

from medra.harness.manifest import Effect
from medra.harness.skills import Skill
from medra.tools.registry import ToolEntry, define, says


OWN_HOSTS = "{own_hosts}"


def skill_tools(skills_now: dict[str, Skill] | Callable[[], dict[str, Skill]], own_hosts: Callable[[], str] | None = None, fills: Callable[[], dict[str, str]] | None = None) -> list[ToolEntry]:
    """[skills_now] is the skills, or a way to read them now, so a skill made or changed during a turn is read as it is.
    [own_hosts] says the person's own hosts, for a skill that names `{own_hosts}`."""

    async def read(args: dict[str, Any]) -> str:
        skills = skills_now() if callable(skills_now) else skills_now
        skill = skills.get(str(args.get("name", "")).strip())
        if skill is None:
            return "There is no skill called {}. The skills are: {}.".format(args.get("name"), ", ".join(sorted(skills)) or "none")
        file = str(args.get("file") or "").strip() or None
        text = skill.read(file)
        if text is None:
            return f"The skill {skill.name} has no file {file}. Its files are: SKILL.md, " + ", ".join(skill.references())
        if OWN_HOSTS in text:
            text = text.replace(OWN_HOSTS, (own_hosts() if own_hosts is not None else "") or "none yet")
        for name, value in (fills() if fills is not None else {}).items():
            text = text.replace(name, value)
        refs = skill.references()
        if file is None and refs:
            text += "\n\nMore in this skill, read with skill_read and its `file`: " + ", ".join(refs)
        return text

    return [
        define(
            "skill_read",
            {"en": "Reading a guide", "es": "Leyendo una guía"},
            "Load one of your skills: know-how for a kind of task, such as making an app or a widget. Read it before the task, "
            "and read one of its references (`file`) when the guide points to it. It changes nothing.",
            {"name": {"type": "string", "maxLength": 64}, "file": {"type": "string", "maxLength": 200, "description": "A reference inside the skill, such as references/sectors.md. Empty for the guide itself."}},
            Effect.READ,
            read,
            ["name"],
            describe=says("skill_read", {"name": "name"}),
        )
    ]
