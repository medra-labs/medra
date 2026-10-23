"""Which icon says what, and when an icon says the opposite of its words.

One map (`app_icon_meanings`) holds, for each meaning, the Lucide icons that say it (preferred first) and the words that
say it in the languages Medra speaks. Everything that picks or judges an icon by meaning goes through here:

- `icon_for`: the icon for a meaning, the first one a piece can draw. The weather app picks its sky by it.
- `meanings_in`: what a piece's words say, as meaning keys. A chance of rain next to a percentage ("lluvia 0 %") is a
  chance, not the sky, so it never reads as rain; a chance of 0 reads as `no_rain`.
- `icon_faults`: the pieces whose icon clearly contradicts their words, for the builder's `icon_meaning` check. It is
  conservative: an icon is judged only when the words say something the map knows, and it is never a fault when the
  icon is one of the icons of anything the words say.
- `app_icon_faults`: the same check on the app's own icon, against its name and its plan's subject. Only the map's
  `subjects` are judged (what an app can be about: water, sleep...), and only two clear cases: the icon is another
  subject's (a glass for a sleep app), or it is still its template's icon (a tracker's notebook for a sleep app). An icon
  the map or the Lucide set ties to the subject (its tags, or the family of the subject's icons) is never a fault.
"""

import re
import unicodedata
from collections.abc import Collection
from functools import cache
from typing import Any

from medra.apps.icons import canonical
from medra.apps.icons import index as lucide_index
from medra.maker.pieces import Evaluator
from medra.maker.words import say
from medra.settings import IconMeanings


# The props of a piece (or an item of one) that hold its words, in the order a fault names them.
TEXT_KEYS = ("title", "label", "name", "text", "meta", "role")

NUMBER = r"(\d+(?:[.,]\d+)?)\s*%"


@cache
def drawable() -> frozenset[str]:
    """The icons the catalogue pieces can draw: every icon of the Lucide release the phone draws, and the old names that
    still mean one (apps/lucide.json, the same index as the contract's `Icon`), less the send arrow a row cannot lead with."""
    found = lucide_index()
    return frozenset({*found["icons"], *found["aliases"]} - {"arrow-up"})


def icon_for(meanings: IconMeanings, key: str, allowed: Collection[str] | None = None) -> str | None:
    """The icon for the meaning [key]: the first of its icons in [allowed] (any icon when None), or None."""
    return next((icon for icon in meanings.icons.get(key, []) if allowed is None or icon in allowed), None)


def fold(text: str) -> str:
    """Lower case and without accents, so "Precipitación" and "precipitacion" match. Words and labels are both folded."""
    plain = unicodedata.normalize("NFKD", text)
    return "".join(c for c in plain if not unicodedata.combining(c)).lower()


def alternation(phrases: Collection[str]) -> str:
    return "|".join(re.escape(fold(p)) for p in sorted(phrases, key=len, reverse=True) if p.strip())


def chances(text: str, meanings: IconMeanings) -> tuple[str, list[float]]:
    """The chances of rain in [text] (folded), and the text without them: "lluvia 0 %", "0 % de lluvia", "rain: 10%"."""
    words = alternation(meanings.chance_words)
    if not words:
        return text, []
    found: list[float] = []

    def take(match: re.Match[str]) -> str:
        found.append(float(match.group("n").replace(",", ".")))
        return " "

    after = re.compile(rf"(?<!\w)(?:{words})(?:\s+de)?\s*[:·-]?\s*(?<![\d.,])(?P<n>\d+(?:[.,]\d+)?)\s*%")
    before = re.compile(rf"(?<![\d.,])(?P<n>\d+(?:[.,]\d+)?)\s*%\s*(?:(?:de|of)\s+)?(?:{words})(?!\w)")
    text = after.sub(take, text)
    text = before.sub(take, text)
    return text, found


def meanings_in(text: str, meanings: IconMeanings) -> set[str]:
    """The meanings [text] says, by the map's words, matched whole and longest first ("algo nuboso" is partly cloudy,
    not cloudy)."""
    rest, rain = chances(fold(text), meanings)
    out = {"no_rain"} if any(c == 0 for c in rain) else set()
    by_phrase = {fold(p): key for key, phrases in meanings.words.items() for p in phrases if p.strip()}
    if by_phrase:
        pattern = re.compile(rf"(?<!\w)(?:{alternation(by_phrase)})(?!\w)")
        out |= {by_phrase[m.group(0)] for m in pattern.finditer(rest)}
    return out


def contradicted(icon: str, said: set[str], meanings: IconMeanings) -> set[str]:
    """The meanings of [said] that [icon] clearly contradicts, or nothing. An icon of anything the words say is never
    a contradiction; otherwise it contradicts a meaning when the known mismatches say so, or when it is the icon of
    another meaning of the same exclusive group and of none the words say there."""
    if not said or any(icon in meanings.icons.get(m, []) for m in said):
        return set()
    out = said & set(meanings.mismatches.get(icon, []))
    for group in meanings.exclusive:
        mine = said & set(group)
        owners = {m for m in group if icon in meanings.icons.get(m, [])}
        if mine and owners and not owners & mine:
            out |= mine
    return out


def iconed(tree: Any) -> list[tuple[str, str, str]]:
    """Every piece, or item of a piece, that has an icon, as (piece, icon, its words), from the reader's tree with its
    figures filled. A list over entries is not known until the data is there, so it is left out."""
    out: list[tuple[str, str, str]] = []

    def take(piece: str, values: dict[str, Any]) -> None:
        icon = values.get("icon")
        words = [str(values[k]).strip() for k in TEXT_KEYS if isinstance(values.get(k), str | int | float) and str(values[k]).strip()]
        if isinstance(icon, str) and icon and words:
            out.append((piece, icon, " · ".join(words)))

    def walk(node: Any, piece: str) -> None:
        if isinstance(node, list):
            for n in node:
                walk(n, piece)
        elif isinstance(node, dict):
            if node.get("type") == "element":
                name = str(node.get("typeName") or "")
                props = node.get("props") or {}
                take(name, props)
                for value in props.values():
                    walk(value, name)
            else:
                take(f"{piece} item" if piece else "item", node)
                for value in node.values():
                    walk(value, piece)

    walk(Evaluator({}).value(tree), "")
    return out


def icon_faults(tree: Any, meanings: IconMeanings, words: dict[str, str] | None = None, allowed: Collection[str] | None = None) -> list[str]:
    """The pieces of [tree] whose icon clearly contradicts their words, each with the icon that would say them, in
    [words] (prompts.app_maker_texts)."""
    faults: list[str] = []
    for piece, icon, text in iconed(tree):
        wrong = contradicted(icon, meanings_in(text, meanings), meanings)
        if not wrong:
            continue
        better = sorted({i for m in wrong if (i := icon_for(meanings, m, allowed or None))})
        fix = say(words, "icon_use", icons=", ".join(better)) if better else say(words, "icon_drop")
        faults.append(say(words, "icon_meaning", piece=piece, text=text, icon=icon, meanings=", ".join(sorted(wrong)), fix=fix))
    return faults


def tokens(text: str) -> set[str]:
    """The words of [text], folded, as Lucide's names and tags are split."""
    return {w for w in re.split(r"[^a-z0-9]+", fold(text)) if len(w) > 2}


def ties(icon: str, key: str, meanings: IconMeanings) -> bool:
    """Whether the Lucide set ties [icon] to the meaning [key]: one of its tags or name words is a word of the meaning
    (bed: sleep), or it is of the family of the meaning's icons (moon-star beside moon, bed-single beside bed)."""
    name = canonical(icon) or icon
    own = set(name.split("-")) | {w for tag in lucide_index()["icons"].get(name, []) for w in tokens(tag)}
    said = tokens(key.replace("_", " ")) | {w for phrase in meanings.words.get(key, []) for w in tokens(phrase)}
    family = {part for i in meanings.icons.get(key, []) for part in i.split("-")}
    return bool(own & (said | family))


def app_icon_faults(
    icon: str | None,
    about: Collection[str],
    template_icon: str | None,
    meanings: IconMeanings,
    words: dict[str, str] | None = None,
    allowed: Collection[str] | None = None,
) -> list[str]:
    """The app's own [icon] when it clearly contradicts what the app is about, judged from [about] (its name and its plan's
    subject) and the icon of the template it was started from, with the icon that would say it, in [words]."""
    if not icon:
        return []
    texts = [t for t in about if t and t.strip()]
    said = set().union(*(meanings_in(t, meanings) for t in texts)) & set(meanings.subjects) if texts else set()
    if not said or any(icon in meanings.icons.get(m, []) or ties(icon, m, meanings) for m in said):
        return []
    others = sorted(m for m in meanings.subjects if m not in said and icon in meanings.icons.get(m, []))
    if others:
        why = say(words, "app_icon_other", meanings=", ".join(others))
    elif template_icon and icon == template_icon:
        why = say(words, "app_icon_template")
    else:
        return []
    better = sorted({i for m in said if (i := icon_for(meanings, m, allowed or None))})
    fix = say(words, "icon_use", icons=", ".join(better)) if better else say(words, "app_icon_search")
    return [say(words, "app_icon_meaning", icon=icon, about=" · ".join(texts), meanings=", ".join(sorted(said)), why=why, fix=fix)]


def icon_lines(meanings: IconMeanings, allowed: Collection[str] | None = None) -> str:
    """The map as the app maker reads it: each meaning and the icon a piece can draw for it."""
    shown = [f"{key} {icon}" for key in meanings.icons if (icon := icon_for(meanings, key, allowed or None))]
    return "; ".join(shown)
