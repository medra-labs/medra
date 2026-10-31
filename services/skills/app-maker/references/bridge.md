# The bridge, in full

What a free-form part (a `Sandbox` piece) gets from the host. The phone and the web demo put the same three things
before it: a Content-Security-Policy, Medra's stylesheet and the bridge (`packages/contract/sandbox/`).

## The look

CSS variables, light and dark (`<html data-theme="light|dark">`):

- Tones: `--ground`, `--surface`, `--raised`, `--line` (a hairline), `--fg` (ink), `--fg2`, `--muted`, `--fill` and
  `--fill-ink` (the one strong tone and the ink on it).
- Outcomes: `--ok`, `--warn`, `--danger`.
- The better-or-worse scale: `--s1` (coral), `--s2` (soft orange), `--s3` (gold), `--s4` (sage-emerald).
- One data hue: `--data`. It is the app's own colour, which the person can change as a setting, so a part draws its hue with `var(--data)` and never a fixed colour.
- The agent's violet: `--agent`, `--agent-tint`. Only where an agent is or changed something.
- Type: `--font`, `--t28`, `--t20`, `--t16`, `--t14`, `--t12`.
- Shape and motion: `--radius`, `--radius-s`, `--ease`, `--open` (500 ms), `--close` (300 ms).
- Ready-made classes: `.m-meta`, `.m-figure`, `.m-tray`, `.m-chip` (with `aria-pressed`), `.m-button` and
  `.m-button.soft`.
- `--muted` (and `.m-meta`, which uses it) is the quietest text tone. It reaches 4.5:1 on `--ground`, `--surface`
  and `--raised` in light and dark, so it can carry small meta text; `--fg2` sits between it and `--fg`. A part may set any of these
  variables for itself in `:root` and `html[data-theme="dark"]`; its own always win.

`data-motion="reduced"` on `<html>` stops animations and transitions. A part may override any of it.

## window.medra

- `medra.ready`: a promise (or a call that returns one) with the context `{ app, params, data: { summary, entries },
  words, vars, reminder, grants, theme, reducedMotion, sound, locale, lang, insets }`. `insets` is what of a part that
  is the whole screen the page covers, in CSS pixels (`top`, `bottom`, `controlsStart`, `controlsEnd`,
  `controlsHeight`), also set as `--medra-inset-top`, `--medra-inset-bottom`, `--medra-controls-start`,
  `--medra-controls-end` and `--medra-controls-height`; all 0 for any other part.
- `medra.on("change", cb)`: called with the new context when the data, the screen's variables or the theme change.
- `medra.add(values)`, `medra.undo()`, `medra.setParams(params)`, `medra.setReminder({ on, at } | { on, every, start,
  end })`: the app's own data, through the `app_data` tool.
- `medra.tools.list()`, `medra.tools.call(name, args)`: the backend's tool registry. Each tool beyond the app's own
  data asks the person once and the answer is kept with the app.
- Another app's data, read only: declare it as `app:<id>` in the app's tools (from the plan) and call
  `medra.tools.call("app_data", { app: "<id>", action: "read" })`. It resolves with an object of that app's figures and
  latest entries (`{ id, name, summary, entries, ... }`, no `JSON.parse` needed) once the
  person allows the pair; until then the call fails and the part gets nothing, so it must look right without it (say
  what it would show, or leave that piece out).
- Adding to another app: declare `app:<id>:write` too, only when the plan says so, and call
  `medra.tools.call("app_data", { app: "<id>", action: "add", values: {...} })`. It is a grant of its own, asked
  apart from reading; until the person allows it the call fails and nothing is written.
- `medra.fetch(url)`: a GET through the server's network tool, under the same per-host grant. It resolves with the
  body as text.
- `medra.send(url, body, { method })`: changes something on a host through the server's `net_send` (POST when `method`
  is left out; PUT, PATCH and DELETE too). Declare `network:<host>:write`, only when the plan says the app changes
  something there (a light, a scene). It is a grant of its own, asked apart from reading; the page itself never reaches
  that host, so a host the part only writes to needs no `network:<host>`. Resolves with the answer's body as text.
- `medra.routines.run(id)` and `medra.routines.runs(id)`: one of the person's routines, as `<agent>/<id>` (the job lists
  them). Declare `routine:<agent>/<id>`; one answer from the person covers both calls. See "Running a routine" below.
- `medra.get(name)`, `medra.set(name, value)`: the screen's `$variables`.
- `medra.haptic("tick" | "success" | "heavy")`, `medra.bell()`, `medra.keepAwake(on)`.
- `medra.open({kind, id?, text?, section?})`: `chat` (the chat over the screen, `text` said at once), `conversation`, `agent`, `medra` (the Medra page left of the home; `section` is `conversations`, `agents`, `routines` or `apps`) or
  `app`, by id. A chat opened from the app's part or widget has the app in context.
- `medra.image(find, ratio)`: the picture of a thing, found by what it shows ("Kakashi Hatake anime"), as an address an
  `<img>` can show, or null when nothing was found. `ratio` is "wide", "square" or "cover". No host has to be allowed.
- `data-find="..."` (and `data-ratio`) on an element: an `<img>` gets the picture as its source, anything else as its
  background, including elements the part adds later. One that finds nothing gets `data-find-missing`, and the
  builder's look refuses delivery while it shows.

## What the phone can do (capabilities)

Small models on the phone, each off until the person turns it on (`capabilities.<id>` in the settings). The job says
which are on; use only those, and only when the plan calls for one. Declare each a part uses as `cap:<id>` in
`app_tools`, as hosts and other apps are declared. The person answers each app apart (Siempre, Solo esta vez, Nunca).
Every call returns a promise.

- `cap:ocr`: `medra.ocr(image?)` resolves `{ text, blocks: [{ text, box: { x, y, width, height } }] }`. `image` is a
  `data:` URL of a picture; without it the phone opens its photo picker. An empty `text` means no text was found.
- `cap:listen`: `medra.listen({ language?, prompt? })` resolves `{ text, alternatives: [string], language }`. The phone
  shows that it is listening; `prompt` is a few words it shows meanwhile.
- `cap:speak`: `medra.speak(text, { language?, rate?, pitch? })` resolves `{ spoken: true }` once it finished. A new call
  stops the one before, which fails as `cancelled`.
- `cap:translate`: `medra.translate(text, { to, from? })` resolves `{ text, from, to }`, with codes such as `es` and `en`.
  Without `from` the phone finds the language. A language it does not have yet is downloaded first, only on Wi-Fi
  unless the person changed that.

Options left out follow the person's settings; language codes left out are the person's language. A call that cannot
go on rejects with an `Error` whose `code` is one of:

- `denied`: the capability is off, the app does not declare it, or the person has not allowed it (yet, or said Nunca).
  A part cannot tell which, and must still make sense without it.
- `unavailable`: this host cannot do it now: the web demo, a phone without the model, or a language it cannot get yet.
- `cancelled`: the person closed the picker or the dialog, or a newer call interrupted this one.
- `invalid`: the arguments are wrong (no text, a text past the length the person set, a picture that is not an image).
- `failed`: anything else; `error.message` says what.

## A full-screen part, the skeleton

```html
<style>
  html, body { height: 100vh; height: 100dvh; margin: 0; overflow: hidden; }
  .feed { height: 100vh; height: 100dvh; overflow-y: auto; scroll-snap-type: y mandatory; overscroll-behavior: contain; }
  .card { height: 100vh; height: 100dvh; scroll-snap-align: start; display: flex; flex-direction: column; justify-content: flex-end; padding: 24px 20px 32px; box-sizing: border-box; }
</style>
<div class="feed" id="feed"></div>
<script>
  (async () => {
    const ctx = await medra.ready;
    const feed = document.getElementById("feed");
    // Build the cards from ctx.data or from medra.fetch(...) of a declared host.
  })();
</script>
```

`height: 100%` does not work here: the page has no height of its own, so the part would collapse.

## Running a routine

A routine is fixed steps the server runs (a light, a check, the TV) or a turn of an agent, on its schedule. An app is its
face, never its engine: it shows when it runs next and how it went, and offers a button to run it now. Use it only when
the plan asks for it, and only a routine the job lists.

- `medra.routines.run(id)` runs it now, as a tap on the routine would: through the same gate, so quiet hours and the
  daily limit do not hold it back but a run still going does. It resolves with `{ run, by, outcome, reason?, summary?,
  did?, failed? }`. `outcome` is `done`, `error` or `interrupted` when it ended within a few seconds, `running` when it
  goes on, and `skipped` with a `reason` (`still_running`, `agent_paused`, `off`) when it did not start.
- `medra.routines.runs(id)` resolves with `{ routine: { name, paused }, next: { at, epoch } | null, runs: [...] }`:
  `next` is when its schedule runs it next (`at` in local time, `epoch` in seconds, like tonight's alarm), and `runs`
  are its last runs, newest first, each as `run` answers.
- Both reject until the person allows the app (and after a Nunca), and while the maker tries the app. The part shows
  what it can without them and says what the button would do.

The Despertador as an app, for the routine `general/a1b2c3d4`. Its tools:

```json
["routine:general/a1b2c3d4"]
```

Its part, in full:

```html
<style>
  .clock { display: flex; flex-direction: column; gap: 12px; padding: 20px; }
  .time { font-size: var(--t28); font-weight: 600; color: var(--fg); }
  .last { min-height: 1.4em; }
</style>
<div class="clock">
  <div class="m-meta">Mañana</div>
  <div class="time" id="time">--:--</div>
  <div class="m-meta last" id="last"></div>
  <button class="m-button" id="try">Probar ahora</button>
</div>
<script>
  (async () => {
    const ID = "general/a1b2c3d4";
    const ctx = await medra.ready;
    const time = document.getElementById("time");
    const last = document.getElementById("last");
    const button = document.getElementById("try");
    const clock = (epoch) => new Date(epoch * 1000).toLocaleTimeString(ctx.locale, { hour: "2-digit", minute: "2-digit" });
    const said = { done: "Salió bien", error: "Falló", interrupted: "Se cortó", running: "En marcha", skipped: "No empezó" };
    function show(run) {
      if (!run) { last.textContent = "Aún no se ha probado"; return; }
      last.textContent = (said[run.outcome] || run.outcome) + (run.summary ? ": " + run.summary : "");
    }
    medra.routines.runs(ID)
      .then((state) => { time.textContent = state.next ? clock(state.next.epoch) : "Sin hora"; show(state.runs[0]); })
      // Not allowed yet: the first tap on the button asks the person.
      .catch(() => { last.textContent = "Toca Probar ahora para verlo"; });
    button.addEventListener("click", () => {
      button.disabled = true;
      last.textContent = "Probando…";
      medra.routines.run(ID)
        .then((run) => { show(run); medra.haptic(run.outcome === "done" ? "success" : "tick"); })
        .catch(() => { last.textContent = "Sin permiso para lanzarla"; })
        .finally(() => { button.disabled = false; });
    });
  })();
</script>
```
