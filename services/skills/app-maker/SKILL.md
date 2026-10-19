---
name: app-maker
description: Making apps and widgets for the person (water, a habit, meditation, mood, the gym, reading, a feed, weather, a figure, a list, a date). Read it before app_make with a screen of its own, app_update with a screen, or any widget work.
---

# Making apps and widgets

This is how a Medra app is made, by an agent on the person's server or by an agent building templates in the
repository. The same guide serves both. The templates are starting points: change them freely when the person asks for
something they do not do. They are scaffolding, not moulds.

## The bar

An app is as good as the best app of its sector, made for this one person. Before you write anything, know what the
best water app, the best habit app or the best reader does (references/sectors.md has one short guide per sector) and
take what the person said into the app: their cups, their days, their lifts, the phrases they want. A generic app is
a failure even if it works.

## What an app is

- **A screen of catalogue pieces** (an OpenUI program, `root = Reply([...])`): Stat, Ring, Bars, Line, Calendar,
  Row, Tags, Checklist, Form, Button and the rest. They bring Medra's look and motion for free, so figures, lists,
  charts and forms are always native pieces.
- **Free-form parts where the catalogue falls short**: a `Sandbox` piece with crafted HTML, CSS and JS for a glass
  that fills, a breathing circle, a face shaped with a finger, a set logger, a sky that follows the weather, a feed you
  swipe through. One part per idea; the rest of the screen stays native.
- **Its data**, kept by the backend in the shape the template gives. The screen reads it through placeholders
  (`{{data.x}}`), a part through `window.medra`.
- **Its widget**, a small screen of the same app for the home (references/widgets.md).

Start from a template: `app_starter` gives its screen, its parts with their design briefs and the names of its
figures. Keep the placeholders you use, change what the request needs, and pass the whole program as `screen`.

## Medra's design rules, for apps and widgets

- **Grey is the default.** A colour is there because it means something, and the screen says what. Five kinds only:
  outcome (ok, warning, danger), accent (what you act on), agent (the violet, only where an agent is or changed
  something, never decoration), place (local or remote) and data.
- **Data colours.** An amount is one hue in steps (`--data`, the water, the minutes). A measure against a goal is the
  better-or-worse scale (`--s1` coral to `--s4` sage), never a rainbow, never pure red or lime. Up to four categories
  get a hue each, always in the same order with a legend; more stay grey. No badge or dot that repeats what the colour
  already says.
- **Visual first.** A number gets a shape: a bar or a ring with its scale and its goal marked. A choice shows what it
  is. A real thing gets a real picture; a letter or an emoji never stands for a thing.
- **Depth from tones, not shadows.** Fields are trays, a tone off their surroundings. Chosen is a tone, not an outline
  or a glow. Pure black is never a colour; text is ink, a solid fill is the fill tone, and the strongest tone goes to
  one thing per view.
- **Type.** Five sizes (28, 20, 16, 14, 12), three weights (400 to read, 500 to act, 600 to announce), sentence case.
  One thing leads on each screen.
- **Motion.** One curve, `cubic-bezier(0.32, 0.72, 0, 1)` (`--ease`); open about 0.5 s, close about 0.3 s; no bounce;
  motion explains what happened. Text never scales. With less motion asked for, nothing drifts or travels.
- **Atmosphere stays in its piece.** Rain or night lives inside the part that shows it and never tints the screen.
- **Loading** is a line of status with a shimmer, never grey boxes.

## Pieces and parts together

- Figures, lists, charts, forms and buttons are pieces. A part is for what no piece can draw.
- A part says what it is in `title`, for people who cannot see it.
- `layout: "box"` sits in the screen with a height in dp. `layout: "full"` takes the whole screen. `layout:
  "background"` sits behind the other pieces.
- **A full screen.** A screen whose only piece is a `full` Sandbox *is* the app: it fills the app page edge to edge,
  under the app's bar, with no padding or scroll of the page around it. Use it for a feed you swipe, a breathing guide,
  a reader, a game. Inside it, size to the viewport with `100vh` and `100dvh` (`height: 100dvh` after `height: 100vh`
  as the fallback), never `height: 100%`, which collapses to nothing because the page has no height of its own. A feed
  scrolls inside the part (`overflow-y: auto`, `scroll-snap-type: y mandatory` for one card per swipe); the part keeps
  the drags that start on it.
- Native pieces and a part share state through the screen's `$variables`: `medra.get(name)` and `medra.set(name,
  value)`, so a native ring follows the part and a native chip changes it.

## The bridge and the grants

A part gets Medra's stylesheet (the tones as CSS variables, `data-theme` and `data-motion` on `<html>`) and
`window.medra`, its only way out. The full list is in references/bridge.md. In short:

- `await medra.ready` gives `{ app, params, data: { summary, entries }, words, vars, theme, reducedMotion, sound,
  locale, lang }`; `medra.on("change", cb)` follows new data, variables and theme.
- `medra.add(values)`, `medra.undo()`, `medra.setParams(params)` and `medra.setReminder(...)` write the app's own data
  through `app_data`, which is granted to the app's own parts.
- `medra.tools.call(name, args)` reaches the same tool registry agents use. Any tool beyond the app's own data asks
  the person first, and the answer is kept per app.
- **Network per host.** A part reaches only the https hosts it declares as `network:<host>`, in the Sandbox's `tools`
  and in the `tools` of `app_make` or `app_update`. The phone asks the person the first time for each host and keeps
  the answer; the page's policy lists the same hosts. `medra.fetch(url)` goes through the server, for a source that
  needs the server's key (never seen by the part) or does not let a page read it. Nothing else reaches out.
- **The walls.** Scripts inline only; no `eval` or `new Function`; no storage, cookies, windows, frames, forms or
  navigation; no outside script or stylesheet. The backend refuses a part that breaks one, or is longer than the
  limit, and tells you why, so you correct it.
- **Sound** only with WebAudio and only when `context.sound` is true; `medra.bell()` checks the ringer itself.

## Before you deliver

Check each of these. `app_make` and `app_update` run the reader and the part checks and send back the faults; fix
every one and call again.

1. **The screen passes the reader.** No fault left: every piece is in the catalogue, every placeholder has a value,
   every part passes the walls.
2. **The change shows.** What the person asked for is on the screen they will open: the phrase appears, the goal
   reads 10, the new chart is there. A change that is saved but not seen is not done.
3. **Light and dark.** Use the CSS variables, never fixed colours for ink or surfaces, so the part reads in both.
4. **360 dp wide.** Nothing clipped or overflowing at 360 dp, with long words in Spanish. Text wraps or is sized to
   fit; it is not cut with an ellipsis where the figure matters.
5. **In the person's language.** Every word in their language (Spanish for Jose), with their decimal comma and their
   dates. The words of a template come in its locales.
6. **Less motion.** With `data-motion="reduced"` the part still works and nothing drifts.
7. **The widget**, when the app has one, fits every size (references/widgets.md).

## Sectors

One short guide per sector is in references/sectors.md: hydration, meditation, habit, mood, workout, reading or a feed,
weather, tracker, checklist and countdown. Read the one that fits before you write.
