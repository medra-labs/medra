"""An app's part runs one of the person's routines by hand and reads how it went (docs/PLATFORM.md, "Apps"):
`medra.routines.run(id)` is `routine_run`, `medra.routines.runs(id)` is `routine_runs` (packages/contract/sandbox/bridge.js).

Both are scoped `routine:<agent>/<id>`. An app declares that scope among its tools, as it declares a host, and the person's
Siempre, Solo esta vez or Nunca for it is kept with the app (AppBook.grant), so one answer covers running the routine and
reading its runs. A run goes through the gate as a manual run whose reason is the app (`Because.APP`, wake/gate.py): the
agent being paused or the routine still running hold it, quiet hours and the daily cap do not, since the person tapped it.

`routine_run` answers with the wake's id and, when the run ends within `steps.app_wait_seconds`, how it ended; otherwise it
answers that it is still going, and `routine_runs` reads it later. Neither is given to agents by default, and a routine's
own steps never call `routine_run` (`steps.never_tools`): a routine does not start another.
"""

import json
import re
from datetime import datetime
from typing import Any

from medra.harness.manifest import Effect
from medra.settings import Settings
from medra.tools.registry import Failed, Said, ToolEntry, define
from medra.wake.api import next_slot
from medra.wake.routines import Routine, RoutineBook, RoutineError, offered
from medra.wake.waker import RUNNING, Waker

SCOPE = "routine:"
# `<agent>/<id>`: the agent's id and the routine's, as GET /agents/{agent}/routines gives them.
REF = re.compile(r"^([a-z0-9][a-z0-9_-]{0,63})/([a-z0-9][a-z0-9_-]{0,63})$")
# What a wake row says that an app may read: never the conversation, the agent's words or the gate's decision.
SHOWN = ("outcome", "reason", "summary", "did", "failed", "question", "steps_run", "at", "ended")
STILL = (RUNNING, "waiting")


def ref_of(value: Any) -> tuple[str, str] | None:
    """The agent and the routine a reference names: "general/a1b2c3d4" is (general, a1b2c3d4). None for anything else."""
    found = REF.match(str(value or "").strip().lower())
    return (found.group(1), found.group(2)) if found else None


def scope_of(agent: str, routine_id: str) -> str:
    """The grant a call on the routine needs, as an app declares it and as the person's answer is kept."""
    return f"{SCOPE}{agent}/{routine_id}"


def declared_routine(tool: str) -> str | None:
    """The reference a declared tool names: `routine:general/a1b2` is general/a1b2. None for any other tool."""
    return tool[len(SCOPE) :] if tool.startswith(SCOPE) else None


def every_ref(routines: RoutineBook) -> dict[str, Routine]:
    """The routines an app may name, by reference: every one of the person's but the ones only the person runs (a proposed
    or paused one, wake/routines.offered)."""
    return {f"{r.agent}/{r.id}": r for r in offered(routines.every())}


def for_builder(settings: Settings, routines: RoutineBook) -> str:
    """What the app builder is told of the person's routines, or nothing when there is none."""
    lines = [f"- routine:{ref}: {r.name}" for ref, r in every_ref(routines).items()]
    return settings.prompts.app_maker_routines.format(routines="\n".join(lines)) if lines else ""


def shown(row: dict[str, Any]) -> dict[str, Any]:
    """A wake as an app reads it: its id as `run` and how it went, nothing of the conversation."""
    out = {"run": row.get("id"), "by": (row.get("trigger") or {}).get("kind")}
    out.update({k: row[k] for k in SHOWN if row.get(k) not in (None, "", [])})
    return out


def routine_tools(settings: Settings, routines: RoutineBook, waker: Waker) -> list[ToolEntry]:
    def found(args: dict[str, Any]) -> Routine | str:
        ref = ref_of(args.get("routine"))
        if ref is None:
            return Failed("Name the routine as <agent>/<id>.")
        try:
            return routines.get(*ref)
        except RoutineError:
            return Failed(f"There is no routine {ref[0]}/{ref[1]}.")

    def scope(args: dict[str, Any]) -> str | None:
        ref = ref_of(args.get("routine"))
        return scope_of(*ref) if ref else None

    def name_of(args: dict[str, Any]) -> str:
        routine = found(args)
        return routine.name if isinstance(routine, Routine) else str(args.get("routine", ""))

    def row_now(routine: Routine, wake_id: str) -> dict[str, Any] | None:
        return next((r for r in waker.rows(agent=routine.agent, routine=routine.id, limit=settings.steps.app_runs + 1) if r.get("id") == wake_id), None)

    async def run(args: dict[str, Any]) -> str:
        routine = found(args)
        if not isinstance(routine, Routine):
            return routine
        trigger: dict[str, Any] = {"kind": "app"}
        if isinstance(args.get("app"), str) and args["app"]:
            trigger["app"] = args["app"]
        row = await waker.wake(routine, trigger)
        polls = int(settings.steps.app_wait_seconds / settings.steps.app_poll_seconds)
        for _ in range(polls):
            if row.get("outcome") not in STILL:
                break
            await waker.steps.sleep(settings.steps.app_poll_seconds)
            row = row_now(routine, row["id"]) or row
        # A run the gate held (the agent is paused, the routine is still running) or with the steps off says `skipped`
        # and why: it is an answer, not a failure of the call.
        return json.dumps(shown(row), ensure_ascii=False)

    async def runs(args: dict[str, Any]) -> str:
        routine = found(args)
        if not isinstance(routine, Routine):
            return routine
        now = waker.now()
        upcoming = next_slot(routine, now, settings.wake_quiet_hours)
        at = {"at": upcoming, "epoch": int(datetime.fromisoformat(upcoming).timestamp())} if upcoming is not None else None
        rows = waker.rows(agent=routine.agent, routine=routine.id, limit=settings.steps.app_runs)
        return json.dumps({"routine": {"name": routine.name, "paused": routine.paused}, "next": at, "runs": [shown(r) for r in rows]}, ensure_ascii=False)

    params = {"routine": {"type": "string", "maxLength": 129, "description": "The routine as <agent>/<id>."}}
    return [
        define(
            "routine_run",
            {"en": "Running a routine", "es": "Lanzando una rutina"},
            "Run one of the person's routines now, by hand, as the person's tap would. Answers with the run's id and, when "
            "it ended in a few seconds, how it ended (done, error, interrupted, skipped and why); otherwise it is still running.",
            {**params, "app": {"type": "string", "maxLength": 64, "description": "The app whose part runs it, filled by the server."}},
            Effect.EXTERNAL,
            run,
            ["routine"],
            scope=scope,
            describe=lambda args, language=None: Said("routine_run", {"name": name_of(args)}, []),
        ),
        define(
            "routine_runs",
            {"en": "Reading a routine's runs", "es": "Mirando cómo fue una rutina"},
            "How one of the person's routines went lately: its last runs, newest first, each with how it ended and what it "
            "did, and when its schedule wakes it next (`next`: at, and epoch in seconds).",
            params,
            Effect.READ,
            runs,
            ["routine"],
            scope=scope,
            describe=lambda args, language=None: Said("routine_runs", {"name": name_of(args)}, []),
        ),
    ]
