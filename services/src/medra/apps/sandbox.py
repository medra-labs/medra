"""Checks a free-form part before it goes out: the HTML, CSS and JS a Sandbox piece carries (docs/SANDBOX.md).

The real walls are on the phone: the WebView lets a request through only to an https host the part declared and the
person allowed, the document has a strict Content-Security-Policy that lists exactly those hosts, scripts are only
inline and nothing is evaluated from text, and `window.medra` is the only bridge. This check is the first wall, and
it is what tells the model what to correct: a part that reaches an address it did not declare, loads a script or a
stylesheet from outside, evaluates code, opens a window or another frame, keeps its own storage or reaches past its
frame is refused with the reasons, as a screen with faults is.
"""

import json
import re

from medra.net_rule import declared_place, place_of_url

# Each rule is a pattern and what it means, in words the model can correct the part from.
RULES: list[tuple[re.Pattern[str], str]] = [
    (re.compile(r"\b(?:http|wss?|ftp|file|content|intent|blob|filesystem)://(?!www\.w3\.org/)|\bjavascript:", re.I), "it names an address that is not https (http:, file:, javascript:...)"),
    (re.compile(r"""(?:src|href|action|poster|srcset|data)\s*=\s*["']?\s*//""", re.I), "it names an address that starts with //"),
    # Only a literal address: a url() the script builds from a value (`"url(" + src + ")"`, `url(${src})`) shows what
    # medra.image gave or a declared host, which the phone's walls check when it loads.
    (re.compile(r"url\(\s*['\"]?\s*(?!data:|#|https://|\$\{|\+)[^)'\"\s`\\]", re.I), "a url() that is not data:, # or a declared https host"),
    (re.compile(r"@import", re.I), "it imports a stylesheet"),
    (re.compile(r"<\s*(?:iframe|frame|frameset|object|embed|applet|base|form|portal|link|meta)\b", re.I), "it has an iframe, object, embed, base, form, link or meta tag"),
    (re.compile(r"<\s*script\b[^>]*\bsrc\s*=", re.I), "a script loads a file; write the code inline"),
    (re.compile(r"\b(?:WebSocket|EventSource|RTCPeerConnection|importScripts|Worker|SharedWorker)\b\s*\("), "it opens a socket or a worker; reach a declared host with fetch or medra.fetch"),
    (re.compile(r"\beval\s*\(|\bnew\s+Function\b|\bset(?:Timeout|Interval)\s*\(\s*[\"'`]"), "it runs code from text (eval, new Function, a timer given a string)"),
    (re.compile(r"\bnavigator\s*\.\s*(?:sendBeacon|serviceWorker|geolocation|mediaDevices|clipboard)\b"), "it reaches a browser feature the sandbox does not give (beacon, location, camera, clipboard)"),
    (re.compile(r"\bimport\s*\(|^\s*import\s+[\w{*]", re.M), "it imports a module"),
    (re.compile(r"\b(?:localStorage|sessionStorage|indexedDB|document\s*\.\s*cookie|caches)\b"), "it keeps its own storage; what is kept goes to the note with medra.add"),
    (re.compile(r"\bwindow\s*\.\s*open\b|\b(?:top|parent|opener)\s*\.\s*(?:location|document|postMessage|window)\b"), "it reaches past its own frame"),
    (re.compile(r"\b(?:window\.|document\.)?location\s*(?:\.\s*(?:href|assign|replace)\b|=(?!=))"), "it navigates away"),
    (re.compile(r"\bMedraHost\b|__medraReceive"), "it calls the host directly; use window.medra"),
]


HTTPS = re.compile(r"https://(?:\[[0-9a-f:.]+\]|[a-z0-9.-]+)(?::[0-9]{1,5})?", re.I)
TOOL = re.compile(r"^[a-z][a-z0-9_]{0,63}$")
NETWORK = "network:"
APP = "app:"  # app:<id>: its parts read the data of another of the person's apps (apps/reach.py)
WRITE = ":write"  # app:<id>:write: its parts add to or change it, under a grant of its own
CAP = "cap:"  # cap:<id>: its parts use a capability of the phone (medra/capabilities.py), under a grant of its own
ROUTINE = "routine:"  # routine:<agent>/<id>: its parts run that routine and read its runs (tools/routines.py)
ROUTINE_REF = re.compile(r"^[a-z0-9][a-z0-9_-]{0,63}/[a-z0-9][a-z0-9_-]{0,63}$")
APP_ID = re.compile(r"^[a-z0-9][a-z0-9-]{0,63}$")


def reads_of(tools: list[str], write: bool = False) -> list[str]:
    """The other apps among a part's tools: "app:agua" is the app agua, whose data the part reads; with [write],
    "app:agua:write", whose data it adds to or changes."""
    found = [t[len(APP) :] for t in tools if t.startswith(APP)]
    return [a[: -len(WRITE)] for a in found if a.endswith(WRITE)] if write else [a for a in found if not a.endswith(WRITE)]


def hosts_of(tools: list[str], write: bool = False) -> list[str]:
    """The places among a part's tools, as they are written: "network:api.open-meteo.com" is api.open-meteo.com and
    "network:ha.local:8123" is ha.local:8123 (net_rule.declared_place reads them), which its parts read. With [write], the
    places declared as "network:<place>:write", which they change with medra.send."""
    found = [t[len(NETWORK) :].lower() for t in tools if t.startswith(NETWORK)]
    return [h[: -len(WRITE)] for h in found if h.endswith(WRITE)] if write else [h for h in found if not h.endswith(WRITE)]


def web_hosts(places: list[str]) -> list[str]:
    """The places a page reaches by itself, over https on 443: a host with a port is reached through the server
    (medra.fetch), never from the page."""
    return [p for p in places if declared_place(p) == p and ":" not in p and not p.startswith("[")]


def routines_of(tools: list[str]) -> list[str]:
    """The routines among a part's tools: "routine:general/a1b2" is general/a1b2."""
    return [t[len(ROUTINE) :] for t in tools if t.startswith(ROUTINE)]


def sandbox_faults(
    html: str,
    limit: int,
    tools: list[str] | None = None,
    max_domains: int = 8,
    known: set[str] | None = None,
    quote: int = 80,
    quotes: int = 3,
    apps: set[str] | None = None,
    max_reads: int = 4,
    capabilities: set[str] | None = None,
    routines: set[str] | None = None,
    max_routines: int = 4,
) -> list[str]:
    """What is wrong with a part, as short reasons. Empty when it may go out. An https address is fine when its host is
    declared among [tools] as network:<host>; a tool name must be one the registry has ([known], when given). A rule
    the part breaks says where, quoting up to [quotes] places with [quote] characters around each
    (settings.sandbox_fault_quote_chars and sandbox_fault_quotes): without them a model searched a long part by guessing.
    Another app's data is declared as app:<id> to read it and app:<id>:write to add to it or change it, at most
    [max_reads] of each, each one of the person's apps ([apps], when given). A capability of the phone is declared as
    cap:<id>, and only one the person turned on ([capabilities], their ids, when given) may be. A host it changes with
    medra.send is declared as network:<host>:write, and counts as a host. One of the person's routines it runs is declared
    as routine:<agent>/<id>, at most [max_routines], each one of theirs ([routines], when given)."""
    faults = []
    declared = list(tools or [])
    hosts = hosts_of(declared)
    every_host = list(dict.fromkeys(hosts + hosts_of(declared, write=True)))
    if len(every_host) > max_domains:
        faults.append(f"it declares {len(every_host)} hosts and may declare {max_domains}")
    for h in every_host:
        place = declared_place(h)
        if place is None:
            faults.append(f"{h!r} is not a host name such as api.open-meteo.com, or one of the person's hosts with its port such as homeassistant.local:8123")
        elif place != h:
            faults.append(f"declare {h!r} as network:{place}")
    runs = routines_of(declared)
    if len(runs) > max_routines:
        faults.append(f"it runs {len(runs)} routines and may run {max_routines}")
    faults += [f"{r!r} is not a routine as <agent>/<id>, such as general/a1b2c3d4" for r in runs if not ROUTINE_REF.match(r)]
    if routines is not None:
        faults += [f"there is no routine {r}; the person's routines are: {', '.join(sorted(routines)) or 'none'}" for r in runs if ROUTINE_REF.match(r) and r not in routines]
    reads = reads_of(declared)
    writes = reads_of(declared, write=True)
    if len(reads) > max_reads:
        faults.append(f"it reads {len(reads)} other apps and may read {max_reads}")
    if len(writes) > max_reads:
        faults.append(f"it writes to {len(writes)} other apps and may write to {max_reads}")
    every = list(dict.fromkeys(reads + writes))
    faults += [f"{a!r} is not an app's id such as agua" for a in every if not APP_ID.match(a)]
    if apps is not None:
        faults += [f"there is no app with the id {a}; the person's apps are: {', '.join(sorted(apps)) or 'none'}" for a in every if APP_ID.match(a) and a not in apps]
    if capabilities is not None:
        on = ", ".join(f"{CAP}{c}" for c in sorted(capabilities)) or "none"
        faults += [f"{t!r} is not a capability the person turned on; the ones on are: {on}" for t in declared if t.startswith(CAP) and t[len(CAP) :] not in capabilities]
    names = [t for t in declared if not t.startswith((NETWORK, APP, CAP, ROUTINE))]
    faults += [f"{t!r} is not a tool name" for t in names if not TOOL.match(t)]
    if known is not None:
        faults += [f"there is no tool called {t}" for t in names if TOOL.match(t) and t not in known]
    undeclared = sorted({p for p in (place_of_url(u) for u in HTTPS.findall(html)) if p} - {declared_place(h) or h for h in every_host})
    if undeclared:
        faults.append("it reaches " + ", ".join(undeclared) + ", which it does not declare in tools as network:<host>")
    if not html.strip():
        faults.append("the part is empty")
    if len(html) > limit:
        faults.append(f"the part has {len(html)} characters and may have {limit}; draw with less")
    for pattern, reason in RULES:
        found = list(pattern.finditer(html))
        if found:
            places = "; ".join(where(html, m.start(), m.end(), quote) for m in found[:quotes])
            more = f" and {len(found) - quotes} more" if len(found) > quotes else ""
            faults.append(f"{reason}, at {places}{more}")
    return faults


def where(text: str, start: int, end: int, quote: int) -> str:
    """The text around a fault, so the model finds it without reading the whole part again: what matched and up to
    [quote] characters around it, with its line breaks written as \\n, as app_patch's find takes them."""
    side = max(0, (quote - (end - start)) // 2)
    seen = text[max(0, start - side) : min(len(text), end + side)]
    return "«" + seen.replace("\n", "\\n") + "»"


SANDBOX_CALL = re.compile(r"\bSandbox\(\s*(\"(?:[^\"\\]|\\.)*\")")


def program_faults(program: str, limit: int) -> list[str]:
    """The faults of every Sandbox part written inline in an OpenUI program, each with the part's place."""
    out = []
    for n, match in enumerate(SANDBOX_CALL.finditer(program), start=1):
        try:
            html = json.loads(match.group(1))
        except ValueError:
            continue
        out += [f"sandbox part {n}: {fault}" for fault in sandbox_faults(html, limit)]
    return out
