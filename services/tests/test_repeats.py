"""Medra notices a repeat (wake/repeats.py): the detector over a table of signal histories, and what each night does with
what it finds, in shadow and then as one proposal filled from its template."""

from datetime import date, datetime, timedelta, timezone

import pytest

from medra.settings import Settings
from medra.wake.away import World, proposed_entries, words_in
from medra.wake.repeats import PATTERNS, RepeatDetector, detect, repeated
from medra.wake.routines import RoutineBook
from medra.wake.templates import Templates

TZ = timezone(timedelta(hours=1))
TODAY = date(2026, 10, 25)
NOW = datetime(2026, 10, 25, 3, 30, tzinfo=TZ)


def use(day: int, hm: str, app: str = "com.amazon.kindle", label: str | None = "Kindle") -> dict:
    """An app opened [day] days ago at [hm]."""
    h, m = (int(x) for x in hm.split(":"))
    start = datetime.combine(TODAY - timedelta(days=day), datetime.min.time(), TZ).replace(hour=h, minute=m)
    return {"app": app, **({"label": label} if label else {}), "start": start.isoformat(), "end": (start + timedelta(minutes=5)).isoformat(), "seconds": 300}


def visit(day: int, hm: str, label: str | None = "Gimnasio", place: str = "p1") -> dict:
    h, m = (int(x) for x in hm.split(":"))
    start = datetime.combine(TODAY - timedelta(days=day), datetime.min.time(), TZ).replace(hour=h, minute=m)
    return {"place": place, **({"label": label} if label else {}), "start": start.isoformat(), "end": (start + timedelta(hours=1)).isoformat()}


def other_days(days) -> list[dict]:
    """Some other app on [days], at a different hour each day, so the phone sent app use those days and nothing repeats."""
    return [use(d, f"{8 + d:02d}:00", "com.whatsapp", "WhatsApp") for d in days]


TEN = range(1, 11)
CASES = {
    # 9 of the last 10 nights, a few minutes apart: a repeat at night.
    "nightly_reading": (other_days(TEN) + [use(d, f"23:{10 + d:02d}") for d in range(1, 10)], [], [("app_at_time", "com.amazon.kindle", 9, 10, "nights")]),
    # Across midnight: still the same time.
    "across_midnight": (other_days(TEN) + [use(d, "23:55" if d % 2 else "00:05") for d in TEN], [], [("app_at_time", "com.amazon.kindle", 10, 10, "nights")]),
    # Only 4 days: not enough.
    "too_few_days": (other_days(TEN) + [use(d, "07:30") for d in range(1, 5)], [], []),
    # Opened every day, but at times all over the day: never a repeat at any hour.
    "all_day_long": ([use(d, f"{h:02d}:00", "com.whatsapp", "WhatsApp") for d in TEN for h in range(8, 23, 2)], [], []),
    # At a time of day: days, not nights.
    "morning_news": (other_days(TEN) + [use(d, "08:00", "com.news", "News") for d in TEN], [], [("app_at_time", "com.news", 10, 10, "days")]),
    # Medra itself and the phone's screens never count.
    "ignored_app": (other_days(TEN) + [use(d, "22:00", "dev.medra.app", "Medra") for d in TEN], [], []),
    # Arriving at the gym 6 times, the workout app opened within minutes on 5 of them.
    "gym_app": (
        [use(d, "18:05", "com.strava", "Strava") for d in (1, 3, 5, 8, 10)] + [use(d, "21:00", "com.strava", "Strava") for d in TEN],
        [visit(d, "18:00") for d in (1, 3, 5, 8, 10, 12)],
        [("app_at_place", "com.strava", 5, 6, "visits")],
    ),
    # A place without a name cannot fill a place slot: never a repeat.
    "unnamed_place": ([use(d, "18:05", "com.strava") for d in TEN], [visit(d, "18:00", None) for d in TEN], []),
}


@pytest.mark.parametrize("case", sorted(CASES))
def test_the_detector_over_a_table_of_histories(case):
    app_use, visits, expected = CASES[case]
    found = detect(app_use, visits, TODAY, Settings().routines.repeat)
    got = [(f.pattern, f.values["app"], f.seen, f.of, f.period) for f in found if f.pattern != "app_at_time" or f.values["app"] != "com.strava"]
    assert got == expected


def test_the_one_rule_and_the_patterns_table():
    s = Settings().routines.repeat
    assert repeated(9, 10, s) and not repeated(4, 4, s) and not repeated(6, 10, s) and not repeated(0, 0, s)
    assert set(PATTERNS) == {"app_at_time", "app_at_place"}
    # A pattern runs only with every signal it reads allowed.
    app_use, visits, _ = CASES["gym_app"]
    assert "app_at_place" not in [f.pattern for f in detect(app_use, visits, TODAY, s, lambda kind: kind != "location")]
    nightly = detect(CASES["nightly_reading"][0], [], TODAY, s)
    assert nightly[0].values["time"] == "23:15"


def detector(tmp_path, shadow: bool, templates_dir=None, **repeat) -> tuple[RepeatDetector, RoutineBook, Settings]:
    s = Settings(agents_dir=tmp_path / "agents", wake_dir=tmp_path / "wakes", language="es")
    s.routines.repeat.shadow = shadow
    for k, v in repeat.items():
        setattr(s.routines.repeat, k, v)
    if templates_dir is not None:
        s.routines.templates.dir = templates_dir
    book = RoutineBook(s)
    app_use = CASES["nightly_reading"][0] + CASES["morning_news"][0]
    return RepeatDetector(s, book, Templates(s), lambda since: app_use, lambda days: [], lambda kind: True, lambda: NOW), book, s


def test_in_shadow_it_only_writes_what_it_would_propose(tmp_path):
    d, book, _ = detector(tmp_path, shadow=True)
    rows = d.night()
    assert {r["outcome"] for r in rows} == {"would_propose"} and {r["template"] for r in rows} == {"app_at_time"}
    assert book.every() == [] and d.offered() == {}
    assert d.shadow_rows()[0]["shadow"] is True


def test_it_proposes_one_card_filled_from_its_template_and_never_offers_it_again(tmp_path):
    d, book, s = detector(tmp_path, shadow=False)
    rows = d.night()
    assert [r["outcome"] for r in rows] == ["proposed", "later"]  # one a night
    [routine] = book.every()
    assert routine.proposed and routine.paused and routine.agent == "general"
    assert routine.template.id == "app_at_time" and routine.origin.seen == 10 and routine.origin.period in ("days", "nights")
    # Shown as one card in "Mientras no estabas", saying how often it was seen.
    world = World(s, None, None, book, type("A", (), {"get": lambda self, a: None})(), lambda c: None, words_in(s, "es"))  # type: ignore[arg-type]
    [card] = proposed_entries(world)
    assert card["status"] == "approval" and card["opens"] == {"kind": "routine", "id": routine.id}
    assert card["line"].startswith(f"Lo has hecho {routine.origin.seen} de ")
    # The person says no (the proposal is deleted): the same repeat is never proposed again; the next one is.
    book.delete("general", routine.id)
    rows = d.night()
    assert [r["outcome"] for r in rows] == ["offered_before", "proposed"]
    assert d.night()[0]["outcome"] == "offered_before" and len(book.every()) == 1


def test_the_nightly_line_says_nights(tmp_path):
    d, book, s = detector(tmp_path, shadow=False, max_per_night=2)
    d.night()
    nightly = next(r for r in book.every() if r.template.values["app"] == "com.amazon.kindle")
    world = World(s, None, None, book, type("A", (), {"get": lambda self, a: None})(), lambda c: None, words_in(s, "es"))  # type: ignore[arg-type]
    card = next(c for c in proposed_entries(world) if c["routine"] == nightly.id)
    assert card["line"] == "Lo has hecho 9 de las últimas 10 noches. Solo se pone en marcha si la activas"
    assert nightly.when[0].schedule.at == "23:15" and nightly.steps[0].args["buttons"][0]["app"] == "com.amazon.kindle"


def test_without_a_template_it_never_proposes(tmp_path):
    empty = tmp_path / "none"
    empty.mkdir()
    d, book, _ = detector(tmp_path, shadow=False, templates_dir=empty)
    assert {r["outcome"] for r in d.night()} == {"no_template"} and book.every() == []
