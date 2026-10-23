"""Skills: listed to an agent by name and one line, loaded whole only when it asks with skill_read."""

import pytest

from medra.maker.agent import load_maker
from medra.harness.loop import system_prompt
from medra.harness.skills import front_matter, listing, load_skills
from medra.server import load_agents
from medra.settings import Settings
from medra.tools.catalogue import build_tools
from medra.tools.skills import skill_tools


def write_skill(root, folder, name, description, body="Body.", refs=None):
    path = root / folder
    path.mkdir(parents=True)
    head = "---\n" + (f"name: {name}\n" if name else "") + (f"description: {description}\n" if description else "") + "---\n"
    (path / "SKILL.md").write_text(head + body + "\n")
    for ref, text in (refs or {}).items():
        (path / "references").mkdir(exist_ok=True)
        (path / "references" / ref).write_text(text)
    return path


def test_the_app_maker_ships_with_its_references():
    skills = load_skills(Settings().skills_dir)
    maker = skills["app-maker"]
    assert maker.description.startswith("Making apps and widgets")
    assert set(maker.references()) >= {"references/sectors.md", "references/widgets.md", "references/bridge.md"}
    body = maker.body()
    assert not body.startswith("---")
    # The rules the guide must carry, so an agent that reads it knows them.
    for must in ("100dvh", "network:<host>", "360 dp", "light and dark", "Spanish", "What they ask for one app wins", "data-find", "Every state is designed", "a form when the data calls for one"):
        assert must in body, must
    sectors = maker.read("references/sectors.md")
    for sector in ("Hydration", "Meditation", "Habit", "Mood", "Workout", "Reading and collections", "Guides and references", "Learning and quizzes", "Weather", "Tracker", "Checklist", "Countdown"):
        assert f"## {sector}" in sectors, sector
    # Layouts by kind of app, as inspiration and never as templates.
    layouts = maker.read("references/layouts.md")
    for kind in ("Tracker", "Guide and reference", "Learning and quiz", "Media and feed", "Timer and session", "Collection"):
        assert f"## {kind}" in layouts, kind
    assert "not templates" in layouts


def test_a_folder_is_a_skill_only_with_its_own_name_and_a_description(tmp_path):
    write_skill(tmp_path, "good", "good", "Does good things.")
    write_skill(tmp_path, "renamed", "other", "Its name is not its folder's.")
    write_skill(tmp_path, "silent", "silent", "")
    (tmp_path / "empty").mkdir()
    assert list(load_skills(tmp_path)) == ["good"]
    assert load_skills(tmp_path / "missing") == {}


def test_front_matter_reads_plain_lines_only():
    assert front_matter("---\nname: a\ndescription: \"One line: with a colon\"\n---\nbody") == {"name": "a", "description": "One line: with a colon"}
    assert front_matter("no front matter") == {}


def test_the_listing_is_one_line_per_skill_the_agent_has(tmp_path):
    write_skill(tmp_path, "one", "one", "First.")
    write_skill(tmp_path, "two", "two", "Second.")
    skills = load_skills(tmp_path)
    assert listing(skills, ["two", "missing", "one"]) == "- two: Second.\n- one: First."


def test_an_agent_sees_its_skills_only_when_it_can_read_them(tmp_path):
    write_skill(tmp_path, "app-maker", "app-maker", "Making apps.", body="THE WHOLE GUIDE")
    settings = Settings(skills_dir=tmp_path)
    general = load_maker(Settings())  # the app maker is the agent that has the skill
    prompt = system_prompt(general, settings)
    assert "- app-maker: Making apps." in prompt
    # The guide itself is not in the prompt: it is loaded when asked for.
    assert "THE WHOLE GUIDE" not in prompt
    without_tool = general.model_copy(update={"tools": [t for t in general.tools if t != "skill_read"]})
    assert "- app-maker:" not in system_prompt(without_tool, settings)
    without_skills = general.model_copy(update={"skills": []})
    assert "- app-maker:" not in system_prompt(without_skills, settings)


@pytest.mark.anyio
async def test_skill_read_loads_the_guide_and_its_references_and_nothing_else(tmp_path):
    write_skill(tmp_path, "maker", "maker", "Makes.", body="Guide text.", refs={"sectors.md": "Sector text."})
    (tmp_path / "secret.txt").write_text("not part of a skill")
    run = skill_tools(load_skills(tmp_path))[0].run
    guide = await run({"name": "maker"})
    assert guide.startswith("Guide text.") and "references/sectors.md" in guide
    assert await run({"name": "maker", "file": "references/sectors.md"}) == "Sector text."
    for outside in ("../secret.txt", "/etc/passwd", "references/../../secret.txt", "references"):
        told = await run({"name": "maker", "file": outside})
        assert "has no file" in told and "not part of a skill" not in told
    assert "There is no skill called nope" in await run({"name": "nope"})


def test_skill_read_is_a_tool_of_the_registry_and_the_app_maker_loads_the_skill():
    tools = build_tools(Settings())
    assert "skill_read" in tools
    general = load_agents()["general"]
    assert not general.skills  # it hands app work to the app maker, which has the skill
    maker = load_maker(Settings())
    assert "skill_read" in maker.tools and "app-maker" in maker.skills
