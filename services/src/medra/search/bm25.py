"""Okapi BM25 over short texts (the lines of the notes), in plain Python.

Written here rather than taken from `bm25s`: the corpus is one person's notes (thousands of lines, not millions), the
lines change one at a time, and this way `bm25` mode works without the `search` extra.
"""

import math
import re
import unicodedata
from collections import Counter
from collections.abc import Collection, Sequence

WORD = re.compile(r"\w+")


def fold(text: str) -> str:
    """[text] in lower case and without accents ("Médico" and "medico" are one word)."""
    return "".join(c for c in unicodedata.normalize("NFKD", text.lower()) if not unicodedata.combining(c))


def tokens(text: str, stopwords: Collection[str] = ()) -> list[str]:
    """[text]'s words, folded, without one-letter words and [stopwords] (given folded)."""
    return [word for word in WORD.findall(fold(text)) if len(word) > 1 and word not in stopwords]


def bm25_scores(query: Sequence[str], docs: Sequence[Sequence[str]], k1: float = 1.5, b: float = 0.75) -> list[float]:
    """Each of [docs]' BM25 score for [query], all as token lists. 0 for a doc that shares no word with the query."""
    if not docs:
        return []
    count = len(docs)
    average = sum(len(doc) for doc in docs) / count or 1.0
    df: Counter[str] = Counter(word for doc in docs for word in set(doc))
    idf = {word: math.log(1 + (count - df[word] + 0.5) / (df[word] + 0.5)) for word in set(query) if df[word]}
    scores: list[float] = []
    for doc in docs:
        tf = Counter(word for word in doc if word in idf)
        norm = k1 * (1 - b + b * len(doc) / average)
        scores.append(sum(idf[word] * n * (k1 + 1) / (n + norm) for word, n in tf.items()))
    return scores
