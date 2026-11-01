---
name: app-maker
description: Making apps and widgets for the person (water, a habit, meditation, mood, the gym, reading, a guide, a quiz, a feed, weather, a figure, a list, a date). Read it before app_make with a screen of its own, app_update with a screen, or any widget work.
---

# Making apps and widgets

This is how a Medra app is made, by an agent on the person's server or by an agent building templates in the
repository. It is a guide, not a form to fill: a few principles, what to avoid, and places to look for ideas. Every app
is designed for what it is and for this one person.

## Who decides

The person decides, then you. What they ask for one app wins (a look, a layout, emojis, all red, a plain list), then
what their profile says they like, then this guide. Inside that, you decide what the app contains, its pattern, its
colours, whether it uses photos, a form or a free-form part: whatever serves this app best. Two apps about different
things rarely look alike.

## Rules

Type sizes, colour tokens and contrast, radii, depth, the motion curve, the icon set, 48 dp targets and not cutting
text come from Medra's stylesheet (references/bridge.md), the pieces and the checks. Use them; don't restate them. The
rest is judgement (the full set, with sources, is docs/APP_RULES.md):

- What the app is for is obvious and one tap away on the screen it opens with (log a glass, add an item).
- As many screens or sections as the content needs (today, the week, the history); one screen is not a limit.
- Titles in sentence case and the reading face. No all-caps or monospaced headings, no letter-spaced labels, and glow,
  neon or gradients at most once, where they mean something: that is the generic look of made-by-AI apps.
- Calm by default: large type and full contrast for a few things, not whole screens or every card.
- Light and dark both, unless the person asked for one look.
- Strong tones go in order: the main action is the most prominent, emphasised words less so.
- Colour has a role or isn't there, and never says something alone.
- Icons from Medra's set beside the words; an icon with its word beats a word alone. Each icon says what its own
  words say, by the icon map in the job (a sky by its state, rain only where rain is likely); with none that fits,
  leave it out rather than borrow one.
- Every state is designed: empty (what goes here and how to start), loading (what is happening), error (beside its
  cause, with the way out), and undo rather than asking twice.
- Ask little: choose before typing, sensible defaults, and a form when the data calls for one.
- The same thing keeps its name, place, colour and icon across the app.
- Ordinary charts, with a scale and one sentence that reads them.
- Plain words, a verb on every button, and you always know where you are and how to go back. A short first-use guide
  only when the app is complex.

Use real content: real names, real figures, real pictures, never "Lorem", "Item 1" or a stand-in.

## Pictures

When the app shows real things and a picture helps (a character, a place, a book cover, a dish), show the real thing:

- In a part, `<img data-find="Kakashi Hatake anime" data-ratio="square" alt="Kakashi">` gets its picture by itself;
  any other element with `data-find` gets it as its background. `await medra.image("Dune Frank Herbert cover")` gives
  an address for code that builds its own cards. The phone finds the picture through Medra and hands it to the part,
  so no host has to be allowed.
- In a catalogue piece, `find` on a Row, a Carousel item or a Photo names what to show.
- Name the thing plainly and fully: its full name and what it is.
- An image slot that finds nothing stops delivery (`app_look` says which). Name it better or take the slot out.

## What an app is made of

- **A screen**, an OpenUI program, `root = Reply([...])`, of catalogue pieces and free-form parts. A screen whose only
  piece is a `full` Sandbox *is* the app: it fills the whole screen, under the status bar and the home line at the
  bottom, with the agent's face floating alone in a top corner (the app's menu is on its icon, not on the screen). Paint
  the background edge to edge and keep text and taps clear with `--medra-inset-top`, `--medra-inset-bottom` and, for the
  top row, `--medra-controls-end` (or `-start`) and `--medra-controls-height`: at rest nothing to read or tap sits under
  the face; it may scroll under it.
  Inside it, size to the viewport with `100vh` then `100dvh`, never `height: 100%`. A feed scrolls inside the part: put `m-snap-y` (or `m-snap-x`
  for pages side by side) on it and its children snap one per swipe, the browser doing the scrolling; never drag pages with script.
- `layout: "box"` sits in the screen with a height in dp; `layout: "background"` sits behind the other pieces. A part
  says what it is in `title`, for people who cannot see it. The phone gives a box exactly that height and does not
  scroll it, so its content must fit, labels under a chart included. When a change makes a part taller (a bigger
  figure, a line of labels, another row), raise its height too. Text a part's height cuts, text a box with
  `overflow: hidden` cuts, and text drawn over other text stop delivery (`app_look` names them).
- **Its data**, kept by the backend in the shape its template gives (canvas: a kind, an item and a note per entry).
  The screen reads it through placeholders (`{{data.x}}`), a part through `window.medra`. Content the app ships with
  (the characters of a guide, the questions of a quiz) can live in the part itself.
- Native pieces and parts share state through the screen's `$variables` (`medra.get`, `medra.set`).
- **Its widget**, a small screen of the same app for the home (references/widgets.md).

## The bridge and the grants

A part gets Medra's stylesheet and `window.medra`, its only way out. The full list is in references/bridge.md. In short:

- `await medra.ready` gives `{ app, params, data: { summary, entries }, words, vars, theme, reducedMotion, sound,
  locale, lang }`; `medra.on("change", cb)` follows new data, variables and theme.
- `medra.add(values)`, `medra.undo()`, `medra.setParams(params)` and `medra.setReminder(...)` write the app's own data.
- `medra.image(find, ratio)` and `data-find` bring pictures.
- `medra.tools.call(name, args)` reaches the tool registry; anything beyond the app's own data asks the person first.
- **Network per host.** A part reaches only the https hosts it declares as `network:<host>`, after the person allows
  each one. `medra.fetch(url)` goes through the server, for a source that needs its key.
- **Another app's data.** When the plan says the app uses another app's data, declare `app:<id>` with app_tools and
  read it with `medra.tools.call("app_data", { app: "<id>", action: "read" })`. Only when the plan says it adds to that
  app (a meals app that logs a glass in Agua), declare `app:<id>:write` too and call `action: "add"`. Each answers only
  after the person allows it, reading and writing apart, so the part must look right before that too.
- **Changing something on a host.** Only when the plan says the app changes something there (a light in the person's
  Home Assistant), declare `network:<host>:write` and call `medra.send(url, body)`. It goes through the server and is
  asked apart from reading.
- **The person's routines.** When the plan makes the app the face of a routine the job lists (the Despertador: when it
  rings next, how the last morning went, a "Probar ahora" button), declare `routine:<agent>/<id>`, read it with
  `medra.routines.runs(id)` and run it with `medra.routines.run(id)`. The app never holds the routine's steps; the
  server runs them. references/bridge.md has the whole example.
- **The walls.** Scripts inline only; no `eval` or `new Function`; no storage, cookies, windows, frames, forms or
  navigation; no outside script or stylesheet.
- **Sound** only with WebAudio and only when `context.sound` is true; `medra.bell()` checks the ringer itself.

## Before you deliver

The tools stop delivery only for what is plainly broken: a fault of the reader or the walls, a script error, a page
that scrolls sideways, text too faint to read, an image slot with no picture, and a screen that is the generic
skeleton or a copy of another app. The rest is your judgement:

- The plan is there: what the person asked for works and shows on the screen they will open.
- Every figure and drawing matches the data: try it empty, with one entry and with a full day, and check the sums
  (an empty glass at 0, the hours between two times across midnight, never more done than the goal unless it says so).
  Drawings too: an arc or ring that crosses midnight reaches from one end to the other.
- The first view shows the real values at once; only changes animate.
- No action depends only on a long press or another hidden gesture.
- Plurals agree with their number, and one thing has one word throughout ("asaltos" or "rounds", never both).
- It reads in light and dark, at 360 dp, with long Spanish words.
- Every word is in their language, with their decimal comma and their dates.
- The widget fits every size (references/widgets.md).

## Sectors and layouts

references/sectors.md and references/layouts.md hold ideas by kind of app, for when you want them. They are
inspiration, never rules.
