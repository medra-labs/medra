"""What an empty conversation offers to ask (docs/DECISIONS.md, "Examples in an empty conversation").

The examples are built from what the person has, so they are things Medra can do for them now: one about each of their
apps (up to `examples.most_apps`), one about each service they connected (`most_connections`), one that hands something to
another of their agents (`most_agents`), then the general ones of the settings, up to `examples.shown`. Every text is a
setting kept by language.
"""

from typing import Any

from fastapi import Depends, FastAPI

from medra.harness.loop import in_language
from medra.settings import Settings
from medra.tools.registry import language_code


def examples(settings: Settings, agent: str, agents: list[dict[str, Any]], apps: list[dict[str, Any]], connections: list[dict[str, Any]], language: str | None) -> list[dict[str, str]]:
    """Up to `examples.shown` requests for a conversation with [agent], each {text, icon, kind}, those about what the person
    has first. [agents], [apps] and [connections] are the rows GET /agents, GET /apps and GET /connectors return."""
    words = settings.examples
    if not words.enabled or words.shown == 0:
        return []
    code = language_code(language) or "en"
    out: list[dict[str, str]] = []

    def add(text: str, icon: str, kind: str) -> None:
        if text and all(e["text"] != text for e in out):
            out.append({"text": text, "icon": icon or "sparkles", "kind": kind})

    for app in [a for a in apps if a.get("state", "active") == "active" and a.get("name")][: words.most_apps]:
        add(in_language(words.app, code).format(app=app["name"]), str(app.get("icon") or "layout-grid"), "app")
    for c in [c for c in connections if c.get("state") == "connected" and c.get("enabled", True)][: words.most_connections]:
        add(in_language(words.connection, code).format(connection=c.get("title") or c["name"]), "plug", "connection")
    others = [a for a in agents if a.get("hired") and a.get("id") != agent and a.get("state") != "paused" and a.get("role")]
    for a in others[: words.most_agents]:
        role = str(a["role"]).strip().rstrip(".")
        add(in_language(words.agent, code).format(agent=a["name"], role=role[:1].lower() + role[1:]), str(a.get("icon") or "bot"), "agent")
    for example in words.general:
        add(in_language(example.text, code), example.icon, "general")
    return out[: words.shown]


def add_example_routes(app: FastAPI, settings: Settings, book: Any, apps: Any, connectors: Any, authorize: Any) -> None:
    @app.get("/examples", dependencies=[Depends(authorize)])
    async def list_examples(agent: str = "general", lang: str | None = None) -> dict[str, list[dict[str, str]]]:
        """A few requests an empty conversation with [agent] offers to send, in the language the phone asks in."""
        try:
            apps_rows = apps.listing() if settings.apps_enabled else []
        except Exception:  # the apps' folder may not be readable; the examples still come
            apps_rows = []
        return {"examples": examples(settings, agent, book.listing(lang), apps_rows, connectors.listing(), lang)}
