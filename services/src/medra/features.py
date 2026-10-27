"""Every optional piece of Medra in one table (docs/plans/v1-and-phase-6.md, batch V1).

A feature is something the server does only when a setting, or the person's own switch, turns it on: a kind of signal,
a learner, the morning summary, the note summaries, the learned form, the router... Each row says the settings that turn
it on, the values that turn it off, the features it needs, and what it sends outside the server while it is on. `is_on`
is the one rule for every row: its own switches, and every feature it depends on. `listing` is what GET /features
answers, for the phone to show later.

tests/test_features.py walks the whole table: with any one feature off, a chat turn, a routine, GET /offers and the
nightly consolidation still work, and nothing of that feature is written or sent; each row also names the older tests
that prove its own off.
"""

from collections.abc import Callable
from dataclasses import dataclass, field
from typing import Any, Literal
from urllib.parse import urlparse

from medra.learning.consolidate import LEARNER_SIGNALS
from medra.learning.kinds import KINDS, is_on as kind_is_on
from medra.learning.naming import provider_name
from medra.learning.store import LEARNERS
from medra.net_rule import HostBook
from medra.settings import Settings, secret


@dataclass(frozen=True)
class Now:
    """What decides whether a feature is on: the live settings and the person's own switches (signals and learners kept
    by the learning store, and the morning summary's choice)."""

    settings: Settings
    switches: dict[str, Any] = field(default_factory=dict)
    morning_on: bool | None = None

    def kind(self, kind: str) -> bool:
        return kind_is_on(self.settings, self.switches.get("kinds") or {}, kind)

    def learner(self, name: str) -> bool:
        kept = (self.switches.get("learners") or {}).get(name)
        return kept if isinstance(kept, bool) else bool(getattr(self.settings.learning, name).on)

    def morning(self) -> bool:
        return bool(self.settings.morning.on if self.morning_on is None else self.morning_on)


To = Literal["model", "places", "embeddings", "connector", "home"]


@dataclass(frozen=True)
class Send:
    """Something a feature sends outside the server while it is on. [role] is the model role for `model`; [when] says
    whether the settings make it go out at all (a provider that is off, a local model)."""

    to: To
    role: str | None = None
    when: Callable[[Settings], bool] = lambda s: True


@dataclass(frozen=True)
class Feature:
    id: str
    settings: tuple[str, ...]
    off: dict[str, Any]
    switched: Callable[[Now], bool]
    depends: tuple[str, ...] = ()
    sends: tuple[Send, ...] = ()
    # The person's own switch, besides the settings: ("kinds", kind), ("learners", name) or ("morning", "on").
    person: tuple[str, str] | None = None


def place_provider(s: Settings) -> str:
    return provider_name(s.learning.places.provider, bool(secret(s.learning.places.google.key_env)))


def signal(kind: str) -> Feature:
    return Feature(f"signal.{kind}", (f"learning.{kind}.on",), {f"learning.{kind}.on": False}, lambda n: n.kind(kind), ("learning",), person=("kinds", kind))


def learner(name: str) -> Feature:
    needs = tuple(f"signal.{k}" for k in LEARNER_SIGNALS[name])
    return Feature(f"learner.{name}", (f"learning.{name}.on",), {f"learning.{name}.on": False}, lambda n: n.learner(name), ("learning", *needs), person=("learners", name))


def any_on(n: Now, ids: tuple[str, ...]) -> bool:
    return any(is_on(n, ids_of[i]) for i in ids)


FEATURES: tuple[Feature, ...] = (
    Feature("learning", ("learning.enabled",), {"learning.enabled": False}, lambda n: n.settings.learning.enabled),
    *(signal(k) for k in KINDS),
    *(learner(name) for name in LEARNERS),
    Feature("learning.inferred", ("learning.inferred.on",), {"learning.inferred.on": False}, lambda n: n.settings.learning.inferred.on, ("learning",)),
    Feature("learning.alarm", ("learning.alarm.on",), {"learning.alarm.on": False}, lambda n: n.settings.learning.alarm.on and any_on(n, ("learner.sleep", "signal.calendar")), ("learning",)),
    Feature("alarm_clock", ("alarm_clock.mode",), {"alarm_clock.mode": "off"}, lambda n: n.settings.alarm_clock.mode != "off" and any_on(n, ("learner.sleep", "signal.calendar")), ("learning",)),
    Feature("learning.sleep.hmm", ("learning.sleep.hmm.on",), {"learning.sleep.hmm.on": False}, lambda n: n.settings.learning.sleep.hmm.on, ("learner.sleep",)),
    Feature("learning.visits", ("learning.visits.on",), {"learning.visits.on": False}, lambda n: n.settings.learning.visits.on, ("signal.points", "learning.inferred")),
    Feature("learning.visits.events", ("learning.visits.events",), {"learning.visits.events": False}, lambda n: n.settings.learning.visits.events, ("learning.visits", "routines")),
    Feature(
        "learning.places",
        ("learning.places.provider",),
        {"learning.places.provider": "off"},
        lambda n: place_provider(n.settings) != "off",
        ("learning.visits",),
        (Send("places"),),
    ),
    Feature("learning.places.ask", ("learning.places.ask",), {"learning.places.ask": "never"}, lambda n: n.settings.learning.places.ask != "never", ("learning.visits",)),
    Feature("learning.segments", ("learning.segments.on",), {"learning.segments.on": False}, lambda n: n.settings.learning.segments.on, ("learning.inferred",)),
    Feature("learning.segments.refine", ("learning.segments.refine.on",), {"learning.segments.refine.on": False}, lambda n: n.settings.learning.segments.refine.on, ("learning.segments",), (Send("model", "memory"),)),
    Feature("morning", ("morning.enabled", "morning.on"), {"morning.enabled": False}, lambda n: n.settings.morning.enabled and n.morning(), sends=(Send("model", "agent"),), person=("morning", "on")),
    Feature("offers", ("offers.enabled",), {"offers.enabled": False}, lambda n: n.settings.offers.enabled),
    Feature("routines", ("wake_enabled",), {"wake_enabled": False}, lambda n: n.settings.wake_enabled, sends=(Send("model", "routines"),)),
    # A routine's fixed steps reach the person's own hosts (net_rule.HostBook) with no model.
    Feature("steps", ("steps.on",), {"steps.on": False}, lambda n: n.settings.steps.on, ("routines",), (Send("home"),)),
    Feature("notify", ("notify_enabled",), {"notify_enabled": False}, lambda n: n.settings.notify_enabled),
    Feature("day_card", ("proactive_enabled",), {"proactive_enabled": False}, lambda n: n.settings.proactive_enabled, sends=(Send("model", "day_card"),)),
    Feature("day_card.schedule", ("proactive_schedule",), {"proactive_schedule": False}, lambda n: n.settings.proactive_schedule, ("day_card",), (Send("model", "day_card"),)),
    Feature("connectors", ("connectors",), {"connectors": []}, lambda n: any(c.enabled for c in n.settings.connectors), sends=(Send("connector"),)),
    Feature("memory.provenance", ("memory_provenance",), {"memory_provenance": False}, lambda n: n.settings.memory_provenance),
    Feature("memory.invalidate", ("memory_invalidate",), {"memory_invalidate": False}, lambda n: n.settings.memory_invalidate),
    Feature("memory.view", ("memory_view.on",), {"memory_view.on": False}, lambda n: n.settings.memory_view.on),
    Feature("memory.digest", ("memory_digest.on",), {"memory_digest.on": False}, lambda n: n.settings.memory_digest.on, ("learning",), (Send("model", "memory"),)),
    Feature("memory.proposals", ("memory_proposals.on",), {"memory_proposals.on": False}, lambda n: n.settings.memory_proposals.on, ("memory.digest",), (Send("model", "memory"),)),
    Feature(
        "memory.search",
        ("memory_search.mode", "memory_search.embeddings"),
        {"memory_search.mode": "substring"},
        lambda n: n.settings.memory_search.mode != "substring",
        sends=(Send("embeddings", when=lambda s: s.memory_search.mode == "hybrid" and s.memory_search.embeddings == "api"),),
    ),
    Feature("router", ("router.enabled",), {"router.enabled": False}, lambda n: n.settings.router.enabled, ("signal.notifications", "routines")),
    Feature("router.llm", ("router.llm",), {"router.llm": False}, lambda n: n.settings.router.llm, ("router",), (Send("model", "router"),)),
    Feature("router.share_text", ("router.share_text",), {"router.share_text": False}, lambda n: n.settings.router.share_text, ("router",), (Send("model", "routines"),)),
    Feature("gate.log", ("gate.log",), {"gate.log": False}, lambda n: n.settings.gate.log),
    Feature("gate.model", ("gate.model.mode",), {"gate.model.mode": "off"}, lambda n: n.settings.gate.model.mode != "off", ("gate.log",)),
    *(
        Feature(f"capabilities.{c}", (f"capabilities.{c}.on",), {f"capabilities.{c}.on": False}, lambda n, c=c: getattr(n.settings.capabilities, c).on)
        for c in ("ocr", "listen", "speak", "translate")
    ),
    Feature("form", ("form.on",), {"form.on": False}, lambda n: n.settings.form.on),
    Feature("form.cap_tokens", ("form.cap_tokens",), {"form.cap_tokens": False}, lambda n: n.settings.form.cap_tokens, ("form",)),
    Feature("form.interrupt_holds", ("form.interrupt_holds",), {"form.interrupt_holds": False}, lambda n: n.settings.form.interrupt_holds, ("form",)),
    Feature("form.compare", ("form.compare.on",), {"form.compare.on": False}, lambda n: n.settings.form.compare.on, ("form",)),
    # Nothing leaves the server: the copies stay in `backup.dir`.
    Feature("backup", ("backup.on",), {"backup.on": False}, lambda n: n.settings.backup.on),
    # The screen's text goes to the driving agent's model, and a step that commits to the checker's too.
    Feature(
        "phone_control",
        ("phone_control.on",),
        {"phone_control.on": False},
        lambda n: n.settings.phone_control.on,
        sends=(Send("model", "agent"), Send("model", "checker", when=lambda s: s.phone_control.checker)),
    ),
    Feature("sycophancy", ("sycophancy.on",), {"sycophancy.on": False}, lambda n: n.settings.sycophancy.on, sends=(Send("model", "agent"), Send("model", "memory", when=lambda s: s.sycophancy.judge == "model"))),
)

ids_of: dict[str, Feature] = {f.id: f for f in FEATURES}


def is_on(n: Now, feature: Feature) -> bool:
    """The one rule for every feature: its own switches are on and so is every feature it depends on."""
    return feature.switched(n) and all(is_on(n, ids_of[d]) for d in feature.depends)


def dependents(feature_id: str) -> set[str]:
    """Every feature that needs [feature_id], directly or through another."""
    out: set[str] = set()
    for f in FEATURES:
        if feature_id in f.depends and f.id not in out:
            out |= {f.id} | dependents(f.id)
    return out


def setting(settings: Settings, name: str) -> Any:
    value: Any = settings
    for part in name.split("."):
        value = getattr(value, part)
    return value


def host(url: str | None) -> str | None:
    return urlparse(url).hostname if url else None


def model_host(s: Settings, role: str | None) -> str | None:
    """The host of the model a role uses by default; None for a role that runs as whichever agent (its own model)."""
    name = {"memory": s.memory_model, "router": s.router_model, "checker": s.checker_model}.get(role or "")
    ref = s.models.get(name) if name else None
    provider = s.providers.get(ref.provider) if ref else None
    return host(provider.base_url) if provider else None


def destinations(s: Settings, send: Send) -> list[dict[str, Any]]:
    """Where [send] goes with the settings now: one row per host, or none when the settings keep it inside."""
    if not send.when(s):
        return []
    if send.to == "model":
        return [{"to": "model", "role": send.role, "host": model_host(s, send.role)}]
    if send.to == "places":
        chosen = place_provider(s)
        url = {"google": s.learning.places.google.search_url, "osm": s.learning.places.osm.overpass_url}.get(chosen)
        return [{"to": "places", "provider": chosen, "host": host(url)}] if url else []
    if send.to == "embeddings":
        provider = s.providers.get(s.memory_search.api_provider or "")
        return [{"to": "embeddings", "host": host(provider.base_url) if provider else None}]
    if send.to == "home":
        # The person's own hosts (net_rule.HostBook): what a routine's steps reach on the home network or the internet.
        return [{"to": "home", "name": c.name, "host": c.host} for c in HostBook(s.connectors_dir).all()]
    return [{"to": "connector", "name": c.name, "host": host(c.url)} for c in s.connectors if c.enabled]


def listing(n: Now, row: Callable[[str], dict[str, Any]]) -> list[dict[str, Any]]:
    """Every feature as the phone reads it: whether it is on now, its settings as `row` gives them (with their words in
    the person's language), the person's own switch, what it needs and what it sends outside while on."""
    out = []
    for f in FEATURES:
        out.append({
            "id": f.id,
            "on": is_on(n, f),
            "settings": [row(name) for name in f.settings],
            "person": {"kind": f.person[0], "name": f.person[1]} if f.person else None,
            "depends": list(f.depends),
            "sends": [d for s in f.sends for d in destinations(n.settings, s)],
        })
    return out
