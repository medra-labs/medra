"""The templates are data, so the tests read every program they can make with the library's own reader."""

import re
from datetime import date

import pytest

from medra.apps.book import AppBook
from medra.apps.template import AppError, AppTemplate, fill, load_templates, resolve_params
from medra.check import library_check
from medra.settings import ROOT, Settings

TODAY = date(2026, 10, 18)
READER = library_check(Settings())

needs_reader = pytest.mark.skipif(READER is None, reason="needs Node and the bundled reader")


def settings(tmp_path) -> Settings:
    return Settings(apps_dir=tmp_path / "apps", notes_dir=tmp_path / "notes")


def faults(program: str) -> list[str]:
    return READER(f"```openui-lang\n{program}\n```")


def icons() -> set[str]:
    hero = next(line for line in (ROOT / "packages/library/generated/prompt.txt").read_text().splitlines() if line.startswith("Hero("))
    return set(re.findall(r'"([a-z-]+)"', hero.split("title:")[0]))


def test_the_templates_ship_and_validate():
    templates = load_templates()
    assert set(templates) == {"tracker", "checklist", "counter", "countdown", "weather", "live", "hydration", "meditation", "mood", "workout"}
    assert {t.id for t in templates.values() if t.kind == "live"} == {"weather", "live"}
    for t in templates.values():
        assert t.icon in icons(), f"{t.id} uses an icon the contract does not have"
        assert t.reads and t.keeps and t.unlocks and t.description and "\n" not in t.description


def test_every_template_has_spanish_words_for_everything_english_has():
    for t in load_templates().values():
        assert set(t.texts["es"]) == set(t.texts["en"]), t.id


@needs_reader
def test_the_reader_does_find_faults_so_a_clean_result_means_something():
    assert faults('root = Reply([r])\nr = Ring("half", "Water")')
    assert faults("root = Reply([r])\nr = Ring(0.5, \"Water\", \"1 / 2\")") == []


@needs_reader
@pytest.mark.parametrize("lang", ["en", "es", "fr"])
def test_every_program_of_every_template_passes_the_reader_with_its_defaults(tmp_path, lang):
    book = AppBook(settings(tmp_path), today=TODAY)
    for template in book.templates.values():
        made = book.create(template.id, {}, widget=True, lang=lang)
        assert faults(made["program"]) == [], (template.id, made["program"])
        assert faults(made["widget_program"]) == [], (template.id, made["widget_program"])


@needs_reader
def test_programs_still_pass_with_data_in_the_note_and_with_awkward_names(tmp_path):
    book = AppBook(settings(tmp_path), today=TODAY)
    awkward = 'He said "hi" \\ back, 100% [ok] {x}'
    made = {
        "tracker": book.create("tracker", {"what": awkward, "unit": 'kg"', "goal": 70, "mode": "latest"}, widget=True),
        "counter": book.create("counter", {"what": awkward, "goal": 3}, widget=True),
        "countdown": book.create("countdown", {"what": awkward, "date": "2026-10-01"}, widget=True),
        "checklist": book.create("checklist", {"what": awkward, "items": f'{awkward}, Pan, Pan, ,Leche'}, widget=True),
    }
    book.append(made["tracker"]["id"], {"value": "72,5"})
    book.append(made["tracker"]["id"], {"value": 71, "date": "2026-10-16"})
    for _ in range(3):
        book.append(made["counter"]["id"], {"value": 1})
    book.append(made["counter"]["id"], {"value": 1, "date": "2026-10-17"})
    book.append(made["countdown"]["id"], {"date": "2026-12-24"})
    book.append(made["checklist"]["id"], {"ticked": ["Pan"]})
    for template_id, app in made.items():
        now = book.get(app["id"])
        assert faults(now["program"]) == [], (template_id, now["program"])
        assert faults(now["widget_program"]) == [], (template_id, now["widget_program"])


def test_a_placeholder_with_nothing_behind_it_is_an_error():
    with pytest.raises(AppError):
        fill("root = Reply([{{data.nope}}])", params={}, data={}, words={}, app={})
    assert fill('t = Text({{param.a}})', params={"a": 'x"y'}, data={}, words={}, app={}) == 't = Text("x\\"y")'


def test_a_template_that_names_a_missing_param_or_word_is_refused():
    base = load_templates()["tracker"].model_dump()
    with pytest.raises(ValueError):
        AppTemplate.model_validate({**base, "title": "{nope}"})
    with pytest.raises(ValueError):
        AppTemplate.model_validate({**base, "screen": "root = Reply([{{param.nope}}])"})
    with pytest.raises(ValueError):
        AppTemplate.model_validate({**base, "screen": "root = Reply([{{text.nope}}])"})
    with pytest.raises(ValueError):
        AppTemplate.model_validate({**base, "texts": {"es": base["texts"]["es"]}})
    with pytest.raises(ValueError):
        AppTemplate.model_validate({**base, "entry": {"line": "- {date}", "fields": base["entry"]["fields"]}})


def test_params_are_checked_cut_and_given_their_defaults():
    t = load_templates()["tracker"]
    got = resolve_params(t, {"what": "  Peso\n\x00extra  ", "goal": "70,5 kg", "mode": "LATEST", "bogus": 1}, TODAY, 8)
    assert got == {"what": "Peso ext", "unit": "L", "unit_one": "L", "goal": 70.5, "mode": "latest"}
    assert resolve_params(t, None, TODAY, 80) == {"what": "Water", "unit": "L", "unit_one": "L", "goal": 0, "mode": "total"}
    assert resolve_params(t, None, TODAY, 80, lang="es")["what"] == "Agua"  # a default in the person's language
    for bad in ({"goal": "lots"}, {"goal": -1}, {"mode": "sometimes"}):
        with pytest.raises(AppError):
            resolve_params(t, bad, TODAY, 80)
    countdown = load_templates()["countdown"]
    assert resolve_params(countdown, None, TODAY, 80)["date"] == "2026-11-17"
    with pytest.raises(AppError):
        resolve_params(countdown, {"date": "next friday"}, TODAY, 80)
