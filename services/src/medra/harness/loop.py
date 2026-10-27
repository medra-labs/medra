"""One turn of an agent: the model writes a screen as a stream, and a screen the reader finds faults in is sent back."""

import asyncio
import json
import logging
import re
from datetime import date
from collections.abc import AsyncIterator, Callable
from dataclasses import dataclass
from typing import Literal

import jsonschema

from medra.check import FENCE as SCREEN
from medra.harness.approvals import ALWAYS, NEVER, RESTART, Approval, Approvals, unanswered
from medra.harness.cards import card_of
from medra.harness.manifest import AgentManifest, Permission, Runs, tool_meta
from medra.harness.resume import calls_of
from medra.harness.runs import CURRENT
from medra.harness.skills import listing, skills_of
from medra.harness.steering import steer_reader
from medra.form import form_max_tokens, person_prompt
from medra.providers.base import Message, ModelProvider, Preparing, Reasoning, ToolCall
from medra.providers.fallback import Failure, Restart, Retrying, Route, Switched, next_step, single
from medra.settings import Settings
from medra.tools.registry import CALLING, Calling, Invalid, Said, ToolEntry, available_to, decide_entry, for_model, language_code, plain, plain_line, scope_of, with_bundles
from medra.tools.registry import in_language as in_lang
from medra.tools.registry import name_in_words as in_words

log = logging.getLogger("medra")


@dataclass(frozen=True)
class Event:
    # `delta` is text of the screen being written. `retry` says the text so far is discarded and other text follows; its
    # text says why, as JSON: `{"cause": "tool"}` (a tool call came after it), `{"cause": "faults", "faults": [...]}` (the
    # reader found faults and the model corrects them), `{"cause": "provider", "error": ...}` (the stream broke and the
    # step is made again), `{"cause": "steer"}` (the person wrote while it was written, and it is written again with what
    # they said) or `{"cause": "cap"}` (the learned form's length cap cut a screen, and it is written again without it). It is only sent when there was text to discard. A client keeps what it showed until the new text has its
    # pieces (apps/android, data/Held.kt). `done` closes the turn with the whole text, which may differ from the deltas: a
    # fault with one obvious fix is fixed in it (medra/mend.py), and corrected statements are merged into it.
    # `ask`, `offer` and `app` carry a JSON object as their text: `ask` is a question the turn waits on, `offer` is a card the agent puts at the end of its answer, and `app` says an
    # app was made or changed in this turn, as soon as it was (see services/README.md); `card` is another thing a tool did
    # (a note written, a reminder set, a search), from harness/cards.py. `answered` follows an `ask` with
    # `{id, allow}` once the person answered it, or the wait ran out (a no).
    # `step` is one call the turn makes before its answer, as JSON `{id, tool, title, line}`: the tool's line and what this
    # call does in the person's words ("Buscar «vuelos» en tus notas"), for the phone to list the steps under the status.
    type: Literal["delta", "retry", "status", "step", "ask", "answered", "offer", "app", "card", "done"]
    text: str = ""
    # Why a `done` came: "steps" when the turn used all its tool rounds and had to answer without tools. Not sent to a client.
    cause: str = ""

    def sse(self) -> str:
        return f"data: {json.dumps({'type': self.type, 'text': self.text})}\n\n"


# Reads a finished screen and returns what is wrong with it, in words the model can act on. None means nobody checks.
Check = Callable[[str], list[str]]


def in_language(words: dict[str, str], language: str) -> str:
    """A text kept by language code, in [language], or English, or the first there is."""
    return words.get(language) or words.get("en") or next(iter(words.values()), "")


def conversation_language(settings: Settings, locale: str | None) -> str:
    """The language the person's side of the turn is in, as a code: the fixed one when it is set, or else the phone's.
    It picks the words the turn shows besides the model's own (a tool's title on the status line)."""
    fixed = language_code(settings.language)
    # A fixed language may be written as a name ("Spanish") for the model; only a code picks words here.
    return fixed if 2 <= len(fixed) <= 3 else language_code(locale) or "en"


def question_for(entry: ToolEntry, arguments: str, settings: Settings, language: str | None = None, agent: str = "Medra") -> tuple[str, str]:
    """The title and detail of the card that asks the person, in their words: "{agent} quiere apuntar 250 ml en Agua",
    and a few plain lines under it. This is the one place a question card is worded: each tool says what its call would
    do (`ToolEntry.describe`, a Said), and its words come from `tool_questions`. A call is never shown as its arguments.

    A call that cannot work is not put to the person: Invalid carries what the model is told instead, so a call the
    model has to correct does not ask twice."""
    try:
        values = json.loads(arguments)
        jsonschema.validate(values, entry.tool.input_schema)
    except (json.JSONDecodeError, jsonschema.ValidationError) as error:
        raise Invalid(settings.prompts.tool_bad_arguments.format(name=entry.tool.name, error=getattr(error, "message", str(error)))) from error
    said: Said | None = None
    if entry.describe:
        try:
            said = entry.describe(values, language)
        except Invalid:
            raise
        except Exception:  # a description that fails falls back to the tool's name in words
            log.exception("describing %s failed", entry.tool.name)
    if said is None:
        said = Said("tool", {"tool": in_words(entry.tool.name)}, [plain_line(k, v) for k, v in values.items()] if isinstance(values, dict) else [])
    return ask_words(settings, said, said.language or language, agent)


def ask_words(settings: Settings, said: Said, language: str | None, agent: str) -> tuple[str, str]:
    """The card's title and detail from what a tool said: its action in the person's language after ask_title."""
    words = settings.tool_questions.get(said.what) or settings.tool_questions["tool"]
    fields = {k: plain(v) for k, v in said.fields.items()}
    try:
        action = (in_lang(words, language) or "").format(**fields)
    except (KeyError, IndexError):
        action = (in_lang(settings.tool_questions["tool"], language) or "{tool}").format(tool=said.what)
    title = (in_lang(settings.ask_title, language) or "{agent}: {action}").format(agent=agent, action=action)
    return title, "\n".join(line for line in said.detail if line and line.strip())


def offer_always(entry: ToolEntry, agent: AgentManifest, arguments: str, language: str | None) -> str | None:
    """The words of the answer that keeps a yes for what the call reaches ("Siempre en Agua"), or None when it has none."""
    if entry.always is None:
        return None
    try:
        values = json.loads(arguments)
        return entry.always.offer(agent, values, language) if isinstance(values, dict) else None
    except Exception:
        log.exception("offering to keep a yes for %s failed", entry.tool.name)
        return None


def step_line(entry: ToolEntry, arguments: str, settings: Settings, language: str | None) -> str:
    """What one call does, as one line in the person's words with its first letter up ("Buscar «vuelos» en tus
    notas"), from the same words as its question (`tool_questions`). The tool's own line when it has no words."""
    try:
        values = json.loads(arguments)
        said = entry.describe(values, language) if entry.describe and isinstance(values, dict) else None
    except Exception:
        said = None
    words = settings.tool_questions.get(said.what) if said is not None else None
    if said is None or not words:
        return entry.title_in(language)
    try:
        line = (in_lang(words, said.language or language) or "").format(**{k: plain(v) for k, v in said.fields.items()})
    except (KeyError, IndexError):
        return entry.title_in(language)
    return line[:1].upper() + line[1:] if line else entry.title_in(language)


def offer_never(entry: ToolEntry, agent: AgentManifest, arguments: str, language: str | None) -> str | None:
    """The words of the answer that keeps a no for the call's tool ("Nunca"), or None when it has none."""
    if entry.always is None or entry.always.offer_never is None:
        return None
    try:
        values = json.loads(arguments)
        return entry.always.offer_never(agent, values, language) if isinstance(values, dict) else None
    except Exception:
        log.exception("offering to keep a no for %s failed", entry.tool.name)
        return None


def keep_never(entry: ToolEntry, agent: AgentManifest, arguments: str) -> AgentManifest:
    """Keeps the no for the call's tool and gives back the agent as it is now. A failure keeps this one no only."""
    assert entry.always is not None and entry.always.keep_never is not None
    try:
        return entry.always.keep_never(agent, json.loads(arguments))
    except Exception:
        log.exception("keeping a no for %s failed", entry.tool.name)
        return agent


def keep_always(entry: ToolEntry, agent: AgentManifest, arguments: str) -> AgentManifest:
    """Keeps the yes for what the call reaches and gives back the agent as it is now. A failure keeps the one yes only."""
    assert entry.always is not None
    try:
        return entry.always.keep(agent, json.loads(arguments))
    except Exception:
        log.exception("keeping a yes for %s failed", entry.tool.name)
        return agent


def tell_refused(entry: ToolEntry, arguments: str) -> None:
    if not entry.refused:
        return
    try:
        values = json.loads(arguments)
        if isinstance(values, dict):
            entry.refused(values)
    except Exception:
        log.exception("recording that %s was refused failed", entry.tool.name)


FENCE = re.compile(r"```[^\n]*\n.*?(```|\Z)", re.DOTALL)


def open_fence(text: str) -> bool:
    """Whether [text] ends inside a fenced block (a screen the cap cut)."""
    return text.count("```") % 2 == 1


def trim_screens(history: list[Message], settings: Settings) -> list[Message]:
    """Older screens become a marker. The model sees only the latest ones in full, so it does not copy them into new answers."""
    keep = settings.keep_screens
    seen = 0
    out: list[Message] = []
    for message in reversed(history):
        if message["role"] == "assistant" and FENCE.search(message["content"]):
            seen += 1
            if seen > keep:
                message = {**message, "content": FENCE.sub(settings.prompts.screen_marker, message["content"])}
        out.append(message)
    return out[::-1]


def skills_prompt(agent: AgentManifest, settings: Settings) -> str:
    """The one line per skill the agent has, when it can read them: the rest of each skill is loaded only when asked for."""
    if "skill_read" not in agent.tools or not agent.skills:
        return ""
    lines = listing(skills_of(settings), agent.skills)
    return settings.prompts.skills.format(skills=lines) if lines else ""


def services_prompt(available: dict[str, ToolEntry], settings: Settings) -> str:
    """One light line naming the services the person connected whose tools the agent has, so it knows they are there."""
    services = list(dict.fromkeys(e.service for e in available.values() if e.service))
    said = settings.prompts.connectors.format(services=", ".join(services)) if services else ""
    if "suggest_connector" in available and settings.prompts.connector_suggest:
        said = (said + " " + settings.prompts.connector_suggest).strip()
    return said


ADAPTING_TOOLS = ("agent_make", "instructions_edit", "skill_write")


def adapting_prompt(agent: AgentManifest, settings: Settings) -> str:
    """One light line for an agent that can change Medra's own pieces: when it may, never as a reflex."""
    return settings.prompts.adapting if any(t in agent.tools for t in ADAPTING_TOOLS) else ""


def memory_prompt(agent: AgentManifest, settings: Settings) -> str:
    """A few words on what to keep in the notes, for an agent that can write to them."""
    return settings.prompts.memory if "notes_add" in agent.tools else ""


def system_prompt(agent: AgentManifest, settings: Settings, locale: str | None = None, role: str | None = None, services: str = "") -> str:
    """Every turn's prompt, for every role (an agent the person talks to, a routine, the day card, a live app, the app
    planner and builder). [role] is the role the turn runs as (roles.py), `agent:<id>` when it is the agent's own; the
    person's profile and learned form come in through person_prompt for it."""
    words = settings.prompts
    if settings.language:
        language = words.fixed_language.format(language=settings.language)
    else:
        language = words.follow_language + (" " + words.phone_language.format(locale=locale) if locale else "")
    now = date.today()
    profile = person_prompt(settings, role or f"agent:{agent.id}")
    parts = (settings.library_prompt.read_text().strip(), agent.instructions.strip(), profile, memory_prompt(agent, settings), skills_prompt(agent, settings), adapting_prompt(agent, settings), services, language, words.today.format(weekday=now.strftime("%A"), date=now.isoformat()))
    return "\n\n".join(p for p in parts if p)


async def run_turn(
    agent: AgentManifest,
    settings: Settings,
    provider: ModelProvider,
    history: list[Message],
    message: str,
    check: Check | None = None,
    locale: str | None = None,
    tools: dict[str, ToolEntry] | None = None,
    approvals: Approvals | None = None,
    role: str | None = None,
    resume: dict | None = None,
    checkpoint: Callable[..., None] | None = None,
    early_status: bool = False,
) -> AsyncIterator[Event]:
    """One turn of [agent]: the model's steps and the tools it calls, as events. [checkpoint] is told where the turn waits
    each time it asks a permission, and [resume] (such a checkpoint, harness/resume.py) goes on from there after a restart:
    the question already in the log waits again under its id, and the round's calls run on. With [early_status] the line
    says which tool comes as soon as the model starts writing its call (the app maker's roles, whose calls can take minutes
    to write), and not only once it runs; a call that asks the person first is said then."""
    # A route tries the role's models in order (providers/fallback.py); a plain provider is a route of one model that only retries.
    route = provider if isinstance(provider, Route) else single(settings, agent.model, provider)
    # The connectors the person gave this agent join its tools here, so every call below is decided as for any tool.
    agent = with_bundles(agent, tools)
    available = available_to(agent, tools)
    offered = for_model(list(available.values())) or None
    messages: list[Message] = [{"role": "system", "content": system_prompt(agent, settings, locale, role, services_prompt(available, settings))}]
    messages += trim_screens(history[-settings.history_turns * 2 :], settings)
    messages.append({"role": "user", "content": message})
    repairs = tool_rounds = 0
    pending: list[ToolCall] | None = None  # a round to go on with after a restart, before the model is asked again
    waits_again: str | None = None  # the question of its first call, already in the log
    if resume is not None:
        messages = list(resume["messages"])
        tool_rounds = int(resume.get("tool_rounds") or 0)
        pending = calls_of(resume)
        waits_again = resume.get("question")
    invalid_rounds = strikes = 0  # tool rounds in a row in which no call could run: the model is failing, not the tools
    thinks = False  # the model has given reasoning in this turn: from then on every call it made carries its reasoning back, even an empty one
    language = conversation_language(settings, locale)
    offers: list[dict] = list(resume.get("offers") or []) if resume else []  # cards a tool wants the person to see: they come at the end of the answer, just before `done`
    steered = steer_reader(settings)  # what the person says to the run while this loop works (harness/steering.py)
    # The answer whose screen the model is correcting statement by statement (repair_patch): what it writes now is not shown
    # as it comes, but merged into this answer, which then goes out whole.
    patching: str | None = None
    merge = getattr(check, "merge", None)
    review = getattr(check, "review", None)
    # The learned form's length may cap the final answer (form.cap_tokens): only a round offered no tools, so a call is
    # never cut, and a round whose screen the cap cut is made again without it, which ends the cap for this turn.
    cap = form_max_tokens(settings, role or f"agent:{agent.id}")
    while True:
        fresh = steered()
        if fresh:
            messages += fresh
            yield Event("steer_read", json.dumps({"ids": steered.read}))
        text = ""
        calls: list[ToolCall] = []
        # The tools whose line was said while the model wrote the call (early_status): each says it once, not again when it runs.
        said_early: list[str] = []
        thought = ""
        resuming = pending is not None
        if pending is not None:
            # After a restart: the round the run was in when it stopped, as the checkpoint kept it.
            calls, pending = pending, None
        else:
            # One step of the model through the role's route: tried again after a failure that may pass, or moved to the next
            # model of the role (providers/fallback.py, the one place that decides).
            tools_now = offered if tool_rounds < settings.max_tool_rounds else None
            capped = cap if cap and not tools_now and patching is None else None
            async for item in route.stream(messages, tools=tools_now, **({"max_tokens": capped} if capped else {})):
                if isinstance(item, Restart):
                    # What the broken stream had written is dropped: the step is made again from the start.
                    text, calls, thought, said_early = "", [], "", []
                    yield Event("retry", json.dumps({"cause": "provider", "error": item.cause}, ensure_ascii=False))
                elif isinstance(item, Retrying):
                    # The person waits for this one, so it is said, in a quiet line.
                    yield Event("status", in_language(settings.prompts.retry_status, language))
                elif isinstance(item, Switched):
                    if settings.model_fallback_notice:
                        yield Event("card", json.dumps(item.card(), ensure_ascii=False))
                elif isinstance(item, ToolCall):
                    calls.append(item)
                elif isinstance(item, Reasoning):
                    if settings.stream_steps and not thought and not text:
                        # A model that thinks before it writes says so, instead of a line that has not moved for seconds.
                        yield Event("status", in_language(settings.prompts.thinking_status, language))
                    thought += item.text
                elif isinstance(item, Preparing):
                    coming = available.get(item.name)
                    if (early_status or settings.stream_steps) and coming is not None and not (approvals and decide_entry(agent, coming, "{}") is Permission.ASK):
                        said_early.append(item.name)
                        yield Event("status", coming.title_in(language))
                else:
                    text += item
                    if patching is None:
                        yield Event("delta", item)
            if capped and not calls and open_fence(text):
                # The cap cut a screen: what was written goes, and the round is made again without the cap.
                cap = None
                if text:
                    yield Event("retry", json.dumps({"cause": "cap"}))
                continue
        if calls:
            patching = None  # after a tool the answer is written whole
            # A round gone on with after a restart is in the messages already, counted and checked.
            if not resuming:
                if text:
                    # Whatever was written before the call is dropped: the answer comes after the tool has run. A round that
                    # wrote nothing has nothing to drop, so it sends no retry.
                    yield Event("retry", json.dumps({"cause": "tool"}))
                tool_rounds += 1
                # A call whose arguments could not be read goes back as an empty object: the history stays valid JSON for the provider.
                asked: Message = {"role": "assistant", "content": text or None, "tool_calls": [{"id": c.id, "type": "function", "function": {"name": c.name, "arguments": "{}" if c.broken else c.arguments}} for c in calls]}
                if thought and not thinks:
                    thinks = True
                    for earlier in messages:
                        if earlier["role"] == "assistant" and earlier.get("tool_calls") and "reasoning_content" not in earlier:
                            earlier["reasoning_content"] = ""
                if thinks:
                    # A thinking model wants its reasoning back with every call, and refuses a call without it (DeepSeek: 400).
                    asked["reasoning_content"] = thought
                messages.append(asked)
                if all(not runnable(c, available) for c in calls):
                    invalid_rounds += 1
                    if invalid_rounds >= settings.model_invalid_calls_limit:
                        # The same decision as for a failed call: a retry here means letting the same model go on trying.
                        invalid_rounds = 0
                        step = next_step(Failure.INVALID_CALLS, strikes, settings, route.current + 1 < len(route.links))
                        strikes += 1
                        if step == "fallback":
                            strikes = 0
                            switched = route.fall_back(Failure.INVALID_CALLS)
                            if switched and settings.model_fallback_notice:
                                yield Event("card", json.dumps(switched.card(), ensure_ascii=False))
                else:
                    invalid_rounds = 0
            pictures: list[dict] = []  # pictures a tool wants the model to look at (a render): they follow the tool results
            for at, call in enumerate(calls):
                if call.broken:
                    # The tool does not run with arguments nobody could read: the model is told why and calls again.
                    messages.append({"role": "tool", "tool_call_id": call.id, "content": settings.prompts.tool_broken_arguments.format(name=call.name, error=call.broken)})
                    continue
                entry = available.get(call.name)
                # A tool Medra does not know (a model that calls one of its own) is never named to the person by its code name.
                label = entry.title_in(language) if entry else in_lang(settings.prompts.tool_working, language) or call.name
                allowed = False
                if entry and approvals and decide_entry(agent, entry, call.arguments) is Permission.ASK:
                    try:
                        title, detail = question_for(entry, call.arguments, settings, language, agent.name)
                    except Invalid as error:
                        messages.append({"role": "tool", "tool_call_id": call.id, "content": str(error)})
                        continue
                    always = offer_always(entry, agent, call.arguments, language)
                    never = offer_never(entry, agent, call.arguments, language)
                    # A phone action's question says so, for the server to tell the person with a notification while away.
                    meta = tool_meta(entry.tool)
                    phone = meta is not None and meta.runs is Runs.PHONE
                    label = title  # the status line says it in the question's words, so the phone shimmers the question's line
                    if waits_again and at == 0:
                        # Gone on with after a restart: the question is in the log already and waits again under its id.
                        request = Approval(waits_again, call.name, title, detail)
                        waits_again = None
                    else:
                        request = Approval(approvals.new_id(), call.name, title, detail)
                        yield Event("ask", json.dumps({"id": request.id, "title": request.title, "detail": request.detail, **({"always": always} if always else {}), **({"never": never} if never else {}), **({"runs": "phone", "tool": call.name} if phone else {})}, ensure_ascii=False))
                    if checkpoint:
                        # Where the turn waits, kept on disk: a restart goes on from here (harness/resume.py).
                        checkpoint(question=request.id, always=always, messages=messages, calls=calls[at:], tool_rounds=tool_rounds, offers=offers)
                    answer = await approvals.wait_answer(request.id, settings.approval_seconds)
                    if checkpoint:
                        checkpoint(question=None)
                    allowed = answer is True or answer == ALWAYS
                    kept = bool(always) and answer == ALWAYS
                    if kept:
                        # "Always in Agua": the yes is kept for that app, and the rest of the turn knows it.
                        agent = keep_always(entry, agent, call.arguments)
                    refused_for_good = bool(never) and answer == NEVER
                    if refused_for_good:
                        # "Nunca": the no is kept for that tool, and the rest of the turn knows it.
                        agent = keep_never(entry, agent, call.arguments)
                    # The answer is part of the turn, so a client that reads the turn later knows the question was answered.
                    # No answer in time is not a no: it is kept as `expired`, and the model is told nobody was there to answer.
                    missed = unanswered(answer)
                    yield Event("answered", json.dumps({"id": request.id, "allow": allowed, **({"always": True} if kept else {}), **({"never": True} if refused_for_good else {}), **({"expired": missed} if missed else {})}))
                    if missed:
                        messages.append({"role": "tool", "tool_call_id": call.id, "content": settings.prompts.tool_unanswered.format(name=call.name)})
                        continue
                    if not allowed:
                        tell_refused(entry, call.arguments)
                        messages.append({"role": "tool", "tool_call_id": call.id, "content": settings.prompts.tool_refused.format(name=call.name)})
                        continue
                if entry is not None and settings.stream_steps:
                    yield Event("step", json.dumps({"id": call.id, "tool": call.name, "title": entry.title_in(language), "line": step_line(entry, call.arguments, settings, language)}, ensure_ascii=False))
                if entry is not None and call.name in said_early and label == entry.title_in(language):
                    said_early.remove(call.name)  # the line already says it, from when the model began to write the call
                else:
                    yield Event("status", label)
                shown: list[dict] = []
                messages.append({"role": "tool", "tool_call_id": call.id, "content": await run_tool(agent, entry, call, settings, allowed, shown, language, person_request(messages, settings.phone_control.request_messages))})
                for card in shown:
                    if card.get("type") == "pictures":
                        pictures.append(card)
                    elif card.get("type") in ("app", "card"):
                        # What was made or changed is shown at once, so the person can open it while the answer is written.
                        yield Event(card["type"], json.dumps(card, ensure_ascii=False))
                    elif card.get("id") not in {o.get("id") for o in offers}:  # the same offer twice in a turn is shown once
                        offers.append(card)
            if waits_again:
                # The call that waited before the restart no longer asks (its permission changed): its question is closed.
                yield Event("answered", json.dumps({"id": waits_again, "allow": False, "expired": RESTART}))
                waits_again = None
            left = settings.max_tool_rounds - tool_rounds
            if settings.steps_left_warning and left == settings.steps_left_warning:
                # Told once, with the results of the round: past its steps a turn has to answer without tools, and what it
                # has not finished by then (an app not delivered) is lost.
                last = next((m for m in reversed(messages) if m["role"] == "tool"), None)
                if last is not None:
                    last["content"] += "\n\n" + settings.prompts.steps_left.format(left=left)
                    log.info("told %s that %d tool rounds are left", agent.id, left)
            for card in pictures:
                # A tool result is text only in the chat format, so the pictures come as the next message.
                parts = [{"type": "text", "text": card.get("text") or "The pictures."}]
                parts += [{"type": "image_url", "image_url": {"url": url}} for url in card.get("urls", [])]
                messages.append({"role": "user", "content": parts})
            continue
        if patching is not None:
            # The corrected statements go into the screen they correct, and the answer goes out whole, at once.
            text = (merge(patching, text) if merge else None) or (text if SCREEN.search(text) and "root" in text else patching)
            patching = None
            yield Event("delta", text)
        if review is not None:
            text, faults = review(text)
        else:
            faults = check(text) if check else []
        late = steered() if settings.steering.rewrite_answer else []
        if late:
            # The person steered while this answer was written: it is written again with what they said.
            yield Event("retry", json.dumps({"cause": "steer"}))
            yield Event("steer_read", json.dumps({"ids": steered.read}))
            yield Event("status", in_language(settings.prompts.steer_status, language))
            messages += [{"role": "assistant", "content": text}, *late]
            continue
        if not faults or repairs >= settings.repair_attempts:
            for card in offers:
                yield Event("offer", json.dumps(card, ensure_ascii=False))
            yield Event("done", text, "steps" if tool_rounds and tool_rounds >= settings.max_tool_rounds else "")
            return
        repairs += 1
        # A real retry: the screen the person saw stays until the corrected one replaces it, and the line says why.
        yield Event("retry", json.dumps({"cause": "faults", "faults": faults[:10]}, ensure_ascii=False))
        yield Event("status", in_language(settings.prompts.repair_status, language))
        # OpenUI lets a later statement replace one of the same name (mergeStatements), so only the faulty ones are asked for.
        patch = settings.repair_patch and merge is not None and SCREEN.search(text) is not None
        ask = settings.prompts.repair_statements if patch else settings.prompts.repair_whole
        messages += [{"role": "assistant", "content": text}, {"role": "user", "content": ask.format(faults="\n- ".join(faults))}]
        patching = text if patch else None


def runnable(call: ToolCall, available: dict[str, ToolEntry]) -> bool:
    """Whether a call could run as the model wrote it: its arguments read, a tool it has, and arguments that fit it."""
    entry = available.get(call.name)
    if call.broken or entry is None:
        return False
    try:
        jsonschema.validate(json.loads(call.arguments), entry.tool.input_schema)
    except (json.JSONDecodeError, jsonschema.ValidationError):
        return False
    return True


def person_request(messages: list[Message], count: int) -> str:
    """What the person asked, as their last [count] messages in words say it (a picture they sent is left out)."""
    said = [m["content"] for m in messages if m.get("role") == "user" and isinstance(m.get("content"), str) and m["content"].strip()]
    return "\n".join(said[-count:])


async def run_tool(agent: AgentManifest, entry: ToolEntry | None, call: ToolCall, settings: Settings, approved: bool = False, events: list[dict] | None = None, language: str | None = None, request: str = "") -> str:
    """What the model is told after it asked for a tool. A refusal or a failure is an answer too, never a crash.

    A tool may also want the person to see something (an offer): its result then carries an `event`, which goes into [events].
    A tool that wants the model to look at pictures carries `pictures` ({type: pictures, text, urls}), which go there too."""
    words = settings.prompts
    if entry is None:
        return words.tool_unknown.format(name=call.name)
    permission = decide_entry(agent, entry, call.arguments)
    if permission is Permission.DENY:
        return words.tool_denied.format(name=call.name)
    if permission is Permission.ASK and not approved:
        return words.tool_needs_approval.format(name=call.name)
    try:
        arguments = json.loads(call.arguments)
        jsonschema.validate(arguments, entry.tool.input_schema)
        scope = CURRENT.get()
        calling = CALLING.set(Calling(agent, approved, language, scope.conversation if scope else None, request))
        try:
            result = await entry.run(arguments)
        finally:
            CALLING.reset(calling)
        if events is not None:
            if getattr(result, "event", None):
                events.append(result.event)
            if getattr(result, "pictures", None):
                events.append(result.pictures)
            if card := card_of(entry.tool.name, arguments, result):
                events.append(card)
        return str(result)[: settings.max_tool_result_chars]
    except (json.JSONDecodeError, jsonschema.ValidationError) as error:
        return words.tool_bad_arguments.format(name=call.name, error=getattr(error, "message", str(error)))
    except Exception as error:  # a tool that fails tells the model, which can say so; the details stay in the log
        log.exception("tool %s failed", call.name)
        return words.tool_failed.format(name=call.name, error=type(error).__name__)
