"""The person's profile: the first layer of the user model (docs/USER_MODEL.md).

Each preference (`profile_preferences`) is kept in one file on the person's server (`profile_file`) in layers: what the
person said (`person`) and, later, what was learned from what they do (`learned`). The value that counts is the person's
when they gave one, then the learned one, then the preference's default; each row says which it is (`source`), how sure
(`confidence`) and when it changed. Nothing learned applies by itself yet: a learner proposes a value (`propose`), and the
person accepts it, which makes it theirs, or dismisses it.

`profile_prompt` is the one function that turns the profile into the part of every agent's prompt: a few sentences of
free guidance, with nothing said for a preference that is empty. Every turn goes through it in `system_prompt`, and the
titler calls it directly; `profile_roles` says which preferences each role takes.
"""

import json
import logging
import os
import secrets
import tempfile
from datetime import datetime
from pathlib import Path
from typing import Any, Literal

from medra.roles import kind_of
from medra.tools.registry import language_code
from medra.settings import ProfilePreference, Settings

log = logging.getLogger("medra")

Source = Literal["person", "learned", "default"]


# Preferences the first profile had, and where their values went when Personalization replaced "Tu perfil"
# (docs/DECISIONS.md, "Personalization and one settings screen with everything"). Tone and directness became the base
# style: the first that says something wins, tone before directness; "calm" and "balanced" were the plain middle, which is
# the default style now, so they say nothing. "more", the person's own lines, became "about" word for word.
MOVED: list[tuple[str, str, dict[str, str] | None]] = [
    ("tone", "style", {"warm": "warm", "playful": "playful", "formal": "professional"}),
    ("directness", "style", {"direct": "direct", "gentle": "explanatory"}),
    ("more", "about", None),
]


def migrated(prefs: dict[str, Any]) -> bool:
    """Moves the values of an older profile ([MOVED]) into the preferences that took their place, layer by layer, without
    covering anything the new preference already holds. True when something changed."""
    changed = False
    for old, new, values in MOVED:
        entry = prefs.pop(old, None)
        if entry is None:
            continue
        changed = True
        if not isinstance(entry, dict):
            continue
        target = dict(prefs[new]) if isinstance(prefs.get(new), dict) else {}
        for layer, kept in entry.items():
            if not isinstance(kept, dict) or layer in target or not isinstance(kept.get("value"), str):
                continue
            value = kept["value"] if values is None else values.get(kept["value"])
            if value:
                target[layer] = {**kept, "value": value, "via": f"moved:{old}"}
        if target:
            prefs[new] = target
    return changed


class ProfileError(Exception):
    def __init__(self, message: str, status: int = 400):
        super().__init__(message)
        self.status = status


def now() -> str:
    return datetime.now().astimezone().isoformat(timespec="seconds")


def clean(pref: ProfilePreference, value: Any) -> str | None:
    """The value as it is kept: a choice it has, or the person's text tidied and within its length. Empty is None."""
    if value is None:
        return None
    if not isinstance(value, str):
        raise ProfileError(f"{pref.id} takes text")
    if pref.kind == "choice":
        if value == "":
            return None
        if value not in pref.choices:
            raise ProfileError(f"{pref.id} is one of {', '.join(pref.choices)}")
        return value
    lines = [" ".join(line.split()) for line in value.strip().splitlines()]
    text = "\n".join(lines).strip() if pref.multiline else " ".join(line for line in lines if line)
    if len(text) > pref.max_chars:
        raise ProfileError(f"{pref.id} takes at most {pref.max_chars} characters")
    return text or None


class Profile:
    """The profile as it is on disk. Every read goes to the file, so what an answer says is what the server keeps."""

    def __init__(self, settings: Settings):
        self.settings = settings
        self.path: Path = settings.profile_file
        self.preferences = {p.id: p for p in settings.profile_preferences}

    # --- the file -----------------------------------------------------------------------------------------------

    def _read(self) -> dict[str, Any]:
        try:
            raw = json.loads(self.path.read_text()) if self.path.exists() else {}
        except (OSError, json.JSONDecodeError):
            log.warning("the profile in %s could not be read; it is taken as empty", self.path)
            return {"preferences": {}, "proposals": [], "history": []}
        if not isinstance(raw, dict):
            raw = {}
        prefs = raw.get("preferences") if isinstance(raw.get("preferences"), dict) else {}
        proposals = [p for p in raw.get("proposals", []) if isinstance(p, dict)] if isinstance(raw.get("proposals"), list) else []
        # The person's values each preference held before the one it holds now (`memory_invalidate`).
        history = [h for h in raw.get("history", []) if isinstance(h, dict)] if isinstance(raw.get("history"), list) else []
        data = {"preferences": prefs, "proposals": proposals, "history": history}
        if migrated(prefs):
            try:
                self._write(data)  # once: the file holds the new preferences from now on
            except OSError:
                log.warning("the profile in %s was moved to the new preferences but could not be written back", self.path)
        return data

    def _write(self, data: dict[str, Any]) -> None:
        """Written to a temporary file in the same folder and renamed, so a reader never sees half of it."""
        if "history" in data:
            data["history"] = data["history"][-self.settings.memory_history_max :]
        folder = self.path.parent
        folder.mkdir(parents=True, exist_ok=True)
        fd, name = tempfile.mkstemp(dir=folder, prefix=".profile-", suffix=".tmp")
        try:
            with os.fdopen(fd, "w") as out:
                json.dump(data, out, ensure_ascii=False, indent=2)
                out.write("\n")
            os.replace(name, self.path)
        except BaseException:
            Path(name).unlink(missing_ok=True)
            raise

    def _pref(self, pref_id: str) -> ProfilePreference:
        pref = self.preferences.get(pref_id)
        if pref is None:
            raise ProfileError("no such preference", 404)
        return pref

    # --- reading ------------------------------------------------------------------------------------------------

    def _layer(self, stored: dict[str, Any], pref: ProfilePreference, layer: str) -> dict[str, Any] | None:
        entry = stored.get(pref.id, {}).get(layer) if isinstance(stored.get(pref.id), dict) else None
        if not isinstance(entry, dict):
            return None
        try:
            value = clean(pref, entry.get("value"))
        except ProfileError:
            return None  # a value the preference no longer takes (a choice removed from the settings) counts as unsaid
        return {**entry, "value": value} if value is not None else None

    def _row(self, stored: dict[str, Any], pref: ProfilePreference) -> dict[str, Any]:
        person = self._layer(stored, pref, "person")
        learned = self._layer(stored, pref, "learned")
        source: Source
        if person is not None:
            value, source, confidence, changed = person["value"], "person", 1.0, person.get("changed")
        elif learned is not None:
            value, source, confidence, changed = learned["value"], "learned", float(learned.get("confidence") or 0.0), learned.get("changed")
        else:
            value, source, confidence, changed = pref.default, "default", None, None
        return {
            "id": pref.id,
            "kind": pref.kind,
            "value": value,
            "source": source,
            "confidence": confidence,
            "changed": changed,
            "default": pref.default,
            "choices": list(pref.choices),
            "max_chars": pref.max_chars if pref.kind == "text" else None,
            "multiline": pref.multiline,
            # How the person's value came: `proposal:<id>` when they accepted one, else nothing.
            "via": person.get("via") if person is not None else None,
        }

    def rows(self) -> list[dict[str, Any]]:
        stored = self._read()["preferences"]
        return [self._row(stored, p) for p in self.preferences.values()]

    def row(self, pref_id: str) -> dict[str, Any]:
        return self._row(self._read()["preferences"], self._pref(pref_id))

    def values(self) -> dict[str, str]:
        """The value that counts for each preference that has one."""
        return {r["id"]: r["value"] for r in self.rows() if r["value"]}

    def history(self, pref_id: str | None = None) -> list[dict[str, Any]]:
        """The person's values that were replaced, newest first; with [pref_id], those of one preference."""
        return [h for h in reversed(self._read()["history"]) if pref_id is None or h.get("preference") == pref_id]

    def proposals(self) -> list[dict[str, Any]]:
        """What is proposed to the person and not decided yet, oldest first."""
        return [p for p in self._read()["proposals"] if p.get("state") == "proposed" and p.get("preference") in self.preferences]

    # --- the person ---------------------------------------------------------------------------------------------

    def set(self, pref_id: str, value: Any, via: str | None = None) -> dict[str, Any]:
        """Keeps the person's [value] for one preference (None or empty forgets it, and what is learned or the default
        counts again). Returns the preference as it is read back from disk."""
        pref = self._pref(pref_id)
        kept = clean(pref, value)
        data = self._read()
        entry = data["preferences"].get(pref_id)
        entry = dict(entry) if isinstance(entry, dict) else {}
        old = entry.get("person")
        if self.settings.memory_invalidate and isinstance(old, dict) and old.get("value") is not None and old.get("value") != kept:
            # The value it replaces is kept, with since when and until when it held.
            data.setdefault("history", []).append({"preference": pref_id, "value": old.get("value"), "valid_from": old.get("changed"), "valid_until": now(), **({"via": old["via"]} if old.get("via") else {})})
        if kept is None:
            entry.pop("person", None)
        else:
            entry["person"] = {"value": kept, "changed": now(), **({"via": via} if via else {})}
        data["preferences"][pref_id] = entry
        self._write(data)
        return self.row(pref_id)

    def restore(self, pref_id: str) -> dict[str, Any]:
        """Brings back the person's last replaced value of one preference from the history; the value it holds now goes to
        the history in its place. Returns the preference as it is read back from disk."""
        self._pref(pref_id)
        data = self._read()
        at = next((i for i in range(len(data["history"]) - 1, -1, -1) if data["history"][i].get("preference") == pref_id), None)
        if at is None:
            raise ProfileError("that preference has nothing in its history", 404)
        entry = data["history"].pop(at)
        self._write(data)
        return self.set(pref_id, entry.get("value"), via=entry.get("via"))

    # --- what is learned (room for the learner; nothing calls these yet but the tests) --------------------------

    def propose(self, pref_id: str, value: str, confidence: float, reason: str) -> dict[str, Any]:
        """A learner's proposal for one preference, put to the person before it applies. The same open proposal is
        not made twice."""
        pref = self._pref(pref_id)
        kept = clean(pref, value)
        if kept is None:
            raise ProfileError("a proposal needs a value")
        data = self._read()
        for p in data["proposals"]:
            if p.get("state") == "proposed" and p.get("preference") == pref_id and p.get("value") == kept:
                return p
        proposal = {
            "id": secrets.token_hex(4),
            "preference": pref_id,
            "value": kept,
            "confidence": max(0.0, min(1.0, float(confidence))),
            "reason": reason.strip()[:300],
            "made": now(),
            "state": "proposed",
        }
        data["proposals"].append(proposal)
        self._write(data)
        return proposal

    def decide(self, proposal_id: str, accept: bool) -> dict[str, Any]:
        """The person's answer to a proposal. Accepted, its value becomes theirs (source `person`, noting the proposal);
        dismissed, nothing changes. Returns the proposal and the preference as read back."""
        data = self._read()
        proposal = next((p for p in data["proposals"] if p.get("id") == proposal_id), None)
        if proposal is None or proposal.get("preference") not in self.preferences:
            raise ProfileError("no such proposal", 404)
        if proposal.get("state") != "proposed":
            raise ProfileError("that proposal was already decided", 409)
        proposal["state"] = "accepted" if accept else "dismissed"
        proposal["decided"] = now()
        self._write(data)
        if accept:
            self.set(proposal["preference"], proposal["value"], via=f"proposal:{proposal_id}")
        return {"proposal": proposal, "preference": self.row(proposal["preference"])}

    def learn(self, pref_id: str, value: str, confidence: float) -> dict[str, Any]:
        """Keeps a learned value, which counts only where the person said nothing. For a learner the person allowed to
        apply small changes quietly (docs/USER_MODEL.md); today nothing does."""
        pref = self._pref(pref_id)
        kept = clean(pref, value)
        data = self._read()
        entry = data["preferences"].get(pref_id)
        entry = dict(entry) if isinstance(entry, dict) else {}
        if kept is None:
            entry.pop("learned", None)
        else:
            entry["learned"] = {"value": kept, "confidence": max(0.0, min(1.0, float(confidence))), "changed": now()}
        data["preferences"][pref_id] = entry
        self._write(data)
        return self.row(pref_id)


def scope_of(settings: Settings, role: str) -> list[str] | None:
    """The preferences [role] takes, by its id and then its kind; None is every one."""
    if role in settings.profile_roles:
        return settings.profile_roles[role]
    kind = kind_of(role)
    if kind is not None and kind.kind in settings.profile_roles:
        return settings.profile_roles[kind.kind]
    return None


def joined(items: list[str], last: str) -> str:
    return items[0] if len(items) == 1 else ", ".join(items[:-1]) + last + items[-1]


def profile_prompt(settings: Settings, role: str, language: str | None = None) -> str:
    """The part of [role]'s prompt that says who the person is and how they like answers: a few sentences, never a list
    of rules, and nothing at all when the profile says nothing that role takes.

    With a [language] other than English it is the same, in that language, for the person to read on the phone ("what
    your agents read"); the agents themselves always get it as written in the settings."""
    values = Profile(settings).values()
    scope = scope_of(settings, role)
    words = settings.prompts
    code = language_code(language)
    shown = code not in ("", "en")
    profile = (words.profile_shown.get(code) if shown else None) or words.profile
    group_words = (words.profile_groups_shown.get(code) if shown else None) or words.profile_groups
    last = (words.profile_and_shown.get(code) if shown else None) or words.profile_and
    sentences: list[str] = []
    groups: dict[str, list[str]] = {}
    for pref in settings.profile_preferences:
        value = values.get(pref.id)
        if not value or (scope is not None and pref.id not in scope):
            continue
        choices = (pref.shown_choices.get(code) if shown else None) or pref.choices
        template = (pref.shown.get(code) if shown else None) or pref.words
        said = choices.get(value, value) if pref.kind == "choice" else template.replace("{value}", value)
        if pref.group and pref.group in group_words:
            if pref.group not in groups:
                groups[pref.group] = []
                sentences.append(f"\0{pref.group}")  # the group's sentence goes where its first preference is
            groups[pref.group].append(said)
        else:
            sentences.append(said if said.endswith((".", "!", "?", "…")) else f"{said}.")
    about = " ".join(group_words[s[1:]].replace("{items}", joined(groups[s[1:]], last)) if s.startswith("\0") else s for s in sentences)
    return profile.replace("{about}", about) if about else ""
