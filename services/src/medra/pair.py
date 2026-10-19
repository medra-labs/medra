"""Pairs a phone with this server, and lists or removes the phones already paired.

    uv run python -m medra.pair --url https://medra.example.org     a code and a QR for the phone
    uv run python -m medra.pair --list                              the paired phones
    uv run python -m medra.pair --revoke <id>                       a phone stops being let in

In a container: `docker exec -it medra python -m medra.pair --url ...`. The QR holds
`medra://pair?url=<address>&code=<code>`: the phone's camera opens Medra with both filled in, and Medra's own
"Scan" reads it too. The code works once and for `pair_code_minutes`.
"""

import argparse
import sys
from datetime import datetime
from urllib.parse import urlencode

from medra.devices import Devices, shown_code
from medra.settings import Settings, load_settings


def devices_of(settings: Settings) -> Devices:
    return Devices(
        settings.devices_file,
        settings.pairing_file,
        code_length=settings.pair_code_length,
        code_minutes=settings.pair_code_minutes,
        max_attempts=settings.pair_max_attempts,
        seen_every_seconds=settings.device_seen_every_seconds,
    )


def pair_link(url: str, code: str) -> str:
    return "medra://pair?" + urlencode({"url": url.rstrip("/"), "code": code})


def main(argv: list[str] | None = None, settings: Settings | None = None) -> int:
    parser = argparse.ArgumentParser(prog="python -m medra.pair", description="Pair a phone with this Medra server.")
    parser.add_argument("--url", help="The address the phone reaches this server at (https://...). Defaults to the public_url setting.")
    parser.add_argument("--list", action="store_true", help="List the paired phones.")
    parser.add_argument("--revoke", metavar="ID", help="Remove a paired phone.")
    parser.add_argument("--no-qr", action="store_true", help="Print only the address and the code.")
    args = parser.parse_args(argv)
    settings = settings or load_settings()
    devices = devices_of(settings)

    if args.list:
        rows = devices.all()
        if not rows:
            print("No phone is paired yet.")
        for d in rows:
            seen = datetime.fromtimestamp(d.last_seen).strftime("%Y-%m-%d %H:%M") if d.last_seen else "never"
            print(f"{d.id}  {d.name}  paired {datetime.fromtimestamp(d.created):%Y-%m-%d}  last seen {seen}")
        return 0
    if args.revoke:
        if devices.revoke(args.revoke):
            print(f"{args.revoke} can no longer reach this server.")
            return 0
        print(f"No paired phone has the id {args.revoke}.", file=sys.stderr)
        return 1

    url = args.url or settings.public_url
    if not url:
        print("Say where the phone reaches this server: --url https://... (or set public_url in medra.toml).", file=sys.stderr)
        return 2
    code = devices.new_code()
    link = pair_link(url, code)
    if not args.no_qr:
        try:
            import segno

            segno.make(link, error="m").terminal(compact=True)
        except ImportError:
            pass
    print(f"Address: {url.rstrip('/')}")
    print(f"Code:    {shown_code(code)}   (valid for {settings.pair_code_minutes:g} minutes, once)")
    print(f"Link:    {link}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
