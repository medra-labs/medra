"""A small OAuth 2.1 authorization server for the connector tests, run inside fake_mcp.py's `oauth` mode.

It does what the MCP authorization spec asks of one, and nothing more: metadata (RFC 8414), dynamic registration
(RFC 7591), a Client ID Metadata Document when `cimd` is on, the authorization code with PKCE (S256 only), refresh,
revocation (RFC 7009) and `iss` in the redirect (RFC 9207). Every sign-in is approved at once, as if the person had said
yes in the browser. It holds no real account. `/test/stats` says what it was asked; `/test/revoke` drops every token, as a
service does when the person signs out somewhere else."""

import base64
import hashlib
import secrets
import time
from urllib.parse import urlencode

from mcp.server.auth.provider import AccessToken
from starlette.requests import Request
from starlette.responses import HTMLResponse, JSONResponse, RedirectResponse, Response


class FakeAuth:
    def __init__(self, base: str, cimd: bool = False, ttl: float = 3600.0, bad_iss: bool = False, cimd_fails: str | None = None, dcr: bool = True):
        self.base, self.cimd, self.ttl, self.bad_iss, self.dcr = base, cimd, ttl, bad_iss, dcr
        # How a service that says it takes a Client ID Metadata Document fails with one it cannot fetch: `page` shows its
        # own error page and never redirects, `refuse` sends the browser back with invalid_client, and `token` rejects the
        # client at the token exchange.
        self.cimd_fails = cimd_fails
        # A client the person made at the service themselves, as with Google or GitHub.
        self.clients: dict[str, dict] = {"own-client": {"redirect_uris": [], "secret": "own-secret"}}
        self.codes: dict[str, dict] = {}
        self.access: dict[str, dict] = {}
        self.refresh: dict[str, dict] = {}
        self.stats = {"registered": 0, "cimd": 0, "authorized": 0, "refreshed": 0, "revoked": 0, "resource": None, "client_ids": []}

    # The resource server's side: is this bearer token one we issued, and still good?

    async def verify_token(self, token: str) -> AccessToken | None:
        held = self.access.get(token)
        if held is None or held["expires"] < time.time():
            return None
        return AccessToken(token=token, client_id=held["client"], scopes=["calendar"], expires_at=int(held["expires"]))

    # The authorization server's side.

    def metadata(self) -> dict:
        data = {
            "issuer": self.base,
            "authorization_endpoint": f"{self.base}/authorize",
            "token_endpoint": f"{self.base}/token",
            "registration_endpoint": f"{self.base}/register",
            "revocation_endpoint": f"{self.base}/revoke",
            "response_types_supported": ["code"],
            "grant_types_supported": ["authorization_code", "refresh_token"],
            "code_challenge_methods_supported": ["S256"],
            "token_endpoint_auth_methods_supported": ["none", "client_secret_post"],
            "scopes_supported": ["calendar"],
            "client_id_metadata_document_supported": self.cimd,
            "authorization_response_iss_parameter_supported": True,
        }
        if not self.dcr:
            data.pop("registration_endpoint")
        return data

    def _issue(self, client: str) -> dict:
        access, refresh = "at-" + secrets.token_urlsafe(16), "rt-" + secrets.token_urlsafe(16)
        self.access[access] = {"client": client, "expires": time.time() + self.ttl}
        self.refresh[refresh] = {"client": client}
        return {"access_token": access, "token_type": "Bearer", "expires_in": int(self.ttl), "refresh_token": refresh, "scope": "calendar"}

    def routes(self, server) -> None:
        @server.custom_route("/.well-known/oauth-authorization-server", methods=["GET"])
        async def metadata(_: Request) -> Response:
            return JSONResponse(self.metadata())

        @server.custom_route("/register", methods=["POST"])
        async def register(request: Request) -> Response:
            if not self.dcr:
                return JSONResponse({"error": "not_found"}, status_code=404)
            body = await request.json()
            client = "dcr-" + secrets.token_hex(4)
            self.clients[client] = {"redirect_uris": body.get("redirect_uris", [])}
            self.stats["registered"] += 1
            return JSONResponse({**body, "client_id": client, "token_endpoint_auth_method": "none", "client_id_issued_at": int(time.time())}, status_code=201)

        @server.custom_route("/authorize", methods=["GET"])
        async def authorize(request: Request) -> Response:
            q = request.query_params
            client = q.get("client_id", "")
            if client.startswith("https://") and self.cimd:
                self.stats["cimd"] += 1
                if self.cimd_fails == "page":
                    return HTMLResponse("<p>We could not load this app's details.</p>", status_code=400)
                if self.cimd_fails == "refuse":
                    return RedirectResponse(q["redirect_uri"] + "?" + urlencode({"error": "invalid_client", "state": q.get("state", "")}), status_code=302)
            elif client not in self.clients:
                return JSONResponse({"error": "invalid_client"}, status_code=400)
            if q.get("code_challenge_method") != "S256" or not q.get("code_challenge"):
                return JSONResponse({"error": "invalid_request"}, status_code=400)
            code = "code-" + secrets.token_urlsafe(8)
            self.codes[code] = {"client": client, "challenge": q["code_challenge"], "redirect": q["redirect_uri"]}
            self.stats["authorized"] += 1
            self.stats["resource"] = q.get("resource")
            self.stats["client_ids"].append(client)
            iss = "https://evil.example" if self.bad_iss else self.base
            return RedirectResponse(q["redirect_uri"] + "?" + urlencode({"code": code, "state": q.get("state", ""), "iss": iss}), status_code=302)

        @server.custom_route("/token", methods=["POST"])
        async def token(request: Request) -> Response:
            form = await request.form()
            client = str(form.get("client_id", ""))
            known = self.clients.get(client)
            # A client this server does not know, or the person's own client with a wrong secret, is refused as RFC 6749 says.
            if client and not client.startswith("https://") and (known is None or (known.get("secret") and form.get("client_secret") and form.get("client_secret") != known["secret"])):
                return JSONResponse({"error": "invalid_client", "error_description": "The OAuth client was not found."}, status_code=401)
            if form.get("grant_type") == "authorization_code":
                held = self.codes.pop(str(form.get("code")), None)
                verifier = str(form.get("code_verifier", ""))
                challenge = base64.urlsafe_b64encode(hashlib.sha256(verifier.encode()).digest()).decode().rstrip("=")
                if held is None or held["challenge"] != challenge or held["redirect"] != form.get("redirect_uri"):
                    return JSONResponse({"error": "invalid_grant"}, status_code=400)
                if self.cimd_fails == "token" and held["client"].startswith("https://"):
                    return JSONResponse({"error": "invalid_client"}, status_code=401)
                return JSONResponse(self._issue(held["client"]))
            if form.get("grant_type") == "refresh_token":
                held = self.refresh.pop(str(form.get("refresh_token")), None)
                if held is None:
                    return JSONResponse({"error": "invalid_grant"}, status_code=400)
                self.stats["refreshed"] += 1
                return JSONResponse(self._issue(held["client"]))
            return JSONResponse({"error": "unsupported_grant_type"}, status_code=400)

        @server.custom_route("/revoke", methods=["POST"])
        async def revoke(request: Request) -> Response:
            form = await request.form()
            token = str(form.get("token", ""))
            if self.access.pop(token, None) is not None or self.refresh.pop(token, None) is not None:
                self.stats["revoked"] += 1
            return Response(status_code=200)

        @server.custom_route("/test/stats", methods=["GET"])
        async def stats(_: Request) -> Response:
            return JSONResponse({**self.stats, "live_access": len(self.access), "live_refresh": len(self.refresh)})

        @server.custom_route("/test/revoke", methods=["POST"])
        async def revoke_all(request: Request) -> Response:
            # Drops the access tokens, and the refresh tokens too unless `?keep_refresh=1`: a 401 that a refresh mends, or one that needs a new sign-in.
            self.access.clear()
            if request.query_params.get("keep_refresh") != "1":
                self.refresh.clear()
            return Response(status_code=200)
