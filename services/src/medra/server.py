import json
from collections.abc import Callable
from pathlib import Path

from fastapi import FastAPI, HTTPException
from fastapi.responses import StreamingResponse
from pydantic import BaseModel

from medra.harness.approvals import Approvals
from medra.harness.loop import Check, run_turn
from medra.harness.manifest import AgentManifest
from medra.providers.base import Message, ModelProvider
from medra.providers.openai_compatible import provider_for
from medra.settings import ROOT, Settings, load_settings
from medra.tools.catalogue import build_tools
from medra.tools.registry import ToolEntry

AGENTS = ROOT / "services" / "agents"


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
    approvals = Approvals()
    app = FastAPI(title="Medra")

    @app.get("/agents/{agent_id}")
    async def agent_card(agent_id: str) -> dict[str, str]:
        """What a client shows of an agent: its name, icon and role. Never its instructions."""
        agent = agents.get(agent_id)
        if agent is None:
            raise HTTPException(404, f"no agent named {agent_id}")
        return {"id": agent.id, "name": agent.name, "icon": agent.icon, "role": agent.role}

    @app.post("/approve")
    async def approve(request: ApproveRequest) -> dict[str, bool]:
        """The person's answer to a question a turn is waiting on."""
        return {"accepted": approvals.answer(request.id, request.allow)}

    @app.post("/chat")
    async def chat(request: ChatRequest) -> StreamingResponse:
        agent = agents.get(request.agent)
        if agent is None:
            raise HTTPException(404, f"no agent named {request.agent}")
        provider = provider_of(settings, settings.models[agent.model].provider)

        async def events():
            try:
                async for event in run_turn(agent, settings, provider, request.history, request.message, check, request.locale, request.edit, tools, approvals):
                    yield event.sse()
            except Exception as error:  # a stream that fails says so, rather than going quiet
                yield f"data: {json.dumps({'type': 'error', 'text': str(error)})}\n\n"

        return StreamingResponse(events(), media_type="text/event-stream")

    return app
