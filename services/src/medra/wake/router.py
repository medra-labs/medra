"""The event router: which agents a text event concerns (docs/plans/phase-3-4-decide-and-know.md, 3.2).

A notification that reaches the person's phone becomes a `notification` event. Each of the person's agents is scored
against its text, from 0 to 1, by two signals: the words it shares with the agent's description, examples and keywords
(BM25 over those texts, each its own document, squashed by `router.words_half`), and, when the local embedding model can
run, how close in meaning it is to the nearest of them (search/embed.py, the model the notes search uses, so it is loaded
once). The two are joined as a noisy-or, so either can carry an agent on its own. A keyword of the agent in the text lifts
it to at least `router.keyword_score`.

At or above `router.wake_above` an agent gets the event, several if several pass; below `router.none_below` none does.
In between (the grey zone) the `router` model decides when `router.llm` is on; it reads the text, so it is off by
default. With it off, or when it fails, only a keyword sends an event in the grey zone.

What the person corrected (wake/corrections.py) counts too: the events they said were for an agent are among its
examples, an event nearer to the ones they said were not than to its own texts loses that likeness from its score
(`router.negative_weight`), and a keyword
learned from a correction lifts the agent only to its weight times `router.keyword_score`, which fades while unused.

The router only says who the event is for. A routine wakes for it only with a `routed` rule (wake/routines.py), and the
gate still decides every wake, with the router's scores in the decision's context.
"""

import asyncio
import logging
import re
from collections import OrderedDict
from collections.abc import Awaitable, Callable, Sequence
from dataclasses import dataclass, field
from datetime import datetime
from typing import Any

import numpy as np

from medra.learning.kinds import ItemError, clean
from medra.providers.fallback import Restart, Route
from medra.search.bm25 import bm25_scores, fold, tokens
from medra.search.embed import Embedder
from medra.settings import Settings
from medra.wake.routines import EventKind, Routine

log = logging.getLogger("medra")


@dataclass(frozen=True)
class Candidate:
    """One agent as the router sees it."""

    id: str
    description: str
    examples: tuple[str, ...] = ()
    keywords: tuple[str, ...] = ()
    # Texts the person said were not for this agent, and keywords learned from corrections with their weight now.
    negatives: tuple[str, ...] = ()
    learned: tuple[tuple[str, float], ...] = ()

    def texts(self) -> list[str]:
        return [t for t in (self.description, *self.examples, *self.keywords, *(w for w, _ in self.learned)) if t.strip()]

    def weighted_keywords(self) -> list[tuple[str, float]]:
        """Every keyword with its weight: 1 for the ones set by hand, the learned ones' weight now."""
        return [(k, 1.0) for k in self.keywords] + list(self.learned)


@dataclass
class Routing:
    """The router's answer for one event: the agents it goes to, each agent's score and its parts, the agents in the grey
    zone and whether the model decided them."""

    agents: list[str]
    scores: dict[str, float] = field(default_factory=dict)
    words: dict[str, float] = field(default_factory=dict)
    meaning: dict[str, float] | None = None
    keywords: list[str] = field(default_factory=list)
    grey: list[str] = field(default_factory=list)
    asked: bool = False
    # How much each agent's score lost to what the person said was not for it, and the text that was read.
    against: dict[str, float] = field(default_factory=dict)
    text: str = ""
    # The learned keywords that lifted an agent: (agent, word).
    learned: list[tuple[str, str]] = field(default_factory=list)

    def context(self) -> dict[str, Any]:
        """What the gate's log keeps of it."""
        out: dict[str, Any] = {
            "agents": self.agents,
            "scores": {a: round(s, 3) for a, s in self.scores.items()},
            "words": {a: round(s, 3) for a, s in self.words.items()},
            "grey": self.grey,
            "asked": self.asked,
        }
        if self.meaning is not None:
            out["meaning"] = {a: round(s, 3) for a, s in self.meaning.items()}
        if self.keywords:
            out["keywords"] = self.keywords
        if any(self.against.values()):
            out["against"] = {a: round(s, 3) for a, s in self.against.items() if s}
        if self.text:
            # What the router read (as learning kept it), so a correction of this wake can learn from it.
            out["text"] = self.text
        return out


def squash(score: float, half: float) -> float:
    """A score from 0 up, as 0 to 1: [half] is 0.5."""
    return score / (score + half) if score > 0 else 0.0


def has_keyword(keyword: str, words: Sequence[str]) -> bool:
    """Whether the words of [keyword] appear in [words] together and in order (both folded)."""
    wanted = tokens(keyword)
    if not wanted:
        return False
    return any(list(words[i : i + len(wanted)]) == wanted for i in range(len(words) - len(wanted) + 1))


def noisy_or(parts: Sequence[float]) -> float:
    """At least as sure as the surest part, and surer when several agree."""
    out = 1.0
    for part in parts:
        out *= 1 - min(1.0, max(0.0, part))
    return 1 - out


class Router:
    """Scores the person's agents against a text. [agents] gives them now (with their examples and keywords); [embedder]
    is the local model, or None; [ask] sends a prompt to the `router` model and gives back its answer, or None; [used] hears
    which learned keyword of which agent sent an event (wake/corrections.py, RouterMemory.used)."""

    def __init__(
        self,
        settings: Settings,
        agents: Callable[[], list[Candidate]],
        embedder: Embedder | None = None,
        ask: Callable[[str], Awaitable[str]] | None = None,
        used: Callable[[str, str], None] | None = None,
    ):
        self.settings = settings
        self.agents = agents
        self.embedder = embedder
        self.ask = ask
        self.used = used
        # Each agent text's vector, by the embedder's name and the text: agents change rarely, events every time.
        self._vectors: dict[tuple[str, str], np.ndarray] = {}

    @property
    def config(self):
        return self.settings.router

    def words(self, text: str, candidates: list[Candidate]) -> tuple[dict[str, float], list[str]]:
        """Each agent's score by shared words, 0 to 1, and the agents one of whose keywords is in [text]."""
        found, _, hits = self.shared(text, candidates)
        return found, [a for a, _, _ in hits]

    def shared(self, text: str, candidates: list[Candidate]) -> tuple[dict[str, float], dict[str, float], list[tuple[str, str, float]]]:
        """By shared words, 0 to 1: each agent's score against its own texts and against the ones the person said were not
        for it; and the keywords in [text] as (agent, keyword, weight), the surest of each agent."""
        search = self.settings.memory_search
        stop = {fold(w) for w in search.stopwords}
        asked = tokens(text, stop)
        owners: list[tuple[str, bool]] = []
        docs: list[list[str]] = []
        for c in candidates:
            for t in c.texts():
                owners.append((c.id, True))
                docs.append(tokens(t, stop))
            for t in c.negatives:
                owners.append((c.id, False))
                docs.append(tokens(t, stop))
        raw = bm25_scores(asked, docs, search.bm25_k1, search.bm25_b) if asked else [0.0] * len(docs)
        best: dict[str, float] = {c.id: 0.0 for c in candidates}
        worst: dict[str, float] = {c.id: 0.0 for c in candidates}
        for (owner, positive), score in zip(owners, raw, strict=True):
            side = best if positive else worst
            side[owner] = max(side[owner], score)
        everything = tokens(text)
        hits: list[tuple[str, str, float]] = []
        for c in candidates:
            found = sorted(((k, w) for k, w in c.weighted_keywords() if has_keyword(k, everything)), key=lambda kw: -kw[1])
            if found:
                hits.append((c.id, *found[0]))
        half = self.config.words_half
        return {a: squash(s, half) for a, s in best.items()}, {a: squash(s, half) for a, s in worst.items()}, hits

    def _embed(self, texts: list[str]) -> np.ndarray:
        assert self.embedder is not None
        return self.embedder.embed(texts)

    def meaning(self, text: str, candidates: list[Candidate]) -> dict[str, float] | None:
        """Each agent's score by meaning, 0 to 1: its nearest text's cosine, spread from `meaning_floor` up. None when
        meaning does not count (off, no model) or the model failed."""
        found = self.likeness(text, candidates)
        return found[0] if found is not None else None

    def likeness(self, text: str, candidates: list[Candidate]) -> tuple[dict[str, float], dict[str, float]] | None:
        """By meaning, 0 to 1: each agent's score against its own texts and against the ones the person said were not
        for it. None when meaning does not count (off, no model) or the model failed."""
        if self.embedder is None or not self.config.embeddings or not candidates:
            return None
        name = self.embedder.name
        search = self.settings.memory_search
        try:
            wanted = list(dict.fromkeys(t for c in candidates for t in [c.description, *c.examples, *c.negatives] if t.strip()))
            missing = [t for t in wanted if (name, t) not in self._vectors]
            if missing:
                rows = self._embed([search.passage_prefix + t for t in missing])
                self._vectors.update({(name, t): row for t, row in zip(missing, rows, strict=True)})
            asked = self._embed([search.query_prefix + text])[0]
        except Exception as error:  # a broken model must not stop the event: words still route it
            log.warning("router: the embedding model failed (%s); events are routed by their words", error)
            return None
        floor = self.config.meaning_floor

        def nearest(texts: list[str]) -> float:
            cosines = [float(self._vectors[(name, t)] @ asked) for t in texts if (name, t) in self._vectors]
            return max(0.0, (max(cosines, default=0.0) - floor) / (1 - floor))

        mine = {c.id: nearest([c.description, *c.examples]) for c in candidates}
        not_mine = {c.id: nearest(list(c.negatives)) if c.negatives else 0.0 for c in candidates}
        return mine, not_mine

    async def route(self, text: str, trial: bool = False) -> Routing:
        """The agents [text] concerns, with every agent's score. A [trial] (checking what a correction changed) asks no
        model, so the text goes nowhere again, and marks no keyword as used."""
        config = self.config
        text = text[: config.max_chars]
        n = config.examples_per_agent
        candidates = [Candidate(c.id, c.description, c.examples[:n], c.keywords, c.negatives[:n], c.learned) for c in self.agents()]
        if not text.strip() or not candidates:
            return Routing([])
        words, words_against, found = self.shared(text, candidates)
        both = await asyncio.to_thread(self.likeness, text, candidates) if self.embedder is not None and config.embeddings else None
        meaning, meaning_against = both if both is not None else (None, None)
        scores: dict[str, float] = {}
        against: dict[str, float] = {}
        hits: list[str] = []
        learned: list[tuple[str, str]] = []
        keyword_of = {a: (k, w) for a, k, w in found}
        for c in candidates:
            parts = [config.words_weight * words[c.id]]
            if meaning is not None:
                parts.append(config.meaning_weight * meaning[c.id])
            score = likeness = noisy_or(parts)
            if c.id in keyword_of:
                word, weight = keyword_of[c.id]
                lift = config.keyword_score * weight
                # A faded keyword below the grey zone no longer counts.
                if lift >= config.none_below:
                    score = max(score, lift)
                    hits.append(c.id)
                    if word not in c.keywords:
                        learned.append((c.id, word))
            parts = [config.words_weight * words_against[c.id]]
            if meaning_against is not None:
                parts.append(config.meaning_weight * meaning_against[c.id])
            unlike = noisy_or(parts) if c.negatives else 0.0
            # Only an event nearer to what was not for the agent than to its own texts loses score, as a nearest
            # neighbour would say: a correction must not take from the agent the events that are plainly its.
            against[c.id] = config.negative_weight * unlike if unlike > likeness else 0.0
            scores[c.id] = max(0.0, score - against[c.id])
        going = [a for a, s in scores.items() if s >= config.wake_above]
        grey = [a for a, s in scores.items() if config.none_below <= s < config.wake_above]
        routing = Routing(going, scores, words, meaning, hits, grey, against=against, text=text, learned=learned)
        if grey:
            chosen = None if trial else await self.decide(text, [c for c in candidates if c.id in grey])
            routing.asked = chosen is not None
            # Without the model, or when it fails, only a keyword sends an event in the grey zone.
            chosen = chosen if chosen is not None else [a for a in grey if a in hits]
            routing.agents = [a for a in scores if a in going or a in chosen]
        if self.used is not None and not trial:
            # A learned keyword that sent the event stops fading.
            for agent, word in routing.learned:
                if agent in routing.agents:
                    self.used(agent, word)
        return routing

    async def decide(self, text: str, grey: list[Candidate]) -> list[str] | None:
        """The agents of [grey] the `router` model says [text] concerns, or None when it is off or failed."""
        if not self.config.llm or self.ask is None:
            return None
        listed = "\n".join(f"{c.id}: {c.description}" for c in grey)
        prompt = self.config.llm_prompt.replace("{agents}", listed).replace("{event}", text)
        try:
            async with asyncio.timeout(self.config.llm_timeout_seconds):
                answer = await self.ask(prompt)
        except Exception as error:  # the grey zone is not worth a lost event: it goes by keywords
            log.warning("router: the router model failed (%s); the grey zone goes by keywords", error)
            return None
        return chosen_in(answer, [c.id for c in grey])


def chosen_in(answer: str, ids: list[str]) -> list[str]:
    """The ids of [ids] the model named in [answer], in their order. `none`, or no id, is nobody."""
    named = {w.casefold() for w in re.findall(r"[\w-]+", answer or "")}
    return [i for i in ids if i.casefold() in named]


def asker(route: Callable[[], Route]) -> Callable[[str], Awaitable[str]]:
    """Sends a prompt to the model of a role's route and gives back all it said."""

    async def ask(prompt: str) -> str:
        text = ""
        async for item in route().stream([{"role": "user", "content": prompt}]):
            if isinstance(item, str):
                text += item
            elif isinstance(item, Restart):  # the call was made again: only the new answer counts
                text = ""
        return text

    return ask


def candidates_of(settings: Settings, agents: list[Any], memory: Any = None) -> list[Candidate]:
    """The router's view of the person's [agents] (manifests): each one's description, its examples and keywords from
    `router.agents` and, with [memory] (wake/corrections.py, RouterMemory), what corrections taught: their examples first,
    newest first, the texts that were not for it and the learned keywords."""
    out = []
    n = settings.router.examples_per_agent
    for agent in agents:
        extra = settings.router.agents.get(agent.id)
        examples = tuple(extra.examples) if extra else ()
        keywords = tuple(extra.keywords) if extra else ()
        if memory is None:
            out.append(Candidate(agent.id, agent.description or "", examples, keywords))
            continue
        hand = {fold(k) for k in keywords}
        learned = tuple((w, weight) for w, weight in memory.keywords(agent.id) if w not in hand)
        out.append(Candidate(agent.id, agent.description or "", memory.texts(agent.id, True, n) + examples, keywords, memory.texts(agent.id, False, n), learned))
    return out


def notification_text(item: dict[str, Any]) -> str:
    """What the router reads of a notification as kept (learning/kinds.py, `clean`): its app's name, and its title and
    text only when learning.notifications.text let them be kept."""
    return " ".join(str(item[k]) for k in ("label", "title", "text") if item.get(k))


class Notifications:
    """Phone notifications as events. [routines] gives every routine; [emit] is the waker's (Waker.emit)."""

    def __init__(self, settings: Settings, router: Router, routines: Callable[[], list[Routine]], emit: Callable[..., Any], now: Callable[[], datetime]):
        self.settings = settings
        self.router = router
        self.routines = routines
        self.emit = emit
        self.now = now
        self._seen: OrderedDict[str, None] = OrderedDict()

    def listeners(self) -> list[Routine]:
        return [r for r in self.routines() if not r.paused and any(rule.kind is EventKind.NOTIFICATION for rule in r.events)]

    def _new(self, key: str) -> bool:
        if key in self._seen:
            return False
        self._seen[key] = None
        while len(self._seen) > self.settings.router.seen_keep:
            self._seen.popitem(last=False)
        return True

    async def arrived(self, items: list[Any]) -> list[Routing | None]:
        """Each new, recent notification of [items] (as the phone sent them) said as a `notification` event, routed when
        a routine listens with a `routed` rule. Nothing happens with the router off or when no routine listens. Returns
        each event's routing (None when it was not routed)."""
        config = self.settings.router
        if not config.enabled or not isinstance(items, list):
            return []
        listening = self.listeners()
        if not listening:
            return []
        routed = any(rule.routed for r in listening for rule in r.events if rule.kind is EventKind.NOTIFICATION)
        now = self.now()
        out: list[Routing | None] = []
        for raw in items:
            try:
                item, _ = clean(self.settings, "notifications", raw)
            except ItemError:
                continue
            at = datetime.fromisoformat(item["at"])
            if (now - at).total_seconds() > config.max_age_minutes * 60 or not self._new(f"{item['app']}|{item['at']}"):
                continue
            routing = await self.router.route(notification_text(item)) if routed else None
            detail = {"app": item["app"], "label": item.get("label") or item["app"], "category": item.get("category")}
            if config.share_text:
                detail |= {"title": item.get("title"), "text": item.get("text")}
            self.emit(EventKind.NOTIFICATION.value, routing=routing, **detail)
            out.append(routing)
        return out
