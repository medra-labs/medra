"""What the person's corrections taught the event router (docs/plans/phase-3-4-decide-and-know.md, 3.3).

On a wake the router caused, the person can say "not for this agent" or "send it to…". Either way the event's text is
kept as a negative example of the agent it went to; "send it to" also keeps it as a positive example of the other agent
and learns that agent keywords from the proper names in it (a teacher, a gym), since those are what a few words of
description never say. The router reads them on the next event (wake/router.py, `candidates_of`).

A learned keyword starts at `router.learned_keyword_weight`, so one correction puts the agent in the grey zone rather
than past it, gets surer each time a correction teaches it again, and fades by half every `router.keyword_half_life_days`
it sends nothing. Every example and keyword is listed and can be deleted (GET and DELETE /router/agents/{id}/...).
Kept as one JSON file, `router.file` (unset, wake_dir/router.json).
"""

import json
import re
import threading
import uuid
from collections.abc import Callable, Collection
from datetime import datetime
from pathlib import Path
from typing import Any

from medra.search.bm25 import fold, tokens
from medra.settings import Settings

# A word as written, letters first (digits, amounts and times are never names).
WORD = re.compile(r"[^\W\d_][\w'’-]*")
# What ends a sentence, so the word after it is capitalised for that reason only.
SENTENCE_END = re.compile(r"[.:!?¡¿;\n]\s*$")


class CorrectionError(Exception):
    def __init__(self, message: str, status: int = 400):
        super().__init__(message)
        self.status = status


def proper_names(text: str, label: str, common: Collection[str], limit: int, min_chars: int) -> list[str]:
    """The words of [text] that look like proper names: capitalised where a sentence does not start (the text's start, the
    start after the app's [label], or after a sentence's end), at least [min_chars] long, and not in [common] (folded: stop
    words, the app's name and words other agents already have). At most [limit], in order, each once."""
    body = text
    if label and fold(body).startswith(fold(label)):
        body = body[len(label) :]
    out: list[str] = []
    for match in WORD.finditer(body):
        word = match.group(0).strip("'’-")
        before = body[: match.start()]
        if not word[:1].isupper() or not before.strip() or SENTENCE_END.search(before):
            continue
        folded = fold(word)
        if len(folded) < min_chars or folded in common or folded in out:
            continue
        out.append(folded)
        if len(out) >= limit:
            break
    return out


class RouterMemory:
    """The examples and keywords corrections left, per agent: `{"agents": {id: {"examples": [...], "keywords": [...]}}}`.
    An example is `{id, text, positive, at}`; a keyword `{word, weight, at, used}` (weight as taught, before fading)."""

    def __init__(self, settings: Settings, now: Callable[[], datetime]):
        self.settings = settings
        self.now = now
        self._lock = threading.Lock()

    @property
    def file(self) -> Path:
        return self.settings.router.file or self.settings.wake_dir / "router.json"

    def _read(self) -> dict[str, Any]:
        try:
            data = json.loads(self.file.read_text())
        except (OSError, json.JSONDecodeError):
            return {"agents": {}}
        return data if isinstance(data, dict) and isinstance(data.get("agents"), dict) else {"agents": {}}

    def _write(self, data: dict[str, Any]) -> None:
        self.file.parent.mkdir(parents=True, exist_ok=True)
        temporary = self.file.with_suffix(".tmp")
        temporary.write_text(json.dumps(data, ensure_ascii=False, indent=1))
        temporary.replace(self.file)

    def _agent(self, data: dict[str, Any], agent: str) -> dict[str, Any]:
        mine = data["agents"].setdefault(agent, {})
        mine.setdefault("examples", [])
        mine.setdefault("keywords", [])
        return mine

    # --- reading -------------------------------------------------------------------------------------------------

    def weight(self, keyword: dict[str, Any]) -> float:
        """A learned keyword's weight now: as taught, halved for every `keyword_half_life_days` since it last sent an event
        or was taught."""
        last = max(str(keyword.get("used") or ""), str(keyword.get("at") or ""))
        try:
            days = max(0.0, (self.now() - datetime.fromisoformat(last)).total_seconds() / 86400)
        except ValueError:
            days = 0.0
        return float(keyword.get("weight", 0.0)) * 0.5 ** (days / self.settings.router.keyword_half_life_days)

    def of(self, agent: str) -> dict[str, Any]:
        """What corrections left for [agent], newest first: its examples (`positive` true for "this is for it") and its
        keywords with their weight now."""
        mine = self._read()["agents"].get(agent) or {}
        examples = sorted(mine.get("examples") or [], key=lambda e: str(e.get("at", "")), reverse=True)
        keywords = sorted(mine.get("keywords") or [], key=lambda k: str(k.get("at", "")), reverse=True)
        return {"examples": examples, "keywords": [{**k, "weight": round(self.weight(k), 3)} for k in keywords]}

    def texts(self, agent: str, positive: bool, limit: int) -> tuple[str, ...]:
        """The newest [limit] example texts of [agent] of one sign."""
        return tuple(e["text"] for e in self.of(agent)["examples"] if bool(e.get("positive")) is positive)[:limit]

    def keywords(self, agent: str) -> tuple[tuple[str, float], ...]:
        """[agent]'s learned keywords with their weight now."""
        return tuple((k["word"], float(k["weight"])) for k in self.of(agent)["keywords"])

    # --- changing ------------------------------------------------------------------------------------------------

    def _example(self, mine: dict[str, Any], text: str, positive: bool) -> dict[str, Any]:
        # The same text corrected again is one example, with the newest sign and time.
        mine["examples"] = [e for e in mine["examples"] if fold(e.get("text", "")) != fold(text)]
        example = {"id": uuid.uuid4().hex[:12], "text": text, "positive": positive, "at": self.now().isoformat(timespec="seconds")}
        mine["examples"].append(example)
        keep = self.settings.router.learned_keep
        for sign in (True, False):
            same = [e for e in mine["examples"] if bool(e.get("positive")) is sign]
            drop = {id(e) for e in sorted(same, key=lambda e: str(e.get("at", "")))[: max(0, len(same) - keep)]}
            mine["examples"] = [e for e in mine["examples"] if id(e) not in drop]
        return example

    def correct(self, text: str, agent: str, to: str | None, label: str, common: Callable[[str], Collection[str]]) -> dict[str, Any]:
        """The person said [text] was not for [agent] and, with [to], that it was for [to]. [common] gives the words that
        cannot be learned as [to]'s keywords. Returns what was kept: the examples and the keywords learned or made surer."""
        config = self.settings.router
        text = text.strip()[: config.max_chars]
        if not text:
            raise CorrectionError("there is no text to learn from")
        now = self.now().isoformat(timespec="seconds")
        with self._lock:
            data = self._read()
            out: dict[str, Any] = {"not_for": agent, "examples": [], "keywords": []}
            out["examples"].append({"agent": agent, **self._example(self._agent(data, agent), text, positive=False)})
            if to is not None:
                theirs = self._agent(data, to)
                out["to"] = to
                out["examples"].append({"agent": to, **self._example(theirs, text, positive=True)})
                if config.learn_keywords:
                    for word in proper_names(text, label, common(to), config.keywords_per_correction, config.keyword_min_chars):
                        found = next((k for k in theirs["keywords"] if k.get("word") == word), None)
                        if found is None:
                            found = {"word": word, "weight": config.learned_keyword_weight, "at": now, "used": None}
                            theirs["keywords"].append(found)
                        else:
                            found.update(weight=min(1.0, self.weight(found) + config.keyword_step), at=now)
                        out["keywords"].append({"agent": to, "word": word, "weight": round(found["weight"], 3)})
                # A word of [to] is not [agent]'s any more.
                learned = {k["word"] for k in out["keywords"]}
                mine = self._agent(data, agent)
                mine["keywords"] = [k for k in mine["keywords"] if k.get("word") not in learned]
            self._write(data)
        return out

    def used(self, agent: str, word: str) -> None:
        """A learned keyword of [agent] sent an event: it stops fading from now."""
        with self._lock:
            data = self._read()
            found = next((k for k in (data["agents"].get(agent) or {}).get("keywords") or [] if k.get("word") == word), None)
            if found is None:
                return
            found["weight"] = self.weight(found)
            found["used"] = self.now().isoformat(timespec="seconds")
            self._write(data)

    def forget_example(self, agent: str, example: str) -> None:
        self._forget(agent, "examples", lambda e: e.get("id") == example, f"{agent} has no example {example}")

    def forget_keyword(self, agent: str, word: str) -> None:
        self._forget(agent, "keywords", lambda k: k.get("word") == fold(word), f"{agent} has no learned keyword {word}")

    def _forget(self, agent: str, part: str, which: Callable[[dict[str, Any]], bool], missing: str) -> None:
        with self._lock:
            data = self._read()
            rows = (data["agents"].get(agent) or {}).get(part) or []
            left = [r for r in rows if not which(r)]
            if len(left) == len(rows):
                raise CorrectionError(missing, 404)
            data["agents"][agent][part] = left
            self._write(data)


def common_words(settings: Settings, label: str, others: list[Any]) -> set[str]:
    """Words never learned as a keyword: stop words, the app's name and every word of the other agents' descriptions."""
    out = {fold(w) for w in settings.memory_search.stopwords}
    out.update(tokens(label))
    for agent in others:
        out.update(tokens(getattr(agent, "description", "") or ""))
        out.update(tokens(getattr(agent, "name", "") or ""))
    return out
