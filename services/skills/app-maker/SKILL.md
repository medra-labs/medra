---
name: app-maker
description: Making apps and widgets for the person (water, a habit, meditation, mood, the gym, reading, a guide, a quiz, a feed, weather, a figure, a list, a date). Read it before app_make with a screen of its own, app_update with a screen, or any widget work.
---

# Making apps and widgets

This is how a Medra app is made, by an agent on the person's server or by an agent building templates in the
repository. It is a guide, not a form to fill: a few principles, what to avoid, and places to look for ideas. Every app
is designed for what it is and for this one person.

## The bar

An app is as good as the best app ever made for its subject, made for this one person, and it feels alive. Before you
write anything, picture it: what the best app of its kind does (references/sectors.md), what this person said (their
cups, their days, their characters, their books), and the one interaction that makes it this app. Two apps about
different things should not look alike. A generic app is a failure even if it works.

**What the person asks for wins** over anything in this guide: a look, a layout, a piece they named, a plain list if
that is what they want.

## Design from the idea

The planner's plan carries a design idea: the kind of app, how it should feel, its interaction, its life and the shape
its content asks for. Start there, not from a template's screen.

- **The heart of the app is its interaction.** Swiping through characters, holding a ring until it fills, scrubbing a
  timeline, flipping a card to answer, a shelf of covers to pull one from. When no catalogue piece draws it, write it
  as a free-form part (a `Sandbox`) with its own layout and motion: one part, several, or one that is the whole app.
- **Catalogue pieces are for the standard bits** where they fit: a figure, a list, a form field, a button. They bring
  Medra's look for free. They are not a skeleton to fill. A heading, rows, a few stats, a week of bars and a month
  grid is the screen every app fell into; use that only when the content truly is that, and `app_check` says when a
  screen is too close to it or to another of the person's apps.
- **Content apps are for reading and browsing.** A guide, a reference, something to learn: big pictures, a gallery,
  cards with room for the text, sections to move between, a detail that opens in place. Not a wiki of rows.
- **Templates are starting points.** Take one made for this kind of app when it helps (its data, its widget, its
  reminders), change its screen freely or throw it away. `canvas` is the blank start: it keeps entries of any kind and
  implies no layout. Never take a template made for something else (a checklist for a character guide, a counter for
  a workout): `app_new` refuses one that does not fit the plan's kind.

## Life

An app answers. It moves to explain what happened and changes as it is used.

- Things enter: the first screen comes in, a new card slides from where it was added, a picture comes into focus.
- A touch answers at once: a press tone, a tick, a ring that follows the finger, `medra.haptic("tick")`.
- A done is a small moment: the check draws itself, the glass settles at the goal, the card flips to its answer.
  Small, never confetti everywhere.
- States change: today's empty glass, a streak that grows, characters you have seen marked, a quiz that remembers
  what you missed.
- One curve, `--ease` (`cubic-bezier(0.32, 0.72, 0, 1)`), about 0.5 s to open and 0.3 s to close, no bounce. With
  `data-motion="reduced"` it still works and nothing drifts or travels.

## A look that fits

Medra's tones are the default (the CSS variables of references/bridge.md), not a cap. Let the subject set the mood
where it helps: a Naruto app can have its orange and its energy, a reading app the calm of paper, a night sky for
sleep. Keep it readable in light and dark, and keep the violet (`--agent`) for agents only.

What makes an app look generated, to avoid:

- **No hierarchy.** One thing leads each screen. Five sizes (28, 20, 16, 14, 12), three weights (400 to read, 500 to
  act, 600 to announce), sentence case.
- **Boxes in boxes.** Order comes from space and type first; borders and cards only where they add something.
  Generous spacing.
- **Colour everywhere.** Grey is the default; a colour means something. An amount is one data hue in steps
  (`--data`); a measure against a goal is the better-or-worse scale (`--s1` to `--s4`); up to four categories get a
  hue each with a legend. No rainbows, no badge repeating what the colour says.
- **Gradients and glass on everything.** Depth comes from tones. Glass only over a picture.
- **Emoji or letters as icons.** A real thing gets a real picture; an action gets an icon.
- **Invented lines.** No motivational slogans, taglines or made-up titles the person did not ask for. Words say what
  is there.
- **Placeholders.** No grey boxes, "Lorem", "Item 1" or stand-in pictures. Real names, real figures, real pictures.

## Pictures

A character, a place, a book cover, a dish, a glove: show the real thing.

- In a part, `<img data-find="Kakashi Hatake anime" data-ratio="square" alt="Kakashi">` gets its picture by itself;
  any other element with `data-find` gets it as its background. `await medra.image("Dune Frank Herbert cover")` gives
  an address for code that builds its own cards. The phone finds the picture through Medra and hands it to the part,
  so no host has to be allowed.
- In a catalogue piece, `find` on a Row, a Carousel item or a Photo names what to show.
- Name the thing plainly and fully: its full name and what it is.
- An image slot that finds nothing stops delivery (`app_look` says which). Name it better or take the slot out.

## What an app is made of

- **A screen**, an OpenUI program, `root = Reply([...])`, of catalogue pieces and free-form parts. A screen whose only
  piece is a `full` Sandbox *is* the app: it fills the app page edge to edge under the app's bar. Inside it, size to
  the viewport with `100vh` then `100dvh`, never `height: 100%`. A feed scrolls inside the part (`overflow-y: auto`,
  `scroll-snap-type: y mandatory` for one card per swipe).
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
- **The walls.** Scripts inline only; no `eval` or `new Function`; no storage, cookies, windows, frames, forms or
  navigation; no outside script or stylesheet.
- **Sound** only with WebAudio and only when `context.sound` is true; `medra.bell()` checks the ringer itself.

## Before you deliver

The tools stop delivery only for what is plainly broken: a fault of the reader or the walls, a script error, a page
that scrolls sideways, text too faint to read, an image slot with no picture, and a screen that is the generic
skeleton or a copy of another app. The rest is your judgement:

- The idea is there: its interaction works, it moves, it changes as you use it.
- What the person asked for shows on the screen they will open.
- It reads in light and dark, at 360 dp, with long Spanish words.
- Every word is in their language, with their decimal comma and their dates.
- The widget fits every size (references/widgets.md).

## Sectors and layouts

references/sectors.md says what the best apps of each sector do. references/layouts.md describes strong layouts by
kind of app (tracker, guide, learning, media, session, collection). Both are inspiration, never templates.
