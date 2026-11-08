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


class Step(Strict):
    """One step of a prompt, drawn in the library: who does it, an icon, and a few words in each language."""

    by: Literal["you", "assistant"]
    icon: str
    text: dict[str, str]


class LibraryEntry(Strict):
    id: str = Field(pattern=r"^[a-z][a-z0-9-]*$")
    kind: Literal["app", "widget", "prompt"]
    name: dict[str, str] = Field(description="The name by language; English is always there.")
    summary: str = Field(description="What it is, in one line, in English.")
    icon: str
    fits: list[str] = Field(description="The kinds of app it is a base for; `*` fits any.")
    reads: list[str]
    keeps: list[str]
    unlocks: list[str]
    slots: list[Slot]
    needs: list[str] = Field(description="What it asks for beyond its own data: a tool, or `network:<host>`. Shown before it is added.")
    source: str = Field(description="Where it comes from: `template:<id>`, `piece:<kind>` or `prompt:<id>`.")
    steps: list[Step] = Field(default_factory=list, description="For a prompt: the steps it takes, drawn as a diagram.")
    prompt: dict[str, str] = Field(default_factory=dict, description="For a prompt: the text to give an assistant, by language; empty for the rest.")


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


# The generic pieces of the home (apps/android ui/home/GenericPieces.kt): ones that need no app and no agent. They are not
# templates, so they are listed here; the phone's registry and this list name the same kinds (test_library checks it).
GENERIC_PIECES: list[LibraryEntry] = [
    LibraryEntry(
        id="piece-image", kind="widget", name={"en": "Image", "es": "Imagen"}, icon="image", fits=["*"], reads=[], keeps=["The picture, on your phone"],
        summary="A photo of yours on the home, in any size, with rounded corners like the other widgets.",
        unlocks=["A photo on the home", "Fill the piece or show all of it"], needs=[], source="piece:image",
        slots=[Slot(name="fit", label="Fill or show all", kind="choice", default="fill", options=["fill", "fit"])],
    ),
    LibraryEntry(
        id="piece-clock", kind="widget", name={"en": "Clock", "es": "Reloj"}, icon="clock", fits=["*"], reads=[], keeps=[],
        summary="The time, large, following the phone's 12 or 24 hour setting.",
        unlocks=["A big clock on the home"], needs=[], source="piece:clock",
        slots=[Slot(name="color", label="Colour", kind="text", default="")],
    ),
    LibraryEntry(
        id="piece-text", kind="widget", name={"en": "Text", "es": "Texto"}, icon="type", fits=["*"], reads=[], keeps=["Your words, on your phone"],
        summary="A line or two of your own words on the home.",
        unlocks=["A phrase, a reminder or a name on the home"], needs=[], source="piece:text",
        slots=[Slot(name="text", label="Your words", kind="text", default=""), Slot(name="align", label="Alignment", kind="choice", default="start", options=["start", "center", "end"])],
    ),
    LibraryEntry(
        id="piece-counter", kind="widget", name={"en": "Counter", "es": "Contador"}, icon="hash", fits=["*"], reads=[], keeps=["The count, on your phone"],
        summary="A number that goes up by one with each tap, with a name if you give it one.",
        unlocks=["Count glasses, pages or days on the home"], needs=[], source="piece:counter",
        slots=[Slot(name="text", label="Name", kind="text", default="")],
    ),
]

PROMPTS = [
    LibraryEntry(
        id="prompt-tidy-home", kind="prompt", name={"en": "Tidy my home", "es": "Ordena mi inicio"}, icon="layout-template", fits=["*"], reads=[], keeps=[],
        summary="Asks the assistant to propose a tidier, nicer home screen and, once you agree, to build it.",
        unlocks=["It asks what style, colours and photos you like first", "Apps grouped by what they are for or by colour", "A clock, a note or a counter where they help"], needs=["phone_home_add", "phone_home_remove"], source="prompt:tidy-home", slots=[],
        steps=[
            Step(by="you", icon="heart", text={"en": "You say what you like", "es": "Dices qué te gusta"}),
            Step(by="assistant", icon="eye", text={"en": "It looks at your home", "es": "Mira tu inicio"}),
            Step(by="assistant", icon="layout-template", text={"en": "It shows a plan", "es": "Te enseña un plan"}),
            Step(by="you", icon="check", text={"en": "You say yes", "es": "Dices que sí"}),
            Step(by="assistant", icon="sparkles", text={"en": "It builds it, piece by piece", "es": "Lo monta pieza a pieza"}),
        ],
        prompt={
            "en": "Help me give my home screen a look I like. First ask me, in a couple of short questions, what style attracts me (for example calm and minimal, dark, colourful, photographic), which colours I like and whether I have photos or themes I would like to see there. Then look at my home screen and propose a plan before you change anything: which apps go together by what they are for or by colour, which pieces (a clock, a note, a counter, a picture of mine) would help, and the colours that fit. Show me the plan and wait for my yes. Then put the pieces on one at a time with the home actions, and tell me what is really there afterwards.",
            "es": "Ayúdame a darle a mi pantalla de inicio un aspecto que me guste. Primero pregúntame, en un par de preguntas cortas, qué estilo me atrae (por ejemplo tranquilo y minimalista, oscuro, colorido, fotográfico), qué colores me gustan y si tengo fotos o temas que me gustaría ver ahí. Después mira mi inicio y propón un plan antes de cambiar nada: qué apps van juntas por para qué sirven o por color, qué piezas (un reloj, una nota, un contador, una foto mía) vendrían bien y los colores que encajan. Enséñame el plan y espera mi sí. Después ve poniendo las piezas de una en una con las acciones del inicio, y dime al final lo que hay de verdad.",
        },
    ),
]


def build_index(templates: dict[str, AppTemplate] | None = None) -> LibraryIndex:
    """Every template a person may choose (the ones the list, the agents' catalogue and the maker offer) that is not tied to one system, by id."""
    found = load_templates() if templates is None else templates
    apps = [entry_of(t) for _, t in sorted(found.items()) if t.listed and t.in_library]
    return LibraryIndex(entries=sorted(apps + GENERIC_PIECES + PROMPTS, key=lambda e: e.id))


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
