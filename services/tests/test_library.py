"""The library index (medra/library.py): one entry per template a person may choose, carrying nothing but a description,
and the file the web page reads is always what the templates give."""

import json

import pytest

from medra.apps.template import load_templates
from medra.library import INDEX, LibraryEntry, build_index, entry_of, main, render

TEMPLATES = load_templates()
LISTED = {i: t for i, t in TEMPLATES.items() if t.listed and t.in_library}


def test_every_listed_template_is_an_entry_and_nothing_else_is():
    """A template tied to one person's system (in_library off) is not in the library."""
    index = build_index()
    assert [e.id for e in index.entries if e.source.startswith("template:")] == sorted(LISTED)
    assert "widget" not in {e.id for e in index.entries}, "a template with no app of its own is not offered"


@pytest.mark.parametrize("template_id", sorted(LISTED))
def test_each_entry_describes_its_template_and_points_at_it(template_id):
    template = LISTED[template_id]
    entry = entry_of(template)
    assert entry.source == f"template:{template_id}"
    assert entry.name["en"] == template.name
    assert entry.summary == template.description
    assert [s.name for s in entry.slots] == [p.name for p in template.params]
    assert entry.needs == template.tools
    assert entry.kind == ("widget" if template.view == "widget" else "app")


def test_names_come_in_every_language_a_template_has():
    for template in LISTED.values():
        entry = entry_of(template)
        for lang, locale in template.locales.items():
            if locale.name:
                assert entry.name[lang] == locale.name


def test_an_entry_copies_no_program_and_no_data():
    for template in LISTED.values():
        text = json.dumps(entry_of(template).model_dump(mode="json"), ensure_ascii=False)
        assert template.screen not in text and template.widget not in text
        assert "{{" not in text, "no placeholder of a program reaches the library"


def test_the_index_is_ordered_and_ids_are_unique():
    ids = [e.id for e in build_index().entries]
    assert ids == sorted(ids) and len(ids) == len(set(ids))


def test_an_unknown_field_is_refused():
    data = entry_of(next(iter(LISTED.values()))).model_dump()
    with pytest.raises(ValueError):
        LibraryEntry.model_validate({**data, "program": "root = Reply([])"})


def test_the_file_in_the_repository_is_what_the_templates_give():
    assert INDEX.exists(), "run `python -m medra.library` to write it"
    assert INDEX.read_text(encoding="utf-8") == render(build_index())
    assert main(["--check"]) == 0


def test_search_finds_by_words_and_leaves_out_what_does_not_match():
    from medra.library import search

    index = build_index()
    assert [e.id for e in search(index, "water")][:1] == ["hydration"]
    assert search(index, "zzzz-nothing") == []
    assert len(search(index, "", 3)) == 0, "an empty query is not a listing"


def test_the_generic_pieces_are_the_phones_kinds():
    """The kinds in GenericPieces.kt and the ones the library lists are the same."""
    from medra.library import GENERIC_PIECES

    kotlin = (INDEX.parents[3] / "apps/android/app/src/main/java/dev/medra/app/ui/home/GenericPieces.kt").read_text()
    kinds = {e.source.split(":")[1] for e in GENERIC_PIECES}
    assert f"listOf({', '.join(k.upper() for k in ['image', 'clock', 'text', 'counter'])})" in kotlin
    assert kinds == {"image", "clock", "text", "counter"}


def test_a_prompt_carries_its_text_in_each_language_and_nothing_else_does():
    from medra.library import PROMPTS

    for entry in build_index().entries:
        assert bool(entry.prompt) == (entry.kind == "prompt")
    for e in PROMPTS:
        assert e.source == f"prompt:{e.id.removeprefix('prompt-')}" and set(e.prompt) >= {"en", "es"}
        assert all(t.strip() for t in e.prompt.values())


def test_every_entry_that_is_not_a_prompt_says_what_to_ask_in_each_language():
    """The Copy button gives a whole request with real details, never just the entry's name."""
    for entry in build_index().entries:
        if entry.kind == "prompt":
            assert not entry.ask
            continue
        assert set(entry.ask) >= {"en", "es"}, f"{entry.id} has no example request in both languages"
        assert all(len(t) > 20 for t in entry.ask.values()), entry.id
