"""Counts in the person's words: "1 respuesta", "2 respuestas".

A text that shows a count says each form in ICU MessageFormat's plural syntax, the standard the phone's own plurals
follow: `{n, plural, one {# respuesta} other {# respuestas}}`, with `=0 {...}` for an exact number and `#` for the
number. `plural` picks the form for the value, so every text the server words with a count goes through one function;
the forms are plain text in the settings, so a person who changes a text writes the forms too. The rule for which form
is English's and Spanish's: one for 1, other for anything else.
"""

import re
from collections.abc import Mapping
from typing import Any

START = re.compile(r"\{\s*(\w+)\s*,\s*plural\s*,")


def form_of(n: int | float, forms: Mapping[str, str]) -> str:
    """The form [forms] gives for [n]: an exact `=n` first, then `one` for 1, then `other`."""
    exact = f"={int(n)}" if float(n).is_integer() else None
    if exact and exact in forms:
        return forms[exact]
    if n == 1 and "one" in forms:
        return forms["one"]
    return forms.get("other", next(iter(forms.values()), ""))


def _forms(text: str, at: int) -> tuple[dict[str, str], int] | None:
    """The forms of a plural block whose options start at [at], and where the block ends; None when it does not close."""
    forms: dict[str, str] = {}
    i = at
    while i < len(text):
        while i < len(text) and text[i].isspace():
            i += 1
        if i < len(text) and text[i] == "}":
            return forms, i + 1
        start = i
        while i < len(text) and text[i] not in "{}" and not text[i].isspace():
            i += 1
        key = text[start:i]
        while i < len(text) and text[i].isspace():
            i += 1
        if not key or i >= len(text) or text[i] != "{":
            return None
        depth, body = 1, i + 1
        i += 1
        while i < len(text) and depth:
            depth += {"{": 1, "}": -1}.get(text[i], 0)
            i += 1
        if depth:
            return None
        forms[key] = text[body : i - 1]
    return None


def plural(text: str, values: Mapping[str, Any]) -> str:
    """[text] with each `{name, plural, ...}` block replaced by the form for `values[name]`, `#` written as the number. A
    block whose value is not a number is left as it is; the rest of the text, `{other}` placeholders included, is kept
    for `str.format`."""
    out = []
    i = 0
    while (found := START.search(text, i)) is not None:
        parsed = _forms(text, found.end())
        value = values.get(found.group(1))
        if parsed is None or isinstance(value, bool) or not isinstance(value, int | float):
            out.append(text[i : found.end()])
            i = found.end()
            continue
        forms, end = parsed
        number = str(int(value)) if float(value).is_integer() else str(value)
        out.append(text[i : found.start()] + form_of(value, forms).replace("#", number))
        i = end
    out.append(text[i:])
    return "".join(out)
