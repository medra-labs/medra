"""Fixes the faults in a screen that have one obvious fix, in the text itself, so the model is not asked to write it again.

The reader (packages/library/src/check.ts) names each fault with its code, the component, the statement and the path of the
field inside the component's props. Here the field is found in the program text, checked against the library's schema
(packages/library/generated/library.json) and changed with the smallest edit, so the rest of what the model wrote stays
as it was. One function, mend_program, decides every kind (the table in tests/test_mend.py):

- a value outside a field's list that is a valid value of an empty sibling field moves there (an icon name in `app`
  goes to `icon`);
- a number written as text for a number field becomes the number, and a number for a text field becomes text;
- any other invalid value of an optional field is left out;
- arguments past the last one a component takes are dropped.

What has no obvious fix (a missing required field, an unknown piece, a name never defined) is left for the model.
"""

import json
import re
from dataclasses import dataclass, field
from functools import cache
from pathlib import Path
from typing import Any

from medra.apps.icons import index as lucide_index

# --- A small reader of openui-lang text that keeps where each value is --------------------------------------------------


@dataclass
class Node:
    start: int
    end: int


@dataclass
class Lit(Node):
    value: Any = None


@dataclass
class Ref(Node):
    name: str = ""


@dataclass
class Opaque(Node):
    pass


@dataclass
class Call(Node):
    name: str = ""
    args: list[Node] = field(default_factory=list)
    close: int = 0  # where its `)` is


@dataclass
class Arr(Node):
    items: list[Node] = field(default_factory=list)


@dataclass
class Entry:
    key: str
    start: int  # where the key starts
    value: Node


@dataclass
class Obj(Node):
    entries: list[Entry] = field(default_factory=list)
    close: int = 0  # where its `}` is


class Unreadable(Exception):
    pass


NAME = re.compile(r"[$@]?[A-Za-z_][\w.]*")
NUMBER = re.compile(r"-?\d+(\.\d+)?([eE][-+]?\d+)?")
STATEMENT = re.compile(r"^[ \t]*(\$?[A-Za-z_]\w*)[ \t]*=(?!=)[ \t]*", re.MULTILINE)
CLOSERS = ",)]}"


class Reader:
    def __init__(self, text: str):
        self.text = text

    def space(self, i: int) -> int:
        while i < len(self.text) and self.text[i] in " \t\r\n":
            i += 1
        return i

    def string_end(self, i: int) -> int:
        """Where the string that opens at [i] ends, past its closing quote."""
        j = i + 1
        while j < len(self.text):
            if self.text[j] == "\\":
                j += 2
                continue
            if self.text[j] == '"':
                return j + 1
            j += 1
        raise Unreadable("an open string")

    def skip_to_closer(self, i: int) -> int:
        """The end of an expression this reader does not take apart (`a + b`, `x ? y : z`): the next `,` or closer at its depth."""
        depth = 0
        while i < len(self.text):
            c = self.text[i]
            if c == '"':
                i = self.string_end(i)
                continue
            if c in "([{":
                depth += 1
            elif c in ")]}":
                if depth == 0:
                    return i
                depth -= 1
            elif c == "," and depth == 0:
                return i
            elif c == "\n" and depth == 0 and STATEMENT.match(self.text, i + 1):
                return i
            i += 1
        return i

    def value(self, i: int) -> Node:
        i = self.space(i)
        node = self.primary(i)
        after = self.space(node.end)
        if after >= len(self.text) or self.text[after] in CLOSERS:
            return node
        if "\n" in self.text[node.end : after] and STATEMENT.match(self.text, self.text.rindex("\n", node.end, after) + 1):
            return node  # the next statement starts
        # More follows on the same expression (an operator): it is kept whole and never changed.
        return Opaque(i, self.skip_to_closer(after))

    def primary(self, i: int) -> Node:
        if i >= len(self.text):
            raise Unreadable("nothing to read")
        c = self.text[i]
        if c == '"':
            end = self.string_end(i)
            return Lit(i, end, json.loads(self.text[i:end]))
        if c == "[":
            items, close = self.sequence(i + 1, "]")
            return Arr(i, close + 1, items)
        if c == "{":
            return self.object(i)
        if c == "(" or c == "!":
            return Opaque(i, self.skip_to_closer(i + 1) if c == "!" else self.matching(i) + 1)
        number = NUMBER.match(self.text, i)
        if number:
            raw = number.group(0)
            return Lit(i, number.end(), float(raw) if any(ch in raw for ch in ".eE") else int(raw))
        name = NAME.match(self.text, i)
        if not name:
            raise Unreadable(f"unexpected {c!r}")
        word = name.group(0)
        j = self.space(name.end())
        if j < len(self.text) and self.text[j] == "(":
            args, close = self.sequence(j + 1, ")")
            return Call(i, close + 1, word, args, close)
        if word in ("true", "false"):
            return Lit(i, name.end(), word == "true")
        if word == "null":
            return Lit(i, name.end(), None)
        return Ref(i, name.end(), word)

    def matching(self, i: int) -> int:
        end = self.skip_to_closer(i + 1)
        if end >= len(self.text):
            raise Unreadable("an open bracket")
        return end

    def sequence(self, i: int, closer: str) -> tuple[list[Node], int]:
        items: list[Node] = []
        i = self.space(i)
        while i < len(self.text) and self.text[i] != closer:
            node = self.value(i)
            items.append(node)
            i = self.space(node.end)
            if i < len(self.text) and self.text[i] == ",":
                i = self.space(i + 1)
            elif i < len(self.text) and self.text[i] != closer:
                raise Unreadable(f"expected , or {closer}")
        if i >= len(self.text):
            raise Unreadable(f"an open {closer}")
        return items, i

    def object(self, i: int) -> Obj:
        entries: list[Entry] = []
        j = self.space(i + 1)
        while j < len(self.text) and self.text[j] != "}":
            if self.text[j] == '"':
                end = self.string_end(j)
                key = json.loads(self.text[j:end])
            else:
                word = NAME.match(self.text, j)
                if not word:
                    raise Unreadable("a key")
                end, key = word.end(), word.group(0)
            colon = self.space(end)
            if colon >= len(self.text) or self.text[colon] != ":":
                raise Unreadable("expected :")
            node = self.value(colon + 1)
            entries.append(Entry(key, j, node))
            j = self.space(node.end)
            if j < len(self.text) and self.text[j] == ",":
                j = self.space(j + 1)
            elif j < len(self.text) and self.text[j] != "}":
                raise Unreadable("expected , or }")
        if j >= len(self.text):
            raise Unreadable("an open }")
        return Obj(i, j + 1, entries, j)


def statements(program: str) -> dict[str, Node]:
    """Each statement's value by name, as the reader keeps it: a later statement of the same name wins."""
    reader = Reader(program)
    found: dict[str, Node] = {}
    for match in STATEMENT.finditer(program):
        try:
            found[match.group(1)] = reader.value(match.end())
        except Unreadable:
            continue
    return found


def calls_in(node: Node, name: str) -> list[Call]:
    """Every call of [name] inside [node], itself included, without following references."""
    out: list[Call] = []
    stack = [node]
    while stack:
        n = stack.pop()
        if isinstance(n, Call):
            if n.name == name:
                out.append(n)
            stack.extend(n.args)
        elif isinstance(n, Arr):
            stack.extend(n.items)
        elif isinstance(n, Obj):
            stack.extend(e.value for e in n.entries)
    return out


# --- The library's schema ----------------------------------------------------------------------------------------------


@cache
def schema_of(path: Path) -> dict:
    """The library's schema, with every icon field's names filled in: the schema says only "string" for an icon, since the
    contract takes any Lucide icon (packages/contract/src/icon.ts), and the reader names one it does not have as a value
    outside a list. With the names here, a fix moves an icon to its place or leaves out one Lucide does not have."""
    root = json.loads(path.read_text())["schema"]
    every = sorted({*lucide_index()["icons"], *lucide_index()["aliases"]})

    def fill(node: Any) -> None:
        if isinstance(node, dict):
            for key, value in node.items():
                if key == "properties" and isinstance(value, dict) and isinstance(value.get("icon"), dict):
                    icon = value["icon"]
                    if icon.get("type") == "string" and "enum" not in icon:
                        icon["enum"] = every
                fill(value)
        elif isinstance(node, list):
            for item in node:
                fill(item)

    fill(root)
    return root


def resolved(schema: dict, root: dict) -> dict:
    while isinstance(schema, dict) and "$ref" in schema:
        ref = schema["$ref"]
        if not ref.startswith("#/$defs/"):
            return {}
        schema = root.get("$defs", {}).get(ref.removeprefix("#/$defs/"), {})
    return schema if isinstance(schema, dict) else {}


def fits(value: Any, schema: dict) -> bool:
    """Whether a literal [value] is valid for a plain field [schema]. What this cannot judge counts as valid."""
    if "enum" in schema:
        return value in schema["enum"]
    kind = schema.get("type")
    if kind == "string":
        return isinstance(value, str)
    if kind in ("number", "integer"):
        return isinstance(value, (int, float)) and not isinstance(value, bool)
    if kind == "boolean":
        return isinstance(value, bool)
    return True


def literal(value: Any) -> str:
    if isinstance(value, float) and value.is_integer():
        return str(int(value))
    return json.dumps(value, ensure_ascii=False)


# --- Where a field is, and how it changes -------------------------------------------------------------------------------


@dataclass
class Place:
    """A field of a call (by position) or of an object (by key), with the schema of what holds it."""

    holder: Call | Obj
    name: str
    schema: dict  # the holder's own schema: its properties, in order, and which are required

    def names(self) -> list[str]:
        return list(self.schema.get("properties", {}))

    def node(self, name: str) -> Node | None:
        if isinstance(self.holder, Call):
            at = self.names().index(name) if name in self.names() else -1
            return self.holder.args[at] if 0 <= at < len(self.holder.args) else None
        return next((e.value for e in self.holder.entries if e.key == name), None)


@dataclass(frozen=True)
class Edit:
    start: int
    end: int
    text: str


def find(statement: Node, component: str, path: str, root: dict, named: dict[str, Node]) -> list[Place]:
    """Every place [path] reaches in a call of [component] inside [statement], following references to other statements."""
    parts = [p for p in path.split("/") if p][:-1] if path else []
    last = path.rsplit("/", 1)[-1] if path else ""
    places: list[Place] = []
    for call in calls_in(statement, component):
        holder: Node | None = call
        schema = resolved(root.get("$defs", {}).get(component, {}), root)
        for part in parts:
            holder, schema = step(holder, schema, part, root, named)
            if holder is None:
                break
        holder = deref(holder, named)
        if isinstance(holder, (Call, Obj)) and last:
            places.append(Place(holder, last, schema))
    return places


def deref(node: Node | None, named: dict[str, Node]) -> Node | None:
    seen = 0
    while isinstance(node, Ref) and node.name in named and seen < 8:
        node, seen = named[node.name], seen + 1
    return node


def step(holder: Node | None, schema: dict, part: str, root: dict, named: dict[str, Node]) -> tuple[Node | None, dict]:
    """One step of a path: a field of a call or an object, or an item of a list."""
    holder = deref(holder, named)
    if isinstance(holder, Arr) and part.isdigit():
        at = int(part)
        return (holder.items[at] if at < len(holder.items) else None), resolved(schema.get("items", {}), root)
    if isinstance(holder, (Call, Obj)):
        place = Place(holder, part, schema)
        return place.node(part), resolved(schema.get("properties", {}).get(part, {}), root)
    return None, {}


def fix(place: Place, root: dict) -> list[Edit] | None:
    """The edits that fix the field at [place], or None when it has no obvious fix."""
    node = place.node(place.name)
    if not isinstance(node, Lit) or node.value is None:
        return None
    field_schema = resolved(place.schema.get("properties", {}).get(place.name, {}), root)
    if not field_schema or fits(node.value, field_schema):
        return None
    value = node.value
    if isinstance(value, str):
        # A valid value of another field of the same piece, written in the wrong place: it moves there when that field is empty.
        for sibling in place.names():
            other = resolved(place.schema["properties"][sibling], root)
            if sibling != place.name and value in other.get("enum", []):
                there = place.node(sibling)
                if there is None or (isinstance(there, Lit) and there.value is None):
                    return [*drop(place, place.name, root, keep_position=True), *put(place, sibling, literal(value))]
        if field_schema.get("type") in ("number", "integer") and "enum" not in field_schema and NUMBER.fullmatch(value.strip().replace(",", ".")):
            number = float(value.strip().replace(",", "."))
            return [Edit(node.start, node.end, literal(int(number) if field_schema.get("type") == "integer" or number.is_integer() else number))]
    if isinstance(value, (int, float)) and not isinstance(value, bool) and field_schema.get("type") == "string" and "enum" not in field_schema:
        return [Edit(node.start, node.end, json.dumps(literal(value)))]
    if place.name in place.schema.get("required", []):
        return None
    return drop(place, place.name, root)


def drop(place: Place, name: str, root: dict, keep_position: bool = False) -> list[Edit]:
    """Leaves field [name] out: `null` in its position, or nothing when it is the last argument or an object's key."""
    holder = place.holder
    if isinstance(holder, Call):
        at = place.names().index(name)
        node = holder.args[at]
        if at == len(holder.args) - 1 and not keep_position:
            start = holder.args[at - 1].end if at > 0 else node.start
            return [Edit(start, node.end, "")]
        return [Edit(node.start, node.end, "null")]
    entries = holder.entries
    at = next(i for i, e in enumerate(entries) if e.key == name)
    if len(entries) == 1:
        return [Edit(entries[0].start, entries[0].value.end, "")]
    if at < len(entries) - 1:
        return [Edit(entries[at].start, entries[at + 1].start, "")]
    return [Edit(entries[at - 1].value.end, entries[at].value.end, "")]


def put(place: Place, name: str, text: str) -> list[Edit]:
    """Sets field [name] to [text]: in its position, adding nulls before it when the call stops earlier, or as a new key."""
    holder = place.holder
    there = place.node(name)
    if there is not None:
        return [Edit(there.start, there.end, text)]
    if isinstance(holder, Call):
        at = place.names().index(name)
        missing = at - len(holder.args)
        if not holder.args:
            return [Edit(holder.close, holder.close, ", ".join(["null"] * missing + [text]))]
        return [Edit(holder.args[-1].end, holder.args[-1].end, "".join(", null" for _ in range(missing)) + ", " + text)]
    if not holder.entries:
        return [Edit(holder.close, holder.close, f"{name}: {text}")]
    return [Edit(holder.entries[-1].value.end, holder.entries[-1].value.end, f", {name}: {text}")]


def excess(call: Call, schema: dict) -> list[Edit] | None:
    """Drops the arguments past the last one the component takes."""
    count = len(schema.get("properties", {}))
    if len(call.args) <= count:
        return None
    start = call.args[count - 1].end if count else call.args[0].start
    return [Edit(start, call.args[-1].end, "")]


def edits_for(error: dict, named: dict[str, Node], root: dict) -> list[list[Edit]]:
    """The edits that fix one fault of the reader, one group per place it reaches; empty when it has no obvious fix."""
    statement = named.get(error.get("statement") or "")
    component = error.get("component") or ""
    if statement is None or not component:
        return []
    if error.get("code") == "excess-args":
        schema = resolved(root.get("$defs", {}).get(component, {}), root)
        return [e for call in calls_in(statement, component) if (e := excess(call, schema))]
    if error.get("code") == "type-mismatch" and error.get("path"):
        return [e for place in find(statement, component, error["path"], root, named) if (e := fix(place, root))]
    return []


def mend_program(program: str, errors: list[dict], schema_path: Path) -> str:
    """[program] with every fault of [errors] that has one obvious fix fixed. Edits that would touch the same text are left
    for a later read (or the model), so one fix never breaks another."""
    root = schema_of(schema_path)
    named = statements(program)
    chosen: list[Edit] = []
    for error in errors:
        for group in edits_for(error, named, root):
            if any(overlaps(e, c) for e in group for c in chosen):
                continue
            chosen.extend(group)
    for edit in sorted(chosen, key=lambda e: (e.start, e.end), reverse=True):
        program = program[: edit.start] + edit.text + program[edit.end :]
    return program


def overlaps(a: Edit, b: Edit) -> bool:
    if a.start == a.end or b.start == b.end:
        # An insertion touches another edit only when it falls strictly inside it, or both insert at the same place.
        point, other = (a, b) if a.start == a.end else (b, a)
        return other.start < point.start < other.end or (other.start == other.end == point.start)
    return a.start < b.end and b.start < a.end
