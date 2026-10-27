"""A glance at a word or a passage the person selected or tapped in Medra (docs/DECISIONS.md, "Selecting text keeps the
system's menu and adds Curio's two actions").

The concept is Curio's: the answer opens in place, in the context of the sentence it lives in. The answer is Medra's own:
it is written by the `explainer` role (roles.py) as any answer is, words and a screen of the same pieces, so a glance can be
one sentence or a small card (a definition, a figure, a picture, a short list), whatever fits what was selected. Its arrow
asks for `more`, the fuller answer, the same way.

A glance needs no conversation: it can come from an app's page as well as from an answer. Each depth of each selection in its
context is written once and kept in memory (`explain_cache_size` of them), so tapping the same word again costs nothing. It
streams in the same events as a page (medra/pages.py): `page` with {id, title, cached}, then `delta`, `retry`, `status`, and
`done` with the whole text, or `error`.
"""

import hashlib
import json
import logging
from collections import OrderedDict
from collections.abc import Callable
from typing import Any, Literal

from fastapi import Depends, FastAPI, HTTPException
from fastapi.responses import StreamingResponse
from pydantic import BaseModel, Field

from medra.harness.loop import Check, run_turn
from medra.harness.manifest import AgentManifest
from medra.providers.fallback import Route
from medra.settings import Settings

log = logging.getLogger("medra")

Depth = Literal["glance", "more"]


class ExplainRequest(BaseModel):
    # What was selected or tapped, and the text around it (its sentence or paragraph), so a word is read in its place.
    text: str = Field(min_length=1, max_length=4000)
    context: str | None = Field(default=None, max_length=20_000)
    depth: Depth = "glance"
    locale: str | None = None


def explain_id(depth: str, text: str, context: str | None, locale: str | None) -> str:
    """The same selection in the same place gives the same id: the key of what was already written."""
    key = json.dumps([depth, text.strip(), (context or "").strip(), locale or ""], ensure_ascii=False)
    return "x" + hashlib.sha256(key.encode()).hexdigest()[:16]


def message_of(settings: Settings, request: ExplainRequest) -> str:
    """What the explainer is told: the selection, the text it sits in (cut to `explain_context_chars` around it), and the depth."""
    words = settings.prompts
    text = request.text.strip()[: settings.explain_text_chars]
    parts = [(words.explain_glance if request.depth == "glance" else words.explain_more).format(text=text)]
    context = around(request.context or "", text, settings.explain_context_chars)
    if context and context.strip() != text:
        parts.append(words.explain_context.format(context=context))
    return "\n\n".join(parts)


def around(context: str, text: str, most: int) -> str:
    """At most [most] characters of [context], centred on where [text] is in it (its start when it is not there)."""
    context = context.strip()
    if len(context) <= most:
        return context
    at = context.find(text)
    start = max(0, min(len(context) - most, (at if at >= 0 else 0) + len(text) // 2 - most // 2))
    return context[start : start + most]


class Explanations:
    """The glances and fuller answers written so far, newest last, at most `explain_cache_size`."""

    def __init__(self, settings: Settings) -> None:
        self.settings = settings
        self._kept: OrderedDict[str, str] = OrderedDict()

    def get(self, xid: str) -> str | None:
        found = self._kept.get(xid)
        if found is not None:
            self._kept.move_to_end(xid)
        return found

    def keep(self, xid: str, text: str) -> None:
        if self.settings.explain_cache_size <= 0:
            return
        self._kept[xid] = text
        self._kept.move_to_end(xid)
        while len(self._kept) > self.settings.explain_cache_size:
            self._kept.popitem(last=False)


def add_explain_routes(
    app: FastAPI,
    settings: Settings,
    agent_for: Callable[[str], AgentManifest],
    route_for: Callable[[AgentManifest], Route],
    check: Check | None,
    authorize: Callable[..., Any],
) -> Explanations:
    kept = Explanations(settings)

    @app.post("/explain", dependencies=[Depends(authorize)])
    async def explain(request: ExplainRequest) -> StreamingResponse:
        """A glance at [text] in its [context], or the fuller answer with depth `more`, written as an answer is (words and a
        screen) and streamed as a page is."""
        if not settings.explain_enabled:
            raise HTTPException(404, "explaining is turned off")
        xid = explain_id(request.depth, request.text, request.context, request.locale)
        title = request.text.strip()[: settings.explain_title_chars]
        cached = kept.get(xid)
        agent = agent_for(settings.explain_agent)

        def sse(event: dict[str, Any]) -> str:
            return f"data: {json.dumps(event, ensure_ascii=False)}\n\n"

        async def events():
            yield sse({"type": "page", "text": json.dumps({"id": xid, "title": title, "cached": cached is not None}, ensure_ascii=False)})
            if cached is not None:
                yield sse({"type": "done", "text": cached})
                return
            ended = False
            try:
                # No tools: a glance reads only what it was given, so it comes quickly and changes nothing.
                async for event in run_turn(agent, settings, route_for(agent), [], message_of(settings, request), check, request.locale, {}, None, role="explainer"):
                    if event.type not in ("delta", "retry", "status", "done", "error"):
                        continue
                    if event.type == "done":
                        kept.keep(xid, event.text)
                    ended = event.type in ("done", "error")
                    yield sse({"type": event.type, "text": event.text})
                    if ended:
                        return
            except Exception:  # a glance that fails says so; the cause stays in the server's log
                log.exception("a glance failed")
            if not ended:
                yield sse({"type": "error", "text": settings.prompts.server_error})

        return StreamingResponse(events(), media_type="text/event-stream")

    return kept
