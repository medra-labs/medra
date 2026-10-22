"""The MCP registry as the catalog's long tail: the servers in the official registry (registry.modelcontextprotocol.io),
kept on this server and searched here, under the entries of connector_catalog, which come first and carry guides.

The registry is read whole once, a page at a time, and then only for what changed since the last time (`updated_since`),
every connector_registry_refresh_hours; what was read is kept in `connectors_dir/registry.json`, so a restart does not
read it again and a first read that stops halfway goes on from where it was. Servers that are not deprecated or deleted
are kept, each reduced to what the catalog shows and what adding it needs: its name, title, description, links, when it
was last updated, its remotes Medra can speak (connector_registry_transports) with the headers and the parts of the
address a person fills in, and its packages. Only the ones with a remote reach the phone's catalog; the ones that only run
as a program (connector_registry_programs) are listed for a medra.toml (`programs`), since only medra.toml may run a
program on the server. Until the first read is complete, a search also asks the registry's own search.

`order_catalog` is the one rule for the order the catalog shows: curated entries first, then the registry's servers by
how recently they were updated, near-duplicates folded into the newest.
"""

import asyncio
import json
import logging
import re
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
# The form of registry.json: a copy kept in another one is read again whole.
FORMAT = 2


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


def _package(package: Any) -> dict[str, Any] | None:
    """A package of server.json reduced to what a medra.toml entry needs: where it is published, its name and version,
    how it speaks, and the names of the variables it reads."""
    if not isinstance(package, dict) or not package.get("identifier"):
        return None
    transport = package.get("transport") or {}
    variables = [str(v.get("name")) for v in package.get("environmentVariables") or [] if isinstance(v, dict) and v.get("name")]
    return {
        "registry": package.get("registryType") or None,
        "identifier": str(package["identifier"]),
        "version": package.get("version") or None,
        "transport": transport.get("type") if isinstance(transport, dict) else None,
        "env": variables[:20],
    }


def compact(server: dict[str, Any], transports: list[str], updated: str | None = None, programs: bool = False) -> dict[str, Any] | None:
    """One server of the registry reduced to what the catalog needs, or None when Medra can neither reach one of its
    remotes nor, with [programs], list a package of it for medra.toml. [updated] is when the registry last changed it."""
    if not server.get("name"):
        return None
    remotes = [r for r in server.get("remotes") or [] if r.get("type") in transports and r.get("url")]
    packages = [p for p in (_package(p) for p in server.get("packages") or []) if p] if programs else []
    if not remotes and not packages:
        return None
    repository = server.get("repository") or {}
    icons = [i.get("src") for i in server.get("icons") or [] if isinstance(i, dict) and str(i.get("src", "")).startswith("https://")]
    row = {
        "name": server["name"],
        "title": server.get("title") or None,
        "description": (server.get("description") or "")[:300],
        "version": server.get("version"),
        "updated": updated or None,
        "website": server.get("websiteUrl") or None,
        "repository": repository.get("url") or None,
        "icon": icons[0] if icons else None,
        "remotes": [{k: r[k] for k in ("type", "url", "headers", "variables") if r.get(k)} for r in remotes],
    }
    if packages:
        row["packages"] = packages[:3]
    return row


def updated_of(entry: dict[str, Any]) -> str | None:
    """When the registry last changed a server: its official updatedAt, else when it was published."""
    meta = (entry.get("_meta") or {}).get(OFFICIAL) or {}
    return meta.get("updatedAt") or meta.get("publishedAt") or None


# Words that tell one service from another in nothing: "GitHub MCP Server v2" is GitHub.
NOISE = {"mcp", "server", "servers", "remote", "official", "the", "for", "api"}
VERSION = re.compile(r"^v?\d+(\.\d+)*$")


def fold_key(row: dict[str, Any]) -> str:
    """What a server is called without the words that tell nothing apart (MCP, server, versions, punctuation), so the
    same service published under several names or versions has one key."""
    words = re.split(r"[^a-z0-9]+", folded(shown_title(row)))
    kept = [w for w in words if w and w not in NOISE and not VERSION.match(w)]
    return " ".join(kept) if kept else folded(row["name"])


def _newest_first(updated: str) -> tuple[int, str]:
    """A sort key that puts the latest ISO time first and an unknown one last."""
    if not updated:
        return (1, "")
    return (0, "".join(chr(0x10FFFF - ord(c)) for c in updated))


def order_catalog(query: str, curated: list[Any], rows: list[dict[str, Any]], limit: int) -> list[Any]:
    """The order the catalog shows, the one rule for it. The curated entries that match [query] come first, the better
    match first, then in their own order. Then the registry's servers the phone can add (with a remote): those whose title
    or name has every word of the query before those that match only in their description, and in each the most recently
    updated first. Near-duplicates fold into their newest: servers with the same `fold_key`, or at the same address. A
    server at the address of a curated entry is that entry and is left out. Up to [limit] in all.

    [curated] are CatalogEntry (title, id, keywords, about, url); [rows] are the registry's servers as `compact` keeps them."""
    picked = []
    for index, entry in enumerate(curated):
        score = rank(query, entry.title, entry.id, " ".join([*entry.keywords, *entry.about.values()]))
        if score is not None:
            picked.append((score if query.strip() else 0, index, entry))
    picked.sort(key=lambda c: (c[0], c[1]))
    shown: list[Any] = [entry for _, _, entry in picked][:limit]
    if len(shown) >= limit:
        return shown
    matched = []
    for row in rows:
        if not row.get("remotes"):
            continue  # it only runs as a program: the phone cannot add it
        if rank(query, shown_title(row), row["name"], row.get("description", "")) is None:
            continue
        tier = 0 if rank(query, shown_title(row), row["name"]) is not None else 1
        matched.append((tier, row.get("updated") or "", row))
    # Newest first, so the one kept of each group is its newest.
    matched.sort(key=lambda m: (_newest_first(m[1]), m[2]["name"]))
    urls = {e.url for e in curated if getattr(e, "url", None)}
    keys: set[str] = set()
    kept = []
    for tier, updated, row in matched:
        url, key = row["remotes"][0]["url"], fold_key(row)
        if url in urls or key in keys:
            continue
        urls.add(url)
        keys.add(key)
        kept.append((tier, updated, row))
    kept.sort(key=lambda k: (k[0], _newest_first(k[1]), k[2]["name"]))
    return shown + [row for _, _, row in kept[: limit - len(shown)]]


def program_entry(row: dict[str, Any]) -> dict[str, Any] | None:
    """How a server that only runs as a program would be written in medra.toml's `connectors`, from its first package
    Medra knows how to start (npm with npx, PyPI with uvx, a container with docker), or None. Variables it reads are
    written as `${NAME}`, to keep in `.env`."""
    for package in row.get("packages") or []:
        ident, version = package["identifier"], package.get("version")
        if package.get("transport") not in (None, "stdio"):
            continue
        kind = package.get("registry")
        if kind == "npm":
            command, args = "npx", ["-y", f"{ident}@{version}" if version else ident]
        elif kind == "pypi":
            command, args = "uvx", [f"{ident}=={version}" if version else ident]
        elif kind == "oci":
            command, args = "docker", ["run", "-i", "--rm", f"{ident}:{version}" if version and ":" not in ident else ident]
        else:
            continue
        return {"transport": "stdio", "command": command, "args": args, "env": {name: "${" + name + "}" for name in package.get("env") or []}}
    return None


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
        if not isinstance(data, dict) or data.get("source") != self.source or data.get("format") != FORMAT:
            return  # read from another registry, or kept in an older form: start again
        self.servers = {row["name"]: row for row in data.get("servers", []) if isinstance(row, dict) and row.get("name")}
        self.fetched_at = data.get("fetched_at")
        self.complete = bool(data.get("complete"))
        self.cursor = data.get("cursor")

    def _save(self) -> None:
        self.settings.connectors_dir.mkdir(parents=True, exist_ok=True)
        tmp = self.file.with_suffix(".tmp")
        data = {"format": FORMAT, "source": self.source, "fetched_at": self.fetched_at, "complete": self.complete, "cursor": self.cursor, "servers": list(self.servers.values())}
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
        row = compact(server, self.settings.connector_registry_transports, updated_of(entry), self.settings.connector_registry_programs)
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
        """The kept servers the phone can add (with a remote) that match [query], in the catalog's order."""
        return order_catalog(query, [], list(self.servers.values()), limit)

    def programs(self, query: str, limit: int) -> list[dict[str, Any]]:
        """The kept servers that only run as a program and match [query], the better match and then the newer first, each
        with how it would be written in medra.toml. The phone never gets these; a person reads them to add one there."""
        scored = []
        for row in self.servers.values():
            if row.get("remotes") or not row.get("packages"):
                continue
            score = rank(query, shown_title(row), row["name"], row.get("description", ""))
            if score is not None:
                scored.append((score, _newest_first(row.get("updated") or ""), row["name"], row))
        scored.sort(key=lambda s: s[:3])
        return [{**row, "medra_toml": program_entry(row)} for *_, row in scored[:limit]]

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
            row = compact(entry.get("server") or {}, self.settings.connector_registry_transports, updated_of(entry))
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
        return compact(entry.get("server") or entry, self.settings.connector_registry_transports, updated_of(entry))
