"""Asking the person something that has answers of its own, as a card in the conversation (Claude Code's AskUserQuestion).

A permission question is yes or no and is asked by the loop before a call runs (harness/loop.py). The questions here are
asked by a tool while it runs: `ask_person`, which any agent can be granted, and the plan a planner writes. Both go the
same way as a permission does on the server: an `ask` event in the run's log (with a `kind`, so the phone draws the right
card and its notification says "Medra is asking you"), a wait in `Approvals` for as long as a run waits for any answer,
and an `answered` event with the answer, so a conversation opened again shows the card as it was answered.

Inside a sub-agent's job (the app planner, working for a make_app call) the events go under that job's own run, with
`parent` set, through SPEAKER. A turn that no one follows (a request to /chat, a test without a run) cannot ask: `ask`
returns NOBODY and the tool tells the model to decide with the recommended options.
"""

import contextvars
import json
from collections.abc import Awaitable, Callable
from dataclasses import dataclass
from typing import Any, Protocol

from medra.harness.approvals import EXPIRED, unanswered
from medra.harness.runs import CURRENT, Child

# The sub-agent's run the current work speaks through, while a job runs on behalf of a run (maker/agent.py).
SPEAKER: contextvars.ContextVar[Child | None] = contextvars.ContextVar("medra_speaker", default=None)

NOBODY = object()
# A held question nobody answered in time: it waits on, to be answered later (see Holding).
QUEUED = object()

Emit = Callable[[str, str], Awaitable[Any]]


@dataclass
class Planning:
    """What one planning of an app allows and has come to so far. The ask_person tool reads it to keep to the limits.

    [phase] is "planning" while the planner works out the plan and settles a doubt, "building" while the builder works:
    nothing the builder runs may ask the person."""

    mode: str
    limit: int
    asked: int = 0
    your_way: bool = False
    phase: str = "planning"
    plan: str | None = None
    name: str = ""
    shown: bool = False
    steps: bool = False
    rounds: int = 0
    answered: bool = False
    design: dict[str, str] | None = None  # the plan's design idea (maker/planner.py, plan_write): kind, feel, interaction, life, structure
    subject: str = ""  # what the app is about, in a few words (plan_write's subject)

    @property
    def left(self) -> int:
        return max(self.limit - self.asked, 0)


PLANNING: contextvars.ContextVar[Planning | None] = contextvars.ContextVar("medra_planning", default=None)


def _where() -> tuple[Emit, Any] | None:
    scope = CURRENT.get()
    if scope is None or scope.runs.approvals is None:
        return None
    child = SPEAKER.get()
    if child is not None:
        return child.emit, scope.runs.approvals

    async def emit(type_: str, text: str) -> Any:
        return await scope.runs.append(scope.conversation, type_, text, scope.run)

    return emit, scope.runs.approvals


def can_ask() -> bool:
    return _where() is not None


class Holding(Protocol):
    """Where a question that may be answered after its call stopped waiting is kept (a phone action's queue,
    tools/phone_queue.py): [hold] before it is put in the log, [release] once it was answered in time."""

    def hold(self, question_id: str, conversation: str, run: str) -> None: ...

    def release(self, question_id: str) -> None: ...


def where_run() -> tuple[str, str] | None:
    """The conversation and run the current work speaks in (a sub-agent's own run inside a job), or None outside a run."""
    scope = CURRENT.get()
    if scope is None:
        return None
    child = SPEAKER.get()
    return (scope.conversation, child.id if child is not None else scope.run)


async def ask(kind: str, body: dict[str, Any], seconds: float, holding: Holding | None = None) -> Any:
    """Puts a question of [kind] in the run's log and waits for the person's answer. The answer (an object), None when
    none came in time, or NOBODY when there is no run to ask in. With [holding], a question with no answer in time is not
    closed: it stays held to be answered later, and QUEUED is returned."""
    where = _where()
    if where is None:
        return NOBODY
    emit, approvals = where
    question_id = approvals.new_id()
    place = where_run()
    if holding is not None and place is not None:
        holding.hold(question_id, *place)
    await emit("ask", json.dumps({"id": question_id, "kind": kind, **body}, ensure_ascii=False))
    answer = await approvals.wait_answer(question_id, seconds)
    if holding is not None and place is not None:
        if answer == EXPIRED:
            return QUEUED  # still held: the phone may do it later, and its report closes the question then
        holding.release(question_id)
    # No answer in time is kept apart from an answer, so the log (and the home's block) says it waited, not that they said no.
    missed = unanswered(answer)
    answer = answer if isinstance(answer, dict) else None
    await emit("answered", json.dumps({"id": question_id, "kind": kind, "allow": answer is not None, "answer": answer, **({"expired": missed} if missed else {})}, ensure_ascii=False))
    return answer


async def record(type_: str, data: dict[str, Any]) -> bool:
    """Puts one more event in the run's log (such as `plan_approved`, which the titler reads). False with no run."""
    where = _where()
    if where is None:
        return False
    await where[0](type_, json.dumps(data, ensure_ascii=False))
    return True


def recommended_mark(marks: dict[str, str], language: str) -> str:
    return marks.get(language) or marks.get("en") or "(Recommended)"


def shape_faults(questions: list[dict[str, Any]], marks: dict[str, str], others: tuple[str, ...]) -> list[str]:
    """What is wrong with a set of questions beyond its schema, in words the model can act on. The schema has the counts
    and lengths; this is what a schema cannot say."""
    faults: list[str] = []
    every_mark = {m.lower() for m in marks.values()}
    headers = [q.get("header", "").strip().lower() for q in questions]
    if len(set(headers)) != len(headers):
        faults.append("two questions have the same header; give each its own")
    for q in questions:
        labels = [o.get("label", "").strip() for o in q.get("options", [])]
        plain = [strip_mark(label, every_mark).lower() for label in labels]
        if len(set(plain)) != len(plain):
            faults.append(f"the question \"{q.get('header')}\" has two options with the same label")
        if any(p in others for p in plain):
            faults.append(f"the question \"{q.get('header')}\" has an option for the person's own words; leave it out, the phone adds it")
        marked = [i for i, label in enumerate(labels) if has_mark(label, every_mark)]
        if len(marked) > 1:
            faults.append(f"the question \"{q.get('header')}\" recommends more than one option; recommend one at most")
        elif marked and marked[0] != 0:
            faults.append(f"the question \"{q.get('header')}\" recommends an option that is not first; put the recommended one first")
    return faults


def has_mark(label: str, marks: set[str]) -> bool:
    return any(label.strip().lower().endswith(m) for m in marks)


def strip_mark(label: str, marks: set[str]) -> str:
    text = label.strip()
    for mark in marks:
        if text.lower().endswith(mark):
            return text[: -len(mark)].strip()
    return text


def card_questions(questions: list[dict[str, Any]], marks: dict[str, str], language: str) -> list[dict[str, Any]]:
    """The questions as the card shows them: each option's label without the mark and `recommended` set instead, so the
    phone writes the mark in the person's language, and the other options in the order the model gave."""
    every_mark = {m.lower() for m in marks.values()}
    out = []
    for q in questions:
        options = []
        for o in q.get("options", []):
            option = {"label": strip_mark(o["label"], every_mark), "description": o.get("description", ""), "recommended": has_mark(o["label"], every_mark)}
            if o.get("preview"):
                option["preview"] = o["preview"]
            options.append(option)
        out.append({"header": q["header"].strip(), "question": q["question"].strip(), "options": options, "multiSelect": bool(q.get("multiSelect"))})
    return out


def answers_text(questions: list[dict[str, Any]], answer: dict[str, Any], other_words: str) -> tuple[list[str], bool]:
    """The person's answer as lines the model reads ("Header: label, label"), and whether they said to make it their way.
    Labels that are not one of the options are dropped; free text is kept as their own words."""
    given = {str(a.get("header", "")).strip().lower(): a for a in answer.get("answers", []) if isinstance(a, dict)}
    lines = []
    for q in questions:
        a = given.get(q["header"].lower())
        if not a:
            continue
        known = {o["label"]: o for o in q["options"]}
        chosen = [str(c) for c in a.get("chosen", []) if str(c) in known]
        if not q["multiSelect"]:
            chosen = chosen[:1]
        parts = chosen[:]
        text = str(a.get("other") or "").strip()[:500]
        if text:
            parts.append(other_words.format(text=text))
        if parts:
            lines.append(f"{q['header']}: " + ", ".join(parts))
    return lines, bool(answer.get("your_way"))
