"""How the apps eval answers each kind of question a build asks on the way, over the whole table of kinds."""

import pytest

from evals.apps import answer_for

OPTIONS = [{"label": "Vasos", "recommended": False}, {"label": "Mililitros", "recommended": True}]


@pytest.mark.parametrize(
    ("question", "body"),
    [
        ({"id": "p", "kind": "plan", "plan": "..."}, {"id": "p", "answer": {"choice": "build"}}),
        (
            {"id": "q", "kind": "questions", "questions": [{"header": "Medida", "options": OPTIONS}]},
            {"id": "q", "answer": {"answers": [{"header": "Medida", "chosen": ["Mililitros"]}]}},
        ),
        (
            {"id": "q", "kind": "questions", "questions": [{"header": "Estilo", "options": [{"label": "Claro"}, {"label": "Oscuro"}]}]},
            {"id": "q", "answer": {"answers": [{"header": "Estilo", "chosen": ["Claro"]}]}},
        ),
        ({"id": "q", "kind": "questions", "questions": [{"header": "Vacía", "options": []}]}, {"id": "q", "answer": {"answers": []}}),
        ({"id": "a", "title": "Buscar en la web"}, {"id": "a", "allow": True}),
    ],
)
def test_answers_as_a_person_who_takes_what_is_recommended(question, body):
    assert answer_for(question) == body
