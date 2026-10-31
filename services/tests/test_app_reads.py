"""One app's parts reading another app's data (docs/SANDBOX.md): only to read, only an app they declare as app:<id>,
and only once the person allowed that pair. Without the grant the part gets nothing of the other app."""

import json
from datetime import date

import pytest
from fastapi.testclient import TestClient

from medra.apps.book import AppBook
from medra.apps.sandbox import sandbox_faults
from medra.harness.manifest import Grant, Permission
from medra.server import create_app
from medra.settings import Settings


def settings(tmp_path, **kw) -> Settings:
    return Settings(apps_dir=tmp_path / "apps", notes_dir=tmp_path / "notes", agents_dir=tmp_path / "agents", conversations_dir=tmp_path / "conversations", check_enabled=False, **kw)


def two_apps(tmp_path, reads: list[str] | None = None) -> tuple[Settings, AppBook]:
    """Agua with 750 ml today, and a meals app whose screen declares [reads]."""
    cfg = settings(tmp_path)
    book = AppBook(cfg, today=date.today())  # the server reads with the real date, so the data must be of today
    book.create("hydration", {"what": "Agua"}, lang="es")
    book.append("agua", {"value": 750})
    meals = book.create("tracker", {"what": "Comidas"}, lang="es")
    book.set_screen(meals["id"], meals["program"], reads if reads is not None else ["app:agua"])
    return cfg, book


def read_agua(c: TestClient, **args):
    return c.post("/apps/comidas/tools/app_data", json={"args": {"app": "agua", "action": "read", **args}})


# The person's answer for the pair, whether the part declares Agua, and what a read gets.
CASES = [
    ("not answered yet", ["app:agua"], None, 403, "ask"),
    ("allowed", ["app:agua"], "allow", 200, None),
    ("refused", ["app:agua"], "deny", 403, "deny"),
    ("not declared", [], None, 403, "deny"),
]


@pytest.mark.parametrize(("case", "reads", "answer", "status", "permission"), CASES, ids=[c[0] for c in CASES])
def test_a_part_reads_another_apps_data_only_with_the_persons_grant(tmp_path, case, reads, answer, status, permission):
    cfg, book = two_apps(tmp_path, reads)
    if answer:
        book.grant("comidas", "app:agua", answer)
    with TestClient(create_app(cfg)) as c:
        got = read_agua(c)
        assert got.status_code == status, got.text
        if status == 200:
            figures = json.loads(got.json()["result"])
            assert figures["id"] == "agua" and figures["summary"]["today"] == 750
            assert got.json()["app"]["id"] == "comidas"  # the app that called, as it is now
        else:
            detail = got.json()["detail"]
            assert detail["permission"] == permission
            if permission == "ask":
                assert detail["tool"] == "app:agua"
            assert "750" not in got.text and "result" not in got.json()  # nothing of Agua reaches the part


@pytest.mark.parametrize("answer", [None, "allow", "deny"])
@pytest.mark.parametrize("action", ["add", "undo", "set", "reminder"])
def test_a_part_that_only_reads_never_changes_another_apps_data_even_with_the_read_grant(tmp_path, action, answer):
    cfg, book = two_apps(tmp_path)
    if answer:
        book.grant("comidas", "app:agua", answer)
    with TestClient(create_app(cfg)) as c:
        got = c.post("/apps/comidas/tools/app_data", json={"args": {"app": "agua", "action": action, "values": {"value": 250}, "set": {"goal": 1}, "reminder": {"on": False}}})
        assert got.status_code == 403 and got.json()["detail"]["permission"] == "deny"
    agua = book.get("agua")
    assert agua["data"]["summary"]["today"] == 750 and agua["params"]["goal"] == 0 and agua["reminder"]["on"]


def add_to_agua(c: TestClient):
    return c.post("/apps/comidas/tools/app_data", json={"args": {"app": "agua", "action": "add", "values": {"value": 250}}})


# The person's answer for the write pair, and what adding a glass to Agua from the meals app gets.
WRITES = [
    ("not answered yet", None, 403, "ask"),
    ("allowed", "allow", 200, None),
    ("refused", "deny", 403, "deny"),
]


@pytest.mark.parametrize(("case", "answer", "status", "permission"), WRITES, ids=[w[0] for w in WRITES])
def test_a_part_that_declares_writing_adds_to_another_app_only_with_its_own_grant(tmp_path, case, answer, status, permission):
    cfg, book = two_apps(tmp_path, ["app:agua", "app:agua:write"])
    book.grant("comidas", "app:agua", "allow")  # reading is allowed; it says nothing about writing
    if answer:
        book.grant("comidas", "app:agua:write", answer)
    with TestClient(create_app(cfg)) as c:
        got = add_to_agua(c)
        assert got.status_code == status, got.text
        if status == 403:
            assert got.json()["detail"]["permission"] == permission and got.json()["detail"]["tool"] == "app:agua:write"
        shown = c.get("/apps/comidas").json()
        assert shown["writes"] == [{"app": "agua", "name": "Agua", "tool": "app:agua:write", "permission": answer or "ask"}]
        assert {t["name"]: (t["effect"], t["permission"]) for t in c.get("/apps/comidas/tools").json()}["app:agua:write"] == ("write", answer or "ask")
    assert book.get("agua")["data"]["summary"]["today"] == (1000 if status == 200 else 750)


def test_the_phone_grants_the_write_pair_and_the_app_then_writes(tmp_path):
    cfg, book = two_apps(tmp_path, ["app:agua:write"])
    with TestClient(create_app(cfg)) as c:
        assert add_to_agua(c).json()["detail"]["permission"] == "ask"
        granted = c.post("/apps/comidas/grants", json={"tool": "app:agua:write", "permission": "allow"})
        assert granted.status_code == 200 and granted.json()["writes"][0]["permission"] == "allow"
        assert add_to_agua(c).status_code == 200
        # Writing declared alone does not let it read.
        assert read_agua(c).json()["detail"]["permission"] == "deny"
    assert book.get("agua")["data"]["summary"]["today"] == 1000


def test_a_name_that_is_no_apps_id_still_reaches_the_app_itself(tmp_path):
    cfg, book = two_apps(tmp_path)
    with TestClient(create_app(cfg)) as c:
        got = c.post("/apps/comidas/tools/app_data", json={"args": {"app": "Agua", "action": "read"}})  # a name, not an id
        assert got.status_code == 200 and json.loads(got.json()["result"])["id"] == "comidas"


def test_the_phone_sees_what_an_app_reads_and_answers_for_each_pair(tmp_path):
    cfg, book = two_apps(tmp_path)
    with TestClient(create_app(cfg)) as c:
        shown = c.get("/apps/comidas").json()
        assert shown["reads"] == [{"app": "agua", "name": "Agua", "tool": "app:agua", "permission": "ask"}]
        assert {t["name"]: t for t in c.get("/apps/comidas/tools").json()}["app:agua"] == {"name": "app:agua", "title": "Agua", "effect": "read", "permission": "ask"}
        granted = c.post("/apps/comidas/grants", json={"tool": "app:agua", "permission": "allow"})
        assert granted.status_code == 200 and granted.json()["reads"][0]["permission"] == "allow"
        assert {t["name"]: t["permission"] for t in c.get("/apps/comidas/tools").json()}["app:agua"] == "allow"
        assert read_agua(c).status_code == 200
        # Forgetting the answer asks again; an app it does not declare cannot be granted.
        assert c.post("/apps/comidas/grants", json={"tool": "app:agua"}).json()["reads"][0]["permission"] == "ask"
        assert read_agua(c).status_code == 403
        assert c.post("/apps/comidas/grants", json={"tool": "app:otra", "permission": "allow"}).status_code == 400
        # Agua itself reads nothing of the meals app.
        assert c.get("/apps/agua").json()["reads"] == []
        assert c.post("/apps/agua/tools/app_data", json={"args": {"app": "comidas", "action": "read"}}).status_code == 403


def test_a_grant_does_not_outlive_the_declaration(tmp_path):
    cfg, book = two_apps(tmp_path)
    book.grant("comidas", "app:agua", "allow")
    book.set_screen("comidas", book.get("comidas")["program"], [])  # a new version that no longer reads Agua
    with TestClient(create_app(cfg)) as c:
        assert read_agua(c).json()["detail"]["permission"] == "deny"
    # Rolling back to the version that read it brings the declaration back, and the person's answer still stands.
    book.restore("comidas", book.versions_of("comidas")[1]["n"])
    with TestClient(create_app(cfg)) as c:
        assert read_agua(c).status_code == 200


# Every kind of answer an app keeps for its tools: a host, an app it reads, an app it writes to.
KEPT = ["network:api.open-meteo.com", "app:agua", "app:agua:write"]


@pytest.mark.parametrize("answer", ["allow", "deny"])
@pytest.mark.parametrize("tool", KEPT)
def test_a_copy_keeps_every_answer_the_original_had(tmp_path, tool, answer):
    cfg, book = two_apps(tmp_path, KEPT)
    book.grant("comidas", tool, answer)
    copy = book.duplicate("comidas")
    assert {g["tool"]: g["permission"] for g in copy["grants"]} == {tool: answer}
    with TestClient(create_app(cfg)) as c:
        permissions = {t["name"]: t["permission"] for t in c.get(f"/apps/{copy['id']}/tools").json()}
        assert permissions[tool] == answer
        if tool.startswith("app:"):
            action = "add" if tool.endswith(":write") else "read"
            got = c.post(f"/apps/{copy['id']}/tools/app_data", json={"args": {"app": "agua", "action": action, "values": {"value": 250}}})
            assert got.status_code == (200 if answer == "allow" else 403)


def test_a_copy_leaves_a_grant_on_the_originals_own_data_since_it_has_its_own(tmp_path):
    cfg, book = two_apps(tmp_path)
    agua = book.instance("agua")
    own = [Grant(tool="app:agua", permission=Permission.ALLOW), Grant(tool="app:agua:write", permission=Permission.ALLOW), Grant(tool="network:api.open-meteo.com", permission=Permission.ALLOW)]
    book._save(agua.model_copy(update={"grants": own}))
    copy = book.duplicate("agua")
    assert [g["tool"] for g in copy["grants"]] == ["network:api.open-meteo.com"]


# What a part may declare to read: app:<id> of one of the person's apps, at most app_reads_max of them.
DECLARED = [
    (["app:agua"], []),
    (["app:agua", "network:api.open-meteo.com"], []),
    (["app:Agua!"], ["'Agua!' is not an app's id such as agua"]),
    (["app:nope"], ["there is no app with the id nope; the person's apps are: agua, comidas, x, y, z"]),
    (["app:agua", "app:comidas", "app:x", "app:y", "app:z"], ["it reads 5 other apps and may read 4"]),
    (["app:agua", "app:agua:write"], []),
    (["app:nope:write"], ["there is no app with the id nope; the person's apps are: agua, comidas, x, y, z"]),
    (["app:Agua!:write"], ["'Agua!' is not an app's id such as agua"]),
]


@pytest.mark.parametrize(("tools", "faults"), DECLARED)
def test_what_a_part_may_declare_to_read(tools, faults):
    assert sandbox_faults("<p>hola</p>", 1000, tools, apps={"agua", "comidas", "x", "y", "z"}, max_reads=4) == faults


@pytest.mark.anyio
async def test_the_app_tools_keep_a_declared_read_and_refuse_an_app_that_is_not_there(tmp_path):
    from medra.tools.apps import apps_tools

    cfg, book = two_apps(tmp_path, [])
    entries = {e.tool.name: e for e in apps_tools(book, None, {"app_data", "net_fetch"})}
    kept = await entries["app_update"].run({"app": "comidas", "screen": book.get("comidas")["program"], "tools": ["app:agua"]})
    assert "It has the screen you wrote" in kept and book.instance("comidas").tools == ["app:agua"]
    refused = await entries["app_update"].run({"app": "comidas", "screen": book.get("comidas")["program"], "tools": ["app:nope"]})
    assert "there is no app with the id nope" in refused


def test_the_list_says_which_apps_have_answers_to_forget(tmp_path):
    # The phone's icon menu offers "forget answers" from the list alone, without reading each app.
    _, book = two_apps(tmp_path)
    assert {r["id"]: r["has_grants"] for r in book.listing()} == {"agua": False, "comidas": False}
    book.grant("comidas", "app:agua", "allow")
    assert {r["id"]: r["has_grants"] for r in book.listing()} == {"agua": False, "comidas": True}
    book.grant("comidas", "app:agua", None)
    assert book.row("comidas")["has_grants"] is False
