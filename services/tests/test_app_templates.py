"""The templates are data, so the tests read every program they can make with the library's own reader."""

import re
from datetime import date

import pytest

from medra.icons import drawable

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
    """The icons a piece can draw: every Lucide icon of the release the phone draws (the contract's `Icon`)."""
    return set(drawable())


def test_the_templates_ship_and_validate():
    templates = load_templates()
    panel = {"sleep", "workouts", "code", "home", "correlations"}
    assert set(templates) == {"tracker", "checklist", "counter", "countdown", "weather", "live", "hydration", "meditation", "mood", "workout", "canvas", "alarm-clock", "filled", "widget", *panel}
    assert {t.id for t in templates.values() if t.kind == "live"} == {"weather", "live", "filled", "widget", *panel}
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


# What each sector's widget template on the phone reads from the widget program (services/skills/app-maker/references/widgets.md):
# the key figure first, then what the larger sizes add. The phone reads pieces by kind, so the order of kinds matters.
WIDGET_PIECES = {
    "filled": ["Sandbox"],
    "widget": ["Sandbox"],
    "hydration": ["Ring", "Text", "Stat", "Bars", "Button"],
    "counter": ["Ring", "Stat", "Bars", "Button"],
    "meditation": ["Stat", "Stat", "Bars"],
    "mood": ["Ring", "Stat", "Bars"],
    "workout": ["Stat", "Text", "Bars"],
    "tracker": ["Ring", "Text", "Line"],
    "countdown": ["Ring", "Stat", "Text"],
    "checklist": ["Ring", "Checklist"],
    "weather": ["Sandbox"],
    "live": ["Stat"],
    "canvas": ["Stat", "Text"],
    "alarm-clock": ["Stat", "Text"],
    "sleep": ["Stat", "Bars"],
    "workouts": ["Stat", "Bars"],
    "code": ["Stat", "Bars"],
    "home": ["Stat", "Stat"],
    "correlations": ["Text"],
}


def test_every_widget_program_carries_what_its_sector_template_draws():
    for template in load_templates().values():
        # A program's $variables (the weather's $style) come before its root.
        root, *lines = [line for line in template.widget.splitlines() if not line.startswith("$")]
        names = re.findall(r"\w+", root.split("Reply", 1)[1])
        kinds = {line.split(" = ", 1)[0]: line.split(" = ", 1)[1].split("(", 1)[0] for line in lines}
        assert [kinds[n] for n in names] == WIDGET_PIECES[template.id], template.id


@needs_reader
def test_a_mood_widget_colours_only_the_days_with_a_mood(tmp_path):
    book = AppBook(settings(tmp_path), today=TODAY)
    made = book.create("mood", {}, widget=True, lang="es")
    book.append(made["id"], {"mood": "Genial"})
    program = book.get(made["id"])["widget_program"]
    assert faults(program) == []
    assert 'Ring(1, "Genial"' in program
    assert "[0, 0, 0, 0, 0, 0, 1]" in program
