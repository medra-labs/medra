"""Three tools for an app's history and copies: list its versions, go back to one, and make a copy of it.

A version is the app's look and manifest after a build or a change (apps/versions.py), never its data, so going back
keeps every entry. Going back is itself a version, so the person can undo it the same way. Rolling back changes the
app itself, so its permission is decided like change_app's (apps/reach.py, AppAction.REBUILD): the agent's own grants.
A copy that takes the records along reads the app's data, so it needs the agent's level to read there too.
"""

import json
from typing import Any

from medra.apps.book import AppBook
from medra.apps.reach import AppAction, app_permission
from medra.apps.template import AppError, clean_text
from medra.harness.manifest import Effect, Permission
from medra.tools.registry import Invalid, Said, Told, ToolEntry, define

TITLES = {
    "app_versions": {"en": "Looking at the app's versions", "es": "Mirando las versiones de la app"},
    "app_rollback": {"en": "Taking the app back to a version", "es": "Volviendo a una versión de la app"},
    "app_copy": {"en": "Copying an app", "es": "Copiando una app"},
}

APP = {"type": "string", "maxLength": 80, "description": "The app's name or id."}


def app_history_tools(book: AppBook) -> list[ToolEntry]:
    settings = book.settings

    def target(args: dict[str, Any]):
        try:
            return book.match(clean_text(args.get("app", ""), 80))
        except AppError as error:
            raise Invalid(f"{error}. Nothing was changed; call it again with one of those.") from error

    def matched(args: dict[str, Any]) -> str | None:
        try:
            return book.match(clean_text(args.get("app", ""), 80)).id
        except AppError:
            return None

    def rebuild(caller: Any, args: dict[str, Any]) -> Permission | None:
        """Like change_app: the one rule for the app itself, which leaves it to the agent's own grants."""
        found = matched(args)
        return None if found is None else app_permission(caller, found, AppAction.REBUILD)

    def reading(caller: Any, args: dict[str, Any]) -> Permission | None:
        """Listing the versions reads the app: the agent's level there decides."""
        found = matched(args)
        return None if found is None else app_permission(caller, found, AppAction.READ)

    def copying(caller: Any, args: dict[str, Any]) -> Permission | None:
        """A copy is a new app, decided like make_app by the agent's own grants; one that takes the records reads the
        app's data, so it asks when the agent may not read there."""
        found = matched(args)
        if found is None:
            return None
        if takes_data(args) and app_permission(caller, found, AppAction.READ) in (Permission.ASK, Permission.DENY):
            return app_permission(caller, found, AppAction.READ)
        return app_permission(caller, found, AppAction.REBUILD)

    def takes_data(args: dict[str, Any]) -> bool:
        given = args.get("data")
        return settings.app_copy_data if given is None else bool(given)

    async def versions(args: dict[str, Any]) -> str:
        try:
            app = target(args)
            rows = book.versions_of(app.id)
        except Invalid as error:
            return str(error)
        except AppError as error:
            return f"{error}."
        if not rows:
            return f"{app.name} has no versions kept yet: its history starts with its next change."
        return json.dumps({"app": app.id, "name": app.name, "versions": rows}, ensure_ascii=False)

    def describe_versions(args: dict[str, Any], language: str | None = None) -> Said:
        app = target(args)
        return Said("app_versions", {"app": app.name}, [], app.lang)

    def wanted(args: dict[str, Any]) -> int:
        try:
            return int(args.get("version"))
        except (TypeError, ValueError):
            raise Invalid("version must be the number of one of the app's versions, from app_versions. Nothing was changed.") from None

    def describe_rollback(args: dict[str, Any], language: str | None = None) -> Said:
        app = target(args)
        n = wanted(args)
        found = next((v for v in book.versions_of(app.id) if v["n"] == n), None)
        if found is None:
            raise Invalid(f"{app.name} has no version {n}; call app_versions to see the ones it has. Nothing was changed.")
        return Said("app_rollback", {"app": app.name, "n": n}, [found["summary"]] if found["summary"] else [], app.lang)

    async def rollback(args: dict[str, Any]) -> str:
        try:
            app = target(args)
            n = wanted(args)
            shown = book.restore(app.id, n)
        except Invalid as error:
            return str(error)
        except AppError as error:
            return f"{error}. Nothing was changed."
        return Told(
            f"{shown['name']} is back to how version {n} looked, and the app shows it now. Its data stays as it was: every entry is still there. "
            "Going back is a version of its own, so it can be undone the same way. The person sees the app's card under your answer; say it in a short sentence.",
            facts={"app": book.row(app.id)},
        )

    def describe_copy(args: dict[str, Any], language: str | None = None) -> Said:
        app = target(args)
        lang = book.language(args.get("language")) if args.get("language") else app.lang
        name = book.copy_name(app.name, lang)
        key = "app_copy.data" if takes_data(args) else "app_copy"
        return Said(key, {"app": app.name, "name": name}, [], lang)

    async def copy(args: dict[str, Any]) -> str:
        try:
            app = target(args)
            made = book.duplicate(app.id, args.get("data"), args.get("language"))
        except Invalid as error:
            return str(error)
        except AppError as error:
            return f"{error}. Nothing was made."
        data = "with every record of the original" if takes_data(args) else "empty, as a new app of its kind starts"
        return Told(
            f"Made {made['name']} (id {made['id']}), a copy of {app.name} {data}. Its permissions start unanswered: the phone asks again the first time it needs one. "
            "The person sees the app's card under your answer; say it in a short sentence.",
            facts={"app": book.row(made["id"])},
        )

    return [
        define(
            "app_versions",
            TITLES["app_versions"],
            "List the versions of one of the person's apps, newest first: when each was made, by whom (the app maker, the person or an agent) and what changed. "
            "A version keeps the app's look and settings, never its data. Use it before app_rollback, to find the version the person means.",
            {"app": APP},
            Effect.READ,
            versions,
            ["app"],
            describe=describe_versions,
            owner=reading,
        ),
        define(
            "app_rollback",
            TITLES["app_rollback"],
            "Take one of the person's apps back to how an earlier version looked, because they asked (\"déjala como estaba\", \"deshaz el último cambio\"). "
            "Its data stays: every entry made since is kept. Going back is a new version, so it can be undone with this tool again. "
            "version is the number app_versions gives.",
            {"app": APP, "version": {"type": "integer", "minimum": 1}},
            Effect.WRITE,
            rollback,
            ["app", "version"],
            describe=describe_rollback,
            owner=rebuild,
        ),
        define(
            "app_copy",
            TITLES["app_copy"],
            "Make a copy of one of the person's apps, because they asked: the same look, settings and tools, a new id, and a copy's name in their language "
            "(\"Agua (copia)\"). data true takes its records along; leave it out unless they said so, and the copy "
            + ("takes them." if settings.app_copy_data else "starts empty."),
            {"app": APP, "data": {"type": "boolean"}, "language": {"type": "string", "maxLength": 8, "description": "The person's language, as a code such as es, for the copy's name."}},
            Effect.WRITE,
            copy,
            ["app"],
            describe=describe_copy,
            owner=copying,
        ),
    ]
