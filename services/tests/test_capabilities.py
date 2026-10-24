"""On-device capabilities as resources (medra/capabilities.py): one rule over every capability × caller kind (an app's
part, an agent, the web demo) × off, on and granted; the agent's phone actions, their Siempre and Nunca kept under
`cap:<id>`, what the model is told of each answer; what the builder is told and checks; and bridge.md as the contract."""

import asyncio
import json
from datetime import date
from pathlib import Path

import pytest
from fastapi.testclient import TestClient

from medra import capabilities
from medra.apps.access import AccessBook
from medra.apps.book import AppBook
from medra.apps.sandbox import sandbox_faults
from medra.harness.agents import AgentBook, load_templates
from medra.harness.asking import NOBODY
from medra.harness.loop import question_for
from medra.harness.manifest import AppCaller, Grant, Permission, Runs, tool_meta
from medra.server import create_app
from medra.settings import Capabilities, PhoneActions, Settings
from medra.tools import phone
from medra.tools.registry import CALLING, Calling, decide_entry

IDS = [c.id for c in capabilities.CONTRACTS]
# The arguments a model would send to each capability's phone action.
ARGS = {"ocr": {"prompt": "El tique"}, "listen": {}, "speak": {"text": "Hola"}, "translate": {"text": "Pan", "to": "en"}}
BRIDGE = Path(__file__).resolve().parents[1] / "skills" / "app-maker" / "references" / "bridge.md"

# (state, kind): the permission and why. Off denies everyone; the web demo can do none; an app and an agent ask until
# the person answers, and a kept yes allows.
TABLE = {
    ("off", "app"): (Permission.DENY, capabilities.Why.OFF),
    ("off", "agent"): (Permission.DENY, capabilities.Why.OFF),
    ("off", "web"): (Permission.DENY, capabilities.Why.OFF),
    ("on", "app"): (Permission.ASK, capabilities.Why.ASK),
    ("on", "agent"): (Permission.ASK, capabilities.Why.ASK),
    ("on", "web"): (Permission.DENY, capabilities.Why.UNAVAILABLE),
    ("granted", "app"): (Permission.ALLOW, capabilities.Why.ALLOWED),
    ("granted", "agent"): (Permission.ALLOW, capabilities.Why.ALLOWED),
    ("granted", "web"): (Permission.DENY, capabilities.Why.UNAVAILABLE),
}


def settings_with(tmp_path=None, *on: str) -> Settings:
    caps = Capabilities(**{c: {"on": True} for c in on})
    if tmp_path is None:
        return Settings(capabilities=caps)
    return Settings(
        apps_dir=tmp_path / "apps", notes_dir=tmp_path / "notes", agents_dir=tmp_path / "agents", conversations_dir=tmp_path / "conversations",
        check_enabled=False, phone_actions=PhoneActions(dir=tmp_path / "phone"), capabilities=caps,
    )


def caller(kind: str, cap_id: str, granted: bool):
    grants = [Grant(tool=capabilities.key(cap_id), permission=Permission.ALLOW)] if granted else []
    if kind == "agent":
        general = load_templates()["general"]
        return general.model_copy(update={"grants": grants + general.grants})
    return AppCaller(id="lector", tools=["app_data", capabilities.key(cap_id)], grants=grants)


def test_every_capability_has_its_settings_and_every_settings_group_a_capability():
    assert set(IDS) == set(Capabilities.model_fields) - {"told"}
    assert all(not getattr(Settings().capabilities, c).on for c in IDS), "every capability ships off"


@pytest.mark.parametrize("cap_id", IDS)
@pytest.mark.parametrize(("state", "kind"), list(TABLE))
def test_one_rule_over_every_capability_caller_and_state(cap_id, state, kind):
    s = settings_with(None, *([cap_id] if state != "off" else []))
    who = caller(kind, cap_id, state == "granted")
    verdict = capabilities.decide(s, who, cap_id, capabilities.Kind(kind))
    assert (verdict.permission, verdict.why) == TABLE[(state, kind)]
    # The bridge says only denied or unavailable, so off reads as a missing grant.
    expected = None if verdict.permission is not Permission.DENY else ("unavailable" if verdict.why is capabilities.Why.UNAVAILABLE else "denied")
    assert capabilities.bridge_error(verdict) == expected


@pytest.mark.parametrize("cap_id", IDS)
def test_a_caller_without_it_or_with_nunca_is_denied(cap_id):
    s = settings_with(None, cap_id)
    bare = AppCaller(id="lector", tools=["app_data", capabilities.BY_ID[cap_id].tool])  # a tool's name is no declaration for an app
    assert capabilities.decide(s, bare, cap_id) == (Permission.DENY, capabilities.Why.NOT_DECLARED)
    never = AppCaller(id="lector", tools=[capabilities.key(cap_id)], grants=[Grant(tool=capabilities.key(cap_id), permission=Permission.DENY)])
    assert capabilities.decide(s, never, cap_id) == (Permission.DENY, capabilities.Why.DENIED)
    assert capabilities.bridge_error(capabilities.decide(s, never, cap_id)) == "denied"
    general = load_templates()["general"]
    stranger = general.model_copy(update={"tools": [t for t in general.tools if t != capabilities.BY_ID[cap_id].tool]})
    assert capabilities.decide(s, stranger, cap_id).why is capabilities.Why.NOT_DECLARED
    assert capabilities.decide(s, general, "telepathy").why is capabilities.Why.UNKNOWN


def test_agents_get_a_phone_action_only_for_the_capabilities_that_are_on():
    assert not any(t.startswith(tuple(c.tool for c in capabilities.CONTRACTS)) for t in {e.tool.name for e in phone.phone_tools(Settings())})
    names = {e.tool.name for e in phone.phone_tools(settings_with(None, "ocr", "speak"))}
    assert {"phone_ocr", "phone_speak"} <= names and not {"phone_listen", "phone_translate"} & names


@pytest.mark.parametrize("cap_id", IDS)
def test_every_capability_action_asks_in_the_persons_words_and_keeps_siempre_or_nunca_under_its_key(tmp_path, cap_id):
    s = settings_with(tmp_path, *IDS)
    access = AccessBook(s)
    tools = {e.tool.name: e for e in phone.phone_tools(s, None, None, access)}
    contract = capabilities.BY_ID[cap_id]
    entry = tools[contract.tool]
    assert tool_meta(entry.tool).runs is Runs.PHONE
    args = ARGS[cap_id]
    for language in ("es", "en"):
        title, _ = question_for(entry, json.dumps(args), s, language, "Medra")
        assert title.startswith("Medra ") and "{" not in title
    book = AgentBook(s, tools=tools)
    general = book.get("general")
    assert decide_entry(general, entry, args) is Permission.ASK
    assert entry.always.offer(general, args, "es") == "Siempre" and entry.always.offer_never(general, args, "es") == "Nunca"
    kept = entry.always.keep_never(general, args)
    assert decide_entry(kept, entry, args) is Permission.DENY
    assert access.tool_choices("general") == {capabilities.key(cap_id): Permission.DENY}
    assert decide_entry(book.get("general"), entry, args) is Permission.DENY  # read back from where it is kept
    # Turned off later, it is denied whatever was kept.
    access.set_tool("general", capabilities.key(cap_id), Permission.ALLOW)
    getattr(s.capabilities, cap_id).on = False
    assert decide_entry(book.get("general"), entry, args) is Permission.DENY


ANSWERS = {
    "ocr": ({"text": "Pan 1,20"}, "Pan 1,20"),
    "listen": ({"text": "compra leche"}, "compra leche"),
    "speak": ({"spoken": True}, "aloud"),
    "translate": ({"text": "Bread", "from": "es", "to": "en"}, "Bread"),
}


@pytest.mark.parametrize("cap_id", IDS)
def test_every_capability_goes_to_the_phone_and_tells_the_model_what_came_back(cap_id, monkeypatch):
    s = settings_with(None, cap_id)
    entry = {e.tool.name: e for e in phone.phone_tools(s)}[capabilities.BY_ID[cap_id].tool]
    args = ARGS[cap_id]
    sent = []

    def run(answer):
        async def ask(kind, body, seconds, holding=None):
            sent.append((kind, body, holding))
            return answer

        monkeypatch.setattr(phone, "ask", ask)
        token = CALLING.set(Calling(None, True, "es"))
        try:
            return asyncio.run(entry.run(args))
        finally:
            CALLING.reset(token)

    result, shown = ANSWERS[cap_id]
    assert shown in run({"done": True, "result": result})
    kind, body, holding = sent[-1]
    assert kind == "phone" and body["action"] == cap_id and body["options"] == capabilities.options(s, cap_id) and holding is None
    assert "on" not in body["options"]
    for why in capabilities.ERRORS:
        told = run({"done": False, "why": why, "error": "sin modelo"})
        assert told == s.capabilities.told[why].format(error="sin modelo")
    assert run(NOBODY) == s.phone_actions.told["nobody"]
    if cap_id in ("ocr", "listen"):
        assert run({"done": True, "result": {"text": ""}}) == s.capabilities.told[f"{cap_id}_empty"]


def test_the_builder_is_told_only_what_is_on_and_may_declare_only_that():
    assert capabilities.for_builder(Settings()) == ""
    told = capabilities.for_builder(settings_with(None, "ocr"))
    assert "cap:ocr" in told and "medra.ocr" in told and "cap:listen" not in told
    assert sandbox_faults("<p>Tique</p>", 1000, ["cap:ocr"], capabilities={"ocr"}) == []
    faults = sandbox_faults("<p>Tique</p>", 1000, ["cap:listen", "cap:telepathy"], capabilities={"ocr"})
    assert len(faults) == 2 and all("cap:ocr" in f for f in faults)


def test_the_phone_reads_every_capability_with_its_options():
    rows = capabilities.listing(settings_with(None, "translate"), "es-ES")
    assert [r["id"] for r in rows] == IDS
    translate = next(r for r in rows if r["id"] == "translate")
    assert translate["on"] and translate["options"]["wifi_only"] is True and translate["title"] == "Traduciendo" and translate["key"] == "cap:translate"


def test_bridge_md_documents_every_call_and_every_error():
    text = BRIDGE.read_text()
    for contract in capabilities.CONTRACTS:
        assert f"medra.{contract.method}(" in text and f"cap:{contract.id}" in text
    for code in capabilities.ERRORS:
        assert f"`{code}`" in text


def test_the_phone_reads_an_apps_capabilities_with_the_permission_of_the_one_rule(tmp_path):
    cfg = settings_with(tmp_path, "ocr")
    book = AppBook(cfg, today=date.today())
    receipts = book.create("tracker", {"what": "Tiques"}, lang="es")
    book.set_screen(receipts["id"], receipts["program"], ["cap:ocr", "cap:listen"])
    with TestClient(create_app(cfg)) as c:
        listed = c.get("/capabilities", params={"lang": "es"}).json()
        assert [r["id"] for r in listed["capabilities"]] == IDS and set(listed["errors"]) == set(capabilities.ERRORS)
        tools = {t["name"]: t for t in c.get(f"/apps/{receipts['id']}/tools").json()}
        assert (tools["cap:ocr"]["permission"], tools["cap:ocr"]["error"], tools["cap:ocr"]["title"]) == ("ask", None, "Leyendo una foto")
        assert (tools["cap:listen"]["permission"], tools["cap:listen"]["error"]) == ("deny", "denied")  # off reads as a missing grant
        assert c.post(f"/apps/{receipts['id']}/grants", json={"tool": "cap:ocr", "permission": "allow"}).status_code == 200
        assert {t["name"]: t["permission"] for t in c.get(f"/apps/{receipts['id']}/tools").json()}["cap:ocr"] == "allow"
