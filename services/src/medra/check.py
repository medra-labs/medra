"""Reads the screens the model writes with OpenUI's reference reader, so a screen with faults is sent back to be corrected
before the person sees it. The reader is the library's own (`packages/library/generated/check`, bundled for Node); without Node or
without the bundle nothing is checked and the answer goes out as it came."""

import json
import re
import shutil
import subprocess
from collections.abc import Callable

from medra.settings import Settings

FENCE = re.compile(r"```openui-lang\n(.*?)(?:```|\Z)", re.DOTALL)


def faults_in(verdict: dict) -> list[str]:
    """The reader's verdict as sentences the model can act on."""
    found = [f"{e.get('component') or 'screen'}: {e.get('message') or e.get('code')}" for e in verdict.get("errors", [])]
    found += [f"{name} is used but never defined" for name in verdict.get("unresolved", [])]
    return found


def library_check(settings: Settings, run: Callable[..., subprocess.CompletedProcess] = subprocess.run) -> Callable[[str], list[str]] | None:
    node = shutil.which("node")
    script = settings.check_script
    if not settings.check_enabled or not node or not script.exists():
        return None

    def check(text: str) -> list[str]:
        block = FENCE.search(text)
        if not block:
            return []
        try:
            done = run([node, str(script)], input=block.group(1), capture_output=True, text=True, timeout=settings.check_timeout_seconds)
            return faults_in(json.loads(done.stdout))
        except (subprocess.SubprocessError, json.JSONDecodeError, OSError):
            return []  # a reader that cannot answer never blocks an answer

    return check
