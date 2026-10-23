"""The parts' stylesheet comes from the server (docs/DECISIONS.md, 2026-10-23): the phone downloads it, keeps it and asks
again with its ETag, and the builder's renders draw with the same file."""

from fastapi.testclient import TestClient

from medra.maker.render import Renderer, grounds, page
from medra.server import create_app
from medra.settings import Settings

from tests.test_loop import Scripted

CSS = ':where(:root) { --ground: #ffffff; color-scheme: light; }\n:where(:root[data-theme="dark"]) { --ground: #000000; color-scheme: dark; }\n'


def client(tmp_path, css: str | None = CSS) -> TestClient:
    sheet = tmp_path / "medra.css"
    if css is not None:
        sheet.write_text(css)
    cfg = Settings(apps_dir=tmp_path / "apps", notes_dir=tmp_path / "notes", agents_dir=tmp_path / "agents", sandbox_stylesheet=sheet)
    return TestClient(create_app(cfg, provider_of=lambda s, name: Scripted()))


def test_the_server_serves_the_stylesheet_and_answers_304_when_the_phone_has_it(tmp_path):
    with client(tmp_path) as c:
        first = c.get("/sandbox/medra.css")
        assert first.status_code == 200 and first.text == CSS and first.headers["content-type"].startswith("text/css")
        tag = first.headers["etag"]
        again = c.get("/sandbox/medra.css", headers={"If-None-Match": tag})
        assert again.status_code == 304 and again.content == b""
        (tmp_path / "medra.css").write_text(CSS + "/* tuned */")
        changed = c.get("/sandbox/medra.css", headers={"If-None-Match": tag})
        assert changed.status_code == 200 and changed.headers["etag"] != tag and changed.text.endswith("/* tuned */")


def test_a_missing_stylesheet_is_a_404_and_the_phone_keeps_its_own(tmp_path):
    with client(tmp_path, css=None) as c:
        assert c.get("/sandbox/medra.css").status_code == 404


def test_the_renders_draw_with_the_servers_stylesheet(tmp_path):
    sheet = tmp_path / "medra.css"
    sheet.write_text(CSS)
    renderer = Renderer(Settings(sandbox_stylesheet=sheet), tmp_path, browser="")
    assert renderer.css == CSS
    drawn = page("<p>hola</p>", "dark", "Agua", {"lang": "es"}, 0, None, renderer.css)
    assert CSS in drawn and '"rgb(0, 0, 0)"' in drawn
    assert grounds(CSS) == {"light": "rgb(255, 255, 255)", "dark": "rgb(0, 0, 0)"}
