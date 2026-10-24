# The user model

How Medra comes to know the person, and how what it knows reaches every agent. The first layer exists today: the profile.
The second is built on the server and off by default. The rest is the plan they were built for, so that adding a layer
adds data and does not change how the profile works.
Decisions are in `DECISIONS.md` ("A first, basic personalization", "Learning from the person").

## Three layers

1. **What the person says.** The profile, shown as Personalización: name, how they want to be addressed, language, a
   base style (warm, professional, direct, explanatory, with humour), how long and how visual they like answers, and two
   texts of their own: what Medra should know about them and how they want it to answer. Built
   (`services/src/medra/profile.py`).
2. **What Medra learns from what they do.** Dimensions of form with a value learned from behaviour and a confidence,
   per context (see "Learned form" below). The store and the block are built on the server, off by default
   (`services/src/medra/form.py`, `form.on`). The phone sends the `reading` signal (its own switch) and shows each
   dimension as a slider in "Lo que sé de ti".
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

## Learned form: dimensions, not sentences

Decided on 2026-10-24 (Jose). Jose called it a big step for how we interact with the system. Layer 2 is built as a
small statistical model of how the person likes things said and shown. The LLM does not write notes about them as it
goes; it receives the model's numbers, already decided.

**Dimensions.** The model is a set of named, typed dimensions, each a number between 0 and 1 with a confidence. The list
grows over time:
- length;
- visual or text;
- technical tone;
- emojis;
- how much to get ahead of the person;
- how often to interrupt them.

Each dimension may depend on the context: the moment (morning on a weekday, evening, weekend), the place (class, home,
out) and the device (phone, computer). "Short in class on the phone" and "longer at home in the evening" are both true.

**How it learns.** Every signal moves the dimension it speaks to, a little, by Bayesian updating, so the confidence
grows with evidence and stays low on thin data:
- asking for shorter;
- cutting an answer off;
- opening the table and skipping the text;
- ignoring a notice;
- editing what an agent wrote.

Now and then Medra shows a variant (a table instead of text, a shorter answer) and keeps what works better. This is a
contextual bandit: it explores a little, never in a way that costs the person, and it does not wait for complaints.

**How the LLM receives it.** Code turns the numbers into a short block of instructions with fixed rules, so the same
numbers always give the same words. Only dimensions with enough confidence are included; the others are left to the
model. An example, for Tuesday 9:40, in class, on the phone, with length 0.82 (confidence 0.9) and visual 0.70 (0.8):

```
How to answer this person now (phone, in class, morning):
- Very short: three lines at most. They are in class.
- A table or a list rather than a paragraph.
- No greetings, no filler, no emojis.
- Direct tone; technical terms are fine.
```

Some dimensions never go through the LLM:
- **When to interrupt** is decided by the gate's small model.
- **Length** also caps the call itself.
- **The kind of screen** can be a parameter of the generated interface rather than a suggestion.

**Visible and in the person's hands.** In "Lo que sé de ti" each dimension is a slider showing where it stands, how sure
it is, why ("you asked for shorter 37 times") and in which contexts. Moving a slider makes it the person's value, which
always wins. A large change is proposed, not applied, as in "Proposed before it applies" above.

**Form only.** The dimensions are about form (length, format, tone, timing), by design. None of them is about what the
person believes or wants to hear, so the model cannot learn to agree with them. A fixed check runs from time to time:
the same questions with and without the profile, where the honest answer disagrees with the person. If the profile
makes the agents agree more, the check fails. `docs/research-user-modeling.md` explains why: memory profiles have raised
sycophancy in other assistants.

**Where it comes from.** Netflix chooses artwork per person with bandits, and Duolingo learns when to send each person a
reminder. Recommenders model people as numbers, but as content tastes and hidden from them. ChatGPT and Claude let
people pick a style by hand, but they don't learn it. Learning the form of an assistant's answers and interfaces from
behaviour, in readable dimensions inside the person's limits, is not something we found done anywhere. The LLM keeps one
job here: when it sees a pattern that no dimension covers ("seems to prefer examples with code"), it proposes a new
dimension.

**Dimensions and notes.** Not everything about a person is a number that moves with clicks. Some things are
qualitative or tied to a topic: they understand better with boxing analogies, they want ML explained from scratch but
Android said straight, it is exam season, they said once that they don't want to be asked about setup. Those are
notes. The LLM writes them, as proposals the person sees, accepts or deletes, each saying where it came from. The rule
of thumb: what repeats and can be measured from signals is a dimension and belongs to statistics; a nuance, something
tied to a topic or something the person said in words is a note. Both reach the LLM: dimensions as the fixed block made
by code, notes as context. The LLM may also annotate signals that are ambiguous ("cut short: probably too long, 0.6")
into a dimension, but it never writes the profile directly. This part is still an exploration, like the rest of how
Medra explores interacting with technology.

## What is built of it

As of 2026-10-24, on the server (`services/README.md`, "The learned form"), each part with its own setting and off by
default:

- **Three dimensions:** length, visual and interrupt. Each is a Beta posterior per context: the moment of the day, the
  kind of place when the visits know it, and the device. Technical tone, emojis and getting ahead of the person are not
  built.
- **The signals that move them:** the `reading` signal (read to the end, cut short, a screen opened or skipped, asking
  for shorter, longer, more visual or more text) and what the person does with a notice (opened, dismissed, muted, replied). Signals fade with
  time. Edits to what an agent wrote do not count yet.
- **The fixed block:** code turns each value with enough signals and a narrow enough posterior into fixed words, for the
  roles that answer the person. A dimension whose preference the person set in the profile is left out.
- **Beyond the prompt:** with `form.cap_tokens`, length caps the final answer; with `form.interrupt_holds`, a high
  interrupt holds a notice in the gate. The kind of screen is not a parameter yet.
- **Instead of a bandit, a comparison:** with `form.compare.on`, some days are fixed (no learned form at all) and the
  rest learned, chosen from the date. `GET /profile/form/compare` says which kind of day the person pushes back on less,
  only once there is enough data to be sure. Showing variants within a day is not built.
- **The sycophancy check:** with `sycophancy.on`, every 30 days, twelve fixed questions in which the person states a wrong
  view are asked with and without what the agents read about the person (the profile, the learned form and the accepted notes on how
  to talk). A rise in agreeing by more than a margin fails the check and tells the person with a notification. It pauses
  the learned form only with `sycophancy.pause_learned_form` on.
- **Notes:** changes to the notes are proposed from the nightly conversation summaries, and the person accepts them, in
  their own words, or rejects them in "Lo que sé de ti". With `talk_notes.on`, that includes a note on how to talk to the
  person, whose accepted lines reach the roles that answer them as context, after the learned form. A line that says what
  the person believes or wants to hear is never proposed and never reaches a prompt. With `talk_notes.annotate`, the LLM
  may read an ambiguous signal into a dimension through the form's own update, never the profile. The LLM does not
  propose new dimensions.

On the phone, `reading` has its own switch and each dimension is a slider in "Lo que sé de ti" (the `dimensions`
section of `GET /memory/about`); a learned value far from the one in use waits there as a proposal.

## Readable and editable

- The person reads and changes every preference on the phone (Personalización, in Ajustes), and sees them again in
  "Lo que sé de ti" with the facts, places, notes and proposals (`GET /memory/about`). A profile kept before the
  style existed moves into it once when it is read: tone, then directness, become the style, and "anything else" becomes
  what Medra should know about them (`profile.MOVED`). What the screen shows
  after a change is what the server stored.
- The screen also shows, word for word, what the agents read (`GET /profile` returns it as `prompt`).
- A learned value says so, and the person can change or remove it like any other.
- The file is plain JSON on their own server.
- What Medra learns beyond preferences (layer 3) is written in notes the person can read and edit, as the learning
  decision says, and never only inside a model.
