# Plan: an agent that uses an app on the phone

From the phone-control discussion of 2026-10-27, after two posts that drive an old Android phone with agents (an agent
that reads the screen, taps, types, and a checker that catches a wrong field before it is sent). In Medra this is one
more tool an agent can be given, not the point of the phone: it opens an app, does a task in it, and the person sees it
and can stop it. Sizes use measured history: server-only 20-60 min of agent time, phone batches with emulator walks
1-3 h, one Gradle build at a time.

## What exists today

`services/src/medra/tools/phone.py`: an agent acts on the phone through intents, each a tool with Siempre, Preguntar or
Nunca. The call goes to the phone as an `ask` event with `kind: phone`; the phone (`phone/PhoneActions.kt`) starts the
intent once the conversation is on screen, checks that another screen came up and answers `{done, app}` or
`{done: false, why}`. Only an answer that says it showed is told to the model as done. Actions wait in
`tools/phone_queue.py` when the phone does not answer. No accessibility service (Play forbids it for a launcher) and no
overlay over other apps.

## How the phone is driven

**Assistant's choice.** Shizuku on the phone, not ADB from the server. The server lives on brainserver and reaches the
phone over Tailscale; ADB from there needs wireless debugging reconnected every session and fails away from home. With
Shizuku the phone drives itself with ADB-level rights: `uiautomator dump` (or UiAutomation through a Shizuku user
service) to read the screen as a tree of elements, `input` to tap, type, swipe and go back, `screencap` for the
thumbnail the person sees. Cost: Shizuku is started once after each reboot, from the phone itself (wireless debugging,
Android 11+). The earlier "droidrun from the server" line in `DECISIONS.md` is replaced by this.

## Batches

### 1. Reading and acting through Shizuku (phone, 1.5-3 h)
- Phone: a `ScreenDriver` behind an interface with two implementations, Shizuku and a fake for tests. `read()` returns
  the screen as a compact list: index, role (button, field, text, list item, switch), text or hint, enabled, focused,
  bounds, and the package in front. `tap(index)`, `type(index, text)`, `swipe(direction)`, `back()`, `home()`,
  `shot()` (a small JPEG). Indices refer to the last `read()`, which carries an id; acting on a stale id fails.
- Shizuku: dependency `dev.rikka.shizuku:api` and `provider`, a status in Settings (not installed, not running, no
  permission, ready) with the step that fixes each, and the permission request.
- Tests: the element list from saved `uiautomator` dumps of real screens (a form, a list, a dialog); stale ids rejected.
  Emulator walk: Shizuku running, read and tap in the system Settings app.

### 2. The tools and who may use them (server, 40-60 min)
- Tools `screen_read`, `screen_tap`, `screen_type`, `screen_swipe`, `screen_back`, going to the phone the way intents
  do (`ask`, `kind: phone`), with the phone's answer as the result. Off by default under `phone_control.on`.
- Permission per app: a grant is for an agent and a package (`screen:<package>`), Siempre, Preguntar or Nunca. One
  function, `may_drive(settings, agent, package, action)`, decides for every tool and every way of starting (a
  conversation, a routine, a delegated agent), with a test over that whole table. A screen from a package the agent
  was not given stops the run and says which app came up.
- Settings: `phone_control.max_steps` (40), `step_timeout_seconds`, `shot_every_step`, `excluded_packages` (default:
  banks and password managers the person picks on first use; never a hardcoded list in code).
- Privacy: the screen's text goes to the server and the model; it is logged in the conversation like any tool result,
  and incognito conversations keep it out of memory as today.

### 3. The checker (server, 45-60 min)
- Before a step that commits (send, pay, confirm, delete), the agent marks it `commits: true`; the tool also treats
  as committing any tap on an element whose text matches `phone_control.commit_words` (a setting with a default list
  per language). Then a separate call with the `checker` role reads the screen and the person's request and answers
  `ok` or `stop` with the field that is wrong. `stop` ends the run and tells the person why.
- After every action the screen is read again and the tool reports what changed; a step reports done only when the
  change shows (AGENTS.md: a tool that changes something checks it before success).
- **Assistant's choice.** The committing tap asks the person by default (`phone_control.confirm_commits: ask`), even
  when the app is on Siempre; the person can set it to follow the app's permission.
- Tests: a run over recorded screens where the checker catches a wrong date; a run that stops on an app it was not
  given.

### 4. Seeing it act and stopping it (phone, 1.5-3 h)
- A foreground notification while an agent drives: "Medra está usando <app>", the current step in one line, and
  Parar. Parar ends the run at once and the server is told.
- In the conversation, one block per run: the steps in one line each, a thumbnail per step when `shot_every_step`,
  and the result. Follows `docs/DESIGN.md` and the less-text rule.
- Emulator walk at the phone's density, Spanish, dark.

### 5. When it may run (server, 30-45 min)
- "Charging" and "night" as conditions a routine can wait for, off by default, reported in "Mientras no estabas".

### 6. A bench (server+emulator, later)
- A few tasks in apps on the emulator (a form in a test app, a reply in a messaging app without intents) run end to
  end; counts of tasks finished, steps, and wrong commits the checker caught.

## Open, for Jose

- Shizuku, with its start after each reboot, as the way in (assistant's choice above).
- The committing tap: ask always by default, or follow the app's Siempre (assistant's choice above: ask).
- The first real task to aim at.
