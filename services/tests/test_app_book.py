from datetime import date

import pytest

from medra.apps.book import AppBook
from medra.apps.note import parse
from medra.apps.template import AppError, load_templates
from medra.settings import Settings

TODAY = date(2026, 10, 18)


def book(tmp_path, today=TODAY, **kw) -> AppBook:
    return AppBook(Settings(apps_dir=tmp_path / "apps", notes_dir=tmp_path / "notes", **kw), today=today)


def note_of(tmp_path, made) -> str:
    return (tmp_path / "notes" / f"{made['note']}.md").read_text()


def test_an_app_is_made_listed_read_and_deleted_and_its_note_stays(tmp_path):
    b = book(tmp_path)
    made = b.create("tracker", {"what": "Agua", "unit": "L", "goal": 2.5}, widget=True, lang="es")
    assert made["id"] == "agua" and made["name"] == "Agua" and made["kind"] == "app" and made["state"] == "active"
    assert made["template"] == "tracker" and made["widget"] is True and made["widget_program"]
    assert made["program"].startswith("root = Reply(") and "{{" not in made["program"]
    assert made["params"] == {"what": "Agua", "unit": "L", "unit_one": "L", "goal": 2.5, "mode": "total"}
    assert [i["name"] for i in made["inputs"]] == ["value", "date"]
    assert [r["id"] for r in b.listing()] == ["agua"]
    assert b.get("agua")["data"]["summary"]["entries"] == 0
    note = tmp_path / "notes" / "App - Agua.md"
    assert note.read_text().startswith("# Agua\n\nMedra guarda esta nota")
    b.delete("agua")
    assert b.listing() == [] and note.exists()
    with pytest.raises(AppError) as error:
        b.get("agua")
    assert error.value.status == 404


def test_no_widget_unless_asked(tmp_path):
    b = book(tmp_path)
    assert b.create("counter", {})["widget_program"] is None
    assert b.set_state("meditate", widget=True)["widget_program"]
    assert b.set_state("meditate", widget=False)["widget_program"] is None


def test_two_apps_about_the_same_thing_get_their_own_id_and_note(tmp_path):
    b = book(tmp_path)
    first, second = b.create("tracker", {"what": "Agua"}), b.create("tracker", {"what": "Agua"})
    assert (first["id"], second["id"]) == ("agua", "agua-2")
    assert (first["note"], second["note"]) == ("App - Agua", "App - Agua 2")


def test_a_note_the_person_already_has_is_never_taken_over(tmp_path):
    (tmp_path / "notes").mkdir()
    (tmp_path / "notes" / "App - Agua.md").write_text("mine\n")
    made = book(tmp_path).create("tracker", {"what": "Agua"})
    assert made["note"] == "App - Agua 2"
    assert (tmp_path / "notes" / "App - Agua.md").read_text() == "mine\n"


def test_a_name_with_odd_characters_still_makes_a_valid_note(tmp_path):
    made = book(tmp_path).create("tracker", {"what": "../../etc/passwd: \"x\" ñandú"})
    assert (tmp_path / "notes" / f"{made['note']}.md").is_file() and ".." not in made["note"] and "/" not in made["note"]
    assert made["id"] == "etc-passwd-x-nandu"


def test_a_log_becomes_a_line_in_the_note_and_is_read_back(tmp_path):
    b = book(tmp_path)
    b.create("tracker", {"what": "Water", "goal": 2})
    b.append("water", {"value": "1,5"})
    after = b.append("water", {"value": 0.5, "date": "2026-10-17"})
    assert note_of(tmp_path, after).endswith("- 2026-10-18: 1.5\n- 2026-10-17: 0.5\n")
    assert after["data"]["entries"] == [{"date": "2026-10-18", "value": 1.5}, {"date": "2026-10-17", "value": 0.5}]
    summary = after["data"]["summary"]
    assert summary["current"] == 1.5 and summary["progress"] == 0.75 and summary["week"][-2:] == [0.5, 1.5]
    assert summary["avg_text"] == "1 L" and summary["latest_text"] == "0.5 L"
    with pytest.raises(AppError):
        b.append("water", {"value": "a lot"})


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
    assert note_of(tmp_path, made).endswith("- Date: 2026-10-28\n")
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


def test_a_checklist_keeps_items_and_ticks_in_the_note(tmp_path):
    b = book(tmp_path)
    made = b.create("checklist", {"what": "Compra", "items": "Leche, Pan\nHuevos"})
    assert note_of(tmp_path, made).endswith("- [ ] Leche\n- [ ] Pan\n- [ ] Huevos\n")
    assert made["data"]["summary"]["items"][0] == {"text": "Leche", "done": False}
    b.append("compra", {"item": "Café"})
    with pytest.raises(AppError):
        b.append("compra", {"item": "Café"})  # an item already there is not added twice
    assert note_of(tmp_path, made).count("Café") == 1
    got = b.append("compra", {"ticked": ["Pan", "Café"]})
    assert note_of(tmp_path, got).endswith("- [x] Pan\n- [x] Café\n")
    s = got["data"]["summary"]
    assert s["ticked"] == ["Pan", "Café"] and s["total"] == 4 and s["done_count"] == 2 and s["left_text"] == "2 left" and s["progress"] == 0.5
    got = b.append("compra", {"ticked": ["Café"]})  # Pan was unticked on the phone: the last line about it wins
    assert got["data"]["summary"]["ticked"] == ["Café"] and note_of(tmp_path, got).endswith("- [ ] Pan\n")
    with pytest.raises(AppError):
        b.append("compra", {"ticked": ["Café"]})  # nothing changed: nothing to write


def test_a_note_edited_by_hand_never_breaks_the_app(tmp_path):
    b = book(tmp_path)
    b.create("tracker", {"what": "Peso", "unit": "kg"})
    path = tmp_path / "notes" / "App - Peso.md"
    path.write_bytes(
        "# Peso, a mi manera\n\nHoy pesé mucho.\n"
        "* 2026-10-16:   70,5   \n"
        "- 2026-10-17: 71\n"
        "- 2026-13-45: 99\n"  # a date that does not exist
        "- 2026-10-17: lots\n"
        "-2026-10-18:72\n"
        "- \n"
        "  - 2026-10-18: 72.25 kg?\n"
        "random line\n".encode()
        + b"- 2026-10-18: \xff\xfe broken bytes\n"
    )
    got = b.get("peso")
    assert [e["value"] for e in got["data"]["entries"]] == [70.5, 71, 72]
    assert got["data"]["ignored_lines"] == 5
    assert b.append("peso", {"value": 73})["data"]["entries"][-1] == {"date": "2026-10-18", "value": 73}


def test_an_empty_missing_or_enormous_note_is_fine(tmp_path):
    b = book(tmp_path, max_note_bytes=300)
    b.create("tracker", {"what": "Peso"})
    path = tmp_path / "notes" / "App - Peso.md"
    path.write_text("")
    assert b.get("peso")["data"]["entries"] == []
    path.unlink()
    assert b.get("peso")["data"]["summary"]["entries"] == 0
    path.write_text("- 2026-10-17: 1\n" * 1000)
    assert len(b.get("peso")["data"]["entries"]) < 30  # only as much as max_note_bytes is read
    with pytest.raises(AppError) as error:
        b.append("peso", {"value": 1})
    assert error.value.status == 409


def test_appending_to_a_note_that_was_deleted_starts_it_again(tmp_path):
    b = book(tmp_path)
    b.create("counter", {"what": "Run"})
    (tmp_path / "notes" / "App - Run.md").unlink()
    got = b.append("run", {})
    assert note_of(tmp_path, got).startswith("# Run\n\n") and got["data"]["summary"]["today"] == 1


def test_a_symlinked_note_is_refused(tmp_path):
    b = book(tmp_path)
    b.create("counter", {"what": "Run"})
    target = tmp_path / "outside.md"
    target.write_text("- 2026-10-18: +1\n")
    path = tmp_path / "notes" / "App - Run.md"
    path.unlink()
    path.symlink_to(target)
    with pytest.raises(AppError):
        b.append("run", {})
    assert target.read_text() == "- 2026-10-18: +1\n"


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
