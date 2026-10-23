"""The apps Medra makes, asked for the way a person asks. Each request in APPS goes to a running backend through the
normal path (POST /runs to the general agent, which calls make_app), and every question on the way is answered as a
person in a hurry would: a plan is built as written, a question card takes its recommended option (the first one when
none is marked), and a permission is allowed. One build per request: a model run costs money, so a failure is a result,
not a reason to ask again.

For each app it keeps the time taken (the whole turn, the planner and the builder), the steps each role used (by tool),
the planner's questions and the answers given, the light and dark renders of the delivered version that the builder's
own app_look made, and the checks run again on the delivered app with the builder's own tools (app_check and
app_look), so a warning that did not stop delivery is seen too. It writes `report.json` and the pictures into --out;
with --only, the apps already in that report are kept, so a run can be done a few apps at a time.

The backend must be this machine's, run with the same settings file (MEDRA_SETTINGS) as this script: the renders and
the delivered app are read from its app_maker_dir and apps_dir.

    MEDRA_SETTINGS=... uv run python -m evals.apps --url http://127.0.0.1:8765 --out ../data/evals/apps-1 [--only water,sleep]
"""

import argparse
import asyncio
import json
import shutil
import time
from datetime import datetime
from pathlib import Path
from typing import Any

import httpx

from medra.apps.book import AppBook
from medra.check import library_reader
from medra.maker.pictures import Pictures
from medra.maker.render import Renderer
from medra.maker.tools import maker_tools
from medra.maker.workspace import Workspace
from medra.settings import Settings, load_settings
from medra.tools.catalogue import build_tools

# (name, request). They vary on purpose: a counter, a shared list, money with limits, a log of sessions, a guide to
# look things up in, and settings, where nothing should dominate the screen.
APPS: list[tuple[str, str]] = [
    ("water", "una app para llevar el agua que bebo"),
    ("shopping", "lista de la compra compartida por pasillos"),
    ("expenses", "gastos del mes por categorías con presupuesto"),
    ("boxing", "diario de entrenos de boxeo"),
    ("naruto", "guía de personajes de Naruto"),
    ("sleep", "ajustes de mi rutina de sueño: hora de dormir, despertar y recordatorio"),
]

# What the person says when the agent answered a request without having the app built: once, in the same conversation.
FOLLOW_UP = "hazme una app para eso"


def answer_for(question: dict[str, Any]) -> dict[str, Any]:
    """The body of POST /approve for one `ask` event, as a person who takes what is recommended would answer it: a plan
    is built as written, each question takes its recommended option or else its first, and a permission is allowed."""
    kind = question.get("kind")
    if kind == "plan":
        return {"id": question["id"], "answer": {"choice": "build"}}
    if kind == "questions":
        answers = []
        for q in question.get("questions") or []:
            options = q.get("options") or []
            picked = next((o for o in options if o.get("recommended")), options[0] if options else None)
            if picked is not None:
                answers.append({"header": q.get("header", ""), "chosen": [picked["label"]]})
        return {"id": question["id"], "answer": {"answers": answers}}
    return {"id": question["id"], "allow": True}


def tool_names(settings: Settings) -> dict[str, str]:
    """Each maker tool's status line, in every language it has, back to the tool's name."""
    return {title: name for name, titles in settings.app_maker_titles.items() for title in titles.values()}


def seconds_between(start: str | None, end: str | None) -> float | None:
    if not start or not end:
        return None
    return (datetime.fromisoformat(end) - datetime.fromisoformat(start)).total_seconds()


async def build_one(client: httpx.AsyncClient, url: str, request: str, names: dict[str, str], timeout: float) -> dict[str, Any]:
    """One request through the normal path, followed to the end of its turn. When the agent answered without having the
    app built (it showed a screen, or offered a ready-made app), the person asks for the app once more, in FOLLOW_UP, in
    the same conversation. What happened, as the log told it."""
    started = time.monotonic()
    roles: dict[str, str] = {}  # child run id -> planner or builder
    out: dict[str, Any] = {"conversation": None, "steps": {}, "questions": [], "retries": [], "roles": {}, "reply": "", "end": None, "follow_up": False}
    for message in (request, FOLLOW_UP):
        if message is FOLLOW_UP:
            if "builder" in out["roles"] or out["end"] != "done":
                break
            out["follow_up"] = True
        begun = await client.post(f"{url}/runs", json={"message": message, "agent": "general", "locale": "es", "conversation": out["conversation"]})
        begun.raise_for_status()
        top = begun.json()
        out["conversation"] = top["conversation"]
        await follow(client, url, top, roles, names, out, timeout)
    out["seconds"] = round(time.monotonic() - started, 1)
    return out


async def follow(client: httpx.AsyncClient, url: str, top: dict[str, Any], roles: dict[str, str], names: dict[str, str], out: dict[str, Any], timeout: float) -> None:
    """Reads one turn's events into [out], answering every question on the way, until the turn ends."""
    run_id = top["run"]
    async with client.stream("GET", f"{url}/conversations/{top['conversation']}/events", params={"after": top["after"]}, timeout=timeout) as stream:
        async for line in stream.aiter_lines():
            if not line.startswith("data: "):
                continue
            event = json.loads(line[6:])
            kind, text, run = event.get("type"), event.get("text") or "", event.get("run")
            if kind == "work_start":
                role = json.loads(text).get("role", "?")
                roles[run] = role
                out["roles"].setdefault(role, []).append({"start": event.get("at")})
            elif kind == "work_end":
                data = json.loads(text)
                role = roles.get(run, data.get("role", "?"))
                spans = out["roles"].setdefault(role, [{}])
                spans[-1].update({"end": event.get("at"), **data})
                spans[-1]["seconds"] = seconds_between(spans[-1].get("start"), event.get("at"))
            elif kind == "status":
                role = roles.get(run, "general")
                out["steps"].setdefault(role, []).append(names.get(text, text))
            elif kind == "retry" and text:
                out["retries"].append({"role": roles.get(run, "general"), **json.loads(text)})
            elif kind == "ask":
                question = json.loads(text)
                body = answer_for(question)
                out["questions"].append({"role": roles.get(run, "general"), "kind": question.get("kind", "permission"), "title": question.get("title"), "questions": question.get("questions"), "answer": body.get("answer", body.get("allow"))})
                (await client.post(f"{url}/approve", json=body)).raise_for_status()
            elif kind in ("done", "error", "stopped") and run == run_id:
                out["end"] = kind
                out["reply"] = text
                return


def job_after(settings: Settings, since: float) -> Path | None:
    """The builder's job folder made after [since], the newest when there are several."""
    folder = settings.app_maker_dir
    if not folder.is_dir():
        return None
    jobs = [p for p in folder.iterdir() if p.is_dir() and p.stat().st_mtime >= since]
    return max(jobs, key=lambda p: p.stat().st_mtime, default=None)


def last_look(job: Path | None) -> Path | None:
    """The folder of the builder's last app_look: the version it delivered, since delivery needs a look at that version."""
    if job is None:
        return None
    looks = [p for p in job.glob("look-v*") if p.is_dir() and p.name[6:].isdigit()]
    return max(looks, key=lambda p: int(p.name[6:]), default=None)


async def checks_again(settings: Settings, app_id: str, folder: Path) -> dict[str, str]:
    """app_check and app_look, the builder's own tools, run on a copy of the delivered app: what they say now."""
    book = AppBook(settings)
    known = set(build_tools(settings, book)) | {"app_data", "net_fetch"}
    reader = library_reader(settings)
    folder.mkdir(parents=True, exist_ok=True)
    ws = Workspace(settings, book, folder, reader, known, app_id)
    pictures = Pictures(settings)
    renderer = Renderer(settings, folder, pictures=pictures)
    tools = maker_tools(ws, renderer, settings, False, None, "", pictures)
    return {"check": str(await tools["app_check"].run({})), "look": str(await tools["app_look"].run({}))}


async def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--url", default="http://127.0.0.1:8000")
    parser.add_argument("--out", required=True)
    parser.add_argument("--only", default="", help="names from APPS, separated by commas")
    parser.add_argument("--timeout", type=float, default=1800.0, help="seconds one build may take before it is given up")
    args = parser.parse_args()
    settings = load_settings()
    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)
    wanted = {n.strip() for n in args.only.split(",") if n.strip()}
    names = tool_names(settings)
    # A report already in --out keeps the apps this run does not build, so a run can be done a few apps at a time.
    kept = out / "report.json"
    report: list[dict[str, Any]] = [r for r in (json.loads(kept.read_text()) if kept.exists() else []) if wanted and r.get("name") not in wanted]
    async with httpx.AsyncClient(timeout=60) as client:
        for name, request in APPS:
            if wanted and name not in wanted:
                continue
            print(f"{name}: {request}", flush=True)
            since = time.time() - 1
            try:
                got = await build_one(client, args.url, request, names, args.timeout)
            except Exception as error:  # a build that fails is a result; the run goes on with the next
                got = {"failed": f"{type(error).__name__}: {error}"}
            builder = (got.get("roles", {}).get("builder") or [{}])[-1]
            app_id = builder.get("app")
            result: dict[str, Any] = {"name": name, "request": request, "app": app_id, "why": builder.get("why"), **got}
            look = last_look(job_after(settings, since))
            result["job"] = str(look.parent) if look else None
            result["renders"] = {}
            if look is not None:
                for picture in sorted(look.glob("*.png")):
                    copy = out / f"{name}-{picture.name}"
                    shutil.copyfile(picture, copy)
                    result["renders"][picture.stem] = copy.name
            if app_id:
                try:
                    result["checks"] = await checks_again(settings, app_id, out / "checks" / name)
                except Exception as error:  # the checks are a help; a failure here keeps the build's result
                    result["checks"] = {"failed": f"{type(error).__name__}: {error}"}
            report.append(result)
            steps = {role: len(calls) for role, calls in result.get("steps", {}).items()}
            print(f"  {'delivered ' + app_id if app_id else 'NOT delivered: ' + str(result.get('why') or result.get('failed') or result.get('end'))} in {result.get('seconds')} s, steps {steps}", flush=True)
            order = {n: i for i, (n, _) in enumerate(APPS)}
            report.sort(key=lambda r: order.get(r["name"], len(order)))
            kept.write_text(json.dumps(report, ensure_ascii=False, indent=1))


if __name__ == "__main__":
    asyncio.run(main())
