"""Steps on the phone (docs/PLATFORM.md, "Routines for many people", "Steps on the phone").

A `phone` step is one row of `PHONE_STEPS`, a closed table of quiet actions that need no screen and no tap: Do not
disturb, the ringer, a stream's volume, a notice with up to two buttons, ringing as an alarm until stopped, and saying a
text aloud. Each row says its arguments, which of them may hold a value (`{{trigger.*}}`, `{{read.*}}`), what Android
must allow (the ids of NEEDS in wake/admit.py, as the phone reports them), whether it changes a setting that "Al
terminar" puts back, and whether doing it twice is the same as once.

A routine with a phone step runs on the server, which leads: `PhoneSteps.run` keeps the step for the phone, tells it
with a push ("check now") and waits for its answer. The phone fetches what waits (`GET /routines/phone-steps`), does
each, reads the new state back and answers `{done, read}` or `{done: false, why}` (`POST /routines/phone-steps/{id}`).
The server takes `done` only when what was read is what was asked (`as_asked`). Without push the phone fetches with its
background pass, so the step waits longer and the card says it may be late.

"Al terminar" is one rule for every setting, `restore_plan`: when a held trigger ("Mientras") ends, each setting the
routine changed goes back to what it was before the first routine changed it, once the last routine holding it ends,
and only if it still reads what Medra set it to (the person did not change it by hand meanwhile). The phone does the
put-back as one more step (`restore`) with the value it must still read; tests/test_phone_steps.py walks every setting.
"""

import asyncio
import json
import logging
import re
import secrets
from collections.abc import Awaitable, Callable
from dataclasses import asdict, dataclass
from datetime import datetime, timedelta
from pathlib import Path
from typing import Any

from medra.atomic import write_atomic

log = logging.getLogger("medra")

STREAMS: tuple[str, ...] = ("alarm", "music", "ring", "notification")
RINGER_MODES: tuple[str, ...] = ("normal", "vibrate", "silent")
# What Do not disturb reads as on the phone: Android's interruption filters, by name.
DND_FILTERS: tuple[str, ...] = ("all", "priority", "alarms", "none")
# What a notice's button does: answer the run ("Hecho") or open one of the person's apps.
BUTTONS: tuple[str, ...] = ("done", "open")
PACKAGE = re.compile(r"^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+$")
# The put-back of a setting, sent by the server when a held trigger ends. Not a step a routine writes.
RESTORE = "restore"


@dataclass(frozen=True)
class PhoneStepKind:
    """One row of PHONE_STEPS. [args] are the arguments it takes, [required] the ones it must have, [texts] the ones that
    may hold a value; [needs] what Android must allow for any step of the kind; [setting] whether it changes a setting
    "Al terminar" puts back; [idempotent] whether a run cut while doing it may do it again."""

    action: str
    args: tuple[str, ...]
    required: tuple[str, ...]
    texts: tuple[str, ...]
    needs: tuple[str, ...]
    setting: bool
    idempotent: bool


PHONE_STEPS: dict[str, PhoneStepKind] = {
    row.action: row
    for row in (
        PhoneStepKind("dnd", ("on",), ("on",), (), ("dnd_access",), True, True),
        PhoneStepKind("ringer", ("mode",), ("mode",), (), (), True, True),
        PhoneStepKind("volume", ("stream", "level"), ("stream", "level"), (), (), True, True),
        PhoneStepKind("notice", ("title", "text", "buttons"), ("text",), ("title", "text"), ("post_notifications",), False, False),
        PhoneStepKind("ring", ("label",), (), ("label",), ("exact_alarms", "full_screen"), False, False),
        PhoneStepKind("speak", ("text", "language"), ("text",), ("text",), (), False, False),
    )
}


def check_phone(action: str | None, args: dict[str, Any]) -> None:
    """What a phone step's [args] must be for its [action], whatever the settings. Raises ValueError with what is wrong.
    The limits that are settings (a text's length, how many buttons) are checked with the routine (steps.validate)."""
    if action not in PHONE_STEPS:
        raise ValueError(f"a phone step's action is one of {', '.join(PHONE_STEPS)}")
    row = PHONE_STEPS[action]
    wrong = sorted(set(args) - set(row.args))
    if wrong:
        raise ValueError(f"a {action} step does not take {', '.join(wrong)}")
    missing = [a for a in row.required if a not in args]
    if missing:
        raise ValueError(f"a {action} step needs {', '.join(missing)}")
    for name in row.texts:
        if name in args and not isinstance(args[name], str):
            raise ValueError(f"{name} is a text")
    if action == "dnd" and not isinstance(args["on"], bool):
        raise ValueError("on is true or false")
    if action == "ringer" and args["mode"] not in RINGER_MODES:
        raise ValueError(f"mode is one of {', '.join(RINGER_MODES)}")
    if action == "volume":
        if args["stream"] not in STREAMS:
            raise ValueError(f"stream is one of {', '.join(STREAMS)}")
        level = args["level"]
        if isinstance(level, bool) or not isinstance(level, int) or not 0 <= level <= 100:
            raise ValueError("level is a whole number from 0 to 100, in percent of the stream's loudest")
    if action == "speak" and "language" in args and not re.fullmatch(r"[a-z]{2,3}(-[A-Za-z0-9]{2,8})*", str(args["language"])):
        raise ValueError("language is a language tag, such as es or es-ES")
    if action == "notice":
        buttons = args.get("buttons", [])
        if not isinstance(buttons, list):
            raise ValueError("buttons is a list")
        for button in buttons:
            if not isinstance(button, dict) or set(button) - {"label", "does", "app"} or not isinstance(button.get("label"), str) or not button["label"].strip():
                raise ValueError("a button has a label, what it does (done or open) and, to open one, the app")
            if button.get("does") not in BUTTONS:
                raise ValueError(f"a button does one of {', '.join(BUTTONS)}")
            if button["does"] == "open" and not PACKAGE.match(str(button.get("app") or "")):
                raise ValueError("a button that opens an app names the app's package, such as com.google.android.apps.maps")
            if button["does"] == "done" and "app" in button:
                raise ValueError("only a button that opens an app names one")
            if "{{" in button["label"] or "{{" in str(button.get("app") or ""):
                raise ValueError("a button's label and app are written out, never a value")


def check_limits(action: str | None, args: dict[str, Any], limits: Any) -> None:
    """The limits of `routines.phone` on a phone step: a text's length, a title's, how many buttons and a label's length."""
    if action in ("notice", "speak") and len(str(args.get("text") or "")) > limits.text_max_chars:
        raise ValueError(f"the text is at most {limits.text_max_chars} characters")
    if len(str(args.get("title") or args.get("label") or "")) > limits.title_max_chars:
        raise ValueError(f"the title is at most {limits.title_max_chars} characters")
    buttons = args.get("buttons") or []
    if len(buttons) > limits.buttons_max:
        raise ValueError(f"a notice has at most {limits.buttons_max} buttons")
    if any(len(b["label"]) > limits.button_max_chars for b in buttons):
        raise ValueError(f"a button's label is at most {limits.button_max_chars} characters")


def needs_of_step(action: str, args: dict[str, Any]) -> tuple[str, ...]:
    """What Android must allow for one phone step: its row's needs and, for the ringer, Do not disturb access to make it
    silent (Android ties silence to Do not disturb)."""
    extra = ("dnd_access",) if action == "ringer" and args.get("mode") == "silent" else ()
    return tuple(dict.fromkeys((*PHONE_STEPS[action].needs, *extra)))


def setting_of(action: str, args: dict[str, Any]) -> str | None:
    """The setting a step changes, as "Al terminar" names it ("dnd", "ringer", "volume.alarm"), or None."""
    if action == "volume":
        return f"volume.{args.get('stream')}"
    return action if PHONE_STEPS.get(action) and PHONE_STEPS[action].setting else None


def index_of(level: int, most: int) -> int:
    """A level in percent as the stream's own step, out of [most], halves rounded up: the phone does the same
    (PhoneSteps.kt, indexOf)."""
    return (max(0, min(100, level)) * most * 2 + 100) // 200


def as_asked(action: str, args: dict[str, Any], read: dict[str, Any]) -> bool:
    """Whether what the phone read back after a step is what the step asked for: one function over every action."""
    value = read.get("value")
    if action == "dnd":
        return value in DND_FILTERS and (value != "all") == bool(args.get("on"))
    if action == "ringer":
        return value == args.get("mode")
    if action == "volume":
        most = read.get("max")
        return isinstance(most, int) and most > 0 and value == index_of(int(args.get("level", -1)), most)
    if action == "notice":
        return read.get("posted") is True
    if action == "ring":
        return read.get("ringing") is True
    if action == "speak":
        return read.get("spoken") is True
    if action == RESTORE:
        return read.get("left") is True or value == args.get("to")
    return False


# --- "Al terminar" -------------------------------------------------------------------------------------------------------


@dataclass(frozen=True)
class Hold:
    """A setting some routines changed while their trigger lasts: what it was before the first changed it, what Medra
    last set it to, and the routines holding it, oldest first."""

    before: Any
    set_to: Any
    holders: tuple[str, ...]


@dataclass(frozen=True)
class Restore:
    """Put [setting] back to [to], only while it still reads [unless] (what Medra set): anything else, the person
    changed it by hand and it stays as they set it."""

    setting: str
    to: Any
    unless: Any


def hold(holds: dict[str, Hold], setting: str, routine: str, before: Any, set_to: Any) -> dict[str, Hold]:
    """[holds] after [routine] changed [setting] from [before] to [set_to]. A setting already held keeps its first
    [before]: it goes back to what it was before the first routine."""
    old = holds.get(setting)
    if old is None:
        return {**holds, setting: Hold(before, set_to, (routine,))}
    holders = old.holders if routine in old.holders else (*old.holders, routine)
    return {**holds, setting: Hold(old.before, set_to, holders)}


def restore_plan(holds: dict[str, Hold], routine: str) -> tuple[dict[str, Hold], list[Restore]]:
    """The one rule for every phone setting when [routine]'s held trigger ends: the holds left, and what goes back. A
    setting another routine still holds stays; the last one to end puts it back to the value before the first."""
    left: dict[str, Hold] = {}
    back: list[Restore] = []
    for setting, held in holds.items():
        if routine not in held.holders:
            left[setting] = held
            continue
        others = tuple(r for r in held.holders if r != routine)
        if others:
            left[setting] = Hold(held.before, held.set_to, others)
        else:
            back.append(Restore(setting, held.before, held.set_to))
    return left, back


# --- how the card says it ----------------------------------------------------------------------------------------------


def phone_line(action: str | None, args: dict[str, Any], settings: Any, language: str | None) -> str:
    """The line of a phone step on the card and in its runs, in the person's words (`routines.words`)."""
    from medra.wake.triggers import words_of

    w = words_of(settings, language)
    if action == "dnd":
        return w["step.dnd.on" if args.get("on") else "step.dnd.off"]
    if action == "ringer":
        return w[f"step.ringer.{args.get('mode')}"]
    if action == "volume":
        return w["step.volume"].format(stream=w.get(f"stream.{args.get('stream')}", str(args.get("stream"))), level=args.get("level"))
    if action == "notice":
        return w["step.notice"].format(text=args.get("text", ""))
    if action == "speak":
        return w["step.speak"].format(text=args.get("text", ""))
    if action == "ring":
        return w["step.ring"]
    return w.get(f"step.{action}", str(action))


def touched(action: str | None, settings: Any, language: str | None) -> str:
    """What a phone step changes, for the card's "Cambiará"."""
    from medra.wake.triggers import words_of

    return words_of(settings, language).get(f"touch.{action}", str(action))


# --- the server's side -------------------------------------------------------------------------------------------------


class PhoneStepError(Exception):
    """What the phone sent cannot be taken. The message is safe to show."""

    def __init__(self, message: str, status: int = 400):
        super().__init__(message)
        self.status = status


class PhoneSteps:
    """The phone steps that wait for the phone, the settings held for "Al terminar", and the notices whose «Hecho» answers
    a run, each in its own file in the wake folder so a restart keeps them. [ping] tells the phone "check now" (push);
    [pushed] says whether push is set up; [holding] whether a routine's held trigger lasts now; [tapped] keeps a «Hecho»
    in its run (RunStore.keep_tap)."""

    def __init__(
        self,
        settings: Any,
        now: Callable[[], datetime],
        ping: Callable[[], None] = lambda: None,
        pushed: Callable[[], bool] = lambda: False,
        holding: Callable[[str], bool] = lambda routine: False,
        tapped: Callable[[str, int, str], None] | None = None,
    ):
        self.settings = settings
        self.now = now
        self.ping = ping
        self.pushed = pushed
        self.holding = holding
        self.tapped = tapped
        self._answers: dict[str, asyncio.Future] = {}

    @property
    def folder(self) -> Path:
        return Path(self.settings.wake_dir)

    def _read(self, name: str) -> dict[str, Any]:
        try:
            found = json.loads((self.folder / name).read_text())
        except (OSError, ValueError):
            return {}
        return found if isinstance(found, dict) else {}

    def _write(self, name: str, data: dict[str, Any]) -> None:
        write_atomic(self.folder / name, json.dumps(data, ensure_ascii=False, indent=1))

    # --- what waits -------------------------------------------------------------------------------------------------

    def _valid(self, row: dict[str, Any]) -> bool:
        try:
            return self.now() < datetime.fromisoformat(str(row.get("until")))
        except ValueError:
            return False

    def pending(self) -> list[dict[str, Any]]:
        """What the phone should do now, oldest first, as it is sent: id, action, args, and the run it belongs to."""
        rows = self._read("phone_steps.json")
        gone = [k for k, r in rows.items() if not self._valid(r)]
        if gone:
            self._write("phone_steps.json", {k: r for k, r in rows.items() if k not in gone})
        keep = ("id", "action", "args", "run", "routine", "at")
        return [{k: r.get(k) for k in keep} for r in sorted((r for k, r in rows.items() if k not in gone), key=lambda r: str(r.get("at")))]

    def _add(self, row: dict[str, Any]) -> None:
        rows = self._read("phone_steps.json")
        rows[row["id"]] = row
        self._write("phone_steps.json", rows)

    def _take(self, step_id: str) -> dict[str, Any] | None:
        rows = self._read("phone_steps.json")
        row = rows.pop(step_id, None)
        if row is not None:
            self._write("phone_steps.json", rows)
        return row

    def wait_seconds(self, given: float | None) -> float:
        """How long a step waits for the phone: its own timeout, else the answer's seconds with push, or the minutes the
        phone's background pass may take without it."""
        p = self.settings.routines.phone
        if given is not None:
            return given
        return p.answer_seconds if self.pushed() else p.no_push_minutes * 60

    async def run(self, routine: Any, run: dict[str, Any], index: int, action: str, args: dict[str, Any], timeout: float | None) -> tuple[bool, str | None, dict[str, Any] | None]:
        """Sends one step to the phone and waits for its answer: (done, why not, what the phone read). A setting changed
        while the routine's held trigger lasts, for a routine with `restore`, is held for "Al terminar"."""
        wait = self.wait_seconds(timeout)
        now = self.now()
        step_id = "p" + secrets.token_hex(6)
        row = {
            "id": step_id,
            "action": action,
            "args": args,
            "run": run.get("id"),
            "index": index,
            "routine": routine.id,
            "restore": bool(getattr(routine, "restore", False)),
            "at": now.isoformat(timespec="seconds"),
            "until": (now + timedelta(seconds=wait)).isoformat(timespec="seconds"),
        }
        answer: asyncio.Future = asyncio.get_running_loop().create_future()
        self._answers[step_id] = answer
        self._add(row)
        self.ping()
        try:
            body = await asyncio.wait_for(answer, wait)
        except TimeoutError:
            self._take(step_id)
            return False, f"the phone did not answer in {wait:g} s", None
        finally:
            self._answers.pop(step_id, None)
        read = body.get("read") if isinstance(body.get("read"), dict) else None
        if not body.get("done"):
            return False, str(body.get("why") or "the phone could not do it")[:300], read
        return True, None, read

    def answer(self, step_id: str, body: Any) -> dict[str, Any]:
        """The phone's answer to one step: `{done: true, read}` or `{done: false, why}`. A `done` whose reading is not what
        was asked is taken as not done. What the run waits for hears it; a put-back is logged."""
        if not isinstance(body, dict) or not isinstance(body.get("done"), bool):
            raise PhoneStepError("an answer says done, true or false")
        read = body.get("read")
        if read is not None and (not isinstance(read, dict) or len(json.dumps(read)) > 2000):
            raise PhoneStepError("read is what the phone read back, as an object")
        row = self._take(step_id)
        if row is None:
            raise PhoneStepError("no step waits under that id", 404)
        action = str(row["action"])
        done = body["done"] and read is not None and as_asked(action, row["args"], read)
        taken = {"done": done, "read": read} if done else {"done": False, "why": body.get("why") or ("the phone read back something else" if body["done"] else None), "read": read}
        if done and action != RESTORE and row.get("restore") and setting_of(action, row["args"]) and read.get("before") is not None and self.holding(str(row["routine"])):
            self._hold(str(row["routine"]), str(setting_of(action, row["args"])), read)
        if done and action == "notice":
            self._remember_notice(step_id, row)
        if action == RESTORE:
            log.info("phone setting %s %s", row["args"].get("setting"), "left as the person set it" if (read or {}).get("left") else ("put back" if done else f"not put back: {taken.get('why')}"))
        waiting = self._answers.get(step_id)
        if waiting is not None and not waiting.done():
            waiting.set_result(taken)
        return {"taken": True, "done": done}

    # --- "Al terminar" -----------------------------------------------------------------------------------------------

    def holds(self) -> dict[str, Hold]:
        return {k: Hold(v.get("before"), v.get("set_to"), tuple(v.get("holders") or ())) for k, v in self._read("phone_holds.json").items() if isinstance(v, dict)}

    def _keep_holds(self, holds: dict[str, Hold]) -> None:
        self._write("phone_holds.json", {k: asdict(v) for k, v in holds.items()})

    def _hold(self, routine: str, setting: str, read: dict[str, Any]) -> None:
        self._keep_holds(hold(self.holds(), setting, routine, read.get("before"), read.get("value")))

    def ended(self, routine: str) -> list[Restore]:
        """[routine]'s held trigger ended: what goes back (restore_plan) is sent to the phone, each as a put-back that
        waits for it up to `routines.phone.restore_hours`."""
        left, back = restore_plan(self.holds(), routine)
        self._keep_holds(left)
        now = self.now()
        for item in back:
            step_id = "p" + secrets.token_hex(6)
            self._add(
                {
                    "id": step_id,
                    "action": RESTORE,
                    "args": {"setting": item.setting, "to": item.to, "unless": item.unless},
                    "run": None,
                    "index": None,
                    "routine": routine,
                    "restore": False,
                    "at": now.isoformat(timespec="seconds"),
                    "until": (now + timedelta(hours=self.settings.routines.phone.restore_hours)).isoformat(timespec="seconds"),
                }
            )
        if back:
            self.ping()
        return back

    # --- «Hecho» ------------------------------------------------------------------------------------------------------

    def _remember_notice(self, step_id: str, row: dict[str, Any]) -> None:
        kept = self._read("phone_notices.json")
        kept[step_id] = {"run": row.get("run"), "index": row.get("index"), "at": row.get("at")}
        most = self.settings.routines.phone.notices_keep
        if len(kept) > most:
            kept = dict(sorted(kept.items(), key=lambda kv: str(kv[1].get("at")))[-most:])
        self._write("phone_notices.json", kept)

    def done(self, step_id: str) -> dict[str, Any]:
        """The person tapped «Hecho» on a notice: it answers the run the notice came from."""
        found = self._read("phone_notices.json").get(step_id)
        if found is None or not found.get("run"):
            raise PhoneStepError("no notice is known under that id", 404)
        at = self.now().isoformat(timespec="seconds")
        if self.tapped is not None:
            self.tapped(str(found["run"]), int(found.get("index") or 0), at)
        return {"taken": True, "run": found["run"], "at": at}

    # --- calendar events that last ------------------------------------------------------------------------------------

    async def follow_calendar(self, routines: Callable[[], list[Any]], ongoing: Callable[[Any], bool], sleep: Callable[[float], Awaitable[None]] = asyncio.sleep) -> None:
        """A held calendar trigger ends when its event ends: looked at every `routines.phone.check_seconds`, and a routine
        whose event was on and is no longer ends (`ended`). [ongoing] says whether a routine's held calendar event is on now."""
        on: set[str] = set()
        while True:
            try:
                now_on = {r.id for r in routines() if getattr(r, "restore", False) and ongoing(r)}
                for routine in on - now_on:
                    self.ended(routine)
                on = now_on
            except Exception:
                log.exception("following the calendar's held routines failed")
            await sleep(self.settings.routines.phone.check_seconds)


def calendar_ongoing(routine: Any, events: list[dict[str, Any]], now: datetime) -> bool:
    """Whether an event a held calendar trigger of [routine] names is on at [now]."""
    from medra.wake.triggers import _matches, _moment, triggers_of

    for trigger in triggers_of(routine):
        if trigger.kind != "calendar" or not trigger.held:
            continue
        for event in events:
            if not _matches(event, trigger.match):
                continue
            begins, ends = _moment(event.get("start"), now.tzinfo), _moment(event.get("end") or event.get("start"), now.tzinfo)
            if begins is not None and ends is not None and begins <= now < ends:
                return True
    return False


def add_phone_step_routes(app: Any, steps: PhoneSteps, authorize: Callable[..., Any]) -> None:
    """GET /routines/phone-steps, POST /routines/phone-steps/{id} and POST /routines/phone-steps/{id}/done."""
    from fastapi import Body, Depends, HTTPException

    @app.get("/routines/phone-steps", dependencies=[Depends(authorize)])
    async def phone_steps_pending() -> dict[str, Any]:
        """The routines' steps that wait for the phone: each with its id, action and arguments."""
        return {"steps": steps.pending()}

    @app.post("/routines/phone-steps/{step_id}", dependencies=[Depends(authorize)])
    async def phone_step_answer(step_id: str, body: dict[str, Any] = Body(...)) -> dict[str, Any]:
        """The phone did a step and read it back: `{done, read}` or `{done: false, why}`."""
        try:
            return steps.answer(step_id, body)
        except PhoneStepError as error:
            raise HTTPException(error.status, str(error)) from error

    @app.post("/routines/phone-steps/{step_id}/done", dependencies=[Depends(authorize)])
    async def phone_step_done(step_id: str) -> dict[str, Any]:
        """The person tapped «Hecho» on a routine's notice."""
        try:
            return steps.done(step_id)
        except PhoneStepError as error:
            raise HTTPException(error.status, str(error)) from error
