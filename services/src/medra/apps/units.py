"""Amounts with a unit, as an app shows them: one function picks the unit each figure is written in.

An app keeps its figures in its own unit (`params.unit`: "ml", "L", "kg", "vasos"). A unit Medra knows the size of
(volume, mass, length) is written in the step that reads best: 1330 ml is "1,33 L", 0,25 L is "250 ml". A figure and
its goal side by side share one unit when they can ("1,33 / 2 L"); when they cannot, each says its own ("250 ml / 2 L"),
so a figure never borrows the unit of the one next to it. A unit Medra does not know ("vasos") is left as it is, with
the word that agrees with the figure.

What is logged in another unit than the app's ({"value": 330, "unit": "ml"} in an app in L) is converted to the app's.
"""

from typing import Any

from medra.apps.words import counted, number
from medra.settings import AppWords

# Each family's units, by the size of one in the family's smallest, and the steps a figure is written in, smallest first.
FAMILIES: dict[str, dict[str, float]] = {
    "volume": {"ml": 1, "cl": 10, "dl": 100, "l": 1000},
    "mass": {"g": 1, "kg": 1000},
    "length": {"m": 1, "km": 1000},
}
STEPS: dict[str, list[str]] = {"volume": ["ml", "l"], "mass": ["g", "kg"], "length": ["m", "km"]}
# How a unit is written, when it is not its own key.
WRITTEN = {"l": "L"}
# The words people write for a unit, in the languages Medra speaks.
ALIASES = {
    "litro": "l", "litros": "l", "litre": "l", "litres": "l", "liter": "l", "liters": "l", "lt": "l", "lts": "l",
    "mililitro": "ml", "mililitros": "ml", "millilitre": "ml", "millilitres": "ml", "milliliter": "ml", "milliliters": "ml",
    "gramo": "g", "gramos": "g", "gram": "g", "grams": "g", "gr": "g",
    "kilo": "kg", "kilos": "kg", "kilogramo": "kg", "kilogramos": "kg", "kilogram": "kg", "kilograms": "kg",
    "metro": "m", "metros": "m", "metre": "m", "metres": "m", "meter": "m", "meters": "m",
    "kilómetro": "km", "kilómetros": "km", "kilometro": "km", "kilometros": "km", "kilometre": "km", "kilometres": "km", "kilometer": "km", "kilometers": "km",
}


def known(unit: str | None) -> tuple[str, str] | None:
    """The family and the key of [unit] ("L" is volume, "l"), or None for a unit Medra does not know the size of."""
    key = (unit or "").strip().lower().rstrip(".")
    key = ALIASES.get(key, key)
    for family, units in FAMILIES.items():
        if key in units:
            return family, key
    return None


def written(value: float, unit: str | None) -> tuple[float, str]:
    """[value] in [unit] as it is best written: the figure and the unit, in the largest step it is at least one of
    (1330 ml is 1.33 L, 0.25 L is 250 ml). A unit Medra does not know comes back as it is."""
    found = known(unit)
    if found is None:
        return value, (unit or "").strip()
    family, key = found
    if value == 0:
        return 0, WRITTEN.get(key, key)  # nothing yet reads in the app's own unit: "0 L", not "0 ml"
    base = value * FAMILIES[family][key]
    steps = STEPS[family]
    step = next((s for s in reversed(steps) if abs(base) >= FAMILIES[family][s]), steps[0])
    return round(base / FAMILIES[family][step], 2), WRITTEN.get(step, step)


def amount(value: float, params: dict[str, Any], words: AppWords) -> str:
    """One figure of an app with its unit, as written() picks it: "1,33 L", "250 ml", "3 vasos"."""
    unit = str(params.get("unit", "") or "")
    if known(unit) is None:
        return counted(value, str(params.get("unit_one", "")) or unit, unit, words)
    shown, step = written(value, unit)
    return f"{number(shown, words)} {step}"


def amounts(current: float, goal: float, params: dict[str, Any], words: AppWords) -> str:
    """A figure against its goal: one unit for both when they share it ("1,33 / 2 L"), each its own when they do not
    ("250 ml / 2 L"). A unit Medra does not know is said once, after the goal ("3 / 8 vasos")."""
    unit = str(params.get("unit", "") or "")
    if known(unit) is None:
        return f"{number(current, words)} / {amount(goal, params, words)}"
    (c, cu), (g, gu) = written(current, unit), written(goal, unit)
    if cu == gu or current == 0:
        return f"{number(c if cu == gu else 0, words)} / {number(g, words)} {gu}"
    return f"{number(c, words)} {cu} / {number(g, words)} {gu}"


def converted(value: float, given: str | None, unit: str | None) -> float:
    """[value] in the unit [given], in the app's [unit]: 330 ml in an app in L is 0.33. The same value when either unit
    is not known, or they measure different things."""
    a, b = known(given), known(unit)
    if not given or a is None or b is None or a[0] != b[0]:
        return value
    return round(value * FAMILIES[a[0]][a[1]] / FAMILIES[b[0]][b[1]], 6)
