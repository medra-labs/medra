"""Skills: know-how an agent loads when a task needs it, as in Claude Code.

A skill is a folder with a `SKILL.md` and, if it needs them, more files under `references/`. `SKILL.md` starts with a
short front matter that gives its `name` and a one-line `description`. An agent sees only that line for each skill it
has (in its system prompt), and reads the rest with the `skill_read` tool when the job calls for it, so a long guide
costs nothing until it is used. A skill runs nothing by itself.
"""

import re
from dataclasses import dataclass
from pathlib import Path

FRONT = re.compile(r"\A---\s*\n(.*?)\n---\s*\n?", re.DOTALL)
NAME = re.compile(r"^[a-z0-9][a-z0-9-]{0,63}$")


@dataclass(frozen=True)
class Skill:
    name: str
    description: str
    folder: Path

    def body(self) -> str:
        """SKILL.md without its front matter."""
        return FRONT.sub("", (self.folder / "SKILL.md").read_text(encoding="utf-8"), count=1).strip()

    def references(self) -> list[str]:
        """The files under `references/`, by their path inside the skill (`references/sectors.md`)."""
        root = self.folder / "references"
        if not root.is_dir():
            return []
        return sorted(str(p.relative_to(self.folder)) for p in root.rglob("*") if p.is_file() and not p.is_symlink())

    def read(self, file: str | None = None) -> str | None:
        """SKILL.md, or one of its references by the path `references()` gives. None for anything else."""
        if not file or file == "SKILL.md":
            return self.body()
        return (self.folder / file).read_text(encoding="utf-8") if file in self.references() else None


def front_matter(text: str) -> dict[str, str]:
    """The `key: value` lines between the two `---` at the top of a SKILL.md. Only plain one-line values are read."""
    found = FRONT.match(text)
    if not found:
        return {}
    out: dict[str, str] = {}
    for line in found.group(1).splitlines():
        key, sep, value = line.partition(":")
        if sep and key.strip() and not line.startswith((" ", "\t")):
            out[key.strip()] = value.strip().strip("\"'")
    return out


def load_skills(folder: Path) -> dict[str, Skill]:
    """Every skill in [folder], by name. A folder with no SKILL.md, no description or a name that is not its folder's is left out."""
    if not folder.is_dir():
        return {}
    found: dict[str, Skill] = {}
    for sub in sorted(p for p in folder.iterdir() if p.is_dir()):
        file = sub / "SKILL.md"
        if not file.is_file():
            continue
        meta = front_matter(file.read_text(encoding="utf-8"))
        name, description = meta.get("name", ""), meta.get("description", "")
        if name != sub.name or not NAME.match(name) or not description:
            continue
        found[name] = Skill(name, description, sub)
    return found


def listing(skills: dict[str, Skill], names: list[str]) -> str:
    """The lines an agent sees for the skills it has: `- name: description`, in the order its manifest lists them."""
    return "\n".join(f"- {skills[n].name}: {skills[n].description}" for n in names if n in skills)
