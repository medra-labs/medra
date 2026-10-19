"""What went wrong in a call to a model provider: whether trying again can help, and a short cause safe to keep in a log.

The cause goes into the conversation's log (an `error` event's `cause`, a `retry` event's text), which the phone reads, so
it never carries a secret or the server's insides: only a provider's own message is kept, cut short, with anything shaped
like a key or a token masked and the keys this server holds masked by value too. Any other failure is named by its kind
alone, since its message can hold a path or a value; its trace stays in the server's log.
"""

import re
from collections.abc import Iterable

import httpx
import openai

# Status codes a provider answers with when the same request may work a moment later.
PASSING_STATUS = {408, 409, 429}

# Anything that looks like a key or a token: "sk-…", "Bearer …", or a long run of key-like characters.
SECRET_SHAPES = re.compile(r"(sk-[A-Za-z0-9_\-]{2,}|Bearer\s+\S+|[A-Za-z0-9_\-]{32,})")


def passing(error: BaseException) -> bool:
    """Whether the same call may work if it is made again: a broken connection, a timeout, a provider that is busy or
    failing on its side. A request the provider refused (a 400, a missing key) fails the same way again."""
    if isinstance(error, (openai.APIConnectionError, httpx.TransportError)):  # a timeout is a connection error too
        return True
    if isinstance(error, openai.APIStatusError):
        return error.status_code in PASSING_STATUS or error.status_code >= 500
    # An error the provider sends inside a stream that had started has no status: the stream broke on its side.
    return isinstance(error, openai.APIError) and getattr(error, "status_code", None) is None


def cause_of(error: BaseException, secrets: Iterable[str] = (), limit: int = 200) -> str:
    """A short line that says what failed: the kind of error, and for a provider's error its status, its code and the
    start of its message, with anything secret masked. Never the request, never a header."""
    if not isinstance(error, openai.APIError):
        return type(error).__name__
    parts = [type(error).__name__]
    status = getattr(error, "status_code", None)
    if isinstance(status, int):
        parts.append(str(status))
    body = getattr(error, "body", None)
    if isinstance(body, dict):
        inner = body.get("error") if isinstance(body.get("error"), dict) else body
        code = inner.get("code") or inner.get("type")
        if isinstance(code, str) and code:
            parts.append(f"({code})")
    message = getattr(error, "message", None) or str(error)
    for secret in secrets:
        if secret:
            message = message.replace(secret, "***")
    message = SECRET_SHAPES.sub("***", re.sub(r"\s+", " ", message)).strip()
    line = " ".join(parts)
    if message and message != type(error).__name__:
        line += ": " + message
    return line[:limit]
