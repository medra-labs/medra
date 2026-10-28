"""The one rule for a change the system wants to make to its own pieces: apply it, propose it, or refuse it.

Every tool that changes an agent or a skill goes through `decide_change`, with a test over every kind, every choice of
the person and every kind of caller (tests/test_adapt.py).
"""

from dataclasses import dataclass
from enum import StrEnum

from medra.harness.manifest import Permission


class Kind(StrEnum):
    NEW_AGENT = "new_agent"
    AGENT_INSTRUCTIONS = "agent_instructions"
    NEW_SKILL = "new_skill"
    SKILL_EDIT = "skill_edit"
    ROUTINE_EDIT = "routine_edit"  # a routine's prompt, what it reads and how it fills its app (wake/routines.py)


class Who(StrEnum):
    """Who may change a kind of piece: only the person, the system proposing, or the system changing it and telling."""

    FIXED = "fixed"
    PROPOSE = "propose"
    ADAPT = "adapt"


class CallerKind(StrEnum):
    CORE = "core"  # the agent that is always there (Medra)
    HIRE_OWN = "hire_own"  # a hire changing its own piece: its instructions, a skill only it uses, a new skill for itself
    HIRE = "hire"  # a hire changing anything else: another agent, a shared skill, a new agent
    OTHER = "other"  # not one of the person's agents: a sub-agent such as the app maker, an app, nobody


class Outcome(StrEnum):
    APPLY = "apply"
    PROPOSE = "propose"
    REFUSE = "refuse"


@dataclass(frozen=True)
class Verdict:
    outcome: Outcome
    # Why, as a key of `prompts.adapting_done`: applied, proposed, fixed, not_granted, not_theirs.
    reason: str


def decide_change(kind: Kind, who: Who, caller: CallerKind, permission: Permission) -> Verdict:
    """What happens to a change of [kind] when the person chose [who] for it, [caller] asks for it and the call's grant is
    [permission] (ask means the person already said yes to this call). In order: only the person's agents change pieces;
    a grant that denies refuses; `fixed` refuses; `propose` proposes; `adapt` applies, except that a hire applies by itself
    only what is its own and proposes the rest."""
    if caller is CallerKind.OTHER:
        return Verdict(Outcome.REFUSE, "not_theirs")
    if permission is Permission.DENY:
        return Verdict(Outcome.REFUSE, "not_granted")
    if who is Who.FIXED:
        return Verdict(Outcome.REFUSE, "fixed")
    if who is Who.PROPOSE or caller is CallerKind.HIRE:
        return Verdict(Outcome.PROPOSE, "proposed")
    return Verdict(Outcome.APPLY, "applied")
