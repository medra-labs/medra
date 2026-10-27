"""The words of the app maker's roles, as the defaults of three settings (settings.py):

- `prompts.app_maker_texts`: what the planner's and the builder's tools answer the model, and the faults its checks name.
- `prompts.app_maker_tools`: what the model reads about each tool (its description) and each argument (`tool.argument`).
- `app_maker_titles`: the status line the person sees while each tool runs, by language.

A text with `{name}` gets that value filled in; `{{` and `}}` are a brace. medra.toml may change any one of them alone:
the rest keep these values (settings.py merges them). This module imports nothing, so settings.py can read it.
"""

from typing import Any

TEXTS: dict[str, str] = {
    # make_app, change_app and ask_planner (maker/agent.py)
    "doubt_no_planner": "There is no planner for this job: decide by the guide and say what you chose in your report.",
    "doubt_spent": "You have sent all the doubts you may ({doubts}). Decide by the plan and the guide, and say what you chose in your report.",
    "planner_silent": "The planner did not answer: decide by the plan and the guide.",
    "no_report": "The app maker wrote no report.",
    "job_make": "make an app",
    "job_change": "change an app",
    "kept": " and the app stays as it was",
    "not_approved": "the person did not approve a plan",
    "not_planned": "the planner did not finish a plan",
    "not_built": "Nothing was built{kept}: {why}. The planner's last words: {said}\nTell the person plainly in a sentence, and do not say the app exists.",
    "made_verb": "Made",
    "changed_verb": "Changed",
    "plan_built": "\nThe plan it built: {plan}",
    "made": (
        "{verb} the app {name} (id {id}). The app maker's report: {report}{approved}\n"
        "The person sees the app's card under your answer, which opens it: tell them in a sentence or two what it does, from the report, without pointing to the card."
    ),
    # the planner (maker/planner.py)
    "plan_new": "a new app",
    "plan_change": "a change to an app",
    "no_apps": "The person has no apps yet.",
    "app_row": "- {name} (id {id}, {template}): {description}",
    "no_planning": "There is no app being planned.",
    "plan_already": "The plan is already approved. Answer in words.",
    "planner_failed": "The planner failed on the server.",
    "history_person": "Person",
    "history_medra": "Medra",
    "history_screen": "[a screen]",
    "design_kind": "Kind",
    "design_feel": "Feel",
    "design_interaction": "Its interaction",
    "design_life": "Life",
    "design_structure": "Structure",
    # the builder's tools (maker/tools.py)
    "started": "Started {name} from the {template} template in your scratch copy. ",
    "check_faults": "Version {version} has {count} faults; fix each and check again:\n- ",
    "check_passed": "Version {version} passes every check (the reader, the parts' walls, the tools, the widget's plan, the design). Look at it with app_look before you deliver.",
    "check_notes": "\nWorth a look, it does not stop delivery:\n- ",
    "look_unchecked": "Version {version} was checked before any render, and it has {count} faults; nothing was rendered. Fix each, then look again:\n- ",
    "look_checked": "Version {version} passed every check first (the reader, the parts' walls, the tools, the widget's plan, the design).",
    "look_off": "rendering is turned off (app_maker_look)",
    "look_no_browser": "no headless browser was found on this server",
    "look_no_reader": "the reader is missing",
    "look_none": "No pictures were made: {why}. Judge the screen from the program and app_check alone, and say so in your report.\n{screen}",
    "look_rendered": "Rendered version {version} at {width} dp wide, {themes}. ",
    "look_and": " and ",
    "look_structure": "Its structure, top to bottom: {structure}",
    "look_empty": "nothing",
    "look_finds": "Pictures named with find: {found} of {count} found.",
    "look_full": "The screen is one full-screen part, run as itself in the real sandbox shell with your scratch data.",
    "look_pieces": "Catalogue pieces are drawn by a server-side approximation of the phone's pieces ({pieces})",
    "look_no_pieces": "none",
    "look_boxed": "; drawn only as labelled boxes: {pieces}",
    "look_parts": ". {parts} free-form part(s) ran as themselves in the real sandbox shell.",
    "look_render": "- {name} ({theme}) {size}: {issues}",
    "look_clean": "nothing past an edge, nothing clipped, no script errors",
    "look_missing_warn": "Pictures that found nothing (they do not stop delivery):\n- ",
    "look_blocks": "These stop delivery until they are fixed:\n- ",
    "look_theme_warn": "Worth a look, it does not stop delivery (fine if the app is meant to look the same in both):\n- ",
    "look_problems": "{count} things to look at.",
    "look_fine": "Nothing to fix was measured; still judge the pictures against the guide.",
    "look_follow": "\nThe pictures follow, in the order above.",
    "look_pictures": "The renders of app_look, in order: {renders}",
    "try_part": "part {n}",
    "try_ran": "Part {title!r} ran: {faults}; it called the bridge {count} time(s).",
    "try_clean": "no script errors",
    "try_bridge": "  through the bridge: {result}",
    "try_call": "  {op} {args}",
    "try_no_browser": "The parts were not run: no headless browser on this server.",
    "try_data": "The scratch data now: {data}",
    "apply_values": "add: values must be an object with the entry's fields",
    "apply_actions": "{action}: the actions are add, undo, params and reminder",
    "apply_refused": "{action}: refused, {error}",
    "apply_done": "{action}: done",
    "delivered": "Delivered: {name} (id {id}) is in the person's apps now. Write your report.",
    # what a render measured, in words (maker/tools.py: said, measured, ignored_theme)
    "part": "part",
    "said_sideways": "the page scrolls sideways",
    "said_wide": "past the edge: {what}",
    "said_clipped": "clipped: {what}",
    "said_script": "script: {what}",
    "said_part_fault": "part {title!r}: {what}",
    "said_part_wide": "part {title!r} past its edge: {what}",
    "said_part_clipped": "part {title!r} clipped: {what}",
    "said_part_cut": "part {title!r} {what}",
    "said_faint": "part {title!r} hard to read: {what}",
    "said_no_picture": "part {title!r} shows no picture: {what}",
    "said_nothing": "part {title!r} shows nothing",
    "said_widget_cut": "does not fit: {what}",
    "said_widget_empty": "shows nothing beyond a label",
    "cut_text": "has text cut",
    "cut_overlap": "has text drawn over other text",
    "cut_more": " (and {more} more like it)",
    "fault_sideways": "{name} ({theme}) scrolls sideways at {width} dp",
    "fault_widget_cut": "{name} ({theme}): {what}. Make it fit this size: shorter words, a smaller size for this width or height, or leave the line out at this size",
    "fault_widget_empty": "{name} ({theme}) shows nothing beyond a label: give it its figure, words or picture, or start from a base template (skill_read app-maker references/widgets.md)",
    "fault_script": "part {title!r} ({theme}): {what}",
    "fault_faint": "part {title!r} ({theme}) has text too faint to read: {what}",
    "fault_cut": "part {title!r} ({theme}) {what}. Give the part the height its content needs (its last argument), or lay it out to fit",
    "fault_picture": "part {title!r} shows no picture where one should be: {what}. Name what it shows in data-find (or medra.image) so a picture is found, or take the slot out",
    "fault_theme": (
        "part {title!r} in {name} looks the same in light and dark, so it ignores the theme: "
        "draw ink and surfaces with Medra's CSS variables (--fg, --surface, --ground...) and keep fixed colours for data only"
    ),
    # the design checks (maker/design.py)
    "generic_skeleton": (
        "design: the screen is the generic skeleton ({mine}, {share} like {closest}). "
        "Design it from the plan's design idea: make its main experience the one interaction the plan names, as a part of its own if no piece draws it, and keep pieces for the standard bits"
    ),
    "generic_app": "design: the screen has the same structure as the person's app {name} ({share} alike). Give this app a design of its own",
    "picture_empty_find": "pictures: part {name} has an <img> with an empty data-find; name what it shows (\"Kakashi Hatake anime\")",
    "picture_none": "pictures: part {name} has an <img> with no picture; give it data-find=\"what it shows\" and the bridge fills it, or take the slot out",
    "picture_bad_source": "pictures: part {name} has an <img> whose source is {src!r}; give it data-find or take the slot out",
    "picture_stand_in": "pictures: part {name} uses stand-in pictures from {host}; use data-find with what each picture shows",
    "find_none": (
        "pictures: {piece} {title!r} names find {find!r}, which finds no picture, so it would show an empty square; "
        "name the thing more plainly (its full name and what it is), or drop the picture"
    ),
    # the icon check (medra/icons.py)
    "icon_meaning": "icons: {piece} {text!r} shows the icon {icon}, which contradicts what its words say ({meanings}); {fix}",
    "icon_use": "use {icons}",
    "icon_drop": "leave the icon out, since the set has none for it",
    "app_icon_meaning": "icons: the app's own icon {icon} does not say what the app is about ({about}: {meanings}); {why}. {fix}",
    "app_icon_other": "it is the icon of {meanings}",
    "app_icon_template": "it is still its template's icon",
    "app_icon_search": "find one with app_icon search and set it with app_icon icon",
    # the scratch copy (maker/workspace.py)
    "only_change": "this job changes an app that exists; it cannot start a new one",
    "template_misfit": (
        "the {template} template is a base for {fits} apps, and this app is a {kind} app. "
        "Start it from one made for it ({bases}): canvas is a blank start for a design of its own. Nothing was started"
    ),
    "template_own_kind": "its own kind",
    "not_started": "{error}. Nothing was started",
    "no_app": "there is no app yet: start it with app_new first",
    "no_part": "there is no part called {name}; the parts are: {parts}",
    "no_parts": "none",
    "part_name": "a part needs a name of letters, digits and _, used in the screen as {{{{part.<name>}}}}",
    "write_target": "target is screen, part or widget",
    "written": "Written ({chars} characters). Version {version}; check it again before you deliver.",
    "nothing_to_patch": "there is no {target}{called} to patch",
    "patch_called": " called {name}",
    "patch_count": "the text to find appears {count} times in the {target}; it must appear exactly once. Give more of the text around it",
    "not_changed": "{error}. Nothing was changed",
    "params_changed": "Changed. ",
    "icon_found": "Icons for \"{query}\" (name: tags): {found}. Set the one that says what this app is about with app_icon icon.",
    "icon_none": "No icon fits \"{query}\". Search again in other English words: a thing, an action or a feeling.",
    "icon_set": "Its icon is {icon} now, and it is kept when you deliver. ",
    "icon_ask": "Give search (English words for what the app is about) or icon (one name a search gave).",
    "tools_set": "The parts may use: {tools}.",
    "tools_none": "only the app own data",
    "missing_part": "the screen uses {parts}, which has no part",
    "cannot_show": "the app cannot be shown: {error}",
    "screen_not_shown": "screen: the app does not show the screen you wrote",
    "no_reader": "the library's reader is not available on this server (Node or its bundle is missing), so the screen cannot be checked",
    "reader_no_screen": "the reader gave no answer for the screen",
    "reader_no_widget": "the reader gave no answer for the widget",
    "canvas_empty": "design: the canvas template has no screen of its own; write the app's screen from the plan's design idea",
    "ready_no_app": "there is no app yet",
    "ready_unchecked": "the current version has not passed app_check; run it and fix every fault",
    "ready_unseen": "you have not looked at the current version; run app_look and read what it shows",
    "ready_look": "the last look found what has to be fixed first: {faults}",
    "not_delivered": "not delivered: {why}",
    "widget_empty": "widget: it shows nothing beyond a label; give it a figure, words, a picture or a part (references/widgets.md has a base template for each size)",
    "widget_figure": "widget: the figure \"{figure}\" does not fit the small size at {size}; a figure is a number with its unit, so give it a shorter form, or put words in a Text or a part",
    "widget_long": "widget: \"{text}\" is too long for two lines of the small size; say it in fewer words",
}

TOOLS: dict[str, str] = {
    "make_app": (
        "Make a new app or widget of anything the person asks for. Call it straight away with their request, and do not ask them anything first: "
        "a planner works out what they want. It reads their notes, their apps and this conversation, asks them only what is theirs to decide "
        "(never what it can find out, what has one sensible answer, or whether to continue) and shows them the plan when it asked or decided something big. "
        "Then a builder makes it, checks it, looks at it and delivers it. It returns the finished app or why there is none."
    ),
    "make_app.request": (
        "What the person asked, in full and in their words, with every detail they gave: what it is for, their own figures, phrases, sources and look, "
        "and what its widget shows at each size when they said it (\"en pequeño solo la frase\"). "
        "The planner and the builder see only this and what Medra already knows."
    ),
    "make_app.language": "The person's language as a code, such as es.",
    "change_app": (
        "Build something new into one of the person's apps: a section, a chart, a way to use it, a look its settings cannot give. "
        "A setting (a param such as the goal or the reminder, its name, icon, colour, or whether it has a widget) is not built: app_data set changes it in a second. "
        "What its widget shows, and at which size (\"en pequeño solo la frase\"), is built: pass it word for word. "
        "Call it straight away with their request. "
        "The planner rarely asks about a small change; one that turns the app into something else is planned like a new app. "
        "The builder works on a copy and saves it once it is checked. It returns the changed app or why it could not."
    ),
    "change_app.app": "The app's name or id.",
    "ask_planner": (
        "Send a doubt about the approved plan back to the planner, when settling it would change the app (what it shows, what it keeps, how it is used). "
        "The planner decides it, or asks the person when it is theirs to decide. Not for what the guide or the plan already answers."
    ),
    "apps_list": "List the person's apps: name, id, kind and what it is for.",
    "plan_write": (
        "Write the plan the builder will build, once you know what the person wants. Short plain lines in the person's language: what the app is for, "
        "what it shows, what it keeps, and its key choices; and `design`, your idea of how this app should feel and come alive. `assumed` lists only the big choices you made on your own that the person did not say "
        "and that shape the app (empty when there were none). Medra decides whether the person sees the plan first; the answer says what happens next."
    ),
    "plan_write.name": "The app's name, in the person's language: short, one to three words and at most {short} characters, so it fits the drawer and the header. Longer only when the person gave the name.",
    "plan_write.subject": "What the app is about in 2 to 5 words, in the person's language, such as \"Seguir episodios de Naruto\".",
    "plan_write.language": "The person's language as a code, such as es.",
    "plan_write.design": (
        "Your design idea for this one app, from its content and the person's answers, not from a fixed list. Plain description for the builder, "
        "never titles, slogans or lines for the screen."
    ),
    "plan_write.design.kind": "What kind of app it is: ",
    "plan_write.design.feel": "What it should feel like, and the look its subject asks for (a Naruto app can feel like Naruto, as long as it stays readable).",
    "plan_write.design.interaction": "The one interaction that makes it this app: swipe through cards, hold a big ring, scrub a timeline, flip a card to answer.",
    "plan_write.design.life": "How it moves and changes as it is used: what enters, what answers a touch, the small moment when something is done, the states it goes through.",
    "plan_write.design.structure": "The structure its content asks for: a gallery of characters with their pictures, a shelf of covers, one card at a time, a timeline.",
    "app_new": "Start the new app from a template, in your scratch copy. Templates: ",
    "app_read": "Read the app: what=app (its template, params, placeholders it can use, its screen with {{part.x}} for each free-form part, its widget), screen, part (with name), widget or data (its figures and latest entries).",
    "app_write": "Write a whole file: target screen (an OpenUI program, root = Reply([...]), with {{data.x}}, {{param.x}}, {{text.x}} placeholders and {{part.<name>}} for the HTML of a Sandbox), part (the HTML, CSS and JS of the part called name) or widget (its OpenUI program).",
    "app_patch": "Change part of a file by find and replace: find must appear exactly once in the target.",
    "app_params": (
        "Change the app's params by the template's names (a goal, a unit, its cups), turn its widget on or off, and declare "
        "fields its entries keep beyond the template's ({\"name\": \"rounds\", \"kind\": \"number\"}; kinds date, number, text, check, time)."
    ),
    "app_icon": (
        "The app's icon, chosen by meaning from the whole Lucide set: search gives the icons whose names and tags fit English words "
        "(\"water glass\", \"boxing glove\"); icon sets one by its name. Give each app the icon of what it is about, never a generic one such as sparkles."
    ),
    "app_tools": (
        "Set the tools the app's parts use beyond its own data: network:<host> for each https host they fetch (network:<host>:<port> for one of the person's own hosts on another port, such as network:homeassistant.local:8123), and app:<id> for each of the person's "
        "other apps whose data they read, when the plan says the app uses it (a part reads it with medra.tools.call(\"app_data\", {app: \"<id>\", action: \"read\"})), "
        "and app:<id>:write only when the plan says the app adds to that other app (a meals app that logs a glass in Agua: action \"add\"), "
        "and cap:<id> for each thing the phone can do that the job lists as on and a part uses (cap:ocr for medra.ocr), "
        "network:<host>:write for a host a part changes something on with medra.send, and routine:<agent>/<id> for each of the person's "
        "routines the job lists that a part runs (medra.routines.run) or reads (medra.routines.runs). The person allows "
        "each one on the phone, reading and writing apart; until they do, the part gets nothing, so it must look right without it."
    ),
    "app_check": "Check the current version: the library's reader on the screen and the widget, the walls on each part, the tools, and whether the widget's plan fits.",
    "app_look": "Check the current version first when it is not checked yet (as app_check does; with a fault nothing is rendered), then render it to pictures, {themes}, the screen at {width} dp and each widget size, and say what was measured on them: what reaches past the edge, what is clipped, text cut by a part's height or drawn over other text, script errors, text that is hard to read.",
    "app_try": "Use the app with sample data, on the scratch copy only: calls are app_data calls as a part makes them ({action: add, values: {...}}, undo, params, reminder); taps are CSS selectors clicked in each free-form part, in order, after it starts. Gives the faults and what each part sent through the bridge.",
    "app_deliver": "Save the app into the person's apps. Refused unless the current version passed app_check and you looked at it with app_look.",
}

TITLES: dict[str, dict[str, str]] = {
    "make_app": {"en": "Making an app", "es": "Haciendo una app"},
    "change_app": {"en": "Changing an app", "es": "Cambiando una app"},
    "ask_planner": {"en": "Asking the planner", "es": "Consultando al planificador"},
    "apps_list": {"en": "Looking at your apps", "es": "Mirando tus apps"},
    "plan_write": {"en": "Writing the plan", "es": "Escribiendo el plan"},
    "app_new": {"en": "Starting the app", "es": "Empezando la app"},
    "app_read": {"en": "Reading the app as it is", "es": "Leyendo la app tal como está"},
    "app_write": {"en": "Writing the screen and its parts", "es": "Escribiendo la pantalla y sus partes"},
    "app_patch": {"en": "Touching up the app", "es": "Retocando la app"},
    "app_params": {"en": "Setting up what it keeps", "es": "Ajustando lo que guarda"},
    "app_icon": {"en": "Choosing its icon", "es": "Eligiendo su icono"},
    "app_tools": {"en": "Choosing what the app reaches", "es": "Eligiendo a qué llega la app"},
    "app_check": {"en": "Checking that it works", "es": "Comprobando que funciona"},
    "app_look": {"en": "Checking it and looking at how it shows", "es": "Comprobándola y mirando cómo se ve"},
    "app_try": {"en": "Trying it with sample data", "es": "Probándola con datos de ejemplo"},
    "app_deliver": {"en": "Saving it in your apps", "es": "Guardándola en tus apps"},
}


def default_texts() -> dict[str, str]:
    return dict(TEXTS)


def default_tools() -> dict[str, str]:
    return dict(TOOLS)


def default_titles() -> dict[str, dict[str, str]]:
    return {k: dict(v) for k, v in TITLES.items()}


def say(words: dict[str, str] | None, key: str, **values: Any) -> str:
    """The text [key] of [words] (prompts.app_maker_texts; its defaults without them), with [values] filled in."""
    return (words if words is not None else TEXTS)[key].format(**values)
