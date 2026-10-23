"""Files attached to a conversation (medra/attachments): every kind is read through one function, the phone gets an id,
a name, a kind and a size but never the text, the model gets a short file whole and a long one through attachment_read,
the app planner and builder see them too, and they go with their conversation."""

import asyncio
import json
from pathlib import Path

import pytest
from fastapi.testclient import TestClient

from medra.attachments.extract import KINDS, extract, kind_of
from medra.attachments.store import TOOL, Shelf, attachment_tools, with_attachments, with_current
from medra.harness.manifest import AgentManifest
from medra.harness.runs import CURRENT, Runs, Scope
from medra.maker.agent import load_maker
from medra.maker.planner import load_planner, planner_tools
from medra.apps.book import AppBook
from medra.providers.base import ToolCall
from medra.server import create_app
from medra.settings import Settings
from tests.test_runs import Gated, read, settings, until


def pdf_bytes(pages: list[str]) -> bytes:
    """A small PDF with one line of text per page (an empty one has no text at all, like a scan)."""
    objects = ["<< /Type /Catalog /Pages 2 0 R >>", ""]
    kids = []
    font = 3
    objects.append("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>")
    for text in pages:
        content = f"BT /F1 18 Tf 72 720 Td ({text}) Tj ET".encode() if text else b""
        objects.append(f"<< /Length {len(content)} >>\nstream\n".encode().decode() + content.decode() + "\nendstream")
        objects.append(f"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 {font} 0 R >> >> /Contents {len(objects)} 0 R >>")
        kids.append(len(objects))
    objects[1] = f"<< /Type /Pages /Kids [{' '.join(f'{k} 0 R' for k in kids)}] /Count {len(kids)} >>"
    out = bytearray(b"%PDF-1.4\n")
    offsets = []
    for i, body in enumerate(objects, start=1):
        offsets.append(len(out))
        out += f"{i} 0 obj\n{body}\nendobj\n".encode("latin-1")
    xref = len(out)
    out += f"xref\n0 {len(objects) + 1}\n0000000000 65535 f \n".encode()
    out += b"".join(f"{o:010d} 00000 n \n".encode() for o in offsets)
    out += f"trailer\n<< /Size {len(objects) + 1} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n".encode()
    return bytes(out)


def docx_file(path: Path) -> None:
    import docx

    document = docx.Document()
    document.add_heading("Receta de lentejas", level=1)
    document.add_paragraph("Remojar las lentejas una noche.")
    table = document.add_table(rows=2, cols=2)
    table.cell(0, 0).text, table.cell(0, 1).text = "Ingrediente", "Cantidad"
    table.cell(1, 0).text, table.cell(1, 1).text = "Lentejas", "300 g"
    document.save(str(path))


def pptx_file(path: Path) -> None:
    from pptx import Presentation

    deck = Presentation()
    for title in ("Plan de estudio", "Repaso del tema 2"):
        slide = deck.slides.add_slide(deck.slide_layouts[1])
        slide.shapes.title.text = title
    deck.save(str(path))


def xlsx_file(path: Path) -> None:
    from openpyxl import Workbook

    book = Workbook()
    sheet = book.active
    sheet.title = "Gastos"
    sheet.append(["Fecha", "Concepto", "Euros"])
    sheet.append(["2026-10-01", "Alquiler", 650])
    book.create_sheet("Ingresos").append(["Nómina", 1800])
    book.save(str(path))


def write(path: Path, data: bytes | str) -> None:
    path.write_bytes(data if isinstance(data, bytes) else data.encode())


# Every kind Medra reads: how its fixture is made, what its text must hold, its unit and how many there are.
TABLE = [
    ("pdf", lambda p: write(p, pdf_bytes(["Hola mundo", "Segunda pagina"])), ["Hola mundo", "Segunda pagina"], "page", 2),
    ("docx", docx_file, ["# Receta de lentejas", "Remojar las lentejas", "Lentejas | 300 g"], "part", 1),
    ("pptx", pptx_file, ["Plan de estudio", "Repaso del tema 2"], "slide", 2),
    ("xlsx", xlsx_file, ["Fecha | Concepto | Euros", "Alquiler | 650", "Nómina | 1800"], "sheet", 2),
    ("csv", lambda p: write(p, "nombre;edad\nAna;31\nLuis;29\n"), ["nombre | edad", "Ana | 31"], "part", 1),
    ("txt", lambda p: write(p, "Lista de la compra: pan, leche.".encode("cp1252")), ["Lista de la compra"], "part", 1),
    ("md", lambda p: write(p, "# Notas\n\n- Llamar a Ana\n"), ["# Notas", "Llamar a Ana"], "part", 1),
]


def test_the_table_covers_every_kind_medra_reads_and_the_default_types():
    assert sorted(k for k, *_ in TABLE) == sorted(KINDS) == sorted(Settings().attachments.types)


@pytest.mark.parametrize(("kind", "make", "holds", "unit", "units"), TABLE, ids=[row[0] for row in TABLE])
def test_every_kind_is_read_through_one_function(tmp_path, kind, make, holds, unit, units):
    path = tmp_path / f"file.{kind}"
    make(path)
    text = extract(path, kind, 4000, 100_000)
    assert text.problem is None
    whole = "\n".join(text.parts)
    for piece in holds:
        assert piece in whole, (kind, whole)
    assert text.unit == unit and len(text.parts) == units
    # A file that is not what its name says is unreadable, never a crash.
    write(path, b"\x00\x01 not this kind")
    broken = extract(path, kind, 4000, 100_000)
    assert broken.problem in (None, "unreadable") if kind in ("csv", "txt", "md") else broken.problem == "unreadable"


def test_kinds_by_extension_and_media_type():
    assert kind_of("Informe.PDF") == "pdf" and kind_of("notas.markdown") == "md"
    assert kind_of("sin-extension", "application/pdf") == "pdf"
    assert kind_of("foto.jpg", "image/jpeg") is None and kind_of("programa.exe") is None


def test_a_scanned_pdf_and_a_long_text_say_so(tmp_path):
    path = tmp_path / "file.pdf"
    write(path, pdf_bytes(["", ""]))
    assert extract(path, "pdf", 4000, 100_000).problem == "scanned"
    long = tmp_path / "file.txt"
    write(long, ("línea de texto\n" * 2000))
    text = extract(long, "txt", 1000, 5000)
    assert text.cut and text.chars == 5000 and all(len(p) <= 1000 for p in text.parts)


def upload(client, conversation: str | None, name: str, data: bytes, **form):
    url = f"/conversations/{conversation}/attachments" if conversation else "/attachments"
    return client.post(url, files={"file": (name, data)}, data={k: str(v).lower() for k, v in form.items()}, params={"lang": "es"})


class Seeing(Gated):
    """Gated that also keeps the tools each step was offered."""

    def __init__(self, *answers):
        super().__init__(*answers)
        self.offered: list[list[str]] = []

    async def stream(self, messages, *, model, temperature=None, tools=None):
        self.offered.append([t["function"]["name"] for t in tools or []])
        async for piece in super().stream(messages, model=model, temperature=temperature, tools=tools):
            yield piece


def test_a_file_is_attached_and_a_short_one_reaches_the_model_whole(tmp_path):
    provider = Seeing("Son lentejas.")
    provider.gate.set()
    with TestClient(create_app(settings(tmp_path), provider_of=lambda s, name: provider)) as client:
        made = upload(client, None, "receta.md", "# Lentejas\n\nRemojar una noche.\n".encode())
        assert made.status_code == 200, made.text
        body = made.json()
        conversation = body["conversation"]
        assert body["name"] == "receta.md" and body["type"] == "md" and body["size"] == 31 and body["readable"] and body["note"] is None
        assert body["id"].startswith("a")
        # The upload is an event of the conversation, without the file's text.
        events = read(client, conversation)
        assert [e["type"] for e in events] == ["attachment"] and "Remojar" not in events[0]["text"]
        assert json.loads(events[0]["text"])["id"] == body["id"]
        # A conversation with only a file is not listed until something is said in it.
        assert all(c["id"] != conversation for c in client.get("/conversations").json()["conversations"])
        listed = client.get(f"/conversations/{conversation}/attachments").json()["attachments"]
        assert [a["id"] for a in listed] == [body["id"]]
        started = client.post("/runs", json={"message": "¿qué es esto?", "conversation": conversation}).json()
        until(client, conversation, "done")
        system = provider.calls[0][0]["content"]
        assert "receta.md" in system and "Remojar una noche." in system and TOOL in provider.offered[0]
        assert any(c["id"] == conversation for c in client.get("/conversations").json()["conversations"])
        assert started["conversation"] == conversation


def test_a_long_file_is_read_with_the_tool_and_not_inlined(tmp_path):
    long = "".join(f"Párrafo {i}: texto de relleno sobre el presupuesto.\n" for i in range(600)) + "La cifra clave es 4321 camiones.\n"
    provider = Seeing(ToolCall("1", TOOL, json.dumps({"search": "CAMION"})), "Son 4321.")
    provider.gate.set()
    with TestClient(create_app(settings(tmp_path), provider_of=lambda s, name: provider)) as client:
        conversation = upload(client, None, "presupuesto.txt", long.encode()).json()["conversation"]
        client.post("/runs", json={"message": "¿cuál es la cifra clave?", "conversation": conversation})
        until(client, conversation, "done")
        system = provider.calls[0][0]["content"]
        assert "presupuesto.txt" in system and "attachment_read" in system and "4321" not in system
        told = next(m["content"] for m in provider.calls[1] if m["role"] == "tool")
        assert "4321 camiones" in told and "1 places" in told


def test_uploads_keep_to_their_limits_and_say_why_in_spanish(tmp_path):
    s = settings(tmp_path)
    s = s.model_copy(update={"attachments": s.attachments.model_copy(update={"max_mb": 0.001, "max_per_conversation": 1})})
    with TestClient(create_app(s, provider_of=lambda s, name: Gated())) as client:
        refused = upload(client, "c1", "programa.exe", b"MZ")
        assert refused.status_code == 415 and "No se puede adjuntar programa.exe" in refused.json()["detail"]
        big = upload(client, "c1", "grande.txt", b"x" * 2000)
        assert big.status_code == 413 and "pesa más de" in big.json()["detail"]
        assert not (tmp_path / "conversations" / "c1" / "attachments").exists() or not any((tmp_path / "conversations" / "c1" / "attachments").iterdir())
        assert upload(client, "c1", "a.txt", b"hola").status_code == 200
        assert upload(client, "c1", "b.txt", b"hola").status_code == 409
        assert upload(client, "../x", "a.txt", b"hola").status_code in (400, 404)


def test_a_scanned_pdf_gives_a_clear_message_and_the_agent_is_told(tmp_path):
    provider = Seeing("No puedo leerlo.")
    provider.gate.set()
    with TestClient(create_app(settings(tmp_path), provider_of=lambda s, name: provider)) as client:
        made = upload(client, None, "escaneo.pdf", pdf_bytes(["", ""])).json()
        assert made["readable"] is False and "escaneado" in made["note"]
        broken = upload(client, made["conversation"], "roto.docx", b"PK not a zip").json()
        assert broken["readable"] is False and "No se ha podido leer roto.docx" in broken["note"]
        client.post("/runs", json={"message": "resúmelo", "conversation": made["conversation"]})
        until(client, made["conversation"], "done")
        assert "could not be read" in provider.calls[0][0]["content"]


def test_a_file_is_taken_out_and_the_log_says_so(tmp_path):
    with TestClient(create_app(settings(tmp_path), provider_of=lambda s, name: Gated())) as client:
        made = upload(client, None, "a.txt", b"hola").json()
        conversation = made["conversation"]
        gone = client.delete(f"/conversations/{conversation}/attachments/{made['id']}")
        assert gone.status_code == 200
        assert client.get(f"/conversations/{conversation}/attachments").json()["attachments"] == []
        assert [e["type"] for e in read(client, conversation)] == ["attachment", "attachment_removed"]
        assert client.delete(f"/conversations/{conversation}/attachments/{made['id']}").status_code == 404


def test_an_incognito_conversation_can_start_with_a_file_and_takes_it_when_it_closes(tmp_path):
    provider = Gated("Vale.")
    provider.gate.set()
    with TestClient(create_app(settings(tmp_path), provider_of=lambda s, name: provider)) as client:
        made = upload(client, None, "privado.txt", b"secreto", incognito=True).json()
        conversation = made["conversation"]
        started = client.post("/runs", json={"message": "léelo", "conversation": conversation, "incognito": True})
        assert started.status_code == 200 and started.json()["incognito"] is True
        until(client, conversation, "done")
        assert (tmp_path / "conversations" / conversation / "attachments").exists()
        assert client.delete(f"/conversations/{conversation}").json() == {"ok": True}
        assert not (tmp_path / "conversations" / conversation).exists()
        # A conversation that already has something in it cannot turn incognito with a file.
        plain = upload(client, None, "a.txt", b"hola").json()["conversation"]
        assert upload(client, plain, "b.txt", b"hola", incognito=True).status_code == 409


def test_a_seeded_history_is_kept_when_a_file_came_first(tmp_path):
    provider = Seeing("Sigo.")
    provider.gate.set()
    with TestClient(create_app(settings(tmp_path), provider_of=lambda s, name: provider)) as client:
        conversation = upload(client, "c9", "a.txt", b"hola").json()["conversation"]
        seed = [{"role": "user", "content": "antes"}, {"role": "assistant", "content": "vale"}]
        client.post("/runs", json={"message": "sigue", "conversation": conversation, "history": seed})
        until(client, conversation, "done")
        assert [m["content"] for m in provider.calls[0][1:3]] == ["antes", "vale"]


def shelf_with(tmp_path, files: dict[str, bytes]) -> tuple[Settings, Shelf]:
    s = settings(tmp_path)
    shelf = Shelf(s, s.conversations_dir)
    for name, data in files.items():
        kind = kind_of(name)
        attachment = shelf.new_id()
        where = shelf.where("c1", attachment)
        where.mkdir(parents=True)
        write(where / f"file.{kind}", data)
        shelf.add("c1", attachment, name, kind, len(data))
    return s, shelf


def agent(tools=()) -> AgentManifest:
    return AgentManifest(id="general", name="Medra", icon="sparkles", role="", description="", instructions="Be kind.", model="default", tools=list(tools))


def test_one_function_gives_every_agent_the_files_and_the_tool(tmp_path):
    s, shelf = shelf_with(tmp_path, {"corto.md": b"# Corto\n", "largo.txt": b"x" * 20_000})
    given = with_attachments(agent(["notes_read"]), s, s.conversations_dir, "c1")
    assert given.tools == ["notes_read", TOOL]
    assert "# Corto" in given.instructions and "largo.txt" in given.instructions and "x" * 100 not in given.instructions
    # Without files, or turned off, the agent is as it was.
    assert with_attachments(agent(), s, s.conversations_dir, "c2") == agent()
    off = s.model_copy(update={"attachments": s.attachments.model_copy(update={"enabled": False})})
    assert with_attachments(agent(), off, s.conversations_dir, "c1") == agent()
    # The app planner and the builder, which run inside the turn, go through the same function.
    token = CURRENT.set(Scope(Runs(s.conversations_dir, ""), "c1", "r1"))
    try:
        for role in (load_planner(s), load_maker(s)):
            assert TOOL in role.tools and "corto.md" in role.instructions
        assert with_current(agent(), s).tools == [TOOL]
        assert TOOL in planner_tools(s, AppBook(s))
    finally:
        CURRENT.reset(token)
    assert TOOL not in load_planner(s).tools


def test_the_tool_reads_by_page_by_range_and_by_search(tmp_path):
    pages = [f"Pagina {i} habla de {'presupuesto' if i == 3 else 'otra cosa'}" for i in range(1, 6)]
    s, shelf = shelf_with(tmp_path, {"informe.pdf": pdf_bytes(pages), "notas.txt": ("abc" * 4000).encode()})
    tool = attachment_tools(s.model_copy(update={"attachments": s.attachments.model_copy(update={"read_chars": 1000})}))[0]
    rows = shelf.listing("c1")
    pdf = next(r for r in rows if r["type"] == "pdf")

    async def call(**args):
        token = CURRENT.set(Scope(Runs(s.conversations_dir, ""), "c1", "r1"))
        try:
            return await tool.run(args)
        finally:
            CURRENT.reset(token)

    assert "informe.pdf" in asyncio.run(call()) and "notas.txt" in asyncio.run(call())  # two files: it asks which
    two = asyncio.run(call(file=pdf["id"], page=2, to_page=3))
    assert "--- page 2 ---" in two and "Pagina 3" in two and "Pagina 4" not in two and "Page 3 of 5" in two
    assert "from 1 to 5" in asyncio.run(call(file="informe.pdf", page=9))
    found = asyncio.run(call(file="INFORME.PDF", search="presupuésto"))
    assert "1 places" in found and "page 3" in found
    first = asyncio.run(call(file="notas.txt"))
    assert "characters 0 to 1000 of" in first and "start=1000" in first
    assert "characters 1000 to 2000" in asyncio.run(call(file="notas.txt", start=1000))
    assert "no files" in asyncio.run(tool.run({}))
