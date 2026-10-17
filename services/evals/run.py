"""Runs the cases against the real model and reports what failed. `uv run python -m evals.run [name ...]`"""

import asyncio
import json
import re
import subprocess
import sys
from pathlib import Path

from evals.cases import CASES, Case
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


async def main(names: list[str]) -> int:
    chosen = [c for c in CASES if not names or c.name in names]
    failed = 0
    for case in chosen:
        text = await reply(case)
        found = problems(case, text)
        failed += bool(found)
        print(("FAIL " if found else "ok   ") + case.name)
        for line in found:
            print("       -", line)
        if found:
            print("       " + text[:300].replace("\n", "\n       "))
    print(f"\n{len(chosen) - failed}/{len(chosen)} passed")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(asyncio.run(main(sys.argv[1:])))
