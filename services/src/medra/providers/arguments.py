"""The arguments of a tool call, repaired before the tool runs.

Models sometimes write a call's arguments as almost-JSON: inside a code fence, with a trailing comma, with single quotes or
Python's True and None, with keys left bare, or cut off before the end. Every provider, and the path that turns a call
written as text back into a call (leaked_calls.py), builds its calls with `tool_call`, so the same repair applies to all of
them. What can be read safely becomes plain JSON; what cannot is marked `broken`, and the loop tells the model what was
wrong so it calls again, instead of running the tool with garbage.
"""

import json
import re
from dataclasses import dataclass
from typing import Any

from medra.providers.base import ToolCall

FENCE = re.compile(r"^\s*```[\w-]*\s*\n?(.*?)\n?\s*(```\s*)?$", re.DOTALL)
WORDS = {"True": "true", "False": "false", "None": "null"}


@dataclass(frozen=True)
class Repaired:
    """[value] is what the text meant, when it could be read. [error] says why it could not. [fixed] is true when the text
    was not valid JSON as it came."""

    value: Any = None
    error: str | None = None
    fixed: bool = False


def _scan(text: str) -> str:
    """One pass over the text that writes it again as JSON: single-quoted strings in double quotes, bare keys quoted,
    Python's words as JSON's, trailing commas left out, and a string or brackets left open at the end closed."""
    out: list[str] = []
    stack: list[str] = []
    i, n = 0, len(text)
    while i < n:
        ch = text[i]
        if ch in "\"'":
            quote, i = ch, i + 1
            body: list[str] = []
            closed = False
            while i < n:
                c = text[i]
                if c == "\\" and i + 1 < n:
                    nxt = text[i + 1]
                    # \' is only an escape inside single quotes; in JSON it is a plain quote.
                    body.append("'" if nxt == "'" else c + nxt)
                    i += 2
                    continue
                if c == quote:
                    closed = True
                    i += 1
                    break
                if c == '"':
                    body.append('\\"')
                elif c == "\n":
                    body.append("\\n")
                elif c == "\t":
                    body.append("\\t")
                else:
                    body.append(c)
                i += 1
            if not closed and body and body[-1].endswith("\\") and not body[-1].endswith("\\\\"):
                body[-1] = body[-1][:-1]  # a string cut in the middle of an escape
            out.append('"' + "".join(body) + '"')
            continue
        if ch in "{[":
            stack.append("}" if ch == "{" else "]")
            out.append(ch)
        elif ch in "}]":
            # A comma just before a closing bracket is dropped.
            while out and out[-1].strip() == "":
                out.pop()
            if out and out[-1] == ",":
                out.pop()
            if stack:
                stack.pop()
            out.append(ch)
        elif ch.isalpha() or ch == "_":
            j = i
            while j < n and (text[j].isalnum() or text[j] in "_-"):
                j += 1
            word = text[i:j]
            rest = text[j:].lstrip()
            if rest.startswith(":") and stack and stack[-1] == "}":
                out.append(json.dumps(word))  # a bare key
            else:
                out.append(WORDS.get(word, word))
            i = j
            continue
        else:
            out.append(ch)
        i += 1
    # Cut off: what is open is closed, after dropping a dangling comma, colon or key without a value.
    if stack:
        tail = "".join(out).rstrip()
        if stack[-1] == "}":
            # In an object, a key whose value never came goes with its comma.
            tail = re.sub(r'(,\s*"(?:[^"\\]|\\.)*"\s*:?\s*|:\s*)$', "", tail)
            tail = re.sub(r'([{,]\s*)"(?:[^"\\]|\\.)*"\s*$', r"\1", tail)
        tail = re.sub(r",\s*$", "", tail)
        return tail + "".join(reversed(stack))
    return "".join(out)


def repair_json(text: str | None) -> Repaired:
    """Any JSON value from the text a model wrote, repaired when it can be without guessing."""
    if text is None or not text.strip():
        return Repaired(error="there were no arguments")
    try:
        return Repaired(json.loads(text))
    except json.JSONDecodeError:
        pass
    body = text.strip()
    fenced = FENCE.match(body)
    if fenced:
        body = fenced.group(1).strip()
    # Words around the value ("Here are the arguments: {...}") are left out.
    starts = [p for p in (body.find("{"), body.find("[")) if p != -1]
    if starts and min(starts) > 0:
        body = body[min(starts) :]
    for candidate in (body, _scan(body)):
        try:
            return Repaired(json.loads(candidate), fixed=True)
        except json.JSONDecodeError:
            continue
    try:
        json.loads(_scan(body))
    except json.JSONDecodeError as error:
        return Repaired(error=f"they are not valid JSON ({error.msg} at character {error.pos})")
    return Repaired(error="they are not valid JSON")  # pragma: no cover


def repair_arguments(text: str | None) -> Repaired:
    """A call's arguments: a JSON object, repaired when it can be. No arguments at all is an empty object; JSON that holds
    the object as a string (written twice) is read once more."""
    if text is None or not text.strip():
        return Repaired({})
    found = repair_json(text)
    if found.error is None and isinstance(found.value, str):
        inner = repair_json(found.value)
        if inner.error is None and isinstance(inner.value, dict):
            return Repaired(inner.value, fixed=True)
    if found.error is not None:
        return found
    if not isinstance(found.value, dict):
        return Repaired(error=f"they must be a JSON object, not {type(found.value).__name__}")
    return found


def tool_call(id: str, name: str, arguments: str | None) -> ToolCall:
    """The one way a provider makes a call: its arguments repaired into plain JSON, or the call marked broken with why."""
    found = repair_arguments(arguments)
    if found.error is not None:
        return ToolCall(id, name, arguments or "", broken=found.error)
    return ToolCall(id, name, json.dumps(found.value, ensure_ascii=False))
