"""Every server setting, readable from the phone, and the simple ones changeable there (docs/DECISIONS.md, "Personalization
and one settings screen with everything").

`rows` lists every setting of the typed `Settings` model, nested groups included (`delegation.max_depth`), with its
description, its kind and its value. A secret is listed without its value, and a value that holds a secret further down
(a provider's headers) has it masked. `access` is the one function that says whether the person may change a setting from
the phone, and when not, why: only simple kinds (a switch, a number, a short text, a choice) that touch neither security,
the network, the server's files nor a secret. What the person changes is kept in `settings_overrides_file`, applied over
medra.toml when the server starts and on the live settings at once, and read back from both before it is reported.
"""

import json
import logging
import os
import re
import tempfile
import types
from dataclasses import dataclass
from enum import Enum
from pathlib import Path
from typing import Any, Literal, Union, get_args, get_origin

from pydantic import BaseModel, ValidationError
from pydantic.fields import FieldInfo
from pydantic_core import to_jsonable_python

from medra.setting_words import setting_words
from medra.settings import Settings

log = logging.getLogger("medra")

Kind = Literal["switch", "number", "decimal", "text", "choice", "path", "list", "map", "group"]
Reason = Literal["secret", "security", "network", "path", "complex", "long_text", "server"]

# Words in a setting's name that say what it touches. A name is split at its dots and underscores, and a setting is kept
# off the phone when any of its words is one of these.
SECRET_WORDS = {"secret", "secrets", "token", "key", "password", "credential", "credentials"}
SECURITY_WORDS = {
    "auth", "sandbox", "autonomy", "permission", "permissions", "approval", "approvals", "grant", "grants", "pair",
    "pairing", "device", "devices", "trust", "allow", "admin", "level", "private", "cors", "origin", "client",
}
NETWORK_WORDS = {"url", "urls", "host", "hosts", "port", "bind", "region", "proxy", "endpoint", "domain", "domains", "fetch", "push", "public", "server", "network", "link"}
# The access an agent has to the person's apps is a matter of security too, though its words are ordinary ones.
SECURITY_NAMES = {"core_agent_apps", "hired_agent_apps", "connector_new_tools_ask"}


@dataclass(frozen=True)
class Access:
    editable: bool
    reason: Reason | None = None


def words_of(name: str) -> set[str]:
    return {w for w in re.split(r"[._]", name.lower()) if w}


def unwrapped(annotation: Any) -> tuple[Any, bool]:
    """The type a setting holds, without `| None`, and whether it may be None."""
    origin = get_origin(annotation)
    if origin in (Union, types.UnionType):
        args = [a for a in get_args(annotation) if a is not type(None)]
        if len(args) == 1:
            return args[0], True
    return annotation, False


def kind_of(annotation: Any) -> Kind:
    inner, _ = unwrapped(annotation)
    origin = get_origin(inner)
    if inner is bool:
        return "switch"
    if inner is int:
        return "number"
    if inner is float:
        return "decimal"
    if inner is str:
        return "text"
    if origin is Literal or (isinstance(inner, type) and issubclass(inner, Enum)):
        return "choice"
    if isinstance(inner, type) and issubclass(inner, Path):
        return "path"
    if origin in (list, tuple, set, frozenset) or inner in (list, tuple, set):
        return "list"
    if isinstance(inner, type) and issubclass(inner, BaseModel):
        return "group"
    return "map"


def choices_of(annotation: Any) -> list[str]:
    inner, _ = unwrapped(annotation)
    if get_origin(inner) is Literal:
        return [str(c) for c in get_args(inner)]
    if isinstance(inner, type) and issubclass(inner, Enum):
        return [str(c.value) for c in inner]
    return []


def access(name: str, kind: Kind, value: Any, settings: Settings) -> Access:
    """Whether the person may change setting [name] from the phone, and why not. The one rule for every kind of setting:
    a secret, anything about security, the network or the server's files, a list, a map, a group and a long text stay
    on the server; so do the ones `settings_server_only` names. Everything else is a switch, a number, a short text or a
    choice, and the phone may change it."""
    words = words_of(name)
    leaf = name.rsplit(".", 1)[-1]
    if words & SECRET_WORDS:
        return Access(False, "secret")
    if words & SECURITY_WORDS or leaf in SECURITY_NAMES:
        return Access(False, "security")
    if words & NETWORK_WORDS:
        return Access(False, "network")
    if kind == "path" or leaf.endswith(("_dir", "_file", "_script", "_path")) or (kind == "text" and isinstance(value, str) and re.search(r"/|\.(md|json|toml|txt|js)$", value)):
        return Access(False, "path")
    if kind in ("list", "map", "group"):
        return Access(False, "complex")
    if name.startswith("settings_") or any(name == n or (n.endswith(".") and name.startswith(n)) for n in settings.settings_server_only):
        return Access(False, "server")
    if kind == "text" and isinstance(value, str) and ("\n" in value or len(value) > settings.settings_short_text_chars):
        return Access(False, "long_text")
    return Access(True)


def masked(value: Any) -> Any:
    """A value with every secret further down taken out: a key, a token or a header's value under a secret's name."""
    if isinstance(value, dict):
        return {k: ("•••" if words_of(str(k)) & SECRET_WORDS or str(k).lower() in ("authorization", "headers", "env") else masked(v)) for k, v in value.items()}
    if isinstance(value, list):
        return [masked(v) for v in value]
    return value


@dataclass(frozen=True)
class Spot:
    """One setting: its dotted name, the model that holds it and its field there."""

    name: str
    owner: BaseModel
    field: str
    info: FieldInfo


def spots(model: BaseModel, prefix: str = "") -> list[Spot]:
    """Every setting of [model], in the order the model declares them, a nested group's settings after it."""
    found: list[Spot] = []
    for field, info in type(model).model_fields.items():
        name = f"{prefix}{field}"
        found.append(Spot(name, model, field, info))
        value = getattr(model, field)
        if isinstance(value, BaseModel) and kind_of(info.annotation) == "group":
            found.extend(spots(value, f"{name}."))
    return found


def spot_of(settings: Settings, name: str) -> Spot | None:
    return next((s for s in spots(settings) if s.name == name), None)


def bounds(info: FieldInfo) -> dict[str, float]:
    found: dict[str, float] = {}
    for m in info.metadata:
        for key in ("ge", "gt", "le", "lt"):
            if getattr(m, key, None) is not None:
                found[key] = getattr(m, key)
    return found


class OverrideError(Exception):
    def __init__(self, message: str, status: int = 400):
        super().__init__(message)
        self.status = status


class Overrides:
    """The settings the person changed from the phone, kept in one file and applied over the server's own."""

    def __init__(self, settings: Settings):
        self.settings = settings
        self.path: Path = settings.settings_overrides_file
        # What medra.toml and the defaults say, before anything from the phone: a setting given back returns to it.
        self.base = settings.model_copy(deep=True)

    def stored(self) -> dict[str, Any]:
        try:
            raw = json.loads(self.path.read_text()) if self.path.exists() else {}
        except (OSError, json.JSONDecodeError):
            log.warning("the settings changed from the phone in %s could not be read; none are applied", self.path)
            return {}
        return raw if isinstance(raw, dict) else {}

    def _write(self, data: dict[str, Any]) -> None:
        folder = self.path.parent
        folder.mkdir(parents=True, exist_ok=True)
        fd, name = tempfile.mkstemp(dir=folder, prefix=".settings-", suffix=".tmp")
        try:
            with os.fdopen(fd, "w") as out:
                json.dump(data, out, ensure_ascii=False, indent=2, sort_keys=True)
                out.write("\n")
            os.replace(name, self.path)
        except BaseException:
            Path(name).unlink(missing_ok=True)
            raise

    def apply_stored(self) -> list[str]:
        """Applies what the file holds, at the server's start. A setting the phone may no longer change, or a value it no
        longer takes, is skipped and logged. Returns the names applied."""
        applied = []
        for name, value in self.stored().items():
            try:
                self._apply(name, value)
                applied.append(name)
            except OverrideError as error:
                log.warning("the setting %s changed from the phone is not applied: %s", name, error)
        return applied

    def _checked(self, name: str) -> tuple[Spot, Kind]:
        spot = spot_of(self.settings, name)
        if spot is None:
            raise OverrideError("no such setting", 404)
        kind = kind_of(spot.info.annotation)
        allowed = access(name, kind, getattr(self.base_owner(name), spot.field), self.settings)
        if not allowed.editable:
            raise OverrideError(f"{name} is changed on the server ({allowed.reason})", 403)
        return spot, kind

    def base_owner(self, name: str) -> BaseModel:
        owner: BaseModel = self.base
        for part in name.split(".")[:-1]:
            owner = getattr(owner, part)
        return owner

    def _apply(self, name: str, value: Any) -> None:
        """Validates [value] against the whole settings, as a server started with it would, and sets it live."""
        spot, kind = self._checked(name)
        if kind == "text" and isinstance(value, str) and ("\n" in value or len(value) > self.settings.settings_short_text_chars):
            raise OverrideError(f"{name} takes at most {self.settings.settings_short_text_chars} characters on one line")
        data = self.settings.model_dump()
        parts = name.split(".")
        target = data
        for part in parts[:-1]:
            target = target[part]
        target[parts[-1]] = value
        try:
            checked = Settings.model_validate(data)
        except ValidationError as error:
            first = error.errors()[0]
            raise OverrideError(f"{name}: {first.get('msg', 'not a value it takes')}") from None
        new_owner: BaseModel = checked
        for part in parts[:-1]:
            new_owner = getattr(new_owner, part)
        setattr(spot.owner, spot.field, getattr(new_owner, spot.field))

    def set(self, name: str, value: Any, language: str | None = None) -> dict[str, Any]:
        """Keeps the person's [value] for [name] and applies it at once; None gives the setting back to the server's own
        value. Returns the row as read back from the file and the live settings."""
        spot, _ = self._checked(name)
        data = self.stored()
        if value is None:
            setattr(spot.owner, spot.field, getattr(self.base_owner(name), spot.field))
            data.pop(name, None)
        else:
            self._apply(name, value)
            data[name] = to_jsonable_python(getattr(spot.owner, spot.field))
        self._write(data)
        return self.row(name, language)

    # --- reading ---------------------------------------------------------------------------------------------------

    def _row(self, spot: Spot, stored: dict[str, Any]) -> dict[str, Any]:
        kind = kind_of(spot.info.annotation)
        value = getattr(spot.owner, spot.field)
        allowed = access(spot.name, kind, getattr(self.base_owner(spot.name), spot.field), self.settings)
        secret = allowed.reason == "secret"
        _, optional = unwrapped(spot.info.annotation)
        row: dict[str, Any] = {
            "name": spot.name,
            "description": spot.info.description or "",
            "kind": kind,
            "editable": allowed.editable,
            "reason": allowed.reason,
            "changed": spot.name in stored,
            "optional": optional,
        }
        if secret:
            row["set"] = value is not None and value != {} and value != ""
        elif kind == "group":
            row["value"] = None  # its settings are listed one by one after it
        else:
            row["value"] = masked(to_jsonable_python(value))
            row["base"] = masked(to_jsonable_python(getattr(self.base_owner(spot.name), spot.field)))
        if kind == "choice":
            row["choices"] = choices_of(spot.info.annotation)
        if kind in ("number", "decimal"):
            row.update(bounds(spot.info))
        return row

    def rows(self, language: str | None = None) -> list[dict[str, Any]]:
        """Every setting, named and described in [language] where the catalog has it (setting_words.py)."""
        stored = self.stored()
        return [setting_words(self._row(s, stored), language) for s in spots(self.settings)]

    def row(self, name: str, language: str | None = None) -> dict[str, Any]:
        spot = spot_of(self.settings, name)
        if spot is None:
            raise OverrideError("no such setting", 404)
        return setting_words(self._row(spot, self.stored()), language)
