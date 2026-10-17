import hmac
import json
import logging
from collections.abc import Callable

from fastapi import Depends, FastAPI, HTTPException, Request
from fastapi.responses import StreamingResponse
from pydantic import BaseModel

from medra.harness.agents import AgentBook, AgentError, load_templates
from medra.harness.approvals import Approvals
from medra.harness.manifest import AgentState
from medra.harness.loop import Check, run_turn
from medra.providers.base import Message, ModelProvider
from medra.providers.openai_compatible import provider_for
from medra.settings import Settings, auth_token, load_settings
from medra.tools.catalogue import build_tools
from medra.tools.registry import ToolEntry

log = logging.getLogger("medra")


class ApproveRequest(BaseModel):
    id: str
    allow: bool


class ChatRequest(BaseModel):
    message: str
    agent: str = "general"
    history: list[Message] = []
    locale: str | None = None
    # The person acted on a screen: the model answers with a patch of it, not a new reply.
    edit: bool = False


class HireRequest(BaseModel):
    template: str
    days: int | None = None


# Kept for the evals and scripts that read the shipped agents.
load_agents = load_templates


def create_app(
    settings: Settings | None = None,
    provider_of: Callable[[Settings, str], ModelProvider] = provider_for,
    check: Check | None = None,
    tools: dict[str, ToolEntry] | None = None,
) -> FastAPI:
    settings = settings or load_settings()
    book = AgentBook(settings)
    tools = build_tools(settings) if tools is None else tools
    approvals = Approvals(settings.max_pending_approvals)
    token = auth_token(settings)
    running = 0
    app = FastAPI(title="Medra")

    async def authorize(request: Request) -> None:
        """With a shared secret set, a request without it is refused. Without one the server is open, as before."""
        if token is None:
            return
        given = request.headers.get("authorization", "")
        scheme, _, value = given.partition(" ")
        if scheme.lower() != "bearer" or not hmac.compare_digest(value.encode(), token.encode()):
            raise HTTPException(401, "missing or wrong token", headers={"WWW-Authenticate": "Bearer"})

    def check_size(request: ChatRequest) -> None:
        history_chars = sum(len(m.get("content") or "") for m in request.history)
        if (
            len(request.message) > settings.max_message_chars
            or len(request.history) > settings.max_history_messages
            or history_chars > settings.max_history_chars
        ):
            raise HTTPException(413, "the request is too large")

    def refuse(error: AgentError, status: int = 409) -> HTTPException:
        return HTTPException(status, str(error))

    @app.get("/agents", dependencies=[Depends(authorize)])
    async def list_agents() -> list[dict[str, object]]:
        """The agents the person has, and the ones they could hire."""
        return book.listing()

    @app.post("/agents/hire", dependencies=[Depends(authorize)])
    async def hire(request: HireRequest) -> dict[str, object]:
        try:
            hired = book.hire(request.template, request.days)
        except AgentError as error:
            raise refuse(error) from error
        return {"id": hired.id, "ends": hired.ends.isoformat() if hired.ends else None}

    @app.post("/agents/{agent_id}/{action}", dependencies=[Depends(authorize)])
    async def change_agent(agent_id: str, action: str) -> dict[str, bool]:
        """Pause, resume or let go of an agent the person hired."""
        if action not in ("pause", "resume", "release"):
            raise HTTPException(404, "no such action")
        try:
            {"pause": book.pause, "resume": book.resume, "release": book.release}[action](agent_id)
        except AgentError as error:
            raise refuse(error) from error
        return {"ok": True}

    @app.get("/agents/{agent_id}", dependencies=[Depends(authorize)])
    async def agent_card(agent_id: str) -> dict[str, str | None]:
        """What a client shows of an agent: its name, icon and role. Never its instructions."""
        agent = book.get(agent_id)
        if agent is None:
            raise HTTPException(404, f"no agent named {agent_id}")
        return {"id": agent.id, "name": agent.name, "icon": agent.icon, "role": agent.role, "state": agent.state.value, "ends": agent.ends.isoformat() if agent.ends else None}

    @app.post("/approve", dependencies=[Depends(authorize)])
    async def approve(request: ApproveRequest) -> dict[str, bool]:
        """The person's answer to a question a turn is waiting on."""
        return {"accepted": approvals.answer(request.id, request.allow)}

    @app.post("/chat", dependencies=[Depends(authorize)])
    async def chat(request: ChatRequest) -> StreamingResponse:
        agent = book.get(request.agent)
        if agent is None:
            raise HTTPException(404, f"no agent named {request.agent}")
        if agent.state is AgentState.PAUSED:
            raise HTTPException(409, "that agent is paused")
        check_size(request)
        nonlocal running
        if settings.max_concurrent_turns and running >= settings.max_concurrent_turns:
            raise HTTPException(429, "too many conversations at once")
        provider = provider_of(settings, settings.models[agent.model].provider)
        running += 1

        async def events():
            nonlocal running
            try:
                async for event in run_turn(agent, settings, provider, request.history, request.message, check, request.locale, request.edit, tools, approvals):
                    yield event.sse()
            except Exception:  # a stream that fails says so, rather than going quiet; the cause stays in the log
                log.exception("a turn failed")
                yield f"data: {json.dumps({'type': 'error', 'text': settings.prompts.server_error})}\n\n"
            finally:
                running -= 1

        return StreamingResponse(events(), media_type="text/event-stream")

    return app
