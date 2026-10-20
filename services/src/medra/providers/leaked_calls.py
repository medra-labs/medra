"""Tool calls a model wrote as text. DeepSeek sometimes answers a long tool call (an app's whole screen, say) in its own
markup inside the message, `<｜｜DSML｜｜ calls>` … `</｜｜DSML｜｜ calls>`, instead of as a tool call. That text must never
reach the person, and the call it holds is still the call the model meant, so it is taken out of the text and turned
back into a tool call."""

import json
import re
from dataclasses import dataclass, field

from medra.providers.arguments import repair_json, tool_call
from medra.providers.base import ToolCall

# The tag of DeepSeek's markup: "<" and two bars (full-width or plain) around DSML, closing tags with "/".
_TAG = r"<\s*/?\s*[｜|]{1,2}\s*DSML\s*[｜|]{1,2}\s*"
_START = re.compile(_TAG + r"calls\s*>")
_INVOKE = re.compile(_TAG + r'invoke\s+name="([^"]+)"\s*>(.*?)' + _TAG + r"invoke\s*>", re.DOTALL)
_PARAM = re.compile(_TAG + r'parameter\s+name="([^"]+)"(?:\s+string="(true|false)")?\s*>(.*?)' + _TAG + r"parameter\s*>", re.DOTALL)
# The longest beginning of a start tag that may still be on its way, kept back until the next piece shows what it is.
_HOLD = len("<｜｜DSML｜｜ calls>")


@dataclass
class LeakedCalls:
    """Fed the text of a stream piece by piece, gives back only what is meant to be read, and at the end the calls
    that were written as text."""

    _held: str = ""
    _markup: list[str] = field(default_factory=list)
    _inside: bool = False

    def feed(self, text: str) -> str:
        if self._inside:
            self._markup.append(text)
            return ""
        text = self._held + text
        self._held = ""
        found = _START.search(text)
        if found:
            self._inside = True
            self._markup.append(text[found.start() :])
            return text[: found.start()]
        # A "<" near the end may be the start of the markup: keep it until it is known.
        cut = text.rfind("<", max(0, len(text) - _HOLD))
        if cut != -1:
            self._held = text[cut:]
            return text[:cut]
        return text

    unreadable: bool = False

    def finish(self) -> tuple[str, list[ToolCall]]:
        """What was still held back, and the calls the markup held (none when there was no markup). When there was markup
        and no call could be read from it, `unreadable` is set: the stream failed, and nothing it held reaches the person."""
        rest, self._held = self._held, ""
        if not self._inside:
            return rest, []
        calls = parse("".join(self._markup))
        self.unreadable = not calls
        return "", calls


def parse(markup: str) -> list[ToolCall]:
    calls = []
    for i, (name, body) in enumerate(_INVOKE.findall(markup)):
        args: dict[str, object] = {}
        for pname, is_string, value in _PARAM.findall(body):
            if is_string == "false":
                # A value meant as JSON goes through the same repair as every call's arguments; one that cannot be read stays text.
                found = repair_json(value)
                if found.error is None:
                    args[pname] = found.value
                    continue
            args[pname] = value
        calls.append(tool_call(f"text_call_{i}", name, json.dumps(args, ensure_ascii=False)))
    return calls
