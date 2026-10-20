"""The connectors as the phone reads and changes them: their state, the tools each brings, which agents may use them,
and on or off. Secrets are never sent or taken here; they live in the server's `.env` (docs/SELF-HOSTING.md)."""

from collections.abc import Awaitable, Callable
from typing import Any

from fastapi import Depends, FastAPI, HTTPException
from pydantic import BaseModel

from medra.connectors import Connectors
from medra.harness.agents import AgentBook


class ConnectorChange(BaseModel):
    enabled: bool | None = None
    agents: list[str] | None = None


def add_connector_routes(app: FastAPI, connectors: Connectors, book: AgentBook, authorize: Callable[..., Awaitable[None]]) -> None:
    def known(name: str) -> None:
        if name not in connectors.live:
            raise HTTPException(404, "there is no such connector")

    @app.get("/connectors", dependencies=[Depends(authorize)])
    async def list_connectors() -> list[dict[str, Any]]:
        return connectors.listing()

    @app.post("/connectors/{name}", dependencies=[Depends(authorize)])
    async def change_connector(name: str, request: ConnectorChange) -> dict[str, Any]:
        """Turns a connector on or off, or sets which agents may use it. The answer is the connector as it is now, read
        back after the change, so the phone shows what the server holds."""
        known(name)
        if request.agents is not None:
            strangers = [a for a in request.agents if a not in book.templates]
            if strangers:
                raise HTTPException(422, f"there is no agent called {strangers[0]}")
        await connectors.change(name, request.enabled, request.agents)
        return connectors.view(name)

    @app.post("/connectors/{name}/reconnect", dependencies=[Depends(authorize)])
    async def reconnect_connector(name: str) -> dict[str, Any]:
        known(name)
        if not connectors.enabled(name):
            raise HTTPException(409, "the connector is off")
        await connectors.reconnect(name)
        return connectors.view(name)
