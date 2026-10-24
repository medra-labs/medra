"""Hybrid search over the notes (medra/search): fusion, BM25, the index that is rebuilt from the notes, the fallback to
the substring scan without the `search` extra, and recall@5 per mode over synthetic notes.

No model is downloaded: a fake embedder maps words to a few made-up concepts. One optional test runs the real model when
MEDRA_SEARCH_MODELS_DIR points at a folder that already holds it.
"""

import asyncio
import os
import zlib
from pathlib import Path
from typing import get_args

import numpy as np
import pytest

from medra.memory.book import MemoryBook
from medra.search import embed
from medra.search.bm25 import bm25_scores, tokens
from medra.search.embed import embedder_of, local_available, unit
from medra.search.fuse import fuse
from medra.search.notes import FILE, MODES, NotesSearch
from medra.settings import MemorySearch, Settings
from medra.tools.notes import notes_tools

# --- a fake embedder -----------------------------------------------------------------------------------------------

# Words that mean the same thing share a concept; any other word lands, weakly, in one of a few hashed buckets.
CONCEPTS = {
    "teeth": "dentista dientes muela muelas odontologo dentist teeth tooth",
    "doctor": "medico medica doctor doctora cita consulta appointment",
    "allergy": "alergia alergico alergica penicilina antibiotico allergy allergic",
    "home": "vivo vive casa piso ciudad mudanza mude live home lives",
    "work": "trabajo trabajas empresa oficina curro job work works empleo",
    "pet": "gato gata perro mascota cat dog pet",
    "sport": "correr corro gimnasio entreno deporte running gym run train",
    "food": "comida comer cocina cenar vegetariano carne food eat eats meat",
    "music": "musica guitarra piano canciones tocar music guitar",
    "family": "hermana hermano madre padre familia sister brother mother family",
    "birthday": "cumpleanos cumple nacio birthday born",
    "sleep": "dormir duermo sueno cama acostarse sleep bed",
    "study": "estudio estudiar clase examen curso universidad study exam course",
    "car": "coche conducir carnet car drive",
    "language": "ingles idioma idiomas aleman english language german",
}
CONCEPT_OF = {word: i for i, words in enumerate(CONCEPTS.values()) for word in words.split()}
BUCKETS = 1024


class FakeEmbedder:
    def __init__(self, name: str = "fake"):
        self.name = name
        self.calls: list[list[str]] = []

    def embed(self, texts):
        self.calls.append(list(texts))
        rows = []
        for text in texts:
            row = np.zeros(len(CONCEPTS) + BUCKETS, dtype=np.float32)
            for word in tokens(text):
                if word in CONCEPT_OF:
                    row[CONCEPT_OF[word]] += 1.0
                else:
                    row[len(CONCEPTS) + zlib.crc32(word.encode()) % BUCKETS] += 0.2
            rows.append(row)
        return unit(rows)

    @property
    def embedded(self) -> int:
        return sum(len(call) for call in self.calls)


class Broken:
    name = "broken"

    def embed(self, texts):
        raise RuntimeError("the model is gone")


# --- synthetic notes and questions ---------------------------------------------------------------------------------

NOTES = {
    "salud": [
        "Cita con la dentista el jueves a las 10",
        "Alergia a la penicilina",
        "Toma vitamina D por las mañanas",
        "El médico de cabecera se llama Dr. Ejemplo",
    ],
    "casa": [
        "Vive en Ciudadela desde hace dos años",
        "El piso tiene balcón y mucha luz",
        "La basura se saca los martes",
    ],
    "trabajo": [
        "Trabaja de diseñadora en una empresa pequeña",
        "La oficina está a veinte minutos en bici",
        "Reunión de equipo cada lunes a las 9",
    ],
    "gente": [
        "Su hermana Ana cumple años el 3 de mayo",
        "Su madre prefiere que la llamen por la tarde",
        "Amigo de la infancia: Leo",
    ],
    "gustos": [
        "Es vegetariana, no come carne",
        "Toca la guitarra los fines de semana",
        "Le encanta el café solo",
        "Tiene un gato que se llama Miso",
    ],
    "rutinas": [
        "Sale a correr tres veces por semana",
        "Se acuesta hacia las once y media",
        "Estudia alemán con una app cada noche",
        "No tiene coche, va en transporte público",
    ],
}

# (question, the note and the start of the line that answers it). None: the notes say nothing about it.
QUESTIONS: list[tuple[str, tuple[str, str] | None]] = [
    ("penicilina", ("salud", "Alergia")),
    ("dentista", ("salud", "Cita con la dentista")),
    ("¿Cuándo tengo que ir al dentista?", ("salud", "Cita con la dentista")),
    ("¿Tengo alguna alergia a antibióticos?", ("salud", "Alergia")),
    ("muela", ("salud", "Cita con la dentista")),
    ("vitamina", ("salud", "Toma vitamina")),
    ("¿Cómo se llama mi médico?", ("salud", "El médico")),
    ("doctor", ("salud", "El médico")),
    ("¿Dónde vivo?", ("casa", "Vive en")),
    ("ciudad", ("casa", "Vive en")),
    ("balcón", ("casa", "El piso")),
    ("¿Qué día se saca la basura?", ("casa", "La basura")),
    ("¿En qué trabajo?", ("trabajo", "Trabaja de")),
    ("job", ("trabajo", "Trabaja de")),
    ("¿A qué distancia está la oficina?", ("trabajo", "La oficina")),
    ("reunión", ("trabajo", "Reunión")),
    ("¿Cuándo es el cumpleaños de mi hermana?", ("gente", "Su hermana")),
    ("sister birthday", ("gente", "Su hermana")),
    ("¿Cuándo llamo a mi madre?", ("gente", "Su madre")),
    ("Leo", ("gente", "Amigo")),
    ("¿Como carne?", ("gustos", "Es vegetariana")),
    ("comida", ("gustos", "Es vegetariana")),
    ("¿Qué instrumento toco? música", ("gustos", "Toca la guitarra")),
    ("guitarra", ("gustos", "Toca la guitarra")),
    ("café", ("gustos", "Le encanta")),
    ("¿Tengo mascota?", ("gustos", "Tiene un gato")),
    ("cat", ("gustos", "Tiene un gato")),
    ("Miso", ("gustos", "Tiene un gato")),
    ("¿Hago deporte?", ("rutinas", "Sale a correr")),
    ("running", ("rutinas", "Sale a correr")),
    ("¿A qué hora me voy a dormir?", ("rutinas", "Se acuesta")),
    ("¿Qué idioma estudio?", ("rutinas", "Estudia alemán")),
    ("alemán", ("rutinas", "Estudia alemán")),
    ("¿Tengo coche?", ("rutinas", "No tiene coche")),
    ("transporte", ("rutinas", "No tiene coche")),
    ("¿Cuál es mi número de pasaporte?", None),
    ("¿Qué opina de la política?", None),
    ("tarjeta de crédito", None),
    ("¿Cuántos hijos tengo?", None),
    ("vacaciones en la playa", None),
]


def write_notes(folder: Path, notes: dict[str, list[str]] = NOTES) -> None:
    folder.mkdir(parents=True, exist_ok=True)
    for name, lines in notes.items():
        (folder / f"{name}.md").write_text("# " + name + "\n\n" + "\n".join(f"- {line}" for line in lines) + "\n")


def finder(tmp_path: Path, mode: str = "hybrid", embedder=None, **config) -> NotesSearch:
    notes = tmp_path / "notes"
    if not notes.exists():
        write_notes(notes)
    return NotesSearch(MemoryBook(notes), MemorySearch(mode=mode, **config), embedder)


def recall_at_5(search: NotesSearch) -> tuple[float, float]:
    """recall@5 over the questions with an answer, and the share of questions without one that found nothing."""
    found = abstained = 0
    answerable = [(q, a) for q, a in QUESTIONS if a]
    unanswerable = [q for q, a in QUESTIONS if a is None]
    for question, (note, start) in answerable:
        hits = search.search(question)[:5]
        found += any(hit.note == note and hit.text.lstrip("- ").startswith(start) for hit in hits)
    for question in unanswerable:
        abstained += not search.search(question)
    return found / len(answerable), abstained / len(unanswerable)


# --- fusion and BM25 -----------------------------------------------------------------------------------------------


def test_fusion_sums_reciprocal_ranks():
    fused = dict(fuse([["a", "b", "c"], ["c", "a"]], k=60))
    assert fused["a"] == pytest.approx(1 / 61 + 1 / 62)
    assert fused["b"] == pytest.approx(1 / 62)
    assert fused["c"] == pytest.approx(1 / 63 + 1 / 61)
    assert [item for item, _ in fuse([["a", "b", "c"], ["c", "a"]], k=60)] == ["a", "c", "b"]


def test_fusion_weights_and_empty_rankings():
    assert [item for item, _ in fuse([["a", "b"], ["b", "a"]], k=1, weights=[1.0, 3.0])] == ["b", "a"]
    assert [item for item, _ in fuse([[], ["x"]])] == ["x"]
    assert fuse([]) == []
    with pytest.raises(ValueError):
        fuse([["a"]], weights=[1.0, 2.0])


def test_bm25_folds_accents_and_prefers_the_rarer_word():
    assert tokens("Médico, CITA a las 10") == ["medico", "cita", "las", "10"]
    assert tokens("la cita", {"la"}) == ["cita"]
    docs = [tokens(text) for text in ["cita cita cita", "cita con el dentista", "nada que ver"]]
    scores = bm25_scores(tokens("dentista cita"), docs)
    assert scores[2] == 0
    assert scores[1] > scores[0] > 0


# --- modes ---------------------------------------------------------------------------------------------------------


def test_every_mode_has_one_search_function_and_runs(tmp_path):
    modes = get_args(MemorySearch.model_fields["mode"].annotation)
    assert set(modes) == set(MODES)
    for mode in modes:
        search = finder(tmp_path, mode, FakeEmbedder())
        assert search.mode == mode
        hits = search.search("guitarra")
        assert hits and hits[0].note == "gustos", mode
        assert len(finder(tmp_path, mode, FakeEmbedder(), max_results=2).search("a")) <= 2


def test_hybrid_without_an_embedder_searches_as_written(tmp_path):
    search = finder(tmp_path, "hybrid", None)
    assert search.mode == "substring"
    assert [hit.text for hit in search.search("guitarra")] == ["- Toca la guitarra los fines de semana"]
    assert search.search("¿Qué instrumento toco?") == []


def test_a_broken_embedder_searches_as_written(tmp_path):
    search = finder(tmp_path, "hybrid", Broken())
    assert [hit.note for hit in search.search("penicilina")] == ["salud"]


def test_without_the_extra_notes_search_answers_exactly_as_before(tmp_path, monkeypatch):
    monkeypatch.setattr(embed, "local_available", lambda: False)
    settings = Settings(memory_search=MemorySearch(mode="hybrid"))
    assert embedder_of(settings) is None
    notes = tmp_path / "notes"
    write_notes(notes)
    book = MemoryBook(notes)
    before = {e.tool.name: e for e in notes_tools(notes, memory=book)}["notes_search"]
    after = {e.tool.name: e for e in notes_tools(notes, memory=book, search=NotesSearch.of(settings, book))}["notes_search"]
    for question, _ in QUESTIONS + [("", None), ("A", None)]:
        assert asyncio.run(after.run({"query": question})) == asyncio.run(before.run({"query": question}))


def test_the_api_embedder_is_used_only_when_asked_for(monkeypatch):
    monkeypatch.setattr(embed, "local_available", lambda: False)
    assert embedder_of(Settings()) is None
    assert embedder_of(Settings(memory_search=MemorySearch(mode="hybrid", embeddings="api"))) is None
    chosen = embedder_of(Settings(memory_search=MemorySearch(mode="hybrid", embeddings="api", api_provider="deepseek")))
    assert isinstance(chosen, embed.ApiEmbedder)


def test_one_loaded_model_is_shared(monkeypatch):
    monkeypatch.setattr(embed, "local_available", lambda: True)
    settings = Settings(memory_search=MemorySearch(mode="hybrid"))
    first = embedder_of(settings)
    assert isinstance(first, embed.LocalEmbedder) and not first.loaded
    assert embedder_of(settings) is first


# --- the index -----------------------------------------------------------------------------------------------------


def test_the_index_embeds_only_new_lines_and_forgets_old_ones(tmp_path):
    fake = FakeEmbedder()
    search = finder(tmp_path, "hybrid", fake)
    search.search("gato")
    lines = len(search.lines())
    assert fake.embedded == lines + 1  # every line, then the question
    search.search("gato")
    assert fake.embedded == lines + 2  # only the question
    notes = tmp_path / "notes"
    (notes / "casa.md").write_text((notes / "casa.md").read_text().replace("Ciudadela", "Puerto Nuevo"))
    hits = search.search("¿Dónde vivo?")
    assert fake.embedded == lines + 4  # the changed line and the question
    assert any("Puerto Nuevo" in hit.text for hit in hits)
    assert not any("Ciudadela" in hit.text for hit in hits)
    assert len(search.cache.vectors) == lines


def test_the_index_is_kept_and_read_back(tmp_path):
    search = finder(tmp_path, "hybrid", FakeEmbedder())
    search.search("gato")
    assert (search.folder / FILE).is_file()
    again = FakeEmbedder()
    finder(tmp_path, "hybrid", again).search("gato")
    assert again.embedded == 1
    other = FakeEmbedder("another model")
    finder(tmp_path, "hybrid", other).search("gato")
    assert other.embedded == len(search.lines()) + 1


def test_rebuild_embeds_every_line_again(tmp_path):
    fake = FakeEmbedder()
    search = finder(tmp_path, "hybrid", fake)
    search.search("gato")
    count = fake.embedded
    assert search.rebuild() == len(search.lines())
    assert fake.embedded == count + len(search.lines())
    assert finder(tmp_path, "bm25", None).rebuild() == 0


def test_a_broken_index_file_is_built_again(tmp_path):
    search = finder(tmp_path, "hybrid", FakeEmbedder())
    search.folder.mkdir(parents=True)
    (search.folder / FILE).write_bytes(b"not an index")
    assert search.search("guitarra")


def test_one_search_embeds_at_most_its_budget(tmp_path):
    fake = FakeEmbedder()
    search = finder(tmp_path, "hybrid", fake, max_embed_per_search=3)
    assert search.search("penicilina")  # still found by its words
    assert fake.embedded == 3 + 1
    search.search("penicilina")
    assert len(search.cache.vectors) == 6


def test_the_index_lives_in_the_memory_folder_unless_set(tmp_path):
    search = finder(tmp_path, "hybrid", FakeEmbedder())
    assert search.folder == tmp_path / "notes" / ".memory" / "search"
    elsewhere = NotesSearch(MemoryBook(tmp_path / "notes"), MemorySearch(mode="hybrid", dir=tmp_path / "idx"), FakeEmbedder())
    assert elsewhere.folder == tmp_path / "idx"


# --- recall over the fixture ---------------------------------------------------------------------------------------


def test_recall_at_5_per_mode(tmp_path):
    results = {mode: recall_at_5(finder(tmp_path, mode, FakeEmbedder())) for mode in MODES}
    print("\nrecall@5 / abstained:", {mode: (round(r, 2), round(a, 2)) for mode, (r, a) in results.items()})
    substring, bm25, hybrid = (results[m][0] for m in ("substring", "bm25", "hybrid"))
    assert hybrid >= bm25 >= substring
    assert hybrid >= 0.9
    assert results["hybrid"][1] >= 0.8
    assert results["bm25"][1] >= 0.8


@pytest.mark.skipif(not (local_available() and os.environ.get("MEDRA_SEARCH_MODELS_DIR")), reason="needs the search extra and MEDRA_SEARCH_MODELS_DIR holding the model")
def test_recall_with_the_real_model(tmp_path):
    config = MemorySearch(mode="hybrid", models_dir=Path(os.environ["MEDRA_SEARCH_MODELS_DIR"]))
    real = finder(tmp_path, "hybrid", embed.LocalEmbedder(config), models_dir=config.models_dir)
    words = finder(tmp_path, "bm25")
    hybrid, _ = recall_at_5(real)
    bm25, _ = recall_at_5(words)
    print(f"\nreal model recall@5: hybrid {hybrid:.2f}, bm25 {bm25:.2f}")
    assert hybrid >= bm25
