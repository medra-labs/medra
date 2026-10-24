"""Prints what `tailscale serve status` (read on stdin) says for each port given, one block per port, in that order.

deploy.sh runs it before and after it touches Tailscale serve and compares the two, so a deploy that changed another
service's address (443 is Vaultwarden, 8443 Armario) stops before it hands out the app. Exit 3 when a port is missing.
"""

import sys
from urllib.parse import urlsplit


def blocks(text: str) -> dict[int, str]:
    found: dict[int, list[str]] = {}
    current: list[str] | None = None
    for line in text.splitlines():
        head = line.split(" ", 1)[0]
        if "://" in head and not line.startswith((" ", "|", "\t")):
            parts = urlsplit(head)
            port = parts.port or {"https": 443, "http": 80}.get(parts.scheme, 0)
            current = found.setdefault(port, [])
            current.append(line.rstrip())
        elif not line.strip():
            current = None
        elif current is not None:
            current.append(line.rstrip())
    return {port: "\n".join(lines) for port, lines in found.items()}


def main() -> int:
    wanted = [int(port) for port in sys.argv[1:]]
    found = blocks(sys.stdin.read())
    missing = [port for port in wanted if port not in found]
    for port in wanted:
        print(f"[{port}]\n{found.get(port, '(not served)')}")
    if missing:
        print(f"Not served: {', '.join(map(str, missing))}", file=sys.stderr)
        return 3
    return 0


if __name__ == "__main__":
    sys.exit(main())
