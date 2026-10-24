"""Hybrid search: BM25 over the words, embeddings over the meaning, both rankings fused by reciprocal rank (RRF).

`bm25` and `fuse` need nothing beyond numpy. Embeddings run on a small local model through fastembed, which comes with
the `search` extra (`uv sync --extra search`); without it, a search that asks for meaning falls back to the substring
scan. The notes' search (`NotesSearch`) is the first user; the event router can reuse the same pieces.
"""

from medra.search.bm25 import bm25_scores, tokens
from medra.search.embed import (
    ApiEmbedder,
    Embedder,
    LocalEmbedder,
    embedder_of,
    local_available,
)
from medra.search.fuse import fuse
from medra.search.notes import MODES, Line, NotesSearch

__all__ = ["MODES", "ApiEmbedder", "Embedder", "Line", "LocalEmbedder", "NotesSearch", "bm25_scores", "embedder_of", "fuse", "local_available", "tokens"]
