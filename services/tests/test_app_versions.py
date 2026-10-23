"""An app's versions (apps/versions.py): every build or change of its look keeps one, a rollback brings a look back
without touching the data and is a version itself, and a copy is a new app with a new id and a copy's name."""

from datetime import date

import pytest
from fastapi.testclient import TestClient

from medra.apps.book import AppBook
from medra.apps.template import AppError
from medra.apps.versions import authored
from medra.harness.manifest import AgentManifest, AppAccess, AppLevel, Autonomy, Permission
from medra.server import create_app
from medra.settings import Settings
from medra.tools.app_history import app_history_tools
from medra.tools.registry import CALLING, Calling, decide_entry
from tests.test_loop import Scripted

ALLOW, ASK, DENY = Permission.ALLOW, Permission.ASK, Permission.DENY
WIDGET = 'root = Reply([s])\ns = Stat("Hoy", "1")'
SCREEN = 'root = Reply([t])\nt = Text("Solo hoy")'


def settings(tmp_path, **kw) -> Settings:
    return Settings(apps_dir=tmp_path / "apps", notes_dir=tmp_path / "notes", agents_dir=tmp_path / "agents", conversations_dir=tmp_path / "conversations", check_enabled=False, **kw)


def water(tmp_path, **kw) -> tuple[AppBook, str]:
    book = AppBook(settings(tmp_path, **kw), today=date(2026, 10, 23))
    return book, book.create("hydration", {"what": "Agua"}, lang="es")["id"]


def screen_of(book: AppBook, app_id: str) -> str:
    return book.get(app_id)["program"]


# Every way an app's look or manifest changes, and the summary its version gets (the app is in Spanish). Each runs on a
# water app that already has its first version, "Creada".
CHANGES = {
    "own screen": (lambda b, a: b.set_screen(a, screen_of(b, a)), "Pantalla nueva"),
    "own widget": (lambda b, a: b.set_widget(a, WIDGET), "Widget nuevo"),
    "fields": (lambda b, a: b.set_fields(a, [{"name": "where", "kind": "text"}]), "Cosas nuevas que guardar en cada registro"),
    "rollback": (lambda b, a: (b.set_screen(a, 'root = Reply([t])\nt = Text("Otra")'), b.restore(a, 1)), "Vuelta a la versión 1"),
}

# What is the person's, the data's or a setting, not the screen: none of it is a version.
NOT_VERSIONS = {
    "a goal": lambda b, a: b.change(a, {"goal": 2000}),
    "the name": lambda b, a: b.change(a, name="Mi agua"),
    "the icon": lambda b, a: b.change(a, icon="glass-water"),
    "the colour": lambda b, a: b.change(a, color="green"),
    "the widget on": lambda b, a: b.set_state(a, widget=True),
    "a reminder": lambda b, a: b.set_reminder(a, {"on": False}),
    "an entry": lambda b, a: b.append(a, {"value": 250}),
    "undo": lambda b, a: (b.append(a, {"value": 250}), b.append(a, {"undo": True})),
    "pause": lambda b, a: b.set_state(a, paused=True),
    "a grant": lambda b, a: (b.set_screen(a, screen_of(b, a), ["network:api.open-meteo.com"]), b.grant(a, "network:api.open-meteo.com", "allow")),
    "its conversation": lambda b, a: b.set_conversation(a, "c1"),
    "the same change again": lambda b, a: (b.change(a, {"goal": 2000}), b.change(a, {"goal": 2000})),
}


@pytest.mark.parametrize("kind", CHANGES)
def test_every_kind_of_change_keeps_one_version_with_its_summary(tmp_path, kind):
    book, app_id = water(tmp_path)
    assert [v["summary"] for v in book.versions_of(app_id)] == ["Creada"]
    change, summary = CHANGES[kind]
    change(book, app_id)
    rows = book.versions_of(app_id)
    assert rows[0]["summary"].startswith(summary), rows[0]["summary"]
    assert rows[0]["current"] and not any(r["current"] for r in rows[1:])
    assert rows[0]["by"] == {"kind": "person"}  # outside any agent's turn, the person changed it
    assert [r["n"] for r in rows] == sorted((r["n"] for r in rows), reverse=True)


@pytest.mark.parametrize("kind", NOT_VERSIONS)
def test_data_and_the_persons_answers_are_not_versions(tmp_path, kind):
    book, app_id = water(tmp_path)
    before = len(book.versions_of(app_id))
    NOT_VERSIONS[kind](book, app_id)
    if kind == "a grant":
        before += 1  # the screen with its tool is a version; the answer for the tool is not
    assert len(book.versions_of(app_id)) == before


def test_rolling_back_the_look_keeps_every_entry_and_can_be_undone(tmp_path):
    book, app_id = water(tmp_path)
    book.append(app_id, {"value": 250})
    book.change(app_id, {"goal": 2000}, name="Mi agua", color="green")
    book.set_screen(app_id, 'root = Reply([t])\nt = Text("Solo hoy")')
    book.append(app_id, {"value": 500})
    assert book.get(app_id)["program"].startswith("root = Reply([t])")

    back = book.restore(app_id, 1)
    assert back["name"] == "Agua" and back["params"]["goal"] == 0 and back["color"]["name"] == book.settings.app_color_default
    assert not back["program"].startswith("root = Reply([t])")
    assert back["data"]["summary"]["today"] == 750  # both entries, the one made after the change too
    rows = book.versions_of(app_id)
    assert rows[0]["summary"] == "Vuelta a la versión 1" and len(rows) == 3

    # The rollback is a version, so going back to the one before it undoes it.
    again = book.restore(app_id, rows[1]["n"])
    assert again["name"] == "Mi agua" and again["program"].startswith("root = Reply([t])") and again["data"]["summary"]["today"] == 750


def test_a_rollback_keeps_whether_it_is_paused_and_the_persons_answers(tmp_path):
    book, app_id = water(tmp_path)
    book.set_screen(app_id, screen_of(book, app_id), ["network:api.open-meteo.com"])
    book.grant(app_id, "network:api.open-meteo.com", "allow")
    book.set_state(app_id, paused=True)
    back = book.restore(app_id, 1)
    assert back["state"] == "paused" and back["grants"] == [{"tool": "network:api.open-meteo.com", "permission": "allow"}]
    assert back["tools"] == []  # the tools its screen declared are the look's, and went back with it


def test_a_version_that_does_not_exist_or_is_of_another_kind_is_refused_and_nothing_changes(tmp_path):
    book, app_id = water(tmp_path)
    with pytest.raises(AppError) as missing:
        book.restore(app_id, 9)
    assert missing.value.status == 404
    rows = book.versions.list(app_id)
    rows[0]["look"]["template"] = "counter"
    (book.settings.apps_dir / "versions" / f"{app_id}.json").write_text(__import__("json").dumps({"app": app_id, "versions": rows}))
    with pytest.raises(AppError):
        book.restore(app_id, 1)
    assert book.get(app_id)["template"] == "hydration" and len(book.versions_of(app_id)) == 1


def test_a_version_the_app_would_not_show_is_refused_and_the_app_stays(tmp_path, monkeypatch):
    book, app_id = water(tmp_path)
    book.change(app_id, name="Mi agua")
    book.set_screen(app_id, SCREEN)
    real = book.get
    monkeypatch.setattr(book, "get", lambda a: {**real(a), "name": "otra cosa"})
    with pytest.raises(AppError) as refused:
        book.restore(app_id, 1)
    assert "does not show it" in str(refused.value)
    monkeypatch.undo()
    assert book.get(app_id)["name"] == "Mi agua" and len(book.versions_of(app_id)) == 2


def test_the_setting_decides_how_many_versions_are_kept(tmp_path):
    book, app_id = water(tmp_path, app_versions_keep=3)
    for word in ("uno", "dos", "tres", "cuatro"):
        book.set_screen(app_id, f'root = Reply([t])\nt = Text("{word}")')
    rows = book.versions_of(app_id)
    assert [r["n"] for r in rows] == [5, 4, 3]
    none, other = water(tmp_path / "none", app_versions_keep=0)
    none.set_screen(other, SCREEN)
    assert none.versions_of(other) == []


def test_an_app_from_before_versions_keeps_its_look_first_so_its_first_change_can_be_undone(tmp_path):
    book, app_id = water(tmp_path)
    (book.settings.apps_dir / "versions" / f"{app_id}.json").unlink()
    book.set_screen(app_id, SCREEN)
    rows = book.versions_of(app_id)
    assert [r["summary"] for r in rows] == ["Pantalla nueva", "Como estaba antes"] and rows[1]["by"] is None
    assert not book.restore(app_id, rows[1]["n"])["program"].startswith("root = Reply([t])")


def test_who_made_each_version_maker_person_or_agent(tmp_path):
    book, app_id = water(tmp_path)
    with authored("maker"), book.one_version("Un gráfico de la semana"):
        book.change(app_id, {"goal": 2000})
        book.set_screen(app_id, screen_of(book, app_id))
        book.set_widget(app_id, WIDGET)
    agent = AgentManifest(id="coach", name="Coach", icon="sparkle", description="d")
    token = CALLING.set(Calling(agent))
    try:
        book.change(app_id, name="Agua del coach")  # a setting: no version
        book.set_screen(app_id, SCREEN)
    finally:
        CALLING.reset(token)
    rows = book.versions_of(app_id)
    assert [(r["summary"], r["by"]) for r in rows] == [
        ("Pantalla nueva", {"kind": "agent", "id": "coach"}),
        ("Un gráfico de la semana", {"kind": "maker"}),  # three changes, one version
        ("Creada", {"kind": "person"}),
    ]


def test_a_build_that_fails_keeps_no_version(tmp_path):
    book, app_id = water(tmp_path)
    with pytest.raises(RuntimeError), book.one_version("A medias"):
        book.change(app_id, {"goal": 2000})
        raise RuntimeError("the build failed")
    assert [r["summary"] for r in book.versions_of(app_id)] == ["Creada"]


def test_deleting_an_app_takes_its_versions_with_its_data(tmp_path):
    book, app_id = water(tmp_path)
    book.delete(app_id)
    assert not (book.settings.apps_dir / "versions" / f"{app_id}.json").exists()
    assert len(list((book.settings.apps_dir / "deleted" / "versions").glob("agua-*.json"))) == 1
    gone, other = water(tmp_path / "gone", app_keep_deleted_data=False)
    gone.delete(other)
    assert not (gone.settings.apps_dir / "deleted").exists()


# --- copies -------------------------------------------------------------------------------------------------------


@pytest.mark.parametrize(
    ("setting", "asked", "today"),
    [(False, None, 0), (False, True, 250), (True, None, 250), (True, False, 0)],
)
def test_a_copy_takes_the_records_only_when_asked_or_the_setting_says(tmp_path, setting, asked, today):
    book, app_id = water(tmp_path, app_copy_data=setting)
    book.append(app_id, {"value": 250})
    copy = book.duplicate(app_id, asked)
    assert copy["data"]["summary"]["today"] == today
    assert book.get(app_id)["data"]["summary"]["today"] == 250  # the original's data is untouched


def test_a_copy_is_a_new_app_with_a_copys_name_in_the_persons_language(tmp_path):
    book, app_id = water(tmp_path)
    book.change(app_id, {"goal": 2000}, color="green")
    book.set_screen(app_id, screen_of(book, app_id), ["network:api.open-meteo.com"])
    book.grant(app_id, "network:api.open-meteo.com", "allow")
    first = book.duplicate(app_id)
    assert (first["id"], first["name"]) == ("agua-copia", "Agua (copia)")
    assert first["params"]["goal"] == 2000 and first["color"]["name"] == "green" and first["tools"] == ["network:api.open-meteo.com"]
    assert first["grants"] == [{"tool": "network:api.open-meteo.com", "permission": "allow"}]  # the copy keeps the original's answers
    assert [r["summary"] for r in book.versions_of(first["id"])] == ["Copia de Agua"]
    second = book.duplicate(app_id, lang="en")
    assert (second["id"], second["name"]) == ("agua-copy", "Agua (copy)")
    third = book.duplicate(app_id)
    assert third["name"] == "Agua (copia 2)"
    # Its data is its own: an entry in the copy is not in the original.
    book.append(first["id"], {"value": 500})
    assert book.get(app_id)["data"]["summary"]["today"] == 0


def test_a_copy_counts_against_the_most_apps(tmp_path):
    book, app_id = water(tmp_path, max_apps=1)
    with pytest.raises(AppError) as full:
        book.duplicate(app_id)
    assert full.value.status == 409


def test_a_live_app_is_copied_with_its_last_screen(tmp_path):
    book = AppBook(settings(tmp_path), today=date(2026, 10, 23))
    made = book.create("live", {"what": "Bitcoin", "instruction": "el precio del bitcoin"}, lang="es")
    book.save_snapshot(made["id"], {"made_at": "2026-10-23T10:00:00+02:00", "screen": 'root = Reply([t])\nt = Text("70.000 €")'})
    copy = book.duplicate(made["id"])
    assert copy["name"] == "Bitcoin (copia)" and copy["program"].startswith("root = Reply([t])")


# --- through the server and the agent's tools ------------------------------------------------------------------


def test_the_phone_lists_versions_rolls_back_and_copies(tmp_path):
    with TestClient(create_app(settings(tmp_path), provider_of=lambda s, n: Scripted())) as c:
        made = c.post("/apps", json={"template": "hydration", "params": {"what": "Agua"}, "language": "es"}).json()
        c.post(f"/apps/{made['id']}/entries", json={"values": {"value": 250}})
        c.post(f"/apps/{made['id']}/params", json={"params": {"goal": 2000}})  # a setting: not a version
        assert [v["n"] for v in c.get(f"/apps/{made['id']}/versions").json()["versions"]] == [1]
        AppBook(settings(tmp_path)).set_screen(made["id"], SCREEN)
        listed = c.get(f"/apps/{made['id']}/versions").json()
        assert listed["keep"] == 30 and [v["n"] for v in listed["versions"]] == [2, 1]
        assert listed["versions"][0] == {**listed["versions"][0], "summary": "Pantalla nueva", "by": {"kind": "person"}, "current": True}
        back = c.post(f"/apps/{made['id']}/versions/1/restore")
        assert back.status_code == 200 and not back.json()["program"].startswith("root = Reply([t])") and back.json()["data"]["summary"]["today"] == 250
        assert c.get(f"/apps/{made['id']}/versions").json()["versions"][0]["summary"] == "Vuelta a la versión 1"
        assert c.post(f"/apps/{made['id']}/versions/40/restore").status_code == 404
        assert c.get("/apps/nope/versions").status_code == 404
        copy = c.post(f"/apps/{made['id']}/copy", json={"data": True})
        assert copy.status_code == 200 and copy.json()["name"] == "Agua (copia)" and copy.json()["data"]["summary"]["today"] == 250
        empty = c.post(f"/apps/{made['id']}/copy", json={})
        assert empty.json()["name"] == "Agua (copia 2)" and empty.json()["data"]["summary"]["today"] == 0
        assert [a["id"] for a in c.get("/apps").json()] == ["agua", "agua-copia", "agua-copia-2"]


def agent(level: AppLevel | None, grants: list | None = None) -> AgentManifest:
    access = AppAccess(others=level) if level is not None else None
    return AgentManifest(id="a", name="A", icon="sparkle", description="d", tools=["app_versions", "app_rollback", "app_copy"], access=access, autonomy=Autonomy(read=ALLOW, write=ASK), grants=grants or [])


# The agent's level in the app × tool → the permission. Rolling back is decided like change_app (the agent's own grants:
# here it asks before writes); listing reads the app; a copy with its records reads it too.
PERMISSIONS = [
    (AppLevel.CHANGE, "app_versions", {}, ALLOW),
    (AppLevel.READ, "app_versions", {}, ALLOW),
    (AppLevel.NONE, "app_versions", {}, ASK),
    (AppLevel.CHANGE, "app_rollback", {"version": 1}, ASK),
    (AppLevel.NONE, "app_rollback", {"version": 1}, ASK),
    (AppLevel.CHANGE, "app_copy", {}, ASK),
    (AppLevel.CHANGE, "app_copy", {"data": True}, ASK),
    (AppLevel.NONE, "app_copy", {"data": True}, ASK),
]


@pytest.mark.parametrize(("level", "tool", "args", "expected"), PERMISSIONS)
def test_the_agents_tools_follow_the_one_rule_for_apps(tmp_path, level, tool, args, expected):
    book, app_id = water(tmp_path)
    entries = {e.tool.name: e for e in app_history_tools(book)}
    assert decide_entry(agent(level), entries[tool], {"app": app_id, **args}) is expected


def test_an_agent_allowed_to_change_apps_rolls_back_without_asking_as_with_change_app(tmp_path):
    from medra.harness.manifest import Grant

    book, app_id = water(tmp_path)
    entries = {e.tool.name: e for e in app_history_tools(book)}
    trusted = agent(AppLevel.CHANGE, [Grant(tool="app_rollback", permission=ALLOW), Grant(tool="app_copy", permission=ALLOW)])
    assert decide_entry(trusted, entries["app_rollback"], {"app": app_id, "version": 1}) is ALLOW
    assert decide_entry(trusted, entries["app_copy"], {"app": app_id}) is ALLOW
    # Without the level to read the app, a copy that takes its records still asks.
    blind = trusted.model_copy(update={"access": AppAccess(others=AppLevel.NONE)})
    assert decide_entry(blind, entries["app_copy"], {"app": app_id, "data": True}) is ASK


@pytest.mark.anyio
async def test_the_agents_tools_list_roll_back_and_copy(tmp_path):
    book, app_id = water(tmp_path)
    book.append(app_id, {"value": 250})
    book.change(app_id, name="Mi agua")
    book.set_screen(app_id, SCREEN)
    entries = {e.tool.name: e for e in app_history_tools(book)}
    listed = await entries["app_versions"].run({"app": "Mi agua"})
    assert '"Pantalla nueva"' in listed and '"Creada"' in listed and "Cambios en Nombre" not in listed
    token = CALLING.set(Calling(agent(AppLevel.CHANGE)))
    try:
        told = await entries["app_rollback"].run({"app": app_id, "version": 1})
    finally:
        CALLING.reset(token)
    assert "back to how version 1 looked" in told and told.facts["app"]["name"] == "Agua"
    assert book.versions_of(app_id)[0]["by"] == {"kind": "agent", "id": "a"}
    assert book.get(app_id)["data"]["summary"]["today"] == 250
    assert "no version 9" in await entries["app_rollback"].run({"app": app_id, "version": 9})
    copied = await entries["app_copy"].run({"app": app_id, "data": True})
    assert copied.facts["app"]["name"] == "Agua (copia)" and book.get("agua-copia")["data"]["summary"]["today"] == 250
    said = entries["app_copy"].describe({"app": app_id}, "es")
    assert said.what == "app_copy" and said.fields == {"app": "Agua", "name": "Agua (copia 2)"}
