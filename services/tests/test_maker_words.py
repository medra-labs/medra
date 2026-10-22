"""The app maker's words are settings (maker/words.py): every one the code asks for exists, and one can be changed alone."""

import re
from pathlib import Path

from medra.maker.words import TEXTS, TITLES, TOOLS, say
from medra.overrides import access, kind_of
from medra.settings import Settings

MAKER = Path(__file__).parents[1] / "src" / "medra" / "maker"


def asked_for(pattern: str) -> set[str]:
    found: set[str] = set()
    for file in MAKER.glob("*.py"):
        found |= set(re.findall(pattern, file.read_text()))
    return found


def test_every_text_the_code_asks_for_has_a_default():
    keys = asked_for(r"""(?:say\([^,()]+|self\.said\()\s*,?\s*"([a-z_]+)\"""")
    keys |= {f"design_{k}" for k in ("kind", "feel", "interaction", "life", "structure")}
    assert keys, "the pattern found nothing"
    assert keys <= set(TEXTS), keys - set(TEXTS)


def test_every_tool_the_code_names_has_a_description_and_a_title():
    named = asked_for(r"""tools_words\["([a-z_.]+)"\]""") | asked_for(r"""tool\("(app_[a-z]+)\"""")
    named |= {f"plan_write.design.{k}" for k in ("feel", "interaction", "life", "structure")}
    assert named <= set(TOOLS), named - set(TOOLS)
    assert {n for n in named if "." not in n} <= set(TITLES)


def test_one_text_changed_in_medra_toml_leaves_the_others_as_they_were():
    s = Settings.model_validate({"prompts": {"app_maker_texts": {"no_apps": "Nada aún."}, "app_maker_tools": {"app_check": "Check it."}}, "app_maker_titles": {"app_new": {"en": "Starting"}}})
    assert s.prompts.app_maker_texts["no_apps"] == "Nada aún."
    assert s.prompts.app_maker_texts["delivered"] == TEXTS["delivered"]
    assert s.prompts.app_maker_tools["app_check"] == "Check it."
    assert s.prompts.app_maker_tools["app_deliver"] == TOOLS["app_deliver"]
    assert s.app_maker_titles["app_new"] == {"en": "Starting"}
    assert s.app_maker_titles["app_look"] == TITLES["app_look"]


def test_the_words_are_shown_on_the_phone_and_changed_on_the_server():
    s = Settings()
    for name in ("prompts.app_maker_texts", "prompts.app_maker_tools", "app_maker_titles"):
        owner, field = (s.prompts, name.split(".")[1]) if name.startswith("prompts.") else (s, name)
        info = type(owner).model_fields[field]
        allowed = access(name, kind_of(info.annotation), getattr(owner, field), s)
        assert not allowed.editable and allowed.reason in ("complex", "server")


def test_a_brace_in_a_text_stays_a_brace():
    assert "{{part.<name>}}" in say(None, "part_name")
