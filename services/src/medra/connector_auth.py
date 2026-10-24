"""Signing in to a remote connector, on the server, as the MCP authorization spec asks (revision 2026-07-28).

The official `mcp` SDK does the protocol: discovery of the resource and its authorization server, the issuer check
(`iss`, RFC 9207 and SEP-2468), PKCE with S256, the `resource` indicator, refresh, step-up, and the order of client
identity after the person's own client: a Client ID Metadata Document when the service takes one, then dynamic
registration. What lives here is what a server that keeps sign-ins for one person adds to it:

- `Vault`: the sign-ins, encrypted at rest with a key from the server's environment (`connector_key_env`), the clients
  kept by the issuer that registered them and the tokens by connector. A token never leaves the server: not to the
  phone, the model or a log (connectors.py scrubs them from every error).
- `Guard`: every request the sign-in makes, besides those to the connector's own address, goes only to https addresses
  on the internet, so a service cannot point the server at the router or Home Assistant (SSRF).
  `connector_allow_private` lifts it for a server that signs in to something on its own network.
- `ServerOAuth`: the SDK's provider, with the expiry kept across restarts and a refresh token that failed forgotten.
"""

import asyncio
import base64
import hashlib
import ipaddress
import json
import logging
import socket
import time
from pathlib import Path
from typing import Any
from urllib.parse import urlparse

import httpx2
from cryptography.fernet import Fernet, InvalidToken
from mcp.client.auth import OAuthClientProvider, oauth2
from mcp.shared.auth import OAuthClientInformationFull, OAuthToken

from medra.settings import Connector, OAuthClient, Settings, secret

log = logging.getLogger("medra")

CALLBACK = "/connectors/oauth/callback"
CLIENT_DOCUMENT = "/connectors/oauth/client.json"


class SignInNeeded(Exception):
    """The service wants the person to sign in. The message, when there is one, says why in a few words."""


class NotAllowed(Exception):
    """An address the sign-in was told to follow that the server will not reach. The message names the host and why."""


class _Expected(logging.Filter):
    """The SDK logs every interrupted flow with its traceback; a sign-in that waits for the person is not an error."""

    def filter(self, record: logging.LogRecord) -> bool:
        error = record.exc_info[1] if record.exc_info else None
        return not isinstance(error, SignInNeeded)


logging.getLogger("mcp.client.auth.oauth2").addFilter(_Expected())


def _validate_issuer(oauth_metadata: Any, expected_issuer: str) -> None:
    """The SDK's issuer check, with the SDK's own rule that a root issuer with and without its trailing slash names the
    same server, on every path. Google's resource metadata names `https://accounts.google.com/`, its authorization
    metadata `https://accounts.google.com`, and the SDK only allowed that on the legacy path, so Calendar never signed in."""
    if not oauth2.issuers_match(str(oauth_metadata.issuer), expected_issuer):
        _sdk_validate_issuer(oauth_metadata, expected_issuer)


_sdk_validate_issuer = oauth2.validate_metadata_issuer
oauth2.validate_metadata_issuer = _validate_issuer


def origin(url: str) -> str:
    parsed = urlparse(url)
    return f"{parsed.scheme}://{parsed.netloc}".lower()


def callback_url(settings: Settings) -> str | None:
    """Where a service sends the person back after they sign in: the server's own HTTPS address. None without one."""
    base = (settings.public_url or "").rstrip("/")
    return base + CALLBACK if base.startswith("https://") else None


def client_document_url(settings: Settings) -> str | None:
    """The address of this server's Client ID Metadata Document, when it offers one."""
    base = (settings.public_url or "").rstrip("/")
    return base + CLIENT_DOCUMENT if settings.connector_client_metadata and base.startswith("https://") else None


def client_document(settings: Settings) -> dict[str, Any] | None:
    """This server as an OAuth client, for a service that takes a Client ID Metadata Document: its address is its id."""
    url, back = client_document_url(settings), callback_url(settings)
    if url is None or back is None:
        return None
    return {
        "client_id": url,
        "client_name": settings.connector_client_name,
        "redirect_uris": [back],
        "grant_types": ["authorization_code", "refresh_token"],
        "response_types": ["code"],
        "token_endpoint_auth_method": "none",
        "application_type": "web",
    }


OWN, DOCUMENT, REGISTERED = "own", "document", "registered"
# What a service answers when it will not take this client: the document it could not fetch, or a client it does not know.
CLIENT_REFUSED = frozenset({"invalid_client", "unauthorized_client"})


def choose_identity(own: bool, document: bool, worked: str | None, document_failed: bool, document_pending: bool, callback_error: str | None = None) -> str:
    """The one rule for how this server presents itself to a service at sign-in, as the 2026-07-28 spec orders it: the
    person's own client when there is one; otherwise this server's Client ID Metadata Document when it offers one;
    otherwise, and from then on, dynamic registration. The document is left for registration, with nothing for the person
    to decide, once it failed: the service sent the browser back with invalid_client or unauthorized_client
    ([callback_error], or [document_failed] kept from before), rejected the client at the token exchange
    ([document_failed]), or a sign-in with it never came back and the person starts again ([document_pending]): a service
    that cannot fetch the document (a server only reachable inside Tailscale) shows its own error page and never
    redirects. Once registration worked ([worked]), it stays."""
    if own:
        return OWN
    if not document or worked == REGISTERED:
        return REGISTERED
    if document_failed or document_pending or callback_error in CLIENT_REFUSED:
        return REGISTERED
    return DOCUMENT


def browser_url_allowed(url: str, settings: Settings) -> bool:
    """Whether the phone may be sent to open [url] to sign in: https, or plain http only when private addresses are allowed."""
    scheme = urlparse(url).scheme
    return scheme == "https" or (scheme == "http" and settings.connector_allow_private)


async def check_address(url: str, home: str, allow_private: bool) -> None:
    """Refuses (NotAllowed) a request the sign-in makes outside the connector's own address [home] unless it is https and
    every address its host resolves to is on the internet. Loopback, private and link-local ranges (169.254.0.0/16, the
    cloud metadata address) count as not."""
    if origin(url) == home:
        return
    parsed = urlparse(url)
    host = parsed.hostname or ""
    if parsed.scheme != "https" and not (parsed.scheme == "http" and allow_private):
        raise NotAllowed(f"{host or url} is not https")
    if allow_private:
        return
    try:
        addresses = [ipaddress.ip_address(host)]
    except ValueError:
        try:
            found = await asyncio.get_running_loop().getaddrinfo(host, parsed.port or 443, type=socket.SOCK_STREAM)
        except OSError as error:
            raise NotAllowed(f"{host} does not resolve") from error
        addresses = [ipaddress.ip_address(item[4][0]) for item in found]
    for address in addresses:
        if not address.is_global:
            raise NotAllowed(f"{host} is on a private network")


class Guard(httpx2.AsyncBaseTransport):
    """A transport that checks every request with check_address before it goes out."""

    def __init__(self, home: str, allow_private: bool, inner: httpx2.AsyncBaseTransport | None = None):
        self.home, self.allow_private = home, allow_private
        self.inner = inner or httpx2.AsyncHTTPTransport()

    async def handle_async_request(self, request: httpx2.Request) -> httpx2.Response:
        await check_address(str(request.url), self.home, self.allow_private)
        return await self.inner.handle_async_request(request)

    async def aclose(self) -> None:
        await self.inner.aclose()


def cipher(settings: Settings) -> Fernet | None:
    """The key that encrypts the sign-ins, from any text in connector_key_env (a long random one). None when it is not set."""
    value = secret(settings.connector_key_env)
    if not value:
        return None
    return Fernet(base64.urlsafe_b64encode(hashlib.sha256(value.encode()).digest()))


class Vault:
    """The sign-ins on disk, in one encrypted file: `clients` by issuer, and by connector its issuer, tokens, when the
    access token expires and where the service takes a revocation. Read and written whole; it is small."""

    def __init__(self, settings: Settings):
        self.settings = settings
        self.file: Path = settings.connectors_dir / "sign-ins.enc"

    def _read(self) -> dict[str, Any]:
        key = cipher(self.settings)
        if key is None or not self.file.exists():
            return {"clients": {}, "connectors": {}}
        try:
            data = json.loads(key.decrypt(self.file.read_bytes()))
        except (InvalidToken, ValueError):
            # A key that changed cannot read what the old one wrote: everything signs in again.
            log.warning("the connectors' sign-ins could not be read with the key in %s; they need signing in again", self.settings.connector_key_env)
            return {"clients": {}, "connectors": {}}
        return data if isinstance(data, dict) else {"clients": {}, "connectors": {}}

    def _write(self, data: dict[str, Any]) -> None:
        key = cipher(self.settings)
        if key is None:
            raise SignInNeeded(f"{self.settings.connector_key_env} is not set on the server")
        self.file.parent.mkdir(parents=True, exist_ok=True)
        tmp = self.file.with_suffix(".tmp")
        tmp.write_bytes(key.encrypt(json.dumps(data).encode()))
        tmp.chmod(0o600)
        tmp.replace(self.file)

    def record(self, name: str) -> dict[str, Any]:
        return dict(self._read()["connectors"].get(name) or {})

    def update(self, name: str, **values: Any) -> None:
        data = self._read()
        data.setdefault("connectors", {}).setdefault(name, {}).update(values)
        self._write(data)

    def client(self, issuer: str | None) -> dict[str, Any] | None:
        return self._read().get("clients", {}).get(issuer) if issuer else None

    def keep_client(self, issuer: str, client: dict[str, Any]) -> None:
        data = self._read()
        data.setdefault("clients", {})[issuer] = client
        self._write(data)

    def forget(self, name: str) -> None:
        data = self._read()
        if data.get("connectors", {}).pop(name, None) is not None:
            self._write(data)

    def host_headers(self, ref: str) -> dict[str, str]:
        """The headers a network connection adds to its requests (net_rule.py), by its reference. Empty when there are none."""
        return dict(self._read().get("hosts", {}).get(ref) or {})

    def keep_host_headers(self, ref: str, headers: dict[str, str]) -> None:
        data = self._read()
        data.setdefault("hosts", {})[ref] = dict(headers)
        self._write(data)

    def forget_host_headers(self, ref: str) -> None:
        data = self._read()
        if data.get("hosts", {}).pop(ref, None) is not None:
            self._write(data)


class Storage:
    """One connector's sign-in, as the SDK's TokenStorage reads and writes it. The person's own client, when configured,
    is always the client and is never stored; a registered one is kept under the issuer it is bound to (SEP-2352)."""

    def __init__(self, vault: Vault, name: str, own: OAuthClientInformationFull | None, seen: list[str], document_url: str | None = None, identity: str = REGISTERED):
        self.vault, self.name, self.own = vault, name, own
        # Every token this storage handles is added here, so connectors.py can scrub it from any error.
        self.seen = seen
        # This server's document address, and the identity choose_identity picked for this sign-in.
        self.document_url, self.identity = document_url, identity

    def is_document(self, client: OAuthClientInformationFull | None) -> bool:
        return client is not None and self.document_url is not None and client.client_id == self.document_url

    def identity_of(self, client: OAuthClientInformationFull | None) -> str:
        """Which identity [client] is: the person's own, this server's document, or a registration."""
        if self.own is not None:
            return OWN
        return DOCUMENT if self.is_document(client) else REGISTERED

    def outcome(self) -> dict[str, Any]:
        """What the identities did before, for choose_identity: which one worked, whether the document was refused, and
        whether a sign-in with the document started and never came back."""
        record = self.vault.record(self.name)
        return {"worked": record.get("identity"), "document_failed": bool(record.get("document_failed")), "document_pending": record.get("attempt") == DOCUMENT}

    def attempt(self, client: OAuthClientInformationFull | None) -> None:
        """A sign-in goes to the browser with [client]: kept, so one that never comes back is known the next time."""
        self.vault.update(self.name, attempt=self.identity_of(client))

    def document_refused(self) -> None:
        self.vault.update(self.name, document_failed=True, attempt=None)

    def signed_in_with(self, client: OAuthClientInformationFull | None) -> None:
        self.vault.update(self.name, identity=self.identity_of(client), attempt=None)

    async def get_tokens(self) -> OAuthToken | None:
        raw = self.vault.record(self.name).get("tokens")
        if not raw:
            return None
        token = OAuthToken.model_validate(raw)
        self.seen += [t for t in (token.access_token, token.refresh_token) if t]
        return token

    async def set_tokens(self, tokens: OAuthToken) -> None:
        self.seen += [t for t in (tokens.access_token, tokens.refresh_token) if t]
        expires = time.time() + tokens.expires_in if tokens.expires_in else None
        self.vault.update(self.name, tokens=tokens.model_dump(mode="json"), expires_at=expires)

    async def get_client_info(self) -> OAuthClientInformationFull | None:
        if self.own is not None:
            return self.own
        record = self.vault.record(self.name)
        raw = self.vault.client(record.get("client_key"))
        client = OAuthClientInformationFull.model_validate(raw) if raw else None
        # A sign-in that left the document for registration must not present the document again.
        if self.identity == REGISTERED and self.is_document(client):
            return None
        return client

    async def set_client_info(self, client_info: OAuthClientInformationFull) -> None:
        if self.own is not None:
            return
        key = client_info.issuer or f"connector:{self.name}"
        self.vault.keep_client(key, client_info.model_dump(mode="json", exclude_none=True))
        self.vault.update(self.name, client_key=key)

    def expires_at(self) -> float | None:
        return self.vault.record(self.name).get("expires_at")

    def expire(self) -> None:
        """Counts the access token as expired, so the next request refreshes it first (after a 401 mid-session)."""
        if self.vault.record(self.name).get("tokens"):
            self.vault.update(self.name, expires_at=1.0)

    def can_refresh(self) -> bool:
        return bool((self.vault.record(self.name).get("tokens") or {}).get("refresh_token"))

    def drop_tokens(self) -> None:
        if self.vault.record(self.name).get("tokens"):
            self.vault.update(self.name, tokens=None, expires_at=None)

    def signed_in(self) -> bool:
        return bool(self.vault.record(self.name).get("tokens"))


class ServerOAuth(OAuthClientProvider):
    """The SDK's OAuth provider as the server uses it. Three additions: the expiry of a stored token is known after a
    restart (so it is refreshed before it is used, not after a 401), a refresh that fails forgets the refresh token (so
    the next try asks the person instead of looping), and where the service takes a revocation is kept for sign-out."""

    storage: Storage

    def __init__(self, server_url: str, storage: Storage, **kwargs: Any):
        super().__init__(server_url, storage=storage, **kwargs)
        self.storage = storage

    async def _initialize(self) -> None:
        await super()._initialize()
        expires = self.storage.expires_at()
        if self.context.current_tokens is not None and expires is not None:
            self.context.token_expiry_time = expires

    async def _handle_refresh_response(self, response: httpx2.Response) -> bool:
        ok = await super()._handle_refresh_response(response)
        if not ok:
            self.storage.drop_tokens()
        return ok

    async def _handle_token_response(self, response: httpx2.Response) -> None:
        if response.status_code not in (200, 201):
            # A service that will not take the document at the token exchange: the next sign-in registers instead.
            try:
                error = json.loads(await response.aread()).get("error")
            except (ValueError, AttributeError):
                error = None
            if error in CLIENT_REFUSED and self.storage.is_document(self.context.client_info):
                self.storage.document_refused()
        await super()._handle_token_response(response)
        self.storage.signed_in_with(self.context.client_info)
        metadata = self.context.oauth_metadata
        if metadata is not None:
            self.storage.vault.update(
                self.storage.name,
                issuer=str(metadata.issuer),
                revocation=str(metadata.revocation_endpoint) if metadata.revocation_endpoint else None,
            )


def own_client(settings: Settings, config: Connector, redirect: str | None, values: dict[str, str] | None = None) -> tuple[OAuthClientInformationFull | None, list[str]]:
    """The person's own OAuth client for [config]: the one they gave from the phone ([values], kept in the vault), else
    the one in medra.toml (by its name, then its catalog entry), with its secret filled in, and the secret to scrub. None
    when there is none."""
    from medra.connectors import fill  # the one place a ${NAME} becomes its value

    given = values or {}
    if given.get("client_id"):
        secret_value = given.get("client_secret") or None
        used = [secret_value] if secret_value else []
        return (
            OAuthClientInformationFull(
                client_id=given["client_id"],
                client_secret=secret_value,
                redirect_uris=[redirect] if redirect else None,
                token_endpoint_auth_method="client_secret_post" if secret_value else "none",
                scope=" ".join(config.scopes) or None,
            ),
            used,
        )
    chosen: OAuthClient | None = settings.connector_oauth_clients.get(config.name) or (settings.connector_oauth_clients.get(config.catalog) if config.catalog else None)
    if chosen is None:
        return None, []
    secret_value, used = fill(chosen.client_secret) if chosen.client_secret else (None, [])
    return (
        OAuthClientInformationFull(
            client_id=chosen.client_id,
            client_secret=secret_value,
            redirect_uris=[redirect] if redirect else None,
            token_endpoint_auth_method="client_secret_post" if secret_value else "none",
            scope=" ".join(config.scopes) or None,
        ),
        used,
    )


async def revoke(settings: Settings, vault: Vault, config: Connector, own: OAuthClientInformationFull | None) -> bool:
    """Tells the service to forget this server's tokens (RFC 7009), when it said where. Best effort: the tokens are
    forgotten here whatever it answers. True when the service took it."""
    record = vault.record(config.name)
    endpoint, tokens = record.get("revocation"), record.get("tokens") or {}
    if not endpoint or not tokens:
        return False
    client = own or (OAuthClientInformationFull.model_validate(raw) if (raw := vault.client(record.get("client_key"))) else None)
    guard = Guard(origin(config.url or ""), settings.connector_allow_private)
    ok = False
    async with httpx2.AsyncClient(transport=guard, timeout=settings.connector_call_timeout_seconds) as http:
        for kind in ("refresh_token", "access_token"):
            token = tokens.get(kind)
            if not token:
                continue
            data = {"token": token, "token_type_hint": kind}
            if client is not None:
                data["client_id"] = client.client_id
                if client.client_secret and client.token_endpoint_auth_method == "client_secret_post":
                    data["client_secret"] = client.client_secret
            try:
                response = await http.post(endpoint, data=data)
                ok = ok or response.status_code == 200
            except (httpx2.HTTPError, NotAllowed) as error:
                log.warning("connector %s: revoking at the service failed: %s", config.name, type(error).__name__)
    return ok
