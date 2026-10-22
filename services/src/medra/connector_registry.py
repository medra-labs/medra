"""The MCP registry as the catalog's long tail: the servers in the official registry (registry.modelcontextprotocol.io),
kept on this server and searched here, under the entries of connector_catalog, which come first and carry guides.

The registry is read whole once, a page at a time, and then only for what changed since the last time (`updated_since`),
every connector_registry_refresh_hours; what was read is kept in `connectors_dir/registry.json`, so a restart does not
read it again and a first read that stops halfway goes on from where it was. Only servers that offer a remote Medra can
speak (connector_registry_transports) and that are not deprecated or deleted are kept, each reduced to what the catalog
shows and what adding it needs: its name, title, description, links, and its remotes with the headers and the parts of
the address a person fills in. Until the first read is complete, a search also asks the registry's own search.
"""

import asyncio
import json
import logging
import time
import unicodedata
from datetime import UTC, datetime
from pathlib import Path
from typing import Any
from urllib.parse import quote

import httpx2

from medra.connector_setup import placeholders
from medra.settings import SetupField, Settings

log = logging.getLogger("medra")

OFFICIAL = "io.modelcontextprotocol.registry/official"
GONE = {"deprecated", "deleted"}


def folded(text: str | None) -> str:
    """[text] lowercased and without accents, so "calendario" finds "Calendário"."""
    plain = unicodedata.normalize("NFKD", text or "")
    return "".join(c for c in plain if not unicodedata.combining(c)).lower()


def rank(query: str, title: str, name: str = "", words: str = "") -> int | None:
    """How well [query] matches something with [title], [name] and other [words] (a description, keywords): lower is
    better, None when one of the query's words is nowhere. The catalog's one rule for search, curated or from the registry."""
    terms = folded(query).split()
    if not terms:
        return 9
    t, n, w = folded(title), folded(name), folded(words)
    last = n.rsplit("/", 1)[-1]
    total = 0
    for term in terms:
        if term == t or term == last:
            score = 0
        elif t.startswith(term):
            score = 1
        elif any(part.startswith(term) for part in t.replace("-", " ").split()):
            score = 2
        elif term in t or term in n:
            score = 3
        elif term in w:
            score = 5
        else:
            return None
        total += score
    return total


def compact(server: dict[str, Any], transports: list[str]) -> dict[str, Any] | None:
    """One server of the registry reduced to what the catalog needs, or None when Medra cannot reach any of its remotes."""
    remotes = [r for r in server.get("remotes") or [] if r.get("type") in transports and r.get("url")]
    if not remotes or not server.get("name"):
        return None
    repository = server.get("repository") or {}
    icons = [i.get("src") for i in server.get("icons") or [] if isinstance(i, dict) and str(i.get("src", "")).startswith("https://")]
    return {
        "name": server["name"],
        "title": server.get("title") or None,
        "description": (server.get("description") or "")[:300],
        "version": server.get("version"),
        "website": server.get("websiteUrl") or None,
        "repository": repository.get("url") or None,
        "icon": icons[0] if icons else None,
        "remotes": [{k: r[k] for k in ("type", "url", "headers", "variables") if r.get(k)} for r in remotes],
    }


def shown_title(row: dict[str, Any]) -> str:
    """A server's title, or the last part of its name in words when it has none."""
    if row.get("title"):
        return row["title"]
    last = row["name"].rsplit("/", 1)[-1]
    words = last.replace("-", " ").replace("_", " ").strip()
    return words[:1].upper() + words[1:]


def _field(name: str, spec: dict[str, Any], **where: Any) -> SetupField:
    about = spec.get("description")
    return SetupField(
        name=name,
        about={"en": about[:300]} if about else {},
        secret=bool(spec.get("isSecret", False)),
        required=bool(spec.get("isRequired", False)),
        default=str(spec["default"]) if spec.get("default") is not None else None,
        choices=[str(c) for c in spec.get("choices") or []],
        placeholder=spec.get("placeholder") or None,
        **where,
    )


def fields_of(remote: dict[str, Any]) -> list[SetupField]:
    """What a person fills in for one remote of the registry (server.json): the parts of its address in braces, and each
    header, either as the variables its template names ("Bearer {api_key}") or as the whole value."""
    fields: list[SetupField] = []
    seen: set[str] = set()

    def add(one: SetupField) -> None:
        if one.name not in seen:
            seen.add(one.name)
            fields.append(one)

    variables = remote.get("variables") or {}
    for name in placeholders(remote.get("url", "")):
        try:
            add(_field(name, {"isRequired": True, **(variables.get(name) or {})}, url=True))
        except ValueError:
            continue
    for header in remote.get("headers") or []:
        hname = str(header.get("name", ""))
        if not hname:
            continue
        value = header.get("value")
        inner = header.get("variables") or {}
        names = placeholders(value) if value else []
        try:
            if names:
                for name in names:
                    spec = {"description": header.get("description"), "isSecret": header.get("isSecret"), "isRequired": header.get("isRequired", True), **(inner.get(name) or {})}
                    add(_field(name, spec, header=hname, template=value))
            elif value:
                add(_field(hname, {**header, "default": value, "isRequired": False}, header=hname))
            else:
                add(_field(hname, header, header=hname))
        except ValueError:
            continue
    return fields


class Registry:
    """The registry's servers, kept on this server and searched here."""

    def __init__(self, settings: Settings, transport: httpx2.AsyncBaseTransport | None = None):
        self.settings = settings
        self.transport = transport
        self.file: Path = settings.connectors_dir / "registry.json"
        self.servers: dict[str, dict[str, Any]] = {}
        self.fetched_at: str | None = None
        self.complete = False
        self.cursor: str | None = None
        self.source = settings.connector_registry_url
        self._lock = asyncio.Lock()
        self._task: asyncio.Task | None = None
        self._load()

    def _load(self) -> None:
        try:
            data = json.loads(self.file.read_text())
        except (FileNotFoundError, ValueError):
            return
        if not isinstance(data, dict) or data.get("source") != self.source:
            return  # read from another registry: start again
        self.servers = {row["name"]: row for row in data.get("servers", []) if isinstance(row, dict) and row.get("name")}
        self.fetched_at = data.get("fetched_at")
        self.complete = bool(data.get("complete"))
        self.cursor = data.get("cursor")

    def _save(self) -> None:
        self.settings.connectors_dir.mkdir(parents=True, exist_ok=True)
        tmp = self.file.with_suffix(".tmp")
        data = {"source": self.source, "fetched_at": self.fetched_at, "complete": self.complete, "cursor": self.cursor, "servers": list(self.servers.values())}
        tmp.write_text(json.dumps(data, ensure_ascii=False))
        tmp.replace(self.file)

    def _client(self) -> httpx2.AsyncClient:
        return httpx2.AsyncClient(timeout=self.settings.connector_registry_timeout_seconds, transport=self.transport, headers={"Accept": "application/json"})

    def _take(self, entry: dict[str, Any]) -> None:
        server = entry.get("server") or {}
        meta = (entry.get("_meta") or {}).get(OFFICIAL) or {}
        name = server.get("name")
        if not name:
            return
        if meta.get("status") in GONE or meta.get("isLatest") is False:
            if meta.get("status") in GONE:
                self.servers.pop(name, None)
            return
        row = compact(server, self.settings.connector_registry_transports)
        if row is None:
            self.servers.pop(name, None)
        elif name in self.servers or len(self.servers) < self.settings.connector_registry_max_servers:
            self.servers[name] = row

    async def refresh(self) -> None:
        """Reads the registry: on from where a first read stopped, or only what changed since the last complete one."""
        if not self.source:
            return
        async with self._lock:
            started = datetime.now(UTC).isoformat(timespec="seconds").replace("+00:00", "Z")
            since = self.fetched_at if self.complete else None
            cursor = None if self.complete else self.cursor
            pages = 0
            async with self._client() as http:
                while True:
                    params = {"limit": str(self.settings.connector_registry_page_size), "version": "latest"}
                    if cursor:
                        params["cursor"] = cursor
                    if since:
                        params["updated_since"] = since
                    response = await http.get(self.source, params=params)
                    response.raise_for_status()
                    page = response.json()
                    for entry in page.get("servers") or []:
                        self._take(entry)
                    cursor = (page.get("metadata") or {}).get("nextCursor") or None
                    pages += 1
                    if not since:
                        self.cursor = cursor
                        if pages % 20 == 0:
                            self._save()  # a first read that stops goes on from here next time
                    if not cursor:
                        break
            self.complete, self.cursor, self.fetched_at = True, None, started
            self._save()
            log.info("the MCP registry was read: %d servers kept", len(self.servers))

    def stale(self) -> bool:
        if not self.complete or not self.fetched_at:
            return True
        try:
            then = datetime.fromisoformat(self.fetched_at.replace("Z", "+00:00")).timestamp()
        except ValueError:
            return True
        return time.time() - then > self.settings.connector_registry_refresh_hours * 3600

    async def run(self) -> None:
        """Keeps the registry fresh while the server runs: now when it is stale, then every refresh period."""
        while True:
            if self.stale():
                try:
                    await self.refresh()
                except Exception as error:  # the registry being away never stops the server
                    log.warning("the MCP registry could not be read: %s", type(error).__name__)
                    await asyncio.sleep(min(600.0, self.settings.connector_registry_refresh_hours * 3600))
                    continue
            await asyncio.sleep(self.settings.connector_registry_refresh_hours * 3600)

    def start(self) -> None:
        if self.source and (self._task is None or self._task.done()):
            self._task = asyncio.create_task(self.run(), name="mcp registry")

    async def stop(self) -> None:
        if self._task is not None:
            self._task.cancel()
            try:
                await self._task
            except (asyncio.CancelledError, Exception):
                pass
            self._task = None

    def search(self, query: str, limit: int) -> list[dict[str, Any]]:
        """The kept servers that match [query], best first."""
        scored = []
        for row in self.servers.values():
            score = rank(query, shown_title(row), row["name"], row.get("description", ""))
            if score is not None:
                scored.append((score, folded(shown_title(row)), row))
        scored.sort(key=lambda s: (s[0], s[1]))
        return [row for _, _, row in scored[:limit]]

    async def search_live(self, query: str, limit: int) -> list[dict[str, Any]]:
        """The registry's own search (by name), for while the first read is not complete. Nothing when it fails."""
        if not self.source or not query.strip():
            return []
        try:
            async with self._client() as http:
                response = await http.get(self.source, params={"search": query.strip(), "limit": str(min(limit, 100)), "version": "latest"})
                response.raise_for_status()
                page = response.json()
        except Exception as error:
            log.warning("the MCP registry's search failed: %s", type(error).__name__)
            return []
        rows = []
        for entry in page.get("servers") or []:
            meta = (entry.get("_meta") or {}).get(OFFICIAL) or {}
            if meta.get("status") in GONE:
                continue
            row = compact(entry.get("server") or {}, self.settings.connector_registry_transports)
            if row is not None:
                rows.append(row)
        return rows

    async def find(self, name: str) -> dict[str, Any] | None:
        """One server by its name: kept, or asked of the registry."""
        if name in self.servers:
            return self.servers[name]
        if not self.source:
            return None
        try:
            async with self._client() as http:
                response = await http.get(f"{self.source.rstrip('/')}/{quote(name, safe='')}/versions/latest")
                if response.status_code != 200:
                    return None
                entry = response.json()
        except Exception:
            return None
        return compact(entry.get("server") or entry, self.settings.connector_registry_transports)
