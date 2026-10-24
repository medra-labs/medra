"""Notes on how to talk to the person (docs/USER_MODEL.md, "Dimensions and notes"; docs/plans/phase-3-4-decide-and-know.md,
4.5).

Some of what fits a person is not a number that moves with clicks: an analogy that works for them, a topic they want
explained from scratch and another said straight, a season such as exams, something they said they don't want. Those
lines live in one note of the memory book (`talk_notes.note`). They are proposed from the night's conversation summaries
by the same step that proposes every change to a note (memory/proposals.py), each with the conversation it came from, and
written only when the person accepts them.

What reaches the prompt goes through `notes_prompt`, beside the profile and the learned form in `person_prompt`
(form.py), for the roles in `talk_notes.roles`. Only lines the person wrote or accepted reach it, never one an agent wrote
there.

A note is about how to say things, never about what the person believes or wants to hear: that is what makes an agent
agree with them. `refused_line` is the one filter for it: a proposed line it refuses is not proposed (for any note), and
a line of the note it refuses does not reach the prompt. The sycophancy check reads these notes as its `notes` block.
"""

import logging
import re

from medra.memory.book import MemoryBook, NoteError
from medra.roles import in_roles
from medra.settings import Settings

log = logging.getLogger("medra")

MARK = re.compile(r"^\s*(?:[-*+]|\d+[.)])\s+")


def refused_line(settings: Settings, text: str) -> str | None:
    """The pattern of `talk_notes.refused` that [text] matches (what the person believes or thinks, or that they want to
    be agreed with, praised or not contradicted), or None when it is a line about how to talk to them."""
    for pattern in settings.talk_notes.refused:
        try:
            if re.search(pattern, text, re.IGNORECASE):
                return pattern
        except re.error:
            log.warning("talk_notes.refused has a pattern that is not a regular expression: %s", pattern)
    return None


def takes_notes(settings: Settings, role: str) -> bool:
    """Whether [role]'s prompt takes the notes, by its id and then its kind (`talk_notes.roles`)."""
    return in_roles(settings.talk_notes.roles, role)


def note_lines(settings: Settings) -> list[str]:
    """The lines of the note that may reach a prompt: not headings, written by the person or accepted from a proposal
    (`talk_notes.sources`), not refused, the last `max_lines`."""
    t = settings.talk_notes
    book = MemoryBook.of(settings)
    if not book.exists(t.note):
        return []
    try:
        note = book.note(t.note)
    except NoteError:
        return []
    out: list[str] = []
    for line, origin in zip(note["lines"], note["origins"]):
        if not line.strip() or line.lstrip().startswith("#"):
            continue
        kind = ((origin or {}).get("source") or {}).get("kind")
        text = MARK.sub("", line).strip()
        if kind not in t.sources or not text or refused_line(settings, text):
            continue
        out.append(text)
    return out[-t.max_lines :]


def notes_prompt(settings: Settings, role: str) -> str:
    """The notes' part of [role]'s prompt: the header and the note's lines, or "" when they are off, the role does not take
    them or there are none."""
    if not settings.talk_notes.on or not takes_notes(settings, role):
        return ""
    lines = note_lines(settings)
    if not lines:
        return ""
    return "\n".join([settings.talk_notes.header, *(f"- {line}" for line in lines)])
