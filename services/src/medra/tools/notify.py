"""The notify tool: an agent sends the person a notification on their phone (notify/book.py has the rule and the log)."""

from collections.abc import Callable
from typing import Any

from medra.harness.manifest import Effect, Permission, decide
from medra.harness.runs import CURRENT, ID
from medra.notify.book import NoticeBook, clip
from medra.notify.push import Pusher
from medra.settings import Settings
from medra.tools.registry import CALLING, Told, ToolEntry, define, says
from medra.wake.gate import Because
from medra.wake.turn import TURN
from medra.wake.waker import current_routine

OPENS = ("conversation", "app", "home")
IMPORTANCE = ("normal", "quiet")


def notify_tools(
    settings: Settings,
    book: NoticeBook,
    pusher: Pusher | None = None,
    conversation_exists: Callable[[str], bool] | None = None,
    app_exists: Callable[[str], bool] | None = None,
) -> list[ToolEntry]:
    """[conversation_exists] and [app_exists] check that what a tap opens is there, so the person never taps into nothing."""
    words = settings.prompts

    async def notify(args: dict[str, Any]) -> str:
        title = clip(args.get("title", ""), settings.notify_title_max_chars)
        line = clip(args.get("line", ""), settings.notify_line_max_chars)
        if not title:
            return "A notification needs a title."
        opens = args.get("opens") or "conversation"
        target = str(args.get("target") or "").strip()
        scope = CURRENT.get()
        if opens == "conversation":
            target = target or (scope.conversation if scope else "")
            if not target:
                # A turn that is not kept on the server (an old /chat request) has no conversation to open: the home it is.
                opens = "home"
            elif not ID.match(target) or (conversation_exists and not conversation_exists(target)):
                return f"There is no conversation {target}; leave target empty for this one."
        elif opens == "app":
            if not target or (app_exists and not app_exists(target)):
                return f"There is no app with the id {target or '(none)'}. Give the id of one of the person's apps."
        else:
            target = ""
        turn = TURN.get()
        most = settings.routines.turn.notify_max_per_run
        if turn is not None and turn.notified >= most:
            # A routine's run tells the person at most this often (wake/turn.py); the rest goes in its answer.
            why = words.notify_per_run.format(max=most)
            return Told(words.notify_held.format(why=why), facts={"title": title, "line": line, "sent": False, "reason": "per_run"})
        calling = CALLING.get()
        agent = calling.agent if calling else None
        agent_id = getattr(agent, "id", None)
        verdict = book.decide(
            agent=agent_id,
            because=Because.AGENT,
            enabled=settings.notify_enabled,
            has_agent=agent is not None,
            permission=decide(agent, entry.tool) if agent is not None else Permission.DENY,
            approved=bool(calling and calling.approved),
            muted=(book.muted(agent_id) or book.routine_muted(agent_id, current_routine.get())) if agent_id else False,
            sent_today=book.sent_today(agent_id) if agent_id else 0,
            cap=book.cap(agent_id) if agent_id else 0,
            context={"routine": current_routine.get(), "conversation": scope.conversation if scope else None, "run": scope.run if scope else None, "importance": args.get("importance") or "normal", "from": "notify"},
        )
        row = book.record(
            {
                "agent": agent_id,
                "title": title,
                "line": line,
                "opens": {"kind": opens, "id": target or None},
                "importance": args.get("importance") or "normal",
                "conversation": scope.conversation if scope else None,
                "run": scope.run if scope else None,
                "routine": current_routine.get(),
                "outcome": "sent" if verdict.send else "held",
                "reason": str(verdict.reason),
                "decision": verdict.decision,
            }
        )
        facts = {"id": row["id"], "title": title, "line": line, "sent": row.get("outcome") == "sent", "reason": row.get("reason")}
        # Read back from the log: what a phone will fetch is what the log says, not what was meant.
        if not verdict.send or row.get("outcome") != "sent":
            return Told(words.notify_held.format(why=words.notify_why.get(str(verdict.reason), str(verdict.reason))), facts=facts)
        if turn is not None:
            turn.notified += 1
        if pusher is not None:
            pusher.ping(book.endpoints())
        where = {"conversation": "this conversation" if target == (scope.conversation if scope else None) else f"the conversation {target}", "app": f"the app {target}", "home": "Medra's home"}[opens]
        return Told(words.notify_sent.format(title=title, opens=where), facts=facts)

    entry = define(
        "notify",
        {"en": "Sending you a notification", "es": "Enviándote una notificación"},
        "Send the person a notification on their phone: a short title, one line, and what a tap opens. Use it when something "
        "they would want to know now has happened, such as what a routine found; not for what you are already telling them in "
        "a conversation they are reading. Their quiet hours, a daily limit and their mute may hold it, and you are told so.",
        {
            "title": {"type": "string", "minLength": 1, "maxLength": 200, "description": "A few words that say what happened."},
            "line": {"type": "string", "maxLength": 1000, "description": "One sentence with the detail."},
            "opens": {"type": "string", "enum": list(OPENS), "description": "What a tap opens: this conversation (the default), an app, or Medra's home."},
            "target": {"type": "string", "maxLength": 80, "description": "The app's id when opens is app, or another conversation's id. Leave it out for this conversation or the home."},
            "importance": {"type": "string", "enum": list(IMPORTANCE), "description": "normal makes a sound; quiet only shows in the list. Normal is the default."},
        },
        Effect.WRITE,
        notify,
        ["title"],
        describe=says("notify", {}, ["title", "line"]),
    )
    return [entry]

