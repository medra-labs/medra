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
  words, vars, reminder, grants, theme, reducedMotion, sound, locale, lang }`.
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
- `medra.fetch(url)`: a GET through the server's network tool, under the same per-host grant.
- `medra.get(name)`, `medra.set(name, value)`: the screen's `$variables`.
- `medra.haptic("tick" | "success" | "heavy")`, `medra.bell()`, `medra.keepAwake(on)`.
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
