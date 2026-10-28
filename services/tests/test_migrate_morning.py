"""Moving the morning summary to a routine that fills "Tu día" (apps/migrate_morning.py), on a copy of data shaped as a
real server's (tests/fixtures/morning_summary: the person's choice, the summary's state, three morning cards and one plain
day card): nothing is lost, a second start does nothing, a start cut in the middle goes on, the home's defaults make no
second "Tu día", and a phone that still asks for the day card gets Tu día's content."""

import hashlib
import json
import shutil
from datetime import date
from pathlib import Path

from fastapi.testclient import TestClient

from medra.apps.book import AppBook
from medra.apps.home import HomeDefaults
from medra.apps.migrate_morning import MorningMove, card_of_fill
from medra.morning import MorningBook
from medra.server import create_app
from medra.settings import Settings
from medra.wake.routines import RoutineBook

from tests.test_wake import server_settings

FIXTURE = Path(__file__).parent / "fixtures" / "morning_summary"


def copied(tmp_path) -> Path:
    data = tmp_path / "data"
    shutil.copytree(FIXTURE, data)
    return data


def sums(folder: Path) -> dict[str, str]:
    return {str(p.relative_to(folder)): hashlib.sha256(p.read_bytes()).hexdigest() for p in sorted(folder.rglob("*")) if p.is_file()}


def settings_on(tmp_path, data: Path, **kw) -> Settings:
    s = server_settings(tmp_path, proactive_dir=data / "proactive", **kw)
    return s.model_copy(update={"morning": s.morning.model_copy(update={"dir": data / "morning", "move_to_day": True}), "home": s.home.model_copy(update={"defaults": True})})


def test_the_morning_summary_moves_to_tu_dia_with_nothing_lost_and_only_once(tmp_path):
    data = copied(tmp_path)
    cards_before = sums(data / "proactive")
    settings = settings_on(tmp_path, data)
    with TestClient(create_app(settings)) as client:
        filled = [a for a in client.get("/apps").json() if a["template"] == "filled"]
        assert [a["name"] for a in filled] == ["Tu día"]
        app_id = filled[0]["id"]
        [routine] = [r for r in client.get("/agents/general/routines").json() if r["fills"] == app_id]
        # The time, the notification, the window and what it read are the summary's.
        assert routine["schedule"]["kind"] == "day" and routine["schedule"]["at"] == "07:15" and routine["agent"] == "general"
        assert routine["fill"]["notify"] == "always" and routine["fill"]["until"] == "14:00" and not routine["paused"]
        assert routine["reads"] == ["weather_here", "apps_today", "away_block", "calendar_today", "sleep_last_night"]
        # Every morning card is a dated fill, its screen kept as it was; the plain day card is not one.
        fills = AppBook(settings).fills_of(app_id)
        assert [f["for"] for f in fills] == ["2026-10-25 morning", "2026-10-26 morning", "2026-10-27 morning"]
        for f in fills:
            card = json.loads((FIXTURE / "proactive" / f"{f['for'][:10]}.json").read_text())
            assert f["screen"] == card["screen"] and f["line"] == card["line"] and f["made_at"] == card["created_at"] and f["tools_used"] == card["tools_used"]
        assert fills[1]["sections"] == [{"key": "summary", "title": "", "kind": "line", "text": "Lluvia por la tarde; dormiste 7 h 10 min."}]
        # The summary is off, the home's day widget is this app, and there is no second Tu día.
        assert MorningBook(settings).choice()["on"] is False
        home = client.get("/widgets").json()["home"]
        assert next(r for r in home if r["key"] == "day")["app"] == app_id
    # Nothing the summary kept was deleted or changed.
    assert sums(data / "proactive") == cards_before
    assert json.loads((data / "morning" / "choice.json").read_text())["at"] == "07:15"
    kept = sums(settings.apps_dir)
    with TestClient(create_app(settings)):
        pass
    assert sums(settings.apps_dir) == kept, "a second start changed something"
    assert len(RoutineBook(settings).filling(app_id)) == 1


def test_a_start_cut_after_the_app_was_made_goes_on_without_a_second_one(tmp_path):
    data = copied(tmp_path)
    settings = settings_on(tmp_path, data)
    apps, routines = AppBook(settings), RoutineBook(settings)
    home = HomeDefaults(settings, apps, routines)
    move = MorningMove(settings, apps, routines, home, MorningBook(settings))
    made = move._app("es")
    move._keep(app=made)
    done = move.run(apps.now())
    assert done["app"] == made and done["cards"] == 3 and len(apps.filled_apps()) == 1
    assert move.run(apps.now()) is None


def test_a_summary_that_did_not_notify_becomes_a_routine_that_never_does(tmp_path):
    data = copied(tmp_path)
    (data / "morning" / "choice.json").write_text(json.dumps({"on": True, "at": "08:00", "notify": False, "language": "es"}))
    settings = settings_on(tmp_path, data)
    apps, routines = AppBook(settings), RoutineBook(settings)
    move = MorningMove(settings, apps, routines, HomeDefaults(settings, apps, routines), MorningBook(settings))
    done = move.run(apps.now())
    routine = routines.get(done["routine_agent"], done["routine"])
    assert routine.fill.notify == "never" and routine.schedule.at == "08:00"


def test_with_the_summary_off_nothing_moves_and_the_defaults_make_tu_dia(tmp_path):
    data = copied(tmp_path)
    (data / "morning" / "choice.json").write_text(json.dumps({"on": False, "at": "07:15"}))
    settings = settings_on(tmp_path, data)
    with TestClient(create_app(settings)) as client:
        filled = [a for a in client.get("/apps").json() if a["template"] == "filled"]
        assert len(filled) == 1 and AppBook(settings).fills_of(filled[0]["id"]) == []
    assert not (settings.apps_dir / "morning_migrated.json").exists()


def test_a_phone_that_still_asks_for_the_day_card_gets_tu_dia(tmp_path):
    data = copied(tmp_path)
    settings = settings_on(tmp_path, data)
    with TestClient(create_app(settings)) as client:
        assert client.get("/proactive/today").status_code == 404
    apps = AppBook(settings)
    app_id = apps.filled_apps()[0].id
    today = date.today()
    apps.fills.add(app_id, {"sections": [{"key": "plan", "title": "Hoy", "kind": "list", "items": ["Gimnasio"]}], "line": "Hoy gimnasio.", "for": f"{today.isoformat()} morning", "made_at": f"{today.isoformat()}T07:15:00+01:00", "agent": "general"})
    with TestClient(create_app(settings)) as client:
        card = client.get("/proactive/today").json()
    assert card["kind"] == "morning" and card["line"] == "Hoy gimnasio." and 'Text("Hoy: Gimnasio")' in card["screen"]


def test_a_card_from_a_fill_keeps_the_summary_s_own_screen():
    fill = {"screen": "root = Reply([t])\nt = Text(\"x\")", "line": "l", "agent": "general", "made_at": "m"}
    assert card_of_fill(fill, date(2026, 10, 27))["screen"] == fill["screen"]
