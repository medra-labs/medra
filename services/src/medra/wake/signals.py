"""Where the server says that something happened (a note written, an app entry, a conversation ended, a live app
refreshed). The tools and the app book only know this small hub; the waker listens to it once it exists, so they need
not know about routines."""

from collections.abc import Callable
from typing import Any


class Signals:
    def __init__(self) -> None:
        self.listener: Callable[..., Any] | None = None

    def emit(self, kind: str, **detail: Any) -> None:
        if self.listener is not None:
            self.listener(kind, **detail)
