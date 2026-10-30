from datetime import date

import pytest

from medra.apps.book import AppBook
from medra.apps.note import parse
from medra.apps.template import AppError, load_templates
from medra.settings import Settings

TODAY = date(2026, 10, 18)


def book(tmp_path, today=TODAY, **kw) -> AppBook:
    return AppBook(Settings(apps_dir=tmp_path / "apps", notes_dir=tmp_path / "notes", **kw), today=today)


def records_of(b, app_id) -> list:
    return b.records(app_id)


def test_an_app_is_made_listed_read_and_deleted_and_its_data_goes_aside(tmp_path):
    b = book(tmp_path)
    made = b.create("tracker", {"what": "Agua", "unit": "L", "goal": 2.5}, widget=True, lang="es")
    assert made["id"] == "agua" and made["name"] == "Agua" and made["kind"] == "app" and made["state"] == "active"
    assert made["template"] == "tracker" and made["widget"] is True and made["widget_program"]
    assert made["program"].startswith("root = Reply(") and "{{" not in made["program"]
    assert made["params"] == {"what": "Agua", "unit": "L", "unit_one": "L", "goal": 2.5, "mode": "total"}
    assert [i["name"] for i in made["inputs"]] == ["value", "date"]
    assert [f["name"] for f in made["fields"]] == ["date", "value"]
    assert [r["id"] for r in b.listing()] == ["agua"]
    assert b.get("agua")["data"]["summary"]["entries"] == 0
    store = tmp_path / "apps" / "data" / f"{made['store']}.json"
    assert store.is_file() and made["note"] == "" and not (tmp_path / "notes").exists()  # no note is written for an app any more
    b.delete("agua")
    assert b.listing() == [] and not store.exists() and (tmp_path / "apps" / "deleted" / store.name).is_file()
    with pytest.raises(AppError) as error:
        b.get("agua")
    assert error.value.status == 404


def test_no_widget_unless_asked(tmp_path):
    b = book(tmp_path)
    assert b.create("counter", {})["widget_program"] is None
    assert b.set_state("read", widget=True)["widget_program"]
    assert b.set_state("read", widget=False)["widget_program"] is None


def test_two_apps_about_the_same_thing_get_their_own_id_and_store(tmp_path):
    b = book(tmp_path)
    first, second = b.create("tracker", {"what": "Agua"}), b.create("tracker", {"what": "Agua"})
    assert (first["id"], second["id"]) == ("agua", "agua-2")
    assert first["store"] != second["store"]
    b.append("agua", {"value": 1})
    assert len(records_of(b, "agua")) == 1 and records_of(b, "agua-2") == []


def test_an_app_made_again_under_the_same_id_never_reads_the_old_ones_data(tmp_path):
    b = book(tmp_path)
    first = b.create("counter", {"what": "Run"})
    b.append("run", {})
    b.delete("run")
    again = b.create("counter", {"what": "Run"})
    assert again["id"] == "run" and again["store"] != first["store"] and records_of(b, "run") == []


def test_a_name_with_odd_characters_still_makes_a_valid_store(tmp_path):
    made = book(tmp_path).create("tracker", {"what": "../../etc/passwd: \"x\" ñandú"})
    assert made["id"] == "etc-passwd-x-nandu" and made["store"].startswith("etc-passwd-x-nandu-")
    assert (tmp_path / "apps" / "data" / f"{made['store']}.json").is_file()


def test_a_log_becomes_a_typed_record_and_is_read_back(tmp_path):
    b = book(tmp_path)
    b.create("tracker", {"what": "Water", "goal": 2})
    b.append("water", {"value": "1,5"})
    after = b.append("water", {"value": 0.5, "date": "2026-10-17"})
    assert records_of(b, "water") == [{"date": "2026-10-18", "value": 1.5}, {"date": "2026-10-17", "value": 0.5}]
    assert after["data"]["entries"] == [{"date": "2026-10-18", "value": 1.5}, {"date": "2026-10-17", "value": 0.5}]
    summary = after["data"]["summary"]
    assert summary["current"] == 1.5 and summary["progress"] == 0.75 and summary["week"][-2:] == [0.5, 1.5]
    assert summary["avg_text"] == "1 L" and summary["latest_text"] == "500 ml"
    with pytest.raises(AppError):
        b.append("water", {"value": "a lot"})
    assert len(records_of(b, "water")) == 2


def test_undo_takes_the_latest_record_out_and_nothing_else(tmp_path):
    b = book(tmp_path)
    b.create("counter", {"what": "Run"})
    b.append("run", {"date": "2026-10-17"})
    b.append("run", {})
    assert [r["date"] for r in records_of(b, "run")] == ["2026-10-17", "2026-10-18"]
    b.append("run", {"undo": True})
    assert [r["date"] for r in records_of(b, "run")] == ["2026-10-17"]
    b.append("run", {"undo": True})
    with pytest.raises(AppError) as error:
        b.append("run", {"undo": True})
    assert error.value.status == 409


def test_the_latest_mode_keeps_the_last_value_of_a_day_not_the_sum(tmp_path):
    b = book(tmp_path)
    b.create("tracker", {"what": "Weight", "unit": "kg", "goal": 70, "mode": "latest"})
    b.append("weight", {"value": 72})
    got = b.append("weight", {"value": 71})["data"]["summary"]
    assert got["current"] == 71 and got["week"][-1] == 71 and got["ring_sub"] == "71 / 70 kg" and 0.98 < got["progress"] < 1


def test_a_tracker_without_a_goal_has_no_goal_line(tmp_path):
    b = book(tmp_path)
    b.create("tracker", {"what": "Mood", "goal": 0, "unit": ""})
    summary = b.append("mood", {"value": 4})["data"]["summary"]
    assert summary["goal_line"] is None and summary["progress"] == 0 and summary["ring_sub"] == "4"


def test_a_habit_counts_the_day_and_the_streak(tmp_path):
    b = book(tmp_path)
    b.create("counter", {"what": "Read", "goal": 2})
    b.append("read", {"value": 2, "date": "2026-10-15"})
    b.append("read", {"value": 1, "date": "2026-10-16"})  # below the goal: breaks the run
    for day in ("2026-10-17", "2026-10-17"):
        b.append("read", {"value": 1, "date": day})
    got = b.append("read", {})["data"]["summary"]  # one tap, one today
    assert got["today"] == 1 and got["today_text"] == "1 / 2" and got["progress"] == 0.5
    assert got["streak"] == 1 and got["streak_text"] == "1 day" and got["best_text"] == "1 day"  # yesterday keeps it alive
    got = b.append("read", {"value": 1})["data"]["summary"]
    assert got["streak"] == 2 and got["streak_text"] == "2 days"
    for bad in ({"value": 0}, {"value": "x"}):
        with pytest.raises(AppError):
            b.append("read", bad)


def test_a_countdown_counts_days_and_the_date_can_move(tmp_path):
    b = book(tmp_path)
    made = b.create("countdown", {"what": "Trip", "date": "2026-10-28"})
    assert records_of(b, "trip") == [{"date": "2026-10-28"}]
    s = made["data"]["summary"]
    assert (s["days_left"], s["days_text"], s["state_text"], s["progress"]) == (10, "10", "days left", 0)
    assert s["weeks_text"] == "1 week and 3 days" and s["target"] == "Oct 28" and s["target_date"] == "2026-10-28"
    moved = b.append("trip", {"date": "2026-10-18"})["data"]["summary"]
    assert moved["state_text"] == "Today is the day" and moved["progress"] == 1
    assert b.append("trip", {"date": "2026-10-10"})["data"]["summary"]["state_text"] == "days ago"
    with pytest.raises(AppError):
        b.append("trip", {"date": "soon"})
    later = book(tmp_path, today=date(2026, 10, 23)).get("trip")["data"]["summary"]
    assert later["days_left"] == -13 and later["days_text"] == "13"


def test_a_checklist_keeps_items_and_ticks_as_records(tmp_path):
    b = book(tmp_path)
    made = b.create("checklist", {"what": "Compra", "items": "Leche, Pan\nHuevos"})
    assert records_of(b, "compra") == [{"done": False, "item": "Leche"}, {"done": False, "item": "Pan"}, {"done": False, "item": "Huevos"}]
    assert made["data"]["summary"]["items"][0] == {"text": "Leche", "done": False}
    b.append("compra", {"item": "Café"})
    with pytest.raises(AppError):
        b.append("compra", {"item": "Café"})  # an item already there is not added twice
    assert [r["item"] for r in records_of(b, "compra")].count("Café") == 1
    got = b.append("compra", {"ticked": ["Pan", "Café"]})
    assert records_of(b, "compra")[-2:] == [{"done": True, "item": "Pan"}, {"done": True, "item": "Café"}]
    s = got["data"]["summary"]
    assert s["ticked"] == ["Pan", "Café"] and s["total"] == 4 and s["done_count"] == 2 and s["left_text"] == "2 left" and s["progress"] == 0.5
    got = b.append("compra", {"ticked": ["Café"]})  # Pan was unticked on the phone: the last record about it wins
    assert got["data"]["summary"]["ticked"] == ["Café"] and records_of(b, "compra")[-1] == {"done": False, "item": "Pan"}
    with pytest.raises(AppError):
        b.append("compra", {"ticked": ["Café"]})  # nothing changed: nothing to write


def test_a_full_store_refuses_more_and_keeps_what_it_has(tmp_path):
    b = book(tmp_path, app_store_max_bytes=1000)
    b.create("tracker", {"what": "Peso"})
    with pytest.raises(AppError) as error:
        for _ in range(100):
            b.append("peso", {"value": 1})
    assert error.value.status == 409
    kept = records_of(b, "peso")
    assert 0 < len(kept) < 100 and b.get("peso")["data"]["summary"]["entries"] == len(kept)


def test_a_store_removed_by_hand_reads_empty_and_starts_again(tmp_path):
    b = book(tmp_path)
    made = b.create("counter", {"what": "Run"})
    (tmp_path / "apps" / "data" / f"{made['store']}.json").unlink()
    assert b.get("run")["data"]["entries"] == []
    assert b.append("run", {})["data"]["summary"]["today"] == 1


def test_a_broken_store_is_a_plain_error_and_is_not_overwritten(tmp_path):
    b = book(tmp_path)
    made = b.create("counter", {"what": "Run"})
    path = tmp_path / "apps" / "data" / f"{made['store']}.json"
    path.write_text("{not json")
    with pytest.raises(AppError) as error:
        b.append("run", {})
    assert error.value.status == 500 and path.read_text() == "{not json"


def test_a_paused_app_takes_no_entries_until_it_resumes(tmp_path):
    b = book(tmp_path)
    b.create("counter", {"what": "Run"})
    assert b.set_state("run", paused=True)["state"] == "paused"
    assert [r["state"] for r in b.listing()] == ["paused"]
    with pytest.raises(AppError) as error:
        b.append("run", {})
    assert error.value.status == 409
    assert b.get("run")["program"]  # it can still be read
    assert b.set_state("run", paused=False)["state"] == "active"
    assert b.append("run", {})["data"]["summary"]["today"] == 1


def test_limits_and_unknown_things_are_plain_errors(tmp_path):
    b = book(tmp_path, max_apps=2)
    b.create("counter", {"what": "A"})
    b.create("counter", {"what": "B"})
    with pytest.raises(AppError) as error:
        b.create("counter", {"what": "C"})
    assert error.value.status == 409
    with pytest.raises(AppError, match="no template called nope"):
        b.create("nope", {})
    for action in (lambda: b.get("zzz"), lambda: b.append("zzz", {}), lambda: b.delete("zzz"), lambda: b.set_state("zzz", paused=True)):
        with pytest.raises(AppError) as missing:
            action()
        assert missing.value.status == 404
    assert book(tmp_path, max_apps=0).create("counter", {"what": "C"})["id"] == "c"


def test_a_file_in_the_apps_folder_that_is_not_an_app_is_left_alone(tmp_path):
    b = book(tmp_path)
    b.create("counter", {"what": "Run"})
    (tmp_path / "apps" / "junk.json").write_text("{not json")
    (tmp_path / "apps" / "other.json").write_text('{"id": 1}')
    assert [r["id"] for r in b.listing()] == ["run"]


def test_offers_the_person_turned_down_are_remembered(tmp_path):
    b = book(tmp_path)
    assert not b.is_declined("tracker", {"what": "Water"})
    offer = b.decline("tracker", {"what": "Water"})
    assert offer == "offer-tracker-water"
    assert b.is_declined("tracker", {"what": "water "}) and not b.is_declined("counter", {"what": "Water"}) and not b.is_declined("tracker", {"what": "Coffee"})
    assert b.decline("tracker", {"what": "Water"}) == offer and len(b.declined()) == 1
    assert (tmp_path / "apps" / "declined.json").is_file()
    assert [r["id"] for r in book(tmp_path).declined()] == [offer]  # it survives a restart
    assert b.listing() == []  # and the file is not mistaken for an app


def test_an_offer_with_the_subject_reworded_counts_as_the_same_one(tmp_path):
    b = book(tmp_path)
    b.decline("tracker", {"what": "correr"})
    assert b.is_declined("tracker", {"what": "salidas a correr"}) and b.is_declined("tracker", {"what": "Correr "})
    assert not b.is_declined("tracker", {"what": "nadar"}) and not b.is_declined("counter", {"what": "correr"})
    b.create("tracker", {"what": "beber agua"})
    assert b.find("tracker", {"what": "Agua"}) and not b.find("tracker", {"what": "peso"}) and not b.find("counter", {"what": "agua"})


def test_the_list_of_declined_offers_is_bounded_and_a_broken_file_is_empty(tmp_path):
    b = book(tmp_path, app_offers_remembered=2)
    for name in ("a", "b", "c"):
        b.decline("tracker", {"what": name})
    assert [r["subject"] for r in b.declined()] == ["B", "C"]
    (tmp_path / "apps" / "declined.json").write_text("[1, {\"id\": 2}, not json")
    assert b.declined() == [] and not b.is_declined("tracker", {"what": "b"})


def test_the_parser_reads_the_entry_format_of_every_template():
    for template in (t for t in load_templates().values() if t.entry):
        rows, skipped = parse("# title\n\nwords\n", template.entry, 100)
        assert rows == [] and skipped == 0



# Every template whose screen has a button that takes the last record back (apps/store.py, remove_last).
UNDO_ACTION = '{"undo": true}'


def screens(t) -> list[list[str]]:
    return [p.splitlines() for p in [t.screen, *(v.screen for v in t.variants.values())] if p]


WITH_UNDO = sorted(t.id for t in load_templates().values() if any(UNDO_ACTION in line for s in screens(t) for line in s))


def undo_line(program: str) -> str:
    return next(line for line in program.splitlines() if line.startswith("undo ="))


def test_every_app_that_offers_undo_offers_it_only_when_there_is_something_to_undo():
    """Polish 2026-10-29: Agua with nothing logged showed "Deshacer" with nothing to undo. One rule for every template
    that has the button: it stands on data.undoable, which the book gives every stored app."""
    assert {"counter", "hydration", "meditation", "mood", "tracker", "workout"} <= set(WITH_UNDO)
    for t in load_templates().values():
        for screen in screens(t):
            for line in screen:
                if UNDO_ACTION in line:
                    assert line.startswith("undo = {{data.undoable}} ? Button("), (t.id, line)


@pytest.mark.parametrize("template", WITH_UNDO)
def test_an_app_with_nothing_logged_has_no_undo(tmp_path, template):
    made = book(tmp_path).create(template, {}, lang="es")
    assert made["data"]["summary"]["undoable"] is False
    assert undo_line(made["program"]).startswith("undo = false ? Button(")


@pytest.mark.parametrize(("template", "entry"), [("counter", {}), ("hydration", {"value": 250})])
def test_undo_shows_once_something_is_logged_and_goes_with_the_last_record(tmp_path, template, entry):
    b = book(tmp_path)
    app = b.create(template, {}, lang="es")["id"]
    logged = b.append(app, entry)
    assert logged["data"]["summary"]["undoable"] is True and undo_line(logged["program"]).startswith("undo = true ? Button(")
    undone = b.append(app, {"undo": True})
    assert undone["data"]["summary"]["undoable"] is False and undo_line(undone["program"]).startswith("undo = false ? Button(")


def test_agua_with_nothing_logged_does_not_name_its_week_chart_after_the_tab_above_it(tmp_path):
    """Polish 2026-10-29: the week chart's label fell back to "Semana", the tab just above it."""
    b = book(tmp_path)
    made = b.create("hydration", {"what": "Agua"}, lang="es")
    summary = made["data"]["summary"]
    assert summary["week_label"] == "Nada anotado esta semana" and summary["week_label"] != made["words"]["week"]
    logged = b.append("agua", {"value": 250})["data"]["summary"]
    assert logged["week_label"].startswith("Media de")
