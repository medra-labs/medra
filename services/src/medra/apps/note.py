"""An app's data is a Markdown note with one entry per line. This reads the lines and writes them.

The line format comes from the template (`- {date}: {value}`), so the note reads the same to a person and to the
app. Reading is forgiving: a note edited by hand keeps working. Lines that do not fit the format (a heading, a
sentence of the person's own, a date that does not exist) are skipped, and a bullet written with `*`, a comma
for a decimal point or extra spaces all still count.
"""

import re
from datetime import date
from typing import Any

from medra.apps.template import PIECE, Entry, clean_text, date_of, number_of

PATTERNS = {"date": r"(\d{4}-\d{2}-\d{2})", "number": r"([-+]?\d+(?:[.,]\d+)?)", "text": r"(.+?)", "check": r"([xX ]?)", "time": r"(\d{1,2}:\d{2})"}
OPTIONAL_TEXT = r"(.*?)"
BULLET = re.compile(r"^\s*[-*+]\s")


def fmt(number: float) -> str:
    """A figure the way a person writes it: 2, 2.5, 72.35."""
    return f"{number:.2f}".rstrip("0").rstrip(".") if not float(number).is_integer() else str(int(number))


def pattern_of(entry: Entry) -> re.Pattern[str]:
    """The regular expression that reads a line, built from the template's own pattern."""
    kinds = {f.name: f.kind for f in entry.fields}
    optional = {f.name for f in entry.fields if f.optional}
    parts = re.split(r"(\{\w+\})", entry.line)
    out = ""
    for i, part in enumerate(parts):
        if part.startswith("{") and part.endswith("}"):
            name = part[1:-1]
            out += OPTIONAL_TEXT if name in optional and kinds[name] == "text" else PATTERNS[kinds[name]]
            continue
        following = parts[i + 1] if i + 1 < len(parts) else ""
        plus_before_number = part.rstrip().endswith("+") and kinds.get(following[1:-1]) == "number"
        body = part.rstrip()[:-1] if plus_before_number else part
        spaces = [re.escape(word) for word in re.split(r"\s+", body)]
        literal = r"\s*".join(spaces)
        if i == 0 and body.lstrip().startswith("-"):
            literal = literal.replace(r"\-", "[-*+]", 1)  # a bullet written with * or + is a bullet too
        out += literal + (r"\s*\+?" if plus_before_number else "")
    return re.compile(r"^\s*" + out.strip() + r"\s*$")


def parse(text: str, entry: Entry, limit: int) -> tuple[list[dict[str, Any]], int]:
    """The entries in a note, oldest first (the latest [limit] of them), and how many bullet lines did not fit."""
    pattern = pattern_of(entry)
    found: list[dict[str, Any]] = []
    skipped = 0
    for line in text.splitlines():
        if not line.strip():
            continue
        match = pattern.match(line)
        values = read_values(match.groups(), entry) if match else None
        if values is not None:
            found.append(values)
        elif BULLET.match(line):
            skipped += 1
    return found[-limit:], skipped


def read_values(groups: tuple[str, ...], entry: Entry) -> dict[str, Any] | None:
    # Pieces come in the order the line names them, which can differ from the field list.
    order = PIECE.findall(entry.line)
    kinds = {f.name: f.kind for f in entry.fields}
    optional = {f.name for f in entry.fields if f.optional}
    values: dict[str, Any] = {}
    for name, raw in zip(order, groups, strict=True):
        kind = kinds[name]
        if name in optional and not raw.strip():
            values[name] = ""
            continue
        if kind == "date":
            value: Any = date_of(raw)
        elif kind == "number":
            value = number_of(raw)
        elif kind == "check":
            value = raw.strip().lower() == "x"
        elif kind == "time":
            hours, minutes = (int(x) for x in raw.split(":"))
            value = f"{hours:02d}:{minutes:02d}" if hours < 24 and minutes < 60 else None
        else:
            value = raw.strip()
        if value is None or value == "":
            return None
        values[name] = value
    return values


def render(values: dict[str, Any], entry: Entry, limit: int) -> str:
    """One entry as the line that goes in the note."""
    kinds = {f.name: f.kind for f in entry.fields}

    def piece(match: re.Match[str]) -> str:
        name = match.group(1)
        value = values[name]
        kind = kinds[name]
        if kind == "date":
            return value.isoformat() if isinstance(value, date) else str(value)
        if kind == "number":
            return fmt(float(value))
        if kind == "check":
            return "x" if value else " "
        if kind == "time":
            return str(value)
        text = clean_text(value, limit)
        return text.replace("|", "/") if "|" in entry.line else text  # a bar of the person's own would split the line

    return PIECE.sub(piece, entry.line)
