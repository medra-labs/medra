"""How a change to one of the person's apps is made: set at once, or built.

A change that is only a setting (a param such as the goal, the unit or the reminder; the name; the icon; the widget on
or off; the app's colour) is applied straight away through `app_data` (action `set`), checked against the app's
template, and read back, in a second or two. Anything else (a new section, a new chart, a different interaction, a
screen of its own) is built by the app maker through `change_app`, with the planner and its plan card.

`route` is the one place that decides it, for every kind of change and every way in: Medra in a chat, Medra opened
from inside an app (apps/context.py), another agent, or an app's own part through `window.medra`. `settle` applies a
change the route says is a setting, through `AppBook.change`, which refuses anything the person would not see.
"""

from dataclasses import dataclass
from enum import StrEnum
from typing import Any

from medra.apps.book import AppBook, paints
from medra.apps.template import AppError


class Kind(StrEnum):
    PARAM = "param"  # one of its template's params: the goal, the unit, the cups, the reminder's switch and times
    NAME = "name"
    ICON = "icon"
    WIDGET = "widget"
    COLOR = "color"
    OTHER = "other"  # anything that is not one of its settings: a section, a chart, an interaction, a screen


class Way(StrEnum):
    SET = "set"  # applied at once by app_data
    BUILD = "build"  # built by the app maker through change_app


# The app's own settings, besides its template's params. A key here wins over a param of the same name.
OWN = {"name": Kind.NAME, "icon": Kind.ICON, "widget": Kind.WIDGET, "color": Kind.COLOR}

# How each kind of change is made. Every kind is here, and the test runs every one.
WAYS: dict[Kind, Way] = {
    Kind.PARAM: Way.SET,
    Kind.NAME: Way.SET,
    Kind.ICON: Way.SET,
    Kind.WIDGET: Way.SET,
    Kind.COLOR: Way.SET,
    Kind.OTHER: Way.BUILD,
}


@dataclass(frozen=True)
class Route:
    way: Way
    why: str = ""  # for a build: what the settings cannot do, in words the model passes on


def kind_of(book: AppBook, app_id: str, key: str) -> Kind:
    if key in OWN:
        return OWN[key]
    template = book.template(book.instance(app_id).template)
    return Kind.PARAM if any(p.name == key for p in template.params) else Kind.OTHER


def route(book: AppBook, app_id: str, change: dict[str, Any]) -> Route:
    """How [change] to the app is made: SET when every key is one of its settings and the person will see it, BUILD with
    why otherwise. A colour is a setting only for an app whose screen draws in its own colour; another needs it built."""
    if not change:
        raise AppError("name at least one setting to change")
    for key in change:
        kind = kind_of(book, app_id, key)
        if WAYS[kind] is Way.BUILD:
            return Route(Way.BUILD, f"{key} is not one of its settings")
        if kind is Kind.COLOR and not paints(book.get(app_id)):
            return Route(Way.BUILD, "its screen draws nothing in its own colour, so a new colour has to be built into it")
    return Route(Way.SET)


class NeedsBuild(AppError):
    """The change is not a setting: it goes to change_app."""


def settle(book: AppBook, app_id: str, change: dict[str, Any]) -> dict[str, Any]:
    """Applies [change] when it is a setting and gives back the app as the person now sees it. Raises NeedsBuild when it
    has to be built, and AppError for a value the app cannot take; either way nothing was changed."""
    found = route(book, app_id, change)
    if found.way is Way.BUILD:
        raise NeedsBuild(found.why)
    params = {k: v for k, v in change.items() if k not in OWN}
    widget = change.get("widget")
    return book.change(
        app_id,
        params or None,
        name=change.get("name"),
        icon=change.get("icon"),
        widget=None if widget is None else widget is True or str(widget).lower() in ("true", "on", "yes", "1"),
        color=change.get("color"),
        strict=True,
    )
