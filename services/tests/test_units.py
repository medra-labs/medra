"""One unit per figure, chosen by one function (apps/units.py), over every kind of unit an app can have."""

from datetime import date

import pytest

from medra.apps.book import AppBook
from medra.apps.units import amount, amounts, converted, written
from medra.settings import AppWords, Settings

ES = AppWords(decimal_point=",")


@pytest.mark.parametrize(
    "value, unit, shown",
    [
        (1330, "ml", (1.33, "L")),
        (250, "ml", (250, "ml")),
        (1000, "ml", (1, "L")),
        (0.25, "L", (250, "ml")),
        (2, "L", (2, "L")),
        (2, "litros", (2, "L")),
        (1500, "g", (1.5, "kg")),
        (0.8, "kg", (800, "g")),
        (12000, "m", (12, "km")),
        (0.4, "km", (400, "m")),
        (0, "L", (0, "ml")),
        (3, "vasos", (3, "vasos")),
        (12, "oz", (12, "oz")),
        (7, "", (7, "")),
    ],
)
def test_each_figure_is_written_in_the_step_it_reads_best_in(value, unit, shown):
    assert written(value, unit) == shown


@pytest.mark.parametrize(
    "current, goal, params, text",
    [
        # Agua in the audit: logged in ml against a goal in L. Each figure says one unit, the same for both.
        (1330, 2000, {"unit": "ml"}, "1,33 / 2 L"),
        (1.33, 2, {"unit": "L"}, "1,33 / 2 L"),
        # Too small to share the goal's step: each figure says its own unit.
        (0.25, 2, {"unit": "L"}, "250 ml / 2 L"),
        (0, 2, {"unit": "L"}, "0 / 2 L"),
        (3, 8, {"unit": "vasos", "unit_one": "vaso"}, "3 / 8 vasos"),
        (1, 1, {"unit": "vasos", "unit_one": "vaso"}, "1 / 1 vaso"),
        (5, 10, {"unit": "km"}, "5 / 10 km"),
    ],
)
def test_a_figure_against_its_goal_never_mixes_units(current, goal, params, text):
    assert amounts(current, goal, params, ES) == text


def test_one_figure_and_a_unit_it_does_not_know():
    assert amount(1330, {"unit": "ml"}, ES) == "1,33 L"
    assert amount(1, {"unit": "vasos", "unit_one": "vaso"}, ES) == "1 vaso"
    assert amount(4, {"unit": ""}, ES) == "4"


@pytest.mark.parametrize(
    "value, given, unit, stored",
    [(330, "ml", "L", 0.33), (0.5, "L", "ml", 500), (2, "kg", "g", 2000), (330, "ml", "kg", 330), (3, "vasos", "L", 3), (3, None, "L", 3), (5, "ml", "vasos", 5)],
)
def test_a_value_logged_in_another_unit_is_kept_in_the_apps(value, given, unit, stored):
    assert converted(value, given, unit) == stored


def test_an_app_in_litres_shows_a_log_in_millilitres_in_litres(tmp_path):
    cfg = Settings(apps_dir=tmp_path / "apps", notes_dir=tmp_path / "notes", agents_dir=tmp_path / "agents")
    book = AppBook(cfg, today=date(2026, 10, 19))
    book.create("tracker", {"what": "Agua", "goal": 2, "unit": "L"}, False, "es")
    after = book.append("agua", {"value": 1330, "unit": "ml"})
    summary = after["data"]["summary"]
    assert after["data"]["entries"][-1]["value"] == 1.33
    assert summary["ring_sub"] == "1,33 / 2 L" and summary["current_text"] == "1,33 L"
