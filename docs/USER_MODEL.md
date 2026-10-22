# The user model

How Medra comes to know the person, and how what it knows reaches every agent. The first layer exists today: the profile.
The rest is the plan it was built for, so that adding a layer adds data and does not change how the profile works.
Decisions are in `DECISIONS.md` ("A first, basic personalization", "Learning from the person").

## Three layers

1. **What the person says.** The profile, shown as Personalización: name, how they want to be addressed, language, a
   base style (warm, professional, direct, explanatory, with humour), how long and how visual they like answers, and two
   texts of their own: what Medra should know about them and how they want it to answer. Built
   (`services/src/medra/profile.py`).
2. **What Medra learns from what they do.** The same preferences, and later others, with a value guessed from
   behaviour and a confidence. Not built; the data model has room for it.
3. **A wider model.** What to show and when, how the interface looks, how much each agent may do alone. It is the
   learning described in `DECISIONS.md` under "Learning from the person", and it uses the same store and the same way
   into the prompt where a preference is about words, and settings of the phone where it is about the interface.

Each layer only adds. The person's word always wins over anything learned.

## One store

Everything lives on the person's server, in one file (`profile_file`). Each preference is a named, typed setting
(`profile_preferences`) with a default, and is kept in layers:

```json
{
  "preferences": {
    "style": {
      "person":  {"value": "warm", "changed": "2026-10-20T21:10:00+02:00"},
      "learned": {"value": "playful", "confidence": 0.6, "changed": "2026-11-02T09:00:00+01:00"}
    }
  },
  "proposals": [
    {"id": "a1b2c3d4", "preference": "length", "value": "short", "confidence": 0.7,
     "reason": "You cut most long answers short.", "made": "...", "state": "proposed"}
  ]
}
```

The value that counts is the person's when there is one, then the learned one, then the default. A row says which it
is (`source`: `person`, `learned`, `default`), how sure (`confidence`: 1 for the person, the learner's own for a learned
value, none for a default) and when it changed. Forgetting the person's value lets the learned one, or the default, count
again.

## What will be learned, and from where

The signals are the ones `DECISIONS.md` already names, taken from what the person does and never asked for:

- **Length.** Answers they scroll past or cut short, against answers they read to the end or ask to expand.
- **How visual.** Screens they open and use, against screens they skip to read the text, or ask "just tell me".
- **Style.** Rephrasings they ask for ("shorter", "less formal"), and edits to what an agent wrote for them.
- **Language.** The language they write in, over many conversations, when the profile says nothing.
- **What to show and when** (layer 3). Accepting, dismissing, undoing (the strongest negative) and how long a card is
  looked at, counted per kind of suggestion and context before any model, as the learning decision says.

A learner starts as counts, kept apart from the profile. It writes only through `Profile.propose` (or, once the person
allows quiet changes, `Profile.learn`), so the rules about who wins live in one place.

## Proposed before it applies

A learned value does not change anything until the person accepts it. The learner calls `propose(preference, value,
confidence, reason)`; the same open proposal is not made twice. The person sees it with its reason and accepts or
dismisses it (`POST /profile/proposals/{id}/accept` or `/dismiss`). Accepted, the value becomes theirs (`source:
person`, with `via: proposal:<id>` in the file, so it can be traced). Dismissed, nothing changes, and the proposal stays
in the file, so the learner can see it was turned down.

Quiet changes come later, and only if the person turns them on: then a small, reversible change is kept as `learned`,
counts only where the person said nothing, and is shown on the profile as "Learned · <value>", where it can be changed or
removed. How loudly a change is announced is its own setting, as the learning decision says.

## Into every prompt, through one function

`profile_prompt(settings, role)` turns the profile into a few sentences of guidance, never a list of rules, and says
nothing for a preference that is empty. With Jose's profile it reads:

> From the profile the person keeps for you: Their name is José. They like to be addressed as Jose, de tú. They speak
> Español: use it unless they write to you in another language. Talk to them warmly and closely, as someone who knows
> them would. They like their answers short and with a picture or a figure where it helps. What they want you to know
> about them: Estudio DAW y entreno por las mañanas. Take it as how they like things, not as rules; what they ask now
> comes first.

Every turn's prompt is made in `system_prompt` (`harness/loop.py`), which calls it with the role the turn runs as: the
general agent and every hired agent (`agent:<id>`), routines and wakes (`routines`), the day card, live apps, the app
planner and the app builder. The titler calls it for `titler`. `profile_roles` says which preferences a role takes; the
titler takes only the language, because a title names what a conversation is about and the person's name or taste in
answers has no place in it. The words are settings (`prompts.profile`, `prompts.profile_groups`, each preference's
`words` and `choices`).

`services/tests/test_profile.py` runs every kind of role in `roles.py` through its real path and finds the profile in
what the model was told, so a new role that misses it fails the test. Learned preferences will reach the prompt through
the same function, because it reads the value that counts and does not care where it came from.

## Readable and editable

- The person reads and changes every preference on the phone (Personalización, in Ajustes). A profile kept before the
  style existed moves into it once when it is read: tone, then directness, become the style, and "anything else" becomes
  what Medra should know about them (`profile.MOVED`). What the screen shows
  after a change is what the server stored.
- The screen also shows, word for word, what the agents read (`GET /profile` returns it as `prompt`).
- A learned value says so, and the person can change or remove it like any other.
- The file is plain JSON on their own server.
- What Medra learns beyond preferences (layer 3) is written in notes the person can read and edit, as the learning
  decision says, and never only inside a model.
