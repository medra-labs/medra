"""The issuer check the connectors' sign-in goes through (`medra.connector_auth`): a root issuer with and without its
trailing slash names the same server on every path, as Google's Calendar MCP advertises it; anything else is refused."""

from types import SimpleNamespace

import pytest
from mcp.client.auth import oauth2
from mcp.client.auth.exceptions import OAuthFlowError

import medra.connector_auth  # noqa: F401  (installs the check)


@pytest.mark.parametrize(
    ("metadata", "expected", "ok"),
    [
        ("https://accounts.google.com", "https://accounts.google.com/", True),
        ("https://accounts.google.com/", "https://accounts.google.com", True),
        ("https://accounts.google.com", "https://accounts.google.com", True),
        ("https://auth.example/tenant", "https://auth.example/tenant/", False),
        ("https://evil.example", "https://accounts.google.com/", False),
        ("http://accounts.google.com", "https://accounts.google.com/", False),
    ],
)
def test_issuer(metadata: str, expected: str, ok: bool) -> None:
    check = lambda: oauth2.validate_metadata_issuer(SimpleNamespace(issuer=metadata), expected)
    if ok:
        check()
    else:
        with pytest.raises(OAuthFlowError):
            check()
