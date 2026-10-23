"""The builder's checks: one rule (maker/checks.py) for every check, each with a setting the phone can change."""

import pytest

from medra.maker.checks import CHECKS, rules_of, split
from medra.maker.render import Render, grounds, measure_js
from medra.maker.tools import blocking, measured, said
from medra.overrides import access, kind_of
from medra.settings import MakerMeasure, Settings


@pytest.mark.parametrize("check", sorted(CHECKS))
@pytest.mark.parametrize("rule", ["block", "warn", "off"])
def test_every_check_stops_delivery_points_out_or_is_left_out_by_its_setting(check, rule):
    settings = Settings(**{CHECKS[check]: rule})
    blocks, notes = split(rules_of(settings), [(check, "found")])
    assert (blocks, notes) == {"block": (["found"], []), "warn": ([], ["found"]), "off": ([], [])}[rule]


@pytest.mark.parametrize("check", sorted(CHECKS))
def test_every_check_s_setting_is_a_choice_the_phone_may_change(check):
    settings = Settings()
    name = CHECKS[check]
    kind = kind_of(Settings.model_fields[name].annotation)
    assert kind == "choice"
    assert access(name, kind, getattr(settings, name), settings).editable


def test_a_check_with_no_rule_stops_delivery():
    assert split({}, [("new", "found")]) == (["found"], [])


def test_every_threshold_of_the_measure_is_a_number_the_phone_may_change():
    settings = Settings()
    for field, info in MakerMeasure.model_fields.items():
        name = f"app_maker_measure.{field}"
        kind = kind_of(info.annotation)
        assert kind in ("number", "decimal"), name
        assert access(name, kind, getattr(settings.app_maker_measure, field), settings).editable, name


def test_the_grounds_are_read_from_medra_css_and_the_thresholds_reach_the_page():
    assert grounds() == {"light": "rgb(236, 238, 241)", "dark": "rgb(11, 12, 14)"}
    assert '"contrast": 3.1' in measure_js(MakerMeasure(contrast_min=3.1))


def faint(theme: str) -> Render:
    part = {"title": "P", "faults": ["error: x"], "measure": {"faint": ['p "a" has contrast 2.0:1'], "texts": 1, "cut": ["p \"b\" is below, cut by the part's height"]}}
    return Render("screen", theme, None, {"measure": {"width": 360, "overflowX": True}, "parts": [part]})


def test_a_check_that_is_off_is_left_out_of_what_a_render_says_and_of_what_blocks():
    renders = [faint("light")]
    assert {c for c, _ in measured(renders)} == {"sideways", "script", "contrast", "text_cut"}
    rules = {c: "block" for c in CHECKS} | {"contrast": "off", "sideways": "off"}
    found = blocking(renders, rules=rules)
    assert not any("faint" in f or "sideways" in f for f in found)
    assert any("text cut" in f for f in found)
    lines = said(renders[0], rules)
    assert not any("hard to read" in line or "sideways" in line for line in lines)
    assert any("hard to read" in line for line in said(renders[0]))
