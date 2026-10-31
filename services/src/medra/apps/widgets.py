"""Widgets as pieces of their own (docs/DECISIONS.md, "A widget does not need an app, and an app does not need a widget"
and "Nothing on the home is fixed: every piece is a widget").

A widget is its program (free HTML in a part, like an app's screen), its data and who writes it. Inside, every widget
belongs to an app, so the maker, the size checks, versions and the drawing stay one: a widget with no app of its own is
an app with no full screen that the list of apps leaves out (`Instance.standalone`). An app has its first widget (the
fields it always had: `widget`, `widget_screen`, with its look in `Instance.look`) and any number more
(`Instance.widgets`).

`tap_of` is the one rule for what a tap on any widget does, and `shown_widgets` the one list every reader goes through
(the app's page, `GET /widgets`, the home's defaults). tests/test_widgets.py walks both over every kind.
"""

import re
from typing import Any, Literal

from pydantic import BaseModel, ConfigDict, Field

Tap = Literal["app", "nothing", "chat", "said"]
TAPS: tuple[str, ...] = ("app", "nothing", "chat", "said")
MAIN = "main"
WIDGET_ID = re.compile(r"^[a-z0-9][a-z0-9-]{0,39}$")


class WidgetLook(BaseModel):
    """How a widget sits on the home: its name, the size it is placed at, whether it has a background (a text over the
    wallpaper has none), and what a tap does (None: `tap_of` decides from whether there is an app to open)."""

    model_config = ConfigDict(extra="forbid")

    name: str = Field(default="", max_length=60)
    columns: int = Field(default=4, ge=1, le=8)
    rows: int = Field(default=2, ge=1, le=8)
    background: bool = True
    tap: Tap | None = None
    said: str = Field(default="", max_length=200, description="For tap `said`: the person's own words for what a tap does.")


class ExtraWidget(WidgetLook):
    """An app's widget after its first: its own id and program."""

    id: str = Field(pattern=WIDGET_ID.pattern)
    program: str = Field(min_length=1)


def tap_of(standalone: bool, look: WidgetLook) -> dict[str, str]:
    """What a tap on a widget does, for every kind of widget: open its app (the default when it has one), nothing (the
    default for a widget with no app, and what `app` becomes there, since there is no screen to open), open the chat over
    the screen to change it by talking, or the person's own words (`said`; with none, the chat)."""
    tap = look.tap or ("nothing" if standalone else "app")
    if tap == "app" and standalone:
        tap = "nothing"
    if tap == "said" and not look.said.strip():
        tap = "chat"
    return {"kind": tap, **({"said": look.said.strip()} if tap == "said" else {})}


def styled(program: str | None, background: bool) -> str | None:
    """[program] with `{widget_style}` written in for one widget: `sky` when it has a background (the person chose it for
    that widget), `bare` when it has none. A program that draws both looks (the weather's) keeps it in a screen
    variable (`$style = "{widget_style}"`), which its part reads as `vars.style`, so changing it never makes the part again."""
    return program.replace("{widget_style}", "sky" if background else "bare") if program else program


def row(app: dict[str, Any], widget_id: str, look: WidgetLook, program: str | None, written: bool, standalone: bool) -> dict[str, Any]:
    """One widget as the phone draws it: every kind of widget goes through here, so each gets its own style."""
    program = styled(program, look.background)
    return {
        "id": widget_id,
        "key": f"{app['id']}/{widget_id}",
        "app": app["id"],
        "app_name": app["name"],
        "standalone": standalone,
        "name": look.name or app["name"],
        "program": program,
        "written": written,
        "columns": look.columns,
        "rows": look.rows,
        "background": look.background,
        "tap": tap_of(standalone, look),
    }
