"""Learning over HTTP (services/README.md, "Learning from the person"): signals in, each kind's switch, the learners'
switches, "Lo que sé de ti" (list, correct, forget, forget a kind, allow again), the consolidation now, the offers, and
the learning_read tool the adviser reads with. Every answer is read back from disk after the change."""

from collections.abc import Callable
from typing import Any

from fastapi import Body, Depends, FastAPI, HTTPException

from medra.harness.manifest import Effect
from medra.learning.consolidate import Learner
from medra.learning.facts import FactError
from medra.learning.kinds import ItemError, clean, kind_settings
from medra.learning.offers import OfferError, World, accept, dismiss, offers
from medra.learning.store import SignalError
from medra.tools.registry import ToolEntry, define


def learning_tools(learner: Learner) -> list[ToolEntry]:
    async def read(args: dict[str, Any]) -> str:
        days = args.get("days")
        return learner.summary(int(days) if isinstance(days, int) and days > 0 else None)

    return [
        define(
            "learning_read",
            {"en": "Looking at what Medra learned", "es": "Mirando lo que Medra sabe de ti"},
            "What Medra learned about the person (\"Lo que sé de ti\": each fact with where it came from and how sure) and a "
            "summary of the signals they allow for the last days: nights of sleep, phone and app use, notifications by app, "
            "visits to places, the calendar's next events, and the last days cut into segments (sleep, events, visits, phone use), "
            "each with what it likely was and how likely, how often the sleep rule and a shadow sleep model agree, and, while it runs "
            "in shadow, how the wake model does against always waking, and the last sycophancy check: whether what the agents read about "
            "the person made them agree more with a wrong view. Only what the person allowed.",
            {"days": {"type": "integer", "minimum": 1, "maximum": 60, "description": "How many days back. Unset, a week."}},
            Effect.READ,
            read,
        )
    ]


def flag(body: dict[str, Any]) -> bool:
    on = body.get("on")
    if not isinstance(on, bool):
        raise HTTPException(400, "on is true or false")
    return on


def add_learning_routes(app: FastAPI, learner: Learner, world: World, authorize: Callable[..., Any], overrides: Any = None) -> None:
    """[overrides] keeps a choice the person asked to remember as their value of a setting (overrides.py)."""
    store, facts = learner.store, learner.facts

    def failed(error: SignalError | FactError | OfferError) -> HTTPException:
        return HTTPException(error.status, str(error))

    def note_again(lang: str | None) -> None:
        store.heard(lang)
        facts.sync_note(learner.memory, store.language())

    @app.post("/signals", dependencies=[Depends(authorize)])
    async def take_signals(body: dict[str, Any] = Body(...)) -> dict[str, Any]:
        """A batch of signals by kind, and optionally the intervals the phone was collecting each kind (`coverage`). A
        kind that is off is refused whole and nothing of it is stored. With only `coverage`, no signals is fine: the
        phone was collecting and nothing happened."""
        signals, coverage = body.get("signals"), body.get("coverage")
        try:
            out: dict[str, Any] = {"kinds": store.take(signals)} if signals is not None or coverage is None else {"kinds": {}}
            if coverage is not None:
                out["coverage"] = learner.coverage.take(coverage)
        except SignalError as error:
            raise failed(error) from None
        if isinstance(signals, dict) and signals.get("notifications") and learner.notifications is not None and out["kinds"].get("notifications", {}).get("stored"):
            # A notification kept is an event; with the router on, it goes to the agents it concerns (wake/router.py).
            routed = await learner.notifications.arrived(signals["notifications"])
            if routed:
                out["notification_events"] = len(routed)
        if isinstance(signals, dict) and isinstance(signals.get("reading"), list) and learner.form is not None and out["kinds"].get("reading", {}).get("stored"):
            # How the person reads moves the learned form (medra/form.py), each item counted once.
            kept = []
            for raw in signals["reading"]:
                try:
                    kept.append(clean(learner.settings, "reading", raw)[0])
                except ItemError:
                    continue
            moved = learner.form.take_reading(kept)
            if moved:
                out["form_signals"] = moved
        if isinstance(signals, dict) and signals.get("points"):
            # A visit that just ended is an event; only the routines set to listen to it wake (visit_events.py).
            ended = learner.visits_ended()
            if ended:
                out["visits_ended"] = len(ended)
        return out

    @app.get("/signals", dependencies=[Depends(authorize)])
    async def signal_state() -> dict[str, Any]:
        return {"enabled": learner.settings.learning.enabled, "kinds": store.state()}

    @app.post("/signals/kinds/{kind}", dependencies=[Depends(authorize)])
    async def switch_signal(kind: str, body: dict[str, Any] = Body(...)) -> dict[str, Any]:
        """Turns a kind on or off. Off, `delete` says whether what was kept goes now (true) or stays until its retention
        (false); without it the remembered choice (`learning.<kind>.delete_on_off`) decides, and with none it stays.
        `remember: true` keeps this `delete` as that setting, so the phone does not ask again."""
        on = flag(body)
        delete = body.get("delete")
        if delete is not None and not isinstance(delete, bool):
            raise HTTPException(400, "delete is true or false")
        remember = body.get("remember", False)
        if not isinstance(remember, bool) or (remember and delete is None):
            raise HTTPException(400, "remember is true or false, and needs delete")
        try:
            store.set_kind(kind, on)
        except SignalError as error:
            raise failed(error) from None
        name = f"learning.{kind}.delete_on_off"
        if remember:
            if overrides is None:
                raise HTTPException(500, "choices cannot be remembered on this server")
            overrides.set(name, delete)
        if delete is None:
            delete = kind_settings(learner.settings, kind).delete_on_off
        gone = store.delete(kind) if not on and delete else 0
        row = next(r for r in store.state() if r["kind"] == kind)
        if remember and row["delete_on_off"] is not body["delete"]:
            raise HTTPException(500, "the choice was saved but the signal does not show it")
        return {**row, "deleted_days": gone}

    @app.delete("/signals/{kind}", dependencies=[Depends(authorize)])
    async def delete_signals(kind: str) -> dict[str, Any]:
        try:
            gone = store.delete(kind)
        except SignalError as error:
            raise failed(error) from None
        return {"kind": kind, "deleted_days": gone, "days": len(store.days(kind))}

    @app.get("/learning", dependencies=[Depends(authorize)])
    async def what_i_know(lang: str | None = None) -> dict[str, Any]:
        """'Lo que sé de ti': every fact with its words, where it came from, how sure and when it was seen; what was
        forgotten; and each learner with whether it runs."""
        store.heard(lang)
        listing = facts.listing(lang or store.language())
        return {**listing, "learners": learner.learners(), "note": facts.note_name(store.language())}

    @app.post("/learning/learners/{name}", dependencies=[Depends(authorize)])
    async def switch_learner(name: str, body: dict[str, Any] = Body(...)) -> dict[str, Any]:
        try:
            store.set_learner(name, flag(body))
        except SignalError as error:
            raise failed(error) from None
        return next(r for r in learner.learners() if r["name"] == name)

    @app.post("/learning/facts/{fact_id}", dependencies=[Depends(authorize)])
    async def correct_fact(fact_id: str, body: dict[str, Any] = Body(...), lang: str | None = None) -> dict[str, Any]:
        """The person's words (`text`) or values (`value`) for a fact; theirs win over what is learned."""
        try:
            facts.correct(fact_id, body.get("text"), body.get("value"))
        except FactError as error:
            raise failed(error) from None
        note_again(lang)
        return next(r for r in facts.listing(lang or store.language())["facts"] if r["id"] == fact_id)

    @app.post("/learning/facts/{fact_id}/forget", dependencies=[Depends(authorize)])
    async def forget_fact(fact_id: str, lang: str | None = None) -> dict[str, Any]:
        """Deletes the fact, from the note too, and it is not learned again until the person allows it."""
        try:
            facts.forget(fact_id)
        except FactError as error:
            raise failed(error) from None
        note_again(lang)
        listing = facts.listing(lang or store.language())
        return {"forgotten": fact_id, "still_there": any(f["id"] == fact_id for f in listing["facts"])}

    @app.post("/learning/facts/{fact_id}/allow", dependencies=[Depends(authorize)])
    async def allow_fact(fact_id: str) -> dict[str, Any]:
        try:
            facts.allow(fact_id)
        except FactError as error:
            raise failed(error) from None
        return {"allowed": fact_id, "forgotten": fact_id in facts.listing()["forgotten"]}

    @app.post("/learning/kinds/{kind}/forget", dependencies=[Depends(authorize)])
    async def forget_kind(kind: str, lang: str | None = None) -> dict[str, Any]:
        """Forgets every fact of a kind (sleep, routine, app, day) and keeps the kind from being learned again."""
        try:
            gone = facts.forget_kind(kind)
        except FactError as error:
            raise failed(error) from None
        note_again(lang)
        return {"kind": kind, "forgotten": gone, "forgotten_kinds": facts.listing()["forgotten_kinds"]}

    @app.post("/learning/kinds/{kind}/allow", dependencies=[Depends(authorize)])
    async def allow_kind(kind: str) -> dict[str, Any]:
        try:
            facts.allow_kind(kind)
        except FactError as error:
            raise failed(error) from None
        return {"kind": kind, "forgotten_kinds": facts.listing()["forgotten_kinds"]}

    @app.get("/learning/sleep/compare", dependencies=[Depends(authorize)])
    async def sleep_compare() -> dict[str, Any]:
        """The sleep rule and the shadow sleep model, night by night: how often they agree and where they differ."""
        return learner.sleep_comparison()

    @app.post("/learning/consolidate", dependencies=[Depends(authorize)])
    async def consolidate_now() -> dict[str, Any]:
        # A server that takes no signals learns nothing: by hand it neither marks the night nor writes facts or the note.
        if not learner.settings.learning.enabled:
            raise HTTPException(404, "learning is turned off on this server")
        return await learner.make("manual")

    @app.get("/offers", dependencies=[Depends(authorize)])
    async def list_offers(lang: str | None = None) -> dict[str, Any]:
        """What Medra offers to add, each with what it does and what it needs. Nothing on it is on by itself."""
        store.heard(lang)
        return {"offers": offers(world, lang)}

    @app.post("/offers/{offer_id}/accept", dependencies=[Depends(authorize)])
    async def accept_offer(offer_id: str, lang: str | None = None) -> dict[str, Any]:
        try:
            done = accept(world, offer_id)
        except OfferError as error:
            raise failed(error) from None
        return {**done, "offers": offers(world, lang)}

    @app.post("/offers/{offer_id}/dismiss", dependencies=[Depends(authorize)])
    async def dismiss_offer(offer_id: str, lang: str | None = None) -> dict[str, Any]:
        try:
            dismiss(world, offer_id)
        except OfferError as error:
            raise failed(error) from None
        return {"dismissed": offer_id, "offers": offers(world, lang)}
