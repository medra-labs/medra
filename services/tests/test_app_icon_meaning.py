"""The app's own icon (medra/icons.py, app_icon_faults): the `icon_meaning` check also judges the icon an app gets, against
its name and its plan's subject. In run D (2026-10-23) a sleep app kept its tracker template's `notebook-text`. Only
clear mismatches are pointed out, and an icon the map or the Lucide set ties to the subject never is."""

from datetime import date

import pytest

from medra.check import library_reader
from medra.icons import app_icon_faults, drawable, icon_for
from medra.settings import IconMeanings, Settings

MEANINGS = IconMeanings()
TRACKER = "notebook-text"

FLAGGED = [
    # (what, icon, name, subject, template's icon, the icon it suggests)
    ("run D: a sleep app with the tracker's notebook", TRACKER, "Sueño", "registrar cuántas horas duermo", TRACKER, "bed"),
    ("a sleep app in English", TRACKER, "Sleep log", "", TRACKER, "bed"),
    ("the subject says sleep, the name does not", TRACKER, "Mis noches", "dormir mejor", TRACKER, "bed"),
    ("a glass of water for sleep", "glass-water", "Sueño", "", TRACKER, "bed"),
    ("a drop for sleep, not the template's", "droplet", "Dormir mejor", "", "sparkles", "bed"),
    ("footprints for water", "footprints", "Agua", "", "droplet", "glass-water"),
    ("a wallet for steps", "wallet", "Pasos", "", TRACKER, "footprints"),
    ("expenses with the tracker's notebook", TRACKER, "Gastos", "", TRACKER, "wallet"),
]

KEPT = [
    # (what, icon, name, subject, template's icon)
    ("the map's icon for sleep", "bed", "Sueño", "", TRACKER),
    ("the map's other icon for sleep", "moon", "Sueño", "", TRACKER),
    ("the family of the moon", "moon-star", "Sueño", "", TRACKER),
    ("Lucide tags it sleep", "bed-single", "Sleep", "", TRACKER),
    ("Lucide tags it money", "piggy-bank", "Ahorro", "", TRACKER),
    ("the template's icon that already says it", "droplet", "Agua", "beber más agua", "droplet"),
    ("a journal is no subject the map knows", TRACKER, "Diario", "escribir lo que pienso", TRACKER),
    ("reading is no subject the map knows", TRACKER, "Lecturas", "", TRACKER),
    ("an icon picked on purpose, of no other subject", "star", "Sueño", "", TRACKER),
    ("a clock is time, not another subject", "clock", "Sueño", "", TRACKER),
    ("tomorrow is a meaning, not a subject", TRACKER, "Mañana productiva", "", TRACKER),
    ("two subjects, the icon of one", "glass-water", "Agua y sueño", "", TRACKER),
    ("no icon", "", "Sueño", "", TRACKER),
    ("no name and no subject", TRACKER, "", "", TRACKER),
]


@pytest.mark.parametrize("icon, name, subject, template, better", [c[1:] for c in FLAGGED], ids=[c[0] for c in FLAGGED])
def test_an_app_icon_that_clearly_does_not_say_its_subject_is_pointed_out_with_the_icon_that_would(icon, name, subject, template, better):
    found = app_icon_faults(icon, [name, subject], template, MEANINGS, allowed=drawable())
    assert len(found) == 1, found
    assert found[0].startswith("icons: the app's own icon " + icon) and f"use {better}" in found[0], found[0]


@pytest.mark.parametrize("icon, name, subject, template", [c[1:] for c in KEPT], ids=[c[0] for c in KEPT])
def test_an_app_icon_that_fits_or_is_not_clearly_wrong_is_left_alone(icon, name, subject, template):
    assert app_icon_faults(icon, [name, subject], template, MEANINGS, allowed=drawable()) == []


def test_it_says_why_it_points_the_icon_out():
    template = app_icon_faults(TRACKER, ["Sueño"], TRACKER, MEANINGS)[0]
    other = app_icon_faults("glass-water", ["Sueño"], TRACKER, MEANINGS)[0]
    assert "still its template's icon" in template and "(Sueño: sleep)" in template
    assert "the icon of water" in other


@pytest.mark.parametrize("subject", MEANINGS.subjects)
def test_every_subject_has_words_and_an_icon_the_phone_draws(subject):
    assert MEANINGS.words.get(subject), subject
    assert icon_for(MEANINGS, subject, drawable()), subject


READER = library_reader(Settings())


@pytest.mark.skipif(READER is None, reason="needs Node and the bundled reader")
@pytest.mark.parametrize("rule, icon, blocks, notes", [
    ("warn", None, False, True),
    ("block", None, True, False),
    ("off", None, False, False),
    ("warn", "bed", False, False),
])
def test_the_builder_points_out_a_sleep_app_left_with_the_tracker_s_icon_by_its_rule(tmp_path, rule, icon, blocks, notes):
    from medra.apps.book import AppBook
    from medra.maker.workspace import Workspace

    from tests.test_maker import settings

    cfg = settings(tmp_path).model_copy(update={"app_icon_meaning_check": rule})
    book = AppBook(cfg, today=date(2026, 10, 23))
    (tmp_path / "job").mkdir()
    ws = Workspace(cfg, book, tmp_path / "job", library_reader(cfg), set(), subject="registrar las horas de sueño")
    made = ws.new("tracker", {"what": "Sueño"}, False, "es")
    assert book.templates["tracker"].icon == TRACKER and ws.book.instance(made["id"]).icon == TRACKER
    if icon:
        ws.set_icon(icon)
    faults = ws.check()
    assert any("app's own icon" in f for f in faults) is blocks, faults
    assert any("app's own icon" in n for n in ws.notes) is notes, ws.notes


@pytest.mark.skipif(READER is None, reason="needs Node and the bundled reader")
def test_a_change_that_leaves_the_icon_alone_does_not_judge_the_person_s_icon(tmp_path):
    from medra.apps.book import AppBook
    from medra.maker.workspace import Workspace

    from tests.test_maker import settings

    cfg = settings(tmp_path)
    book = AppBook(cfg, today=date(2026, 10, 23))
    app = book.create("tracker", {"what": "Sueño"}, False, "es")["id"]
    (tmp_path / "job").mkdir()
    ws = Workspace(cfg, book, tmp_path / "job", library_reader(cfg), set(), app)
    ws.check()
    assert not any("app's own icon" in n for n in ws.notes), ws.notes
