"""One view of everything Medra knows about the person (docs/plans/phase-1-memory.md, batch 2): `GET /memory/about` gives
facts, preferences, note lines and proposals in one shape with their origins, and `POST /memory/about/{kind}/{id}/{action}`
changes one through `apply`, answering with the item as read back. Every kind and action is in one table, refused pairs
included. Every fixture here is invented."""

import json
from datetime import datetime, timedelta
from urllib.parse import quote

import pytest
from fastapi.testclient import TestClient

from medra.learning.facts import FactBook
from medra.learning.inferred import InferredStore
from medra.learning.naming import NAME_MODEL
from medra.learning.visits import PLACE_MODEL
from medra.memory.book import SOURCES, MemoryBook
from medra.form import FormStore
from medra.memory.view import ACCEPT, ACTIONS, CORRECT, DIMENSION, DISMISS, FACT, FORGET, HOLDS, INVALIDATE, INVALIDATED, KINDS, LEARNED, NOT_A_PLACE, NOTE, NOTE_PROPOSAL, OFFERS, PLACE, PLACE_STATES, PREFERENCE, PROPOSED, RESTORE, UNKNOWN, WAITING, actions_of
from medra.profile import Profile
from medra.server import create_app
from medra.settings import Form, MemoryViewSettings, Settings

STUDY = "# Study\n- Studies in the evening\n- Likes 45 minute blocks\n"
SLEEP = {"id": "sleep.window", "kind": "sleep", "value": {"start": "23:30", "end": "07:10", "hours": 7.6}, "evidence": 5, "confidence": 0.8, "sources": {"screen": 5}}
APP = {"id": "app.reader", "kind": "app", "value": {"app": "org.example.reader", "label": "Reader", "minutes": 25, "hours": [21, 23]}, "evidence": 7, "confidence": 0.7, "sources": {"app_use": 7}}
SHAPE = {"kind", "id", "text", "origin", "valid_from", "valid_until", "state", "actions", "context"}


def settings(tmp_path, **kw) -> Settings:
    kw.setdefault("form", Form(on=True, dir=tmp_path / "form", half_life_days=None))
    s = Settings(apps_dir=tmp_path / "apps", notes_dir=tmp_path / "notes", agents_dir=tmp_path / "agents", conversations_dir=tmp_path / "conversations", profile_file=tmp_path / "profile.json", check_enabled=False, **kw)
    s.learning = s.learning.model_copy(update={"dir": tmp_path / "learning"})
    return s


def make_world(tmp_path, **kw):
    cfg = settings(tmp_path, **kw)
    cfg.notes_dir.mkdir(parents=True)
    (cfg.notes_dir / "study.md").write_text(STUDY)
    memory = MemoryBook.of(cfg)
    memory.person_changes("study", "invalidate", 2, was="- Likes 45 minute blocks", reason="changed")
    facts = FactBook(cfg)
    facts.consolidate([SLEEP, APP])
    facts.forget("app.reader")
    profile = Profile(cfg)
    profile.set("style", "warm")
    profile.set("style", "playful")
    profile.learn("length", "short", 0.7)
    profile.propose("visual", "mixed", 0.6, "Most answers they kept had a figure")
    # A change to a note proposed from a conversation (memory/proposals.py), waiting for the person.
    proposed = {"id": "np1", "op": "add", "note": "study", "line": None, "new": "Studies with music on", "reason": "They said so", "source": {"conversation": "c1", "seq": 4, "agent": "study"},
                "untrusted": False, "state": "proposed", "made": datetime.now().astimezone().isoformat(timespec="seconds")}
    (memory.meta_dir / "proposals.json").write_text(json.dumps({"proposals": [proposed]}))
    add_places(cfg)
    add_form(cfg)
    return cfg, TestClient(create_app(cfg))


def add_form(cfg) -> None:
    """The learned form of an invented person: length learned far from where it started (proposed), visual learned near
    the middle (applied), interrupt set by the person."""
    store = FormStore(cfg)
    now = datetime.now().astimezone()
    for i in range(25):
        store.observe("asked_shorter", {}, now, seen=f"s{i}")
    for i in range(12):
        store.observe("screen_opened", {}, now, seen=f"o{i}")
        store.observe("screen_skipped", {}, now, seen=f"k{i}")
    store.set_person("interrupt", 0.8)


def add_places(cfg) -> None:
    """Three invented places found from the visits: one Medra named, one it asks about as a home, one not looked up yet."""
    inferred = InferredStore(cfg)
    now = datetime.now().astimezone().replace(microsecond=0)
    start, end = now - timedelta(days=3), now - timedelta(days=1)

    def place(pid: str, visits: int) -> dict:
        value = {"place": pid, "lat": 1.0, "lon": 2.0, "radius_m": 30.0, "visits": visits, "days": visits, "habitual": visits > 2, "groups": [{"group": 0, "visits": visits, "minutes": 60}]}
        return {"id": f"place.{pid}", "kind": "place", "model": PLACE_MODEL, "version": "1", "start": start.isoformat(), "end": end.isoformat(), "value": value, "confidence": 0.9}

    def name(pid: str, value: dict, confidence: float, options: list[str]) -> dict:
        alternatives = [{"value": {"name": o, "category": "cafe", "ref": f"ref-{i}"}, "p": round(0.5 / len(options), 3)} for i, o in enumerate(options)]
        return {"id": f"place_name.{pid}.0", "kind": "place_name", "model": NAME_MODEL, "version": "1", "start": start.isoformat(), "end": end.isoformat(),
                "value": {"place": pid, "group": 0, **value}, "confidence": confidence, "alternatives": alternatives}

    inferred.replace("place", PLACE_MODEL, start - timedelta(days=1), now, [place("p1", 5), place("p2", 9), place("p3", 1)])
    inferred.replace("place_name", NAME_MODEL, start - timedelta(days=1), now, [
        name("p1", {"status": "named", "name": "Cafe Example", "category": "cafe"}, 0.8, ["Cafe Example"]),
        name("p2", {"status": "ask", "why": "home", "category": "home"}, 0.6, []),
    ])


@pytest.fixture
def world(tmp_path):
    return make_world(tmp_path)


def about(client, **params) -> dict:
    response = client.get("/memory/about", params={"lang": "es", **params})
    assert response.status_code == 200, response.text
    return {s["id"]: s for s in response.json()["sections"]}


def every_item(client) -> list[dict]:
    return [i for s in about(client).values() for i in s["items"]]


def pick(client, kind: str, state: str) -> dict:
    return next(i for i in every_item(client) if i["kind"] == kind and i["state"] == state and not i["context"].get("heading"))


def act(client, item: dict, action: str, body: dict | None = None):
    return client.post(f"/memory/about/{item['kind']}/{quote(item['id'], safe='')}/{action}", params={"lang": "es"}, json=body)


# --- reading ----------------------------------------------------------------------------------------------------------


def test_the_view_has_every_section_in_order_and_one_shape(world):
    cfg, client = world
    sections = about(client)
    assert list(sections) == ["facts", "places", "dimensions", "preferences", "notes", "proposals"]
    assert sections["facts"]["title"] == "Lo que he aprendido" and sections["notes"]["title"] == "Tus notas"
    for item in every_item(client):
        assert set(item) == SHAPE, item
        assert item["origin"] is None or item["origin"]["kind"] in SOURCES
        assert item["actions"] == actions_of(item["kind"], item["state"])
    facts = sections["facts"]["items"]
    assert [(f["id"], f["state"]) for f in facts] == [("sleep.window", HOLDS), ("app.reader", INVALIDATED)]
    assert facts[0]["origin"] == {"kind": "signal", "id": None, "agent": "sleep"} and facts[0]["valid_from"] and facts[1]["valid_until"]
    prefs = {(p["id"], p["state"]): p for p in sections["preferences"]["items"]}
    assert set(prefs) == {("style", HOLDS), ("length", LEARNED), ("style", INVALIDATED)}
    # In the phone's language, the choice as the person reads it.
    assert prefs[("style", HOLDS)]["text"].startswith("Mantén un tono ligero") and prefs[("style", HOLDS)]["origin"]["kind"] == "person"
    assert prefs[("style", INVALIDATED)]["context"]["value"] == "warm" and prefs[("length", LEARNED)]["origin"]["kind"] == "signal"
    notes = sections["notes"]["items"]
    assert [(n["text"], n["state"]) for n in notes] == [("Study", HOLDS), ("Studies in the evening", HOLDS), ("Likes 45 minute blocks", INVALIDATED)]
    assert notes[1]["origin"]["kind"] == "outside" and notes[2]["context"]["reason"] == "changed" and notes[0]["context"]["heading"]
    assert notes[1]["context"]["group_title"]
    proposal, note_proposal = sections["proposals"]["items"]
    assert proposal["state"] == WAITING and proposal["actions"] == [] and proposal["context"]["preference"] == "visual"
    assert note_proposal["kind"] == NOTE_PROPOSAL and note_proposal["state"] == WAITING and note_proposal["actions"] == []
    assert note_proposal["text"] == "Studies with music on" and note_proposal["origin"] == {"kind": "conversation", "id": "c1", "agent": "study"}
    assert note_proposal["context"]["op"] == "add" and note_proposal["context"]["expires"]


# Every reason the memory book and the fact book record by themselves (memory/book.py, learning/facts.py).
RECORDED_REASONS = ["edited", "updated", "invalidated", "deleted", "dropped", "outside", "not_seen", "forgotten"]


def test_every_recorded_reason_is_said_in_the_persons_words():
    reasons = MemoryViewSettings().reasons
    assert sorted(reasons) == sorted(RECORDED_REASONS)
    for code, words in reasons.items():
        assert words.get("en") and words.get("es") and words["es"] != code


@pytest.mark.parametrize("op,body,lang,expected", [
    ("edit", {"text": "- Likes 50 minute blocks"}, "es", "lo cambiaste"),
    ("edit", {"text": "- Likes 50 minute blocks"}, "en", "you changed it"),
    ("invalidate", {}, "es", "ya no es así"),
    ("invalidate", {"reason": "se aburre"}, "es", "se aburre"),
])
def test_a_line_in_the_history_says_why_in_the_persons_words(tmp_path, op, body, lang, expected):
    cfg = settings(tmp_path)
    cfg.notes_dir.mkdir(parents=True)
    (cfg.notes_dir / "study.md").write_text(STUDY)
    MemoryBook.of(cfg).person_changes("study", op, 1, text=body.get("text"), was="- Studies in the evening", reason=body.get("reason"))
    client = TestClient(create_app(cfg))
    notes = client.get("/memory/about", params={"lang": lang, "section": "notes"}).json()["sections"][0]["items"]
    gone = next(i for i in notes if i["state"] == INVALIDATED)
    assert gone["text"] == "Studies in the evening" and gone["context"]["reason"] == expected


def test_the_note_of_facts_shows_as_facts_not_twice(world):
    cfg, client = world
    client.post("/learning/facts/sleep.window", json={"text": "I sleep late"})
    notes = about(client)["notes"]["items"]
    assert all(n["context"]["note"] == "study" for n in notes)


def test_sections_page_and_narrow(tmp_path):
    cfg, client = make_world(tmp_path, memory_view=MemoryViewSettings(max_items=1, sections=["notes", "facts"]))
    sections = about(client)
    assert list(sections) == ["notes", "facts"]
    assert len(sections["notes"]["items"]) == 1 and sections["notes"]["total"] == 3 and sections["notes"]["more"]
    last = about(client, section="notes", offset=2)
    assert list(last) == ["notes"] and last["notes"]["items"][0]["state"] == INVALIDATED and not last["notes"]["more"]
    group = MemoryBook.of(cfg).group_of(MemoryBook.of(cfg).meta("study"))
    other = next(g.id for g in cfg.memory_groups if g.id != group)
    assert about(client, section="notes", group=other)["notes"]["total"] == 0
    assert about(client, section="notes", group=group)["notes"]["total"] == 3
    assert client.get("/memory/about", params={"section": "proposals"}).status_code == 404
    assert client.get("/memory/about", params={"group": "nowhere"}).status_code == 404


def test_off_the_view_is_not_there(tmp_path):
    cfg, client = make_world(tmp_path, memory_view=MemoryViewSettings(on=False))
    assert client.get("/memory/about").status_code == 404
    assert client.post("/memory/about/fact/sleep.window/forget").status_code == 404
    assert FactBook(cfg).get("sleep.window")


def test_places_show_named_and_waiting_for_a_name(world):
    cfg, client = world
    places = about(client)["places"]
    assert places["title"] == "Lugares" and places["kinds"] == [PLACE]
    rows = [(p["id"], p["state"], p["text"], p["context"]["status"]) for p in places["items"]]
    # Named first, then waiting, the most visited first; a place not looked up yet shows too.
    assert rows == [("p1.0", LEARNED, "Cafe Example", "named"), ("p2.0", WAITING, "", "ask"), ("p3.0", WAITING, "", "unnamed")]
    named, home, unnamed = places["items"]
    assert named["origin"] == {"kind": "signal", "id": None, "agent": "places"} and named["context"]["options"] == ["Cafe Example"]
    assert named["context"]["visits"] == 5 and named["context"]["habitual"] and named["valid_from"]
    assert home["context"]["why"] == "home" and home["context"]["category"] == "home" and home["context"]["visits"] == 9
    assert unnamed["context"]["visits"] == 1 and unnamed["context"]["confidence"] is None
    # Where the person was is not in the view: no coordinates leave with it.
    assert all("lat" not in p["context"] and "lon" not in p["context"] for p in places["items"])


def accepted(cfg, place: str, group: int = 0) -> dict:
    """The person's answer about a place, as the naming keeps it."""
    lookups = json.loads((cfg.learning.dir / "places" / "lookups.json").read_text())
    return lookups[place]["accepted"][str(group)]


def place_item(client, pid: str) -> dict:
    return next(i for i in about(client)["places"]["items"] if i["id"] == f"{pid}.0")


def test_a_place_is_named_with_one_of_its_choices_and_never_asked_again(world):
    cfg, client = world
    named = place_item(client, "p1")
    # Learned: Medra does not ask, but its options stay to choose from.
    assert named["context"]["choices"] == [{"ref": "ref-0", "name": "Cafe Example", "category": "cafe"}] and not named["context"]["asking"]
    # A question names one of its choices by ref; the read back holds and keeps the choice's kind for the ranking.
    response = act(client, named, CORRECT, {"value": "ref-0"})
    assert response.status_code == 200, response.text
    read = response.json()["item"]
    assert read["text"] == "Cafe Example" and read["state"] == HOLDS and read["actions"] == [CORRECT, NOT_A_PLACE, FORGET]
    assert accepted(cfg, "p1") | {"at": None} == {"status": "confirmed", "name": "Cafe Example", "category": "cafe", "ref": "ref-0", "source": "person", "at": None}
    assert act(client, read, CORRECT, {"value": "ref-9"}).status_code == 400
    assert act(client, read, CORRECT, {"text": "   "}).status_code == 400
    assert act(client, read, CORRECT, {"value": 3}).status_code == 400


def test_a_home_question_offers_home_in_the_persons_words(world):
    cfg, client = world
    home = place_item(client, "p2")
    assert home["state"] == WAITING and home["context"]["asking"]
    assert home["context"]["choices"] == [{"ref": "home", "name": "Casa", "category": "home"}]
    read = act(client, home, CORRECT, {"value": "home"}).json()["item"]
    assert read["text"] == "Casa" and read["context"]["category"] == "home" and read["context"]["choices"] == []
    # A place not looked up yet takes a name of the person's too.
    read = act(client, place_item(client, "p3"), CORRECT, {"text": "Invented gym"}).json()["item"]
    assert read["text"] == "Invented gym" and read["state"] == HOLDS


def test_how_medra_asks_is_a_setting(tmp_path):
    asking = {}
    for ask in ("as_it_comes", "weekly", "never"):
        cfg = settings(tmp_path / ask)
        cfg.learning.places.ask = ask  # type: ignore[assignment]
        cfg.learning.places.review_weekday = 1 if datetime.now().isoweekday() != 1 else 2  # never today
        cfg.notes_dir.mkdir(parents=True)
        add_places(cfg)
        client = TestClient(create_app(cfg))
        asking[ask] = place_item(client, "p2")["context"]["asking"]
        # Whatever it says, the place can still be named when the person likes.
        assert place_item(client, "p2")["actions"] == [CORRECT, NOT_A_PLACE, FORGET]
    assert asking == {"as_it_comes": True, "weekly": False, "never": False}


def test_without_places_the_section_is_empty(tmp_path):
    cfg, client = make_world(tmp_path)
    for kind in ("place", "place_name"):
        for f in (cfg.learning.dir / "inferred" / kind).glob("*.jsonl"):
            f.unlink()
    assert about(client)["places"]["items"] == []


# --- what each item offers ----------------------------------------------------------------------------------------------


def test_what_each_kind_offers_by_state():
    assert actions_of(NOTE, HOLDS) == [CORRECT, INVALIDATE]
    assert actions_of(NOTE, INVALIDATED) == [RESTORE]
    assert actions_of(FACT, HOLDS) == [CORRECT, FORGET]
    assert actions_of(FACT, INVALIDATED) == [RESTORE]
    assert actions_of(PREFERENCE, HOLDS) == [CORRECT, FORGET]
    assert actions_of(PREFERENCE, LEARNED) == [CORRECT]
    assert actions_of(PREFERENCE, INVALIDATED) == [RESTORE]
    assert actions_of(PROPOSED, WAITING) == []
    assert actions_of(NOTE_PROPOSAL, WAITING) == []
    assert {state: actions_of(PLACE, state) for state in set(PLACE_STATES.values())} == {state: [CORRECT, NOT_A_PLACE, FORGET] for state in (HOLDS, LEARNED, WAITING)}
    assert actions_of(DIMENSION, HOLDS) == [CORRECT, FORGET] and actions_of(DIMENSION, LEARNED) == [CORRECT] and actions_of(DIMENSION, UNKNOWN) == [CORRECT]
    assert actions_of(DIMENSION, WAITING) == [CORRECT, ACCEPT, DISMISS] and actions_of(DIMENSION, INVALIDATED) == []
    assert set(OFFERS) == set(KINDS)
    assert all(a in ACTIONS for states in OFFERS.values() for actions in states.values() for a in actions)


# --- every kind × every action ------------------------------------------------------------------------------------------


def note_text(cfg) -> str:
    return (cfg.notes_dir / "study.md").read_text()


def fact_ids(cfg) -> set[str]:
    return {f["id"] for f in FactBook(cfg).listing("en")["facts"]}


# kind, action, the state of the item it is done to, the body, the status, and a check of the item read back and the disk.
CASES = [
    (NOTE, CORRECT, HOLDS, {"text": "Studies at night"}, 200, lambda cfg, item: item["state"] == HOLDS and item["context"]["line"] == "- Studies at night" and item["origin"]["kind"] == "person" and "- Studies at night\n" in note_text(cfg)),
    (NOTE, INVALIDATE, HOLDS, {"reason": "moved"}, 200, lambda cfg, item: item["state"] == INVALIDATED and item["context"]["reason"] == "moved" and item["valid_until"] and item["text"] not in note_text(cfg)),
    (NOTE, RESTORE, INVALIDATED, None, 200, lambda cfg, item: item["state"] == HOLDS and item["origin"]["kind"] == "outside" and "- Likes 45 minute blocks" in note_text(cfg)),
    (NOTE, FORGET, HOLDS, None, 405, None),
    (FACT, CORRECT, HOLDS, {"text": "I sleep from midnight to eight"}, 200, lambda cfg, item: item["text"] == "I sleep from midnight to eight" and item["context"]["corrected"] and FactBook(cfg).get("sleep.window")["person"]["text"] == item["text"]),
    (FACT, FORGET, HOLDS, None, 200, lambda cfg, item: item["state"] == INVALIDATED and item["context"]["reason"] == "olvidado" and "sleep.window" not in fact_ids(cfg)),
    (FACT, RESTORE, INVALIDATED, None, 200, lambda cfg, item: item["state"] == HOLDS and "app.reader" in fact_ids(cfg) and "app.reader" not in FactBook(cfg).listing()["forgotten"]),
    (FACT, INVALIDATE, HOLDS, None, 405, None),
    (PREFERENCE, CORRECT, HOLDS, {"value": "direct"}, 200, lambda cfg, item: item["context"]["value"] == "direct" and item["text"].startswith("Sé directo") and Profile(cfg).row("style")["value"] == "direct"),
    (PREFERENCE, FORGET, HOLDS, None, 200, lambda cfg, item: item["state"] == INVALIDATED and item["context"]["value"] == "playful" and Profile(cfg).row("style")["source"] == "default"),
    (PREFERENCE, RESTORE, INVALIDATED, None, 200, lambda cfg, item: item["state"] == HOLDS and Profile(cfg).row("style")["value"] == "warm" and Profile(cfg).history("style")[0]["value"] == "playful"),
    (PREFERENCE, INVALIDATE, HOLDS, None, 405, None),
    (NOTE, NOT_A_PLACE, HOLDS, None, 405, None),
    (FACT, NOT_A_PLACE, HOLDS, None, 405, None),
    (PREFERENCE, NOT_A_PLACE, HOLDS, None, 405, None),
    (PLACE, CORRECT, LEARNED, {"text": "  The  corner cafe "}, 200, lambda cfg, item: item["state"] == HOLDS and item["text"] == "The corner cafe" and item["origin"]["kind"] == "person" and item["context"]["status"] == "confirmed" and accepted(cfg, "p1")["status"] == "confirmed"),
    (PLACE, NOT_A_PLACE, LEARNED, None, 200, lambda cfg, item: item["state"] == HOLDS and item["context"]["status"] == "not_place" and not item["context"]["asking"] and accepted(cfg, "p1")["status"] == "not_place"),
    (PLACE, FORGET, LEARNED, None, 200, lambda cfg, item: item is None and accepted(cfg, "p1")["status"] == "forgotten"),
    *[(PLACE, action, LEARNED, None, 405, None) for action in (INVALIDATE, RESTORE)],
    # A dimension's slider: the person's value, forgotten, and a large change proposed, accepted or dismissed.
    (DIMENSION, CORRECT, LEARNED, {"value": 0.3}, 200, lambda cfg, item: item["id"] == "visual" and item["state"] == HOLDS and item["context"]["value"] == 0.3 and item["context"]["source"] == "person" and FormStore(cfg).person("visual")["value"] == 0.3),
    (DIMENSION, FORGET, HOLDS, None, 200, lambda cfg, item: item["id"] == "interrupt" and item["state"] == UNKNOWN and item["context"]["value"] is None and FormStore(cfg).person("interrupt") is None),
    (DIMENSION, ACCEPT, WAITING, None, 200, lambda cfg, item: item["id"] == "length" and item["state"] == LEARNED and item["context"]["value"] == item["context"]["learned"] > 0.9 and item["context"]["proposal"] is None and FormStore(cfg).proposals() == []),
    (DIMENSION, DISMISS, WAITING, None, 200, lambda cfg, item: item["id"] == "length" and item["state"] == UNKNOWN and item["context"]["value"] is None and FormStore(cfg).proposals() == []),
    *[(DIMENSION, action, HOLDS, None, 405, None) for action in (INVALIDATE, RESTORE, NOT_A_PLACE)],
    # Only a dimension decides a proposal in the view; the other kinds never do.
    *[(kind, action, state, None, 405, None) for kind, state in ((NOTE, HOLDS), (FACT, HOLDS), (PREFERENCE, HOLDS), (PLACE, LEARNED)) for action in (ACCEPT, DISMISS)],
    *[(PROPOSED, action, WAITING, None, 405, None) for action in ACTIONS],
    *[(NOTE_PROPOSAL, action, WAITING, None, 405, None) for action in ACTIONS],
]


def test_the_table_has_every_kind_and_action():
    assert {(kind, action) for kind, action, *_ in CASES} == {(k, a) for k in KINDS for a in ACTIONS}


@pytest.mark.parametrize("kind,action,state,body,status,check", CASES, ids=[f"{c[0]}-{c[1]}" for c in CASES])
def test_every_kind_and_action(tmp_path, kind, action, state, body, status, check):
    cfg, client = make_world(tmp_path)
    item = pick(client, kind, state)
    response = act(client, item, action, body)
    assert response.status_code == status, response.text
    if check is None:
        return
    read = response.json()["item"]
    if read is None:  # forgotten without a history: it is gone from the view
        assert check(cfg, read) and all(i["id"] != item["id"] or i["kind"] != kind for i in every_item(client))
        return
    assert set(read) == SHAPE and check(cfg, read), read
    # What the answer says is what the view says now.
    assert read in every_item(client)


# An action the kind takes, on an item in a state that does not offer it.
REFUSED_NOW = [
    (FACT, CORRECT, INVALIDATED, {"text": "x"}, 409),
    (FACT, RESTORE, HOLDS, None, 409),
    (NOTE, RESTORE, HOLDS, None, 409),
    (NOTE, INVALIDATE, INVALIDATED, None, 409),
    (PREFERENCE, FORGET, LEARNED, None, 409),
    (DIMENSION, FORGET, LEARNED, None, 409),
    (DIMENSION, ACCEPT, LEARNED, None, 409),
    (DIMENSION, DISMISS, HOLDS, None, 409),
]


@pytest.mark.parametrize("kind,action,state,body,status", REFUSED_NOW, ids=[f"{c[0]}-{c[1]}-{c[2]}" for c in REFUSED_NOW])
def test_an_action_the_item_does_not_offer_now_is_refused(tmp_path, kind, action, state, body, status):
    cfg, client = make_world(tmp_path)
    before = every_item(client)
    item = pick(client, kind, state)
    assert act(client, item, action, body).status_code == status
    assert every_item(client) == before


def test_unknown_kinds_actions_and_items(world):
    cfg, client = world
    assert client.post("/memory/about/dimension/x/correct").status_code == 404
    assert client.post("/memory/about/fact/sleep.window/delete").status_code == 404
    assert client.post("/memory/about/fact/nothing/forget").status_code == 404
    assert client.post("/memory/about/note/" + quote("study:000000000000", safe="") + "/invalidate").status_code == 404
    assert client.post("/memory/about/fact/sleep.window/correct", json={}).status_code == 400


def test_a_forgotten_fact_comes_back_and_its_note_line_too(world):
    cfg, client = world
    item = pick(client, FACT, HOLDS)
    act(client, item, FORGET)
    note = FactBook(cfg).note_name("es")
    assert "23:30" not in MemoryBook.of(cfg).read(note)
    act(client, pick(client, FACT, INVALIDATED), RESTORE)
    assert any(f["id"] == "sleep.window" and f["state"] == HOLDS for f in about(client)["facts"]["items"])
    assert "23:30" in MemoryBook.of(cfg).read(note)
    # Brought back today, it is not dropped tonight for not having been seen.
    assert "sleep.window" not in FactBook(cfg).consolidate([])["dropped"]


def test_a_fact_of_a_forgotten_kind_is_not_brought_back(world):
    cfg, client = world
    FactBook(cfg).forget_kind("app")
    response = act(client, pick(client, FACT, INVALIDATED), RESTORE)
    assert response.status_code == 409 and "app.reader" not in fact_ids(cfg)
