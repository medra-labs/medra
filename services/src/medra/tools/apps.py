"""Three tools for apps: one offers an app to the person, one makes it, one changes an app they have.

`app_offer` creates nothing. It puts a card at the end of the answer (the `offer` event) saying what the app reads
and what it unlocks, and the person decides. `app_make` and `app_update` write, so they ask first like any other
write, and the question says what will be made in the person's words. All of them work only from the templates the
backend ships with, and a call with a param the template does not have is refused with the params it does have,
before the person is asked, so the model corrects it and the person sees one question.
"""

from collections.abc import Callable
from typing import Any

from medra.apps.book import AppBook
from medra.apps.template import AppError, AppTemplate, clean_text, date_of, title_of
from medra.apps.words import app_words, counted, number, short_date
from medra.harness.manifest import Effect
from medra.tools.registry import Invalid, Said, Told, ToolEntry, define


# The person sees the app as a card under the answer that opens it, so the words need not point to it.
CARD_SHOWN = " The person sees a card for it under your answer that opens it; do not tell them where to find it."


def apps_tools(book: AppBook, check: Callable[[str], list[str]] | None = None, known: set[str] | None = None) -> list[ToolEntry]:
    """The app tools. [check] reads a screen the model wrote with the library's reader (and its free-form parts);
    [known] are the tool names a part may declare."""
    settings = book.settings

    def shown_app(app_id: str) -> dict[str, Any]:
        """What a call made or changed, for the conversation's card (harness/cards.py): the app as the list has it now."""
        return {"app": book.row(app_id)}

    def catalogue() -> str:
        notes = [t for t in book.templates.values() if t.kind == "note" and t.listed]
        live = [t for t in book.templates.values() if t.kind == "live" and t.listed]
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

    def card(template: AppTemplate, params: dict[str, Any], given: dict[str, Any], lang: str, extra: list[str] | None = None) -> list[str]:
        """The question card's detail: the template and what the person named, as "Label: value" lines."""
        words = app_words(settings, lang)
        parts = [f"{words.template}: {template.name_in(lang)}"]
        for param in template.params:
            if not param.on_card or (param is not template.params[0] and param.name not in given):
                continue
            value = params[param.name]
            if value == "" or (param.hide_when is not None and value == param.hide_when):
                continue
            parts.append(f"{template.param_label(param.name, lang)}: {value_text(template, param.name, params, lang)}")
        return parts + (extra or [])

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

    def describe_make(args: dict[str, Any], language: str | None = None) -> Said:
        template, given, resolved, lang = to_make(args)
        words = app_words(settings, lang)
        return Said("app_make", {"name": title_of(template, resolved, lang)}, card(template, resolved, given, lang, [words.own_screen] if args.get("screen") else None), lang)

    def describe_offer(args: dict[str, Any], language: str | None = None) -> Said:
        template, _, resolved, lang = checked(args)
        return Said("app_offer", {"name": title_of(template, resolved, lang)}, [clean_text(args.get("why", ""), 300)], lang)

    def describe_starter(args: dict[str, Any], language: str | None = None) -> Said:
        try:
            template = book.template(str(args.get("template", "")))
        except AppError as error:
            raise Invalid(f"{error}.") from error
        return Said("app_starter", {"name": template.name_in(book.language(args.get("language") or language))})

    def own_screen(app_id: str, screen: Any, tools: Any) -> str:
        """Gives a made app the screen the model wrote for this person. Empty when it went in; otherwise what to correct."""
        if not isinstance(screen, str) or not screen.strip():
            return ""
        declared = [t for t in tools if isinstance(t, str)] if isinstance(tools, list) else []
        try:
            now = book.set_screen(app_id, screen, declared)
        except AppError as error:
            book.set_screen(app_id, None)
            return f" Its own screen was not kept ({error}); it has the template's. Call app_update with a corrected screen."
        faults = check(f"```openui-lang\n{now['program']}\n```") if check else []
        if known is not None:
            from medra.apps.sandbox import sandbox_faults

            from medra.tools.routines import every_ref
            from medra.wake.routines import RoutineBook

            others = {a for a in book.ids() if a != app_id}
            mine = set(every_ref(RoutineBook(settings)))
            reach = sandbox_faults("", settings.sandbox_max_chars, declared, settings.sandbox_max_domains, known, apps=others, max_reads=settings.app_reads_max, routines=mine, max_routines=settings.app_routines_max)
            faults += [f"tools: {f}" for f in reach if "characters" not in f and "empty" not in f]
        if faults:
            book.set_screen(app_id, None)
            return " Its own screen was not kept, because the reader found: " + "; ".join(faults[:8]) + ". It has the template's screen; call app_update with the screen corrected."
        return " It has the screen you wrote for this person."

    async def make(args: dict[str, Any]) -> str:
        try:
            template, given, _, lang = to_make(args)
            made = book.create(template.id, given, bool(args.get("widget", False)), lang, strict=True)
        except Invalid as error:
            return str(error)
        except AppError as error:
            return f"{error}. Nothing was made."
        screen_note = own_screen(made["id"], args.get("screen"), args.get("tools"))
        widget = " It has its widget: the phone offers to put it on the home screen from the app's page (Add widget to home)." if made.get("widget") else ""
        shown = shown_app(made["id"])
        if template.kind == "live":
            every = int(made["live"]["every_minutes"])
            return Told(
                f"Made the app {made['name']} (id {made['id']}) from the {template.name} template. It is in the person's list now. It keeps no note: "
                f"its screen is made when they open it and again every {every} minutes, so do not draw it yourself.{widget}{CARD_SHOWN}",
                facts=shown,
            )
        goal = "" if "goal" in given else " No goal was set, because the person named none; do not mention one."
        return Told(
            f"Made the app {made['name']} (id {made['id']}) from the {template.name} template. It is in the person's list now, and its data is in the note {made['note']}.{goal}{widget}{screen_note}{CARD_SHOWN}",
            facts=shown,
        )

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
        if not given and not args.get("screen"):
            raise Invalid("Name at least one param to change, or give a screen. Nothing was changed.")
        return app, template, given, resolved

    def describe_update(args: dict[str, Any], language: str | None = None) -> Said:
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
        if args.get("screen"):
            changes.append(words.own_screen)
        return Said("app_update", {"app": app.name}, changes, app.lang)

    async def update(args: dict[str, Any]) -> str:
        try:
            app, _, given, _ = target(args)
            changed = book.update(app.id, given, strict=True) if given else book.get(app.id)
        except Invalid as error:
            return str(error)
        except AppError as error:
            return f"{error}. Nothing was changed."
        note = own_screen(app.id, args.get("screen"), args.get("tools") if "tools" in args else app.tools)
        now = ", ".join(f"{k} is {changed['params'][k]}" for k in given)
        return Told(f"Changed the app {changed['name']} (id {app.id})" + (f": {now}" if now else "") + f". Its data stays as it was.{note}{CARD_SHOWN}", facts=shown_app(app.id))

    async def starter(args: dict[str, Any]) -> str:
        import json

        try:
            return json.dumps(book.starter(str(args.get("template", "")), args.get("language")), ensure_ascii=False)
        except AppError as error:
            return f"{error}."

    async def library_search(args: dict[str, Any]) -> str:
        import json

        from medra.library import build_index, search

        query = clean_text(args.get("query", ""), 200)
        found = search(build_index(book.templates), query)
        if not found:
            return "Nothing in the library fits that. Build it from the pieces, or from a template with app_starter."
        rows = [{"template": e.id, "name": e.name, "summary": e.summary, "unlocks": e.unlocks, "asks": [x.label for x in e.slots], "needs": e.needs, "how": "start it from the template" if e.source.startswith("template:") else "a piece of the home: the person adds it from the widget picker, there is no tool to place it"} for e in found]
        return json.dumps(rows, ensure_ascii=False)

    def describe_library(args: dict[str, Any], language: str | None = None) -> Said:
        return Said("library_search", {"query": clean_text(args.get("query", ""), 200)})

    return [
        define(
            "library_search",
            {"en": "Looking in the library", "es": "Mirando en la biblioteca"},
            "Look in the library of what Medra can already make (the app templates, described) before building something from nothing. "
            "Give a few words about what the person wants. Each result says what it gives, what the person chooses and what it asks for. "
            "If one fits, start from it with app_starter or app_make and say you did; if none fits, build it yourself. Reading it needs no permission.",
            {"query": {"type": "string", "maxLength": 200, "description": "A few words: what the app is for."}},
            Effect.READ,
            library_search,
            ["query"],
            describe=describe_library,
        ),
        define(
            "app_offer",
            {"en": "Offering an app", "es": "Proponiendo una app"},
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
            describe=describe_offer,
        ),
        define(
            "app_make",
            {"en": "Making an app", "es": "Creando una app"},
            "Make an app, because the person asked for an app or a widget of anything. Make it theirs, never a generic one: work out what makes "
            "this person's app special from what they said (their cups and their bottle, the phrases they want during a session, the days "
            "they run, the lifts they do) and put it in the params. Pick the template that fits: hydration for water, meditation for "
            "meditating or breathing, counter for a habit on some days, mood for how the day was, workout for sets in the gym, tracker for "
            "any other figure (weight, steps, pages), checklist for things to tick, countdown for days to a date, weather for the weather in "
            "a place, and live for anything read from somewhere else (prices, news, the next exams), with their words as its instruction. "
            "Ask only what matters: never ask for a weight, and a goal only if they said one. When the template's screen would not do what they asked "
            "(an animated background, phrases that appear, a chart of their own, a source on the internet), write the app's own screen: call "
            "app_starter first to see the template's screen, its free-form parts and its figures, then pass screen, an OpenUI program in "
            "the same language with the same placeholders, that keeps the native pieces for figures and lists and adds or changes a "
            "Sandbox part where the catalogue falls short. A part is crafted HTML, CSS and JS: motion on the one curve, Medra's colours as "
            "CSS variables, text that appears over time, sound made with WebAudio when ctx.sound allows it; it reads and logs through "
            "window.medra and reaches the internet only through the https hosts it declares as network:<host> in its tools and in this "
            "call's tools, each allowed by the person. Templates: " + catalogue(),
            {
                "template": template_schema,
                "params": params_schema,
                "widget": {
                    "type": "boolean",
                    "description": "Also make its home screen widget, when the person asks for a widget (\"ponme un widget de...\"). If they already have the app, this turns its widget on.",
                },
                "screen": {"type": "string", "maxLength": 200000, "description": "The app's own screen, only when the template's would not do what the person asked: a whole OpenUI program with the template's placeholders and its parts or new Sandbox parts."},
                "tools": {"type": "array", "items": {"type": "string", "maxLength": 300}, "maxItems": 16, "description": "The tools the screen's parts use beyond the app's own data: network:<host> for each https host they fetch."},
                "language": language_schema,
            },
            Effect.WRITE,
            make,
            ["template", "language"],
            describe=describe_make,
            refused=declined,
        ),
        define(
            "app_starter",
            {"en": "Reading a template", "es": "Leyendo una plantilla"},
            "The screen a template is made of, as written (an OpenUI program with {{param.x}}, {{data.x}}, {{text.x}} and {{part.x}} placeholders), "
            "the HTML of its free-form parts with their design briefs, and the names of the figures its data gives. Read it before writing "
            "an app's own screen, and keep its bar: crafted, specific, alive.",
            {"template": template_schema, "language": language_schema},
            Effect.READ,
            starter,
            ["template"],
            describe=describe_starter,
        ),
        define(
            "app_update",
            {"en": "Changing an app", "es": "Cambiando una app"},
            "Change an app the person already has, because they asked (\"cambia la meta a 10\", \"ponlo en kg\", \"que me ponga frases\"): only the params they name "
            "change, and its data stays. The params are the template's, listed in app_make. screen gives the app a screen of its own, as in app_make; an empty one takes it back to the template's.",
            {
                "app": {"type": "string", "maxLength": 80, "description": "The app's name or id, as the person calls it."},
                "params": {"type": "object", "description": "Only the params that change, by name. A goal of 0 removes it."},
                "screen": {"type": "string", "maxLength": 200000, "description": "The app's own screen, as in app_make."},
                "tools": {"type": "array", "items": {"type": "string", "maxLength": 300}, "maxItems": 16},
            },
            Effect.WRITE,
            update,
            ["app"],
            describe=describe_update,
        ),
    ]
