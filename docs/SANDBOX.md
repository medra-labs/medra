# Free-form parts

A `Sandbox` piece carries HTML, CSS and JS for what the catalogue cannot draw: a glass that fills, a breathing circle,
a face shaped with a finger, a sky that follows the weather. The rest of the screen stays catalogue pieces. A part
can sit in the screen (`layout: box`, with a height in dp), take the whole screen (`full`) or sit behind the other
pieces (`background`).

## What a part gets

The host puts three things before the part: a Content-Security-Policy, Medra's stylesheet
(`packages/contract/sandbox/medra.css`) and the bridge (`bridge.js`), in the shell `shell.html`. The phone and the web
demo use the same three files. The stylesheet comes from the person's server (`GET /sandbox/medra.css`, the file in
`sandbox_stylesheet`): the phone keeps the last copy it got, asks again with its ETag whenever the server is reached, and
uses the copy built into the APK until it has one. The builder's renders draw with the same file.

- **The look.** CSS variables for the tones (`--ground`, `--surface`, `--raised`, `--fg`, `--fg2`, `--muted`,
  `--fill`, `--fill-ink`), the better-or-worse scale (`--s1` to `--s4`), one data hue (`--data`, the app's own colour
  when it has one), the violet that means an agent (`--agent`, never for anything else), the type sizes (`--t28` to `--t12`), the radius and the one
  curve (`--ease`). `<html>` has `data-theme` and `data-motion="reduced"` when the person asks for less motion, and
  the stylesheet then stops animations. A part may override any of it.
- **`window.medra`.**
  - `medra.ready` (a promise, or a call that returns one) gives the context: `{ app, params, data: { summary,
    entries }, words, vars, reminder, grants, theme, reducedMotion, sound, locale, lang, insets }`. `insets` says what
    of a part that is the whole screen the page covers, in CSS pixels: the status bar (`top`), the buttons
    (`bottom`) and the corner of the floating face and "…" (`controlsStart` or `controlsEnd`, and `controlsHeight`).
    The bridge sets the same as `--medra-inset-top`, `--medra-inset-bottom` and `--medra-controls-*`, 0 for any
    other part, so a part paints its background under them and keeps its content clear.
  - `medra.on("change", cb)` is called with the new context when the data, the screen's variables or the theme change.
  - `medra.tools.list()` and `medra.tools.call(name, args)` reach the backend's tool registry, the same one agents use.
  - Shorthands for the app's own data: `medra.add(values)`, `medra.undo()`, `medra.setParams(params)`,
    `medra.setReminder({ on, at } | { on, every, start, end })`, all through the `app_data` tool.
  - `medra.fetch(url)` is a GET through the server's network tool, for a source that needs the server's key or does
    not let a page read it.
  - `medra.send(url, body, { method })` changes something on a host through the server's `net_send`, under
    `network:<host>:write`, asked apart from reading. The page itself never reaches that host.
  - `medra.routines.run(id)` and `medra.routines.runs(id)` run one of the person's routines by hand and read its last
    runs, under `routine:<agent>/<id>` (services/src/medra/tools/routines.py).
  - `medra.get(name)` and `medra.set(name, value)` read and write the screen's `$variables`, so a native ring follows
    the part and a native chip can change the part.
  - `medra.haptic("tick" | "success" | "heavy")`, `medra.bell()` and `medra.keepAwake(on)`.
  - `medra.open({kind, id?, text?})` opens one of Medra's places: `chat` (the chat over the screen; with `text`, said at
    once), `conversation`, `agent` (a new conversation with it), `app` or `medra` (the Medra page left of the home, with an
    optional `section`; when the person turned the page off, the full screen of that section). A chat opened from an app's part or widget has
    that app in context. The phone decides it in one function (`openRequestOf`); a host with nowhere to open it refuses.
  - `medra.image(find, ratio)` gives the picture of a thing named by what it shows, and `data-find="..."` on an element
    fills it by itself (an `<img>`'s source, anything else's background, elements added later too). The backend finds
    the picture with the same search as a piece's `find` (`GET /image`), the phone fetches it outside the WebView and
    hands it over as a `data:` address, so the part reaches no host and nobody is asked. One that finds nothing gets
    `data-find-missing`. The web demo has no backend and answers none.
- **Sound.** A part may make its own with WebAudio. `context.sound` is true only with the ringer on; `medra.bell()`
  checks the ringer itself.

## Back and drafts

- **Back closes the part's own things first.** Inside an app, the system's back asks the part before it leaves the app:
  the part's own answer (`medra.onBack(cb)`, where `cb` returns true when it closed something), then an open
  `<dialog>`, then a shown element marked `data-back`, then a shown button whose words are a way back in the person's
  language (`context.backWords`, from the app's resources). Only when nothing is open does back leave the app.
- **What is typed is kept until it is saved.** The bridge keeps the text of a part's fields (not a password, a file or a
  tick), by the field's name, id, label or placeholder, and the phone keeps it with the app (`SandboxDrafts`). When the
  part opens again, an empty field with the same name gets its text back. `medra.add` lets the draft go. The web demo
  keeps none.

## The walls

- **Network.** A part reaches only the https hosts it declares in its tools as `network:<host>`, and only after the
  person allows each one. The phone asks under the part the first time ("Esta app quiere conectarse a
  api.open-meteo.com · Permitir / No", with "También lee tus registros de esta app" inside an app) and keeps the answer
  with the app. The WebView refuses every other request, and the page's policy lists the same hosts for `connect-src`
  and `img-src`. `medra.fetch` is decided by the same grant. A host's key, when the server has one
  (`network_secrets`), is added by the server and never reaches the part.
- **Tools.** An app's own data is granted to its parts. Any other tool asks the person first and the answer is kept
  per app; "Forget what I allowed" in the app's menu takes every answer back.
- **Other apps.** A part reads another of the person's apps only when it declares it as `app:<id>` among its tools, and
  only once the person allowed that pair; the answer is kept with the reading app like a host's. Until then the call
  is refused and the part gets nothing of the other app. It adds to, undoes or changes another app's data only when it
  declares `app:<id>:write` and the person allowed that pair too, a grant apart from reading (`apps/reach.py`).
- **The phone's models.** A part reads the text in a photo, listens, reads aloud or translates only through the bridge
  (`medra.ocr`, `medra.listen`, `medra.speak`, `medra.translate`), and only when it declares `cap:<id>` among its tools,
  the person turned that capability on, and allowed it for that app (Siempre, Solo esta vez or Nunca, kept with the
  app). A refusal rejects with its code (`denied`, `unavailable`, `cancelled`, `invalid`, `failed`), and a part cannot
  tell a capability that is off from one it was not allowed. The web demo answers `unavailable` to all four.
- **Nothing else.** Scripts only inline, no `eval` or `new Function`, no files, no content, no storage, no cookies, no
  window, no navigation, no frames, no forms. On Android the WebView has file and content access off, storage off, one
  window, navigation refused, permissions denied and a JavaScript interface that only takes the bridge's messages.
  The web demo puts the part in an iframe sandboxed to scripts only.
- **The check before it goes out.** The backend reads every part a screen carries (in a chat answer or an app's
  screen) and refuses one that names an address it does not declare, loads a script or a stylesheet, evaluates code,
  keeps its own storage, reaches past its frame or is longer than `sandbox_max_chars`. The faults go back to the model
  with the screen's other faults, so it corrects them.

## Remixing a starter

`app_starter` gives the model a template's screen with its placeholders, its parts with their design briefs and the
names of its figures. `app_make` and `app_update` take a `screen` of the app's own and the `tools` its parts use;
it is read with the library's reader and kept only when it passes.
