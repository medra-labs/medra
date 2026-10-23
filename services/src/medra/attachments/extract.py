"""The text of an attached file, for every kind Medra reads (docs/DECISIONS.md, "Attachments in chat").

[KINDS] is the one table of kinds: each has its media type, the unit it is read in (a PDF's page, a deck's slide, a
workbook's sheet, or a part of about `part_chars` for a file with no pages of its own) and the function that reads it.
[extract] is the one function every kind goes through, and it never raises: a file it cannot read comes back with a
problem (`unreadable`, `scanned` or `empty`) that the person is told in their own words.
"""

import csv
import io
import logging
from collections.abc import Callable
from dataclasses import dataclass, field
from pathlib import Path

log = logging.getLogger("medra")


@dataclass
class Text:
    """What was read: one text per unit, the unit's name, and why nothing could be read when that is so."""

    unit: str
    parts: list[str] = field(default_factory=list)
    labels: list[str] = field(default_factory=list)
    problem: str | None = None
    cut: bool = False

    @property
    def chars(self) -> int:
        return sum(len(p) for p in self.parts)


def decoded(data: bytes) -> str:
    """Bytes as text: UTF-8 (with or without a BOM), else the Windows encoding most older Spanish files use."""
    for encoding in ("utf-8-sig", "cp1252"):
        try:
            return data.decode(encoding)
        except UnicodeDecodeError:
            continue
    return data.decode("latin-1")


def in_parts(text: str, size: int) -> list[str]:
    """[text] in parts of about [size] characters, cut at line ends where it can."""
    parts: list[str] = []
    current: list[str] = []
    length = 0
    for line in text.splitlines(keepends=True):
        while len(line) > size:  # a single line longer than a part (a minified text) is cut where it must
            if current:
                parts.append("".join(current))
                current, length = [], 0
            parts.append(line[:size])
            line = line[size:]
        if length + len(line) > size and current:
            parts.append("".join(current))
            current, length = [], 0
        current.append(line)
        length += len(line)
    if current:
        parts.append("".join(current))
    return [p for p in parts if p.strip()]


def read_pdf(path: Path, part_chars: int) -> Text:
    from pypdf import PdfReader

    reader = PdfReader(path)
    if reader.is_encrypted and not reader.decrypt(""):
        return Text("page", problem="unreadable")
    pages = [(page.extract_text() or "").strip() for page in reader.pages]
    if not pages:
        return Text("page", problem="empty")
    if not any(pages):
        return Text("page", problem="scanned")
    return Text("page", pages, [str(i + 1) for i in range(len(pages))])


def read_docx(path: Path, part_chars: int) -> Text:
    import docx
    from docx.table import Table
    from docx.text.paragraph import Paragraph

    document = docx.Document(str(path))
    lines: list[str] = []
    body = document.element.body
    for child in body.iterchildren():
        tag = child.tag.rsplit("}", 1)[-1]
        if tag == "p":
            paragraph = Paragraph(child, document)
            text = paragraph.text.strip()
            if not text:
                continue
            style = (paragraph.style.name if paragraph.style is not None else "") or ""
            level = style.removeprefix("Heading ").strip()
            lines.append(("#" * int(level) + " " + text) if style.startswith("Heading ") and level.isdigit() else text)
        elif tag == "tbl":
            table = Table(child, document)
            for row in table.rows:
                lines.append(" | ".join(cell.text.strip() for cell in row.cells))
    return unpaged("\n".join(lines), part_chars)


def read_pptx(path: Path, part_chars: int) -> Text:
    from pptx import Presentation

    deck = Presentation(str(path))
    slides: list[str] = []
    for slide in deck.slides:
        lines: list[str] = []
        for shape in slide.shapes:
            if shape.has_text_frame and shape.text_frame.text.strip():
                lines.append(shape.text_frame.text.strip())
            elif getattr(shape, "has_table", False) and shape.has_table:
                for row in shape.table.rows:
                    lines.append(" | ".join(cell.text.strip() for cell in row.cells))
        if slide.has_notes_slide and slide.notes_slide.notes_text_frame is not None:
            notes = slide.notes_slide.notes_text_frame.text.strip()
            if notes:
                lines.append("Notes: " + notes)
        slides.append("\n".join(lines))
    if not any(slides):
        return Text("slide", problem="empty")
    return Text("slide", slides, [str(i + 1) for i in range(len(slides))])


def read_xlsx(path: Path, part_chars: int) -> Text:
    from openpyxl import load_workbook

    book = load_workbook(path, read_only=True, data_only=True)
    sheets, names = [], []
    try:
        for sheet in book.worksheets:
            rows = []
            for row in sheet.iter_rows(values_only=True):
                cells = ["" if v is None else str(v) for v in row]
                while cells and not cells[-1]:
                    cells.pop()
                if cells:
                    rows.append(" | ".join(cells))
            sheets.append("\n".join(rows))
            names.append(sheet.title)
    finally:
        book.close()
    if not any(sheets):
        return Text("sheet", problem="empty")
    return Text("sheet", sheets, names)


def read_csv(path: Path, part_chars: int) -> Text:
    text = decoded(path.read_bytes())
    try:
        dialect = csv.Sniffer().sniff(text[:4096], delimiters=",;\t|")
        rows = [" | ".join(row) for row in csv.reader(io.StringIO(text), dialect)]
        text = "\n".join(rows)
    except csv.Error:
        pass  # not a table it can tell apart: read as it is
    return unpaged(text, part_chars)


def read_plain(path: Path, part_chars: int) -> Text:
    return unpaged(decoded(path.read_bytes()), part_chars)


def unpaged(text: str, part_chars: int) -> Text:
    parts = in_parts(text, part_chars)
    if not parts:
        return Text("part", problem="empty")
    return Text("part", parts, [str(i + 1) for i in range(len(parts))])


@dataclass(frozen=True)
class Kind:
    media: str
    read: Callable[[Path, int], Text]
    # Its name for the model ("PDF", "Word document").
    name: str


KINDS: dict[str, Kind] = {
    "pdf": Kind("application/pdf", read_pdf, "PDF"),
    "docx": Kind("application/vnd.openxmlformats-officedocument.wordprocessingml.document", read_docx, "Word document"),
    "pptx": Kind("application/vnd.openxmlformats-officedocument.presentationml.presentation", read_pptx, "slide deck"),
    "xlsx": Kind("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", read_xlsx, "spreadsheet"),
    "csv": Kind("text/csv", read_csv, "CSV table"),
    "txt": Kind("text/plain", read_plain, "text"),
    "md": Kind("text/markdown", read_plain, "Markdown text"),
}
# Other names a kind goes by.
ALIASES = {"markdown": "md", "text": "txt"}
MEDIA = {kind.media: ext for ext, kind in KINDS.items()} | {"application/x-pdf": "pdf", "text/x-markdown": "md"}


def kind_of(filename: str, media: str | None = None) -> str | None:
    """The kind of a file by its extension, or by its media type when it has none. None when Medra does not read it."""
    ext = Path(filename).suffix.lower().lstrip(".")
    ext = ALIASES.get(ext, ext)
    if ext in KINDS:
        return ext
    if not ext and media:
        return MEDIA.get(media.split(";")[0].strip().lower())
    return None


def extract(path: Path, kind: str, part_chars: int, max_chars: int) -> Text:
    """The text of the file at [path], read as [kind]. Never raises: what cannot be read comes back with its problem."""
    reader = KINDS.get(kind)
    if reader is None:
        return Text("part", problem="unreadable")
    try:
        text = reader.read(path, part_chars)
    except Exception:  # a damaged or protected file is told to the person, not a failure of the server
        log.warning("reading an attachment failed", exc_info=True)
        return Text("part", problem="unreadable")
    if text.problem is None and text.chars > max_chars:
        kept, total = [], 0
        for part in text.parts:
            if total + len(part) > max_chars:
                kept.append(part[: max_chars - total])
                break
            kept.append(part)
            total += len(part)
        text.parts, text.labels, text.cut = kept, text.labels[: len(kept)], True
    return text
