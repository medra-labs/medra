"""Using an app on the phone screen (medra/tools/screen.py): who may drive which app is one rule over the whole table of
steps, ways of starting and the person's choices; a run over recorded screens stops at a wrong field before it commits,
and at an app the agent was not given; every step says what changed and is done only when the change shows."""

import asyncio
import itertools
import json
from pathlib import Path

import pytest

from medra.harness.agents import AgentBook
from medra.harness.delegation import CHAIN
from medra.harness.loop import question_for, run_turn
from medra.harness.manifest import AgentManifest, Grant, Permission, Runs, tool_meta
from medra.providers.base import ToolCall
from medra.roles import KINDS
from medra.settings import PhoneControl, Settings
from medra.tools import screen
from medra.tools.registry import decide_entry
from medra.tools.screen import Action, Drives, Origin, Why, commit_word, may_drive, origin_now
from medra.wake.turn import TURN, TurnScope

SCREENS = json.loads((Path(__file__).parent / "fixtures" / "screens" / "booking.json").read_text())
APP = "com.example.booking"
ALL_TOOLS = list(screen.TOOLS.values())


def on(tmp_path=None, **control) -> Settings:
    dirs = {"agents_dir": tmp_path / "agents", "conversations_dir": tmp_path / "conversations", "notes_dir": tmp_path / "notes", "apps_dir": tmp_path / "apps"} if tmp_path else {}
    return Settings(check_enabled=False, phone_control=PhoneControl(on=True, **control), **dirs)


def agent(*grants: tuple[str, Permission], tools: list[str] | None = None) -> AgentManifest:
    return AgentManifest(id="general", name="Medra", icon="sparkles", description="", tools=ALL_TOOLS if tools is None else tools, grants=[Grant(tool=t, permission=p) for t, p in grants])


def test_the_settings_keep_it_off_and_ask_before_a_step_that_commits():
    p = Settings().phone_control
    assert p.on is False and p.max_steps == 40 and p.excluded_packages == [] and p.confirm_commits == "ask" and p.checker is True
    assert set(p.origins) == {o.value for o in Origin}
    assert {"es", "en"} <= set(p.commit_words) and all(p.commit_words.values())
    assert p.step_timeout_seconds > 0 and set(p.directions) == {"up", "down", "left", "right"}
    assert Settings().checker_model == "default" and KINDS["checker"].setting == "checker_model"
    # Off, no agent has the tools at all.
    assert screen.screen_tools(Settings()) == []


@pytest.mark.parametrize(
    ("text", "word"),
    [
        ("Enviar", "enviar"), ("Enviar mensaje", "enviar"), ("ENVÍA", "envía"), ("Pagar 12,50 €", "pagar"), ("Confirmar pedido", "confirmar"),
        ("Reservar", "reservar"), ("Eliminar chat", "eliminar"), ("Send", "send"), ("Place order", "pay"), ("Confirm booking", "confirm"), ("Delete", "delete"),
        ("Pay now", "pay"), ("Buy", "buy"),
        ("Fecha", None), ("Reservas", None), ("Mensajes", None), ("Sender", None), ("Atrás", None), ("Booking history", None), ("Cancelar", None),
    ],
)
def test_a_commit_word_is_found_as_a_whole_word_in_spanish_and_english(text, word):
    found = commit_word(Settings(), text)
    if word is None:
        assert found is None, text
    else:
        assert found is not None, text


# The answer for each step in a given app, by (a read?, the app's grant, the step commits, confirm_commits).
EXPECTED = {
    (True, None, c, f): (Permission.DENY, Why.NOT_GRANTED) for c in (False, True) for f in ("ask", "follow")
} | {
    (r, Permission.DENY, c, f): (Permission.DENY, Why.NEVER) for r in (False, True) for c in (False, True) for f in ("ask", "follow")
} | {
    (False, None, c, f): (Permission.DENY, Why.NOT_GRANTED) for c in (False, True) for f in ("ask", "follow")
} | {
    (True, g, c, f): (Permission.ALLOW, Why.ALLOWED) for g in (Permission.ALLOW, Permission.ASK) for c in (False, True) for f in ("ask", "follow")
} | {
    (False, Permission.ALLOW, False, "ask"): (Permission.ALLOW, Why.ALLOWED),
    (False, Permission.ALLOW, False, "follow"): (Permission.ALLOW, Why.ALLOWED),
    (False, Permission.ALLOW, True, "ask"): (Permission.ASK, Why.COMMIT),
    (False, Permission.ALLOW, True, "follow"): (Permission.ALLOW, Why.ALLOWED),
    (False, Permission.ASK, False, "ask"): (Permission.ASK, Why.ASK),
    (False, Permission.ASK, False, "follow"): (Permission.ASK, Why.ASK),
    (False, Permission.ASK, True, "ask"): (Permission.ASK, Why.COMMIT),
    (False, Permission.ASK, True, "follow"): (Permission.ASK, Why.ASK),
}

ROWS = list(itertools.product(Action, Origin, (None, Permission.ALLOW, Permission.ASK, Permission.DENY), (False, True), ("ask", "follow")))


def test_the_table_is_whole():
    assert {(a is Action.READ, g, c, f) for a, _, g, c, f in ROWS} == set(EXPECTED)


@pytest.mark.parametrize(("action", "origin", "grant", "commits", "confirm"), ROWS)
def test_may_drive_over_every_step_every_way_of_starting_and_every_choice(action, origin, grant, commits, confirm):
    s = on(confirm_commits=confirm)
    who = agent(*([(screen.key(APP), grant)] if grant else []))
    assert may_drive(s, who, APP, action, origin, commits) == EXPECTED[(action is Action.READ, grant, commits, confirm)]
    # Every tool decides by it: the loop's question and run_tool read the same answer through the tool's owner.
    tools = {e.tool.name: e for e in screen.screen_tools(s, drives=drives_on(SCREENS["form"]))}
    args = {"screen_id": "s1", "index": 1, "text": "x", "direction": "up", "commits": commits}
    args = {k: v for k, v in args.items() if k in tools[screen.TOOLS[action]].tool.input_schema["properties"]}
    if action in (Action.TAP, Action.TYPE) or not commits:
        token = CHAIN.set(("planner", "general")) if origin is Origin.DELEGATED else None
        turn = TURN.set(TurnScope("general", "r1", False)) if origin is Origin.ROUTINE else None
        try:
            assert decide_entry(who, tools[screen.TOOLS[action]], args) is may_drive(s, who, APP, action, origin_now(), commits=args.get("commits", False)).permission
        finally:
            if token:
                CHAIN.reset(token)
            if turn:
                TURN.reset(turn)


@pytest.mark.parametrize("action", list(Action))
@pytest.mark.parametrize("origin", list(Origin))
def test_what_is_denied_whatever_the_app_s_choice(action, origin):
    given = agent((screen.key(APP), Permission.ALLOW))
    assert may_drive(Settings(), given, APP, action, origin) == (Permission.DENY, Why.OFF)
    others = [o.value for o in Origin if o is not origin]
    assert may_drive(on(origins=others), given, APP, action, origin) == (Permission.DENY, Why.ORIGIN)
    assert may_drive(on(excluded_packages=[APP]), given, APP, action, origin) == (Permission.DENY, Why.EXCLUDED)
    without = agent((screen.key(APP), Permission.ALLOW), tools=[t for t in ALL_TOOLS if t != screen.TOOLS[action]])
    assert may_drive(on(), without, APP, action, origin) == (Permission.DENY, Why.NOT_GIVEN)
    never = agent((screen.key(APP), Permission.ALLOW), (screen.TOOLS[action], Permission.DENY))
    assert may_drive(on(), never, APP, action, origin) == (Permission.DENY, Why.NOT_GIVEN)
    # Before any screen was read only a read goes, and its app is decided when the screen comes back.
    first = may_drive(on(), given, None, action, origin)
    assert first == ((Permission.ALLOW, Why.FIRST_READ) if action is Action.READ else (Permission.DENY, Why.NO_SCREEN))


@pytest.mark.parametrize("action", list(Action))
@pytest.mark.parametrize("package", ["dev.medra.app", "dev.medra.app.q"])
def test_medra_s_own_screen_is_read_and_never_acted_on_whatever_was_granted(action, package):
    given = agent((screen.key(APP), Permission.ALLOW), (screen.key(package), Permission.ALLOW))
    assert may_drive(on(), given, package, action, Origin.CONVERSATION) == ((Permission.ALLOW if action is Action.READ else Permission.DENY), Why.OWN)
    assert not screen.is_own(on(), "dev.medra.application") and not screen.is_own(on(), APP)


@pytest.mark.parametrize("action", list(Action))
def test_the_notification_shade_over_the_app_is_read_and_never_acted_on(action):
    given = agent((screen.key(APP), Permission.ALLOW), (screen.key("com.android.systemui"), Permission.ALLOW))
    assert may_drive(on(), given, "com.android.systemui", action, Origin.ROUTINE) == ((Permission.ALLOW if action is Action.READ else Permission.DENY), Why.PASSING)


def test_a_tap_whose_screen_comes_back_under_the_shade_goes_on_without_stopping(tmp_path, monkeypatch):
    shade = {"done": True, "screen": {"id": "s2", "package": "com.android.systemui", "elements": [{"i": 0, "role": "text", "text": "Medra te pregunta"}]}}
    monkeypatch.setattr(screen, "ask", Phone(shown("form"), shade, shown("booked")))
    log = Recorded(monkeypatch)
    _, tapped, again = results(on(tmp_path, confirm_commits="follow", checker=False), agent((screen.key(APP), Permission.ALLOW)), [("screen_read", {}), ("screen_tap", {"screen_id": "s1", "index": 4}), ("screen_read", {})], "Reserva")
    assert "notification shade" in tapped and "Medra te pregunta" not in tapped
    assert "Screen s3 in com.example.booking" in again and log.events == []


def test_a_run_that_starts_on_medra_goes_on_once_the_app_is_open(tmp_path, monkeypatch):
    medra = {"done": True, "screen": {"id": "s0", "package": "dev.medra.app", "elements": [{"i": 0, "role": "text", "text": "Crea un contacto"}]}}
    phone = Phone(medra, shown("form"))
    monkeypatch.setattr(screen, "ask", phone)
    log = Recorded(monkeypatch)
    first, then = results(on(tmp_path), agent((screen.key(APP), Permission.ALLOW)), [("screen_read", {}), ("screen_read", {})], "Reserva")
    assert "Medra itself is in front" in first and "Crea un contacto" not in first
    assert "Screen s1 in com.example.booking" in then and log.events == []


def test_the_way_of_starting_is_read_from_the_run():
    assert origin_now() is Origin.CONVERSATION
    turn = TURN.set(TurnScope("general", "r1", False))
    try:
        assert origin_now() is Origin.ROUTINE
        token = CHAIN.set(("general", "planner"))
        assert origin_now() is Origin.DELEGATED
        CHAIN.reset(token)
    finally:
        TURN.reset(turn)


def drives_on(raw: dict) -> Drives:
    drives = Drives()
    drives.of().screen = screen.screen_of(raw)
    return drives


class Phone:
    """The phone as the server sees it: each step's body, answered with the next recorded answer."""

    def __init__(self, *answers):
        self.answers = list(answers)
        self.sent: list[dict] = []

    async def __call__(self, kind, body, seconds, holding=None):
        assert kind == "phone" and holding is None  # a step on the screen is never queued
        self.sent.append(body)
        return self.answers.pop(0)


def shown(name: str) -> dict:
    return {"done": True, "screen": SCREENS[name]}


class Model:
    """An agent's model that makes the calls it is given, one round each, and then answers."""

    def __init__(self, *calls: tuple[str, dict]):
        self.rounds = [ToolCall(f"c{n}", name, json.dumps(args)) for n, (name, args) in enumerate(calls)] + ["Hecho."]

    async def stream(self, messages, *, model, temperature=None, tools=None):
        yield self.rounds.pop(0)


def results(s: Settings, who: AgentManifest, calls: list[tuple[str, dict]], message: str, checker=None) -> list[str]:
    """What the model was told after each call, in order."""
    tools = {e.tool.name: e for e in screen.screen_tools(s, checker)}
    model = Model(*calls)
    seen: list[list] = []
    stream = model.stream

    async def watching(messages, **kw):
        seen.append(list(messages))
        async for item in stream(messages, **kw):
            yield item

    model.stream = watching

    async def go():
        return [e async for e in run_turn(who, s, model, [], message, locale="es", tools=tools)]

    assert asyncio.run(go())[-1].type == "done"
    return [m["content"] for m in seen[-1] if m["role"] == "tool"]


ASKED = "Resérvame mesa para dos el viernes 30/10/2026 a las 21:00 en la app de reservas"


def test_the_checker_stops_a_booking_with_the_wrong_date_before_it_is_sent(tmp_path, monkeypatch):
    s = on(tmp_path, confirm_commits="follow")
    who = agent((screen.key(APP), Permission.ALLOW))
    phone = Phone(shown("form"), shown("date_typed"), shown("booked"))
    monkeypatch.setattr(screen, "ask", phone)
    prompts: list[str] = []

    async def checker(prompt: str) -> str:
        prompts.append(prompt)
        wrong = "31/10/2026" in prompt and "30/10/2026" in prompt
        return json.dumps({"verdict": "stop", "field": "Fecha", "why": "shows 31/10/2026, asked for 30/10/2026"} if wrong else {"verdict": "ok"})

    told = results(s, who, [("screen_read", {}), ("screen_type", {"screen_id": "s1", "index": 1, "text": "31/10/2026"}), ("screen_tap", {"screen_id": "s2", "index": 4}), ("screen_read", {})], ASKED, checker)
    read, typed, tapped, after = told
    assert 'Screen s1 in com.example.booking' in read and '4 button "Reservar"' in read and '1 field hint "Fecha"' in read
    assert typed.startswith("Done on the phone: typed into element 1") and 'field "31/10/2026" hint "Fecha" focused' in typed
    # "Reservar" is a commit word: the checker read the person's request and the screen, and stopped it.
    assert len(prompts) == 1 and ASKED in prompts[0] and '"31/10/2026"' in prompts[0] and "tap element 4" in prompts[0]
    assert "the checker says Fecha is wrong" in tapped and "31/10/2026" in tapped and "Nothing was done" in tapped
    assert [b["action"] for b in phone.sent] == ["screen_read", "screen_type"]  # the tap never reached the phone
    assert phone.sent[1]["params"] == {"screen_id": "s1", "index": 1, "text": "31/10/2026"}
    # The run has stopped: no screen tool works again in it.
    assert "has stopped" in after and len(phone.sent) == 2


def test_with_the_right_date_the_checker_lets_it_through_and_the_step_is_done_once_it_shows(tmp_path, monkeypatch):
    s = on(tmp_path, confirm_commits="follow")
    who = agent((screen.key(APP), Permission.ALLOW))
    phone = Phone(shown("form"), shown("right_date_typed"), shown("booked"))
    monkeypatch.setattr(screen, "ask", phone)

    async def checker(prompt: str) -> str:
        return 'Looks right. {"verdict": "ok"}'

    _, _, tapped = results(s, who, [("screen_read", {}), ("screen_type", {"screen_id": "s1", "index": 1, "text": "30/10/2026"}), ("screen_tap", {"screen_id": "s2", "index": 4})], ASKED, checker)
    assert tapped.startswith('Done on the phone: tap element 4 "Reservar", and the screen shows it.')
    assert 'came: text "Reserva confirmada"' in tapped and 'went: ' in tapped and "Screen s3" in tapped
    assert phone.sent[2] == {"action": "screen_tap", "params": {"screen_id": "s2", "index": 4}, "title": "Pulsar «Reservar» en com.example.booking", "line": "Pulsa «Reservar»", "detail": ""}
    assert [b["line"] for b in phone.sent[:2]] == ["Mira la pantalla", "Escribe «30/10/2026»"]


def test_a_checker_that_cannot_be_read_or_reached_stops_the_step(tmp_path, monkeypatch):
    for checker in (None, lambda prompt: _said("ok, go ahead")):
        s = on(tmp_path, confirm_commits="follow")
        phone = Phone(shown("right_date_typed"))
        monkeypatch.setattr(screen, "ask", phone)
        _, tapped = results(s, agent((screen.key(APP), Permission.ALLOW)), [("screen_read", {}), ("screen_tap", {"screen_id": "s2", "index": 4})], ASKED, checker)
        assert "Stopped before the step that commits" in tapped and len(phone.sent) == 1


async def _said(text: str) -> str:
    return text


def test_a_run_stops_at_an_app_it_was_not_given_and_says_which_without_what_it_shows(tmp_path, monkeypatch):
    s = on(tmp_path)
    who = agent((screen.key(APP), Permission.ALLOW))
    phone = Phone(shown("form"), shown("chat"))
    monkeypatch.setattr(screen, "ask", phone)
    _, backed, again = results(s, who, [("screen_read", {}), ("screen_back", {}), ("screen_read", {})], "Reserva mesa")
    assert "com.whatsapp came up" in backed and "Medra was not given it" in backed
    assert "Nos vemos" not in backed and "Ana" not in backed
    assert "has stopped" in again and len(phone.sent) == 2


@pytest.mark.parametrize(("choice", "says"), [([("screen:com.whatsapp", Permission.DENY)], "said Never"), ([], "no agent uses")])
def test_an_app_on_never_or_excluded_stops_the_run_too(tmp_path, monkeypatch, choice, says):
    s = on(tmp_path, excluded_packages=[] if choice else ["com.whatsapp"])
    who = agent((screen.key(APP), Permission.ALLOW), *choice)
    monkeypatch.setattr(screen, "ask", Phone(shown("chat")))
    (read,) = results(s, who, [("screen_read", {})], "Mira el chat")
    assert says in read and "Nos vemos" not in read


def test_a_step_whose_screen_does_not_change_is_not_done(tmp_path, monkeypatch):
    s = on(tmp_path)
    who = agent((screen.key(APP), Permission.ALLOW))
    monkeypatch.setattr(screen, "ask", Phone(shown("form"), shown("form"), shown("form")))
    _, swiped, typed = results(s, who, [("screen_read", {}), ("screen_swipe", {"direction": "down"}), ("screen_type", {"screen_id": "s1", "index": 1, "text": "30/10/2026"})], "Reserva")
    assert "did not take effect" in swiped and not swiped.startswith("Done")
    assert "did not take" in typed and not typed.startswith("Done")


def test_steps_need_a_read_of_the_same_screen_and_a_run_has_its_steps(tmp_path, monkeypatch):
    s = on(tmp_path, max_steps=2)
    who = agent((screen.key(APP), Permission.ALLOW))
    phone = Phone(shown("form"), shown("date_typed"))
    monkeypatch.setattr(screen, "ask", phone)
    told = results(s, who, [("screen_read", {}), ("screen_tap", {"screen_id": "s7", "index": 1}), ("screen_type", {"screen_id": "s1", "index": 1, "text": "31/10/2026"}), ("screen_read", {})], "Reserva")
    assert "Call screen_read first" in told[1]
    assert told[2].startswith("Done on the phone: typed")
    assert "used its 2 steps" in told[3] and len(phone.sent) == 2


class Recorded:
    """The events a run on the screen puts in the log besides its steps."""

    def __init__(self, monkeypatch):
        self.events: list[tuple[str, dict]] = []

        async def record(type_, data):
            self.events.append((type_, data))
            return True

        monkeypatch.setattr(screen, "record", record)


@pytest.mark.parametrize(
    ("case", "stop"),
    [
        ("checker", {"why": "checker", "package": APP, "field": "Fecha"}),
        ("not_granted", {"why": "not_granted", "package": "com.whatsapp"}),
        ("never", {"why": "never", "package": "com.whatsapp"}),
        ("excluded", {"why": "excluded", "package": "com.whatsapp"}),
        ("steps", {"why": "steps", "package": APP}),
    ],
)
def test_a_run_that_stops_on_its_own_tells_the_phone_why_once(tmp_path, monkeypatch, case, stop):
    log = Recorded(monkeypatch)
    s = on(tmp_path, confirm_commits="follow", excluded_packages=["com.whatsapp"] if case == "excluded" else [], max_steps=1 if case == "steps" else 40)
    grants = [(screen.key(APP), Permission.ALLOW)] + ([("screen:com.whatsapp", Permission.DENY)] if case == "never" else [])
    if case == "checker":
        monkeypatch.setattr(screen, "ask", Phone(shown("date_typed")))
        calls = [("screen_read", {}), ("screen_tap", {"screen_id": "s2", "index": 4}), ("screen_read", {})]
        checker = lambda prompt: _said('{"verdict": "stop", "field": "Fecha", "why": "wrong day"}')  # noqa: E731
    elif case == "steps":
        monkeypatch.setattr(screen, "ask", Phone(shown("form")))
        calls, checker = [("screen_read", {}), ("screen_read", {}), ("screen_read", {})], None
    else:
        monkeypatch.setattr(screen, "ask", Phone(shown("chat")))
        calls, checker = [("screen_read", {}), ("screen_read", {})], None
    results(s, agent(*grants), calls, ASKED, checker)
    assert log.events == [("screen_stop", stop)]


def test_a_run_that_goes_well_says_no_stop(tmp_path, monkeypatch):
    log = Recorded(monkeypatch)
    monkeypatch.setattr(screen, "ask", Phone(shown("form"), shown("date_typed")))
    results(on(tmp_path), agent((screen.key(APP), Permission.ALLOW)), [("screen_read", {}), ("screen_type", {"screen_id": "s1", "index": 1, "text": "31/10/2026"})], "Reserva")
    assert log.events == []


def test_a_step_line_the_person_rewrote_with_a_blank_it_does_not_have_still_shows():
    s = on(step_lines={"tap": {"es": "Pulsa {nada}"}})
    assert screen.short_line(s, Action.TAP, screen.Said("screen_tap", {"element": "OK"}), "es") == "Pulsa {nada}"
    assert screen.short_line(Settings(), Action.SWIPE, screen.Said("screen_swipe", {"direction": "hacia arriba"}), "es") == "Desliza hacia arriba"
    assert set(Settings().phone_control.step_lines) == {a.value for a in Action}


def test_phone_answers_that_are_not_a_screen(tmp_path, monkeypatch):
    s = on(tmp_path)
    who = agent((screen.key(APP), Permission.ALLOW))
    monkeypatch.setattr(screen, "ask", Phone({"done": False, "why": "shizuku_off"}, None))
    failed, unanswered = results(s, who, [("screen_read", {}), ("screen_read", {})], "Reserva")
    assert "could not do it" in failed and "shizuku_off" in failed
    assert "did not answer" in unanswered


def test_every_step_is_a_phone_tool_whose_question_says_it_in_the_person_s_words():
    s = on(confirm_commits="ask")
    drives = drives_on(SCREENS["form"])
    tools = {e.tool.name: e for e in screen.screen_tools(s, drives=drives)}
    assert set(tools) == set(ALL_TOOLS) and all(tool_meta(e.tool).runs is Runs.PHONE for e in tools.values())
    title, detail = question_for(tools["screen_tap"], json.dumps({"screen_id": "s1", "index": 4}), s, "es", "Medra")
    assert title == "Medra quiere pulsar «Reservar» en com.example.booking"
    assert detail == "Este paso envía, paga, confirma o borra algo."
    assert question_for(tools["screen_swipe"], json.dumps({"direction": "up"}), s, "es", "Medra")[0] == "Medra quiere deslizar hacia arriba en com.example.booking"
    assert question_for(tools["screen_back"], "{}", s, "en", "Medra")[0] == "Medra wants to go back in com.example.booking"
    assert question_for(tools["screen_type"], json.dumps({"screen_id": "s1", "index": 1, "text": "30/10"}), s, "es", "Medra")[0] == "Medra quiere escribir «30/10» en com.example.booking"
    # A tap on "Reservar" asks even with the app on Siempre; a plain field does not.
    siempre = agent((screen.key(APP), Permission.ALLOW))
    assert decide_entry(siempre, tools["screen_tap"], {"screen_id": "s1", "index": 4}) is Permission.ASK
    assert decide_entry(siempre, tools["screen_tap"], {"screen_id": "s1", "index": 1}) is Permission.ALLOW


def test_the_screen_is_given_one_line_per_element():
    s = on(max_elements=5)
    text = screen.listing(s, screen.screen_of(SCREENS["chat"]))
    lines = text.splitlines()
    assert lines[0].startswith("Screen s9 in com.whatsapp (4 elements)")
    assert lines[1:] == ['0 text "Ana"', '1 text "Nos vemos a las 8 en la plaza"', '2 field hint "Mensaje"', '3 button hint "Enviar"']
    assert "bounds" not in text


def test_an_element_that_can_be_checked_says_whether_it_is_and_turning_it_shows_as_a_change():
    s = on()
    raw = {"id": "s1", "package": "com.android.settings", "elements": [
        {"i": 0, "role": "switch", "text": "Wi-Fi", "checked": True},
        {"i": 1, "role": "switch", "text": "Bluetooth", "checked": False},
        {"i": 2, "role": "button", "text": "Guardar"},
        {"i": 3, "role": "switch", "text": "NFC", "checked": "yes"},
    ]}
    before = screen.screen_of(raw)
    assert [e.checked for e in before.elements] == [True, False, None, None]
    assert [screen.element_line(s, e) for e in before.elements] == ['0 switch "Wi-Fi" checked', '1 switch "Bluetooth" not checked', '2 button "Guardar"', '3 switch "NFC"']
    turned = dict(raw, id="s2", elements=[dict(raw["elements"][0]), dict(raw["elements"][1], checked=True), *raw["elements"][2:]])
    assert screen.changes(s, before, screen.screen_of(turned)) == ['came: switch "Bluetooth" checked', 'went: switch "Bluetooth" not checked']


def test_the_person_gives_an_agent_one_app_on_the_screen(tmp_path):
    book = AgentBook(Settings(agents_dir=tmp_path / "agents"))
    assert "screen_tap" in book.get("general").tools
    book.set_tool("general", screen.key(APP), "allow")
    assert screen.granted(book.get("general"), screen.key(APP)) is Permission.ALLOW
    book.set_tool("general", screen.key(APP), None)
    assert screen.granted(book.get("general"), screen.key(APP)) is None


def test_the_phone_sets_and_reads_back_an_agent_s_choice_for_one_app(tmp_path):
    from fastapi.testclient import TestClient

    from medra.server import create_app
    from medra.settings import PhoneActions

    s = on(tmp_path).model_copy(update={"phone_actions": PhoneActions(dir=tmp_path / "phone")})
    with TestClient(create_app(s)) as c:
        assert c.post("/agents/general/tools", json={"tool": screen.key(APP), "permission": "ask"}).status_code == 200
        rows = {r["tool"]: r for r in c.get("/agents/general/tools").json()["tools"]}
        assert rows[screen.key(APP)]["app"] == APP and rows[screen.key(APP)]["permission"] == "ask" and "screen_tap" in rows
        assert c.post("/agents/general/tools", json={"tool": "screen:", "permission": "ask"}).status_code >= 400
