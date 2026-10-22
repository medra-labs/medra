"""What a connector needs set up before it works, decided in one place for every kind of MCP server.

An MCP server may want nothing, a sign-in that registers Medra by itself (a Client ID Metadata Document or dynamic
registration), a sign-in with an OAuth client the person makes at the service (Google, GitHub, Slack), a token in
`Authorization: Bearer`, other header values (an API key header), or variables for a program on the server. Medra learns
which from what the server says when asked without credentials (`probe`: the 401, its `WWW-Authenticate`, the protected
resource metadata of RFC 9728 and the authorization server metadata of RFC 8414) and from what a catalog entry or the MCP
registry declares. `needed_setup` is the one rule over all of it, with a table test.

The values the person gives (`SetupField`) are checked here (`check_values`), kept encrypted in the connector vault, and
put in only when a connector starts (`apply_values`). A secret one never goes back to the phone, the model or a log.
"""

import re
from dataclasses import dataclass, field
from enum import StrEnum
from typing import Any
from urllib.parse import quote, urlparse

import httpx2
from mcp.client.auth.utils import (
    build_oauth_authorization_server_metadata_discovery_urls,
    build_protected_resource_metadata_discovery_urls,
    extract_resource_metadata_from_www_auth,
)
from mcp.shared.auth import OAuthMetadata, ProtectedResourceMetadata
from pydantic import ValidationError

from medra.settings import Connector, ConnectorGuide, SetupField, Settings


class SetupKind(StrEnum):
    NONE = "none"  # nothing to set up
    SIGN_IN = "sign_in"  # OAuth, and the service lets Medra register by itself: only the sign-in
    OWN_CLIENT = "own_client"  # OAuth with a client the person makes at the service, then the sign-in
    TOKEN = "token"  # a key or token sent as `Authorization: Bearer`
    HEADERS = "headers"  # header values the server names, such as an API key header
    ENV = "env"  # a program on the server, with variables
    UNKNOWN = "unknown"  # the server has not been reached yet


class Reason(StrEnum):
    """Why a connector is where it is, for the phone to say what to do. One per case the person can act on."""

    MISSING = "missing"  # values it needs are not given yet
    REFUSED = "refused"  # the service answered 401 or 403 to the values given
    UNKNOWN_CLIENT = "unknown_client"  # the service does not know the client id or secret
    NO_KEY = "no_key"  # the server has no key to keep values and sign-ins (connector_key_env)
    NO_PUBLIC_URL = "no_public_url"  # a sign-in needs the server's HTTPS address
    SIGN_IN = "sign_in"  # the person signs in at the service
    UNREACHABLE = "unreachable"  # the address does not answer
    TIMEOUT = "timeout"
    NOT_FOUND = "not_found"  # the program is not on the server
    ERROR = "error"  # anything else, said as the server said it


OAUTH = (SetupKind.SIGN_IN, SetupKind.OWN_CLIENT)
CLIENT_ID, CLIENT_SECRET, TOKEN_FIELD = "client_id", "client_secret", "token"
HEADER_NAME, HEADER_VALUE = "header_name", "header_value"
HEADER_TOKEN = re.compile(r"^[!#$%&'*+.^_`|~0-9A-Za-z-]{1,64}$")
URL_PART = re.compile(r"^[A-Za-z0-9._~-]{1,253}$")
PLACEHOLDER = re.compile(r"\{([A-Za-z_][A-Za-z0-9_.-]{0,63})\}")
CONTROL = re.compile(r"[\x00-\x1f\x7f]")


@dataclass(frozen=True)
class Evidence:
    """What a server said when asked without the person's sign-in (with the values they gave, if any)."""

    transport: str = "http"
    # What it answered: an HTTP status, or None when it could not be reached.
    status: int | None = None
    # The scheme of its WWW-Authenticate challenge, lowercased ("bearer", "basic"), or None without one.
    challenge: str | None = None
    # It published protected resource metadata (RFC 9728) naming an authorization server.
    resource_metadata: bool = False
    # That authorization server's metadata was found (RFC 8414 or OpenID discovery).
    auth_server: bool = False
    # The authorization server registers clients (RFC 7591), or takes a Client ID Metadata Document.
    registration: bool = False
    cimd: bool = False
    # The request carried values the person gave (a token, a header), so a 401 is the service refusing them.
    sent_values: bool = False
    # The authorization server's token endpoint, to check a client the person made (check_client).
    token_endpoint: str | None = None
    issuer: str | None = None
    error: str | None = None


@dataclass(frozen=True)
class Declared:
    """What a catalog entry, the registry or medra.toml says a connector needs, before its server is asked."""

    setup: SetupKind | None = None
    fields: tuple[SetupField, ...] = ()


@dataclass
class Setup:
    kind: SetupKind
    fields: list[SetupField] = field(default_factory=list)


def needed_setup(evidence: Evidence, declared: Declared, document: bool) -> SetupKind:
    """The one rule for what a connector needs set up, over every kind of server.

    A program on the server needs its variables when it names any. Otherwise what a person wrote down for the service (a
    catalog entry) comes first, then what the registry declares (header values), then what the server itself says. OAuth
    metadata (a 401 that leads to it, or protected resource metadata beside a 200, since some services want a sign-in
    only for a call) is a sign-in, which needs the person's own client when the authorization server neither registers
    clients nor takes this server's Client ID Metadata Document ([document]: whether this server can offer one). Without
    metadata, an answer that is not 401 or 403 needs nothing, a 401 with a Bearer challenge wants a token, and any other
    401 wants a header the person names. A server not reached yet is unknown."""
    if evidence.transport == "stdio":
        if declared.setup is not None:
            return declared.setup
        return SetupKind.ENV if declared.fields else SetupKind.NONE
    if declared.setup is not None:
        return declared.setup
    header_fields = [f for f in declared.fields if f.header]
    if header_fields:
        only_bearer = all((f.header or "").lower() == "authorization" for f in header_fields) and all((f.template or "").lower().startswith("bearer ") for f in header_fields)
        return SetupKind.TOKEN if only_bearer and len(header_fields) == 1 else SetupKind.HEADERS
    if evidence.status is None:
        return SetupKind.UNKNOWN
    refused = evidence.status in (401, 403)
    if evidence.resource_metadata or (refused and evidence.auth_server):
        # OAuth, wanted now (a 401) or later (a 200 with resource metadata: a service may want it only for a call).
        if evidence.registration or (evidence.cimd and document):
            return SetupKind.SIGN_IN
        if not evidence.auth_server:
            # Metadata names a server whose own metadata could not be read: the SDK tries its legacy paths.
            return SetupKind.SIGN_IN
        return SetupKind.OWN_CLIENT
    if not refused:
        return SetupKind.NONE
    if evidence.challenge == "bearer":
        return SetupKind.TOKEN
    return SetupKind.HEADERS


def fields_for(kind: SetupKind, declared: Declared) -> list[SetupField]:
    """The values the phone asks for, for [kind]: its own ones, then any others declared."""
    own: list[SetupField] = []
    if kind is SetupKind.OWN_CLIENT:
        own = [
            SetupField(name=CLIENT_ID, label={"en": "Client ID", "es": "ID de cliente"}, secret=False),
            SetupField(name=CLIENT_SECRET, label={"en": "Client secret", "es": "Secreto del cliente"}, required=False),
        ]
    elif kind is SetupKind.TOKEN and not any(f.header for f in declared.fields):
        own = [SetupField(name=TOKEN_FIELD, label={"en": "Token or API key", "es": "Token o clave de API"}, header="Authorization", template="Bearer {token}")]
    elif kind is SetupKind.HEADERS and not any(f.header for f in declared.fields):
        own = [
            SetupField(name=HEADER_NAME, label={"en": "Header", "es": "Cabecera"}, secret=False, placeholder="X-API-Key", default="Authorization"),
            SetupField(name=HEADER_VALUE, label={"en": "Value", "es": "Valor"}, header="@" + HEADER_NAME),
        ]
    taken = {f.name for f in own}
    rest = [f for f in declared.fields if f.name not in taken and (kind not in (SetupKind.SIGN_IN, SetupKind.OWN_CLIENT, SetupKind.NONE) or f.url or f.env)]
    return own + rest


def placeholders(text: str) -> list[str]:
    return list(dict.fromkeys(PLACEHOLDER.findall(text)))


def missing(fields: list[SetupField], values: dict[str, str]) -> list[str]:
    """The required fields with no value given and no default."""
    return [f.name for f in fields if f.required and not values.get(f.name) and not f.default]


def check_values(fields: list[SetupField], given: dict[str, str | None], max_chars: int) -> dict[str, str | None]:
    """[given] as it will be kept, or ValueError naming the field and why. A value is trimmed; empty or None forgets it. A
    value that goes in a header or an address may not carry a line break or a control character (it would add headers or
    paths of its own), must be one of its choices when it has them, and a header's name must be a plain HTTP token."""
    by_name = {f.name: f for f in fields}
    kept: dict[str, str | None] = {}
    for name, raw in given.items():
        spec = by_name.get(name)
        if spec is None:
            raise ValueError(f"{name}: this connector does not take it")
        if raw is None or not str(raw).strip():
            kept[name] = None
            continue
        value = str(raw).strip()
        if len(value) > max_chars:
            raise ValueError(f"{name}: longer than {max_chars} characters")
        if CONTROL.search(value):
            raise ValueError(f"{name}: it has a line break or a control character")
        if spec.choices and value not in spec.choices:
            raise ValueError(f"{name}: must be one of {', '.join(spec.choices)}")
        if spec.url and not URL_PART.match(value):
            raise ValueError(f"{name}: only letters, digits and . _ ~ - go in an address")
        if any((f.header or "") == "@" + name for f in fields) and not HEADER_TOKEN.match(value):
            raise ValueError(f"{name}: not a header name")
        kept[name] = value
    return kept


def _fill(template: str, values: dict[str, str]) -> str:
    return PLACEHOLDER.sub(lambda m: values.get(m.group(1), ""), template)


def value_of(spec: SetupField, values: dict[str, str]) -> str | None:
    return values.get(spec.name) or spec.default


def apply_values(config: Connector, fields: list[SetupField], values: dict[str, str]) -> tuple[str | None, dict[str, str], dict[str, str], list[str]]:
    """The connector's address, headers and variables with the person's values put in, and the secrets put in (to scrub
    from errors). A header several fields fill is written once from its template."""
    known = {f.name: v for f in fields if (v := value_of(f, values)) is not None}
    url = config.url
    if url:
        url = PLACEHOLDER.sub(lambda m: quote(known[m.group(1)], safe="") if m.group(1) in known and any(f.url and f.name == m.group(1) for f in fields) else m.group(0), url)
    headers: dict[str, str] = {}
    env: dict[str, str] = {}
    secrets = [v for f in fields if f.secret and (v := values.get(f.name))]
    for spec in fields:
        if spec.header:
            name = known.get(spec.header[1:]) if spec.header.startswith("@") else spec.header
            if not name or name in headers:
                continue
            template = spec.template or "{" + spec.name + "}"
            if all(p in known for p in placeholders(template)):
                headers[name] = _fill(template, known)
        elif spec.env:
            template = spec.template or "{" + spec.name + "}"
            if all(p in known for p in placeholders(template)):
                env[spec.env] = _fill(template, known)
    return url, headers, env, secrets


def guide_for(kind: SetupKind, chosen: str | None, guides: dict[str, ConnectorGuide]) -> str | None:
    """The guide the phone shows: the service's own for this way of setting it up (`github.token`), else the service's
    own, else the general one for its kind. Nothing for a connector that needs nothing or was not reached yet."""
    if kind in (SetupKind.NONE, SetupKind.UNKNOWN):
        return None
    for candidate in ([f"{chosen}.{kind.value}", chosen] if chosen else []) + [kind.value]:
        if candidate in guides:
            return candidate
    return None


# Asking the server.


def _challenge(response: httpx2.Response) -> str | None:
    header = response.headers.get("www-authenticate")
    if not header:
        return None
    return header.strip().split(" ", 1)[0].split(",", 1)[0].lower() or None


INITIALIZE = {
    "jsonrpc": "2.0",
    "id": 1,
    "method": "initialize",
    "params": {"protocolVersion": "2025-11-25", "capabilities": {}, "clientInfo": {"name": "medra-probe", "version": "1"}},
}


async def probe(url: str, headers: dict[str, str], http: httpx2.AsyncClient) -> Evidence:
    """Asks an MCP server whether it wants anything: one request with [headers] (the person's values, if any) and, when it
    answers 401 or 403, its OAuth metadata, read as the MCP authorization spec orders it. [http] carries the guard that
    keeps every request but those to the server's own address on the internet. A session the request opened is closed."""
    sent = bool(headers)
    try:
        response = await http.post(url, json=INITIALIZE, headers={**headers, "Accept": "application/json, text/event-stream"})
    except httpx2.HTTPError as error:
        return Evidence(status=None, sent_values=sent, error=type(error).__name__)
    except Exception as error:  # the guard refusing an address, a bad URL
        return Evidence(status=None, sent_values=sent, error=str(error)[:200] or type(error).__name__)
    status = response.status_code
    session = response.headers.get("mcp-session-id")
    await response.aclose()
    if session:
        try:
            await http.delete(url, headers={**headers, "mcp-session-id": session})
        except Exception:  # closing it is a courtesy
            pass
    refused = status in (401, 403)
    challenge = _challenge(response) if refused else None
    # Asked even after a 200: a service may answer the first requests and want a sign-in only for a call (Google does).
    resource: ProtectedResourceMetadata | None = None
    for candidate in build_protected_resource_metadata_discovery_urls(extract_resource_metadata_from_www_auth(response) if refused else None, url):
        found = await _get_json(http, candidate)
        if found is not None:
            try:
                resource = ProtectedResourceMetadata.model_validate(found)
                break
            except ValidationError:
                continue
    auth_url = str(resource.authorization_servers[0]) if resource and resource.authorization_servers else None
    if resource is None and not (refused and challenge == "bearer"):
        return Evidence(status=status, challenge=challenge, sent_values=sent)
    metadata: OAuthMetadata | None = None
    for candidate in build_oauth_authorization_server_metadata_discovery_urls(auth_url, url):
        found = await _get_json(http, candidate)
        if found is not None:
            try:
                metadata = OAuthMetadata.model_validate(found)
                break
            except ValidationError:
                continue
    if resource is None and metadata is None:
        return Evidence(status=status, challenge=challenge, sent_values=sent)
    return Evidence(
        status=status,
        challenge=challenge,
        resource_metadata=resource is not None,
        auth_server=metadata is not None,
        registration=bool(metadata and metadata.registration_endpoint),
        cimd=bool(metadata and getattr(metadata, "client_id_metadata_document_supported", False)),
        sent_values=sent,
        token_endpoint=str(metadata.token_endpoint) if metadata else None,
        issuer=str(metadata.issuer) if metadata else None,
    )


async def _get_json(http: httpx2.AsyncClient, url: str) -> Any | None:
    try:
        response = await http.get(url, headers={"Accept": "application/json"})
    except Exception:  # a guard refusal or the network: this candidate is not it
        return None
    if response.status_code != 200:
        return None
    try:
        return response.json()
    except ValueError:
        return None


async def check_client(http: httpx2.AsyncClient, token_endpoint: str, client_id: str, client_secret: str | None) -> bool | None:
    """Whether the service knows the client the person made, asked at its token endpoint with a code that cannot be good:
    a service that does not know the client, or whose secret does not match, answers `invalid_client` (RFC 6749, 5.2);
    one that knows it answers about the code (`invalid_grant`). True when it knows it, False when it does not, None when
    the answer says neither. Nothing is signed in and no token is made."""
    # No redirect_uri: the client is checked before the code, and a service may judge the address first (Google refuses
    # one on a reserved domain with invalid_request, which says nothing about the client).
    data = {"grant_type": "authorization_code", "code": "medra-client-check", "client_id": client_id}
    if client_secret:
        data["client_secret"] = client_secret
    try:
        response = await http.post(token_endpoint, data=data, headers={"Accept": "application/json"})
    except Exception:
        return None
    try:
        error = response.json().get("error")
    except (ValueError, AttributeError):
        error = None
    if error in ("invalid_client", "unauthorized_client"):
        return False
    if error in ("invalid_grant", "redirect_uri_mismatch"):
        return True
    return None


def host_of(url: str | None) -> str:
    return urlparse(url or "").hostname or ""
