"""What Medra offers the person to add, as one list the phone shows (docs/DECISIONS.md, "The morning summary is something
the person adds"). Nothing on it is on by itself: the morning summary, the adviser agent, each learner and the signals
that feed the summary and the agents without a learner (notifications, the calendar), and a short summary of each
finished conversation (memory/digest.py).

`offers` is the one function that decides what is offered, for every kind of offer, and `accept` the one that does it.
Each offer says what it does and what it needs: the phone permissions to ask for before accepting (Android's, by name) and
the signals it turns on. An offer the person said no to is not offered again (`dismiss`), until they take it back from
where it lives (Notificaciones, Agentes, "Lo que sé de ti").
"""

import json
from collections.abc import Callable
from dataclasses import dataclass
from typing import Any

from medra.learning.consolidate import LEARNER_SIGNALS, Learner
from medra.learning.kinds import KINDS
from medra.learning.store import LEARNERS, write_atomic
from medra.settings import Settings
from medra.tools.registry import language_code

SIGNAL_OFFERS = ("points", "notifications", "calendar")  # signals offered on their own: nothing reads them yet, or an agent does
NEXT_TO = {"points": "location"}  # a signal offered right after the offer that turns this one on, so the two are seen together


class OfferError(Exception):
    def __init__(self, message: str, status: int = 400):
        super().__init__(message)
        self.status = status


@dataclass
class World:
    """What the offers look at and change. The server fills it with its own books."""

    settings: Settings
    learner: Learner
    morning_on: Callable[[], bool]
    turn_morning_on: Callable[[], None]
    adviser_hired: Callable[[], bool]
    adviser_exists: Callable[[], bool]
    hire_adviser: Callable[[], None]
    # The conversation digests (memory/digest.py): whether they are on, and turning them on as the person's own setting.
    digest_on: Callable[[], bool] | None = None
    turn_digest_on: Callable[[], None] | None = None


def words_of(settings: Settings, language: str | None) -> dict[str, str]:
    code = language_code(language)
    return {**settings.offers.words.get("en", {}), **settings.offers.words.get(code, {})}


def dismissed(settings: Settings) -> set[str]:
    try:
        found = json.loads((settings.offers.dir / "dismissed.json").read_text())
    except (OSError, ValueError):
        return set()
    return {x for x in found if isinstance(x, str)} if isinstance(found, list) else set()


def needs_of(signals: tuple[str, ...]) -> list[str]:
    return list(dict.fromkeys(KINDS[k].permission for k in signals))


def every_offer(world: World) -> list[dict[str, Any]]:
    """Every offer there could be, with whether it is already taken."""
    s = world.settings
    store = world.learner.store
    out: list[dict[str, Any]] = []
    if s.morning.enabled:
        out.append({"id": "morning", "kind": "morning", "signals": [], "permissions": [], "taken": world.morning_on()})
    if world.adviser_exists():
        out.append({"id": "adviser", "kind": "agent", "agent": s.learning.adviser, "signals": [], "permissions": [], "taken": world.adviser_hired()})
    if world.digest_on is not None and world.turn_digest_on is not None:
        out.append({"id": "memory.digest", "kind": "digest", "signals": [], "permissions": [], "taken": world.digest_on()})
    if s.learning.enabled:
        for name in LEARNERS:
            signals = LEARNER_SIGNALS[name]
            out.append({"id": f"learn.{name}", "kind": "learner", "learner": name, "signals": list(signals), "permissions": needs_of(signals), "taken": world.learner.runs(name)})
        for kind in SIGNAL_OFFERS:
            offer = {"id": f"signal.{kind}", "kind": "signal", "signals": [kind], "permissions": needs_of((kind,)), "taken": store.kind_on(kind)}
            beside = next((i for i, o in enumerate(out) if NEXT_TO.get(kind) in o["signals"]), None)
            out.insert(beside + 1, offer) if beside is not None else out.append(offer)
    return out


def offers(world: World, language: str | None = None) -> list[dict[str, Any]]:
    """What is offered now: everything not taken and not dismissed, with its words in [language]."""
    if not world.settings.offers.enabled:
        return []
    words = words_of(world.settings, language)
    no = dismissed(world.settings)
    out = []
    for offer in every_offer(world):
        if offer["taken"] or offer["id"] in no:
            continue
        out.append({
            **{k: v for k, v in offer.items() if k != "taken"},
            "title": words.get(f"{offer['id']}.title", offer["id"]),
            "what": words.get(f"{offer['id']}.what", ""),
            "needs": [{"permission": p, "label": words.get(f"needs.{p}", p)} for p in offer["permissions"]],
        })
    return out


def find(world: World, offer_id: str) -> dict[str, Any]:
    found = next((o for o in every_offer(world) if o["id"] == offer_id), None)
    if found is None:
        raise OfferError("there is no such offer", 404)
    return found


def accept(world: World, offer_id: str) -> dict[str, Any]:
    """Does what the offer says, and answers with the offer as read back (taken). The phone asks for the permissions the
    offer needs before it accepts: the server cannot see them."""
    offer = find(world, offer_id)
    if offer["kind"] == "morning":
        world.turn_morning_on()
    elif offer["kind"] == "agent":
        if not world.adviser_hired():
            world.hire_adviser()
    elif offer["kind"] == "digest":
        if world.turn_digest_on is not None:
            world.turn_digest_on()
    else:
        for kind in offer["signals"]:
            world.learner.store.set_kind(kind, True)
        if offer["kind"] == "learner":
            world.learner.store.set_learner(offer["learner"], True)
    now = find(world, offer_id)
    if not now["taken"]:
        raise OfferError("the offer could not be taken", 500)
    undismiss(world.settings, offer_id)
    return {"id": offer_id, "taken": True}


def dismiss(world: World, offer_id: str) -> None:
    find(world, offer_id)
    no = dismissed(world.settings) | {offer_id}
    write_atomic(world.settings.offers.dir / "dismissed.json", json.dumps(sorted(no)) + "\n")


def undismiss(settings: Settings, offer_id: str) -> None:
    no = dismissed(settings)
    if offer_id in no:
        write_atomic(settings.offers.dir / "dismissed.json", json.dumps(sorted(no - {offer_id})) + "\n")
