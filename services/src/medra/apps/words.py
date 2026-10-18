"""How an app writes a figure, a unit, a date and its own name in the person's language.

The screen shows "1 vaso" and "2 vasos", "1,5 L", "18 oct" and "Lista de la compra": the figures are worked out
here, in the backend, and reach the program as plain texts.
"""

import re
from datetime import date

from medra.settings import AppWords, Settings


def app_words(settings: Settings, lang: str) -> AppWords:
    """The shared words in [lang], English when there are none."""
    return settings.app_words.get(lang) or settings.app_words.get("en") or AppWords()


def number(value: float, words: AppWords) -> str:
    """A figure the way a person writes it: 2, 2.5 or 2,5, 72.35."""
    text = str(int(value)) if float(value).is_integer() else f"{value:.2f}".rstrip("0").rstrip(".")
    return text.replace(".", words.decimal_point)


def is_one(value: float) -> bool:
    return abs(float(value)) == 1


def counted(value: float, one: str, many: str, words: AppWords) -> str:
    """A figure with the word that agrees with it: "1 vaso", "2 vasos", "1,5 L". A word left empty leaves the figure alone."""
    word = one if is_one(value) and one else many
    return f"{number(value, words)} {word}".strip()


VOWELS = "aeiouáéíóú"


def singular_of(unit: str, lang: str) -> str:
    """The singular of a plural unit, for when nobody named it: "vasos" is "vaso", "glasses" is "glass".

    It is a guess that covers the usual cases in Spanish and English. A short unit ("L", "km", "kg"), a unit that
    is not a plural and a language without a rule here come back as they are."""
    word = unit.strip()
    if " " in word:  # "vasos de agua", "glasses of water": the first word carries the number
        first, rest = word.split(" ", 1)
        return f"{singular_of(first, lang)} {rest}"
    lower = word.lower()
    if len(lower) < 4 or not lower.endswith("s"):
        return word
    if lang == "es":
        if lower.endswith("ces"):
            return word[:-3] + "z"  # veces, luces
        if lower.endswith("ones"):
            return word[:-4] + "ón"  # flexiones, sesiones
        if lower[-2] == "e" and lower[-3] not in VOWELS and lower[-3] in "lrnd":
            return word[:-2]  # papeles, flores, ciudades
        return word[:-1]  # vasos, litros, horas, páginas
    if lang == "en":
        if lower.endswith("ies") and lower[-4] not in VOWELS:
            return word[:-3] + "y"  # cherries
        if re.search(r"(ss|x|ch|sh)es$", lower):
            return word[:-2]  # glasses, boxes
        if lower.endswith("ss"):
            return word
        return word[:-1]  # cups, steps, pages
    return word


def short_date(day: date, today: date, words: AppWords) -> str:
    """A date as a person says it: "18 oct", "Oct 18", with the year only when it is not this year."""
    months = [m.strip() for m in words.months.split(",")]
    month = months[day.month - 1] if len(months) == 12 else day.strftime("%b")
    pattern = words.short_date if day.year == today.year else words.long_date
    return pattern.format(day=day.day, month=month, year=day.year)


def when(day: date, today: date, words: AppWords) -> str:
    """"today", "yesterday" or a short date."""
    if day == today:
        return words.today
    if (today - day).days == 1:
        return words.yesterday
    return short_date(day, today, words)


def capital(text: str) -> str:
    return text[:1].upper() + text[1:]


def natural_name(text: str, leading_words: list[str]) -> str:
    """What the app is about, as a name: "la lista de la compra" is "Lista de la compra", "agua" is "Agua"."""
    name = text.strip()
    leading = {w.lower() for w in leading_words}
    while True:
        first, _, rest = name.partition(" ")
        if first.lower() in leading and rest.strip():
            name = rest.strip()
            continue
        break
    return capital(name)
