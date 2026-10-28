"""The phones that may talk to this server, and the one-time codes that pair a new one.

Each person runs their own Medra server. A phone pairs with it once: the person runs `python -m medra.pair` on the
server, which prints a short code and a QR with the server's address, and the phone sends that code to `POST /pair`.
The server answers with a long-lived device token, which the phone sends as `Authorization: Bearer <token>` from then
on. Only a SHA-256 of each token and of the pending code is kept, in two JSON files, so the command and the running
server (two processes, or a container and a shell) share them without talking to each other.
"""

import hashlib
import hmac
import json
import os
import secrets
import time
from dataclasses import asdict, dataclass, field
from pathlib import Path

CODE_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
# What a token belongs to: a phone, let into the whole API, or an outside agent (a coding agent through MCP), let in only
# at the MCP endpoint and only for what its grants name (medra/mcp_server.py).
PHONE = "phone"
AGENT = "agent"


def digest(text: str) -> str:
    return hashlib.sha256(text.encode()).hexdigest()


def normalise_code(code: str) -> str:
    """A code is typed by hand: case, spaces and dashes do not matter."""
    return "".join(c for c in code.upper() if c.isalnum())


def shown_code(code: str) -> str:
    """The code in two halves, easier to read out and type: ABCD-EF23."""
    half = (len(code) + 1) // 2
    return f"{code[:half]}-{code[half:]}" if len(code) > 4 else code


@dataclass
class Device:
    id: str
    name: str
    token_sha256: str
    created: float
    last_seen: float | None = None
    kind: str = PHONE
    grants: list[str] = field(default_factory=list)

    def public(self) -> dict[str, object]:
        shown: dict[str, object] = {"id": self.id, "name": self.name, "kind": self.kind, "created": self.created, "last_seen": self.last_seen}
        if self.kind == AGENT:
            shown["grants"] = list(self.grants)
        return shown


class PairingRefused(Exception):
    """The code is wrong, used, expired or was tried too many times."""


def write_json(path: Path, value: object) -> None:
    """Written whole to a file next to it and moved over, so a reader never sees half a file. Only the owner can read it."""
    path.parent.mkdir(parents=True, exist_ok=True)
    temporary = path.with_suffix(path.suffix + ".tmp")
    temporary.write_text(json.dumps(value, indent=2))
    os.chmod(temporary, 0o600)
    temporary.replace(path)


def read_json(path: Path, default: object) -> object:
    try:
        return json.loads(path.read_text())
    except (FileNotFoundError, ValueError):
        return default


class Devices:
    def __init__(
        self,
        devices_file: Path,
        pairing_file: Path,
        code_length: int = 8,
        code_minutes: float = 10.0,
        max_attempts: int = 5,
        seen_every_seconds: float = 300.0,
        now=time.time,
    ) -> None:
        self.devices_file = devices_file
        self.pairing_file = pairing_file
        self.code_length = code_length
        self.code_minutes = code_minutes
        self.max_attempts = max_attempts
        self.seen_every_seconds = seen_every_seconds
        self.now = now

    # The devices

    def all(self) -> list[Device]:
        rows = read_json(self.devices_file, [])
        return [Device(**row) for row in rows if isinstance(row, dict)] if isinstance(rows, list) else []

    def _save(self, devices: list[Device]) -> None:
        write_json(self.devices_file, [asdict(d) for d in devices])

    def find(self, token: str) -> Device | None:
        """The device this token belongs to. Its last-seen time is written at most every `seen_every_seconds`."""
        wanted = digest(token)
        devices = self.all()
        for device in devices:
            if hmac.compare_digest(device.token_sha256, wanted):
                now = self.now()
                if device.last_seen is None or now - device.last_seen >= self.seen_every_seconds:
                    device.last_seen = now
                    self._save(devices)
                return device
        return None

    def revoke(self, device_id: str) -> bool:
        devices = self.all()
        kept = [d for d in devices if d.id != device_id]
        if len(kept) == len(devices):
            return False
        self._save(kept)
        return True

    # Pairing

    def new_code(self) -> str:
        """A fresh one-time code. It replaces any code that was waiting."""
        code = "".join(secrets.choice(CODE_ALPHABET) for _ in range(self.code_length))
        write_json(self.pairing_file, {"code_sha256": digest(code), "expires": self.now() + self.code_minutes * 60, "attempts": 0})
        return code

    def pair(self, code: str, device_name: str) -> tuple[Device, str]:
        """Trades the code for a device and its token. The code works once; a wrong one counts against it."""
        pending = read_json(self.pairing_file, None)
        if not isinstance(pending, dict) or self.now() > float(pending.get("expires", 0)):
            raise PairingRefused("there is no pairing code waiting, or it expired")
        if not hmac.compare_digest(str(pending.get("code_sha256", "")), digest(normalise_code(code))):
            pending["attempts"] = int(pending.get("attempts", 0)) + 1
            if pending["attempts"] >= self.max_attempts:
                self.pairing_file.unlink(missing_ok=True)
            else:
                write_json(self.pairing_file, pending)
            raise PairingRefused("the code is not right")
        self.pairing_file.unlink(missing_ok=True)
        token = secrets.token_urlsafe(32)
        device = Device(id=secrets.token_hex(6), name=device_name.strip()[:80] or "Phone", token_sha256=digest(token), created=self.now())
        self._save([*self.all(), device])
        return device, token

    # Outside agents

    def add_agent(self, name: str, grants: list[str]) -> tuple[Device, str]:
        """An outside agent (a coding agent through MCP) and its token, shown once. It is listed and revoked like a phone,
        but its token lets it in only at the MCP endpoint, for what [grants] name."""
        token = secrets.token_urlsafe(32)
        agent = Device(id=secrets.token_hex(6), name=name.strip()[:80] or "Agent", token_sha256=digest(token), created=self.now(), kind=AGENT, grants=list(dict.fromkeys(grants)))
        self._save([*self.all(), agent])
        return agent, token
