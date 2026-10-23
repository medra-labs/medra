"""Conversation titles, the way Claude Code names its sessions.

When the first message of a conversation is stored, a small, fast model (the titler, `agents/sub/titler.json`, on
`title_model`) sums it up in a few words, in the background: the answer never waits for it. When the model fails or takes
too long, the title is the first words of the message, trimmed cleanly. Later, a better title can take the place of a
generated one at a moment that says what the conversation became: an app made in it (its name) or a plan approved (its
subject). A name the person gives is never replaced. Conversations kept from before titles existed are named once when
the server starts (Titles.backfill), the same way.

Who may replace whom is one rule, [may_replace], over the table of sources. A title is kept beside the conversation's log
(`title.json`) and also written into the log as a `title` event, so a phone that follows the conversation sees it arrive.
"""

import asyncio
import json
import logging
import os
import re
import time
import unicodedata
from collections.abc import Callable, Collection
from enum import StrEnum
from pathlib import Path
from typing import Any

from medra.harness.manifest import AgentManifest
from medra.harness.runs import ID, Runs
from medra.providers.base import ModelProvider
from medra.providers.fallback import Restart
from medra.profile import profile_prompt
from medra.settings import Settings

log = logging.getLogger("medra")


class Source(StrEnum):
    """Where a title came from, weakest first. The person's own name is above them all."""

    FALLBACK = "fallback"  # the first words of the first message
    MODEL = "model"  # the titler's summary of it
    PLAN = "plan"  # the subject of a plan approved in the conversation
    APP = "app"  # the name of an app made in it
    PERSON = "person"  # the name the person gave it


RANK = {Source.FALLBACK: 0, Source.MODEL: 1, Source.PLAN: 2, Source.APP: 3, Source.PERSON: 4}


def may_replace(current: Source | None, new: Source) -> bool:
    """Whether a title from [new] takes the place of one from [current]. A conversation with no title takes any. The person's
    name wins over everything and only the person changes it; otherwise a title gives way only to a better kind, so the
    first app made names the conversation and a second one does not rename it again."""
    if current is None:
        return True
    if current is Source.PERSON:
        return new is Source.PERSON
    return RANK[new] > RANK[current]


# Quote marks that are never part of a title, wherever they are; the single ones only at its ends, since they can be apostrophes.
QUOTES = "\"«»“”„‟〝〞＂`"
SINGLE_QUOTES = "'‘’‚‛"
# What a title does not end with, and what it does not start with.
TRAILING = ".,;:!?¡¿…-–—·•/\\|*_#~" + SINGLE_QUOTES
LEADING = "¡¿-–—·•*_#>~:" + SINGLE_QUOTES
PREFIX = re.compile(r"^(title|t[ií]tulo|titre|titel|titolo)\s*[:：-]\s*", re.I)


def _is_emoji(ch: str) -> bool:
    code = ord(ch)
    return (
        (unicodedata.category(ch) in {"So", "Cs", "Co"} and code >= 0x2100)  # pictographs, not a degree or a copyright sign
        or ch in "‍️︎⃣"
        or 0x1F000 <= code <= 0x1FAFF
        or 0xE0020 <= code <= 0xE007F  # tag characters of flag sequences
    )


def _words_within(words: list[str], max_words: int, max_chars: int, dangling: Collection[str] = ()) -> str:
    """At most [max_words] words and [max_chars] characters, cut at a word. A single word longer than that is cut inside.
    When words were cut, the ones left hanging at the end ([dangling], such as "de" or "the", and bare numbers) go too, so
    "Plan de entrenos de 3 días" becomes "Plan de entrenos" and not "Plan de entrenos de 3"."""
    kept: list[str] = []
    for word in words[:max_words]:
        if len(" ".join([*kept, word])) > max_chars:
            break
        kept.append(word)
    if not kept and words:
        return words[0][:max_chars]
    if len(kept) < len(words):
        hanging = {w.lower() for w in dangling}
        while len(kept) > 1 and (kept[-1].lower().strip(TRAILING) in hanging or kept[-1].strip(TRAILING).isdigit()):
            kept.pop()
    return " ".join(kept)


def tidy(text: str, max_words: int, max_chars: int, dangling: Collection[str] = ()) -> str | None:
    """A title as it is shown: one line, no quotes, no emoji, no prefix such as "Title:", no punctuation at its ends, at most
    [max_words] words. None when nothing is left."""
    line = next((l for l in text.splitlines() if l.strip()), "")
    line = "".join(" " if _is_emoji(ch) else ch for ch in line)
    line = "".join(ch for ch in line if ch not in QUOTES and ch not in "¿¡")
    line = re.sub(r"\s+", " ", line).strip()
    line = PREFIX.sub("", line).strip()
    words = line.split(" ") if line else []
    title = _words_within(words, max_words, max_chars, dangling).strip(" ").rstrip(TRAILING + " ").lstrip(LEADING + " ")
    return title or None


def first_words(message: str, max_words: int, max_chars: int, dangling: Collection[str] = ()) -> str | None:
    """The fallback title: the first words of the message, trimmed cleanly, with a capital first letter."""
    flat = re.sub(r"```.*?(```|$)", " ", message, flags=re.S)  # a block of code is not a title
    flat = re.sub(r"https?://\S+", " ", flat)
    title = tidy(re.sub(r"\s+", " ", flat), max_words, max_chars, dangling)
    return title[0].upper() + title[1:] if title else None


def person_name(text: str, max_chars: int) -> str | None:
    """A name the person gives, as they wrote it: one line, the spaces tidied, cut to [max_chars]."""
    name = re.sub(r"\s+", " ", text).strip()[:max_chars].strip()
    return name or None


class Titles:
    """The titles of the conversations kept in [runs]' folder, and the titler that writes them in the background."""

    def __init__(self, settings: Settings, runs: Runs, provider_of: Callable[[str], ModelProvider] | None = None) -> None:
        self.settings = settings
        self.runs = runs
        # A provider by the model's name in `models`. None means the titler is never asked (the first words are used).
        self.provider_of = provider_of
        self._locks: dict[str, asyncio.Lock] = {}
        self._manifest: AgentManifest | None = None
        runs.listeners.append(self.seen)

    def _file(self, conversation: str) -> Path:
        return self.runs.folder / conversation / "title.json"

    def get(self, conversation: str) -> dict[str, Any] | None:
        """The title kept for the conversation: `title`, `by` (a Source) and `at`, or None when it has none yet."""
        file = self._file(conversation)
        try:
            data = json.loads(file.read_text())
        except (OSError, json.JSONDecodeError):
            return None
        if not isinstance(data, dict) or not isinstance(data.get("title"), str) or data.get("by") not in {s.value for s in Source}:
            return None
        return data

    async def offer(self, conversation: str, title: str | None, by: Source) -> dict[str, Any] | None:
        """Keeps [title] from [by] when [may_replace] lets it, and writes it into the log. Returns what was kept, or None
        when it was refused or empty. A person's name is taken as they wrote it; any other is tidied first."""
        if by is Source.PERSON:
            title = person_name(title or "", self.settings.title_person_max_chars)
        else:
            title = tidy(title or "", self.settings.title_max_words, self.settings.title_max_chars, self.settings.title_dangling_words)
        if not title:
            return None
        lock = self._locks.setdefault(conversation, asyncio.Lock())
        async with lock:
            current = self.get(conversation)
            if not may_replace(Source(current["by"]) if current else None, by):
                return None
            if current and current["title"] == title and current["by"] == by.value:
                return current
            kept = {"title": title, "by": by.value, "at": int(time.time() * 1000)}
            file = self._file(conversation)
            file.parent.mkdir(parents=True, exist_ok=True)
            fresh = file.with_suffix(".tmp")
            fresh.write_text(json.dumps(kept, ensure_ascii=False))
            fresh.replace(file)
            await self.runs.append(conversation, "title", json.dumps({"title": title, "by": by.value}, ensure_ascii=False))
            return kept

    def seen(self, conversation: str, event: dict[str, Any]) -> None:
        """Every event of every log passes here (Runs.listeners). The first message starts the titler; an app made or a plan
        approved offers a better title. The work runs beside the turn and never holds it."""
        kind = event.get("type")
        # An incognito conversation gets no title: nothing of it is kept (medra/incognito.py).
        if (self.runs.folder / conversation / "incognito").exists():
            return
        if kind == "message":
            if self.settings.title_enabled and self._first_message(conversation, event) and self.get(conversation) is None:
                self.runs.side(conversation, self.first(conversation, event.get("text") or ""))
            return
        moment = self._moment(kind, event)
        if moment is None or not self.settings.title_enabled:
            return
        source, title = moment
        if title:
            self.runs.side(conversation, self.offer(conversation, title, source))

    def _first_message(self, conversation: str, event: dict[str, Any]) -> bool:
        first = next((e for e in self.runs.events(conversation) if e.get("type") == "message"), None)
        return first is not None and first.get("seq") == event.get("seq")

    def _moment(self, kind: Any, event: dict[str, Any]) -> tuple[Source, str | None] | None:
        """A moment that may name the conversation better: an app made (an `app` event that is not a change or an entry, or
        an offer made into an app) or a plan approved (a `plan_approved` event with its `subject`)."""
        replace = self.settings.title_replace_on
        if kind not in {"app", "offer_made", "plan_approved"}:
            return None
        try:
            data = json.loads(event.get("text") or "{}")
        except json.JSONDecodeError:
            return None
        if not isinstance(data, dict):
            return None
        if kind == "app" and "app_made" in replace and data.get("action") not in {"changed", "logged"}:
            return Source.APP, data.get("name") if isinstance(data.get("name"), str) else None
        if kind == "offer_made" and "app_made" in replace and isinstance(data.get("app"), dict):
            name = data["app"].get("name")
            return Source.APP, name if isinstance(name, str) else None
        if kind == "plan_approved" and "plan_approved" in replace:
            subject = data.get("subject") or data.get("title")
            return Source.PLAN, subject if isinstance(subject, str) else None
        return None

    async def first(self, conversation: str, message: str) -> dict[str, Any] | None:
        """Names a conversation from its first message: the titler's summary, or the first words when it fails."""
        title = await self.generate(message)
        if title is not None:
            return await self.offer(conversation, title, Source.MODEL)
        return await self.offer(conversation, first_words(message, self.settings.title_max_words, self.settings.title_max_chars, self.settings.title_dangling_words), Source.FALLBACK)

    async def backfill(self) -> int:
        """Names, once, each conversation kept here that has no title: those from before titles existed. It goes as when
        its first message was stored (the titler, or the first words when it fails), then the app made or the plan approved
        in it offer theirs, by the same rule. A conversation with a title, the person's or any other, is left alone. The
        log's time is kept, so naming an old conversation does not bring it to the top of the list. Returns how many."""
        if not self.settings.title_enabled or not self.settings.title_backfill or not self.runs.folder.is_dir():
            return 0
        named = 0
        for path in sorted(self.runs.folder.glob("*/events.jsonl")):
            conversation = path.parent.name
            if not ID.match(conversation) or self.get(conversation) is not None or self.runs.running(conversation):
                continue
            said = self._first_said(path)
            if not said:
                continue
            try:
                stamp = path.stat()
                await self.first(conversation, said)
                for event in list(self.runs.events(conversation)):
                    moment = self._moment(event.get("type"), event)
                    if moment is not None and moment[1]:
                        await self.offer(conversation, moment[1], moment[0])
                os.utime(path, ns=(stamp.st_atime_ns, stamp.st_mtime_ns))
            except Exception:  # one conversation that cannot be named does not stop the others
                log.warning("naming the old conversation %s failed", conversation, exc_info=True)
                continue
            named += 1
        if named:
            log.info("named %d conversations kept from before titles", named)
        return named

    def manifest(self) -> AgentManifest:
        if self._manifest is None:
            self._manifest = AgentManifest.model_validate_json(self.settings.title_agent.read_text())
        return self._manifest

    def instructions(self) -> str:
        s = self.settings
        language = s.prompts.title_fixed_language.replace("{language}", s.language) if s.language else s.prompts.title_follow_language
        # The profile comes in through the same function as every agent's; the titler takes only the language from it
        # (profile_roles), for a message whose own language is unclear.
        profile = profile_prompt(s, "titler")
        return "\n\n".join(p for p in (self.manifest().instructions.replace("{max_words}", str(s.title_max_words)), language, profile) if p)

    async def generate(self, message: str) -> str | None:
        """The titler's title for [message], tidied, or None when there is no titler, it fails, takes too long or says nothing."""
        if self.provider_of is None or not message.strip():
            return None
        s = self.settings
        try:
            ref = s.models[s.title_model]
            provider = self.provider_of(s.title_model)
            messages = [{"role": "system", "content": self.instructions()}, {"role": "user", "content": message[: s.title_prompt_chars]}]
            text = ""
            async with asyncio.timeout(s.title_timeout_seconds):
                async for item in provider.stream(messages, model=ref.model, temperature=ref.temperature):
                    if isinstance(item, str):
                        text += item
                    elif isinstance(item, Restart):  # the call was made again: only the new answer counts
                        text = ""
            return tidy(text, s.title_max_words, s.title_max_chars, s.title_dangling_words)
        except Exception:  # the title is not worth a failed turn: the first words stand in
            log.warning("the titler failed", exc_info=True)
            return None

    def listing(self, limit: int) -> list[dict[str, Any]]:
        """The conversations kept here, latest first: id, title, who set it and when the conversation last changed. One with
        no title yet shows its first words, not kept."""
        folder = self.runs.folder
        rows = []
        for path in folder.glob("*/events.jsonl") if folder.exists() else []:
            # An incognito conversation is never listed, on this phone or another (medra/incognito.py).
            if (path.parent / "incognito").exists():
                continue
            # Nor one with nothing said yet (a file attached before the first message).
            if self._opening(path)[0] is None:
                continue
            try:
                updated = int(path.stat().st_mtime * 1000)
            except OSError:
                continue
            rows.append((updated, path.parent.name))
        rows.sort(reverse=True)
        return [self.row(conversation, updated) for updated, conversation in rows[:limit]]

    def row(self, conversation: str, updated: int | None = None) -> dict[str, Any]:
        kept = self.get(conversation)
        path = self.runs.folder / conversation / "events.jsonl"
        if updated is None:
            try:
                updated = int(path.stat().st_mtime * 1000)
            except OSError:
                updated = 0
        said, agent = self._opening(path)
        # Whose conversation it is, so a phone that did not start it (a new phone, a routine's) shows it with its agent.
        whose = {"agent": agent} if agent else {}
        if kept is None:
            title = first_words(said, self.settings.title_max_words, self.settings.title_max_chars, self.settings.title_dangling_words) if said else None
            return {"id": conversation, "title": title, "by": Source.FALLBACK.value if title else None, "updated": updated, **whose}
        return {"id": conversation, "title": kept["title"], "by": kept["by"], "updated": updated, **whose}

    @staticmethod
    def _first_said(path: Path) -> str | None:
        """The first message of a log, reading only as far as it."""
        return Titles._opening(path)[0]

    @staticmethod
    def _opening(path: Path) -> tuple[str | None, str | None]:
        """The first message of a log and the agent it was for (logs from before messages said it have none), reading only
        as far as it."""
        try:
            with path.open() as lines:
                for line in lines:
                    try:
                        event = json.loads(line)
                    except json.JSONDecodeError:
                        continue
                    if event.get("type") == "message":
                        agent = event.get("agent")
                        return event.get("text") or "", agent if isinstance(agent, str) and agent else None
        except OSError:
            return None, None
        return None, None
