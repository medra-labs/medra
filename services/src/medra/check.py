"""Reads the screens the model writes with OpenUI's reference reader, so a screen with faults is sent back to be corrected
before the person sees it. The reader is the library's own (`packages/library/generated/check`, bundled for Node); without Node or
without the bundle nothing is checked and the answer goes out as it came."""

import json
import re
import shutil
import subprocess
from collections.abc import Callable

from medra.apps.sandbox import sandbox_faults
from medra.settings import Settings

FENCE = re.compile(r"```openui-lang\n(.*?)(?:```|\Z)", re.DOTALL)


def faults_in(verdict: dict, sandbox_limit: int = 120_000, max_domains: int = 8, quote: int = 80, quotes: int = 3) -> list[str]:
    """The reader's verdict as sentences the model can act on, with what is wrong in each free-form part."""
    found = [f"{e.get('component') or 'screen'}: {e.get('message') or e.get('code')}" for e in verdict.get("errors", [])]
    found += [f"{name} is used but never defined" for name in verdict.get("unresolved", [])]
    for n, part in enumerate(verdict.get("sandboxes", []), start=1):
        html = part.get("html") if isinstance(part.get("html"), str) else ""
        tools = [d for d in part.get("tools") or [] if isinstance(d, str)]
        found += [f"Sandbox {n}: {fault}" for fault in sandbox_faults(html, sandbox_limit, tools, max_domains, quote=quote, quotes=quotes)]
    return found


Reader = Callable[[str], dict | None]


def library_reader(settings: Settings, run: Callable[..., subprocess.CompletedProcess] = subprocess.run) -> Reader | None:
    """The reader itself: a program's whole verdict (errors, unresolved names, its free-form parts, the tree it read and
    its $variables), or None when the reader could not answer. None when there is no reader to run."""
    node = shutil.which("node")
    script = settings.check_script
    if not settings.check_enabled or not node or not script.exists():
        return None

    def read(program: str) -> dict | None:
        try:
            done = run([node, str(script)], input=program, capture_output=True, text=True, timeout=settings.check_timeout_seconds)
            verdict = json.loads(done.stdout)
        except (subprocess.SubprocessError, json.JSONDecodeError, OSError):
            return None
        return verdict if isinstance(verdict, dict) else None

    return read


def library_check(settings: Settings, run: Callable[..., subprocess.CompletedProcess] = subprocess.run) -> Callable[[str], list[str]] | None:
    read = library_reader(settings, run)
    if read is None:
        return None

    def check(text: str) -> list[str]:
        block = FENCE.search(text)
        if not block:
            return []
        verdict = read(block.group(1))
        # a reader that cannot answer never blocks an answer
        return faults_in(verdict, settings.sandbox_max_chars, settings.sandbox_max_domains, settings.sandbox_fault_quote_chars, settings.sandbox_fault_quotes) if verdict is not None else []

    return check
