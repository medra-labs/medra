"""The Despertador's widgets (apps/parts/alarm-clock-widget.html, apps/alarm.py widget_of) drawn as the phone draws them, at
every size the app maker checks (2 by 1, 4 by 1, 2 by 2, 4 by 2 and larger), light and dark: nothing cut, nothing over
anything else, and something beyond a label, for an alarm the agent set, one still to be decided, and none on."""

from typing import Any

import pytest

from medra.apps.book import AppBook
from medra.check import library_reader
from medra.maker.render import Renderer
from medra.settings import Settings

from tests.test_app_design import FakePictures
from tests.test_maker_widgets import SIZES, THEMES

needs_reader = pytest.mark.skipif(library_reader(Settings()) is None, reason="the library's reader needs Node and its bundle")

ACTIONS = [
    {"id": "l", "kind": "ha_script", "label": "Amanecer en la bombilla"},
    {"id": "t", "kind": "tv_page", "label": "Tele"},
    {"id": "ring", "kind": "ring", "label": "El móvil suena"},
]


def listing(state: str) -> dict[str, Any]:
    if state == "none":
        return {"alarms": [], "night": {"next_alarm": None, "now_epoch": 1000}}
    nxt = {"for": "2026-10-30", "time": "07:00", "by": "agent", "why": "15 min más tarde: el miércoles dormiste poco.", "ring_at_epoch": 1000 + 512 * 60,
           "starts": [{"action": "l", "at": "06:40"}, {"action": "t", "at": "06:40"}, {"action": "ring", "at": "07:00"}], "decides_at": None}
    if state == "pending":
        nxt = {"for": "2026-10-31", "time": None, "by": "pending", "why": None, "ring_at_epoch": None, "starts": [], "decides_at": "06:00"}
    return {"alarms": [{"id": "a", "name": "Clase", "on": True, "mode": "active", "actions": ACTIONS, "next": nxt}], "night": {"next_alarm": "a", "now_epoch": 1000}}


@needs_reader
@pytest.mark.anyio
@pytest.mark.parametrize("background", [False, True])
@pytest.mark.parametrize("state", ["agent", "pending", "none"])
async def test_the_alarm_widget_fits_every_size_in_light_and_dark(tmp_path, state, background):
    b = AppBook(Settings(apps_dir=tmp_path / "apps", agents_dir=tmp_path / "agents"))
    b.sources = {"alarms": lambda: listing(state)}
    app = b.create("alarm-clock", {}, widget=True, lang="es")["id"]
    got = b.get(app)
    program = got["widgets"][0]["program"]
    context = {"app": {"id": app, "name": got["name"]}, "data": dict(got["data"]), "vars": {}, "widget": {"background": background}}
    chips = context["data"]["summary"]["next"].get("chips") or []
    assert all(len(c["text"]) <= 6 for c in chips)  # figures and short labels, never sentences
    assert context["data"]["summary"]["next"]["state"] == {"agent": "on", "pending": "pending", "none": "none"}[state]
    folder = tmp_path / "shots"
    folder.mkdir()
    settings = Settings()
    renderer = Renderer(settings, folder, pictures=FakePictures())
    if not renderer.available:
        pytest.skip("no headless browser on this machine")
    verdict = library_reader(settings)(program)
    renders = await renderer.widget(verdict.get("tree"), verdict.get("state") or {}, got["name"], "es", context, [])
    assert sorted((r.name, r.theme) for r in renders) == sorted((f"widget-{s}", t) for s in SIZES for t in THEMES)
    for r in renders:
        w = r.report.get("widget") or {}
        parts = r.report.get("parts") or []
        where = (r.name, r.theme)
        assert r.error is None and r.path is not None, (where, r.error)
        assert not w.get("empty"), (where, w)
        assert w.get("cut") == [], (where, w)
        assert [c for part in parts for c in (part.get("measure") or {}).get("cut") or []] == [], where
        assert [o for part in parts for o in (part.get("measure") or {}).get("overlap") or []] == [], where
        # A row that does not fit drops whole items (the 4 by 1 keeps the moon and the lamp): nothing is clipped at its edge.
        assert [x for part in parts for k in ("clipped", "wide") for x in (part.get("measure") or {}).get(k) or []] == [], where
        assert [f for part in parts for f in part.get("faults") or []] == [], where
