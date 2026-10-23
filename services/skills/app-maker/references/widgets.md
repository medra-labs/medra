# Widgets

An app's widget is a small screen of the same app, for the phone's home screen and for Medra's own home. Both draw it
with the same templates, so it looks the same in both places.

## What you write

A widget is an OpenUI program like the app's screen, `root = Reply([...])`, with a few pieces. The phone does not
draw them as pieces: it reads what each one means and lays them out in the widget template of the app's sector, at the
size the person chose. So write meaning, not layout:

| Piece | What the widget takes from it |
| --- | --- |
| The first `Ring`, `Stat`, `Metric` or `Progress` | The key figure. A Ring gives a share from 0 to 1 (the glass's level, the habit's ring, the time gone), its `label` is the figure ("1.250 ml") and its `sub` says what it is ("de 2.000 ml"). A Stat gives `value` as the figure, `label` as what it is and `note` beneath. |
| A `Text` | The one line under the figure: "Faltan 750 ml", "Última: Press banca 60 kg × 8, hoy". |
| A `Stat` after the key | A second figure, as "label · value": "Racha · 4 días". |
| `Bars` or `Line` | The week: bars against the goal, a sparkline, or tiles coloured by `scores` (a mood's week). |
| `Checklist` | The next items that are not done. |
| A `Button` with an entry | One tap that logs (a cup of water, +1 to a habit), in the sizes that have room. |
| `Hero` | The icon of the figure (the weather's sky). |

Keep every text short and in the person's language. A label says what the figure is in two or three words.

## The templates, by sector

A smaller size keeps the main action before any second figure: a medium widget that has room for one more thing keeps the button, not the week.

Each sector has its own layout in three sizes: small (2 by 2 cells), medium (4 by 2) and large (4 by 4, and any widget as tall, so a narrow tall one shows its week too). The
template is picked from the app's template id; anything else, such as a live app, gets the plain one (a figure, its
label and the lines under it).

| Sector | Small | Medium | Large |
| --- | --- | --- | --- |
| Water (`hydration`) | A glass at today's level, the amount, what is left | Adds the streak and the +cup button | Adds the week's bars with the goal |
| Habit (`counter`) | The ring, today's state, the streak | Adds the week as tiles and +1 | Bigger ring, the week and +1 |
| Meditation | Minutes this week, today | Adds the streak and the week's bars | Taller bars |
| Mood | Today's face and its word | Adds the week as tiles in each day's colour | Bigger face, the week, the streak |
| Workout | The week's volume, days trained | Adds the last session and the week's bars | Taller bars |
| Tracker | The figure and what it is | Adds a sparkline of the week | Taller sparkline |
| Countdown | The days left, large, the date and a bar of the time gone | Adds the weeks and days in words | The same |
| Checklist | How many are left, the next item | The next items | More of them |
| Weather | The sky, the temperature, the place | Adds the chance of rain and the range | The same, larger |

## The rules every template keeps

- Everything starts at the left edge, like a standard widget. Nothing is centred.
- Nothing is clipped at any edge, and a text is never cut with "…": it takes the largest of Medra's sizes (28, 20, 16,
  14, 12) at which it fits, wraps to a second line where the template allows, and a shorter form takes its place
  ("14:05" for "Actualizado a las 14:05") before anything is cut. What still does not fit is left out whole, least
  important first. A number stays on the line of its unit ("2000 ml", "4 días"), and a figure never loses its unit.
- The padding matches the system's widget corner, so the content sits evenly inside the rounded shape.
- Light and dark, from Medra's tones. Colour only where it means something: one data hue for an amount, the
  better-or-worse scale against a goal or for a mood. Never violet: no agent is at work in a widget.
