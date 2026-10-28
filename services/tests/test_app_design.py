"""Apps designed for what they are (2026-10-19, Jose: "tiende siempre al mismo formato y genéricas"). The planner's plan
carries a design idea with an interaction and a life of its own; the builder may not start from a template made for
something else; a screen that is the generic skeleton, or another app's structure, is a fault; and an image slot with no
picture never ships. Checked over a table of kinds of request with scripted models, since the model cannot see."""

import json
from datetime import date

import pytest

from medra.apps.book import AppBook
from medra.apps.template import load_templates
from medra.check import library_reader
from medra.maker import agent as maker_agent
from medra.maker.agent import make_with_roles, run_job
from medra.maker.design import fingerprint, generic_faults, picture_faults, similarity, template_fits
from medra.maker.render import Render
from medra.providers.base import ToolCall
from medra.settings import Settings
from tests.test_app_roles import settings as role_settings
from tests.test_loop import Scripted
from tests.test_maker import StubRenderer

pytestmark = pytest.mark.skipif(library_reader(Settings()) is None, reason="the builder's checks need Node and the library's bundle")


def call(tool, **args) -> ToolCall:
    return ToolCall(tool, tool, json.dumps(args, ensure_ascii=False))


class FakePictures:
    """The image search, without the network: what it knows is found, anything else is not."""

    def __init__(self, known=("Naruto Uzumaki", "Kakashi Hatake")):
        self.known = set(known)
        self.asked: list[str] = []

    async def many(self, queries):
        self.asked += queries
        return {q: ("data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==" if q in self.known else None) for q in queries}


SKELETON = "\n".join(
    [
        "root = Reply([h, a, b, c, s1, s2, week, month])",
        'h = Heading("{name}")',
        'a = Row("Uno", null, "Primero")',
        'b = Row("Dos", null, "Segundo")',
        'c = Carousel([{{"title": "A"}}, {{"title": "B"}}])',
        's1 = Stat("Racha", "3 días")',
        's2 = Stat("Total", "12")',
        'week = Bars([1, 2, 3, 0, 1, 2, 1], "Semana")',
        'month = Calendar([1, 0, 1, 1, 0, 1, 1], 0, "Mes")',
    ]
)


def part(body: str) -> str:
    return "<style>.g{display:grid;grid-template-columns:1fr 1fr;gap:16px}.g>*{transition:transform .3s var(--ease)}</style>" + body + "<script>medra.ready.then(()=>{document.querySelectorAll('.g>*').forEach(e=>e.addEventListener('pointerdown',()=>medra.haptic('tick')))})</script>"


# (kind of request, what the person asked, the plan's design idea, a template made for something else, the template that
# fits, its params, the main part of a design of its own)
KINDS = [
    (
        "character guide",
        "hazme una app de Naruto con los personajes",
        {"kind": "guide", "feel": "Con la energía de Naruto: naranja, trazo de pincel, legible.", "interaction": "Deslizar entre retratos grandes; un toque abre la ficha.", "life": "La ficha crece desde el retrato y los vistos quedan marcados.", "structure": "Galería de retratos por aldea."},
        "checklist",
        "canvas",
        {"what": "Personajes de Naruto"},
        part('<div class="g"><figure><img data-find="Naruto Uzumaki" alt="Naruto"><figcaption>Naruto</figcaption></figure><figure><img data-find="Kakashi Hatake" alt="Kakashi"><figcaption>Kakashi</figcaption></figure></div>'),
    ),
    (
        "workout",
        "una rutina de entreno ninja",
        {"kind": "workout", "feel": "Rápida y con energía.", "interaction": "Una tarjeta grande por ejercicio con su temporizador.", "life": "El anillo de descanso baja y suena la campana al acabar la ronda.", "structure": "La rutina como pasos que se vuelven una tarjeta grande."},
        "counter",
        "workout",
        {},
        part('<div class="g"><section>Sentadillas · 45 s</section><section>Flexiones · 30 s</section></div>'),
    ),
    (
        "reading tracker",
        "una app para llevar los libros que leo",
        {"kind": "collection", "feel": "Calma de papel.", "interaction": "Sacar una portada de la estantería para ver su página.", "life": "La portada se adelanta y la línea de progreso avanza al anotar páginas.", "structure": "Estantería de portadas, el que leo ahora primero."},
        "meditation",
        "canvas",
        {"what": "Libros"},
        part('<div class="g"><img data-find="Naruto Uzumaki" alt="Portada"></div>'),
    ),
    (
        "meditation",
        "una app de meditación de cinco minutos",
        {"kind": "session", "feel": "Silenciosa y lenta.", "interaction": "Un círculo que respira y ocupa la pantalla.", "life": "Crece al inspirar, se encoge al espirar y al final suena una campana.", "structure": "La sesión a pantalla completa."},
        "checklist",
        "meditation",
        {},
        part('<div class="g"><div class="breath">Inspira</div></div>'),
    ),
    (
        "learning topic",
        "quiero aprender machine learning",
        {"kind": "learning", "feel": "Clara, una idea por pantalla.", "interaction": "Una tarjeta que se gira para ver la respuesta.", "life": "Lo fallado vuelve; lo acertado se marca con un trazo.", "structure": "Tarjetas de una en una con su progreso."},
        "counter",
        "canvas",
        {"what": "Aprender ML"},
        part('<div class="g"><article>¿Qué es un gradiente?</article></div>'),
    ),
]


def plan_call(request: str, design: dict) -> ToolCall:
    return call("plan_write", name="App", subject=request[:50], plan=f"Una app para: {request}.\nGuarda lo que la persona marca.", assumed=[], design=design, language="es")


@pytest.mark.anyio
@pytest.mark.parametrize("kind, request_text, design, wrong, right, params, main", KINDS, ids=[k[0] for k in KINDS])
async def test_each_kind_is_designed_from_its_idea_and_not_from_the_skeleton(tmp_path, monkeypatch, kind, request_text, design, wrong, right, params, main):
    monkeypatch.setattr(maker_agent, "Renderer", lambda s, f: StubRenderer())
    monkeypatch.setattr(maker_agent, "Pictures", lambda s: FakePictures())
    cfg = role_settings(tmp_path)
    book = AppBook(cfg, today=date(2026, 10, 19))
    planner = Scripted(plan_call(request_text, design), "Listo.")
    distinct = "root = Reply([main, note])\nmain = Sandbox({{part.main}}, \"La experiencia principal\", 420)\nnote = Text(\"Toca para abrir\", true)"
    builder = Scripted(
        call("app_new", template=wrong, params={}, language="es"),
        call("app_new", template=right, params=params, language="es"),
        call("app_write", target="screen", content=SKELETON.format(name="App")),
        call("app_check"),
        call("app_write", target="part", name="main", content=main),
        call("app_write", target="screen", content=distinct),
        call("app_check"),
        call("app_look"),
        call("app_deliver"),
        "Hecha.",
    )
    providers = {"plans": planner, "builds": builder}
    planning, job, _ = await make_with_roles(cfg, book, lambda s, name: providers[name], library_reader(cfg), set(), request_text, "es")

    # The plan has a design idea of its own, with an interaction and a life, and the builder is given it.
    assert planning.design["kind"] == design["kind"] and planning.design["interaction"] and planning.design["life"]
    brief = builder.calls[0][1]["content"]
    assert "design idea" in brief and design["interaction"] in brief and design["life"] in brief
    assert "Layouts that work" in brief and "not templates" in brief
    told = [m["content"] for m in builder.calls[-1] if m["role"] == "tool"]
    # A template made for something else is refused, and the ones that fit are named.
    assert "is a base for" in told[0] and right in told[0] and "Nothing was started" in told[0]
    assert told[1].startswith("Started")
    # The default skeleton is a fault; a design of its own passes.
    assert "generic skeleton" in told[3], told[3]
    assert "passes every check" in told[6], told[6]
    assert told[8].startswith("Delivered") and job.app is not None
    app = book.instance(job.app["id"])
    assert app.template == right and template_fits(load_templates()[right], design["kind"])
    assert "Sandbox(" in book.get(app.id)["program"]


def test_every_template_says_what_it_is_a_base_for_and_the_rule_is_one_function():
    templates = load_templates()
    kinds = set(Settings().app_kinds)
    for t in templates.values():
        # A template no app is made from by choosing it (the widget with no app) is a base for nothing.
        assert (bool(t.fits) is t.listed) and set(t.fits) <= kinds | {"*"}, t.id
    table = {
        ("checklist", "guide"): False,
        ("counter", "workout"): False,
        ("meditation", "collection"): False,
        ("checklist", "list"): True,
        ("workout", "workout"): True,
        ("canvas", "guide"): True,
        ("canvas", "learning"): True,
        ("hydration", "hydration"): True,
        ("tracker", None): True,  # no planner, no kind: any template may start it
    }
    for (template, kind), fits in table.items():
        assert template_fits(templates[template], kind) is fits, (template, kind)


def test_the_structure_of_a_screen_is_measured_from_its_program():
    read = library_reader(Settings())
    skeleton = fingerprint(read(SKELETON.format(name="X"))["tree"])
    assert skeleton == ["Heading", "Row", "Carousel", "Stat", "Bars", "Calendar"]
    # A list over entries counts as one row even while there are none.
    each = fingerprint(read('root = Reply([h, l])\n$items = []\nh = Heading("x")\nl = Group(@Each($items, "e", Row(e.title)))')["tree"])
    assert each == ["Heading", "Row"]
    # A part is its layout and what it does.
    one = fingerprint(read('root = Reply([p])\np = Sandbox("<div style=\\"display:grid\\"><img data-find=\\"x\\"></div>", "P", 200)')["tree"])
    assert one == ["Sandbox:box[grid+picture]"]
    cfg = Settings()
    assert generic_faults(skeleton, {}, cfg.app_generic_skeletons, cfg.app_generic_threshold)
    assert similarity(skeleton, ["Sandbox:full[snap+picture+drag]"]) == 0
    assert not generic_faults(["Sandbox:box[grid+picture]", "Text"], {}, cfg.app_generic_skeletons, cfg.app_generic_threshold)
    # The same structure as another app of the person's is a fault too.
    mine = ["Heading", "Sandbox:box[grid+picture]", "Stat", "Row"]
    assert "the same structure as the person's app Libros" in generic_faults(mine, {"Libros": mine}, [], 0.75)[0]


@pytest.mark.anyio
async def test_a_screen_like_another_app_of_the_person_is_a_fault(tmp_path, monkeypatch):
    cfg = Settings(apps_dir=tmp_path / "apps", notes_dir=tmp_path / "notes", agents_dir=tmp_path / "agents", app_maker_dir=tmp_path / "maker")
    book = AppBook(cfg, today=date(2026, 10, 19))
    screen = 'root = Reply([h, p, s, r])\nh = Heading("Mis cosas")\np = Sandbox("<div style=\\"display:grid\\"></div>", "Rejilla", 200)\ns = Stat("Total", "3")\nr = Row("Una")'
    other = book.create("canvas", {"what": "Libros"}, False, "es")["id"]
    book.set_screen(other, screen)
    provider = Scripted(
        call("app_new", template="canvas", params={"what": "Películas"}, language="es"),
        call("app_write", target="screen", content=screen),
        call("app_check"),
        "No la entrego así.",
    )
    await run_job(cfg, book, lambda s, n: provider, library_reader(cfg), set(), "brief", "es", renderer=StubRenderer(), pictures=FakePictures())
    told = [m["content"] for m in provider.calls[-1] if m["role"] == "tool"]
    assert "the same structure as the person's app Libros" in told[2]
    # Off, it is not checked.
    off = cfg.model_copy(update={"app_generic_check": "off"})
    provider = Scripted(call("app_new", template="canvas", params={"what": "Películas"}, language="es"), call("app_write", target="screen", content=screen), call("app_check"), "Vale.")
    await run_job(off, book, lambda s, n: provider, library_reader(off), set(), "brief", "es", renderer=StubRenderer(), pictures=FakePictures())
    told = [m["content"] for m in provider.calls[-1] if m["role"] == "tool"]
    assert "passes every check" in told[2], told[2]


def test_an_image_slot_with_no_picture_is_found_in_the_parts():
    hosts = Settings().app_picture_placeholders
    assert picture_faults({"p": '<img alt="Naruto">'}, hosts)
    assert picture_faults({"p": '<img data-find="" alt="Naruto">'}, hosts)
    assert picture_faults({"p": '<img src="https://via.placeholder.com/150">'}, hosts)
    assert picture_faults({"p": '<img src="#">'}, hosts)
    assert picture_faults({"p": '<img data-find="Naruto Uzumaki" alt="Naruto">'}, hosts) == []
    assert picture_faults({"p": "<img src=\"${c.picture}\">"}, hosts) == []


@pytest.mark.anyio
async def test_empty_pictures_block_delivery_until_each_finds_one(tmp_path):
    """Three ways a picture can be missing: an <img> with nothing to show (the check), a find that found nothing (the
    look), and a part whose picture stayed empty when it ran (the render). Each blocks delivery until it is fixed."""

    class EmptyInPart(StubRenderer):
        async def screen(self, tree, state, context, tools, name):
            empty = "data-find=\\\"Nadie\\\"" in json.dumps(tree)
            part = {"title": "Galería", "faults": [], "calls": [], "measure": {"empty_pictures": ['img "" (Nadie) found no picture for "Nadie"'] if empty else [], "faint": []}}
            return [Render("screen", t, None, {"measure": {}, "parts": [part]}) for t in ("light", "dark")], {"full_screen_part": False, "parts": 1}

    cfg = Settings(apps_dir=tmp_path / "apps", notes_dir=tmp_path / "notes", agents_dir=tmp_path / "agents", app_maker_dir=tmp_path / "maker")
    book = AppBook(cfg, today=date(2026, 10, 19))
    provider = Scripted(
        call("app_new", template="canvas", params={"what": "Personajes"}, language="es"),
        call("app_write", target="part", name="g", content='<div class="g"><img alt="Naruto"></div>'),
        call("app_write", target="screen", content='root = Reply([g, f])\ng = Sandbox({{part.g}}, "Galería", 300)\nf = Photo("Personaje que no existe")'),
        call("app_check"),
        call("app_patch", target="part", name="g", find='<img alt="Naruto">', replace='<img data-find="Nadie" alt="Naruto">'),
        call("app_check"),
        call("app_look"),
        call("app_deliver"),
        call("app_patch", target="screen", find='Photo("Personaje que no existe")', replace='Photo("Kakashi Hatake")'),
        call("app_patch", target="part", name="g", find='data-find="Nadie"', replace='data-find="Naruto Uzumaki"'),
        call("app_check"),
        call("app_look"),
        call("app_deliver"),
        "Hecha.",
    )
    pictures = FakePictures()
    job = await run_job(cfg, book, lambda s, n: provider, library_reader(cfg), set(), "brief", "es", renderer=EmptyInPart(), pictures=pictures)
    told = [m["content"] for m in provider.calls[-1] if m["role"] == "tool"]
    assert "pictures: part g has an <img> with no picture" in told[3]
    assert "passes every check" in told[5]
    assert "finds no picture" in told[6] and "Personaje que no existe" in told[6] and "shows no picture where one should be" in told[6]
    assert told[7].startswith("not delivered: the last look found")
    assert "Pictures named with find: 1 of 1 found" in told[11] and "These stop delivery" not in told[11]
    assert told[12].startswith("Delivered") and job.app is not None
    assert "Kakashi Hatake" in pictures.asked


@pytest.mark.anyio
async def test_the_bridge_fills_data_find_and_the_render_reports_a_slot_left_empty(tmp_path):
    """With a real browser: data-find and medra.image get their pictures through the host, and one that finds nothing is
    measured as an empty picture."""
    from medra.maker.render import Renderer

    cfg = Settings(app_maker_dir=tmp_path)
    renderer = Renderer(cfg, tmp_path, pictures=FakePictures())
    if not renderer.available:
        pytest.skip("no headless browser on this machine")
    html = (
        '<style>img{width:80px;height:80px;display:block}</style><img id=a data-find="Naruto Uzumaki" alt="Naruto"><img id=b data-find="Nadie" alt="Nadie">'
        "<div id=c></div><script>medra.image('Kakashi Hatake').then(u=>{const i=document.createElement('img');i.src=u;i.alt='Kakashi';document.getElementById('c').append(i)})</script>"
    )
    verdict = library_reader(cfg)(f'root = Reply([p])\np = Sandbox({json.dumps(html)}, "Galería", 300)')
    renders, _ = await renderer.screen(verdict["tree"], verdict["state"], {"app": {"id": "a", "name": "A"}, "lang": "es", "data": {}, "vars": {}}, [], "A")
    part = renders[0].report["parts"][0]
    empty = part["measure"]["empty_pictures"]
    assert part["faults"] == [], part["faults"]
    assert len(empty) == 1 and "Nadie" in empty[0], empty
    asked = [c["args"]["find"] for c in part["calls"] if c["op"] == "image"]
    assert {"Naruto Uzumaki", "Nadie", "Kakashi Hatake"} <= set(asked)
