"""Every question card says what the call would do in the person's words, never the call's raw arguments: one place
words them (harness/loop.py `question_for`), from what each tool says of its call (tools/registry.py `Said`)."""

import json
import re
import sys
from pathlib import Path

import pytest
from mcp.types import Tool

from medra.apps.book import AppBook
from medra.adapt.book import ChangeBook
from medra.adapt.tools import change_tools
from medra.connectors import Connectors, Live
from medra.harness.agents import AgentBook
from medra.harness.delegation import delegation_tools
from medra.harness.loop import question_for
from medra.harness.manifest import Permission
from medra.maker.agent import load_maker
from medra.maker.planner import load_planner, planner_tools
from medra.settings import Connector, Settings
from medra.tools.catalogue import build_tools
from medra.tools.registry import decide_entry
from tests.test_phone import TABLE as PHONE

# Arguments a model would send, for the tools whose call needs something that exists (an app, an agent, a template).
SAMPLES = {
    "app_data": {"app": "agua", "action": "add", "values": {"value": 250}},
    "app_make": {"template": "hydration", "params": {"what": "Té", "cups": "200"}, "language": "es"},
    "app_offer": {"template": "counter", "params": {"what": "Leer"}, "why": "Lees cada noche.", "language": "es"},
    "library_search": {"query": "agua"},
    "app_starter": {"template": "hydration", "language": "es"},
    "app_update": {"app": "agua", "params": {"goal": 2500}},
    "make_app": {"request": "Una app para los libros que leo", "language": "es"},
    "change_app": {"app": "agua", "request": "ponle una gráfica de 8 semanas"},
    "app_versions": {"app": "agua"},
    "app_rollback": {"app": "agua", "version": 1},
    "app_copy": {"app": "agua", "data": True},
    "delegate": {"agent": "planner", "title": "Planear tu semana", "task": "Planifica mi semana", "language": "es"},
    "ask_person": {"questions": [{"header": "Día", "question": "¿Qué día prefieres?", "options": [{"label": "Lunes", "description": "Al empezar"}, {"label": "Viernes", "description": "Al acabar"}], "multiSelect": False}], "language": "es"},
    "notify": {"title": "Ya está tu plan", "line": "Lo tienes en Planner", "opens": "conversation", "importance": "normal"},
    "net_fetch": {"url": "https://api.open-meteo.com/v1/forecast?latitude=42.2"},
    # The phone's actions, as tests/test_phone.py's table has them.
    **{name: args for name, args, *_ in PHONE.values()},
}

# Every app_data action, each with its own words.
APP_DATA = [
    ({"app": "agua", "action": "read"}, "Medra quiere mirar Agua", ""),
    ({"app": "agua", "action": "add", "values": {"value": 250}}, "Medra quiere apuntar 250 ml en Agua", ""),
    ({"app": "agua", "action": "add", "values": {"value": 250, "date": "2026-10-19"}}, "Medra quiere apuntar 250 ml en Agua", "el 2026-10-19"),
    ({"app": "gym", "action": "add", "values": {"exercise": "Sentadilla", "weight": 60, "reps": 8}}, "Medra quiere apuntar Sentadilla · 60 x 8 en Gym", ""),
    ({"app": "agua", "action": "undo"}, "Medra quiere deshacer lo último de Agua", ""),
    ({"app": "agua", "action": "params", "params": {"goal": 2500}}, "Medra quiere cambiar Agua", None),
    ({"app": "agua", "action": "reminder", "reminder": {"on": True, "at": "08:00"}}, "Medra quiere poner el recordatorio de Agua", "a las 08:00"),
    ({"app": "agua", "action": "reminder", "reminder": {"on": False}}, "Medra quiere apagar el recordatorio de Agua", ""),
]


def settings(tmp_path) -> Settings:
    return Settings(apps_dir=tmp_path / "apps", notes_dir=tmp_path / "notes", agents_dir=tmp_path / "agents", conversations_dir=tmp_path / "conversations", check_enabled=False)


def sample(schema: dict) -> object:
    """The smallest arguments that follow [schema], in words a person could have said."""
    kind = schema.get("type")
    if "enum" in schema:
        return schema["enum"][0]
    if kind == "string":
        return "Lunes"
    if kind in ("integer", "number"):
        return max(2, schema.get("minimum", 2))
    if kind == "boolean":
        return True
    if kind == "array":
        return [sample(schema.get("items") or {"type": "string"})] * max(1, schema.get("minItems", 1))
    props = schema.get("properties") or {}
    return {name: sample(p) for name, p in props.items() if name in (schema.get("required") or []) or p.get("type") != "object"}


def connector_entry(s: Settings):
    """A connector's tool, as the registry holds it once its server listed it."""
    config = Connector(name="cal", title="Calendario", kind="google_calendar", transport="stdio", command=sys.executable, args=["-c", "pass"])
    tool = Tool(name="create_event", title="Create an event", input_schema={"type": "object", "properties": {"title": {"type": "string"}, "attendees": {"type": "array", "items": {"type": "string"}}, "when": {"type": "object"}}})
    return Connectors(s, {})._entry(Live(config), tool)


def every_tool(tmp_path):
    s = settings(tmp_path)
    apps = AppBook(s)
    apps.create("hydration", {"what": "Agua"}, lang="es")
    apps.create("workout", {"what": "Gym"}, lang="es")
    tools = build_tools(s, apps, provider_of=lambda *_: None)
    agents = AgentBook(s, tools=tools)
    agents.hire("planner")
    tools |= {e.tool.name: e for e in delegation_tools(s, agents, tools, lambda *_: None)}
    tools |= {e.tool.name: e for e in change_tools(ChangeBook(s, agents))}
    tools["cal__create_event"] = connector_entry(s)
    return s, tools


def raw(text: str, tool_keys: set[str]) -> list[str]:
    """What in [text] reads as a raw call: JSON's marks, or an argument's name followed by a colon."""
    found = [mark for mark in ("{", "}", "[", "]", '"') if mark in text]
    found += [f"{key}:" for key in tool_keys if re.search(rf"(^|\n){re.escape(key)}:", text)]
    return found


def test_every_tool_an_agent_can_be_asked_about_says_its_call_in_the_persons_words(tmp_path):
    s, tools = every_tool(tmp_path)
    assert "delegate" in tools and "app_data" in tools and "agent_make" in tools and "cal__create_event" in tools
    for name, entry in tools.items():
        assert entry.describe is not None, f"{name} has no words for its question"
        args = SAMPLES.get(name) or sample(entry.tool.input_schema)
        if name == "cal__create_event":
            args = {"title": "Gimnasio", "attendees": ["Ana", "Luis"], "when": {"start": "18:00"}}
        for language in ("es", "en"):
            title, detail = question_for(entry, json.dumps(args), s, language, "Medra")
            keys = set((entry.tool.input_schema.get("properties") or {}))
            assert title.startswith("Medra "), (name, title)
            assert not raw(title, keys) and not raw(detail, keys - {"title"}), (name, language, title, detail)
            assert "{" not in title and "}" not in title, (name, title)  # every field of its words was filled


@pytest.mark.parametrize(("args", "title", "detail"), APP_DATA)
def test_every_app_data_action_is_said_as_the_person_would(tmp_path, args, title, detail):
    s, tools = every_tool(tmp_path)
    said_title, said_detail = question_for(tools["app_data"], json.dumps(args), s, "es", "Medra")
    assert said_title == title
    if detail is not None:
        assert said_detail == detail


def test_a_connector_s_call_is_said_as_plain_words(tmp_path):
    s, tools = every_tool(tmp_path)
    title, detail = question_for(tools["cal__create_event"], json.dumps({"title": "Gimnasio", "attendees": ["Ana", "Luis"]}), s, "es", "Planner")
    assert title == "Planner quiere usar Calendario: create an event"
    assert detail == "Title: Gimnasio\nAttendees: Ana, Luis"


def test_the_helpers_that_build_and_plan_apps_never_ask(tmp_path):
    """Their tools have no card because they never put a question to the person: the builder asks the planner, and the
    planner only reads and writes its plan."""
    s = settings(tmp_path)
    for helper, names in ((load_maker(s), None), (load_planner(s), planner_tools(s, AppBook(s)))):
        for name in names or {}:
            assert decide_entry(helper, names[name], "{}") is not Permission.ASK, (helper.id, name)
        assert helper.autonomy.read is not Permission.ASK and helper.autonomy.write is not Permission.ASK and helper.autonomy.external is not Permission.ASK


def test_the_one_place_that_words_cards_is_the_only_one(tmp_path):
    """No module words a question card but the loop: each tool says what it would do and nothing more."""
    src = Path(__file__).parents[1] / "src" / "medra"
    for file in src.rglob("*.py"):
        text = file.read_text()
        assert "ask_title" not in text or file.name in ("loop.py", "settings.py"), file


def test_the_planner_is_told_to_keep_an_app_name_short_unless_the_person_named_it(tmp_path):
    """A long name fades in the drawer and the app's header, so the plan's name asks for a short one, of the length the
    setting says, and still allows the person's own longer name up to the hard limit."""
    s = settings(tmp_path)
    s = s.model_copy(update={"app_maker_limits": s.app_maker_limits.model_copy(update={"plan_name_short_chars": 18})})
    name = planner_tools(s, AppBook(s))["plan_write"].tool.input_schema["properties"]["name"]
    assert "18 characters" in name["description"] and "{short}" not in name["description"]
    assert name["maxLength"] == s.app_maker_limits.plan_name_chars
