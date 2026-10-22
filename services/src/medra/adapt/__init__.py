"""The system changing its own pieces, under the person's setting (docs/DECISIONS.md, "What comes after the pieces, and
how" and "Everything is a setting").

Four kinds of change: a new agent, an agent's instructions, a new skill and a skill edited. Each has the second dial of a
setting, who may change it: `fixed` (only the person), `propose` (an agent proposes, the person decides) or `adapt` (an
agent changes it and tells the person). `rule.decide_change` is the one function that turns the kind, the person's choice,
who calls and the call's grant into apply, propose or refuse. `book.ChangeBook` keeps every proposal and change with its
diff and reason, a history per agent and per skill with undo to any earlier version, and never deletes anything: an agent
made this way and then undone is let go and archived, a skill is archived.
"""
