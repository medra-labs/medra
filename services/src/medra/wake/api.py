"""The routines and the wake log over HTTP (services/README.md, "Routines")."""

import asyncio
from collections.abc import Callable
from datetime import datetime, timedelta
from typing import Any

from cronsim import CronSim
from fastapi import Body, Depends, FastAPI, HTTPException

from medra.harness.agents import AgentBook
from medra.wake.away import Seen, World, block
from medra.wake.corrections import CorrectionError, RouterMemory, common_words
from medra.steps import Step
from medra.wake.phone_plan import runs_on_phone
from medra.wake.plan import data_fields, last_run_of, worded
from medra.wake.router import Router
from medra.wake.routines import APP_GONE, SCHEDULE_KINDS, UNOPENED, Routine, RoutineBook, RoutineError, change_of, cron_of
from medra.wake.facts import catalog, guard_said, only_if_said
from medra.wake.templates import TemplateError, Templates, fill, ideas, newer
from medra.wake.triggers import TRIGGERS, Sources, said, slots_of, triggers_of, words_of
from medra.wake.waker import Waker, quiet


def add_away_routes(app: FastAPI, world_in: Callable[[str | None], World], seen: Seen, authorize: Callable[..., Any]) -> None:
    """The home's "Mientras no estabas" block (wake/away.py)."""

    @app.get("/away", dependencies=[Depends(authorize)])
    async def away_block(lang: str | None = None) -> dict[str, Any]:
        """What agents did in the background since the person last looked, in the order the block shows it: what waits for
        their approval, what failed, what was done, what is worth knowing. `earlier` is what they have already seen."""
        return block(world_in(lang), seen)

    @app.post("/away/seen", dependencies=[Depends(authorize)])
    async def away_seen(body: dict[str, Any] = Body(...)) -> dict[str, Any]:
        """`{"ids": [...]}`: the person saw these entries; `{"conversation": id}`: they opened it, so what happened there
        until now is seen. An entry that waits for approval stays until it is answered."""
        ids = body.get("ids") or []
        conversation = body.get("conversation")
        if not isinstance(ids, list) or not all(isinstance(i, str) for i in ids) or len(ids) > 200:
            raise HTTPException(400, "ids is a list of entry ids")
        if conversation is not None and not isinstance(conversation, str):
            raise HTTPException(400, "conversation is a conversation id")
        seen.mark(ids, conversation)
        return {"ok": True}


def next_slot(routine: Routine, now: datetime, quiet_hours: str | None, sources: Sources | None = None, look_ahead_days: int = 7) -> str | None:
    """When one of the routine's scheduled triggers wakes it next, after any quiet hours (unless it ignores them). A time
    looks as far as its cron goes; a moment or a calendar event [look_ahead_days] ahead, from [sources]. None without one,
    or while it is paused."""
    if routine.paused:
        return None
    start = max(now, routine.since.astimezone(now.tzinfo))
    hush = None if routine.steps and routine.quiet == "ignore" else quiet_hours
    found: list[datetime] = []
    for trigger in triggers_of(routine):
        if trigger.kind == "time" and trigger.schedule is not None:
            for i, slot in enumerate(CronSim(cron_of(trigger.schedule), start)):
                if not quiet(slot, hush) or i > 2000:
                    found.append(slot)
                    break
        elif TRIGGERS[trigger.kind].scheduled and sources is not None:
            later = [slot for slot, _ in slots_of(trigger, sources, start, start + timedelta(days=look_ahead_days)) if not quiet(slot, hush)]
            found += later[:1]
    return min(found).isoformat(timespec="minutes") if found else None


def status_said(routine: Routine, waker: Any, lang: str | None) -> str | None:
    """The card's one line on the routine's state, in [lang]: ended by itself, paused for what stayed missing, or on hold
    for what is missing now. None when it runs as usual or the person paused it."""
    w = words_of(waker.settings, lang)
    named = lambda needs: "; ".join(w.get(f"need.{n}", n) for n in needs)  # noqa: E731
    if routine.finished is not None:
        return w["status.finished"]
    for reason in (APP_GONE, UNOPENED):
        if reason in routine.paused_for:
            return w[f"fill.{reason}"].format(days=waker.settings.fill.pause_unopened_days)
    if routine.paused_for:
        return w["missing.paused"].format(hours=f"{waker.settings.routines.missing_hold_hours:g}", needs=named(routine.paused_for))
    missing = waker.missing(routine) if not routine.paused else []
    return w["missing.held"].format(needs=named(missing)) if missing else None


def add_wake_routes(
    app: FastAPI,
    waker: Waker,
    routines: RoutineBook,
    book: AgentBook,
    authorize: Callable[..., Any],
    plan: Callable[[Routine, str | None], dict[str, Any] | None] | None = None,
    step_line: Callable[[Step, str | None], str] | None = None,
    templates: Templates | None = None,
    repeats: Any = None,
) -> None:
    """Registered before the agent routes that take any action name, so /agents/{id}/routines is not read as one. [plan]
    words a routine with steps as its plan card (wake/plan.py), in a language; [step_line] words one of its steps, so a
    run is read in the reader's language whatever it was written in."""

    def in_words(run: dict[str, Any] | None, routine: Routine, lang: str | None) -> dict[str, Any] | None:
        if run is None or step_line is None:
            return run
        return worded(run, routine, lambda step: step_line(step, lang), data_fields(routine, waker.settings, lang))

    def agent_of(agent_id: str) -> None:
        if book.get(agent_id) is None:
            raise HTTPException(404, f"no agent named {agent_id}")

    def shown(routine: Routine, lang: str | None = None) -> dict[str, Any]:
        last = next(iter(waker.rows(routine=routine.id, limit=1)), None)
        run = in_words(next(iter(waker.steps.of(routine.agent, routine.id, 1)), None), routine, lang) if routine.steps else None
        return {
            **routine.model_dump(mode="json", exclude={"since"}),
            "cron": cron_of(routine.schedule) if routine.schedule else None,
            "advanced": advanced(routine.schedule.kind if routine.schedule else None),
            "next": next_slot(routine, waker.now(), waker.settings.wake_quiet_hours, waker.sources, waker.settings.routines.look_ahead_days),
            # Each of its triggers as the card's "Cuándo" says it, and what keeps it from being activated (wake/admit.py).
            "when_said": [said(t, waker.settings, lang) for t in triggers_of(routine)],
            "problems": [p.shown(waker.settings, lang) for p in routines.problems(routine)],
            # What the card says without keeping it from being activated: battery optimisation, a step late without push.
            "warnings": [p.shown(waker.settings, lang) for p in routines.notes(routine)],
            # Its "Solo si" in the person's words (wake/facts.py).
            "only_if_said": only_if_said(routine.only_if, waker.settings, lang),
            "last": last,
            # The plan card and its one line after it runs (wake/plan.py), for a routine with steps.
            "plan": plan(routine, lang) if plan is not None else None,
            "last_run": last_run_of(run),
            # "Terminada", or why it paused itself, or what it waits for (wake/turn.py, wake/waker.py).
            "status_said": status_said(routine, waker, lang),
            "until_said": words_of(waker.settings, lang)["until"].format(date=routine.until.isoformat()) if routine.until else None,
            # A newer version of the template it was made from, offered and never applied by itself (wake/templates.py).
            "template_newer": newer(routine.template, templates) if templates is not None else None,
            # Whether it runs on the phone by itself, with no connection (wake/phone_plan.py), and the card's line for it.
            "on_phone": runs_on_phone(routine),
            "on_phone_said": words_of(waker.settings, lang)["runs.phone"] if runs_on_phone(routine) else None,
            # What a text of it may use, by name, for the card's "+ dato" chip (wake/plan.py, `data_fields`).
            "data": data_fields(routine, waker.settings, lang),
        }

    def faces(rows: list[dict[str, Any]]) -> list[dict[str, Any]]:
        """Each wake with its agent's name and icon, for a client to draw its avatar. An agent let go keeps its id."""
        out = []
        for row in rows:
            agent = book.get(row["agent"])
            shown = {**row, "agent_name": agent.name if agent else row["agent"], "agent_icon": agent.icon if agent else "bot"}
            correct = correctable(row, book)
            if correct is not None:
                shown["correct"] = correct
            out.append(shown)
        return out

    def failed(error: RoutineError) -> HTTPException:
        return HTTPException(error.status, str(error))

    def advanced(kind: str | None) -> bool:
        """The one rule for whether a kind of schedule is shown only under Avanzado (`wake_advanced_schedules`)."""
        return kind in waker.settings.wake_advanced_schedules

    @app.get("/routines/schedules", dependencies=[Depends(authorize)])
    async def schedule_kinds() -> dict[str, Any]:
        """Every kind of schedule a routine can have, in order, with the fields it takes and whether the phone shows it only
        under Avanzado."""
        return {"schedules": [{"kind": k, "fields": f, "advanced": advanced(k)} for k, f in SCHEDULE_KINDS.items()]}

    @app.get("/routines/facts", dependencies=[Depends(authorize)])
    async def fact_kinds(lang: str | None = None) -> dict[str, Any]:
        """Every fact a routine may check or read (wake/facts.py, FACTS), with its fields in [lang]: what "Solo si" and the
        "+ dato" picker offer, and whether each is built yet."""
        return {"facts": catalog(waker.settings, lang)}

    @app.post("/routines/{agent_id}/{routine_id}/try-last", dependencies=[Depends(authorize)])
    async def try_last(agent_id: str, routine_id: str, lang: str | None = None) -> dict[str, Any]:
        """"Probar con lo último": the routine's checks against the last real thing that started it, read now, and what
        each step's own checks say. No step runs, no model wakes, nothing is logged or sent."""
        agent_of(agent_id)
        try:
            routine = routines.get(agent_id, routine_id)
        except RoutineError as error:
            raise failed(error) from error
        out = await waker.try_last(routine)
        w = words_of(waker.settings, lang)
        if out["would"] == "none":
            text = w["try.none"]
        elif out["would"] == "held" and routine.only_if is not None and out["guard"] is not None:
            text = w["try.held"].format(guard=guard_said(routine.only_if.guards[out["guard"]], waker.settings, lang))
        elif out["would"] == "unknown":
            text = w["try.unknown"].format(facts=w["guard.and"].join(w.get(f"fact.{f}", f) for f in out["unknown"]))
        else:
            text = w["try.holds"]
        return {**out, "said": text}

    async def known() -> dict[str, Any] | None:
        from medra.wake.propose import known_of

        return await known_of(templates)

    @app.get("/routines/ideas", dependencies=[Depends(authorize)])
    async def routine_ideas(lang: str | None = None) -> dict[str, Any]:
        """"Ideas de rutinas": every template with its typed slots and whether its needs are met, what works now first,
        then what is one place to turn something on away with what that unlocks (wake/templates.py, `ideas`)."""
        if templates is None:
            return {"ideas": [], "places": []}
        # The person's places by name, for a place slot's picker ("Lugares"); empty when Medra knows none yet.
        places = ((await known()) or {}).get("place") or []
        return {"ideas": ideas(templates, routines.access or (lambda need: True), waker.settings, lang), "places": list(places)}

    @app.post("/routines/from-template", dependencies=[Depends(authorize)])
    async def from_template(body: dict[str, Any] = Body(...), lang: str | None = None) -> dict[str, Any]:
        """A routine made from a template: `template`, `values` (each slot's value, checked by its type on the server),
        and optionally `name` and `agent` (`routines.templates.agent`). It is kept as a draft, off until the person
        activates it, with the template's id and version."""
        if templates is None:
            raise HTTPException(404, "there are no templates")
        agent_id = str(body.get("agent") or waker.settings.routines.templates.agent)
        agent_of(agent_id)
        values = body.get("values") if isinstance(body.get("values"), dict) else {}
        try:
            made, ref = fill(templates.get(str(body.get("template") or "")), values, waker.settings, lang, await known(), templates.context())
        except TemplateError as error:
            raise HTTPException(400, str(error)) from error
        if body.get("name"):
            made["name"] = str(body["name"])
        try:
            routine = routines.create(agent_id, change_of({**made, "paused": True}), template=ref)
        except RoutineError as error:
            raise failed(error) from error
        return shown(routines.get(agent_id, routine.id), lang)

    @app.post("/agents/{agent_id}/routines/{routine_id}/template", dependencies=[Depends(authorize)])
    async def take_template_version(agent_id: str, routine_id: str, lang: str | None = None) -> dict[str, Any]:
        """The person takes the newer version of the template the routine was made from: filled again with the values it
        kept. Its pause stays as it was; nothing else does this."""
        agent_of(agent_id)
        if templates is None:
            raise HTTPException(404, "there are no templates")
        try:
            routine = routines.get(agent_id, routine_id)
        except RoutineError as error:
            raise failed(error) from error
        if routine.template is None:
            raise HTTPException(409, "this routine was not made from a template")
        try:
            made, ref = fill(templates.get(routine.template.id), dict(routine.template.values), waker.settings, lang, await known(), templates.context())
        except TemplateError as error:
            raise HTTPException(400, str(error)) from error
        made["name"] = routine.name
        try:
            routines.update(agent_id, routine_id, change_of(made))
            routines.retemplate(agent_id, routine_id, ref)
        except RoutineError as error:
            raise failed(error) from error
        return shown(routines.get(agent_id, routine_id), lang)

    @app.get("/routines/repeats", dependencies=[Depends(authorize)])
    async def repeat_log(limit: int = 200) -> dict[str, Any]:
        """What the repeat detector found, newest first, with what it did or, in shadow, would do (wake/repeats.py)."""
        if repeats is None:
            return {"shadow": waker.settings.routines.repeat.shadow, "rows": []}
        return {"shadow": waker.settings.routines.repeat.shadow, "rows": repeats.shadow_rows(max(1, min(limit, 1000)))}

    @app.get("/agents/{agent_id}/routines", dependencies=[Depends(authorize)])
    async def list_routines(agent_id: str, lang: str | None = None) -> list[dict[str, Any]]:
        """The agent's routines, each with the cron it stands for, when it wakes next and its last wake; one with steps
        also with its plan card in [lang] and how its last run went."""
        agent_of(agent_id)
        return [shown(r, lang) for r in routines.of(agent_id)]

    @app.post("/agents/{agent_id}/routines", dependencies=[Depends(authorize)])
    async def make_routine(agent_id: str, body: dict[str, Any] = Body(...), lang: str | None = None) -> dict[str, Any]:
        """A new routine: `name`, `prompt`, and a `schedule`, `events` or both (services/README.md, "Routines")."""
        agent_of(agent_id)
        try:
            return shown(routines.create(agent_id, change_of(body)), lang)
        except RoutineError as error:
            raise failed(error) from error

    @app.post("/agents/{agent_id}/routines/{routine_id}", dependencies=[Depends(authorize)])
    async def change_routine(agent_id: str, routine_id: str, body: dict[str, Any] = Body(...), lang: str | None = None) -> dict[str, Any]:
        """Changes the fields given and leaves the others. `paused` pauses or resumes it; `proposed: false` with `paused:
        false` activates one an agent proposed. The answer is the routine as it is kept now, read back from the book.
        (A POST: the phone's client has no PATCH.)"""
        agent_of(agent_id)
        try:
            routines.update(agent_id, routine_id, change_of(body))
            return shown(routines.get(agent_id, routine_id), lang)
        except RoutineError as error:
            raise failed(error) from error

    @app.delete("/agents/{agent_id}/routines/{routine_id}", dependencies=[Depends(authorize)])
    async def delete_routine(agent_id: str, routine_id: str) -> dict[str, bool]:
        """Deletes the routine. Its conversation and its lines in the log stay."""
        agent_of(agent_id)
        try:
            routine = routines.get(agent_id, routine_id)
            routines.delete(agent_id, routine_id)
        except RoutineError as error:
            raise failed(error) from error
        waker.forget(routine)
        return {"ok": True}

    @app.post("/agents/{agent_id}/routines/{routine_id}/wake", dependencies=[Depends(authorize)])
    async def wake_routine(agent_id: str, routine_id: str) -> dict[str, Any]:
        """Wakes the routine now, by hand: the person asked, so quiet hours and the daily cap do not hold it back."""
        agent_of(agent_id)
        try:
            routine = routines.get(agent_id, routine_id)
        except RoutineError as error:
            raise failed(error) from error
        return await waker.wake(routine, {"kind": "manual"})

    @app.post("/routines/{agent_id}/{routine_id}/try", dependencies=[Depends(authorize)])
    async def try_routine(agent_id: str, routine_id: str) -> dict[str, Any]:
        """"Probar ahora": runs the routine for real, by hand, through the gate as any wake by hand (a proposed or paused
        one too: the person asked), and waits up to `steps.try_wait_seconds` for its steps to end. Answers the wake and
        the run as it stands then (`run.state` is still `running` when it took longer; GET .../runs follows it)."""
        agent_of(agent_id)
        try:
            routine = routines.get(agent_id, routine_id)
        except RoutineError as error:
            raise failed(error) from error
        row = await waker.wake(routine, {"kind": "manual"})
        run_id = row.get("steps_run")
        if not run_id:
            return {"wake": row, "run": None}
        s = waker.settings.steps
        waited = 0.0
        run = waker.steps.store.get(run_id)
        while run is not None and run.get("state") == "running" and waited < s.try_wait_seconds:
            await asyncio.sleep(s.try_poll_seconds)
            waited += s.try_poll_seconds
            run = waker.steps.store.get(run_id)
        return {"wake": row, "run": run}

    @app.get("/routines/{agent_id}/{routine_id}/runs", dependencies=[Depends(authorize)])
    async def routine_runs(agent_id: str, routine_id: str, limit: int = 20, lang: str | None = None) -> dict[str, Any]:
        """The runs of a routine's fixed steps, newest first (medra/steps.py): each step with its line in the tool's own
        words, how it ended, how many tries and polls it took and why it failed; whether the fallback ran and how the run
        ended (`done`, `failed`, `interrupted` or still `running`)."""
        agent_of(agent_id)
        try:
            routine = routines.get(agent_id, routine_id)
        except RoutineError as error:
            raise failed(error) from error
        runs = waker.steps.of(agent_id, routine_id, max(1, min(limit, waker.settings.steps.keep_runs)))
        # Each run with the «Hecho» the person tapped on its notices (wake/phone_steps.py).
        return {"runs": [{**(in_words(run, routine, lang) or run), "taps": waker.steps.store.taps(str(run["id"]))} for run in runs]}

    def why(rows: list[dict[str, Any]], lang: str | None) -> list[dict[str, Any]]:
        """Each wake with `why`: the gate's decision, the rule that made it and what was known then, as data and in the
        person's words (wake/gate.py, `Gate.explain`). A wake from before the gate has none."""
        decisions = waker.gate.log.many([str(r["decision"]) for r in rows if r.get("decision")])
        out = []
        for row in rows:
            found = decisions.get(str(row.get("decision") or ""))
            out.append({**row, "why": waker.gate.explain(found, lang, wake=row) if found else None})
        return out

    @app.get("/wakes", dependencies=[Depends(authorize)])
    async def wakes(agent: str | None = None, routine: str | None = None, ran: bool = False, hours: float | None = None, limit: int = 100, lang: str | None = None) -> list[dict[str, Any]]:
        """Every wake, newest first: which routine, what woke it, when, what it did and how it ended (or why it did not
        start). `ran` leaves out the skipped ones, `hours` looks only that far back. A run still going says `waiting` and
        its `question` when it waits for the person. `why` says why it woke or did not, in [lang]."""
        return why(faces(waker.rows(agent=agent, routine=routine, ran=ran, hours=hours, limit=max(1, min(limit, 500)))), lang)

    @app.get("/decisions", dependencies=[Depends(authorize)])
    async def decisions(days: int = 1, agent: str | None = None, kind: str | None = None, limit: int = 200) -> list[dict[str, Any]]:
        """The gate's decisions of the last [days] days, newest first, each with its features and its outcome as far as it
        is known. Read only: what a model learns from later (services/README.md, "The gate")."""
        return waker.gate.rows(max(1, min(days, waker.settings.gate.keep_days)), agent, kind)[: max(1, min(limit, 5000))]

    @app.get("/decisions/stats", dependencies=[Depends(authorize)])
    async def decision_stats(days: int | None = None, bucket: int | None = None) -> dict[str, Any]:
        """Counts of the gate's decisions over the last [days] days (`gate.stats_days`): by agent, by kind, by hour in
        buckets of [bucket] hours (`gate.stats_hour_bucket`), with the rule that decided and the settled outcomes."""
        g = waker.settings.gate
        waker.gate.settle()
        return waker.gate.stats(max(1, min(days or g.stats_days, g.keep_days)), bucket or g.stats_hour_bucket)

    @app.get("/decisions/model", dependencies=[Depends(authorize)])
    async def decision_model() -> dict[str, Any]:
        """The wake model in shadow (wake/model.py): `mode`, the settled decisions there are against what the fit needs
        (`data`), and the last fit's report (`last`): its weights by feature and, on held-out days, AUC, Brier, precision
        and recall against always waking. It only scores; the rules decide."""
        return waker.gate.model.report()

    @app.get("/wakes/away", dependencies=[Depends(authorize)])
    async def away() -> list[dict[str, Any]]:
        """What routines did lately, for the home's "while you were away" block: the runs of the last `wake_away_hours`, at
        most `wake_away_max`, newest first, each with its agent's name and icon."""
        return faces(waker.rows(ran=True, hours=waker.settings.wake_away_hours, limit=waker.settings.wake_away_max))


def correctable(row: dict[str, Any], book: AgentBook) -> dict[str, Any] | None:
    """What the phone needs to correct a wake the router caused (wake/corrections.py): the person's other agents it could
    have gone to, and the correction already made. None for a wake the router did not cause, or one with no text kept."""
    trigger = row.get("trigger") or {}
    if trigger.get("kind") != "event" or not (trigger.get("routing") or {}).get("text"):
        return None
    others = [a for a in (book.get(i) for i in book.mine()) if a is not None and a.id != row.get("agent")]
    return {"others": [{"id": a.id, "name": a.name, "icon": a.icon} for a in others], "done": row.get("corrected")}


def add_router_routes(app: FastAPI, waker: Waker, router: Router, memory: RouterMemory, book: AgentBook, authorize: Callable[..., Any]) -> None:
    """Corrections of what the router sent, and what they taught it, per agent (wake/corrections.py)."""

    def agent_of(agent_id: str) -> None:
        if book.get(agent_id) is None:
            raise HTTPException(404, f"no agent named {agent_id}")

    def view(agent_id: str) -> dict[str, Any]:
        hand = waker.settings.router.agents.get(agent_id)
        return {"agent": agent_id, **memory.of(agent_id), "set": {"examples": list(hand.examples) if hand else [], "keywords": list(hand.keywords) if hand else []}}

    @app.post("/router/corrections", dependencies=[Depends(authorize)])
    async def correct(body: dict[str, Any] = Body(...)) -> dict[str, Any]:
        """`{"wake": id}`: the event that woke it was not for that agent; `{"wake": id, "to": agent}`: it was for [to]. The
        event's text is kept as an example of each, and [to] learns keywords from its proper names. The text is then routed
        again, without the model, and `fixed` says whether it would now go where the person said."""
        wake_id, to = body.get("wake"), body.get("to")
        if not isinstance(wake_id, str) or (to is not None and not isinstance(to, str)):
            raise HTTPException(400, "wake is a wake id; to, when given, an agent id")
        row = next((r for r in waker.log.rows() if r.get("id") == wake_id), None)
        if row is None:
            raise HTTPException(404, f"no wake {wake_id}")
        trigger = row.get("trigger") or {}
        text = str((trigger.get("routing") or {}).get("text") or "")
        if not text:
            raise HTTPException(409, "this wake was not sent by the router, or its text was not kept")
        agent = str(row.get("agent"))
        if to is not None:
            agent_of(to)
            if to == agent:
                raise HTTPException(400, "to is the agent it already went to")
        label = str((trigger.get("detail") or {}).get("label") or "")
        everyone = [a for a in (book.get(i) for i in book.mine()) if a is not None]
        try:
            learned = memory.correct(text, agent, to, label, lambda chosen: common_words(waker.settings, label, [a for a in everyone if a.id != chosen]))
        except CorrectionError as error:
            raise HTTPException(error.status, str(error)) from None
        # What the person will see next time: the same text, routed with what was just learned.
        now = await router.route(text, trial=True)
        fixed = agent not in now.agents and (to is None or to in now.agents)
        waker.log.write({"id": wake_id, "corrected": {"to": to, "at": waker.now().isoformat(timespec="seconds"), "fixed": fixed}})
        shown = now.context()
        shown.pop("text", None)
        return {"ok": True, "learned": learned, "now": shown, "fixed": fixed}

    @app.get("/router/agents/{agent_id}", dependencies=[Depends(authorize)])
    async def router_agent(agent_id: str) -> dict[str, Any]:
        """What the router knows of an agent besides its description: the examples and keywords corrections left (each
        deletable), and the ones set in `router.agents` (`set`)."""
        agent_of(agent_id)
        return view(agent_id)

    @app.delete("/router/agents/{agent_id}/examples/{example_id}", dependencies=[Depends(authorize)])
    async def forget_example(agent_id: str, example_id: str) -> dict[str, Any]:
        """Deletes an example a correction left. Returns the agent's examples and keywords as they are now."""
        agent_of(agent_id)
        try:
            memory.forget_example(agent_id, example_id)
        except CorrectionError as error:
            raise HTTPException(error.status, str(error)) from None
        return view(agent_id)

    @app.delete("/router/agents/{agent_id}/keywords/{word}", dependencies=[Depends(authorize)])
    async def forget_keyword(agent_id: str, word: str) -> dict[str, Any]:
        """Deletes a learned keyword. Returns the agent's examples and keywords as they are now."""
        agent_of(agent_id)
        try:
            memory.forget_keyword(agent_id, word)
        except CorrectionError as error:
            raise HTTPException(error.status, str(error)) from None
        return view(agent_id)
