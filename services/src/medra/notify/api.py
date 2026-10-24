"""Notifications over HTTP (services/README.md, "Notifications"): the log, what a phone fetches and marks delivered, the
person's mute per agent, and a phone's UnifiedPush address."""

from collections.abc import Callable
from typing import Any

from fastapi import Body, Depends, FastAPI, HTTPException, Request

from medra.apps.book import AppBook
from medra.harness.agents import AgentBook
from medra.notify.book import NO_DEVICE, NoticeBook
from medra.notify.push import accepted
from medra.notify.sources import SourceError, Sources, set_source, source_of_notice, sources
from medra.wake.routines import RoutineBook
from medra.wake.waker import Waker


# What the phone may say the person did with a notification it showed.
NOTICE_OUTCOMES = ("opened", "dismissed", "muted")


def device_of(request: Request) -> tuple[str, float | None]:
    """The phone that asks, as a key, and when it was paired. The admin token and an open server share one key."""
    device = getattr(request.state, "device", None)
    return (device.id, device.created) if device is not None else (NO_DEVICE, None)


def add_notify_routes(app: FastAPI, notices: NoticeBook, book: AgentBook, routines: RoutineBook, waker: Waker, apps: AppBook, authorize: Callable[..., Any], morning: Any = None) -> None:
    """Registered before the agent routes that take any action name, so /agents/{id}/notifications is not read as one."""
    settings = notices.settings
    world = Sources(settings, apps, routines, book, notices, morning)

    def shown(rows: list[dict[str, Any]], full: bool) -> list[dict[str, Any]]:
        """Each notification with its agent's name and icon; [full] adds why it was sent: its routine and what woke it."""
        names = {r.id: r.name for r in routines.every()} if full else {}
        wakes = {w.get("run"): w for w in waker.log.rows() if w.get("run")} if full else {}
        out = []
        for row in rows:
            agent = book.get(row.get("agent") or "")
            item = {k: v for k, v in row.items() if k != "delivered"} if not full else dict(row)
            item["agent_name"] = agent.name if agent else (row.get("agent") or "")
            item["agent_icon"] = agent.icon if agent else "bot"
            # What "Silenciar esto" turns off: the source as the list of sources names it.
            item["source"] = source_of_notice(row)
            if full and row.get("routine"):
                item["routine_name"] = names.get(row["routine"])
                wake = wakes.get(row.get("run"))
                if wake:
                    item["trigger"] = wake.get("trigger")
            out.append(item)
        return out

    @app.get("/notifications", dependencies=[Depends(authorize)])
    async def notifications(agent: str | None = None, limit: int = 100) -> list[dict[str, Any]]:
        """Every notification, newest first, sent or held: which agent, from which routine (and what woke it) or
        conversation, what a tap opens, `outcome` (`sent` or `held`) and `reason`, and the phones that showed it."""
        return shown(notices.rows(agent, max(1, min(limit, 500))), full=True)

    @app.get("/notifications/sources", dependencies=[Depends(authorize)])
    async def list_sources(lang: str | None = None) -> list[dict[str, Any]]:
        """Everything that can notify the person: app reminders, routines and agents, each with when it fires (in words in
        [lang] and as data), why it exists and whether it is on (notify/sources.py)."""
        return sources(world, lang)

    @app.post("/notifications/sources", dependencies=[Depends(authorize)])
    async def switch_source(body: dict[str, Any] = Body(...), lang: str | None = None) -> dict[str, Any]:
        """`{"id": source id, "on": false}` turns one source off (true on) and answers with it as read back after the change."""
        if not isinstance(body.get("id"), str) or not isinstance(body.get("on"), bool):
            raise HTTPException(400, "id is a source id and on is true or false")
        try:
            return set_source(world, body["id"], body["on"], lang)
        except SourceError as error:
            raise HTTPException(error.status, str(error)) from error

    @app.get("/notifications/pending", dependencies=[Depends(authorize)])
    async def pending(request: Request) -> list[dict[str, Any]]:
        """What this phone has not shown yet, oldest first. It shows them and says so with POST /notifications/delivered."""
        device, paired = device_of(request)
        return shown(notices.pending(device, paired), full=False)

    @app.post("/notifications/delivered", dependencies=[Depends(authorize)])
    async def delivered(request: Request, body: dict[str, Any] = Body(...)) -> dict[str, list[str]]:
        """`{"ids": [...]}`: this phone showed them, so it never gets them again. Other phones still do."""
        ids = body.get("ids")
        if not isinstance(ids, list) or not all(isinstance(i, str) for i in ids) or len(ids) > 200:
            raise HTTPException(400, "ids is a list of notification ids")
        device, _ = device_of(request)
        return {"delivered": notices.delivered(device, ids)}

    @app.post("/notifications/outcome", dependencies=[Depends(authorize)])
    async def outcome(request: Request, body: dict[str, Any] = Body(...)) -> dict[str, list[str]]:
        """What the person did with notifications this phone showed: `{"outcomes": [{"id": notice id, "what": "opened" |
        "dismissed" | "muted", "at": when, with its offset}]}`. Each becomes part of its decision's outcome in the gate's log
        (wake/gate.py). Sending one again changes nothing. Answers with the ids that were recorded."""
        items = body.get("outcomes")
        if not isinstance(items, list) or len(items) > 200 or not all(isinstance(i, dict) for i in items):
            raise HTTPException(400, "outcomes is a list of {id, what, at}")
        device, _ = device_of(request)
        recorded = []
        for item in items:
            notice_id, what, at = item.get("id"), item.get("what"), item.get("at")
            if not isinstance(notice_id, str) or what not in NOTICE_OUTCOMES or (at is not None and not isinstance(at, str)):
                raise HTTPException(400, f"each outcome is an id, what ({', '.join(NOTICE_OUTCOMES)}) and an optional at")
            row = notices.get(notice_id)
            if row is None or not row.get("decision"):
                continue
            if notices.gate.person(str(row["decision"]), what, at, via=device):
                recorded.append(notice_id)
        return {"recorded": recorded}

    @app.get("/notifications/push", dependencies=[Depends(authorize)])
    async def push_state(request: Request) -> dict[str, Any]:
        """Whether the person set up a push server, and whether this phone gave an address on it."""
        device, _ = device_of(request)
        mine = notices.endpoints().get(device)
        return {"enabled": settings.notify_push_server is not None, "server": settings.notify_push_server, "registered": bool(mine and accepted(mine, settings.notify_push_server))}

    @app.post("/notifications/push", dependencies=[Depends(authorize)])
    async def push_register(request: Request, body: dict[str, Any] = Body(...)) -> dict[str, Any]:
        """`{"endpoint": url}`: this phone's UnifiedPush address. Only an address on `notify_push_server` is taken."""
        if settings.notify_push_server is None:
            raise HTTPException(404, "no push server is set up")
        endpoint = str(body.get("endpoint") or "").strip()
        if not accepted(endpoint, settings.notify_push_server):
            raise HTTPException(400, f"the address must be on {settings.notify_push_server}")
        device, _ = device_of(request)
        notices.set_endpoint(device, endpoint)
        return {"registered": notices.endpoints().get(device) == endpoint}

    @app.delete("/notifications/push", dependencies=[Depends(authorize)])
    async def push_forget(request: Request) -> dict[str, bool]:
        """This phone has no push address any more (its distributor unregistered it): it fetches on its own."""
        device, _ = device_of(request)
        notices.set_endpoint(device, None)
        return {"registered": False}

    def agent_of(agent_id: str) -> None:
        if book.get(agent_id) is None:
            raise HTTPException(404, f"no agent named {agent_id}")

    @app.get("/agents/{agent_id}/notifications", dependencies=[Depends(authorize)])
    async def mute_state(agent_id: str) -> dict[str, Any]:
        agent_of(agent_id)
        return {"agent": agent_id, "muted": notices.muted(agent_id), "sent_today": notices.sent_today(agent_id), "cap": notices.cap(agent_id)}

    @app.post("/agents/{agent_id}/notifications", dependencies=[Depends(authorize)])
    async def mute(agent_id: str, body: dict[str, Any] = Body(...)) -> dict[str, Any]:
        """`{"muted": true}` holds every notification of the agent from now on (each is logged as `muted`); false lets them out."""
        agent_of(agent_id)
        if not isinstance(body.get("muted"), bool):
            raise HTTPException(400, "muted is true or false")
        return {"agent": agent_id, "muted": notices.mute(agent_id, body["muted"])}
