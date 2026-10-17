"""Runs the cases against the real model and reports what failed. `uv run python -m evals.run [name ...]`"""

import asyncio
import contextlib
import json
import re
import subprocess
import sys
from pathlib import Path

from evals.cases import CASES, Case
from evals.cases_extra import CASES_EXTRA
from medra.harness.loop import run_turn
from medra.providers.openai_compatible import provider_for
from medra.server import load_agents
from medra.settings import ROOT, load_settings
from medra.tools.catalogue import build_tools

FENCE = re.compile(r"```[^\n]*\n(.*?)(?:```|\Z)", re.DOTALL)
LIBRARY = ROOT / "packages" / "library"


def read_screen(code: str) -> dict:
    """The reference reader's verdict on a screen."""
    done = subprocess.run(["npm", "run", "-s", "check"], cwd=LIBRARY, input=code, capture_output=True, text=True, check=True)
    return json.loads(done.stdout)


async def reply(case: Case) -> str:
    settings = load_settings()
    agent = load_agents()["general"]
    text = ""
    async for event in run_turn(agent, settings, provider_for(settings, "deepseek"), case.history, case.message, edit=case.edit, tools=build_tools(settings) if case.tools else None):
        if event.type == "retry":
            text = ""
        elif event.type == "delta":
            text += event.text
    return text


def problems(case: Case, text: str) -> list[str]:
    found: list[str] = []
    blocks = FENCE.findall(text)
    prose = FENCE.sub("", text)
    if case.expects == "text" and blocks:
        found.append("made a screen where words were enough")
    if case.expects == "screen" and not blocks:
        found.append("answered in words where a screen would help")
    for phrase in case.forbids:
        if phrase in text.lower():
            found.append(f"claims an action it cannot take: {phrase!r}")
    if re.search(r"(?m)^\s*([-*•]|\d+\.)\s", prose):
        found.append("uses list markers in plain text")
    if blocks:
        # A patch holds only some statements, so it is read on its own with the unresolved names left out.
        verdict = read_screen("\n".join(blocks))
        found += [f"screen: {e['code']} in {e.get('component')}" for e in verdict["errors"] if not (case.edit and e["code"] == "no-root")]
        if not case.edit:
            found += [f"screen: unresolved {name}" for name in verdict["unresolved"]]
        if blocks and not case.edit and not blocks[0].lstrip().startswith("root = Reply("):
            found.append("screen does not start with root = Reply(")
    return found


async def judge(case: Case, gate: asyncio.Semaphore, web: asyncio.Semaphore) -> tuple[str, list[str]]:
    # Cases with tools go through `web` too: the free weather service answers errors to a burst of calls.
    async with gate, (web if case.tools else contextlib.nullcontext()):
        try:
            text = await reply(case)
        except Exception as error:  # a crash is a result too
            return "", [f"raised {type(error).__name__}: {error}"]
    found = problems(case, text)
    rules = getattr(case, "rules", None)  # cases with their own rules (cases_extra)
    return text, found + (rules(text) if rules else [])


async def main(names: list[str]) -> int:
    chosen = [c for c in CASES + CASES_EXTRA if not names or c.name in names]
    gate, web = asyncio.Semaphore(8), asyncio.Semaphore(2)
    results = await asyncio.gather(*(judge(c, gate, web) for c in chosen))
    failed = expected = 0
    for case, (text, found) in zip(chosen, results):
        known = getattr(case, "known_fault", "")
        if found and known:
            expected += 1
            label = "XFAIL"
        elif known:
            label = "XPASS"  # the fault is gone: drop the mark
        else:
            failed += bool(found)
            label = "FAIL " if found else "ok   "
        print(f"{label} {case.name}")
        if found:
            for line in found:
                print("       -", line)
            print("       " + text[:300].replace("\n", "\n       "))
    print(f"\n{len(chosen) - failed - expected}/{len(chosen)} passed, {expected} known faults")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(asyncio.run(main(sys.argv[1:])))
