"""Reads the screens the model writes with OpenUI's reference reader, so a screen with faults is sent back to be corrected
before the person sees it. The reader is the library's own (`packages/library/generated/check`, bundled for Node); without Node or
without the bundle nothing is checked and the answer goes out as it came."""

import json
import re
import shutil
import subprocess
from collections.abc import Callable

from medra.apps.sandbox import sandbox_faults
from medra.mend import mend_program
from medra.settings import Settings

FENCE = re.compile(r"```openui-lang\n(.*?)(?:```|\Z)", re.DOTALL)


def faults_in(verdict: dict, sandbox_limit: int = 120_000, max_domains: int = 8, quote: int = 80, quotes: int = 3) -> list[str]:
    """The reader's verdict as sentences the model can act on, with what is wrong in each free-form part."""
    # A fault names its statement when the reader knows it, so the model can write that statement alone (repair_patch).
    found = [f"{where(e)}: {e.get('message') or e.get('code')}" for e in verdict.get("errors", [])]
    found += [f"{name} is used but never defined" for name in verdict.get("unresolved", [])]
    for n, part in enumerate(verdict.get("sandboxes", []), start=1):
        html = part.get("html") if isinstance(part.get("html"), str) else ""
        tools = [d for d in part.get("tools") or [] if isinstance(d, str)]
        found += [f"Sandbox {n}: {fault}" for fault in sandbox_faults(html, sandbox_limit, tools, max_domains, quote=quote, quotes=quotes)]
    return found


def where(error: dict) -> str:
    """Where a fault is: its statement and component (`water (Row)`), or the component alone when no statement is named."""
    component = error.get("component") or "screen"
    return f"{error['statement']} ({component})" if error.get("statement") else component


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


class ScreenCheck:
    """Reads the screen in an answer with the library's reader. Called with a text, it gives the faults in words the model
    can act on. [review] first fixes the faults that have one obvious fix (medra/mend.py) and gives back the text with what
    is left; [merge] puts the statements the model corrected into the screen, with OpenUI's own mergeStatements."""

    def __init__(self, settings: Settings, read: Reader, run: Callable[..., subprocess.CompletedProcess]):
        self.settings = settings
        self.read = read
        self.run = run

    def faults(self, verdict: dict | None) -> list[str]:
        s = self.settings
        # a reader that cannot answer never blocks an answer
        return faults_in(verdict, s.sandbox_max_chars, s.sandbox_max_domains, s.sandbox_fault_quote_chars, s.sandbox_fault_quotes) if verdict is not None else []

    def __call__(self, text: str) -> list[str]:
        block = FENCE.search(text)
        return self.faults(self.read(block.group(1))) if block else []

    def review(self, text: str) -> tuple[str, list[str]]:
        """[text] with the faults that have one obvious fix fixed, and the faults that are left."""
        block = FENCE.search(text)
        if not block:
            return text, []
        program = block.group(1)
        verdict = self.read(program)
        passes = self.settings.screen_mend_passes if self.settings.screen_mend and self.settings.library_schema.exists() else 0
        for _ in range(passes):
            if not verdict or not verdict.get("errors"):
                break
            mended = mend_program(program, verdict["errors"], self.settings.library_schema)
            if mended == program:
                break
            again = self.read(mended)
            if again is None or len(again.get("errors", [])) + len(again.get("unresolved", [])) >= len(verdict.get("errors", [])) + len(verdict.get("unresolved", [])):
                break  # a fix that does not leave fewer faults is not kept
            program, verdict = mended, again
        return with_program(text, block, program), self.faults(verdict)

    def merge(self, text: str, patch: str) -> str | None:
        """The answer [text] with the statements of [patch] (the model's correction, fenced or not) merged into its screen:
        a statement replaces the one of the same name and a new one is added. None when they cannot be merged."""
        block = FENCE.search(text)
        script = self.settings.merge_script
        node = shutil.which("node")
        if not block or not node or not script.exists():
            return None
        fixed = FENCE.search(patch)
        body = fixed.group(1) if fixed else patch
        if not body.strip():
            return None
        try:
            done = self.run([node, str(script)], input=json.dumps({"existing": block.group(1), "patch": body}), capture_output=True, text=True, timeout=self.settings.check_timeout_seconds)
            merged = json.loads(done.stdout).get("text")
        except (subprocess.SubprocessError, json.JSONDecodeError, OSError, AttributeError):
            return None
        return with_program(text, block, merged.rstrip("\n") + "\n") if isinstance(merged, str) and merged.strip() else None


def with_program(text: str, block: re.Match, program: str) -> str:
    """[text] with the program of its fence [block] replaced by [program]."""
    return text[: block.start(1)] + program + text[block.end(1) :]


def library_check(settings: Settings, run: Callable[..., subprocess.CompletedProcess] = subprocess.run) -> ScreenCheck | None:
    read = library_reader(settings, run)
    return ScreenCheck(settings, read, run) if read is not None else None
