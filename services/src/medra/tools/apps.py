"""Two tools for making apps: one offers an app to the person, the other makes it.

`app_offer` creates nothing. It puts a card at the end of the answer (the `offer` event) saying what the app reads
and what it unlocks, and the person decides. `app_make` creates the app, so it is a write and asks first like any
other. Both work only from the templates the backend ships with.
"""

from typing import Any

from medra.apps.book import AppBook
from medra.apps.template import AppError, clean_text, title_of
from medra.harness.manifest import Effect
from medra.tools.registry import Told, ToolEntry, define


def apps_tools(book: AppBook) -> list[ToolEntry]:
    def catalogue() -> str:
        return " ".join(f"{t.id} ({t.description.rstrip('.')}; params: {', '.join(p.name for p in t.params)})." for t in book.templates.values())

    params_schema = {"type": "object", "description": "What the person names, by param name. The first param says what the app is about; leave out what they did not say and the template's default is used."}
    language_schema = {"type": "string", "maxLength": 8, "description": "The language of the app's fixed words, as a code such as es or en. The person's own."}

    async def offer(args: dict[str, Any]) -> str:
        try:
            template = book.template(str(args["template"]))
            params = args.get("params") or {}
            resolved = book.resolve(template.id, params)
            existing = book.find(template.id, resolved)
            if existing:
                return f"The person already has an app for this: {existing.name}. Do not offer it."
            if book.is_declined(template.id, resolved):
                return "The person already said no to this offer. Do not offer it again unless they ask for the app themselves."
            name = title_of(template, resolved)
            card = {
                "type": "offer",
                "id": book.offer_id(template.id, resolved),
                "kind": "app",
                "title": f"{template.name}: {name}",
                "name": name,
                "reads": template.reads,
                "keeps": template.keeps,
                "unlocks": template.unlocks,
                "template": template.id,
                "params": resolved,
                "why": clean_text(args.get("why", ""), 300),
                "language": clean_text(args.get("language", ""), 8) or None,
            }
        except AppError as error:
            return f"{error}. Nothing was offered."
        return Told("The offer is on screen with the buttons Make it and Not now. Do not offer it again and do not describe the card: at most say in one short clause that you are offering it, and carry on with the answer.", card)

    async def make(args: dict[str, Any]) -> str:
        try:
            template = book.template(str(args["template"]))
            params = args.get("params") or {}
            existing = book.find(template.id, book.resolve(template.id, params))
            if existing:
                return f"The person already has an app for this: {existing.name}. Nothing was made; tell them it is already in their list."
            made = book.create(template.id, params, bool(args.get("widget", False)), args.get("language"))
        except AppError as error:
            return f"{error}. Nothing was made."
        return f"Made the app {made['name']} from the {template.name} template. It is in the person's list now, and its data is in the note {made['note']}."

    return [
        define(
            "app_offer",
            "Offering an app",
            "Offer the person a small app made from a template, as a card at the end of your answer. Use it once, when what they say shows a habit they repeat; it creates nothing and they can say no. Give every param you can tell from what they said (what, unit, goal): one you leave out gets the template's default, which may not fit. Templates: " + catalogue(),
            {"template": {"type": "string", "maxLength": 40}, "params": params_schema, "why": {"type": "string", "maxLength": 300, "description": "Why you offer it, in a sentence, from what the person said."}, "language": language_schema},
            Effect.READ,
            offer,
            ["template", "why"],
        ),
        define(
            "app_make",
            "Making an app",
            "Make a small app from a template, because the person asked for it. Its data is kept in a note they can read. Give every param you can tell from what they said (what, unit, goal): one you leave out gets the template's default, which may not fit. Templates: " + catalogue(),
            {"template": {"type": "string", "maxLength": 40}, "params": params_schema, "widget": {"type": "boolean", "description": "Also make a small widget of the app. Only if the person asked for one."}, "language": language_schema},
            Effect.WRITE,
            make,
            ["template"],
        ),
    ]
