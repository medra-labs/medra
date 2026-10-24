"""Where signals are kept: one JSON Lines file per kind and day under `learning.dir/signals/<kind>/<day>.jsonl`, and the
person's switches (each signal kind and each learner, on or off) in `learning.dir/switches.json`.

Every batch goes through `kinds.admit`; a kind that is off is refused whole and nothing of it is written. An item sent
again (the same key) replaces the one kept, so the phone may resend after a failure. Days older than a kind's
`retention_days` are deleted by `sweep`, which the consolidation runs every day and every batch runs for its kinds.
"""

import json
import logging
import os
import tempfile
from collections.abc import Callable
from datetime import date, datetime, timedelta
from pathlib import Path
from typing import Any

from medra.learning.kinds import KINDS, ItemError, admit, clean, day_of, is_on, kind_settings, when_of
from medra.settings import Settings
from medra.tools.registry import language_code

log = logging.getLogger("medra")

LEARNERS = ("sleep", "routines", "apps", "day")


class SignalError(Exception):
    def __init__(self, message: str, status: int = 400):
        super().__init__(message)
        self.status = status


def write_atomic(path: Path, text: str) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    fd, name = tempfile.mkstemp(dir=path.parent, prefix=".tmp-")
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as out:
            out.write(text)
        os.replace(name, path)
    except BaseException:
        Path(name).unlink(missing_ok=True)
        raise


class SignalStore:
    def __init__(self, settings: Settings, now: Callable[[], datetime] | None = None):
        self.settings = settings
        self.root: Path = settings.learning.dir
        self.now = now or (lambda: datetime.now().astimezone())

    # --- the person's switches ------------------------------------------------------------------------------

    def switches(self) -> dict[str, Any]:
        try:
            found = json.loads((self.root / "switches.json").read_text())
        except (OSError, ValueError):
            return {"kinds": {}, "learners": {}}
        if not isinstance(found, dict):
            return {"kinds": {}, "learners": {}}
        return {
            "kinds": found.get("kinds") if isinstance(found.get("kinds"), dict) else {},
            "learners": found.get("learners") if isinstance(found.get("learners"), dict) else {},
            **({"language": found["language"]} if isinstance(found.get("language"), str) else {}),
            **({"consolidated": found["consolidated"]} if isinstance(found.get("consolidated"), str) else {}),
        }

    def _save_switches(self, switches: dict[str, Any]) -> None:
        write_atomic(self.root / "switches.json", json.dumps(switches, indent=2, ensure_ascii=False) + "\n")

    def kind_on(self, kind: str) -> bool:
        return kind in KINDS and is_on(self.settings, self.switches()["kinds"], kind)

    def set_kind(self, kind: str, on: bool) -> None:
        if kind not in KINDS:
            raise SignalError("there is no such kind of signal", 404)
        switches = self.switches()
        switches["kinds"][kind] = bool(on)
        self._save_switches(switches)

    def learner_on(self, name: str) -> bool:
        """Whether the person turned the learner on (the setting's default is off)."""
        kept = self.switches()["learners"].get(name)
        return kept if isinstance(kept, bool) else bool(getattr(self.settings.learning, name).on)

    def set_learner(self, name: str, on: bool) -> None:
        if name not in LEARNERS:
            raise SignalError("there is no such learner", 404)
        switches = self.switches()
        switches["learners"][name] = bool(on)
        self._save_switches(switches)

    def heard(self, language: str | None) -> None:
        """The phone that asked speaks [language]: the note of facts is written in it."""
        code = language_code(language)
        switches = self.switches()
        if code and switches.get("language") != code:
            switches["language"] = code
            self._save_switches(switches)

    def language(self) -> str:
        return self.settings.language and language_code(self.settings.language) or self.switches().get("language") or "en"

    # --- signals ---------------------------------------------------------------------------------------------

    def _file(self, kind: str, day: str) -> Path:
        return self.root / "signals" / kind / f"{day}.jsonl"

    def _read_day(self, kind: str, day: str) -> list[dict[str, Any]]:
        try:
            text = self._file(kind, day).read_text(encoding="utf-8")
        except OSError:
            return []
        out = []
        for line in text.splitlines():
            try:
                item = json.loads(line)
            except ValueError:
                continue
            if isinstance(item, dict):
                out.append(item)
        return out

    def take(self, batches: dict[str, Any]) -> dict[str, dict[str, Any]]:
        """Keeps a batch per kind and says, for each, how many items were stored, how many were not and why. A kind that is
        off is refused whole: nothing of it is written."""
        if not isinstance(batches, dict) or not batches:
            raise SignalError("signals is an object of lists, by kind")
        total = sum(len(v) for v in batches.values() if isinstance(v, list))
        if total > self.settings.learning.max_batch_items:
            raise SignalError(f"at most {self.settings.learning.max_batch_items} signals in one request", 413)
        switches = self.switches()["kinds"]
        out: dict[str, dict[str, Any]] = {}
        for kind, items in batches.items():
            refused = admit(self.settings, switches, kind)
            if not isinstance(items, list):
                out[kind] = {"stored": 0, "refused": 0, "reason": "not_a_list"}
                continue
            if refused is not None:
                out[kind] = {"stored": 0, "refused": len(items), "reason": refused}
                continue
            by_day: dict[str, list[dict[str, Any]]] = {}
            errors: list[str] = []
            dropped: set[str] = set()
            for raw in items:
                try:
                    item, gone = clean(self.settings, kind, raw)
                except ItemError as error:
                    errors.append(str(error))
                    continue
                dropped.update(gone)
                by_day.setdefault(day_of(kind, item), []).append(item)
            for day, fresh in by_day.items():
                kept = {KINDS[kind].key(i): i for i in self._read_day(kind, day)}
                for item in fresh:
                    kept[KINDS[kind].key(item)] = item
                ordered = sorted(kept.values(), key=lambda i: when_of(kind, i))
                write_atomic(self._file(kind, day), "".join(json.dumps(i, ensure_ascii=False) + "\n" for i in ordered))
            stored = sum(len(v) for v in by_day.values())
            out[kind] = {"stored": stored, "refused": len(errors), "reason": "invalid" if errors else None, **({"errors": errors[:5]} if errors else {}), **({"dropped": sorted(dropped)} if dropped else {})}
        self.sweep([k for k in out if k in KINDS])
        return out

    def days(self, kind: str) -> list[str]:
        folder = self.root / "signals" / kind
        return sorted(f.stem for f in folder.glob("*.jsonl")) if folder.exists() else []

    def read(self, kind: str, since: date, until: date | None = None) -> list[dict[str, Any]]:
        """The items of [kind] from the day [since] to [until] (today when None), oldest first. A day a little before
        [since] is read too, so a night or a visit that started then is whole."""
        until = until or self.now().date()
        first = (since - timedelta(days=1)).isoformat()
        items = [i for d in self.days(kind) if first <= d <= until.isoformat() for i in self._read_day(kind, d)]
        return sorted(items, key=lambda i: when_of(kind, i))

    def sweep(self, kinds: list[str] | None = None) -> int:
        """Deletes the days of each kind older than its retention. Returns how many days went."""
        today = self.now().date()
        gone = 0
        for kind in kinds or list(KINDS):
            oldest = (today - timedelta(days=kind_settings(self.settings, kind).retention_days)).isoformat()
            for day in self.days(kind):
                if day < oldest:
                    self._file(kind, day).unlink(missing_ok=True)
                    gone += 1
        return gone

    def delete(self, kind: str) -> int:
        """Deletes every day kept of [kind]. Returns how many days went."""
        if kind not in KINDS:
            raise SignalError("there is no such kind of signal", 404)
        days = self.days(kind)
        for day in days:
            self._file(kind, day).unlink(missing_ok=True)
        return len(days)

    def state(self) -> list[dict[str, Any]]:
        """Each kind: on, its retention, what the phone needs to collect it, which guarded fields it keeps, and the days kept."""
        switches = self.switches()["kinds"]
        rows = []
        for name, spec in KINDS.items():
            setting = kind_settings(self.settings, name)
            days = self.days(name)
            rows.append({
                "kind": name,
                "on": self.settings.learning.enabled and is_on(self.settings, switches, name),
                "retention_days": setting.retention_days,
                "delete_on_off": setting.delete_on_off,
                "permission": spec.permission,
                "keeps": [f for f in spec.guarded if spec.allows(setting)],
                "days": len(days),
                "last_day": days[-1] if days else None,
            })
        return rows
