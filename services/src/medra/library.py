"""The library of things Medra can add (docs/plans/library.md): one index that the web page and the agent read.

An entry describes what a person gets from an app template that ships with the backend, in words a person can read:
its name in each language, what it is, what it reads and keeps, what it unlocks, the things the person names when
making it, and what it needs beyond its own data (a tool, a network host). The index is generated from the template
files, so the page and the agent read the same thing and it cannot drift: `python -m medra.library` writes it to
`packages/contract/library/index.json`, and `--check` says whether the file in the repository is current.

An entry carries no one's data. It points at its template by `source` and never copies a program.
"""

import argparse
import json
import sys
from pathlib import Path
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field

from medra.apps.template import AppTemplate, load_templates

INDEX = Path(__file__).parents[3] / "packages" / "contract" / "library" / "index.json"
VERSION = 1


class Strict(BaseModel):
    model_config = ConfigDict(extra="forbid")


class Slot(Strict):
    """One thing the person names when it is made."""

    name: str
    label: str
    kind: Literal["text", "number", "choice", "date", "time"]
    default: str | float
    options: list[str] = Field(default_factory=list)


class LibraryEntry(Strict):
    id: str = Field(pattern=r"^[a-z][a-z0-9-]*$")
    kind: Literal["app", "widget"]
    name: dict[str, str] = Field(description="The name by language; English is always there.")
    summary: str = Field(description="What it is, in one line, in English.")
    icon: str
    fits: list[str] = Field(description="The kinds of app it is a base for; `*` fits any.")
    reads: list[str]
    keeps: list[str]
    unlocks: list[str]
    slots: list[Slot]
    needs: list[str] = Field(description="What it asks for beyond its own data: a tool, or `network:<host>`. Shown before it is added.")
    source: str = Field(description="Where it comes from: `template:<id>`.")


class LibraryIndex(Strict):
    version: int = VERSION
    entries: list[LibraryEntry]


def entry_of(template: AppTemplate) -> LibraryEntry:
    names = {"en": template.name}
    for lang, locale in sorted(template.locales.items()):
        if locale.name:
            names[lang] = locale.name
    return LibraryEntry(
        id=template.id,
        kind="widget" if template.view == "widget" else "app",
        name=names,
        summary=template.description,
        icon=template.icon,
        fits=list(template.fits),
        reads=list(template.reads),
        keeps=list(template.keeps),
        unlocks=list(template.unlocks),
        slots=[Slot(name=p.name, label=p.label, kind=p.kind, default=p.default, options=list(p.options)) for p in template.params],
        needs=list(template.tools),
        source=f"template:{template.id}",
    )


def build_index(templates: dict[str, AppTemplate] | None = None) -> LibraryIndex:
    """Every template a person may choose (the ones the list, the agents' catalogue and the maker offer) that is not tied to one system, by id."""
    found = load_templates() if templates is None else templates
    return LibraryIndex(entries=[entry_of(t) for _, t in sorted(found.items()) if t.listed and t.in_library])


def search(index: LibraryIndex, query: str, limit: int = 5) -> list[LibraryEntry]:
    """The entries that carry every word of the query in a name, the summary, what they unlock or what they fit; best match first."""
    words = query.lower().split()
    scored: list[tuple[int, str, LibraryEntry]] = []
    for e in index.entries:
        names = " ".join(e.name.values()).lower()
        rest = " ".join([e.summary, *e.unlocks, *e.fits, *(s.label for s in e.slots)]).lower()
        if not words or not all(w in names or w in rest for w in words):
            continue
        scored.append((-sum(w in names for w in words), e.id, e))
    return [e for _, _, e in sorted(scored)][:limit]


def render(index: LibraryIndex) -> str:
    return json.dumps(index.model_dump(mode="json"), ensure_ascii=False, indent=2) + "\n"


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(prog="python -m medra.library", description="Write the library index, or check it is current.")
    parser.add_argument("--check", action="store_true", help="Do not write: exit 1 if the file in the repository is not what the templates give.")
    args = parser.parse_args(argv)
    text = render(build_index())
    if args.check:
        current = INDEX.read_text(encoding="utf-8") if INDEX.exists() else ""
        if current != text:
            print(f"{INDEX} is not current: run `python -m medra.library`.", file=sys.stderr)
            return 1
        return 0
    INDEX.parent.mkdir(parents=True, exist_ok=True)
    INDEX.write_text(text, encoding="utf-8")
    print(f"{len(build_index().entries)} entries in {INDEX}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
