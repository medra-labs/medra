"""Files attached to a conversation, kept in its folder, and how an agent reads them.

Each file lives in `<conversation>/attachments/<id>/`: the file as it came (`file.<ext>`), what is known of it
(`meta.json`) and its text, read once when it arrives and kept (`text.json`). Deleting the conversation's folder deletes
them, which is how an incognito conversation takes its files with it (medra/incognito.py).

Every agent that works in a conversation with files goes through [with_attachments]: the agent the person talks to, the
app planner and the app builder. Each is told which files there are; a short one is given whole and a long one is read
with `attachment_read`, by page, by range or by a search, so the context stays small.
"""

import json
import os
import secrets
import shutil
import time
import unicodedata
from pathlib import Path
from typing import Any

from medra.attachments.extract import KINDS, Text, extract
from medra.harness.manifest import AgentManifest, Effect
from medra.harness.runs import CURRENT, ID
from medra.settings import Settings
from medra.tools.registry import ToolEntry, define, in_language, says

TOOL = "attachment_read"
FOLDER = "attachments"


class Shelf:
    """The attachments of the conversations kept in [folder] (Settings.conversations_dir)."""

    def __init__(self, settings: Settings, folder: Path):
        self.settings = settings
        self.folder = folder

    def where(self, conversation: str, attachment: str | None = None) -> Path:
        if not ID.match(conversation or "") or (attachment is not None and not ID.match(attachment)):
            raise ValueError("not an id")
        base = self.folder / conversation / FOLDER
        return base / attachment if attachment else base

    def listing(self, conversation: str) -> list[dict[str, Any]]:
        """The conversation's files, in the order they came."""
        try:
            base = self.where(conversation)
        except ValueError:
            return []
        rows = []
        for meta in base.glob("*/meta.json") if base.exists() else []:
            try:
                row = json.loads(meta.read_text())
            except (OSError, ValueError):
                continue
            if isinstance(row, dict) and row.get("id") == meta.parent.name:
                rows.append(row)
        return sorted(rows, key=lambda r: (r.get("at", 0), r["id"]))

    def get(self, conversation: str, attachment: str) -> dict[str, Any] | None:
        return next((r for r in self.listing(conversation) if r["id"] == attachment), None)

    def find(self, conversation: str, wanted: str) -> dict[str, Any] | None:
        """A file by its id or by its name, as the model may give either."""
        wanted = (wanted or "").strip()
        rows = self.listing(conversation)
        return next((r for r in rows if r["id"] == wanted), None) or next((r for r in rows if r["name"].casefold() == wanted.casefold()), None)

    def new_id(self) -> str:
        return "a" + secrets.token_hex(6)

    def add(self, conversation: str, attachment: str, name: str, kind: str, size: int) -> dict[str, Any]:
        """Reads the file already written to `file.<kind>` in the attachment's folder and keeps what is known of it."""
        where = self.where(conversation, attachment)
        text = extract(where / f"file.{kind}", kind, self.settings.attachments.part_chars, self.settings.attachments.max_text_chars)
        self._keep_text(where, text)
        meta = {
            "id": attachment,
            "name": name,
            "type": kind,
            "media": KINDS[kind].media,
            "size": size,
            "at": time.time(),
            "unit": text.unit,
            "units": len(text.parts),
            "chars": text.chars,
            "problem": text.problem,
            "cut": text.cut,
        }
        tmp = where / "meta.tmp"
        tmp.write_text(json.dumps(meta, ensure_ascii=False))
        os.replace(tmp, where / "meta.json")
        return meta

    @staticmethod
    def _keep_text(where: Path, text: Text) -> None:
        tmp = where / "text.tmp"
        tmp.write_text(json.dumps({"unit": text.unit, "parts": text.parts, "labels": text.labels, "problem": text.problem, "cut": text.cut}, ensure_ascii=False))
        os.replace(tmp, where / "text.json")

    def text(self, conversation: str, meta: dict[str, Any]) -> Text:
        """The file's text, from what was kept when it came; read again (and kept) when that is missing."""
        where = self.where(conversation, meta["id"])
        try:
            data = json.loads((where / "text.json").read_text())
            return Text(data["unit"], list(data["parts"]), list(data["labels"]), data.get("problem"), bool(data.get("cut")))
        except (OSError, ValueError, KeyError, TypeError):
            pass
        text = extract(where / f"file.{meta['type']}", meta["type"], self.settings.attachments.part_chars, self.settings.attachments.max_text_chars)
        try:
            self._keep_text(where, text)
        except OSError:
            pass  # the copy is a convenience; reading again next time is fine
        return text

    def remove(self, conversation: str, attachment: str) -> bool:
        where = self.where(conversation, attachment)
        if not where.exists():
            return False
        shutil.rmtree(where, ignore_errors=True)
        return True


def public(meta: dict[str, Any], settings: Settings, language: str | None) -> dict[str, Any]:
    """What the phone is told of a file: never its text. [note] is what the person reads when it could not be read whole."""
    return {
        "id": meta["id"],
        "name": meta["name"],
        "type": meta["type"],
        "media": meta["media"],
        "size": meta["size"],
        "unit": meta.get("unit"),
        "units": meta.get("units", 0),
        "readable": not meta.get("problem"),
        "note": note_for(meta, settings, language),
    }


def note_for(meta: dict[str, Any], settings: Settings, language: str | None) -> str | None:
    words = settings.attachments
    problem = meta.get("problem")
    said = {"scanned": words.scanned, "empty": words.empty, "unreadable": words.unreadable}.get(problem or "") if problem else (words.cut if meta.get("cut") else None)
    text = in_language(said, language) if said else None
    return text.replace("{name}", meta["name"]) if text else None


def units_of(meta: dict[str, Any]) -> str:
    count = meta.get("units", 0)
    return f"{count} {meta.get('unit') or 'part'}{'' if count == 1 else 's'}"


def files_prompt(shelf: Shelf, conversation: str) -> str:
    """What an agent is told of the conversation's files: a line each, a short one with its whole text. Empty without files."""
    words = shelf.settings.attachments
    rows = shelf.listing(conversation)
    if not rows:
        return ""
    lines, budget = [], words.inline_total_chars
    for meta in rows:
        kind = KINDS[meta["type"]].name if meta["type"] in KINDS else meta["type"]
        fields = {"name": meta["name"], "kind": kind, "id": meta["id"], "units": units_of(meta), "chars": meta.get("chars", 0)}
        if meta.get("problem"):
            lines.append(words.unreadable_line.format(**fields, problem=note_for(meta, shelf.settings, "en") or meta["problem"]))
            continue
        chars = meta.get("chars", 0)
        if chars <= words.inline_chars and chars <= budget:
            text = shelf.text(conversation, meta)
            whole = "\n\n".join(text.parts)
            budget -= len(whole)
            lines.append(words.inline_line.format(**fields, text=whole))
        else:
            lines.append(words.tool_line.format(**fields))
    return words.instruction.format(files="\n".join(lines))


def with_attachments(agent: AgentManifest, settings: Settings, folder: Path, conversation: str | None) -> AgentManifest:
    """[agent] as it works in [conversation] when it holds files: told which there are, and with attachment_read. The one
    place every agent that works in a conversation (the one the person talks to, the app planner, the app builder) gets
    them. Unchanged without files or with attachments turned off."""
    if not settings.attachments.enabled or not conversation or not ID.match(conversation):
        return agent
    told = files_prompt(Shelf(settings, folder), conversation)
    if not told:
        return agent
    tools = agent.tools if TOOL in agent.tools else [*agent.tools, TOOL]
    return agent.model_copy(update={"tools": tools, "instructions": (agent.instructions.strip() + "\n\n" + told).strip()})


def with_current(agent: AgentManifest, settings: Settings) -> AgentManifest:
    """with_attachments for the conversation of the run going on now (a role that runs inside a turn)."""
    scope = CURRENT.get()
    return with_attachments(agent, settings, scope.runs.folder, scope.conversation) if scope else agent


def folded(text: str) -> tuple[str, list[int]]:
    """[text] without case or accents, so "camion" finds "Camión", and where each of its characters came from."""
    out, where = [], []
    for i, char in enumerate(text):
        for plain in unicodedata.normalize("NFKD", char).casefold():
            if not unicodedata.combining(plain):
                out.append(plain)
                where.append(i)
    return "".join(out), where


def attachment_tools(settings: Settings) -> list[ToolEntry]:
    """attachment_read: the files of the conversation the turn runs in, by page, by range of characters, or by a search."""
    words = settings.attachments

    async def read(args: dict[str, Any]) -> str:
        scope = CURRENT.get()
        if scope is None:
            return "This turn is not in a kept conversation, so it has no files."
        shelf = Shelf(settings, scope.runs.folder)
        rows = shelf.listing(scope.conversation)
        if not rows:
            return "This conversation has no files."
        wanted = str(args.get("file") or "").strip()
        meta = shelf.find(scope.conversation, wanted) if wanted else (rows[0] if len(rows) == 1 else None)
        if meta is None:
            names = "; ".join(f"{r['name']} (id {r['id']})" for r in rows)
            return f"Say which file to read, by its id or name: {names}."
        if meta.get("problem"):
            return f"{meta['name']} could not be read: {note_for(meta, settings, 'en')}"
        text = shelf.text(scope.conversation, meta)
        if args.get("search"):
            return search(text, str(args["search"]), meta["name"])
        if args.get("page") is not None:
            return pages(text, meta["name"], int(args["page"]), int(args.get("to_page") or args["page"]))
        return span(text, meta["name"], int(args.get("start") or 0))

    def offsets(text: Text) -> list[int]:
        """Where each unit starts in the whole text, its units joined by a blank line."""
        out, at = [], 0
        for part in text.parts:
            out.append(at)
            at += len(part) + 2
        return out

    def pages(text: Text, name: str, first: int, last: int) -> str:
        count = len(text.parts)
        if first < 1 or first > count:
            return f"{name} has {count} {text.unit}s; ask for one from 1 to {count}."
        last = max(first, min(last, count))
        starts = offsets(text)
        out, left = [], words.read_chars
        for i in range(first - 1, last):
            head = f"--- {text.unit} {text.labels[i]} ---\n" if text.unit != "part" or last > first else ""
            part = text.parts[i]
            if len(part) > left:
                out.append(head + part[:left])
                out.append(f"[Cut at {words.read_chars} characters. Read on with start={starts[i] + left}.]")
                break
            out.append(head + part)
            left -= len(part)
        else:
            if last < count:
                out.append(f"[{text.unit.capitalize()} {last} of {count}.]")
        return "\n".join(out)

    def span(text: Text, name: str, start: int) -> str:
        whole = "\n\n".join(text.parts)
        start = max(0, min(start, len(whole)))
        end = min(len(whole), start + words.read_chars)
        starts = offsets(text)
        at = max((i for i, s in enumerate(starts) if s <= start), default=0)
        head = f"[{name}, characters {start} to {end} of {len(whole)}, from {text.unit} {text.labels[at]}.]\n" if text.labels else ""
        tail = f"\n[Read on with start={end}.]" if end < len(whole) else ""
        return head + whole[start:end] + tail

    def search(text: Text, query: str, name: str) -> str:
        needle, _ = folded(query.strip())
        if not needle:
            return "Give some words to search for."
        hits, total, around = [], 0, words.search_context_chars
        starts = offsets(text)
        for i, part in enumerate(text.parts):
            flat, where = folded(part)
            at = flat.find(needle)
            while at != -1:
                total += 1
                if len(hits) < words.search_hits:
                    begin, end = where[at], where[min(at + len(needle), len(where)) - 1] + 1
                    shown = part[max(0, begin - around // 2) : end + around // 2].replace("\n", " ").strip()
                    hits.append(f"- {text.unit} {text.labels[i]} (start={starts[i] + begin}): …{shown}…")
                at = flat.find(needle, at + len(needle))
        if not total:
            return f"“{query}” is not in {name}."
        more = f"\n[{total - len(hits)} more not shown.]" if total > len(hits) else ""
        return f"{total} places in {name}:\n" + "\n".join(hits) + more

    return [
        define(
            TOOL,
            {"en": "Reading the file", "es": "Leyendo el archivo"},
            "Read a file the person attached to this conversation: a page or several (page, to_page), a range of characters from start, or the places that mention some words (search). With none of them, it reads from the beginning.",
            {
                "file": {"type": "string", "maxLength": 200, "description": "The file's id or name. It can be left out when the conversation has one file."},
                "page": {"type": "integer", "minimum": 1, "description": "The page, slide, sheet or part to read, from 1."},
                "to_page": {"type": "integer", "minimum": 1, "description": "The last page to read, to read several at once."},
                "start": {"type": "integer", "minimum": 0, "description": "Read from this character on."},
                "search": {"type": "string", "maxLength": 200, "description": "Words to find in the file, without minding case or accents."},
            },
            Effect.READ,
            read,
            describe=says(TOOL, {"file": "file"}),
        )
    ]
