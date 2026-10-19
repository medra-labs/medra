"""An app's own agent: the one behind "Ask this app", which talks about that app and acts on it only.

It is made from the app each time it answers, so it always knows the app as it is now: its instructions are a few
lines built from the app's name, what its template is, the fields of its entries and its params
(`app_agent_instructions`), with no extra model call. Its one tool is app_data bound to the app (`bound_app_data`),
which takes no app to name, so it cannot reach another app's data. It is part of the app, as the app's own screen is,
so it reads and writes the app's data without asking, and it may not reach outside (no network, no other tools).

It uses the model of `app_agent_from` (the general agent, as the person has it) unless `app_agent_model` names
another. Its conversations are stored and titled like any other; the app remembers its latest one.
"""

from medra.apps.book import AppBook
from medra.harness.manifest import AgentManifest, Autonomy, Permission
from medra.tools.app_data import NAME, bound_app_data
from medra.tools.registry import ToolEntry, in_language


def instructions(book: AppBook, app_id: str) -> str:
    """What the app's agent is told about its app, from the app as it is now."""
    app = book.instance(app_id)
    template = book.template(app.template)
    fields = ", ".join(f"{f.name} ({f.kind}{', optional' if f.optional else ''})" for f in book.fields_of(app, template)) or "-"
    params = ", ".join(f"{k} = {v}" for k, v in app.params.items() if v not in ("", None)) or "-"
    return book.settings.app_agent_instructions.format(name=app.name, description=template.description, fields=fields, params=params)


def app_agent(book: AppBook, app_id: str, base: AgentManifest | None, language: str | None = None) -> AgentManifest:
    """The app's own agent as a manifest the turn loop runs: the app's name and icon, its instructions, and app_data only."""
    s = book.settings
    app = book.instance(app_id)
    model = s.app_agent_model or (base.model if base is not None else "default")
    role = (in_language(s.app_agent_role, language) or "{name}").format(name=app.name)
    return AgentManifest(
        id=f"app-{app.id}",
        name=app.name,
        icon=app.icon,
        role=role,
        description=role,
        instructions=instructions(book, app_id),
        model=model,
        tools=[NAME],
        autonomy=Autonomy(read=Permission.ALLOW, write=Permission.ALLOW, external=Permission.DENY),
    )


def app_agent_tools(book: AppBook, app_id: str) -> dict[str, ToolEntry]:
    """The only tools an app's own agent has: its app's data."""
    return {NAME: bound_app_data(book, app_id)}

