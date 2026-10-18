"""Three tools for apps: one offers an app to the person, one makes it, one changes an app they have.

`app_offer` creates nothing. It puts a card at the end of the answer (the `offer` event) saying what the app reads
and what it unlocks, and the person decides. `app_make` and `app_update` write, so they ask first like any other
write, and the question says what will be made in the person's words. All of them work only from the templates the
backend ships with, and a call with a param the template does not have is refused with the params it does have,
before the person is asked, so the model corrects it and the person sees one question.
"""

from typing import Any

from medra.apps.book import AppBook
from medra.apps.template import AppError, AppTemplate, clean_text, date_of, title_of
from medra.apps.words import app_words, counted, number, short_date
from medra.harness.manifest import Effect
from medra.tools.registry import Invalid, Told, ToolEntry, define


def apps_tools(book: AppBook) -> list[ToolEntry]:
    settings = book.settings

    def catalogue() -> str:
        notes = [t for t in book.templates.values() if t.kind == "note"]
        live = [t for t in book.templates.values() if t.kind == "live"]
        out = " ".join(t.for_model() for t in notes)
        if live:
            out += (
                " Live templates read their data by themselves and keep no note: when none of the templates above fits, use "
                + " ".join(t.for_model() for t in live)
                + " A request for an app or a widget always has a template: never answer that you cannot make it."
            )
        return out

    params_schema = {
        "type": "object",
        "description": "What the person named, by the param names of the template. Give only what they said or what follows from it; leave out the rest and the template's default is used. Never guess a goal.",
    }
    template_schema = {"type": "string", "maxLength": 40, "description": "The template's id: " + ", ".join(book.templates) + "."}
    language_schema = {"type": "string", "maxLength": 8, "description": "The person's language, as a code such as es or en: the app's words, its name and its card come in it."}

    def value_text(template: AppTemplate, name: str, params: dict[str, Any], lang: str) -> str:
        """A param's value as the question card shows it: "8 vasos", "18 oct", "la suma del día"."""
        param = template.param(name)
        value = params[name]
        words = app_words(settings, lang)
        if param.kind == "choice":
            return template.option_label(name, str(value), lang)
        if param.kind == "date":
            day = date_of(value)
            return short_date(day, book._today(), words) if day else str(value)
        if param.kind == "number":
            unit = str(params.get("unit", "")) if name == "goal" else ""
            one = str(params.get("unit_one", "")) or unit
            return counted(float(value), one, unit, words) if unit else number(float(value), words)
        return str(value)

    def card(template: AppTemplate, params: dict[str, Any], given: dict[str, Any], lang: str, extra: list[str] | None = None) -> str:
        """The question card's detail: the template and what the person named, as "Label: value" pieces."""
        words = app_words(settings, lang)
        parts = [f"{words.template}: {template.name_in(lang)}"]
        for param in template.params:
            if not param.on_card or (param is not template.params[0] and param.name not in given):
                continue
            value = params[param.name]
            if value == "" or (param.hide_when is not None and value == param.hide_when):
                continue
            parts.append(f"{template.param_label(param.name, lang)}: {value_text(template, param.name, params, lang)}")
        return words.separator.join(parts + (extra or []))

    def checked(args: dict[str, Any]) -> tuple[AppTemplate, dict[str, Any], dict[str, Any], str]:
        """The template, the params as given, the params resolved and the language, or Invalid with what to correct."""
        try:
            template = book.template(str(args["template"]))
            lang = book.language(args.get("language"))
            given = args.get("params") or {}
            return template, given, book.resolve(template.id, given, lang, strict=True), lang
        except AppError as error:
            raise Invalid(f"{error}.") from error

    async def offer(args: dict[str, Any]) -> str:
        try:
            template, _, resolved, lang = checked(args)
        except Invalid as error:
            return f"{error} Nothing was offered; call it again corrected."
        existing = book.find(template.id, resolved)
        if existing:
            return f"The person already has an app for this: {existing.name}. Do not offer it."
        if book.is_declined(template.id, resolved):
            return "The person already said no to this offer. Do not offer it again unless they ask for the app themselves."
        name = title_of(template, resolved, lang)
        event = {
            "type": "offer",
            "id": book.offer_id(template.id, resolved),
            "kind": "app",
            "title": f"{template.name_in(lang)}: {name}",
            "name": name,
            **template.offer_words(lang),
            "template": template.id,
            "params": resolved,
            "why": clean_text(args.get("why", ""), 300),
            "language": lang,
        }
        return Told(
            "The card is under your answer with its own sentence and the buttons Make it and Not now, and the person may "
            "already have closed it. Do not mention it at all: no \"te dejo abajo\", no \"aquí tienes la opción\", no question "
            "about it. Answer their message as if the card were not there, and do not offer it again.",
            event,
        )

    def to_make(args: dict[str, Any]) -> tuple[AppTemplate, dict[str, Any], dict[str, Any], str]:
        """What app_make would make, or Invalid with why it makes nothing. The person is not asked about a call that fails here."""
        try:
            template, given, resolved, lang = checked(args)
        except Invalid as error:
            raise Invalid(f"{error} Nothing was made and the person was not asked; call it again corrected.") from error
        existing = book.find(template.id, resolved)
        if existing and args.get("widget") is True:
            # "Ponme un widget de X" for an app they have: its widget is turned on, and nothing else is made or asked.
            if not existing.widget:
                book.set_state(existing.id, widget=True)
            raise Invalid(
                f"The person already has the app {existing.name}, and its widget is on now. Nothing new was made. Tell them they can put "
                "the widget on their home screen from the app's page (its menu, Add widget to home)."
            )
        if existing:
            raise Invalid(f"The person already has an app for this: {existing.name}. Nothing was made; tell them it is already in their list.")
        return template, given, resolved, lang

    def describe_make(args: dict[str, Any]) -> tuple[str, str]:
        template, given, resolved, lang = to_make(args)
        return app_words(settings, lang).make_title, card(template, resolved, given, lang)

    async def make(args: dict[str, Any]) -> str:
        try:
            template, given, _, lang = to_make(args)
            made = book.create(template.id, given, bool(args.get("widget", False)), lang, strict=True)
        except Invalid as error:
            return str(error)
        except AppError as error:
            return f"{error}. Nothing was made."
        widget = " It has its widget: the phone offers to put it on the home screen from the app's page (Add widget to home)." if made.get("widget") else ""
        if template.kind == "live":
            every = int(made["live"]["every_minutes"])
            return (
                f"Made the app {made['name']} from the {template.name} template. It is in the person's list now. It keeps no note: "
                f"its screen is made when they open it and again every {every} minutes, so do not draw it yourself.{widget}"
            )
        goal = "" if "goal" in given else " No goal was set, because the person named none; do not mention one."
        return f"Made the app {made['name']} from the {template.name} template. It is in the person's list now, and its data is in the note {made['note']}.{goal}{widget}"

    def declined(args: dict[str, Any]) -> None:
        """No to the question about making an app is a No to offering it too."""
        try:
            template, given, _, _ = checked(args)
            book.decline(template.id, given)
        except Invalid:
            pass

    def target(args: dict[str, Any]):
        try:
            app = book.match(clean_text(args.get("app", ""), 80))
            template = book.template(app.template)
            given = args.get("params") or {}
            resolved = book.changed_params(app, given, strict=True)
        except AppError as error:
            raise Invalid(f"{error}. Nothing was changed; call it again corrected.") from error
        if not given:
            raise Invalid("Name at least one param to change. Nothing was changed.")
        return app, template, given, resolved

    def describe_update(args: dict[str, Any]) -> tuple[str, str]:
        app, template, given, resolved = target(args)
        words = app_words(settings, app.lang)
        changes = []
        for name in given:
            param = template.param(name)
            if not param.on_card:
                continue
            before = value_text(template, name, app.params, app.lang) if name in app.params and app.params[name] != param.hide_when else "—"
            after = value_text(template, name, resolved, app.lang) if resolved[name] != param.hide_when else "—"
            changes.append(f"{template.param_label(name, app.lang)}: {before} → {after}")
        return words.update_title, words.separator.join([app.name, *changes])

    async def update(args: dict[str, Any]) -> str:
        try:
            app, _, given, _ = target(args)
            changed = book.update(app.id, given, strict=True)
        except Invalid as error:
            return str(error)
        except AppError as error:
            return f"{error}. Nothing was changed."
        now = ", ".join(f"{k} is {changed['params'][k]}" for k in given)
        return f"Changed the app {changed['name']}: {now}. Its data stays as it was."

    return [
        define(
            "app_offer",
            "Offering an app",
            "Offer the person a small app made from a template, as a card under your answer. Use it once, when what they say shows a habit they repeat; it creates nothing and they can say no. "
            "Give the params you can tell from what they said, with the names below; a goal only if they said one. The weather and live "
            "templates can be offered too, when they keep asking for the same figure. Templates: " + catalogue(),
            {
                "template": template_schema,
                "params": params_schema,
                "why": {"type": "string", "maxLength": 300, "description": "The card's own sentence, in the person's language: why this app would help them, from what they said."},
                "language": language_schema,
            },
            Effect.READ,
            offer,
            ["template", "why", "language"],
        ),
        define(
            "app_make",
            "Making an app",
            "Make a small app from a template, because the person asked for an app or a widget of anything. Pick the template that fits: "
            "a note template when they log something themselves (its data is kept in a note they can read), weather for the weather "
            "in a place, and live for anything else (figures from their notes, prices, news, dates from the web), with their words as "
            "its instruction. Give the params you can tell from what they said, with the names below; a goal only if they said one. Templates: " + catalogue(),
            {
                "template": template_schema,
                "params": params_schema,
                "widget": {
                    "type": "boolean",
                    "description": "Also make its home screen widget, when the person asks for a widget (\"ponme un widget de...\"). If they already have the app, this turns its widget on.",
                },
                "language": language_schema,
            },
            Effect.WRITE,
            make,
            ["template", "language"],
            describe=describe_make,
            refused=declined,
        ),
        define(
            "app_update",
            "Changing an app",
            "Change an app the person already has, because they asked (\"cambia la meta a 10\", \"ponlo en kg\"): only the params they name change, and its data stays. "
            "The params are the template's, listed in app_make.",
            {
                "app": {"type": "string", "maxLength": 80, "description": "The app's name or id, as the person calls it."},
                "params": {"type": "object", "description": "Only the params that change, by name. A goal of 0 removes it."},
            },
            Effect.WRITE,
            update,
            ["app", "params"],
            describe=describe_update,
        ),
    ]
