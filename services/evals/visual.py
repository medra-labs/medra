"""How visual the answers are. Asks the running backend a spread of requests and measures what comes back: is there a
screen, which pieces it uses, whether something that can be seen comes with a picture (find, image or a photo), whether a
comparison draws its rows of figures as bars, whether things that could open a page of their own (a place, a film, a
product with its picture) carry @Open, and how many words stand outside the screen. The reader of the library checks
that every screen is valid and names the comparison rows that start with numbers but stay words. Tables and comparisons are
pieces like any other: they are counted, not flagged. It prints a table and a summary; a flag marks something to read and
weigh against docs/DESIGN.md, not a broken rule. Compare runs before and after a prompt change.

    uv run python -m evals.visual [--url http://127.0.0.1:8000] [--only name,name] [--jobs 4] [--out report.json]
"""

import argparse
import asyncio
import json
import re
import subprocess
from collections import Counter
from pathlib import Path

import httpx

from medra.settings import ROOT

LIBRARY = ROOT / "packages" / "library"
FENCE = re.compile(r"```openui-lang\n(.*?)(?:```|\Z)", re.DOTALL)
PIECE = re.compile(r"=\s*([A-Z][A-Za-z]+)\(")
WORDS_OUTSIDE = 70  # more words than this outside the screen is a long answer

# (name, message, expects) where expects is "picture" for a screen about something that can be seen, "screen" for
# something to show, "text" for a short reply, "either".
PROMPTS: list[tuple[str, str, str]] = [
    # things to look at and choose
    ("product", "qué es una whoop y merece la pena", "picture"),
    ("buy shoes", "quiero comprarme unas zapatillas para correr", "picture"),
    ("compare phones", "iphone 15 o pixel 8, cuál me compro", "picture"),
    ("buy headphones", "auriculares con cancelación de ruido baratos", "picture"),
    ("buy a bike", "quiero empezar con una bici de carretera", "picture"),
    ("gift", "ideas de regalo para mi madre que cumple 60", "picture"),
    # places, films, food
    ("city", "qué ver en Oporto en un día", "picture"),
    ("film", "recomiéndame una peli de ciencia ficción para esta noche", "picture"),
    ("recipe", "qué puedo cenar con huevos, tomate y arroz", "picture"),
    ("restaurant", "dónde comer bien en Vigo", "picture"),
    ("trip", "un fin de semana en Lisboa con 200 euros", "picture"),
    # learning and ideas
    ("concept", "cómo funciona la fotosíntesis", "screen"),
    ("concept 2", "qué es la inflación", "screen"),
    ("history", "qué fue la guerra fría", "screen"),
    ("how it works", "cómo funciona un motor de coche", "screen"),
    ("skill", "quiero aprender a tocar la guitarra, por dónde empiezo", "screen"),
    ("language", "diferencia entre ser y estar", "screen"),
    ("code", "qué es una API REST", "screen"),
    # health, sport, data (numbers get a shape)
    ("sleep data", "cuánto dormí esta semana? lun 6.5 mar 7.2 mie 7 jue 6.1 vie 7.8, meta 8", "screen"),
    ("workout", "plan de entreno de fuerza de 3 días para empezar", "screen"),
    ("nutrition", "cuántas calorías tienen un huevo, una manzana y un plátano", "screen"),
    ("budget", "gano 1500 al mes, ayúdame a repartirlo: alquiler 550, comida 250, ocio 150", "screen"),
    ("steps", "cómo cambio una rueda pinchada", "screen"),
    # planning and decisions
    ("plan day", "organízame el día: clase 9-14, gym a las 18, estudiar 2 horas", "screen"),
    ("decision", "me ofrecen dos trabajos, uno paga más y otro tiene teletrabajo, cómo decido", "screen"),
    ("study plan", "tengo examen de bases de datos en 10 días, plan de estudio", "screen"),
    ("weather-ish", "qué me pongo para una boda en octubre", "picture"),
    # rows and columns are asked for: a table is fine here
    ("asked table", "hazme una tabla con los planetas, su diámetro y su distancia al sol", "either"),
    # short or social: words are right
    ("greeting", "hola", "text"),
    ("thanks", "gracias", "text"),
    ("time fact", "cuántos días tiene febrero", "text"),
    ("yes no", "¿se puede congelar el pan?", "either"),
    ("capital", "capital de Australia", "text"),
    ("math", "cuánto es el 15% de 240", "text"),
    ("opinion short", "¿mejor café o té por la mañana?", "either"),
    ("cannot do", "pídeme un taxi para las 8", "either"),
]


def read_screen(code: str) -> dict:
    done = subprocess.run(["npm", "run", "-s", "check"], cwd=LIBRARY, input=code, capture_output=True, text=True)
    try:
        return json.loads(done.stdout)
    except json.JSONDecodeError:
        return {"errors": ["the reader gave no verdict"], "unresolved": []}


async def ask(client: httpx.AsyncClient, url: str, message: str) -> dict:
    """The final text of one turn, and what the tools did on the way."""
    final = ""
    tools = 0
    async with client.stream("POST", f"{url}/chat", json={"message": message, "agent": "general"}, timeout=240) as response:
        async for line in response.aiter_lines():
            if not line.startswith("data: "):
                continue
            try:
                event = json.loads(line[6:])
            except json.JSONDecodeError:
                continue
            if event.get("type") == "done":
                final = event.get("text", "")
            elif event.get("type") == "status":
                tools += 1
    return {"text": final, "status_events": tools}


def measure(text: str) -> dict:
    screen = FENCE.search(text)
    code = screen.group(1) if screen else ""
    outside = FENCE.sub("", text)
    pieces = Counter(PIECE.findall(code))
    verdict = read_screen(code) if code else {"errors": [], "unresolved": []}
    return {
        "has_screen": bool(code),
        "pieces": dict(pieces),
        "pictures": len(re.findall(r"\b(?:find|image):\s*\"|Photo\(\"", code)),
        "words_outside": len(outside.split()),
        "valid": not verdict.get("errors") and not verdict.get("unresolved"),
        "unbarred": verdict.get("unbarred") or [],
        "opens": len(verdict.get("opens") or []),
        "openable": verdict.get("openable") or 0,
        "errors": (verdict.get("errors") or [])[:2] + (verdict.get("unresolved") or [])[:2],
    }


def judge(expects: str, m: dict) -> list[str]:
    """What is wrong, as short phrases. Empty when the answer is what the app wants."""
    flags = []
    wants_screen = expects in ("screen", "picture")
    if wants_screen and not m["has_screen"]:
        flags.append("no screen")
    if expects == "text" and m["has_screen"]:
        flags.append("screen for a short reply")
    if m["has_screen"] and not m["valid"]:
        flags.append("invalid screen")
    if expects == "picture" and m["has_screen"] and not m["pictures"]:
        flags.append("no picture")
    if m.get("unbarred"):
        flags.append("compare rows of figures without bars: " + ", ".join(m["unbarred"]))
    if m.get("openable") and not m.get("opens"):
        flags.append(f"no @Open: {m['openable']} things to open")
    if wants_screen and m["words_outside"] > WORDS_OUTSIDE:
        flags.append(f"{m['words_outside']} words outside the screen")
    return flags


async def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--url", default="http://127.0.0.1:8000")
    parser.add_argument("--only", default="")
    parser.add_argument("--jobs", type=int, default=4)
    parser.add_argument("--out", default="")
    args = parser.parse_args()
    wanted = {n.strip() for n in args.only.split(",") if n.strip()}
    chosen = [p for p in PROMPTS if not wanted or p[0] in wanted]
    gate = asyncio.Semaphore(args.jobs)
    results: list[dict] = []

    async with httpx.AsyncClient() as client:
        async def one(name: str, message: str, expects: str) -> None:
            async with gate:
                try:
                    got = await ask(client, args.url, message)
                except Exception as error:  # a failing request is a result, not a crash of the run
                    results.append({"name": name, "message": message, "expects": expects, "flags": [f"request failed: {type(error).__name__}"], "text": ""})
                    return
            m = measure(got["text"])
            results.append({"name": name, "message": message, "expects": expects, "flags": judge(expects, m), "text": got["text"], **m})

        await asyncio.gather(*(one(*p) for p in chosen))

    order = {p[0]: i for i, p in enumerate(PROMPTS)}
    results.sort(key=lambda r: order[r["name"]])
    for r in results:
        pieces = ", ".join(f"{k}x{v}" for k, v in r.get("pieces", {}).items()) or "-"
        mark = "ok " if not r["flags"] else "!! "
        print(f"{mark}{r['name']:<16} pics={r.get('pictures', 0)} opens={r.get('opens', 0)}/{r.get('openable', 0)} words={r.get('words_outside', 0):<4} {pieces}")
        if r["flags"]:
            print(f"     {'; '.join(r['flags'])}")
    screens = [r for r in results if r["expects"] in ("screen", "picture")]
    good = [r for r in screens if not r["flags"]]
    print(f"\n{len(good)}/{len(screens)} requests for a screen are what the app wants; {sum(1 for r in results if r['flags'])} flagged in all")
    kinds = Counter(f.split(":")[0] if not f[0].isdigit() else "words outside the screen" for r in results for f in r["flags"])
    print("flags:", ", ".join(f"{k} {v}" for k, v in kinds.most_common()) or "none")
    used = Counter(p for r in results for p in r.get("pieces", {}))
    print("pieces used:", ", ".join(f"{k} {v}" for k, v in used.most_common()))
    if args.out:
        Path(args.out).write_text(json.dumps(results, ensure_ascii=False, indent=1))


if __name__ == "__main__":
    asyncio.run(main())
