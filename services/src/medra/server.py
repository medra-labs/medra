import hmac
import json
import logging
from collections.abc import Callable
from pathlib import Path

from fastapi import Depends, FastAPI, HTTPException, Request
from fastapi.responses import StreamingResponse
from pydantic import BaseModel

from medra.harness.approvals import Approvals
from medra.harness.loop import Check, run_turn
from medra.harness.manifest import AgentManifest
from medra.providers.base import Message, ModelProvider
from medra.providers.openai_compatible import provider_for
from medra.settings import ROOT, Settings, auth_token, load_settings
from medra.tools.catalogue import build_tools
from medra.tools.registry import ToolEntry

AGENTS = ROOT / "services" / "agents"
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


def load_agents(folder: Path = AGENTS) -> dict[str, AgentManifest]:
    agents = [AgentManifest.model_validate_json(f.read_text()) for f in sorted(folder.glob("*.json"))]
    return {a.id: a for a in agents}


def create_app(
    settings: Settings | None = None,
    provider_of: Callable[[Settings, str], ModelProvider] = provider_for,
    check: Check | None = None,
    tools: dict[str, ToolEntry] | None = None,
) -> FastAPI:
    settings = settings or load_settings()
    agents = load_agents()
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

    @app.get("/agents/{agent_id}", dependencies=[Depends(authorize)])
    async def agent_card(agent_id: str) -> dict[str, str]:
        """What a client shows of an agent: its name, icon and role. Never its instructions."""
        agent = agents.get(agent_id)
        if agent is None:
            raise HTTPException(404, f"no agent named {agent_id}")
        return {"id": agent.id, "name": agent.name, "icon": agent.icon, "role": agent.role}

    @app.post("/approve", dependencies=[Depends(authorize)])
    async def approve(request: ApproveRequest) -> dict[str, bool]:
        """The person's answer to a question a turn is waiting on."""
        return {"accepted": approvals.answer(request.id, request.allow)}

    @app.post("/chat", dependencies=[Depends(authorize)])
    async def chat(request: ChatRequest) -> StreamingResponse:
        agent = agents.get(request.agent)
        if agent is None:
            raise HTTPException(404, f"no agent named {request.agent}")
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
