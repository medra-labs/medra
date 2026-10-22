"""Skills: know-how an agent loads when a task needs it, as in Claude Code.

A skill is a folder with a `SKILL.md` and, if it needs them, more files under `references/`. `SKILL.md` starts with a
short front matter that gives its `name` and a one-line `description`. An agent sees only that line for each skill it
has (in its system prompt), and reads the rest with the `skill_read` tool when the job calls for it, so a long guide
costs nothing until it is used. A skill runs nothing by itself.

Skills come from two folders: the ones that ship with the backend (`skills_dir`) and the person's own (`adapting.skills_dir`),
made or changed by the system under the person's setting (adapt/). The person's one wins over a shipped one of the same
name and keeps the shipped references it did not replace. A skill the person archived has an `ARCHIVED` file in its folder:
it is kept, never removed, and no agent sees it.
"""

import re
from dataclasses import dataclass
from pathlib import Path

FRONT = re.compile(r"\A---\s*\n(.*?)\n---\s*\n?", re.DOTALL)
NAME = re.compile(r"^[a-z0-9][a-z0-9-]{0,63}$")


ARCHIVED = "ARCHIVED"


@dataclass(frozen=True)
class Skill:
    name: str
    description: str
    folder: Path
    # The shipped skill this one replaces, whose references it keeps.
    base: Path | None = None

    def body(self) -> str:
        """SKILL.md without its front matter."""
        return FRONT.sub("", (self.folder / "SKILL.md").read_text(encoding="utf-8"), count=1).strip()

    def references(self) -> list[str]:
        """The files under `references/`, by their path inside the skill (`references/sectors.md`)."""
        return sorted(set(self._files(self.folder)) | (set(self._files(self.base)) if self.base else set()))

    @staticmethod
    def _files(folder: Path) -> list[str]:
        root = folder / "references"
        if not root.is_dir():
            return []
        return [str(p.relative_to(folder)) for p in root.rglob("*") if p.is_file() and not p.is_symlink()]

    def text(self) -> str:
        """SKILL.md as it is, front matter included."""
        return (self.folder / "SKILL.md").read_text(encoding="utf-8")

    def read(self, file: str | None = None) -> str | None:
        """SKILL.md, or one of its references by the path `references()` gives. None for anything else."""
        if not file or file == "SKILL.md":
            return self.body()
        if file not in self.references():
            return None
        own = self.folder / file
        return (own if own.is_file() else (self.base or self.folder) / file).read_text(encoding="utf-8")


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


def load_skills(folder: Path, archived: bool = False) -> dict[str, Skill]:
    """Every skill in [folder], by name. A folder with no SKILL.md, no description or a name that is not its folder's is
    left out, and so is an archived one unless [archived]."""
    if not folder.is_dir():
        return {}
    found: dict[str, Skill] = {}
    for sub in sorted(p for p in folder.iterdir() if p.is_dir()):
        file = sub / "SKILL.md"
        if not file.is_file() or ((sub / ARCHIVED).exists() and not archived):
            continue
        meta = front_matter(file.read_text(encoding="utf-8"))
        name, description = meta.get("name", ""), meta.get("description", "")
        if name != sub.name or not NAME.match(name) or not description:
            continue
        found[name] = Skill(name, description, sub)
    return found


def archived_names(folder: Path) -> set[str]:
    return {p.parent.name for p in folder.glob(f"*/{ARCHIVED}")} if folder.is_dir() else set()


def all_skills(shipped: Path, own: Path | None) -> dict[str, Skill]:
    """The skills agents can load now: the shipped ones and the person's own, theirs winning by name, without the archived."""
    found = load_skills(shipped)
    if own is None:
        return found
    for name in archived_names(own):
        found.pop(name, None)
    for name, skill in load_skills(own).items():
        base = found[name].folder if name in found and found[name].base is None else None
        found[name] = Skill(skill.name, skill.description, skill.folder, base)
    return found


def skills_of(settings) -> dict[str, Skill]:  # type: ignore[no-untyped-def]
    """The skills of a server's settings, read now: a skill made or changed a moment ago is there."""
    return all_skills(settings.skills_dir, settings.adapting.skills_dir)


def listing(skills: dict[str, Skill], names: list[str]) -> str:
    """The lines an agent sees for the skills it has: `- name: description`, in the order its manifest lists them."""
    return "\n".join(f"- {skills[n].name}: {skills[n].description}" for n in names if n in skills)
