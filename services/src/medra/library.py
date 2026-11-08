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
    ask: dict[str, str] = Field(default_factory=dict, description="An example request that gets it, by language: what the Copy button gives for an app or a piece. Empty for a prompt, which is itself the text.")
    prompt: dict[str, str] = Field(default_factory=dict, description="For a prompt: the text to give an assistant, by language; empty for the rest.")


class LibraryIndex(Strict):
    version: int = VERSION
    entries: list[LibraryEntry]


def entry_of(template: AppTemplate) -> LibraryEntry:
    names = {"en": template.name}
    for lang, locale in sorted(template.locales.items()):
        if locale.name:
            names[lang] = locale.name
    asks = {"en": template.ask} if template.ask else {}
    asks |= {lang: locale.ask for lang, locale in sorted(template.locales.items()) if locale.ask}
    return LibraryEntry(
        id=template.id,
        kind="widget" if template.view == "widget" else "app",
        name=names,
        ask=asks,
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
        ask={"en": "Put one of my photos on my home as a big picture", "es": "Pon una foto mía en mi inicio como imagen grande"}, summary="A photo of yours on the home, in any size, with rounded corners like the other widgets.",
        unlocks=["A photo on the home", "Fill the piece or show all of it"], needs=[], source="piece:image",
        slots=[Slot(name="fit", label="Fill or show all", kind="choice", default="fill", options=["fill", "fit"])],
    ),
    LibraryEntry(
        id="piece-clock", kind="widget", name={"en": "Clock", "es": "Reloj"}, icon="clock", fits=["*"], reads=[], keeps=[],
        ask={"en": "Put a big clock on my home", "es": "Pon un reloj grande en mi inicio"}, summary="The time, large, following the phone's 12 or 24 hour setting.",
        unlocks=["A big clock on the home"], needs=[], source="piece:clock",
        slots=[Slot(name="color", label="Colour", kind="text", default="")],
    ),
    LibraryEntry(
        id="piece-text", kind="widget", name={"en": "Text", "es": "Texto"}, icon="type", fits=["*"], reads=[], keeps=["Your words, on your phone"],
        ask={"en": "Put a note on my home that says: call the dentist", "es": "Pon en mi inicio una nota que diga: llamar al dentista"}, summary="A line or two of your own words on the home.",
        unlocks=["A phrase, a reminder or a name on the home"], needs=[], source="piece:text",
        slots=[Slot(name="text", label="Your words", kind="text", default=""), Slot(name="align", label="Alignment", kind="choice", default="start", options=["start", "center", "end"])],
    ),
    LibraryEntry(
        id="piece-counter", kind="widget", name={"en": "Counter", "es": "Contador"}, icon="hash", fits=["*"], reads=[], keeps=["The count, on your phone"],
        ask={"en": "Put a counter called Water on my home", "es": "Pon en mi inicio un contador que se llame Agua"}, summary="A number that goes up by one with each tap, with a name if you give it one.",
        unlocks=["Count glasses, pages or days on the home"], needs=[], source="piece:counter",
        slots=[Slot(name="text", label="Name", kind="text", default="")],
    ),
]

PROMPTS = [
    LibraryEntry(
        id="prompt-calm-home", kind="prompt", name={"en": "A calm home", "es": "Un inicio tranquilo"}, icon="moon", fits=["*"], reads=[], keeps=[],
        summary="Strips the home down to the time, one line of your own and the few apps you really use.",
        unlocks=["A large clock and one note", "Only the apps you open every day", "The rest one swipe away"], needs=[], source="prompt:calm-home", slots=[],
        prompt={
            "en": "Help me make my home screen calm. Ask me which few apps I really open every day, and whether there is one line I would like to see there (a reminder, a word). Then propose a plan before you change anything: a large clock, that one line, and only those apps, with everything else left in the drawer and not removed from the phone. Show me the plan and wait for my yes, then do it one piece at a time and tell me what is really there.",
            "es": "Ayúdame a que mi pantalla de inicio sea tranquila. Pregúntame qué pocas apps abro de verdad cada día, y si hay una línea que me gustaría ver ahí (un recordatorio, una palabra). Después propón un plan antes de cambiar nada: un reloj grande, esa línea y solo esas apps, dejando todo lo demás en el cajón sin quitarlo del móvil. Enséñame el plan y espera mi sí; luego hazlo pieza a pieza y dime al final lo que hay de verdad.",
        },
    ),
    LibraryEntry(
        id="prompt-colour-home", kind="prompt", name={"en": "Apps by colour", "es": "Apps por colores"}, icon="palette", fits=["*"], reads=[], keeps=[],
        summary="Arranges the apps you have on the home by their colour, so each row reads as a gradient.",
        unlocks=["Rows that flow from one colour to the next", "Nothing installed, removed or renamed", "One page, so it can be seen at a glance"], needs=[], source="prompt:colour-home", slots=[],
        prompt={
            "en": "Help me arrange the apps on my home screen by colour. Look at which apps are on it and say how you would group them (warm to cool, or by family), then wait for my yes before moving anything. Only move what is already on the home: do not install, remove or rename anything. Move one at a time and tell me at the end what is really there.",
            "es": "Ayúdame a ordenar por colores las apps de mi pantalla de inicio. Mira cuáles hay y dime cómo las agruparías (de cálidos a fríos, o por familias), y espera mi sí antes de mover nada. Mueve solo lo que ya está en el inicio: no instales, quites ni cambies el nombre de nada. Hazlo una a una y dime al final lo que hay de verdad.",
        },
    ),
    LibraryEntry(
        id="prompt-my-home", kind="prompt", name={"en": "Make my home mine", "es": "Haz mi inicio mío"}, icon="image", fits=["*"], reads=[], keeps=[],
        summary="Builds a home from what you love: big pictures of your own, the apps' own marks and a folder for each group.",
        unlocks=["Large pictures of what you like, from your photos", "Apps grouped into folders by what they do", "A calm, dark look that stays out of the way"], needs=[], source="prompt:my-home", slots=[],
        prompt={
            "en": "Help me make my home screen feel like mine. Ask me for a few things I love (a character, an album, a place, a colour) and whether I would rather have a dark or a light home. Then propose a plan before you change anything: which of my pictures could sit big on the home, which apps should live in folders by what they do, and which few apps stay out on their own. Show me the plan and wait for my yes, then put it together one piece at a time and tell me what is really there.",
            "es": "Ayúdame a que mi pantalla de inicio sea mía. Pídeme unas pocas cosas que me gustan (un personaje, un disco, un lugar, un color) y si prefiero un inicio oscuro o claro. Después propón un plan antes de cambiar nada: qué fotos mías podrían ir grandes en el inicio, qué apps van en carpetas según lo que hacen y cuáles pocas se quedan sueltas. Enséñame el plan y espera mi sí; luego ve montándolo pieza a pieza y dime al final lo que hay de verdad.",
        },
    ),
    LibraryEntry(
        id="prompt-tidy-home", kind="prompt", name={"en": "Tidy my home", "es": "Ordena mi inicio"}, icon="layout-template", fits=["*"], reads=[], keeps=[],
        summary="Asks the assistant to propose a tidier, nicer home screen and, once you agree, to build it.",
        unlocks=["It asks what style, colours and photos you like first", "Apps grouped by what they are for or by colour", "A clock, a note or a counter where they help"], needs=["phone_home_add", "phone_home_remove"], source="prompt:tidy-home", slots=[],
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
