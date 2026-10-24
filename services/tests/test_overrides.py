"""The server's settings on the phone (medra/overrides.py): every setting is listed with its value and never a secret's,
one function decides which the phone may change (a table over every kind of setting), and a change is applied at once,
kept over medra.toml and read back."""

import json
from typing import get_args

import pytest
from fastapi.testclient import TestClient

from medra.overrides import Access, Kind, Overrides, Reason, access, kind_of, spots
from medra.server import create_app
from medra.settings import Settings


def config(tmp_path, **kw) -> Settings:
    return Settings(settings_overrides_file=tmp_path / "settings.json", check_enabled=False, **kw)


# One row for every kind of setting and every reason one stays on the server: (name, kind, value, what the rule says).
TABLE: list[tuple[str, Kind, object, Access]] = [
    ("web_enabled", "switch", True, Access(True)),
    ("max_tool_rounds", "number", 4, Access(True)),
    ("provider_timeout_seconds", "decimal", 60.0, Access(True)),
    ("proactive_time", "text", "07:00", Access(True)),
    ("web_safesearch", "choice", "moderate", Access(True)),
    ("delegation.max_depth", "number", 2, Access(True)),
    ("language", "text", None, Access(True)),
    ("auth_token", "text", None, Access(False, "secret")),
    ("connector_key_env", "text", "X", Access(False, "secret")),
    ("network_secrets", "map", {}, Access(False, "secret")),
    ("auth_required", "switch", True, Access(False, "security")),
    ("sandbox_max_domains", "number", 8, Access(False, "security")),
    ("default_autonomy_mode", "text", "ask", Access(False, "security")),
    ("hired_agent_apps", "choice", "change", Access(False, "security")),
    ("connector_new_tools_ask", "switch", True, Access(False, "security")),
    ("public_url", "text", None, Access(False, "network")),
    ("web_region", "text", "es-es", Access(False, "network")),
    ("notify_push_server", "text", "https://ntfy.sh", Access(False, "network")),
    ("notes_dir", "path", "/x/notes", Access(False, "path")),
    ("memory_dir", "path", None, Access(False, "path")),
    ("app_maker_layout_guide", "text", "references/layouts.md", Access(False, "path")),
    ("models", "map", {}, Access(False, "complex")),
    ("proactive_tools", "list", [], Access(False, "complex")),
    ("delegation", "group", None, Access(False, "complex")),
    ("core_agent", "text", "general", Access(False, "server")),
    ("prompts.tool_unknown", "text", "There is no tool called {name}.", Access(False, "server")),
    ("settings_short_text_chars", "number", 80, Access(False, "server")),
    ("app_maker_job", "text", "x" * 200, Access(False, "long_text")),
    ("app_maker_job", "text", "a\nb", Access(False, "long_text")),
]


def test_the_table_has_every_kind_and_every_reason():
    assert {kind for _, kind, _, _ in TABLE} == set(get_args(Kind))
    assert {a.reason for *_, a in TABLE if a.reason} == set(get_args(Reason))


@pytest.mark.parametrize(("name", "kind", "value", "expected"), TABLE, ids=[f"{r[0]}:{r[1]}" for r in TABLE])
def test_one_rule_says_what_the_phone_may_change(name, kind, value, expected):
    assert access(name, kind, value, Settings()) == expected


def test_every_real_setting_has_a_kind_and_an_answer(tmp_path):
    s = config(tmp_path)
    found = spots(s)
    assert len(found) > 100 and len({x.name for x in found}) == len(found)
    for spot in found:
        kind = kind_of(spot.info.annotation)
        allowed = access(spot.name, kind, getattr(spot.owner, spot.field), s)
        # Nothing the phone may change is a list, a file, a secret or about who gets in.
        if allowed.editable:
            assert kind in ("switch", "number", "decimal", "text", "choice"), spot.name
            words = set(spot.name.replace(".", "_").split("_"))  # whole words, so `keyword_score` or `cap_tokens` is not a secret
            assert not words & {"auth", "token", "secret", "secrets", "key", "keys", "sandbox", "url", "dir", "file"}, spot.name


def test_the_list_never_holds_a_secret(tmp_path):
    s = config(
        tmp_path,
        auth_token="sekrit-admin-123",
        network_secrets={"api.example.com": {"X-Api-Key": "sekrit-net-456"}},
        connectors=[{"name": "c", "transport": "http", "url": "https://mcp.example.com", "headers": {"Authorization": "Bearer sekrit-789"}}],
    )
    with TestClient(create_app(s)) as client:
        text = client.get("/settings", headers={"Authorization": "Bearer sekrit-admin-123"}).text
    assert "sekrit" not in text
    rows = {r["name"]: r for r in json.loads(text)["settings"]}
    assert "value" not in rows["auth_token"] and rows["auth_token"]["set"] is True
    assert rows["max_tool_rounds"]["value"] == 4 and rows["max_tool_rounds"]["editable"] and rows["max_tool_rounds"]["ge"] == 0
    assert rows["auth_required"]["reason"] == "security" and rows["web_safesearch"]["choices"] == ["on", "moderate", "off"]
    assert rows["max_tool_rounds"]["description"].startswith("How many times")


def test_a_change_applies_at_once_is_kept_and_read_back(tmp_path):
    s = config(tmp_path)
    with TestClient(create_app(s)) as client:
        row = client.post("/settings/max_tool_rounds", json={"value": 7}).json()["setting"]
        assert (row["value"], row["changed"], row["base"]) == (7, True, 4) and s.max_tool_rounds == 7
        assert client.post("/settings/delegation.max_depth", json={"value": 3}).json()["setting"]["value"] == 3 and s.delegation.max_depth == 3
        assert client.post("/settings/web_safesearch", json={"value": "off"}).json()["setting"]["value"] == "off"
        assert client.post("/settings/language", json={"value": "Español"}).json()["setting"]["value"] == "Español"
        # A value the setting does not take, one the phone may not change, and one that does not exist.
        assert client.post("/settings/max_tool_rounds", json={"value": -1}).status_code == 400
        assert client.post("/settings/web_safesearch", json={"value": "loud"}).status_code == 400
        assert client.post("/settings/auth_required", json={"value": False}).status_code == 403
        assert client.post("/settings/auth_token", json={"value": "x"}).status_code == 403
        assert client.post("/settings/nothing", json={"value": 1}).status_code == 404
        assert s.auth_required is False and s.max_tool_rounds == 7  # the tests' servers are open (conftest)
    assert json.loads(s.settings_overrides_file.read_text()) == {"delegation.max_depth": 3, "language": "Español", "max_tool_rounds": 7, "web_safesearch": "off"}
    # A server started again applies them over its own settings.
    again = config(tmp_path)
    with TestClient(create_app(again)) as client:
        assert again.max_tool_rounds == 7 and again.delegation.max_depth == 3
        row = client.post("/settings/max_tool_rounds", json={"value": None}).json()["setting"]
        assert (row["value"], row["changed"]) == (4, False) and again.max_tool_rounds == 4
    assert "max_tool_rounds" not in json.loads(s.settings_overrides_file.read_text())


def test_a_file_changed_by_hand_cannot_open_what_the_phone_may_not_change(tmp_path):
    s = config(tmp_path, auth_required=True)
    s.settings_overrides_file.write_text(json.dumps({"auth_required": False, "connector_allow_private": True, "max_tool_rounds": "many", "history_turns": 5}))
    applied = Overrides(s).apply_stored()
    assert applied == ["history_turns"] and s.auth_required is True and s.max_tool_rounds == 4 and s.history_turns == 5
    assert s.connector_allow_private is False
