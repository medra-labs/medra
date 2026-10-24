"""The person's own hosts as the phone reads and changes them (net_rule.HostBook): list, add or replace, remove.

Each answer is the list as the server holds it after the change, read back. A connection's headers (a token) are taken
once, kept in the encrypted vault under the connection's name, and never sent back: the list shows only their names."""

from collections.abc import Awaitable, Callable
from typing import Any

from fastapi import Depends, FastAPI, HTTPException
from pydantic import BaseModel, Field, ValidationError

from medra.connector_auth import SignInNeeded, Vault
from medra.net_rule import Connection, HostBook, parse, same_place
from medra.settings import Settings


class HostAdd(BaseModel):
    name: str
    url: str = Field(max_length=2048, description="Where the host is: scheme, host and port, such as http://192.168.1.20:8123.")
    private: bool = False
    path_prefixes: list[str] = Field(default_factory=list)
    # Headers to add to each request (Authorization: Bearer ...). Null keeps the ones kept before; {} forgets them.
    headers: dict[str, str] | None = None


def add_network_routes(app: FastAPI, settings: Settings, authorize: Callable[..., Awaitable[None]]) -> None:
    def book() -> HostBook:
        return HostBook(settings.connectors_dir)

    def listing() -> list[dict[str, Any]]:
        vault = Vault(settings)
        out = []
        for c in book().all():
            row = c.model_dump(exclude={"headers"})
            try:
                row["headers"] = sorted(vault.host_headers(c.headers)) if c.headers else []
            except SignInNeeded:
                row["headers"] = []
            out.append(row)
        return out

    @app.get("/network/hosts", dependencies=[Depends(authorize)])
    async def hosts() -> list[dict[str, Any]]:
        return listing()

    @app.post("/network/hosts", dependencies=[Depends(authorize)])
    async def add_host(request: HostAdd) -> list[dict[str, Any]]:
        target = parse(request.url)
        if target is None:
            raise HTTPException(400, "the address must be http or https, with a plain host and no credentials")
        before = next((c for c in book().all() if c.name == request.name), None)
        # Headers left out are kept only where they were given: a new scheme, host or port drops them (net_rule.same_place).
        kept = request.headers is None and before is not None and bool(before.headers) and same_place(before, request.url)
        ref = request.name if request.headers or kept else None
        try:
            connection = Connection(name=request.name, scheme=target.scheme, host=target.host, port=target.port, private=request.private, path_prefixes=request.path_prefixes, headers=ref)
        except ValidationError as error:
            raise HTTPException(400, error.errors(include_url=False, include_context=False)) from error
        # The connection first: one the book refuses (another has its address) changes nothing, its headers neither.
        try:
            book().add(connection)
        except ValueError as error:
            raise HTTPException(409, str(error)) from error
        vault = Vault(settings)
        try:
            if request.headers:
                vault.keep_host_headers(request.name, request.headers)
            elif not kept and before is not None and before.headers:
                vault.forget_host_headers(before.headers)
        except SignInNeeded as error:
            # The headers could not be kept or dropped: the connection goes back to what it was.
            if before is not None:
                book().add(before)
            else:
                book().remove(request.name)
            raise HTTPException(400, str(error)) from error
        rows = listing()
        # Read back: the place, and the headers given (none when they were dropped); kept ones are not read here.
        wanted = None if kept else sorted(request.headers or {})
        if not any(r["name"] == connection.name and r["host"] == connection.host and r["port"] == connection.port and wanted in (None, r["headers"]) for r in rows):
            raise HTTPException(500, "the host was not kept")
        return rows

    @app.delete("/network/hosts/{name}", dependencies=[Depends(authorize)])
    async def remove_host(name: str) -> list[dict[str, Any]]:
        gone = book().remove(name)
        if gone is None:
            raise HTTPException(404, f"there is no host called {name}")
        if gone.headers:
            try:
                Vault(settings).forget_host_headers(gone.headers)
            except SignInNeeded:
                pass
        rows = listing()
        if any(r["name"] == name for r in rows):
            raise HTTPException(500, "the host is still there")
        return rows
