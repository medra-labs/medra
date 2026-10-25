"""Counts in the person's words (medra/plural.py), and every default text that shows a count says each form."""


import pytest

from medra.plural import plural
from medra.settings import Settings

ANSWERS = "Dejaste {n, plural, one {# respuesta} other {# respuestas}} antes del final"


@pytest.mark.parametrize(
    ("text", "values", "said"),
    [
        (ANSWERS, {"n": 1}, "Dejaste 1 respuesta antes del final"),
        (ANSWERS, {"n": 2}, "Dejaste 2 respuestas antes del final"),
        (ANSWERS, {"n": 0}, "Dejaste 0 respuestas antes del final"),
        ("{n, plural, =0 {Ninguna} one {Una} other {# veces}}", {"n": 0}, "Ninguna"),
        ("{n, plural, one {once} other {# times}} today", {"n": 1}, "once today"),
        # Other placeholders are left for str.format, and a block without its number is left as it is.
        ("{count, plural, one {# vez} other {# veces}} en {place}", {"count": 3}, "3 veces en {place}"),
        ("{n, plural, one {# vez} other {# veces}}", {}, "{n, plural, one {# vez} other {# veces}}"),
        ("{n, plural, one {# vez} other {# veces}", {"n": 2}, "{n, plural, one {# vez} other {# veces}"),
        ("Sin cuenta", {"n": 2}, "Sin cuenta"),
    ],
)
def test_a_count_takes_the_form_its_number_needs(text, values, said):
    assert plural(text, values) == said


def test_every_reason_with_a_count_says_its_forms():
    # "1 respuestas" and "1 veces" were shown on "Lo que sé de ti": a count beside a fixed plural noun.
    reasons = Settings().form.reasons
    for signal, words in reasons.items():
        for language, text in words.items():
            assert "{n}" not in text, f"{signal}.{language} shows a count without its forms: {text}"
    assert plural(reasons["answer_cut"]["es"], {"n": 1}) == "Dejaste 1 respuesta antes del final"
    assert plural(reasons["answer_cut"]["es"], {"n": 3}) == "Dejaste 3 respuestas antes del final"
    assert plural(reasons["asked_shorter"]["es"], {"n": 1}) == "Pediste más corto 1 vez"
    assert plural(reasons["asked_shorter"]["en"], {"n": 1}) == "You asked for shorter once"


def test_a_learned_fact_says_its_forms():
    from medra.learning.facts import said_from
    from medra.settings import _learning_words

    words = _learning_words()["es"]
    assert said_from({"evidence": 1, "kind": "sleep"}, words) == "de 1 noche"
    assert said_from({"evidence": 2, "kind": "routine"}, words) == "de 2 visitas"
