"""Moving the person's morning summary (morning.py) to a routine that fills "Tu día" (docs/plans/agent-filled-apps.md,
"Migration").

Run at every start, it does something only while the summary is on (`morning.on`, the person's choice in `morning.dir`)
and was not moved yet. Each step is recorded in `apps_dir/morning_migrated.json` as it is done, so a start cut in the
middle goes on from the step it reached and a start after the last step does nothing:

1. "Tu día", a filled app in the person's language with its widget on, at the home's size for it; or the one the home's
   defaults already made, when there is one.
2. A routine on `morning.agent` that fills it: at the person's time, notifying `always` when the summary notified and
   `never` when it did not, current until `morning.until`, reading what the summary read (the weather here, the apps
   for today and the away block always; the calendar when `morning.connectors`; last night's sleep when
   `morning.sleep_line`). Its prompt is `home.day_prompt`, with the person's own words for the summary after it when they
   had changed `prompts.morning`. A routine that cannot be turned on now is kept paused, never lost.
3. Every morning card kept in the day card folder, as a dated fill of the app, oldest first, with the card's screen kept
   beside its line. The cards stay where they are.
4. "Tu día" recorded as the home's day widget (apps/home.py), so the defaults make no second one.
5. The summary turned off, so it is not made twice.

Nothing is deleted: the choice, the cards and the state of the summary stay in their folders.
"""

import json
import logging
from datetime import date, datetime, time
from typing import Any

from medra.apps.book import AppBook
from medra.apps.home import HomeDefaults
from medra.atomic import write_atomic
from medra.morning import MorningBook
from medra.settings import PromptTexts, Settings
from medra.wake.routines import FillOptions, Routine, RoutineBook, RoutineChange, RoutineError, Schedule

log = logging.getLogger("medra")


def card_of_fill(fill: dict[str, Any], day: date) -> dict[str, Any]:
    """A fill as the day card the summary was: its screen kept from the summary, or one Text per section."""
    screen = fill.get("screen")
    if not isinstance(screen, str) or not screen:
        pieces = []
        for section in fill.get("sections") or []:
            body = section.get("text") or " ".join(str(section.get(k) or "") for k in ("value", "unit", "note")).strip() or ", ".join(section.get("items") or []) or section.get("caption") or ""
            pieces.append(f"{section.get('title')}: {body}" if section.get("title") else str(body))
        names = [f"t{i}" for i in range(len(pieces))] or ["t0"]
        pieces = pieces or [str(fill.get("line") or "")]
        screen = "\n".join([f"root = Reply([{', '.join(names)}])", *(f"{n} = Text({json.dumps(p, ensure_ascii=False)})" for n, p in zip(names, pieces, strict=False))])
    return {"date": day.isoformat(), "agent": fill.get("agent"), "kind": "morning", "screen": screen, "line": fill.get("line", ""), "created_at": fill.get("made_at"), "tools_used": fill.get("tools_used", [])}


def _clock(text: str) -> time:
    hours, minutes = text.split(":")
    return time(int(hours), int(minutes))


class MorningMove:
    def __init__(self, settings: Settings, apps: AppBook, routines: RoutineBook, home: HomeDefaults, morning: MorningBook):
        self.settings = settings
        self.apps = apps
        self.routines = routines
        self.home = home
        self.morning = morning
        self.file = settings.apps_dir / "morning_migrated.json"

    def done(self) -> dict[str, Any]:
        try:
            found = json.loads(self.file.read_text())
        except (OSError, ValueError):
            return {}
        return found if isinstance(found, dict) else {}

    def _keep(self, **step: Any) -> dict[str, Any]:
        kept = {**self.done(), **step}
        write_atomic(self.file, json.dumps(kept, indent=2, ensure_ascii=False) + "\n")
        return kept

    def due(self) -> bool:
        """Whether there is a summary to move: on, and not moved to the end yet."""
        m = self.settings.morning
        return m.move_to_day and m.enabled and not self.done().get("finished") and bool(self.morning.choice().get("on"))

    def run(self, now: datetime) -> dict[str, Any] | None:
        """Moves the summary, step by step, and gives back what it made; None when there was nothing to move."""
        if not self.due():
            return None
        choice = self.morning.choice()
        language = self.apps.language(choice.get("language") or self.settings.language)
        done = self.done()
        app_id = done.get("app") or self._app(language)
        done = self._keep(app=app_id)
        routine = self._routine(app_id, choice, language) if not done.get("routine") else self.routines.get(done["routine_agent"], done["routine"])
        done = self._keep(routine=routine.id, routine_agent=routine.agent, routine_paused=routine.paused)
        if "cards" not in done:
            done = self._keep(cards=self._cards(app_id, routine))
        self.home.record("day", app_id)
        self.morning.choose({"on": False})
        return self._keep(finished=now.isoformat(timespec="seconds"))

    def _app(self, language: str) -> str:
        day = self.home.made().get("day")
        if day:
            try:
                self.apps.instance(day)
                return day
            except Exception:
                pass
        made = self.apps.create("filled", {"what": self.home.name("day", language)}, widget=True, lang=language, strict=True)
        spec = next((w for w in self.settings.home.widgets if w.key == "day"), None)
        if spec is not None:
            self.apps.change_widget(made["id"], "main", {"columns": spec.columns, "rows": spec.rows, "background": spec.background, "tap": spec.tap})
        return made["id"]

    def _prompt(self) -> str:
        prompt = self.settings.home.day_prompt
        mine = self.settings.prompts.morning
        if mine.strip() != PromptTexts.model_fields["morning"].default.strip():
            prompt += "\n\nWhat the person asked of their morning summary before, in their words:\n" + mine.strip()
        return prompt

    def _routine(self, app_id: str, choice: dict[str, Any], language: str) -> Routine:
        """The routine that fills [app_id] the way the summary was made. One that fills it already (the home's defaults)
        takes the summary's time, prompt, reads and notification instead of a second one being made."""
        m = self.settings.morning
        reads = ["weather_here", "apps_today", "away_block"] + (["calendar_today"] if m.connectors else []) + (["sleep_last_night"] if m.sleep_line else [])
        change = RoutineChange(
            name=self.home.name("day", language),
            prompt=self._prompt(),
            schedule=Schedule(kind="day", at=choice["at"]),
            fills=app_id,
            reads=reads,
            fill=FillOptions(notify="always" if choice.get("notify") else "never", until=m.until),
        )
        existing = next(iter(self.routines.filling(app_id)), None)

        def keep(change: RoutineChange) -> Routine:
            if existing is None:
                return self.routines.create(m.agent, change)
            # The routine the defaults made keeps its name; the rest is the summary's.
            return self.routines.update(existing.agent, existing.id, RoutineChange.model_validate(change.model_dump(exclude_unset=True, exclude={"name"})))

        try:
            return keep(change)
        except RoutineError as error:
            # It cannot be turned on now (something it needs is missing): kept paused, for the person to turn on.
            log.warning("the morning routine is kept paused: %s", error)
            return keep(change.model_copy(update={"paused": True}))

    def today_card(self, day: date) -> dict[str, Any] | None:
        """For a phone that still asks for the day card (/proactive/today): today's fill of the moved "Tu día" as the card
        the summary was, or None when it is not written yet. Goes with the day card, once the phone draws the widget."""
        app_id = self.done().get("app") if self.done().get("finished") else None
        if not app_id:
            return None
        found = [f for f in self.apps.fills_of(app_id) if str(f.get("for") or "").startswith(day.isoformat())]
        return card_of_fill(found[-1], day) if found else None

    def _cards(self, app_id: str, routine: Routine) -> int:
        """Every morning card in the day card folder, as a fill of [app_id], oldest first. Returns how many."""
        folder = self.settings.proactive_dir
        cards = []
        for file in sorted(folder.glob("*.json")) if folder.exists() else []:
            try:
                card = json.loads(file.read_text())
                day = date.fromisoformat(file.stem)
            except (OSError, ValueError):
                continue
            if isinstance(card, dict) and card.get("kind") == "morning" and isinstance(card.get("screen"), str):
                cards.append((day, card))
        fills = []
        for day, card in cards:
            made = str(card.get("created_at") or datetime.combine(day, _clock(self.morning.choice()["at"])).isoformat())
            until = datetime.combine(day, _clock(self.settings.morning.until))
            try:
                zone = datetime.fromisoformat(made).tzinfo
            except ValueError:
                zone = None
            line = str(card.get("line") or "")
            fills.append({
                "sections": [{"key": "summary", "title": "", "kind": "line", "text": line}] if line else [],
                "line": line,
                "for": f"{day.isoformat()} morning",
                "valid_until": until.replace(tzinfo=zone).isoformat(timespec="minutes"),
                "routine": routine.id,
                "agent": routine.agent,
                "made_at": made,
                "tools_used": list(card.get("tools_used") or []),
                # The summary's own screen, as it was shown; kept with the fill so its history keeps every word.
                "screen": card["screen"],
                "migrated_from": f"proactive/{day.isoformat()}.json",
            })
        if fills:
            self.apps.fills.update(app_id, lambda data: {**data, "fills": sorted(fills + data["fills"], key=lambda f: str(f.get("made_at") or ""))})
        return len(fills)
