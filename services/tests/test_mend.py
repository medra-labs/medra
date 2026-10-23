"""A fault with one obvious fix is fixed in the text, so the model is not asked to write the screen again (medra/mend.py).

The kinds come from what the reader reports (packages/library/src/check.ts, OpenUI's codes) for the library's pieces: most
fields that can be wrong are lists of values (an icon, an app, a tone, a variant), and the one fault seen on Jose's server
was an icon name in Row's `app`. Each kind is a row of the table, read by the real reader before and after."""

import shutil

import pytest

from medra.check import FENCE, library_check
from medra.mend import mend_program, statements
from medra.settings import Settings

SCHEMA = Settings().library_schema

# (kind, the statement as the model wrote it, as it is after the fix). None after means it has no obvious fix and is left.
TABLE = [
    ("an icon name in app moves to icon", 'water = Row("Agua", null, "1,5 l", "hoy", "neutral", "glass-water")', 'water = Row("Agua", null, "1,5 l", "hoy", "neutral", null, "glass-water")'),
    ("an app name in icon moves to app", 'mail = Row("Correo", null, null, null, null, null, "gmail")', 'mail = Row("Correo", null, null, null, null, "gmail", null)'),
    ("a value whose sibling is taken is left out", 'water = Row("Agua", null, null, null, null, "glass-water", "droplet")', 'water = Row("Agua", null, null, null, null, null, "droplet")'),
    ("a tone outside the list is left out", 'badge = Badge("Nuevo", "purple")', 'badge = Badge("Nuevo")'),
    ("an invalid optional value in the middle becomes null", 'row = Row("A", null, "b", "c", "purple", "gmail")', 'row = Row("A", null, "b", "c", null, "gmail")'),
    ("an icon outside the list inside an item is left out", 'car = Carousel([{title: "A", icon: "nube-rara"}, {title: "B"}], "tiles")', 'car = Carousel([{title: "A"}, {title: "B"}], "tiles")'),
    ("a key in the middle of an item is left out", 'car = Carousel([{title: "A", icon: "nube-rara", text: "x"}, {title: "B"}])', 'car = Carousel([{title: "A", text: "x"}, {title: "B"}])'),
    ("a number written as text becomes a number", 'sleep = Stat("Sueño", "6.9 h", null, null, "8")', 'sleep = Stat("Sueño", "6.9 h", null, null, 8)'),
    ("a number for a text becomes text", 'sleep = Stat("Sueño", 6.9)', 'sleep = Stat("Sueño", "6.9")'),
    ("arguments past the last are dropped", 'intro = Text("Hoy", false, false, "extra")', 'intro = Text("Hoy", false, false)'),
    ("a required value with no obvious fix is left", 'bars = Bars("muchos")', None),
    ("an unknown piece is left", "chart = Chart([1, 2])", None),
]


def program(statement: str) -> str:
    name = statement.split("=", 1)[0].strip()
    return f'root = Reply([intro0, {name}])\nintro0 = Text("Hola")\n{statement}\n'


needs_reader = pytest.mark.skipif(shutil.which("node") is None or not Settings().check_script.exists(), reason="needs Node and the bundled reader")


@needs_reader
@pytest.mark.parametrize("kind,written,fixed", TABLE, ids=[row[0] for row in TABLE])
def test_each_kind_of_fault_with_one_obvious_fix_is_fixed_in_place(kind, written, fixed):
    check = library_check(Settings())
    before = check.read(program(written))
    assert before["errors"], f"{kind}: the reader finds no fault in the table's example"
    mended = mend_program(program(written), before["errors"], SCHEMA)
    if fixed is None:
        assert mended == program(written)
        return
    assert mended == program(fixed)
    after = check.read(mended)
    assert after["errors"] == [] and after["unresolved"] == []


@needs_reader
def test_a_value_reached_through_another_statement_is_fixed_where_it_is_written():
    text = 'root = Reply([car])\nitems = [{title: "C", icon: "nope"}, {title: "D"}]\ncar = Carousel(items, "poster")\n'
    check = library_check(Settings())
    mended = mend_program(text, check.read(text)["errors"], SCHEMA)
    assert 'items = [{title: "C"}, {title: "D"}]' in mended and check.read(mended)["errors"] == []


@needs_reader
def test_review_fixes_the_answer_and_gives_back_what_the_model_must_correct():
    check = library_check(Settings())
    text = 'Tu día.\n```openui-lang\nroot = Reply([water, ghost])\nwater = Row("Agua", null, "1,5 l", "hoy", "neutral", "glass-water")\n```\nAsí va.'
    fixed, faults = check.review(text)
    assert fixed.startswith("Tu día.\n```openui-lang\n") and fixed.endswith("```\nAsí va.")
    assert 'null, "glass-water")' in fixed
    assert faults == ["ghost is used but never defined"]
    assert library_check(Settings(screen_mend=False)).review(text) == (text, ['water (Row): field "/app" expects one of ["whatsapp", "gmail", "calendar", "maps", "moodle", "telegram"] but got "glass-water"', "ghost is used but never defined"])


@needs_reader
def test_corrected_statements_replace_the_ones_of_the_same_name():
    check = library_check(Settings())
    text = 'Hola.\n```openui-lang\nroot = Reply([a, b])\na = Text("uno")\nb = Bars("x")\n```\nFin.'
    merged = check.merge(text, '```openui-lang\nb = Bars([1, 2], "x", ["l", "m"])\nc = Text("nuevo")\n```')
    block = FENCE.search(merged).group(1)
    assert merged.startswith("Hola.\n```openui-lang\n") and merged.endswith("```\nFin.")
    assert statements(block)["b"].name == "Bars" and 'Bars([1, 2], "x", ["l", "m"])' in block and 'a = Text("uno")' in block
    # What the root does not reach is dropped, as OpenUI's merge does.
    assert "nuevo" not in block
    assert check.merge(text, "   ") is None


def test_the_reader_of_the_text_keeps_strings_operators_and_lines_apart():
    named = statements('root = Reply([a, b])\na = Text("x, (y)" + $name)\nb = Row("t", @ToAssistant("go"), "a\\"b")\n$name = "z"')
    assert set(named) == {"root", "a", "b", "$name"}
    assert type(named["a"]).__name__ == "Call" and type(named["a"].args[0]).__name__ == "Opaque"
    assert named["b"].args[2].value == 'a"b'


def test_without_the_reader_the_row_and_app_fault_is_still_fixed_from_its_error():
    text = 'root = Reply([water])\nwater = Row("Agua", null, "1,5 l", "hoy", "neutral", "glass-water")\n'
    error = {"code": "type-mismatch", "component": "Row", "path": "/app", "statement": "water", "message": "..."}
    assert mend_program(text, [error], SCHEMA).endswith('"neutral", null, "glass-water")\n')
    # An error the text does not match changes nothing.
    assert mend_program(text, [{**error, "statement": "nowhere"}], SCHEMA) == text
