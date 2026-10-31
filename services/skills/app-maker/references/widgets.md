# Widgets

An app's widget is a small screen of the same app. On Medra's home it is drawn live, by the same engine as the app's
screen, so it can hold anything a screen holds: catalogue pieces, free-form parts, pictures, type of its own and taps.
Write it as freely as a screen; the only limits are its size and that it has to show something.

## What you write

A widget is an OpenUI program like the screen, `root = Reply([...])`, written with app_write `target: "widget"`. It
uses the same pieces and the same parts: `{{part.<name>}}` in the widget stands for the part of that name, written with
app_write `target: "part"` like a screen's part. A widget that is one `full` Sandbox fills the widget edge to edge; any
other widget sits inside the home's padding, its pieces stacked as on a screen.

A tap on the widget that lands on nothing it reacts to (no button, link or field) opens the app. A button logs, a part
calls `medra.add` and the figures change in place, as in the app.

## Start from a base template

Four starting points in `references/widgets/`. Read the one that fits, copy it into a part, change anything (the look,
the layout, what it shows) and give the widget this program:

```
root = Reply([widget])
widget = Sandbox({{part.widget}}, {{app.name}}, null, "full")
```

| Template | Made for | What it is |
| --- | --- | --- |
| `references/widgets/strip.html` | one row, 4 by 1 and 2 by 1 | One figure and one line beside it. It makes sense alone: one line or one figure, never a shrunken poster. |
| `references/widgets/small.html` | small, 2 by 2 | The figure: the app's name, one figure large, one line under it. For a tracker, a habit, a countdown. |
| `references/widgets/medium.html` | medium, 4 by 2 | A picture and words: the picture on the left, a title and a line beside it. For a guide, a book, a place. |
| `references/widgets/large.html` | large, 4 by 4 | A poster: a picture edge to edge, words on a shade at its foot. For a character and a quote, a photo of the day. |

Each one reads the app's context in its `show(c)` function: write what the app shows there. A picture is found by
what it shows (`data-find`, as in a screen's part).

## Every size

The person can put the widget at any size and resize it freely on the home, cell by cell (3 by 2 and 2 by 3 too), so one
widget has to read well at all of them. It is checked at the sizes Medra's home offers: {widget_sizes}, in light and
dark. Lay it out with media queries on the part's own width and height, as the templates do, at their breakpoints: up to
{widget_narrow}px wide it is narrow (two cells across), up to {widget_short}px tall it is one row, from {widget_tall}px
tall it is tall. A size in between takes the layout of the nearest of those, so it never breaks.

Each widget has a background or none, and the person picks it per widget. A part that draws both looks reads which one
this widget is from a screen variable: the widget's program says `$style = "..."` with the `widget_style` placeholder (the
name in curly braces) as its value, the server writes `sky` (with a background) or `bare` (none) there for each widget,
and the part reads `vars.style` from its context, as the weather's widget does (apps/parts/weather-widget.html): over the wallpaper with a halo, or its own sky behind.

- One row (4 by 1, 2 by 1) is its own layout, not the big one shrunk: one line, one figure, or a small picture and a
  name. A quote, a poster's shade or a list does not belong there.
- A narrow widget drops its line and keeps its figure; a short one keeps the name of what the picture shows and drops
  the quote.
- Nothing is cut and nothing reaches past the widget's edge. A text never ends in "…": a smaller size takes it, a
  shorter form takes its place, or it is left out whole at the sizes where it does not fit.
- It shows something beyond a label: a figure, words or a picture. The app's name alone is not a widget.
- A figure (a `Stat`'s or `Metric`'s value, a `Ring`'s label) is a number with its unit ("2000 ml", "4 días"). Words go
  in a `Text` or a part, never in a figure: a quote in a Stat draws nothing.
- Keep every text in the person's language. Colour only where it means something, from Medra's tones; never violet.

## What the person asked for each size

The person may say what the widget shows at a size: "en pequeño solo la frase", "en una fila, solo los días que
quedan", "grande con la foto". That is their widget: do it at that size, with the media query of that size, and keep
the other sizes as the template has them unless they said otherwise. It comes in the request, word for word; when the
request says nothing about sizes, the template's choices stand.

`app_check` refuses a widget that shows nothing or puts a sentence in a figure, and `app_look` draws it at every size,
in light and dark, and refuses one whose text reaches past its edge or is cut, or that shows nothing beyond a label.

## On other launchers

The phone's own launcher cannot run a program, so there the widget is a snapshot: the first `Ring`, `Stat`, `Metric` or
`Progress` is its figure, a `Text` the line under it, a `Button` that logs its button. A widget without them shows the
app's summary line there. Medra's own home is where the widget is drawn as written.
