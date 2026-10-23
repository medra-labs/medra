"""Nothing the person reads comes in English on a phone in Spanish. Every text the server sends a person is scanned: the
settings Avanzado lists, every text the settings keep by language, the profile as the person reads it and the line of a
tool Medra does not know. Words that are the same in both languages (a name, a technical term) are allowed by list."""

import json
import re

import pytest
from fastapi.testclient import TestClient
from pydantic import BaseModel

from medra.overrides import Overrides, spots
from medra.server import create_app
from medra.setting_words import catalog
from medra.settings import Settings

# Words that say a Spanish text is still English. Short and common, so a Spanish sentence never has them by chance.
ENGLISH = {"the", "you", "your", "they", "their", "with", "this", "that", "what", "when", "which", "from", "would", "should", "does", "doesn't", "isn't", "there", "here", "into", "only", "every", "each", "how", "who", "where", "while", "after", "before"}
# Placeholders and quoted code are not words to translate.
# Placeholders, quoted code, identifiers (when_missing) and a choice's id before its meaning (never: ...) are not words to translate.
CODE = re.compile(r"\{[^}]*\}|`[^`]*`|\"[^\"]*\"|'[^']*'|\b\w+_\w+\b|\b[a-z]+(?=:)")


def english_words(text: str) -> set[str]:
    return {w for w in re.findall(r"[A-Za-z']+", CODE.sub(" ", text)) if w.lower() in ENGLISH}


def settings_of(tmp_path, **kw) -> Settings:
    return Settings(
        apps_dir=tmp_path / "apps",
        notes_dir=tmp_path / "notes",
        agents_dir=tmp_path / "agents",
        conversations_dir=tmp_path / "conversations",
        settings_overrides_file=tmp_path / "overrides.json",
        check_enabled=False,
        **kw,
    )


def test_every_setting_has_its_name_and_description_in_spanish(tmp_path):
    names = [s.name for s in spots(Settings())]
    es = catalog("es")
    assert sorted(set(names) - set(es)) == [], "settings with no Spanish in words/settings.es.json"
    assert sorted(set(es) - set(names)) == [], "Spanish words for settings that no longer exist"
    english = {s.name: s.info.description or "" for s in spots(Settings())}
    still = {name: sorted(english_words(w.get("title", "") + " " + w.get("description", ""))) for name, w in es.items()}
    assert {k: v for k, v in still.items() if v} == {}, "settings still in English"
    for name, words in es.items():
        assert words.get("title"), f"{name} has no Spanish title"
        # The same placeholders and code as the English, so a description never loses what it names.
        assert set(re.findall(r"\{[a-z_]+\}", words.get("description", ""))) == set(re.findall(r"\{[a-z_]+\}", english[name])), name
        assert bool(words.get("description")) == bool(english[name]), f"{name} has a description in one language only"


def test_avanzado_comes_in_the_language_the_phone_asks_in(tmp_path):
    with TestClient(create_app(settings_of(tmp_path))) as client:
        rows = client.get("/settings", params={"lang": "es-ES"}).json()["settings"]
        assert rows and all(r.get("title") for r in rows)
        quiet = next(r for r in rows if r["name"] == "wake_quiet_hours")
        assert not english_words(quiet["title"] + " " + quiet["description"])
        # In English the phone names it from its name, and the description is the settings' own.
        english = {r["name"]: r for r in client.get("/settings", params={"lang": "en"}).json()["settings"]}
        assert "title" not in english["wake_quiet_hours"] and english["wake_quiet_hours"]["description"] == Settings.model_fields["wake_quiet_hours"].description


def language_texts(value, path=""):
    """Every text the settings keep by language (a dict with an English entry), with where it is."""
    if isinstance(value, BaseModel):
        for name in type(value).model_fields:
            yield from language_texts(getattr(value, name), f"{path}.{name}" if path else name)
    elif isinstance(value, dict):
        if "en" in value and all(isinstance(k, str) and len(k) == 2 for k in value):
            yield path, value
        else:
            for k, v in value.items():
                yield from language_texts(v, f"{path}[{k}]")
    elif isinstance(value, list):
        for i, v in enumerate(value):
            yield from language_texts(v, f"{path}[{i}]")


def test_every_text_kept_by_language_has_its_spanish():
    found = list(language_texts(Settings()))
    assert len(found) > 20
    for path, words in found:
        if isinstance(words["en"], str):
            assert isinstance(words.get("es"), str) and words["es"].strip(), f"{path} has no Spanish"
            assert not english_words(words["es"]), f"{path} is still English in Spanish: {words['es']}"


def test_the_profile_the_person_reads_is_in_their_language(tmp_path):
    with TestClient(create_app(settings_of(tmp_path))) as client:
        for pref, value in (("name", "Jose"), ("address", "tú"), ("style", "direct"), ("length", "short"), ("visual", "mixed")):
            assert client.post(f"/profile/preferences/{pref}", json={"value": value}).status_code == 200
        shown = client.get("/profile", params={"lang": "es"}).json()["prompt"]
        assert "Se llama Jose." in shown and not english_words(shown), shown
        # The agents still read it as the settings write it.
        assert "Their name is Jose." in client.get("/profile").json()["prompt"]


def test_a_tool_medra_does_not_know_is_never_named_by_its_code(tmp_path):
    import asyncio

    from medra.harness.loop import run_turn
    from medra.harness.manifest import AgentManifest
    from medra.providers.base import ToolCall

    class Model:
        def __init__(self):
            self.answers = [ToolCall("c1", "app_make", "{}"), "Hecho."]

        async def stream(self, messages, *, model, temperature=None, tools=None):
            yield self.answers.pop(0)

    agent = AgentManifest(id="general", name="Medra", icon="sparkles", role="General agent", description="", instructions="", model="default", tools=["notes_list"])

    async def go():
        return [e async for e in run_turn(agent, settings_of(tmp_path), Model(), [], "hazme una app", locale="es")]

    statuses = [e.text for e in asyncio.run(go()) if e.type == "status"]
    assert "app_make" not in statuses
