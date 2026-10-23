"""Which of the builder's checks stop delivery, which only point a fault out, and which are off.

Every check the builder is held to beyond the walls has a name here and a setting that says its rule: `block` stops
delivery until it is fixed, `warn` points it out without stopping delivery, `off` leaves it out. The walls on a part
(docs/SANDBOX.md), the library's reader and the declared tools are not here: they keep the person safe or mean the app
would not show at all, so they always stop delivery.

`split` is the one function every check goes through, from app_check (the design and the widget's plan) and from app_look
(what the renders measured).
"""

from typing import Any

from medra.settings import Rule

# Each check, by name, and the setting that holds its rule.
CHECKS: dict[str, str] = {
    "theme": "app_maker_theme_ignored",
    "text_cut": "app_maker_text_cut",
    "contrast": "app_maker_contrast_check",
    "script": "app_maker_script_check",
    "sideways": "app_maker_sideways_check",
    "pictures": "app_pictures_check",
    "generic": "app_generic_check",
    "widget_fit": "app_maker_widget_fit_check",
    "icon_meaning": "app_icon_meaning_check",
}

Found = tuple[str, str]  # (the check that found it, what it found in words)


def rules_of(settings: Any) -> dict[str, Rule]:
    """The rule of every check, as the settings say it now."""
    return {check: getattr(settings, name) for check, name in CHECKS.items()}


def split(rules: dict[str, Rule], found: list[Found]) -> tuple[list[str], list[str]]:
    """What [found] comes to under [rules]: what stops delivery and what is only pointed out, each in the order found.
    A check with no rule stops delivery, so a check added without a setting is never silently off."""
    blocks: list[str] = []
    notes: list[str] = []
    for check, text in found:
        rule = rules.get(check, "block")
        if rule == "block":
            blocks.append(text)
        elif rule == "warn":
            notes.append(text)
    return blocks, notes
