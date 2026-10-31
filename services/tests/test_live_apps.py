"""Live apps: the weather and a screen the agent makes. No network: the forecast, the model and the tools are fakes."""

from tests.test_app_tools import general as app_general
import json
from datetime import date, datetime, timedelta, timezone

import pytest
from fastapi.testclient import TestClient

from medra.apps.book import AppBook
from medra.apps.live import LiveApps, screen_and_widget
from medra.apps.template import AppError, load_templates
from medra.apps.views import Context
from medra.apps.weather import weather_summary
from medra.apps.words import app_words
from medra.check import library_check
from medra.harness.loop import question_for
from medra.harness.manifest import Effect
from medra.providers.base import ToolCall
from medra.server import create_app, load_agents
from medra.settings import Settings
from medra.tools.apps import apps_tools
from medra.tools.registry import define

from tests.test_loop import Scripted

READER = library_check(Settings())
needs_reader = pytest.mark.skipif(READER is None, reason="needs Node and the bundled reader")
TZ = timezone(timedelta(hours=2))
NOW = datetime(2026, 10, 19, 9, 0, tzinfo=TZ)


def faults(program: str) -> list[str]:
    return READER(f"```openui-lang\n{program}\n```")


def forecast(rain_today=(10, 20), rain_tomorrow=80, code=61, is_day=1, place="Vigo") -> dict:
    hours = [f"2026-10-19T{h:02d}:00" for h in range(24)] + [f"2026-10-20T{h:02d}:00" for h in range(24)]
    temps = [12 + h / 4 for h in range(24)] + [11 + h / 5 for h in range(24)]
    chance = [rain_today[0] if h < 12 else rain_today[1] for h in range(24)] + [rain_tomorrow] * 24
    return {
        "place": place,
        "country": "ES",
        "units": "celsius",
        "current": {"temperature_2m": 14.6, "weather_code": code, "is_day": is_day},
        "daily": {
            "time": ["2026-10-19", "2026-10-20"],
            "weather_code": [code, 3],
            "temperature_2m_max": [18.2, 16.9],
            "temperature_2m_min": [11.4, 10.6],
            "precipitation_sum": [0.0, 4.2],
            "precipitation_probability_max": [max(rain_today), rain_tomorrow],
        },
        "hourly": {"time": hours, "temperature_2m": temps, "precipitation_probability": chance},
    }


class Clock:
    def __init__(self, now: datetime = NOW):
        self.now = now

    def __call__(self) -> datetime:
        return self.now


def settings(tmp_path, **kw) -> Settings:
    return Settings(apps_dir=tmp_path / "apps", notes_dir=tmp_path / "notes", agents_dir=tmp_path / "agents", **kw)


def context(lang: str, cfg: Settings | None = None) -> Context:
    cfg = cfg or Settings()
    template = load_templates()["weather"]
    return Context(NOW.date(), NOW.date(), 7, template.words(lang), 200, app_words(cfg, lang))


class FakeWeather:
    def __init__(self, *answers):
        self.answers = list(answers)
        self.calls: list[tuple[str, str]] = []

    async def __call__(self, place: str, units: str):
        self.calls.append((place, units))
        answer = self.answers.pop(0)
        if isinstance(answer, Exception):
            raise answer
        return answer


SCREEN = 'Here.\n```openui-lang\nroot = Reply([s])\ns = Stat("Esta semana", "3 entrenos", "lun, mié, vie")\n```\n```openui-lang\nroot = Reply([w])\nw = Stat("Entrenos", "3", "esta semana")\n```'
OTHER = SCREEN.replace("3 entrenos", "4 entrenos")


def notes_tool_calls(log: list[str]):
    """A read tool and a write tool that record their calls, so a test sees which ones ran."""

    async def read(args):
        log.append("notes_search")
        return "2026-10-19: correr 5 km"

    async def write(args):
        log.append("notes_add")
        return "saved"

    return {
        "notes_search": define("notes_search", "Searching", "Search notes", {"query": {"type": "string"}}, Effect.READ, read, ["query"]),
        "notes_add": define("notes_add", "Adding", "Add a note", {"name": {"type": "string"}, "text": {"type": "string"}}, Effect.WRITE, write, ["name", "text"]),
    }


def live_apps(tmp_path, provider, weather=None, tools=None, clock=None, check=None, **kw):
    cfg = settings(tmp_path, **kw)
    clock = clock or Clock()
    book = AppBook(cfg, clock=clock)
    general = app_general()
    live = LiveApps(cfg, book, weather or FakeWeather(), lambda: general, lambda agent: provider, tools or {}, check)
    return cfg, book, live, clock


# --- the weather: from a forecast to the figures of the screen -------------------------------------------------


def test_a_forecast_becomes_the_figures_of_the_screen_in_spanish():
    data = weather_summary(forecast(), load_templates()["weather"], context("es"), NOW, 50, 3)
    assert data["condition_text"] == "Lluvia" and data["icon"] == "cloud-rain" and data["scene"] == "rain"
    assert data["now_text"] == "15 °C" and data["hero_text"] == "Vigo · 15 °C"
    assert data["today_text"] == "11 °C – 18 °C" and data["tomorrow_meta"] == "lluvia 80 % · 4,2 mm"
    assert data["hour_labels"] == ["00", "03", "06", "09", "12", "15", "18", "21"] and len(data["hours"]) == 8
    assert data["verdict"] == "Mañana es probable que llueva (80 %)." and data["tomorrow_tone"] == "warn"


def test_the_verdict_says_rain_today_dry_or_dry_today_in_english():
    template, ctx = load_templates()["weather"], context("en")
    assert weather_summary(forecast(rain_today=(10, 70)), template, ctx, NOW, 50, 3)["verdict"] == "Rain is likely today (70 %): take an umbrella."
    # Rain this morning is over by the afternoon: only the hours still to come count.
    afternoon = NOW.replace(hour=13)
    assert weather_summary(forecast(rain_today=(90, 10), rain_tomorrow=5), template, ctx, afternoon, 50, 3)["verdict"] == "No rain expected today or tomorrow."
    one_day = forecast(rain_today=(0, 0))
    one_day["daily"] = {k: v[:1] for k, v in one_day["daily"].items()}
    assert weather_summary(one_day, template, ctx, NOW, 50, 3)["verdict"] == "No rain expected today."


@pytest.mark.parametrize(
    "hour, rain_today, mm, today_meta, tone, verdict",
    [
        # Rain in the night, over by now: the row and the line both say no rain is coming, and the night's millimetres are left out.
        (13, (90, 10), 0.3, "lluvia 10 %", "neutral", "No se espera lluvia ni hoy ni mañana."),
        # Rain still to come this afternoon: the row and the line agree it is likely, with the day's amount.
        (9, (10, 70), 0.3, "lluvia 70 % · 0,3 mm", "warn", "Hoy es probable que llueva (70 %): lleva paraguas."),
        # Under the threshold all day.
        (9, (20, 30), 0.0, "lluvia 30 %", "neutral", "No se espera lluvia ni hoy ni mañana."),
    ],
)
def test_one_rule_decides_the_rain_of_the_row_and_of_the_line_under_it(hour, rain_today, mm, today_meta, tone, verdict):
    data = forecast(rain_today=rain_today, rain_tomorrow=5)
    data["daily"]["precipitation_sum"] = [mm, 0.0]
    shown = weather_summary(data, load_templates()["weather"], context("es"), NOW.replace(hour=hour), 50, 3)
    assert (shown["today_meta"], shown["today_tone"], shown["verdict"]) == (today_meta, tone, verdict)


def test_a_clear_night_is_a_moon_and_an_unknown_code_is_the_first_condition():
    template, ctx = load_templates()["weather"], context("es")
    night = weather_summary(forecast(code=0, is_day=0), template, ctx, NOW, 50, 3)
    assert night["icon"] == "moon" and night["scene"] == "night" and night["condition_text"] == "Despejado"
    assert weather_summary(forecast(code=1234), template, ctx, NOW, 50, 3)["condition_text"] == "Despejado"


def test_a_forecast_with_missing_fields_gives_dashes_not_errors():
    data = weather_summary({"place": "Vigo", "daily": {}, "hourly": {}, "current": {}}, load_templates()["weather"], context("es"), NOW, 50, 3)
    assert data["now_text"] == "-" and data["today_text"] == "-" and data["hours"] == [0]


def test_fahrenheit_is_written_as_such():
    raw = {**forecast(), "units": "fahrenheit"}
    assert weather_summary(raw, load_templates()["weather"], context("en"), NOW, 50, 3)["now_text"] == "15 °F"


# --- the templates pass the reader, in both languages ----------------------------------------------------------


@needs_reader
@pytest.mark.anyio
@pytest.mark.parametrize("lang", ["es", "en"])
async def test_the_weather_screen_and_widget_pass_the_reader(tmp_path, lang):
    _, book, live, _ = live_apps(tmp_path, Scripted(), FakeWeather(forecast(), forecast(code=0, is_day=0), None))
    for n in range(3):
        made = book.create("weather", {"place": f"Vigo {n}" if n else 'Vi"go \\ [x]'}, widget=True, lang=lang)
        now = await live.get(made["id"])
        assert faults(now["program"]) == [], now["program"]
        assert faults(now["widget_program"]) == [], now["widget_program"]
    # The last forecast found no place: the screen says so, and still reads.
    assert "Vigo 2" in now["program"] and now["live"]["failed"] is True


@needs_reader
@pytest.mark.anyio
@pytest.mark.parametrize("lang", ["es", "en"])
async def test_a_live_screen_and_its_waiting_screen_pass_the_reader(tmp_path, lang):
    _, book, live, _ = live_apps(tmp_path, Scripted(SCREEN), check=READER)
    made = book.create("live", {"what": "Entrenos", "instruction": "mis entrenos de esta semana"}, widget=True, lang=lang)
    assert faults(made["program"]) == [] and faults(made["widget_program"]) == []
    now = await live.get(made["id"])
    assert "3 entrenos" in now["program"] and faults(now["program"]) == [] and faults(now["widget_program"]) == []


def test_the_spanish_name_of_a_weather_app_is_its_own():
    book = AppBook(Settings(), today=NOW.date())
    template = book.template("weather")
    from medra.apps.template import title_of

    # Tiempo holds several places, so its name is the app's own, not one place's.
    assert title_of(template, {"place": "Vigo", "units": "celsius"}, "es") == "Tiempo"
    assert title_of(template, {"place": "Vigo", "units": "celsius"}, "en") == "Weather"


# --- the live run: made, kept, stale, forced, failed -----------------------------------------------------------


@pytest.mark.anyio
async def test_a_live_screen_is_made_on_first_open_and_kept_until_it_is_stale(tmp_path):
    provider = Scripted(SCREEN, OTHER)
    _, book, live, clock = live_apps(tmp_path, provider)
    made = book.create("live", {"what": "Entrenos", "instruction": "mis entrenos de esta semana", "every": 60}, widget=True, lang="es")
    assert made["live"]["updated_at"] is None and made["live"]["stale"] is True
    first = await live.get(made["id"])
    assert "3 entrenos" in first["program"] and 'Stat("Entrenos", "3"' in first["widget_program"]
    assert first["live"]["updated_at"] == NOW.isoformat(timespec="seconds") and first["live"]["updated_text"] == "Actualizado a las 09:00"
    assert first["live"]["stale"] is False and first["live"]["source"] == "agent" and first["live"]["every_minutes"] == 60
    # The instruction and the date reach the model in the standing prompt.
    asked = provider.calls[0][-1]["content"]
    assert "mis entrenos de esta semana" in asked and "2026-10-19" in asked and "es" in asked
    clock.now = NOW + timedelta(minutes=59)
    assert (await live.get(made["id"]))["program"] == first["program"] and len(provider.calls) == 1  # cached
    clock.now = NOW + timedelta(minutes=61)
    stale = await live.get(made["id"])
    assert "4 entrenos" in stale["program"] and len(provider.calls) == 2


@pytest.mark.anyio
async def test_a_forced_refresh_makes_it_again_even_when_it_is_fresh(tmp_path):
    provider = Scripted(SCREEN, OTHER)
    _, book, live, _ = live_apps(tmp_path, provider)
    made = book.create("live", {"what": "Entrenos", "instruction": "x"}, lang="es")
    await live.get(made["id"])
    forced = await live.refresh(made["id"], force=True)
    assert "4 entrenos" in forced["program"] and len(provider.calls) == 2


@pytest.mark.anyio
async def test_a_failed_refresh_keeps_the_last_good_screen_and_says_when_it_was_made(tmp_path):
    provider = Scripted(SCREEN, "  ", "  ", "  ")
    _, book, live, clock = live_apps(tmp_path, provider)
    made = book.create("live", {"what": "Entrenos", "instruction": "x"}, widget=True, lang="es")
    good = await live.get(made["id"])
    clock.now = NOW + timedelta(days=1)
    failed = await live.refresh(made["id"], force=True)
    assert failed["program"] == good["program"] and failed["widget_program"] == good["widget_program"]
    assert failed["live"]["failed"] is True and failed["live"]["updated_at"] == good["live"]["updated_at"]
    assert failed["live"]["updated_text"] == "Actualizado el 19 oct a las 09:00" and failed["live"]["error"] == "the agent wrote no screen"
    # Right after a failure, opening the app does not try again at once.
    assert (await live.get(made["id"]))["program"] == good["program"] and len(provider.calls) == 4


@pytest.mark.anyio
async def test_a_first_run_that_fails_shows_the_waiting_screen_with_why(tmp_path):
    _, book, live, _ = live_apps(tmp_path, Scripted(*["no blocks here"] * 3))
    made = book.create("live", {"what": "Bitcoin", "instruction": "el precio del bitcoin"}, widget=True, lang="es")
    now = await live.get(made["id"])
    assert "no se pudo preparar" in now["program"] and now["live"]["failed"] is True and now["live"]["updated_at"] is None


@pytest.mark.anyio
async def test_a_screen_the_reader_finds_faults_in_is_sent_back_and_corrected(tmp_path):
    bad = '```openui-lang\nroot = Reply([s])\ns = Stat(1)\n```\n```openui-lang\nroot = Reply([w])\nw = Stat("a", "b")\n```'

    def check(text):
        return ["Stat: label must be a string"] if "Stat(1)" in text else []

    provider = Scripted(bad, SCREEN)
    _, book, live, _ = live_apps(tmp_path, provider, check=check)
    made = book.create("live", {"what": "Entrenos", "instruction": "x"}, lang="es")
    now = await live.get(made["id"])
    assert "3 entrenos" in now["program"]
    assert "The reader found these faults" in provider.calls[1][-1]["content"] and "screen: Stat: label" in provider.calls[1][-1]["content"]


def test_the_reader_of_a_live_answer_wants_two_blocks_and_a_stat_in_the_widget():
    read = screen_and_widget(None)
    assert read(SCREEN) == []
    assert "needs two" in read("```openui-lang\nroot = Text(\"a\")\n```")[0]
    assert read('```openui-lang\nroot = Text("a")\n```\n```openui-lang\nroot = Text("b")\n```') == ["widget: it needs one Stat with the figure that matters"]


@pytest.mark.anyio
async def test_a_live_run_uses_only_tools_that_read_and_run_without_asking(tmp_path):
    ran: list[str] = []
    provider = Scripted(ToolCall("1", "notes_search", '{"query": "entreno"}'), ToolCall("2", "notes_add", '{"name": "x", "text": "y"}'), SCREEN)
    _, book, live, _ = live_apps(tmp_path, provider, tools=notes_tool_calls(ran), app_live_tools=["notes_search", "notes_add"])
    made = book.create("live", {"what": "Entrenos", "instruction": "mis entrenos"}, lang="es")
    now = await live.get(made["id"])
    assert ran == ["notes_search"] and now["live"]["tools_used"] == ["notes_search"]
    assert {t["function"]["name"] for t in provider.offered[0]} == {"notes_search"}


@pytest.mark.anyio
async def test_a_tool_the_agent_must_ask_for_is_left_out(tmp_path):
    ran: list[str] = []
    general = app_general()
    asking = general.model_copy(update={"grants": [g for g in general.grants if g.tool != "web_search"]})

    async def search(args):
        ran.append("web_search")
        return "x"

    tools = {"web_search": define("web_search", "Searching", "Search", {"query": {"type": "string"}}, Effect.EXTERNAL, search, ["query"])}
    provider = Scripted(SCREEN)
    cfg = settings(tmp_path)
    book = AppBook(cfg, clock=Clock())
    live = LiveApps(cfg, book, FakeWeather(), lambda: asking, lambda agent: provider, tools, None)
    made = book.create("live", {"what": "Bitcoin", "instruction": "precio"}, lang="es")
    await live.get(made["id"])
    assert provider.offered[0] is None and ran == []
    # With its grant, as the general agent ships, the search is offered.
    provider2 = Scripted(SCREEN)
    live2 = LiveApps(cfg, book, FakeWeather(), lambda: general, lambda agent: provider2, tools, None)
    await live2.refresh(made["id"], force=True)
    assert {t["function"]["name"] for t in provider2.offered[0]} == {"web_search"}


@pytest.mark.anyio
async def test_the_weather_is_read_on_open_kept_for_its_interval_and_failure_keeps_the_last_one(tmp_path):
    weather = FakeWeather(forecast(), RuntimeError("down"), forecast(code=0))
    _, book, live, clock = live_apps(tmp_path, Scripted(), weather, app_weather_refresh_minutes=30)
    made = book.create("weather", {"place": "vigo"}, widget=True, lang="es")
    assert made["name"] == "Tiempo" and made["note"] == "" and made["template_kind"] == "live"
    first = await live.get(made["id"])
    assert weather.calls == [("Vigo", "celsius")] and first["icon"] == "cloud-rain" and first["data"]["summary"]["places"][0]["condition_text"] == "Lluvia" and "Sandbox" in first["program"]
    assert first["live"]["source"] == "weather" and first["live"]["every_minutes"] == 30
    clock.now = NOW + timedelta(minutes=29)
    await live.get(made["id"])
    assert len(weather.calls) == 1
    clock.now = NOW + timedelta(minutes=31)
    kept = await live.get(made["id"])
    assert kept["data"]["summary"]["places"][0]["condition_text"] == "Lluvia" and kept["live"]["failed"] is True
    assert kept["live"]["error"] == "RuntimeError" and kept["live"]["updated_text"] == "Actualizado a las 09:00"
    clock.now = NOW + timedelta(minutes=40)
    again = await live.refresh(made["id"], force=True)
    assert again["data"]["summary"]["places"][0]["condition_text"] == "Despejado" and again["live"]["failed"] is False


@pytest.mark.anyio
async def test_the_schedule_refreshes_only_the_weather_unless_told_to(tmp_path):
    provider = Scripted(SCREEN)
    weather = FakeWeather(forecast())
    _, book, live, _ = live_apps(tmp_path, provider, weather)
    w = book.create("weather", {"place": "Vigo"}, widget=True, lang="es")
    book.create("live", {"what": "Entrenos", "instruction": "x"}, widget=True, lang="es")
    book.create("tracker", {"what": "Agua"}, lang="es")
    assert await live.refresh_due() == [w["id"]] and provider.calls == []
    _, book2, live2, _ = live_apps(tmp_path / "b", Scripted(SCREEN), FakeWeather(), app_live_schedule=True)
    l2 = book2.create("live", {"what": "Entrenos", "instruction": "x"}, lang="es")
    assert await live2.refresh_due() == [l2["id"]]


@pytest.mark.anyio
async def test_a_paused_live_app_is_not_refreshed(tmp_path):
    provider = Scripted()
    _, book, live, _ = live_apps(tmp_path, provider)
    made = book.create("live", {"what": "Entrenos", "instruction": "x"}, lang="es")
    book.set_state(made["id"], paused=True)
    assert (await live.get(made["id"]))["live"]["updated_at"] is None and provider.calls == []


def test_a_new_instruction_drops_the_last_screen(tmp_path):
    book = AppBook(settings(tmp_path), clock=Clock())
    made = book.create("live", {"what": "Entrenos", "instruction": "x"}, lang="es")
    book.save_snapshot(made["id"], {"made_at": NOW.isoformat(), "screen": 'root = Text("a")', "widget": None})
    book.update(made["id"], {"instruction": "y"})
    assert book.snapshot(made["id"]) is None


def test_a_live_app_has_no_entries(tmp_path):
    book = AppBook(settings(tmp_path), clock=Clock())
    made = book.create("weather", {"place": "Vigo"}, lang="es")
    with pytest.raises(AppError) as error:
        book.append(made["id"], {"value": 1})
    assert error.value.status == 409 and "no entries" in str(error.value)


def test_two_live_screens_with_different_names_are_two_apps(tmp_path):
    book = AppBook(settings(tmp_path), clock=Clock())
    book.create("live", {"what": "Precio del bitcoin", "instruction": "x"})
    assert book.find("live", {"what": "Precio del oro"}) is None
    assert book.find("live", {"what": "precio del bitcoin"}) is not None


# --- the endpoints ---------------------------------------------------------------------------------------------


def client(tmp_path, weather, provider=None, **kw) -> TestClient:
    cfg = settings(tmp_path, **kw)
    return TestClient(create_app(cfg, provider_of=lambda s, name: provider or Scripted(), check=lambda text: [], forecast=weather))


def test_the_endpoints_make_refresh_and_refuse_entries_for_a_live_app(tmp_path):
    weather = FakeWeather(forecast(), forecast(code=0))
    api = client(tmp_path, weather, app_refresh_min_seconds=60)
    made = api.post("/apps", json={"template": "weather", "params": {"place": "Vigo"}, "widget": True, "language": "es"}).json()
    assert made["live"]["updated_at"] is None and weather.calls == []  # making it reads nothing yet
    opened = api.get(f"/apps/{made['id']}").json()
    assert opened["live"]["updated_at"] and opened["widget_program"] and len(weather.calls) == 1
    refused = api.post(f"/apps/{made['id']}/entries", json={"values": {"value": 1}})
    assert refused.status_code == 409 and "no entries" in refused.json()["detail"]
    forced = api.post(f"/apps/{made['id']}/refresh")
    assert forced.status_code == 200 and forced.json()["data"]["summary"]["places"][0]["condition_text"] == "Despejado"
    soon = api.post(f"/apps/{made['id']}/refresh")
    assert soon.status_code == 429 and int(soon.headers["Retry-After"]) > 0
    listed = api.get("/apps").json()
    assert listed[0]["template_kind"] == "live" and listed[0]["note"] == ""


def test_refreshing_a_note_app_returns_it_as_it_is(tmp_path):
    api = client(tmp_path, FakeWeather())
    made = api.post("/apps", json={"template": "tracker", "params": {"what": "Agua"}}).json()
    again = api.post(f"/apps/{made['id']}/refresh")
    assert again.status_code == 200 and again.json()["program"] == made["program"] and "live" not in again.json()


def test_the_live_screen_is_made_through_the_endpoint_with_the_general_agent(tmp_path):
    provider = Scripted(SCREEN)
    api = client(tmp_path, FakeWeather(), provider)
    made = api.post("/apps", json={"template": "live", "params": {"what": "Entrenos", "instruction": "mis entrenos"}, "language": "es"}).json()
    opened = api.get(f"/apps/{made['id']}").json()
    assert "3 entrenos" in opened["program"] and opened["live"]["source"] == "agent"


# --- the agent's tools -----------------------------------------------------------------------------------------


def app_tools(tmp_path):
    book = AppBook(settings(tmp_path), today=date(2026, 10, 19))
    return book, {e.tool.name: e for e in apps_tools(book)}


def test_the_tool_descriptions_list_every_template_and_its_params(tmp_path):
    _, tools = app_tools(tmp_path)
    for name in ("app_make", "app_offer"):
        text = tools[name].tool.description
        for template in ("tracker", "checklist", "counter", "countdown", "weather", "live"):
            assert f"{template}: " in text, (name, template)
        assert "place (text" in text and "instruction (text, required" in text and "every (number" in text
        assert "never answer that you cannot" in text
    schema = tools["app_make"].tool.input_schema
    assert "weather" in schema["properties"]["template"]["description"] and schema["properties"]["widget"]["type"] == "boolean"


@pytest.mark.anyio
async def test_app_make_for_a_live_screen_needs_its_instruction_and_says_it_keeps_no_note(tmp_path):
    book, tools = app_tools(tmp_path)
    missing = await tools["app_make"].run({"template": "live", "params": {"what": "Bitcoin"}, "language": "es"})
    assert "needs instruction" in missing and book.listing() == []
    made = await tools["app_make"].run({"template": "live", "params": {"what": "Precio del bitcoin", "instruction": "el precio del bitcoin en euros"}, "language": "es", "widget": True})
    assert "keeps no note" in made and "every 60 minutes" in made and "widget" in made
    weather = await tools["app_make"].run({"template": "weather", "params": {"place": "Santiago de Compostela"}, "language": "es"})
    assert "Made the app Tiempo" in weather and "every 30 minutes" in weather


def test_the_question_card_of_a_weather_app_is_in_the_persons_words(tmp_path):
    _, tools = app_tools(tmp_path)
    title, detail = question_for(tools["app_make"], json.dumps({"template": "weather", "params": {"place": "Vigo"}, "language": "es"}), Settings())
    assert title == "Medra quiere crear la app Tiempo" and detail == "Plantilla: Tiempo\nSitios: Vigo"


def test_the_general_agent_knows_an_app_can_be_made_of_almost_anything_and_hands_it_to_make_app():
    text = load_agents()["general"].instructions
    assert "make_app" in text and "almost anything, including what is read from the web" in text
    assert load_agents()["general"].tools.count("make_app") == 1


@pytest.mark.anyio
async def test_a_screen_the_agent_wrote_for_a_live_app_is_what_shows(tmp_path):
    provider = Scripted(SCREEN, OTHER)
    _, book, live, clock = live_apps(tmp_path, provider)
    made = book.create("live", {"what": "Filo", "instruction": "ideas de filosofía"}, lang="es")
    first = await live.get(made["id"])
    assert "3 entrenos" in first["program"]
    own = 'root = Reply([t])\nt = TextContent("Tarjetas a pantalla completa")'
    book.set_screen(made["id"], own)
    shown = await live.get(made["id"])
    assert "Tarjetas a pantalla completa" in shown["program"] and "3 entrenos" not in shown["program"]
    clock.now = NOW + timedelta(hours=5)
    later = await live.get(made["id"])
    assert "Tarjetas a pantalla completa" in later["program"] and len(provider.calls) == 1  # its source is not asked again
