"""Brings an alarm from a seed into a person's Medra (services/alarms/*.template.json): the template is filled with a values
file the person keeps outside the repo, and sent to their server through its API with their device token, so the server
checks and reads back each change as the phone's would.

    python -m medra.alarm_seed services/alarms/despertar.template.json values.json --server https://medra.example --token-env MEDRA_TOKEN [--dry-run]

It replaces the alarm the old Despertador was carried over as (the one with `legacy`), keeping its id and history; with
none, it makes a new alarm. It sets the settings the template names, and gives the Despertador's agent its routine
"Decidir las alarmas" when it has no routine listening to `alarm_plan_due`. Nothing is sent with --dry-run: it prints what
would be.
"""

import argparse
import json
import os
import sys
from pathlib import Path
from typing import Any

import httpx

from medra.wake.templates import slotted

AGENT_FILE = Path(__file__).resolve().parents[2] / "agents" / "alarm-clock.json"


def filled(template: dict[str, Any], values: dict[str, Any]) -> tuple[dict[str, Any], dict[str, Any]]:
    """The template's alarm and settings with [values]; ValueError naming any slot left without one."""
    missing: set[str] = set()
    alarm = slotted(template["alarm"], values, missing)
    settings = slotted(template.get("settings") or {}, values, missing)
    if missing:
        raise ValueError(f"no value for: {', '.join(sorted(missing))}")
    return alarm, settings


def plan(client: httpx.Client, alarm: dict[str, Any], settings: dict[str, Any], agent: str) -> list[tuple[str, str, Any]]:
    """The calls that bring the seed in, from what the server has now."""
    calls: list[tuple[str, str, Any]] = [("POST", f"/settings/{name}", {"value": value}) for name, value in settings.items()]
    found = client.get("/alarms")
    found.raise_for_status()
    legacy = next((a for a in found.json()["alarms"] if a.get("legacy")), None)
    calls.append(("PUT", f"/alarms/{legacy['id']}", alarm) if legacy else ("POST", "/alarms", alarm))
    routines = client.get(f"/agents/{agent}/routines")
    listens = routines.status_code == 200 and any(
        any((e or {}).get("kind") == "alarm_plan_due" for e in (r.get("events") or [])) for r in (routines.json() if isinstance(routines.json(), list) else routines.json().get("routines", []))
    )
    if not listens:
        routine = json.loads(AGENT_FILE.read_text())["routines"][0]
        calls.append(("POST", f"/agents/{agent}/routines", routine))
    return calls


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Bring an alarm from a seed into a Medra server.")
    parser.add_argument("template", type=Path)
    parser.add_argument("values", type=Path)
    parser.add_argument("--server", required=True)
    parser.add_argument("--token-env", default="MEDRA_TOKEN")
    parser.add_argument("--agent", default="alarm-clock")
    parser.add_argument("--dry-run", action="store_true")
    args = parser.parse_args(argv)
    token = os.environ.get(args.token_env)
    if not token:
        print(f"set {args.token_env} to this server's device token", file=sys.stderr)
        return 2
    alarm, settings = filled(json.loads(args.template.read_text()), json.loads(args.values.read_text()))
    with httpx.Client(base_url=args.server.rstrip("/"), headers={"Authorization": f"Bearer {token}"}, timeout=30) as client:
        calls = plan(client, alarm, settings, args.agent)
        for method, path, body in calls:
            if args.dry_run:
                print(method, path, json.dumps(body, ensure_ascii=False))
                continue
            reply = client.request(method, path, json=body)
            print(method, path, reply.status_code)
            if reply.status_code >= 300:
                print(reply.text, file=sys.stderr)
                return 1
        if not args.dry_run:
            shown = client.get("/alarms").json()["alarms"]
            mine = next((a for a in shown if a["name"] == alarm["name"]), None)
            if mine is None or mine["mode"] != alarm["mode"] or mine["norms"] != alarm["norms"]:
                print("the alarm does not read back as sent", file=sys.stderr)
                return 1
            print(f"{mine['name']}: {mine['mode']}, next {json.dumps(mine.get('next'), ensure_ascii=False)}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
