"""Searching the person's notes line by line, in the mode `memory_search.mode` names.

`substring` is the scan `notes_search` always did. `bm25` ranks the lines by the words they share with the question.
`hybrid` adds a ranking by meaning (cosine between embeddings) and fuses both with RRF. A line is a candidate only if it
shares a word with the question or is at least `min_similarity` close in meaning, so a question the notes say nothing
about finds nothing.

The notes are the source. The index is only a cache of each line's vector, keyed by the line's text, in
`<memory_dir>/search`: every search reads the notes as they are now, embeds the lines it has no vector for (at most
`max_embed_per_search`) and forgets the vectors of lines that left the notes, so an edit, an invalidated line or a note
changed outside Medra is seen at the next search. `rebuild` embeds every line again.
"""

import hashlib
import logging
import os
import threading
from collections.abc import Callable
from dataclasses import dataclass
from pathlib import Path
from typing import Any

import numpy as np

from medra.memory.book import MemoryBook
from medra.search.bm25 import bm25_scores, fold, tokens
from medra.search.embed import Embedder, embedder_of
from medra.search.fuse import fuse
from medra.settings import MemorySearch, Settings

log = logging.getLogger("medra")

FILE = "vectors.npz"


@dataclass(frozen=True)
class Line:
    note: str
    text: str


def key_of(text: str) -> str:
    return hashlib.sha256(text.encode("utf-8")).hexdigest()[:20]


class VectorCache:
    """Each line's vector by the hash of its text, for one embedder, kept in one `.npz` file."""

    def __init__(self, folder: Path, model: str):
        self.file = folder / FILE
        self.model = model
        self.vectors: dict[str, np.ndarray] = {}
        self.loaded = False

    def load(self) -> None:
        if self.loaded:
            return
        self.loaded = True
        if not self.file.is_file():
            return
        try:
            with np.load(self.file, allow_pickle=False) as data:
                if str(data["model"]) != self.model:
                    return
                self.vectors = dict(zip((str(k) for k in data["keys"]), data["vectors"], strict=True))
        except (OSError, ValueError, KeyError) as error:
            log.warning("search: the index in %s could not be read (%s); it is built again", self.file, error)
            self.vectors = {}

    def save(self) -> None:
        self.file.parent.mkdir(parents=True, exist_ok=True)
        keys = list(self.vectors)
        matrix = np.stack([self.vectors[k] for k in keys]) if keys else np.zeros((0, 0), dtype=np.float32)
        temporary = self.file.with_suffix(".tmp")
        with temporary.open("wb") as handle:
            np.savez(handle, model=np.array(self.model), keys=np.array(keys, dtype=str), vectors=matrix.astype(np.float32))
        os.replace(temporary, self.file)

    def clear(self) -> None:
        self.vectors = {}
        self.loaded = True


class NotesSearch:
    def __init__(self, book: MemoryBook, config: MemorySearch, embedder: Embedder | None = None, folder: Path | None = None):
        self.book = book
        self.config = config
        self.embedder = embedder
        self.folder = folder or config.dir or book.meta_dir / "search"
        self.cache = VectorCache(self.folder, embedder.name) if embedder is not None else None
        self._lock = threading.Lock()

    @classmethod
    def of(cls, settings: Settings, book: MemoryBook) -> "NotesSearch":
        return cls(book, settings.memory_search, embedder_of(settings))

    @property
    def mode(self) -> str:
        """The mode that runs: `hybrid` without an embedder runs as `substring`, as Medra searched before."""
        if self.config.mode == "hybrid" and self.embedder is None:
            return "substring"
        return self.config.mode

    def lines(self) -> list[Line]:
        return [Line(name, raw.strip()) for name in self.book.names() for raw in self.book.read(name).splitlines() if raw.strip()]

    def search(self, query: str) -> list[Line]:
        """The lines that answer [query], best first (note order for `substring`), at most `max_results`."""
        mode = self.mode
        try:
            return MODES[mode](self, query)[: self.config.max_results]
        except Exception as error:  # a broken model or endpoint must not stop the search
            if mode == "substring":
                raise
            log.warning("search: %s search failed (%s); the notes are searched as written", mode, error)
            return substring(self, query)[: self.config.max_results]

    # --- the index ------------------------------------------------------------------------------------------------

    def vectors(self, lines: list[Line], budget: int | None) -> dict[str, np.ndarray]:
        """Each line's vector by its key, embedding at most [budget] lines that have none (None: all), forgetting the
        vectors of lines no longer in the notes, and saving the cache when it changed."""
        assert self.embedder is not None and self.cache is not None
        with self._lock:
            self.cache.load()
            wanted = {key_of(line.text): line.text for line in lines}
            missing = [key for key in wanted if key not in self.cache.vectors]
            if budget is not None:
                missing = missing[:budget]
            gone = [key for key in self.cache.vectors if key not in wanted]
            for key in gone:
                del self.cache.vectors[key]
            if missing:
                rows = self.embedder.embed([self.config.passage_prefix + wanted[key] for key in missing])
                self.cache.vectors.update(zip(missing, rows, strict=True))
            if missing or gone:
                self.cache.save()
            return {key: self.cache.vectors[key] for key in wanted if key in self.cache.vectors}

    def rebuild(self) -> int:
        """Embed every line of the notes again, from nothing. How many lines the index holds after."""
        if self.embedder is None or self.cache is None:
            return 0
        with self._lock:
            self.cache.clear()
        return len(self.vectors(self.lines(), None))


def substring(search: NotesSearch, query: str) -> list[Line]:
    asked = query.lower()
    return [Line(name, raw.strip()) for name in search.book.names() for raw in search.book.read(name).splitlines() if asked in raw.lower()]


def by_words(search: NotesSearch, lines: list[Line], query: str) -> list[int]:
    """The places of the lines that share a word with [query], best first."""
    stop = {fold(word) for word in search.config.stopwords}
    scores = bm25_scores(tokens(query, stop), [tokens(line.text, stop) for line in lines], search.config.bm25_k1, search.config.bm25_b)
    return [i for i in sorted(range(len(lines)), key=lambda i: -scores[i]) if scores[i] > 0]


def bm25(search: NotesSearch, query: str) -> list[Line]:
    lines = search.lines()
    return [lines[i] for i in by_words(search, lines, query)]


def hybrid(search: NotesSearch, query: str) -> list[Line]:
    assert search.embedder is not None
    lines = search.lines()
    words = by_words(search, lines, query)
    known = search.vectors(lines, search.config.max_embed_per_search)
    asked = search.embedder.embed([search.config.query_prefix + query])[0]
    similar = [(i, float(known[k] @ asked)) for i, line in enumerate(lines) if (k := key_of(line.text)) in known]
    meaning = [i for i, score in sorted(similar, key=lambda pair: -pair[1]) if score >= search.config.min_similarity]
    fused = fuse([words, meaning], search.config.rrf_k, [search.config.bm25_weight, search.config.embeddings_weight])
    return [lines[i] for i, _ in fused]


# Every mode `memory_search.mode` can name, and the one function that searches in it.
MODES: dict[str, Callable[[NotesSearch, str], list[Line]]] = {"substring": substring, "bm25": bm25, "hybrid": hybrid}


def describe(search: NotesSearch) -> dict[str, Any]:
    """What the search runs as now, for a log or a check."""
    return {"asked": search.config.mode, "runs": search.mode, "embedder": getattr(search.embedder, "name", None), "folder": str(search.folder)}
