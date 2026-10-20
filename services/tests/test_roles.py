import json

import pytest
from fastapi.testclient import TestClient

from medra.harness.agents import load_templates
from medra.roles import KINDS, ModelRoles
from medra.server import create_app
from medra.settings import ModelCost, ModelRef, Settings


def config(tmp_path, **change) -> Settings:
    models = {
        "default": ModelRef(provider="deepseek", model="flash", cost=ModelCost(input=0.28, output=0.42)),
        "strong": ModelRef(provider="deepseek", model="pro", label="Pro"),
        "eyes": ModelRef(provider="deepseek", model="vl", vision=True),
    }
    return Settings(models=models, agents_dir=tmp_path / "agents", model_choices_file=tmp_path / "models.json", **change)


def roles_of(settings: Settings, hired=("planner",)) -> ModelRoles:
    templates = load_templates()
    have = {"general": templates["general"], **{h: templates[h] for h in hired}}
    return ModelRoles(settings, have.get, lambda: list(have))


# Every kind of role with what it uses by default when nothing is chosen, from the shipped manifests and settings.
DEFAULTS = [
    ("agent:general", "default"),
    ("agent:planner", "default"),
    ("day_card", "default"),
    ("app_live", "default"),
    ("app_agent", "default"),
    ("app_planner", "default"),
    ("app_builder", "default"),
    ("titler", "default"),
]


def test_the_table_covers_every_kind_of_role():
    assert {r for r, _ in DEFAULTS if not r.startswith("agent:")} | {"routines"} == set(KINDS)


@pytest.mark.parametrize(("role", "default"), DEFAULTS)
def test_a_role_uses_its_default_until_the_person_chooses_and_then_their_choice(tmp_path, role, default):
    roles = roles_of(config(tmp_path))
    assert roles.model_for(role) == default
    row = roles.choose(role, "strong")
    assert row["model"] == "strong" and row["chosen"] == "strong" and row["default"] == default
    assert roles.model_for(role) == "strong"
    # It is kept on disk: a server started again reads the same choice.
    assert roles_of(config(tmp_path)).model_for(role) == "strong"
    row = roles.choose(role, None)
    assert row["model"] == default and row["chosen"] is None


def test_a_role_kept_in_a_setting_writes_the_choice_back_so_the_code_that_reads_it_follows(tmp_path):
    s = config(tmp_path, app_planner_model="strong")
    roles = roles_of(s)
    assert roles.model_for("app_planner") == "strong"
    roles.choose("app_builder", "eyes")
    roles.choose("titler", "strong")
    assert (s.app_maker_model, s.title_model, s.app_planner_model) == ("eyes", "strong", "strong")
    roles.choose("app_planner", None)
    assert s.app_planner_model == "strong"  # back to what the settings said, not to "default"


def test_the_routines_use_each_agents_model_unless_the_person_chose_one_for_them(tmp_path):
    roles = roles_of(config(tmp_path))
    general = load_templates()["general"]
    roles.choose("agent:general", "eyes")
    assert roles.model_for("routines", general) == "eyes"
    assert roles.row("routines")["model"] is None  # no single model: each agent's own
    roles.choose("routines", "strong")
    assert roles.model_for("routines", general) == "strong"


def test_the_day_card_and_live_apps_follow_the_agent_they_run_as(tmp_path):
    roles = roles_of(config(tmp_path))
    roles.choose("agent:planner", "strong")
    roles.choose("agent:general", "eyes")
    assert roles.model_for("day_card") == "strong"  # proactive_agent is the planner
    assert roles.model_for("app_live") == "eyes"  # app_live_agent is the general agent
    assert roles.model_for("app_agent") == "eyes"  # the agent inside each app uses the general agent's model too


def test_a_choice_of_a_model_no_longer_configured_is_ignored(tmp_path):
    (tmp_path / "models.json").write_text(json.dumps({"agent:general": "gone", "titler": "strong"}))
    roles = roles_of(config(tmp_path))
    assert roles.model_for("agent:general") == "default"
    assert roles.model_for("titler") == "strong"


def test_a_broken_choices_file_falls_back_to_the_defaults(tmp_path):
    (tmp_path / "models.json").write_text("{not json")
    assert roles_of(config(tmp_path)).model_for("titler") == "default"


def test_an_unknown_role_or_model_is_refused(tmp_path):
    roles = roles_of(config(tmp_path))
    with pytest.raises(KeyError):
        roles.choose("nobody", "strong")
    with pytest.raises(KeyError):
        roles.choose("agent:study", "strong")  # not hired
    with pytest.raises(ValueError):
        roles.choose("titler", "nowhere")


def test_the_route_of_a_role_starts_at_its_model_and_falls_back_as_set(tmp_path):
    roles = roles_of(config(tmp_path, model_fallbacks={"*": ["default"], "titler": ["eyes", "default"]}))
    roles.choose("titler", "strong")
    route = roles.route(lambda s, name: None, "titler")
    assert [link.name for link in route.links] == ["strong", "eyes", "default"]
    assert roles.row("titler")["fallbacks"] == ["eyes", "default"]
    assert [link.name for link in roles.route(lambda s, name: None, "agent:general").links] == ["default"]


def test_the_endpoints_list_the_models_and_roles_and_keep_a_choice(tmp_path):
    with TestClient(create_app(config(tmp_path))) as client:
        listed = client.get("/models").json()
        assert [m["name"] for m in listed["models"]] == ["default", "strong", "eyes"]
        assert listed["models"][0]["cost"] == {"input": 0.28, "output": 0.42, "currency": "USD"}
        assert listed["models"][1]["label"] == "Pro" and listed["models"][2]["vision"] is True
        assert "api_key_env" not in json.dumps(listed)
        ids = [r["id"] for r in listed["roles"]]
        assert ids[0] == "agent:general" and set(KINDS) <= set(ids)
        assert client.post("/models/roles/titler", json={"model": "strong"}).json()["model"] == "strong"
        assert next(r for r in client.get("/models").json()["roles"] if r["id"] == "titler")["chosen"] == "strong"
        assert client.post("/models/roles/titler", json={"model": "nowhere"}).status_code == 400
        assert client.post("/models/roles/nobody", json={"model": "strong"}).status_code == 404
        assert client.post("/models/roles/titler", json={"model": None}).json()["chosen"] is None


def test_a_turn_runs_on_the_model_the_person_chose(tmp_path):
    asked: list[str] = []

    class Echo:
        async def stream(self, messages, *, model, temperature=None, tools=None):
            asked.append(model)
            yield "hola"

    with TestClient(create_app(config(tmp_path), provider_of=lambda s, name: Echo(), check=lambda text: [])) as client:
        client.post("/models/roles/agent:general", json={"model": "strong"})
        with client.stream("POST", "/chat", json={"message": "hola", "agent": "general"}) as response:
            list(response.iter_lines())
    assert asked == ["pro"]
