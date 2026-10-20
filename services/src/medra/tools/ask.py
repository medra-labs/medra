"""ask_person: a general tool any agent can be granted, shaped like Claude Code's AskUserQuestion.

One call holds 1 to `ask_max_questions` questions, each with a short header, the question, 2 to 4 options (a label and a
one-line description, the recommended one first with its mark) and whether several may be chosen. The phone adds an option
for the person's own words and "Make it your way", which leaves every remaining question to the agent. A call that breaks
the shape goes back to the model with what is wrong, before the person sees anything, so a corrected call asks once.
How the question reaches the person and waits is harness/asking.py.
"""

from typing import Any

from medra.harness.asking import (
    NOBODY,
    PLANNING,
    answers_text,
    ask,
    card_questions,
    recommended_mark,
    shape_faults,
)
from medra.harness.manifest import Effect
from medra.settings import Settings
from medra.tools.registry import Said, ToolEntry, define, language_code

# Labels that stand for the person's own words: the phone adds that option, so the model must not.
OTHERS = ("other", "otro", "otra", "something else", "otra cosa")


def ask_schema(settings: Settings) -> dict[str, Any]:
    option: dict[str, Any] = {
        "label": {"type": "string", "minLength": 1, "maxLength": settings.ask_label_chars + 16, "description": "What the person taps, in a few words. The recommended option goes first and ends with its mark."},
        "description": {"type": "string", "maxLength": 160, "description": "One line on what this option means for them."},
    }
    if settings.ask_previews:
        option["preview"] = {"type": "string", "maxLength": 600, "description": "A small sketch of what this option would look like, in plain text lines."}
    return {
        "type": "array",
        "minItems": 1,
        "maxItems": settings.ask_max_questions,
        "items": {
            "type": "object",
            "additionalProperties": False,
            "required": ["header", "question", "options"],
            "properties": {
                "header": {"type": "string", "minLength": 1, "maxLength": settings.ask_header_chars, "description": f"A tag of at most {settings.ask_header_chars} characters, such as \"Estilo\" or \"Datos\"."},
                "question": {"type": "string", "minLength": 3, "maxLength": 200, "description": "The question, ending with a question mark."},
                "options": {
                    "type": "array",
                    "minItems": settings.ask_min_options,
                    "maxItems": settings.ask_max_options,
                    "items": {"type": "object", "additionalProperties": False, "required": ["label", "description"], "properties": option},
                },
                "multiSelect": {"type": "boolean", "description": "True when several options may be chosen together."},
            },
        },
    }


def ask_tools(settings: Settings) -> list[ToolEntry]:
    words = settings.prompts
    marks = settings.ask_recommended

    async def run(args: dict[str, Any]) -> str:
        planning = PLANNING.get()
        questions = args["questions"]
        if planning is not None:
            if planning.phase == "building":
                return words.ask_no_more.format(why=words.ask_why_building)
            if planning.mode == "never":
                return words.ask_no_more.format(why=words.ask_why_not_planning)
            if planning.your_way:
                return words.ask_no_more.format(why=words.ask_why_your_way)
            if planning.left == 0:
                return words.ask_no_more.format(why=words.ask_why_spent.format(questions=planning.limit))
            if len(questions) > planning.left:
                return words.tool_bad_arguments.format(name="ask_person", error=f"you may ask {planning.left} more question(s) in all; ask only the ones that matter most")
        faults = shape_faults(questions, marks, OTHERS)
        if faults:
            return words.tool_bad_arguments.format(name="ask_person", error="; ".join(faults))
        language = language_code(args.get("language")) or "en"
        shown = card_questions(questions, marks, language)
        body = {
            "title": shown[0]["question"],
            "detail": "\n".join(q["question"] for q in shown[1:]),
            "questions": shown,
            "language": language,
            "recommended": recommended_mark(marks, language),
            "previews": settings.ask_previews,
        }
        answer = await ask("questions", body, settings.run_approval_seconds)
        if answer is NOBODY:
            return words.ask_nobody
        if planning is not None:
            planning.asked += len(questions)
        if answer is None:
            return words.ask_unanswered
        lines, your_way = answers_text(shown, answer, words.ask_other)
        if planning is not None and your_way:
            planning.your_way = True
        told = words.ask_answered.format(answers="\n".join(lines)) if lines else ""
        if your_way:
            told = (told + "\n" if told else "") + words.ask_your_way
        return told or words.ask_unanswered

    return [
        define(
            "ask_person",
            {"en": "Asking you", "es": "Preguntándote"},
            "Ask the person what only they can decide, as a card with options they tap. Ask only what is theirs to decide: never what you can find out "
            "(their notes, their apps, what they said before), never what has one sensible answer, and never whether to continue. "
            f"Put up to {settings.ask_max_questions} questions in one call. Each has a header of at most {settings.ask_header_chars} characters, the question, "
            f"{settings.ask_min_options} to {settings.ask_max_options} options with a label and a one-line description, and multiSelect when several fit together. "
            f"Put the option you recommend first and end its label with {' or '.join(sorted(set(marks.values())))} in the person's language. "
            "Do not add an option for their own words or for \"you decide\": the phone adds both. It returns what they chose.",
            {
                "questions": ask_schema(settings),
                "language": {"type": "string", "maxLength": 8, "description": "The person's language as a code, such as es."},
            },
            Effect.READ,
            run,
            ["questions", "language"],
            describe=lambda args, language=None: Said("ask_person", {}, [str(q.get("question", "")) for q in args.get("questions") or [] if isinstance(q, dict)]),
        )
    ]
