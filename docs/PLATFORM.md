# Routines of fixed steps

Medra can wake an agent: a model turn with a prompt, by time or event, through the gate. It could not run fixed steps
that must happen reliably without the model deciding, with the app closed, on the person's own services and devices,
checking each step and falling back when one fails. The first real case is Jose's alarm (light sunrise through Home
Assistant, the TV opening a page, a short morning speech, the phone ringing if the house did not wake). This page is the
design that closes the gap for everyone, from people who tinker to people who never open a terminal. It joins two
independent designs written on 2026-10-24, one from the person's side and one from the engineering side.

The proposals here are the assistant's until Jose decides (`DECISIONS.md`, Open, "Routines of fixed steps").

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
- **A model helps** to write the speech (at the hour, with last night's sleep), sum up data for a coach's note, explain a failure and propose an hour. It never
  decides whether the routine runs, which device it touches, whether a step worked, or to skip the fallback. A model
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

Not supported, on purpose: loops, conditions beyond `on_fail`, expressions, code, nesting, jumps. Templates are limited
to `{{wake.time}}` and `{{prepared.<key>}}`. A step never holds a secret: it names a URL, and the host's connection adds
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
(`{ring_at_epoch, grace_seconds, state, night_id}`) and pushes it. The phone sets `setAlarmClock(ring_at + grace)`, exact and through Doze. When
the server's checks pass it marks the night `disarmed` and pushes again; the phone cancels. When the alarm fires the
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
check, TV and page, check, the speech), the speech's model turn at the hour, from shadow to active after `shadow_days`. The coach of
the evening is the second case: read data (fixed), write the note (model), notify (fixed).

Waiting: "when I arrive at the gym" (needs a phone geofence; visits arrive late), file transfers to a NAS, conditions
beyond "if it fails", a visual block editor, shared templates.

## Risks

- Tailscale's MagicDNS inside Docker.
- Home Assistant answers 200 before the light changes: every `call` that matters has its `check`.
- The TV bridge is not idempotent: a retry could speak twice.
- A lost disarm push makes the phone ring after the house woke: the acceptable failure.
- Phone makers' battery layers.
- Clock skew between server and phone: always absolute epoch.
