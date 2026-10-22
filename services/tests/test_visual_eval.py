"""What the visual eval flags, over the whole table of kinds of answer it can get."""

import pytest

from evals.visual import judge

SCREEN = {"has_screen": True, "pieces": {"Card": 1}, "pictures": 1, "words_outside": 10, "valid": True, "unbarred": []}


def answer(**changes) -> dict:
    return {**SCREEN, **changes}


@pytest.mark.parametrize(
    ("expects", "m", "flags"),
    [
        ("picture", answer(), []),
        ("screen", answer(pictures=0), []),
        ("screen", answer(pieces={"Table": 1, "Compare": 1}), []),
        ("screen", answer(has_screen=False, pieces={}, pictures=0), ["no screen"]),
        ("picture", answer(has_screen=False, pieces={}, pictures=0), ["no screen"]),
        ("picture", answer(pictures=0), ["no picture"]),
        ("text", answer(has_screen=False, pieces={}, pictures=0, words_outside=12), []),
        ("text", answer(), ["screen for a short reply"]),
        ("either", answer(valid=False), ["invalid screen"]),
        ("screen", answer(unbarred=["Batería", "Precio"]), ["compare rows of figures without bars: Batería, Precio"]),
        ("screen", answer(words_outside=120), ["120 words outside the screen"]),
        ("text", answer(has_screen=False, pieces={}, pictures=0, words_outside=120), []),
        ("picture", answer(openable=3, opens=0), ["no @Open: 3 things to open"]),
        ("picture", answer(openable=3, opens=1), []),
        ("screen", answer(openable=0, opens=0), []),
    ],
)
def test_flags(expects: str, m: dict, flags: list[str]) -> None:
    assert judge(expects, m) == flags
