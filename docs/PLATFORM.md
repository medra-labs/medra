# Routines

Medra can wake an agent: a model turn with a prompt, started by a time or an event, through the gate. Routines add
fixed steps: things that must happen reliably with no model deciding, with the app closed, on the person's own services
and devices, each step checked, with a fallback when one fails. The first case is Jose's alarm: a light sunrise through
Home Assistant, the TV opening a page, a short morning speech, and the phone ringing if the house did not wake.

This page has two parts. The first joins two independent designs written on 2026-10-24, one from the person's side and
one from the engineering side. The second, "Routines for many people" (2026-10-25), extends it for everyone, from
people who tinker to people who never open a terminal. Both are built. Where the build differs, the "as built" entries
in `DECISIONS.md` (Open) say how. Both stay the assistant's proposals until Jose decides (`DECISIONS.md`, Open,
"Routines of fixed steps" and "Routines for many people").

## What the person sees

**Three ways in, one plan card.** A routine starts from words ("despiértame con la luz y la tele según mi primera
cita"), from an app (the Despertador's screen is the face of its routine and its settings are the routine's), or from a
template ("Ideas de rutinas", also offered when Medra sees something repeated). All three end in the same card:

```
Despertador                                   [Probar ahora]
Cada día laborable · hora según tu primera cita (entre 6:30 y 8:00)
 ◦ Al despertar    Escribe unas palabras para el día      (model)
 ◦ A la hora       Luz del dormitorio: amanecer 30 min
 ◦ +10 min         Tele: abre la página de la mañana
 ◦ Comprueba       ¿Luz encendida? ¿Tele en esa página?
 ◦ Si algo falla   El teléfono suena como alarma
Cambiará: luz del dormitorio, tele     Leerá: calendario, sueño
        [ Activar ]     Ahora no
```

Fixed steps are grey; a step a model does is violet, the agent's colour in `DESIGN.md`, so the person sees at a glance
where AI decides. A value in the card (the hour, the light, the minutes) changes in place when tapped, or by saying it;
each change keeps a version that can be undone. "Probar ahora" runs it for real before it is turned on.

**After it runs.** Each routine shows one line ("Hoy 7:12 · bien", "Ayer · falló la tele"). Opened, a timeline of its
steps with what was checked and how many tries; "Ver qué pasó" asks an agent to explain the log in words, "Arreglar"
goes to the cause (a connection that needs signing in again). A routine shows in "Mientras no estabas" only when it
fails, unless the person chooses always.

**Connections.** Home Assistant is found on the home network and signed into; a device is picked from a list by its
name ("Luz del dormitorio"), never typed as `light.bedroom`. A generic service comes from the connectors catalogue. The
manual path (an address and a token) is folded under Advanced, for people like Jose's tv-bridge.

## Who does what

- **The agent** writes the plan as data, from a closed catalogue of step kinds. It never writes code, and it never turns
  a routine on by itself: it proposes, the person activates.
- **The server** runs the steps with no model and the app closed, checks each change by reading real state, retries and
  falls back.
- **The app maker** makes the face when one is wanted (the Despertador, a panel), never the engine.
- **A model helps** to write the speech (at the hour, with last night's sleep), sum up data for a coach's note, explain
  a failure and propose an hour. It never decides whether the routine runs, which device it touches, whether a step worked, or to skip the fallback. A model
  step that fails or is late uses a template text and never blocks the fixed steps.

## Engineering

**One routine, more fields.** `Routine` (`wake/routines.py`) gains `steps`, `fallback` and `prepare`; `prompt` becomes
optional (a routine has a prompt, steps or both). The engine is a new module, `medra/steps.py`: the pure data model and
a `StepRunner`. One file, one scheduler, one wake log.

**A step** is strict:
- `call`: a tool from the registry that runs on the server, with `args`; never `ask` or a phone action.
- `check`: a read tool, a JSON pointer, `eq|in|has|gte|lte` and a value, polled every `every_s` until `timeout_s`.
- `wait`: seconds, capped by `steps.max_wait_seconds`.
- On each: `retries`, `backoff_s`, `timeout_s`, `idempotent`, and `on_fail` of `stop`, `continue` or `fallback`.
- `fallback`: a named list of steps run once.

Not supported, on purpose: loops, expressions, code, nesting, jumps. Guards and passed values come in "Routines for
many people" below. Templates are limited to `{{wake.time}}` and `{{prepared.<key>}}`. A step never holds a secret: it names a URL, and the host's connection adds
the headers from the encrypted vault.

**The model off the critical path.** A wake is a wake (Jose, 2026-10-24): one routine may wake a model, run steps, or
both. The speech must say how the person slept, so it is written at the hour, not the night before: when the steps
start, the routine's model turn runs beside them (`prepare: {at_offset_min: 0, prompt}`, the offset a setting) and
stores its text with `routine_prepare(key, text)`; the step that delivers it (the TV, or the phone saying it) waits for
it up to its own timeout, then uses the `default` template. The light and the TV never wait for the model.

**Gate and schedule.** `Kind.ROUTINE_STEPS`: no daily cap; quiet hours apply unless the routine says `quiet: ignore` (an
alarm). On saving, every step goes through `decide_call` with the routine's agent; anything that would `ask` is refused
("a las 7:00 no hay nadie para decir sí"), so the phone asks then, Siempre or Nunca. A row in `schedule.py`'s `JOBS`
with a short catch-up window (`steps.catch_up_hours`, 0.5 by default, shorter per routine): an alarm two hours late is
no use. Each run writes `steps/runs/<run>.json` atomically before and after every step; after a cut, a step marked
`idempotent` resumes inside its window, any other closes as `interrupted` and the fallback runs.
`GET /routines/{agent}/{id}/runs` and the wake log read one line per step from the tool's own description.

**Network, one rule.** `medra/net_rule.py` with `decide(method, url, connection, resolved_ips) -> Verdict`, used by
`net_fetch`, a new `net_send` (POST, PUT, PATCH, DELETE), the bridge's `medra.fetch` and the steps.
- Connections in `connections_dir/hosts.json`: a name, exact scheme, host and port, `private`, `path_prefixes` (for Home
  Assistant `/api/services/script/`, `/api/states/`) and a reference to the vault for headers.
- Grants: `network:<host>` to read, `network:<host>:write` to change.
- Per call: DNS is resolved and every IP checked; public only if global; 10/8, 192.168/16, 100.64/10 (tailnet) and
  loopback only for a connection marked `private`; link-local, unspecified, multicast and mapped IPv6 always refused;
  the call goes to the checked IP with the original name for SNI and Host (no DNS rebinding); no redirects; size and
  time limits; a token echoed back is masked.
- `tests/test_net_rule.py` is a table of (URL, method, connection, DNS answer → verdict), with decimal and octal IPs,
  IPv6, userinfo, rebinding, ports and prefixes.

**Home Assistant.** Steps use its REST API over the network rule (`POST /api/services/<domain>/<service>`,
`GET /api/states/<entity>`): deterministic and checkable. Talking about the home stays with the MCP connector. A
long-lived token in v1, stored once in the vault and shared by the REST connection and the MCP connector; HA's own
OAuth (client id is a URL, refresh tokens) comes later, since it needs the browser to reach HA and a coherent
`public_url`.

**The phone as a dead man's switch.** In the evening the server publishes `GET /alarm-clock/tonight`
(`{ring_at_epoch, grace_seconds, state, night_id}`) and pushes it. The phone sets `setAlarmClock(ring_at + grace)`,
exact and through Doze. When the server's checks pass it marks the night `disarmed` and pushes again; the phone cancels. When the alarm fires the
phone asks the server for at most 3 s and stays silent only on `verified`: no network or no answer, it rings. It re-arms
on boot, time and timezone changes and app updates. Permissions: `SCHEDULE_EXACT_ALARM` with `canScheduleExactAlarms()`
and the request screen; full screen with `canUseFullScreenIntent()` and its settings screen on Android 14+. Without full
screen, an `alarm` channel with alarm usage sound and a foreground service that rings until stopped.

**Apps.** `medra.routines.run(id)` calls `routine_run` with the scope `routine:<agent>/<id>`, declared in the app's
tools, answered Siempre, Solo esta vez or Nunca and kept with the app; it goes through the gate as a manual run.
`medra.fetch` reads a sensor; `medra.send(url, body)` writes, with the write grant.

**Features table.** A row `steps` (`steps.on`); `alarm_clock` in `active` mode needs it; `Send` gains a destination
`home` (the person's own hosts), so the table still says what leaves the server.

## Batches

| # | Where | What | Min |
|---|---|---|---|
| 1 | Server | `net_rule.py`, `hosts.json`, vault references, `net_send`, table test, `net_fetch` and `medra.fetch` moved onto it | 60 |
| 2 | Server | `steps.py`, `Routine` fields, `Kind.ROUTINE_STEPS`, the `JOBS` row, atomic run files, resume or fallback, `/runs`, tests against fake HA and TV bridge | 90 |
| 3 | Server + phone | The Home Assistant connection with a token (the existing guide), checked with `GET /api/` | 45 |
| 4 | Phone | `AlarmFallback.kt`: channel, ringing activity, permissions, re-arming, disarm by push, walked on the emulator | 90 |
| 5 | Phone + server | The plan card, "Probar ahora", the runs timeline | 90 |
| 6 | Server + phone | `routine_run` in the bridge, `medra.send` | 30 |

Then the Despertador (phase 6, with Jose) is a template on top: the nightly time, its steps (sunrise script, light
check, TV and page, check, the speech), the speech's model turn at the hour, from shadow to active after `shadow_days`.
The coach of the evening is the second case: read data (fixed), write the note (model), notify (fixed).

Waiting: file transfers to a NAS and shared templates. Arriving somewhere and conditions beyond "if it fails" are
designed in "Routines for many people" below; a visual block editor stays out.

## Risks

- Tailscale's MagicDNS inside Docker.
- Home Assistant answers 200 before the light changes: every `call` that matters has its `check`.
- The TV bridge is not idempotent: a retry could speak twice.
- A lost disarm push makes the phone ring after the house woke: the acceptable failure.
- Phone makers' battery layers.
- Clock skew between server and phone: always absolute epoch.

## Routines for many people

Jose decided on 2026-10-25 that nobody ever has to program a routine, and that routines must serve many different
people, not only his alarm (`DECISIONS.md`, "Nobody ever has to program a routine"). The design above runs fixed steps
at a fixed time. This part adds what starts a routine, when it holds back, how a value moves from one step to the next,
what the phone does, and how a person sets it up without a terminal. Where it differs from the design above, this part
wins; the rest still holds.

### Twenty people

Each case says what the person says, how today's routine would hold it, and what breaks. "Today" means the code on
2026-10-25, before this part was built: `wake/routines.py` (a cron schedule, server events), `steps.py` (`call`, `check`, `wait`, `on_fail`), the
phone's signals sent in batches every 15 minutes or more (`learning/Collectors.kt`), and phone actions that open another
app's screen while the conversation is on screen (`tools/phone.py`).

1. **Jose, the alarm.** "Despiértame con la luz y la tele según mi primera cita." Today: the Despertador template with
   `30 6 * * 1-5` standing in for the hour, Home Assistant and TV steps, the phone's alarm as fallback. Breaks: the start
   is a fixed time, not the hour the Despertador worked out; a holiday is handled outside the routine.
2. **A tinkerer with Home Assistant.** "Si se abre la puerta de entrada después de las 22:00 y no hay nadie en casa,
   enciende el pasillo y avísame." Today: nothing starts on a Home Assistant change. Breaks: no Home Assistant trigger,
   no "only if" (the hour, nobody home), and a step cannot tell the person anything (`notify` is in `steps.never_tools`).
3. **A commuter with no smart home.** "Cuando salga del trabajo, dile a Laura que voy para casa." Today: `visit_ended`
   for the place, which arrives when the next batch of points does, often 15 to 30 minutes late. Breaks: leaving is late,
   and no step sends a message.
4. **An older person, Carmen, 78.** "Recuérdame la pastilla a las 9 y, si no lo marco en media hora, avisa a mi hija."
   Today: a time, and a model turn that notifies. Breaks: no notice with a "Hecho" button, no check on that answer, and
   nothing reaches her daughter without Carmen tapping.
5. **A student in class.** "Cuando empiece una clase de mi calendario, silencia el móvil y quítalo al acabar." Today:
   nothing. Breaks: no calendar trigger, no Do not disturb step, no "back as it was" at the end.
6. **A student before exams.** "Si mañana tengo un examen, a las 21:00 recuérdame repasar." Today: a time and a model
   turn that reads the calendar and decides whether to speak. Breaks: the model decides whether it runs, so it is not
   reliable; there is no fixed "only if tomorrow has an event called examen".
7. **A parent on school days.** "Los días de cole, a las 8:05 di en el altavoz de la cocina que salimos en diez minutos."
   Today: weekdays at 8:05, a `call` to Home Assistant's TTS service. Breaks: no "only if it is a school day", so it
   speaks on holidays.
8. **A family leaving home.** "Cuando se vaya el último, apaga las luces y la calefacción." Today: nothing. Breaks: no
   Home Assistant trigger on "nobody home"; the steps themselves work.
9. **A train commuter.** "Si Renfe avisa de retraso, dime a qué hora llego." Today: a `notification` event for the Renfe
   app, in the next batch, with the text only when `router.share_text` is on. Breaks: late; the notification's words
   cannot go into a step; there is no "only if the text says retraso".
10. **Someone with a sleep routine.** "Cuando ponga el móvil a cargar después de las 23:00, No molestar, luz cálida al
    10 % y apunta la hora." Today: nothing. Breaks: no charging trigger, no time window, no Do not disturb step.
11. **Someone with a glucose sensor.** "Si mi glucosa en Home Assistant baja de 70, que suene el móvil aunque esté en
    silencio." Today: nothing. Breaks: no Home Assistant trigger with a threshold, no phone step that rings through
    silence. Medra is not a medical device, and the card says so for this template.
12. **A remote worker in calls.** "Mientras tenga una videollamada en el calendario, luz roja en la puerta y No molestar."
    Today: nothing. Breaks: no "while" trigger, no restore at the end.
13. **A remote worker closing the day.** "A las 18:00, si sigo en casa, pídeme tres líneas de cierre." Today: weekdays
    at 18:00 and a model turn. Breaks: no "only if I am home"; the model turn wakes whether or not the person is there.
14. **Someone at the gym.** "Al llegar al gimnasio, abre mi app de entreno." Today: `visit_ended`, which is leaving, not
    arriving, and late. Breaks: no arrival, and Android does not let an app open another one from the background.
15. **An older person, the weather.** "Cuando encienda el móvil por la mañana, si va a llover, dímelo." Today: nothing.
    Breaks: no "first unlock of the day" trigger, no weather guard, no way to put the rain chance into the text.
16. **A tinkerer, damp living room.** "Si la humedad pasa de 70 % media hora, enciende el deshumidificador; apágalo al
    bajar de 55 %." Today: nothing. Breaks: no Home Assistant trigger with "for 30 minutes", and two thresholds.
17. **A night-shift nurse.** "Despiértame hora y media antes de mi turno, según el calendario de turnos." Today: nothing
    reads a calendar to set a start. Breaks: no time worked out from a calendar event.
18. **A driver.** "Cuando el móvil se conecte al coche, si son más de las 17:00, abre Maps hacia casa." Today: nothing.
    Breaks: no Bluetooth trigger, no time window, no opening an app from the background.
19. **Someone who tracks money.** "Los domingos a las 20:00, hazme un resumen de gastos de la semana." Today: a routine
    with a prompt. It works now; it is here to keep it working.
20. **A dog owner.** "Si a las 19:00 nadie ha apuntado la comida del perro, recuérdamelo." Today: a time and a model turn
    that reads the app. Breaks: no fixed "only if the app has no entry today". "Nadie" means one person in Medra; a
    household is out of scope.

What repeats: triggers on things that happen (2, 3, 5, 8, 9, 10, 11, 12, 14, 15, 16, 18), times worked out from
something else (1, 17), "only if" (2, 6, 7, 10, 13, 15, 18, 20), a value carried into a step (9, 15), quiet phone steps
(4, 5, 10, 11, 12) and "back as it was" (5, 12), messages to another person (3, 4), and opening an app (14, 18).

### What we take from others

Studied on 2026-10-25 from each tool's documentation and its users' forums. Only the named mechanism is taken.

| Reference | What we take | What we avoid |
|---|---|---|
| iOS Shortcuts, Personal Automations | A policy per trigger kind for running without asking | Asking before a run nobody is there to answer; runs that fail silently with the phone locked |
| Samsung Modes and Routines | "If" then "Then", presets to start from, settings back as they were when the trigger ends | AND for routines and OR for modes, never said on screen |
| Google Home | Starters, then conditions with all or any; an AI draft is reviewed and stays off until it is valid | Some features only in the script editor |
| Alexa | One clear event and a plain list of actions with waits | Conditions that only some events offer |
| Tasker | A state with an entry and an exit | Restore exceptions (an exit task that sets a value, the newest profile wins); `%variables` and JavaScript |
| MacroDroid | Constraints kept apart from triggers | Leaving the battery exemption to the person with no check |
| Automate (LlamaLab) | Each run keeps its own values | A flowchart as the way to build |
| Home Assistant blueprints | Typed inputs with pickers filtered by kind of device | A re-import that breaks the routines made from it |
| Home Assistant automations | A list of conditions means all of them; run modes | Jinja templates to pass or test values |
| IFTTT | A query step that fetches data before acting; values passed as named fields | Conditions written as JavaScript filter code |
| Zapier | Picking an earlier step's field from a list; a filter is field, rule, value; testing against real data | Paths only as the last step, nesting up to three levels |
| n8n, Node-RED | One named set of values that travels between steps | `{{ }}` expressions and function nodes |

Where people end up programming in these tools is always the same two places: passing data (Jinja, `%vars`, `{{ }}`
expressions) and conditions written as code. Where they lose trust is runs that silently do not happen: a locked phone,
a battery killer, a delay. The design below keeps both out.

### What we take from AI agent tools

Studied on 2026-10-25 from each tool's documentation and what its users report. These run a model on a schedule or an
event, which is what a routine's model turn is. Only the named mechanism is taken.

| Reference | What we take | What we avoid |
|---|---|---|
| Claude Code scheduled tasks (`/schedule`) | The saved prompt is the run's assignment and never counts as the person's yes; text that comes with a trigger arrives labelled as data and is acted on only when the prompt says so; a run whose connection is missing is held with a line saying why, then the task turns itself off; a one-off run turns itself off when done | A run marked done when the session ended, whether or not the work was done |
| Claude Code `/loop`, hooks | Hooks: fixed commands at set points around the model, with no model deciding them | Schedules that end with the session, or expire after seven days, without the person knowing |
| OpenAI Codex scheduled tasks | The choice between a run that continues its own conversation and one that starts fresh | An inbox that fills with runs that found nothing |
| ChatGPT Tasks and event tasks | Before saving, the person reviews three parts: trigger, condition, prompt | A notice on every run, with nothing new in it, a complaint reviewers repeat |
| ChatGPT agent, OpenAI Agent Builder | A stop for the person's yes before an act with consequences, as one kind of node | A builder canvas (Agent Builder closes on 2026-11-30) |
| Gemini scheduled actions | A summary of the schedule shown back before it is saved | Runs "within an hour" of the time asked |
| Jules, Devin | Each schedule keeps the list of runs it made | Playbooks rewritten by the model from past runs |
| Perplexity Tasks | An end date on a task | |
| Manus | A schedule's runs with their success rate | Retrying every failed job, whatever it already did |
| Cursor automations | Per-automation notes that persist across runs, which the person can read, edit or turn off | Notes written from text that arrived with the trigger (their docs warn it can corrupt them) |
| GitHub agentic workflows (`gh aw`), Copilot coding agent | Read-only by default; writes only through a short declared list, each with a maximum per run | Writes the model chooses freely |
| OpenClaw heartbeat | "Nothing to report" sends nothing; a checklist with nothing due skips the model call; active hours | A model turn every 30 minutes over the whole history: the cost users report most |
| Hermes agent cron | `[SILENT]` sends nothing but keeps the output; a failure always reaches the person; a script before the run can say "do not wake the model"; the previous run's useful output passed to the next; a run cannot schedule runs; a streak of failures said once, not on each one; transient errors retried before any model call | Memory of every earlier chat |
| Lindy, Zapier Agents | Lindy's safe mode: a side effect waits for a yes | Approval written as words in the instructions, which the model may or may not follow |
| n8n AI agent, Relay.app | The approval shows the exact values the tool will get; Relay asks a person only when the output is empty or invalid | Approvals routed to a channel the person did not choose |
| Microsoft Copilot Studio | A trigger's payload goes to the agent as a message; testing a trigger against a recent real event | Every recurrence billed as a message, so a short interval costs without anyone noticing |

What repeats: a run that has nothing to say should say nothing, and the tools that lack this are the ones people call
noisy; the second complaint is cost, and it comes from model turns that wake often over a long history. Approvals that
work are a step or a per-tool rule, not words in a prompt.

What it changes or confirms in Medra:

- **Cuándo.** Confirms one scheduler and triggers in a closed table. Changes: a `time` trigger may be `once`, and any
  routine may carry an `until` date; when it passes, the routine turns itself off and the card says "Terminada"
  (Claude's one-off runs, Perplexity's end date). See Triggers.
- **Solo si.** Confirms guards that read facts, not a model. Changes: guards are checked before the model turn wakes, so a
  routine whose guards do not hold costs no model call (Hermes's pre-run script, OpenClaw's skipped heartbeat). See
  Guards.
- **Pasos and the model turn.** Confirms the split: fixed steps run as hooks do, and the model writes texts beside them
  (`prepare`), as `gh aw`'s safe outputs. Changes: values from `read` steps and the trigger reach the model turn as quoted
  data, never as instructions (Claude's fire payload). A routine's turn may call `notify` at most
  `routines.turn.notify_max_per_run` (1) times, and cannot propose or run routines (Hermes). See Passing values.
- **Notifying.** Confirms that silence is the default: a turn notifies only by calling `notify`, through the gate. A run
  that said nothing is logged and sends nothing, as Hermes's `[SILENT]`; a failed run always shows in "Mientras no
  estabas".
- **Memory between runs.** Today the turn runs in the routine's own conversation and is sent every earlier turn. Changes:
  the conversation stays as the record the person reads, but the turn is sent only its prompt and this run's data. Only
  a routine whose agent has a thinking role (a coach, the reflection; `routines.turn.thinking_roles`) also gets the last
  `routines.turn.previous_runs` (3) runs that produced something (Hermes's `continuity`) and its notes: a short text
  (`routines.turn.notes_max_chars`, 2000) the turn may rewrite, shown on the card, which the person can edit or clear
  (Cursor's memories). Any other routine keeps nothing between runs (Jose, 2026-10-25).
- **Approvals.** Confirms what exists: a tool that asks waits for the person and expires if nobody answers. Changes: the
  question shows the exact values the tool will get (n8n). Nothing is approved by the prompt's words.
- **Failure.** A run is retried only for a transient error before the model was called and before any step changed
  anything, up to `routines.retry.max` (2) times. A missing connection holds runs with a line on the card; after
  `routines.missing_hold_hours` (72) the routine pauses itself and says why (Claude). After
  `routines.fail_streak` (3) failures in a row, one notice says so; the same error again is not sent again (Hermes).
- **Cost.** `admit` refuses a routine with a prompt that would wake more often than
  `routines.turn.min_interval_minutes` (60); a routine of steps alone has no minimum (Claude's hourly floor, OpenClaw's
  costs).
- **Setting up.** Confirms drafts that stay off until activated. Changes: the draft says its next run as a date and time
  ("Próxima vez: martes, 7:00"), as `/schedule` and Gemini confirm theirs.

### The shape

A routine reads in four parts, the same in the data and in the card:

- **Cuándo**: one or more triggers. Any of them starts it.
- **Solo si**: guards. All must hold, or the person switches the list to "any" (one level, never nested).
- **Pasos**: the steps in order. A step may carry its own "solo si".
- **Al terminar**: for a routine that lasts a while, settings go back as they were.

```
Clase en silencio                                     [Probar ahora]
Cuándo      Mientras dure un evento de «Clases» en tu calendario
Solo si     Es día lectivo
 ◦ Móvil    No molestar: activado
 ◦ Móvil    Aviso: «En clase hasta las [fin del evento]»
Al terminar Vuelve como estaba
Cambiará: No molestar     Leerá: calendario
```

The data behind it:

```json
{
  "when": [{"kind": "calendar", "match": {"calendar": "Clases"}, "while": true}],
  "only_if": {"all": [{"fact": "day", "field": "kind", "op": "eq", "value": "workday"}]},
  "steps": [
    {"kind": "phone", "action": "dnd", "args": {"on": true}},
    {"kind": "phone", "action": "notice", "args": {"text": "En clase hasta las {{trigger.ends}}"}}
  ],
  "restore": true
}
```

`schedule` and `events` stay readable: `triggers_of(routine)` turns them into `when`, so old files keep working and one
function reads every routine.

#### Triggers

One closed table, `TRIGGERS`, one row per kind. Each row says where the trigger is noticed, how late it may be, what it
needs, and how the card says it.

| Kind | Example | Noticed by | Late by | Needs |
|---|---|---|---|---|
| `time` | weekdays at 7:00, a cron | the server's scheduler | none | nothing |
| `moment` | the Despertador's hour, sunrise, 90 min before an event of «Turnos» | the server's scheduler | none | its source (the Despertador, the calendar signal, a place for the sun) |
| `calendar` | an event of «Clases» starts or ends, or lasts | the server's scheduler | the calendar signal's age | calendar signal |
| `place` | arrive at or leave «Gimnasio» | a geofence on the phone | 1 to 5 min | background location |
| `phone` | starts charging, joins the Wi-Fi «Casa», connects to the car's Bluetooth, first unlock of the day | the phone | seconds | nearby devices for Bluetooth; location all the time for a Wi-Fi name; nothing else |
| `home` | a Home Assistant entity becomes, goes above or below a value, for N minutes | the server, through Home Assistant's websocket | seconds | the Home Assistant connection |
| `notification` | Renfe posts one; with kept text, it contains «retraso» | the phone's listener | seconds for a watched app | notification access |
| `event` | today's server events: a note, an app entry, a conversation ended, a visit ended, a routed notification | the server | none | as today |

- **One scheduler.** `time`, `moment` and `calendar` all become slots of the routines' rows in `schedule.py`'s `JOBS`,
  under the one catch-up rule. Each tick reads every scheduled trigger's slots from its source (`slots_of`), so a new
  night of the Despertador or a new calendar batch moves the slot. Case 1 becomes `{"kind": "moment", "source":
  "alarm_clock"}`, which falls when the Despertador's steps start (its wake time less its own lead), and the template
  loses its stand-in cron.
- **The phone watches only what is asked.** `GET /routines/watch` gives the phone the list `watched(routines)` works
  out: the places, Wi-Fi names, Bluetooth devices, apps and phone states some active routine listens to. The phone
  registers those geofences and receivers and nothing else, and sends a match at once (`POST /routines/fired`), outside
  the 15-minute batch. A notification from a watched app goes at once; the rest still waits for the batch.
- **"While" triggers.** `calendar`, `place`, `phone` (charging, Wi-Fi, Bluetooth) and `home` can be held: the routine
  starts when the state begins and ends when it ends. This is what makes "Al terminar" possible.
- **Once, and until.** A `time` or `moment` trigger may say `once`: after its run the routine turns itself off and the
  card says "Terminada". Any routine may carry `until`, a date after which it turns itself off the same way ("Recuérdame
  la pastilla hasta el viernes"). This follows Claude Code's one-off runs and Perplexity's end date.
- **Mode.** One run at a time, as today (`STILL_RUNNING`). A trigger that fires during a run is logged and dropped.
  The per-routine cooldown stays.
- **Its own echo.** A `home` change caused by the routine's own call is not a trigger. Home Assistant gives each service
  call a context id; the server drops state changes with a context it made. This is the same idea as `Event.by`.

#### Guards ("Solo si")

A guard reads one **fact** and compares one field with `eq`, `ne`, `in`, `gte`, `lte`, `has` or `between` (two values;
times may cross midnight). Facts are one closed table, `FACTS`, used by guards, by the `read` step and by the card's
picker. Each row says its fields and their types, its source, what it needs and how fresh it must be.

| Fact | Fields | Source |
|---|---|---|
| `day` | `kind` (workday, weekend, holiday), `weekday` | the calendar's holidays (`alarm_clock.holiday_of`) and `alarm_clock.days` |
| `time` | `now`, compared with `between` | the server's clock |
| `weather` | `now`, `max`, `min`, `rain_chance`, `summary` for today or tomorrow | `weather_forecast` |
| `home` | `someone_home`, `who` | Home Assistant's `person` and `zone.home`; without Home Assistant, the phone on the home Wi-Fi |
| `entity` | `state`, `attribute` | a Home Assistant entity picked by name |
| `place` | `at` (a named place, or none) | the phone's last fix |
| `phone` | `charging`, `battery`, `ringer` | the phone's last report |
| `calendar` | `has_event` (today or tomorrow, matching words or a calendar), `busy_now`, `next.start`, `next.title` | the calendar signal |
| `app` | `entries_today`, `last` | one of the person's apps |
| `sleep` | `last_night_hours` | the sleep learner |
| `ran` | `today` (this routine already ran today) | the wake log |

- **All, or any.** `only_if` is `{"all": [...]}` or `{"any": [...]}`, one level. No nesting, no "not" of a group. A
  guard's own `ne` covers "no".
- **When a fact cannot be read.** One rule for every routine, with no per-guard choice (Jose, 2026-10-25): Medra does not
  guess. The access each fact needs is asked at save (`admit`). When a fact still cannot be read at run time, the
  routine does not run, the log says which fact, and the person is told once, the same way for every routine, until
  that fact reads again. A `read` step that fails follows the same rule.
- **Minimal branching.** A step's own `only_if` with the same shape. "If it rains, say so" is one guarded step. "If it
  rains say A, else say B" is two steps with opposite guards. There is no "else" block, no jump, no loop.
- **Two thresholds** (case 16) are two routines from one template ("Mantén la humedad entre 55 y 70 %"), each with one
  trigger. The card shows them as one idea with two parts.
- **Before the model.** Guards are checked before anything runs, the model turn included. A routine whose guards do not
  hold costs no model call and is logged as held, with the guard that held it.
- **No model decides a guard.** A guard reads a fact. "Only if the model thinks it is worth it" is not a guard: that is a
  routine with a prompt, which already exists.

#### Passing values

- **The `read` step.** `{"kind": "read", "fact": "weather", "args": {"day": "today"}, "keep": "weather"}` reads a fact
  (or a read-only tool, as a `check` does) and keeps its fields under a name for this run. It changes nothing. This is
  IFTTT's query step.
- **What a step may use.** `{{read.<name>.<field>}}`, `{{trigger.<field>}}` (the trigger's detail: the place, the app,
  the event's title and end, the entity's new state), `{{wake.time}}` and `{{prepared.<key>}}`. Nothing else: no
  arithmetic, no formatting language, no functions. A number keeps the unit its fact declares.
- **The person never types them.** In the card, a text has a "+ dato" chip that lists the fields of the trigger and of
  the reads above it, by name ("probabilidad de lluvia", "hora de fin"). That is Zapier's field picker and the iOS
  "magic variable", without the braces on screen.
- **Where they may stand.** The rule `chosen_by_template` stays the one rule: a value never decides where a call goes
  (the URL, the entity, the recipient). It goes only in what a call carries (a text, a brightness).
- **Missing values.** A step that uses a value that was not read gives its `default`, as a prepared text does today.
- **Each run keeps its own.** The values live in the run's file (`steps/runs/<run>.json`), so a resumed run has them and
  two runs never share them. Text from a notification is the person's data, not instructions: it may go into a step's
  text and into a model turn's prompt only as quoted data.
- **What the model turn is given.** The trigger's detail and the `read` values go into the turn's prompt as one quoted
  block, labelled as data, as Claude Code does with a fire payload. The turn acts on them only as its prompt says.

#### Steps on the phone

A new step kind, `phone`, with its own closed table, `PHONE_STEPS`. These are quiet actions: they need no screen and no
tap, and they run with the app closed.

| Action | What it does | Android needs | Reads back |
|---|---|---|---|
| `dnd` | Do not disturb on or off | Do not disturb access | the interruption filter |
| `ringer` | normal, vibrate or silent | Do not disturb access for silent | the ringer mode |
| `volume` | a stream's level | nothing | the level |
| `notice` | a Medra notification, with up to two buttons («Hecho», «Abrir Maps») | notifications | that it is posted |
| `ring` | ring as an alarm until stopped | exact alarms, full screen | that it is ringing |
| `speak` | say a text aloud | nothing | that speech ended |

- **Opening an app** is a `notice` whose button opens it. Android does not let an app open another one from the
  background, and Medra does not ask for the overlay permission that gets around it. On the car's Bluetooth (case 18)
  the notice is on the screen the moment the phone connects; one tap opens Maps.
- **Messages to another person** are not a step of their own (Jose, 2026-10-25): a message is a `call` through any
  connection the person allowed (email, Telegram, ntfy, or SMS with its permission), to a recipient picked once and
  never filled from a value, under the same permission as every other call and with no tap at run time once allowed.
- **Each change is read back.** A `phone` step is done only when the phone reads the new state and it is the one asked
  for. The phone answers `{done, read}` or `{done: false, why}`, the same shape as phone actions today.
- **Back as it was.** For a routine with `restore: true` and a "while" trigger, the phone keeps what each setting was
  before the routine changed it, and puts it back when the trigger ends. One rule, `restore_plan`, decides it for every
  phone setting: if the person changed the setting by hand meanwhile, it is left as they set it; if two routines hold the
  same setting, it goes back when the last one ends, to the value before the first. It has no exceptions: restore rules
  with exceptions are where people get lost in tools that have them.

**How server and phone split one routine.** Every trigger, fact and step kind has a `where` in its row: `server` or
`phone`.

- **Phone-only routines run on the phone when the server does not answer.** When the trigger, the guards and the steps
  are all `phone` or `time` (cases 5, 10 without the light, 12 without the light, 18), the server sends the phone a
  copy, as it does with tonight's alarm: `GET /routines/phone-plan` with each routine, its next time slots as absolute epochs, and the day facts it needs
  already worked out (holiday or not for the next days). The phone sets exact alarms for the slots, registers its
  watchers, runs the steps itself, and sends the run to the server's wake log when it can. No network is needed at the
  moment it runs.
- **Mixed routines run on the server.** The server leads; a `phone` step is sent with a push ("check now") and the phone
  fetches it, runs it and answers. Without push set up, the card says the step can be up to the phone's check interval
  late, and the plan says how to set push up.
- **A phone trigger with server steps** (case 3, case 8 without Home Assistant) is sent at once. If the phone is offline,
  it is sent when it can, and the routine's catch-up window decides whether it still runs.
- **Battery.** At save, the phone reports whether Medra is exempt from battery optimisation. A routine that needs the
  phone says so on the card when it is not, with the button to the setting. The person is never left to find this out.

#### Permissions at save

One function, `admit(routine) -> list[Problem]`, goes over every trigger, guard and step through its kind's row: the
agent's permission for each tool (`decide_call`, as today; anything that would ask is refused), the connection it needs,
the signal it needs, the Android permission the phone last reported for a `phone` row, push for a mixed routine, and
the access each fact in a guard or a `read` step needs. Each problem says what to turn on in the person's words ("Medra necesita acceso a No molestar") and where. A routine
with problems can be kept as a draft but not activated. `tests/test_admit.py` walks the whole table of kinds, every
trigger, fact and phone step, with and without what each needs.

#### Setting up without a terminal

- **Templates with typed slots.** `services/routines/*.json`, as `despertador.json` is now, with each slot typed:
  `device(domain, device_class)`, `place`, `app`, `contact`, `calendar`, `wifi`, `bluetooth`, `time`, `minutes`,
  `text`. Each type has a picker in the card: a device by its name from Home Assistant, a place from "Lugares", an app
  from the person's apps. Nobody types `light.bedroom`. This is Home Assistant's blueprint inputs. A routine made from a
  template keeps its own copy and the template's version; a new version is offered, never applied by itself.
- **Ideas de rutinas.** One function, `ideas()`, lists every template with whether its needs are met: the ones that work
  now first, then the ones one connection away, with what turning it on unlocks. The first templates are the cases above.
- **Medra notices a repeat.** A small classic detector over the signals Medra already has: the same change (Do not
  disturb on, an app opened) near the same trigger (a time window, a place, charging, the car) on at least
  `routines.repeat.min_days` of the last `routines.repeat.window_days`. It runs in shadow first and only writes what it
  would propose. A proposal is made the same way every time, one card in one place, with no setting for whether to
  propose (Jose, 2026-10-25). When it proposes, it fills the matching template: "Lo has hecho 9 de las últimas 10
  noches". It never makes a routine that has no template.
- **From words.** The agent picks a template when one fits and fills its slots; when none fits, it writes the plan from
  the tables, through `routine_propose`. The draft is checked by `admit`, shown in the card with any problem marked, and
  stays off until the person activates it, as Google Home does with its drafts.
- **Probar ahora, and probar con lo último.** "Probar ahora" runs it for real, as today. "Probar con lo último" runs the
  guards against the last real trigger (the last time the phone started charging) and says what would have happened,
  without running a step.

#### Not supported, on purpose

- **Loops, jumps, else blocks, nesting of guards.** Each one turns a plan into a program. Two guarded steps cover the
  real cases above.
- **Expressions, formatting, maths, regular expressions.** These are where every tool studied ends up programming.
  A value is shown as its fact gives it.
- **Variables the person sets, or values kept between runs.** A fact or an app's entries holds state; a routine's
  steps do not. Only a routine whose agent has a thinking role keeps notes and its last runs (see "What we take from AI
  agent tools"), which the person can read and clear.
- **A model in a guard, or a model choosing a device.** The model writes texts beside the steps, as today.
- **Turning Wi-Fi, mobile data or airplane mode on or off.** Android does not let apps do it.
- **Opening an app from the background, or sending a message with no connection the person set up.**
- **Runs queued or in parallel.** One at a time.
- **A routine calling another routine.** `routine_run` stays in `steps.never_tools`.
- **Webhooks from outside as triggers, and triggers from other people's phones.** Later, if a case asks for them.
- **A household.** "Whoever is home" means the person's own Medra.
- **A visual block editor.** The card is the editor.

#### Our choices against the references

- **Triggers apart from guards** follows MacroDroid's constraints and Home Assistant, and breaks from Alexa: every
  trigger kind takes the same guards, so the logic does not depend on which event started it.
- **All or any, one level** follows Google Home and Samsung's all or any, and breaks from Google's script editor and
  Zapier's paths: nesting is where a card stops reading as a sentence.
- **The `read` step and the field picker** follow IFTTT's queries and Zapier's field picking, and break from Home
  Assistant, n8n and Tasker: no template language to learn.
- **"Al terminar"** follows Samsung's restore and Tasker's entry and exit, and breaks from both on exceptions: one rule
  for every setting.
- **No asking before a run** breaks from iOS's "ask before running": at 7:00 nobody is there to tap. Permissions are
  settled at save instead, as the design above already does.
- **Typed slots** follow Home Assistant's blueprints, and break from them on updates: a new template version is offered,
  never applied.
- **Drafts stay off until valid and activated** follows Google Home's AI drafts.
- **Probar con lo último** follows Zapier's test against real data.
- **One run at a time** takes Home Assistant's `single` mode only; queued and parallel runs are left out.
- **A plan, not a graph** breaks from Automate and Node-RED: a list of steps with guards is what the twenty cases need.

#### Settings

Every limit and default above is a setting with a value, not a code path:

- `routines.facts.max_age_minutes`, `routines.place.radius_m`, `routines.home.for_max_minutes`
- `routines.repeat.*`, `routines.watch.notification_apps_max`, `routines.phone.answer_seconds`, `routines.phone_plan.*`
- `routines.turn.notify_max_per_run`, `routines.turn.thinking_roles`, `routines.turn.previous_runs`,
  `routines.turn.notes_max_chars`, `routines.turn.min_interval_minutes`
- `routines.retry.max`, `routines.missing_hold_hours`, `routines.fail_streak`
- the steps' existing `steps.*`

### Batches

| # | Where | What | Min |
|---|---|---|---|
| 1 | Server | `when`, `TRIGGERS`, `triggers_of`, `admit` with its table test; `time`, `moment` (the Despertador, sunrise and sunset, a calendar event with an offset) and `calendar` on the one scheduler; the Despertador template on `moment` | 90 |
| 2 | Server | `FACTS`, `only_if` (all or any) on routines and steps, the unknown rule, the `read` step, `{{read.*}}` and `{{trigger.*}}` under `chosen_by_template`, "Probar con lo último" | 90 |
| 3 | Server | The `home` trigger over Home Assistant's websocket through the network rule, with "for N minutes", reconnects and the echo rule; the `home` and `entity` facts | 75 |
| 4 | Phone + server | `GET /routines/watch`, geofences, charging, Wi-Fi, Bluetooth, first unlock, watched notifications sent at once, `POST /routines/fired`; walked on the emulator | 120 |
| 5 | Phone + server | `PHONE_STEPS` (Do not disturb, ringer, volume, notice with buttons, ring, speak), read back, `restore_plan` with its table test, the phone's grants and battery exemption in `admit` | 120 |
| 6 | Phone | Phone-only routines: `GET /routines/phone-plan`, exact alarms, local runs, runs sent to the wake log | 90 |
| 7 | Phone + server | Typed slots and their pickers in the plan card, "Cuándo", "Solo si", "Al terminar", the "+ dato" chip; `ideas()` and the first ten templates from the cases | 120 |
| 8 | Server | The repeat detector in shadow, then proposals filled from templates; the agent fills templates from words | 90 |
| 9 | Server + phone | The model turn: guards before it, quoted trigger data, its last runs and notes only for a thinking role, the per-run `notify` cap, no routine tools in a routine's turn, retries, the failure streak, the missing-connection hold, `once` and `until`, the minimum interval in `admit`, the notes on the card | 90 |

Batches 1 to 3 need nothing on the phone. Each batch ends with its table test and a walk of one case end to end.

### Risks

- **Phone makers' battery layers** kill geofences and receivers. Measured on the emulator only; a real Samsung or Xiaomi
  may be worse. The card says when Medra is not exempt.
- **Geofences are late** by minutes and can miss a short visit. Arriving at the gym is fine; "the moment I open the
  door" is not.
- **Home Assistant's websocket** drops. The server reconnects and reads the watched states again; a change missed in the
  gap is caught by comparing, not lost silently.
- **The card grows.** Four parts and a picker must still read at a glance. If it does not, "Solo si" and "Al terminar"
  fold away.
- **Notification text is private.** A trigger on words needs `router.share_text`, and that stays off by default.
- **Health and safety cases** (11) depend on the phone, the network and Home Assistant. The template says Medra is not a
  medical alarm.
- **Phone-only routines** live in two places. The server's copy wins, and the phone's copy carries its version.
