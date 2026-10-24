"""Turning texts into vectors, so lines can be found by what they mean.

`LocalEmbedder` runs a small model on this server through fastembed (ONNX on the CPU). It loads the model on first use
and lets it go after `unload_after_seconds` without use, since the server may have little RAM. `ApiEmbedder` asks an
OpenAI-compatible `/embeddings` endpoint instead; it is off unless `memory_search.embeddings` is `api`, because it sends
every line of the notes to that provider.

Every embedder gives rows of unit length, so a dot product is the cosine.
"""

import ctypes
import gc
import importlib.util
import logging
import threading
from collections.abc import Sequence
from typing import Any, Protocol

import numpy as np

from medra.settings import MemorySearch, Provider, Settings, secret

log = logging.getLogger("medra")


class Embedder(Protocol):
    """[name] says which model made a vector: vectors of two names are never mixed."""

    name: str

    def embed(self, texts: Sequence[str]) -> np.ndarray: ...


def unit(rows: Any) -> np.ndarray:
    matrix = np.asarray(rows, dtype=np.float32)
    if matrix.ndim == 1:
        matrix = matrix.reshape(1, -1) if matrix.size else matrix.reshape(0, 0)
    norms = np.linalg.norm(matrix, axis=1, keepdims=True) if matrix.size else np.ones((matrix.shape[0], 1), dtype=np.float32)
    return matrix / np.where(norms == 0, 1, norms)


def trim() -> None:
    """Hand freed heap back to the system (glibc's malloc_trim); nothing elsewhere."""
    try:
        ctypes.CDLL("libc.so.6").malloc_trim(0)
    except (OSError, AttributeError):
        pass


def local_available() -> bool:
    """Whether the `search` extra is installed (fastembed can be imported)."""
    return importlib.util.find_spec("fastembed") is not None


class LocalEmbedder:
    def __init__(self, config: MemorySearch):
        self.config = config
        self.name = f"local:{config.model}"
        self._model: Any = None
        self._lock = threading.Lock()
        self._timer: threading.Timer | None = None

    def _load(self) -> Any:
        if self._model is None:
            from fastembed import TextEmbedding

            self.config.models_dir.mkdir(parents=True, exist_ok=True)
            self._model = TextEmbedding(self.config.model, cache_dir=str(self.config.models_dir), threads=self.config.threads)
            log.info("search: loaded the embedding model %s", self.config.model)
        return self._model

    def unload(self) -> None:
        """Let the model go and give its memory back to the system: without the trim, glibc keeps most of it."""
        with self._lock:
            if self._model is None:
                return
            self._model = None
            gc.collect()
            trim()
            log.info("search: let the embedding model go after %s s without use", self.config.unload_after_seconds)

    def _later(self) -> None:
        if self._timer is not None:
            self._timer.cancel()
        if self.config.unload_after_seconds > 0:
            self._timer = threading.Timer(self.config.unload_after_seconds, self.unload)
            self._timer.daemon = True
            self._timer.start()

    @property
    def loaded(self) -> bool:
        return self._model is not None

    def embed(self, texts: Sequence[str]) -> np.ndarray:
        if not texts:
            return np.zeros((0, 0), dtype=np.float32)
        with self._lock:
            rows = list(self._load().embed(list(texts), batch_size=self.config.batch_size))
            self._later()
        return unit(rows)


class ApiEmbedder:
    def __init__(self, config: MemorySearch, provider: Provider):
        self.config = config
        self.provider = provider
        self.name = f"api:{provider.base_url}:{config.api_model}"

    def embed(self, texts: Sequence[str]) -> np.ndarray:
        if not texts:
            return np.zeros((0, 0), dtype=np.float32)
        from openai import OpenAI

        key = secret(self.provider.api_key_env)
        if not key:
            raise RuntimeError(f"{self.provider.api_key_env} is not set")
        client = OpenAI(base_url=self.provider.base_url, api_key=key)
        rows: list[list[float]] = []
        for start in range(0, len(texts), self.config.batch_size):
            answer = client.embeddings.create(model=self.config.api_model, input=list(texts[start : start + self.config.batch_size]))
            rows += [item.embedding for item in sorted(answer.data, key=lambda item: item.index)]
        return unit(rows)


# One embedder per configuration for the whole process, so every tool set built from the same settings shares one loaded
# model instead of loading its own.
SHARED: dict[str, Embedder] = {}


def embedder_of(settings: Settings) -> Embedder | None:
    """The embedder `memory_search` asks for, or None when the mode needs none or it cannot run here (the extra is not
    installed, the provider is unknown). None means a search by meaning falls back to the substring scan."""
    config = settings.memory_search
    if config.mode != "hybrid":
        return None
    if config.embeddings == "api":
        provider = settings.providers.get(config.api_provider or "")
        if provider is None:
            log.warning("search: memory_search.api_provider %r is not a provider; notes are searched as written", config.api_provider)
            return None
        key = "api " + config.model_dump_json() + provider.model_dump_json()
        if key not in SHARED:
            SHARED[key] = ApiEmbedder(config, provider)
        return SHARED[key]
    if not local_available():
        log.warning("search: hybrid search needs the search extra (uv sync --extra search); notes are searched as written")
        return None
    return local_embedder(settings)


def local_embedder(settings: Settings) -> Embedder | None:
    """The local model of `memory_search`, shared with every other user of it (the notes search, the router), whatever
    mode the notes are searched in. None when the `search` extra is not installed."""
    if not local_available():
        return None
    config = settings.memory_search
    key = "local " + config.model_dump_json()
    if key not in SHARED:
        SHARED[key] = LocalEmbedder(config)
    return SHARED[key]
