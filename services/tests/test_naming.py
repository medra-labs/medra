"""Naming places through a provider (learning/naming.py), with no network: recorded answers through httpx's mock
transport, and a fake provider for the nightly run. The town, the businesses and every coordinate here are invented."""

import json
import logging
from collections import Counter
from datetime import date, datetime, timedelta
from pathlib import Path

import httpx
import pytest

from medra.learning.naming import (
    NAME_MODEL,
    Candidate,
    Google,
    Lookups,
    Overpass,
    PlacesError,
    answer_place,
    asks_now,
    category_of,
    expire,
    kind_of,
    provider_name,
    rank,
    rounded,
)
from medra.learning.visits import haversine_m
from medra.settings import Settings
from tests.test_data_layer import Clock
from tests.test_learning import ZONE
from tests.test_visits import CLASS, GYM, HOME, at, day_trace, points_learner, send

FIXTURES = Path(__file__).parent / "fixtures" / "places"
FAKE_KEY = "test-key-that-is-not-real-0000"


def recorded(name: str) -> dict:
    return json.loads((FIXTURES / name).read_text(encoding="utf-8"))


# --- which provider ---------------------------------------------------------------------------------------------------

PROVIDERS = [
    ("auto", True, "google"),
    ("auto", False, "osm"),
    ("google", True, "google"),
    ("google", False, "off"),  # never a provider the person did not choose
    ("osm", True, "osm"),
    ("osm", False, "osm"),
    ("off", True, "off"),
    ("off", False, "off"),
]


@pytest.mark.parametrize(("choice", "key", "expected"), PROVIDERS)
def test_one_rule_chooses_the_provider(choice, key, expected):
    assert provider_name(choice, key) == expected


# --- the kind of a candidate, for every provider ------------------------------------------------------------------------

KINDS = [
    (Candidate("google", "a", "x", 0, 0, ["gym", "sports_club"]), "gym"),
    (Candidate("google", "a", "x", 0, 0, ["bar", "restaurant", "food"]), "bar"),  # the primary type wins
    (Candidate("google", "a", "x", 0, 0, ["university", "point_of_interest"]), "education"),
    (Candidate("google", "a", "x", 0, 0, ["route"]), None),
    (Candidate("osm", "a", "x", 0, 0, ["amenity=cafe"]), "cafe"),
    (Candidate("osm", "a", "x", 0, 0, ["shop=supermarket"]), "supermarket"),  # before any shop
    (Candidate("osm", "a", "x", 0, 0, ["shop=florist"]), "shop"),  # a key that takes any value
    (Candidate("osm", "a", "x", 0, 0, ["office=company"]), "work"),
    (Candidate("osm", "a", "x", 0, 0, ["amenity=bench"]), None),
    (Candidate("osm", "a", "x", 0, 0, ["gym"]), None),  # Google's words mean nothing on the map
]


@pytest.mark.parametrize(("candidate", "kind"), KINDS, ids=[f"{c.provider}:{c.types[0]}" for c, _ in KINDS])
def test_one_rule_gives_every_providers_candidate_its_kind(candidate, kind):
    assert category_of(candidate, Settings().learning.places.categories) == kind


# --- the providers, with recorded answers --------------------------------------------------------------------------------

def test_google_sends_the_key_in_a_header_and_reads_nearby_search():
    seen: list[httpx.Request] = []

    def answer(request: httpx.Request) -> httpx.Response:
        seen.append(request)
        return httpx.Response(200, json=recorded("google_nearby.json"))

    g = Google(Settings().learning.places.google, FAKE_KEY, httpx.Client(transport=httpx.MockTransport(answer)))
    found = g.nearby(40.1, -3.488, 90, "es")
    request = seen[0]
    assert request.headers["X-Goog-Api-Key"] == FAKE_KEY and FAKE_KEY not in str(request.url)
    assert request.headers["X-Goog-FieldMask"] == "places.id,places.displayName,places.types,places.primaryType,places.location"
    body = json.loads(request.content)
    assert body["locationRestriction"]["circle"] == {"center": {"latitude": 40.1, "longitude": -3.488}, "radius": 90}
    assert body["rankPreference"] == "DISTANCE" and body["languageCode"] == "es"
    assert [(c.ref, c.name, c.types[0]) for c in found] == [
        ("ChIJinvented-gym-0001", "Gimnasio Inventado", "gym"),
        ("ChIJinvented-cafe-0002", "Café de Mentira", "cafe"),
        ("ChIJinvented-route-0003", "Calle Imaginaria", "route"),
    ]
    assert FAKE_KEY not in repr(g) and FAKE_KEY not in repr(found)


def test_google_details_reads_a_place_again_by_id_only():
    seen: list[httpx.Request] = []

    def answer(request: httpx.Request) -> httpx.Response:
        seen.append(request)
        return httpx.Response(200, json=recorded("google_nearby.json")["places"][0])

    g = Google(Settings().learning.places.google, FAKE_KEY, httpx.Client(transport=httpx.MockTransport(answer)))
    found = g.details(["ChIJinvented-gym-0001"], "es")
    assert seen[0].method == "GET" and seen[0].url.path == "/v1/places/ChIJinvented-gym-0001" and not seen[0].content
    assert found[0].name == "Gimnasio Inventado"


@pytest.mark.parametrize("status", [403, 429, 500])
def test_a_failed_call_says_so_without_the_key(status):
    answer = httpx.MockTransport(lambda r: httpx.Response(status, text=f"denied for key {FAKE_KEY}"))
    g = Google(Settings().learning.places.google, FAKE_KEY, httpx.Client(transport=answer))
    with pytest.raises(PlacesError) as caught:
        g.nearby(40.1, -3.5, 75, "es")
    assert FAKE_KEY not in str(caught.value) and str(status) in str(caught.value)


def test_overpass_introduces_itself_waits_between_calls_and_reads_the_map():
    seen: list[httpx.Request] = []
    now = [100.0]
    waits: list[float] = []

    def answer(request: httpx.Request) -> httpx.Response:
        seen.append(request)
        return httpx.Response(200, json=recorded("overpass.json"))

    o = Settings().learning.places.osm
    provider = Overpass(o, httpx.Client(transport=httpx.MockTransport(answer)), clock=lambda: now[0], sleep=waits.append)
    found = provider.nearby(40.11, -3.5, 80, "es")
    now[0] += 0.25
    provider.nearby(40.11, -3.5, 80, "es")
    assert all(r.headers["User-Agent"] == o.user_agent for r in seen)
    assert waits == [pytest.approx(o.min_interval_seconds - 0.25)]  # the second call waited for the rest of the interval
    assert b"around%3A80%2C40.11%2C-3.5" in seen[0].content
    assert [(c.ref, c.name, c.types) for c in found] == [
        ("node/1001", "Cafetería Ficticia", ["amenity=cafe"]),
        ("way/2002", "Facultad Inventada", ["amenity=university"]),  # a building's centre
        ("node/3003", "Flores Supuestas", ["shop=florist"]),
    ]  # the bench has no name and is left out
    assert provider.nearby(40.11, -3.5, 80, "en")[0].name == "Fictional Café"


def test_a_centre_is_rounded_before_it_goes_out():
    for step in (10.0, 30.0, 100.0):
        lat, lon = rounded(GYM[0] + 0.000123, GYM[1] - 0.000077, step)
        assert (lat, lon) != (GYM[0] + 0.000123, GYM[1] - 0.000077)
        assert haversine_m((lat, lon), (GYM[0] + 0.000123, GYM[1] - 0.000077)) <= step * 2**0.5 / 2 + 0.5
    assert rounded(GYM[0], GYM[1], 0) == GYM


# --- ranking --------------------------------------------------------------------------------------------------------

def visits(day: date, hh: int, mm: int, minutes: int, n: int = 3) -> list[tuple[datetime, datetime]]:
    return [(at(day + timedelta(days=k), hh, mm), at(day + timedelta(days=k), hh, mm) + timedelta(minutes=minutes)) for k in range(n)]


def near(metres_north: float, kind: str, name: str, provider: str = "google") -> Candidate:
    return Candidate(provider, f"ref-{name}", name, round(GYM[0] + metres_north / 111_320, 6), GYM[1], [kind])


D = date(2026, 10, 19)
RANKING = [
    # (what is around, the visits, the history) -> (best, named or asked)
    ("one gym, evening hours", [near(10, "gym", "Gimnasio")], visits(D, 18, 20, 70), {}, ("Gimnasio", "named")),
    ("a café below a classroom, short visits", [near(10, "cafe", "Café"), near(15, "university", "Facultad")], visits(D, 10, 0, 30), {}, ("Café", "named")),
    ("a café below a classroom, long visits", [near(10, "cafe", "Café"), near(15, "university", "Facultad")], visits(D, 9, 0, 180), {}, ("Facultad", "named")),
    ("two cafés side by side", [near(10, "cafe", "Café A"), near(12, "cafe", "Café B")], visits(D, 10, 0, 30), {}, ("Café A", "ask")),
    ("only something far away", [near(300, "gym", "Lejano")], visits(D, 18, 20, 70), {}, ("Lejano", "ask")),
    ("a bar or a restaurant, no history", [near(10, "bar", "Bar"), near(10, "restaurant", "Restaurante")], visits(D, 21, 0, 90), {}, (None, "ask")),
    ("a bar or a restaurant, bars before", [near(10, "bar", "Bar"), near(10, "restaurant", "Restaurante")], visits(D, 21, 0, 90), {"bar": 2}, ("Bar", "named")),
]


@pytest.mark.parametrize(("case", "candidates", "seen", "history", "expected"), RANKING, ids=[r[0] for r in RANKING])
def test_ranking_gives_a_distribution_and_names_only_when_sure(case, candidates, seen, history, expected):
    p = Settings().learning.places
    ranked = rank(candidates, GYM, 5.0, seen, Counter(history), p)
    assert 0 < sum(r.p for r in ranked) < 1  # some is always left for a place none of them is
    assert [r.p for r in ranked] == sorted((r.p for r in ranked), reverse=True)
    best, status = expected
    if best:
        assert ranked[0].candidate.name == best
    assert ("named" if ranked[0].p >= p.name_threshold else "ask") == status


# --- the nightly run ------------------------------------------------------------------------------------------------

class FakeProvider:
    """Answers with invented businesses next to the town's spots, and keeps what it was asked."""

    def __init__(self, name: str = "osm", keep_days: int | None = None, fail: bool = False):
        self.name, self.keep_days, self.fail = name, keep_days, fail
        self.asked: list[tuple[float, float, float]] = []
        self.details_asked: list[list[str]] = []

    def around(self, lat: float, lon: float) -> list[Candidate]:
        here = (lat, lon)
        out = []
        if haversine_m(here, GYM) < 200:
            out.append(Candidate(self.name, "ref-gym", "Gimnasio Inventado", GYM[0] + 0.00005, GYM[1], ["gym"] if self.name == "google" else ["leisure=fitness_centre"]))
        if haversine_m(here, CLASS) < 200:
            out.append(Candidate(self.name, "ref-class", "Facultad Inventada", CLASS[0] + 0.0001, CLASS[1], ["university"] if self.name == "google" else ["amenity=university"]))
            out.append(Candidate(self.name, "ref-cafe", "Cafetería Ficticia", CLASS[0] - 0.0004, CLASS[1], ["cafe"] if self.name == "google" else ["amenity=cafe"]))
        return out

    def nearby(self, lat, lon, radius_m, language):
        self.asked.append((lat, lon, radius_m))
        if self.fail:
            raise PlacesError(f"{self.name} answered 503")
        return self.around(lat, lon)

    def details(self, refs, language):
        self.details_asked.append(list(refs))
        found = self.around(*GYM) + self.around(*CLASS)
        return [c for c in found if c.ref in refs]


def naming_learner(tmp_path, clock, fake: FakeProvider, **places):
    learner = points_learner(tmp_path, clock)
    lr = learner.settings.learning
    learner.settings.learning = lr.model_copy(update={"places": lr.places.model_copy(update={"provider": fake.name, **places})})
    learner.places_providers = lambda name: fake if name == fake.name else None
    return learner


def week(learner, clock, first: int = 19, last: int = 22) -> None:
    clock.at = datetime(2026, 10, first, 0, 0, tzinfo=ZONE)
    points = [x for d in range(first, last + 1) for x in day_trace(date(2026, 10, d))]
    clock.at = datetime(2026, 10, last + 1, 3, 30, tzinfo=ZONE)
    send(learner, points, [(at(date(2026, 10, first), 0), clock.at)])


def names(learner, day: date) -> dict[str, dict]:
    rows = learner.inferred.read("place_name", date(2026, 1, 1), day, NAME_MODEL)
    return {r["id"]: r for r in rows}


def spot_of(learner, place: str) -> str:
    for r in learner.inferred.read("place", date(2026, 1, 1), date(2026, 12, 31)):
        if r["value"]["place"] == place:
            here = (r["value"]["lat"], r["value"]["lon"])
            return min({"home": HOME, "class": CLASS, "gym": GYM}.items(), key=lambda kv: haversine_m(kv[1], here))[0]
    raise AssertionError(place)


def test_new_places_are_named_once_and_a_known_place_makes_no_call(tmp_path):
    clock = Clock(datetime(2026, 10, 18, 23, 0, tzinfo=ZONE))
    fake = FakeProvider("osm")
    learner = naming_learner(tmp_path, clock, fake)
    week(learner, clock)
    result = learner.consolidate()
    assert result["inferred"]["place_name"] >= 3
    rows = names(learner, clock.at.date())
    by_spot = {spot_of(learner, r["value"]["place"]): r for r in rows.values()}
    assert by_spot["gym"]["value"]["status"] == "named"
    assert by_spot["gym"]["value"]["name"] == "Gimnasio Inventado" and by_spot["gym"]["value"]["category"] == "gym"
    assert by_spot["class"]["value"]["name"] == "Facultad Inventada"  # five hours a day is not a café
    assert [a["value"]["name"] for a in by_spot["class"]["alternatives"]] == ["Facultad Inventada", "Cafetería Ficticia"]
    # Home is not sent anywhere: Medra asks about it.
    assert all(r["value"]["status"] == "ask" and r["value"]["why"] == "home" and "name" not in r["value"] for r in rows.values() if spot_of(learner, r["value"]["place"]) == "home")
    assert len(fake.asked) == 2 and all(haversine_m((lat, lon), HOME) > 500 for lat, lon, _ in fake.asked)
    # What went out is the rounded centre, never the place's own.
    centres = {(r["value"]["lat"], r["value"]["lon"]) for r in learner.inferred.read("place", date(2026, 1, 1), clock.at.date())}
    assert not {(lat, lon) for lat, lon, _ in fake.asked} & centres
    p = learner.settings.learning.places
    assert all(radius >= p.search_radius_m for *_, radius in fake.asked)

    # The next night, with one more day, nothing new: no call, and the same names.
    send(learner, day_trace(date(2026, 10, 23)), [(clock.at, at(date(2026, 10, 23), 23, 59))])
    clock.at = datetime(2026, 10, 24, 3, 30, tzinfo=ZONE)
    learner.consolidate()
    assert len(fake.asked) == 2
    again = names(learner, clock.at.date())
    assert {k: r["value"] for k, r in again.items()} == {k: r["value"] for k, r in rows.items()}


def test_off_sends_nothing_and_the_cache_still_names(tmp_path):
    clock = Clock(datetime(2026, 10, 18, 23, 0, tzinfo=ZONE))
    fake = FakeProvider("osm")
    learner = naming_learner(tmp_path, clock, fake, provider="off")
    week(learner, clock)
    learner.consolidate()
    assert fake.asked == []
    assert all(r["value"]["why"] == "home" for r in names(learner, clock.at.date()).values())  # only home: it needs no lookup
    learner.settings.learning.places.provider = "osm"
    learner.consolidate()
    assert len(fake.asked) == 2
    learner.settings.learning.places.provider = "off"
    learner.consolidate()
    assert len(fake.asked) == 2 and sum(r["value"]["status"] == "named" for r in names(learner, clock.at.date()).values()) == 2


def test_a_failed_call_waits_for_the_next_night_and_lookups_have_a_limit(tmp_path, caplog):
    clock = Clock(datetime(2026, 10, 18, 23, 0, tzinfo=ZONE))
    fake = FakeProvider("osm", fail=True)
    learner = naming_learner(tmp_path, clock, fake, max_lookups=1)
    week(learner, clock)
    with caplog.at_level(logging.WARNING, logger="medra"):
        learner.consolidate()
    assert len(fake.asked) == 1 and "failed" in caplog.text
    assert not any(r["value"]["status"] == "named" for r in names(learner, clock.at.date()).values())
    fake.fail = False
    learner.consolidate()
    learner.consolidate()
    assert len(fake.asked) == 3  # one a night, until both are known
    assert sum(r["value"]["status"] == "named" for r in names(learner, clock.at.date()).values()) == 2


def test_googles_content_expires_and_is_read_again_by_id(tmp_path, monkeypatch, caplog):
    monkeypatch.setenv("GOOGLE_PLACES_API_KEY", FAKE_KEY)
    clock = Clock(datetime(2026, 10, 18, 23, 0, tzinfo=ZONE))
    fake = FakeProvider("google", keep_days=30)
    learner = naming_learner(tmp_path, clock, fake)
    week(learner, clock)
    with caplog.at_level(logging.DEBUG, logger="medra"):
        learner.consolidate()
    assert len(fake.asked) == 2
    cache = Lookups(learner.settings.learning.dir)
    entries = cache.load()
    for entry in entries.values():
        entry["at"] = (clock.at - timedelta(days=31)).isoformat()
    cache.save(entries)
    with caplog.at_level(logging.DEBUG, logger="medra"):
        learner.consolidate()
    assert len(fake.asked) == 2  # no coordinate went out again
    assert sorted(map(sorted, fake.details_asked)) == [["ref-cafe", "ref-class"], ["ref-gym"]]
    assert sum(r["value"]["status"] == "named" for r in names(learner, clock.at.date()).values()) == 2
    # The key is in no log, no file Medra keeps and no row.
    assert FAKE_KEY not in caplog.text
    assert not [f for f in tmp_path.rglob("*") if f.is_file() and FAKE_KEY in f.read_text(errors="ignore")]


def test_expired_content_keeps_only_ids_and_the_accepted_name():
    now = datetime(2026, 11, 30, 3, 30, tzinfo=ZONE)
    entry = {"lat": 40.1, "lon": -3.5, "provider": "google", "at": (now - timedelta(days=31)).isoformat(),
             "candidates": [{"provider": "google", "ref": "ChIJinvented-gym-0001", "name": "Gimnasio Inventado", "lat": 40.1, "lon": -3.488, "types": ["gym"]}],
             "accepted": {"0": {"status": "confirmed", "name": "Mi gimnasio", "category": "gym", "ref": "ChIJinvented-gym-0001", "source": "person"}}}
    assert expire(entry, now, 30)
    assert entry["candidates"] == [{"provider": "google", "ref": "ChIJinvented-gym-0001"}] and entry["accepted"]["0"]["name"] == "Mi gimnasio"
    fresh = {"provider": "google", "at": (now - timedelta(days=29)).isoformat(), "candidates": [{"ref": "x", "name": "y"}]}
    assert not expire(fresh, now, 30) and fresh["candidates"][0]["name"] == "y"
    osm = {"provider": "osm", "at": (now - timedelta(days=400)).isoformat(), "candidates": [{"ref": "node/1", "name": "y"}]}
    assert not expire(osm, now, None)


def test_the_persons_answer_wins_is_never_sent_and_feeds_the_ranking(tmp_path):
    clock = Clock(datetime(2026, 10, 18, 23, 0, tzinfo=ZONE))
    fake = FakeProvider("osm")
    learner = naming_learner(tmp_path, clock, fake)
    week(learner, clock)
    learner.consolidate()
    rows = names(learner, clock.at.date())
    by_spot = {spot_of(learner, r["value"]["place"]): r for r in rows.values()}
    cls, home = by_spot["class"]["value"], by_spot["home"]["value"]
    # The person says the class is the café next door, and names their home in their own words.
    answer_place(learner.settings, learner.inferred, cls["place"], cls["group"], {"status": "confirmed", "name": "Cafetería Ficticia", "category": "cafe", "ref": "ref-cafe"}, clock.at)
    answer_place(learner.settings, learner.inferred, home["place"], home["group"], {"status": "confirmed", "name": "Mi casa", "category": "home"}, clock.at)
    now = names(learner, clock.at.date())
    assert now[by_spot["class"]["id"]]["value"] | {"at": None} == {"place": cls["place"], "group": cls["group"], "status": "confirmed", "name": "Cafetería Ficticia", "category": "cafe", "ref": "ref-cafe", "source": "person", "at": None}
    assert now[by_spot["class"]["id"]]["confidence"] == 1.0 and now[by_spot["gym"]["id"]]["value"] == rows[by_spot["gym"]["id"]]["value"]
    entries = Lookups(learner.settings.learning.dir).load()
    assert kind_of(entries[cls["place"]]) == "cafe"  # the person's answer is the kind the ranking counts
    # Another night: the answers stay, home is still never sent, and an answered place makes no call.
    asked = len(fake.asked)
    learner.settings.learning.places.lookup_home = True
    learner.consolidate()
    again = names(learner, clock.at.date())
    assert again[by_spot["home"]["id"]]["value"]["name"] == "Mi casa" and again[by_spot["class"]["id"]]["value"]["name"] == "Cafetería Ficticia"
    assert len(fake.asked) == asked
    # Forgotten, a place loses what the provider said and is not looked up again.
    answer_place(learner.settings, learner.inferred, cls["place"], cls["group"], {"status": "forgotten"}, clock.at)
    entry = Lookups(learner.settings.learning.dir).load()[cls["place"]]
    assert "candidates" not in entry and kind_of(entry) is None
    learner.consolidate()
    assert names(learner, clock.at.date())[by_spot["class"]["id"]]["value"]["status"] == "forgotten" and len(fake.asked) == asked
    with pytest.raises(PlacesError):
        answer_place(learner.settings, learner.inferred, "no-such-place", 0, {"status": "not_place"}, clock.at)
    with pytest.raises(PlacesError):
        answer_place(learner.settings, learner.inferred, cls["place"], cls["group"], {"status": "maybe"}, clock.at)


ASKING = [
    ("as_it_comes", 3, True),
    ("as_it_comes", 7, True),
    ("weekly", 7, False),
    ("weekly", 4, True),  # 2026-10-22 is a Thursday
    ("never", 4, False),
]


@pytest.mark.parametrize("ask,weekday,expected", ASKING)
def test_one_rule_says_when_medra_brings_its_questions(ask, weekday, expected):
    p = Settings().learning.places.model_copy(update={"ask": ask, "review_weekday": weekday})
    assert asks_now(p, datetime(2026, 10, 22, 12, 0, tzinfo=ZONE)) is expected
