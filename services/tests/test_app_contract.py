"""Every kind of app answers every operation the same way, checked on what the phone receives. A new template is in the
table as soon as its file exists, so a kind cannot be left out of a rule (a live app once showed its source's last
screen instead of the one the agent wrote for it)."""

import pytest

from medra.apps.template import AppError, load_templates
from medra.settings import Settings
from tests.test_live_apps import OTHER, SCREEN, forecast, live_apps
from tests.test_loop import Scripted

TEMPLATES = sorted(load_templates(Settings().app_templates_dir))
OWN = 'root = Reply([t])\nt = TextContent("Una pantalla escrita para esta persona")'
PARAMS = {"live": {"what": "Ideas", "instruction": "ideas de filosofía"}, "weather": {"place": "Vigo"}}


class Weather:
    async def __call__(self, *args, **kwargs):
        return forecast()


@pytest.mark.anyio
@pytest.mark.parametrize("template", TEMPLATES)
async def test_every_kind_of_app_shows_the_screen_the_agent_wrote_through_every_way_of_reading_it(tmp_path, template):
    _, book, live, _ = live_apps(tmp_path, Scripted(SCREEN, OTHER, OTHER), weather=Weather())
    made = book.create(template, PARAMS.get(template, {}), lang="es")
    before = await live.get(made["id"])
    assert before["program"]

    changed = book.set_screen(made["id"], OWN)
    for shown in (changed, book.get(made["id"]), await live.get(made["id"]), await live.refresh(made["id"], force=True)):
        assert "Una pantalla escrita para esta persona" in shown["program"], template

    book.set_screen(made["id"], None)
    assert "Una pantalla escrita para esta persona" not in (await live.get(made["id"]))["program"]

    book.delete(made["id"])
    with pytest.raises(AppError):
        book.get(made["id"])


def test_a_screen_change_that_would_not_show_is_refused_and_nothing_changes(tmp_path, monkeypatch):
    _, book, _, _ = live_apps(tmp_path, Scripted(SCREEN))
    made = book.create("counter", {}, lang="es")
    monkeypatch.setattr(type(book), "_shown", staticmethod(lambda app, made: made))  # a reader that forgets the rule
    with pytest.raises(AppError, match="does not show it"):
        book.set_screen(made["id"], OWN)
    assert book.instance(made["id"]).screen is None
