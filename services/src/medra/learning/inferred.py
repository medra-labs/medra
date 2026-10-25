"""What the learners infer, kept apart from what happened (docs/DECISIONS.md, 2026-10-24: "The data layer records what
happened and what is inferred").

Signals (store.py) are what happened and are never rewritten here. Each inferred row says what it is about (`kind`, such
as a night or a visit, and `span`), which model made it and its version, how sure it is (`confidence`), the
alternatives with their probabilities, and the span of each signal it read (`read`), so a better model can infer again
from the same signals. A gap is a row too: `state: "no_data"`, with no value and no confidence, never a guess.

Rows live in `learning.dir/inferred/<kind>/<day>.jsonl`, the day being the local date of the row's start. `replace` is
the only writer: a model's rows of a kind over a range of days go and its new rows take their place; other models'
rows and the signals stay as they are. Days older than `learning.inferred.retention_days` are deleted by `sweep`.
"""

import json
from collections.abc import Callable
from datetime import date, datetime, timedelta
from pathlib import Path
from typing import Any, Literal

from pydantic import AwareDatetime, BaseModel, ConfigDict, Field, ValidationError, model_validator

from medra.learning.store import write_atomic
from medra.settings import Settings


class InferredError(ValueError):
    pass


class Alternative(BaseModel):
    model_config = ConfigDict(extra="forbid")

    value: dict[str, Any]
    p: float = Field(ge=0, le=1)


class Read(BaseModel):
    model_config = ConfigDict(extra="forbid")

    start: AwareDatetime
    end: AwareDatetime


class Row(BaseModel):
    """One inferred row. `value` is the most likely answer and `confidence` its probability; `alternatives` hold every
    answer considered, the best included, and their probabilities add up to at most 1."""

    model_config = ConfigDict(extra="forbid")

    id: str = Field(min_length=1, max_length=200, description="Stable for the same thing inferred again, such as night.2026-10-23.")
    kind: str = Field(min_length=1, max_length=40, description="What is inferred: night, visit, place...")
    model: str = Field(min_length=1, max_length=80)
    version: str = Field(min_length=1, max_length=40)
    state: Literal["inferred", "no_data"] = "inferred"
    start: AwareDatetime
    end: AwareDatetime
    value: dict[str, Any] | None = None
    confidence: float | None = Field(default=None, ge=0, le=1)
    alternatives: list[Alternative] = Field(default_factory=list)
    read: dict[str, Read] = Field(default_factory=dict, description="Each signal kind read, with the span read.")
    reason: str | None = Field(default=None, max_length=80, description="Why there is no data, for a no_data row.")
    at: AwareDatetime | None = Field(default=None, description="When it was inferred.")
    source: str | None = Field(default=None, max_length=40, description="Where the row came from when not a learner, such as an import (learning/importer.py), so it can be deleted by it.")

    @model_validator(mode="after")
    def _honest(self) -> "Row":
        if self.end < self.start:
            raise ValueError("end comes before start")
        if self.state == "no_data":
            if self.value is not None or self.confidence is not None or self.alternatives:
                raise ValueError("a no_data row has no value, confidence or alternatives")
            return self
        if self.value is None or self.confidence is None:
            raise ValueError("an inferred row has a value and a confidence")
        if sum(a.p for a in self.alternatives) > 1 + 1e-6:
            raise ValueError("the alternatives' probabilities add up to more than 1")
        return self


def row_day(row: dict[str, Any]) -> str:
    return datetime.fromisoformat(row["start"]).date().isoformat()


class InferredStore:
    def __init__(self, settings: Settings, now: Callable[[], datetime] | None = None):
        self.settings = settings
        self.root: Path = settings.learning.dir / "inferred"
        self.now = now or (lambda: datetime.now().astimezone())

    def _file(self, kind: str, day: str) -> Path:
        return self.root / kind / f"{day}.jsonl"

    def _read_day(self, kind: str, day: str) -> list[dict[str, Any]]:
        try:
            text = self._file(kind, day).read_text(encoding="utf-8")
        except OSError:
            return []
        out = []
        for line in text.splitlines():
            try:
                row = json.loads(line)
            except ValueError:
                continue
            if isinstance(row, dict):
                out.append(row)
        return out

    def days(self, kind: str) -> list[str]:
        where = self.root / kind
        return sorted(f.stem for f in where.glob("*.jsonl")) if where.exists() else []

    def kinds(self) -> list[str]:
        return sorted(p.name for p in self.root.iterdir() if p.is_dir()) if self.root.exists() else []

    def read(self, kind: str, since: date, until: date, model: str | None = None) -> list[dict[str, Any]]:
        """The rows of [kind] whose day is from [since] to [until], of one [model] or of all, oldest first."""
        rows = [r for d in self.days(kind) if since.isoformat() <= d <= until.isoformat() for r in self._read_day(kind, d)]
        return sorted((r for r in rows if model is None or r.get("model") == model), key=lambda r: (r["start"], r.get("model", "")))

    def replace(self, kind: str, model: str, since: datetime, until: datetime, rows: list[dict[str, Any] | Row]) -> int:
        """[model]'s rows of [kind] that start from [since] to before [until] become [rows]: the old ones go, other
        models' rows and the rows outside the range stay. Every row is checked first and must be of this kind and model
        and start in the range; nothing is written when one does not. Returns how many rows were written."""
        if until < since:
            raise InferredError("until comes before since")
        stamp = self.now().isoformat(timespec="seconds")
        checked: dict[str, list[dict[str, Any]]] = {}
        for raw in rows:
            try:
                row = raw if isinstance(raw, Row) else Row.model_validate(raw)
            except ValidationError as error:
                raise InferredError(str(error.errors()[0].get("msg"))) from None
            if row.kind != kind or row.model != model:
                raise InferredError(f"a row of {row.kind} by {row.model} given as {kind} by {model}")
            if not since <= row.start < until:
                raise InferredError(f"a row starting {row.start.isoformat()} is outside the range")
            kept = row.model_dump(mode="json", exclude_none=True)
            kept.setdefault("at", stamp)
            checked.setdefault(row_day(kept), []).append(kept)

        def replaced(r: dict[str, Any]) -> bool:
            try:
                return r.get("model") == model and since <= datetime.fromisoformat(r["start"]) < until
            except (KeyError, TypeError, ValueError):
                return False

        written = 0
        day = since.date() - timedelta(days=1)  # a row's day is in its own offset, which may differ by a day
        while day <= until.date() + timedelta(days=1):
            name = day.isoformat()
            others = [r for r in self._read_day(kind, name) if not replaced(r)]
            fresh = checked.get(name, [])
            out = sorted(others + fresh, key=lambda r: (r["start"], r.get("model", "")))
            if out:
                write_atomic(self._file(kind, name), "".join(json.dumps(r, ensure_ascii=False) + "\n" for r in out))
            else:
                self._file(kind, name).unlink(missing_ok=True)
            written += len(fresh)
            day += timedelta(days=1)
        return written

    def delete_source(self, source: str) -> dict[str, int]:
        """Deletes every row of every kind that carries [source] (an import, learning/importer.py); what the learners
        inferred stays. Returns how many rows went, by kind."""
        gone: dict[str, int] = {}
        for kind in self.kinds():
            for day in self.days(kind):
                rows = self._read_day(kind, day)
                kept = [r for r in rows if r.get("source") != source]
                if len(kept) == len(rows):
                    continue
                if kept:
                    write_atomic(self._file(kind, day), "".join(json.dumps(r, ensure_ascii=False) + "\n" for r in kept))
                else:
                    self._file(kind, day).unlink(missing_ok=True)
                gone[kind] = gone.get(kind, 0) + len(rows) - len(kept)
        return gone

    def sweep(self) -> int:
        """Deletes the days older than `learning.inferred.retention_days`. Returns how many days went."""
        oldest = (self.now().date() - timedelta(days=self.settings.learning.inferred.retention_days)).isoformat()
        gone = 0
        for kind in self.kinds():
            for day in self.days(kind):
                if day < oldest:
                    self._file(kind, day).unlink(missing_ok=True)
                    gone += 1
        return gone
