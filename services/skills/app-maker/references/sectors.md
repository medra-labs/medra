# One guide per sector

What the best app of each kind does well, and what a Medra app of that kind should do. Drawn from `docs/APPS.md`,
which lists the sources. Each names its template, the figure its widget leads with, and what makes it the person's.

## Hydration (template `hydration`)

- **The best:** WaterMinder, Waterllama, Plant Nanny. A vessel that fills, one-tap cups of the person's own sizes,
  reminders through the day, the day's log with undo, a streak.
- **Medra:** a glass or a bottle (part `glass`) that fills with live water in `--data`, turning `--s4` at the goal.
  Cups as tiles drawn to their size; a tap pours with a tick. The goal is the one named, or weight x 33 ml plus
  activity, or 2,000 ml; never ask for a weight. Reminders every few hours between two times, on by default.
- **Theirs:** their cups ("250, 750"), their bottle, their unit, their hours.
- **Widget:** a glass at today's level, the amount and what is left ("Faltan 750 ml"); a +cup button where it fits;
  the week's bars against the goal in the larger sizes.

## Meditation (template `meditation`)

- **The best:** Calm, Breathe, Oak, Insight Timer, Headspace. A breathing circle at a chosen pace, a plain timer with
  a bell, minutes and streaks, words that guide a session.
- **Medra:** a part with the breathing circle (in, hold, out, rest in seconds) and the timer with length chips; a bell
  made with WebAudio at the end when the ringer allows; the session is logged. Phrases the person wants appear one by
  one during the session. A session can take the whole screen (`layout: "full"`).
- **Theirs:** their lengths, their pace, their phrases, the bell or none.
- **Widget:** minutes this week as the figure, the streak, the week's minutes as bars.

## Habit (template `counter`)

- **The best:** Streaks, Habitify, Way of Life. Hold to complete with a ring that fills and a check, due days of the
  week, a streak and the best streak, the share of due days done.
- **Medra:** hold the ring to mark today; it drains if let go early. Days off neither add to a streak nor break it.
  Streak, best, this month's rate, a month grid with the days off dimmed.
- **Theirs:** the days it is due, the times per day, its name in their words.
- **Widget:** the ring with today's state, the streak beside it, the week as small tiles; a +1 where it fits.

## Mood (template `mood`)

- **The best:** Daylio (five moods in two taps, activities, Year in Pixels), How We Feel (colour for a feeling).
- **Medra:** one drawn face shaped with a slider across five stops, coloured on the better-or-worse scale, then the
  person's activities as tags, a note and Save. A month grid coloured by each day's mood.
- **Theirs:** their faces' words, their activities.
- **Widget:** today's face (drawn, in its scale colour) and its word, and the week as tiles coloured by each day's mood;
  a day with no mood stays the empty tone.

## Workout (template `workout`)

- **The best:** Hevy, Strong. Last time's weight and reps next to each set, a rest timer, volume over time.
- **Medra:** a set logger part: pick the exercise and its last figures fill in; a rest ring with a bell after each
  set; volume by day for the week, sets today, days trained.
- **Theirs:** their exercises, their unit, their rest.
- **Widget:** the week's volume as the figure, the last session in one line, the week as bars, days trained.

## Reading or a feed (no template yet: `tracker` for pages, or a screen of its own)

- **The best:** Bookly for reading sessions and the page reached. A feed you swipe card by card, like Filo Scroll:
  one item fills the screen, a swipe brings the next, the line of progress follows the swipe.
- **Medra:** a full-screen part (`layout: "full"`, the screen's only piece) sized with `100vh`/`100dvh`, cards with
  `scroll-snap-align: start`; text sits on glass over a picture, never on a dark scrim. Its source is a declared host
  (`network:<host>`) or the app's own data. Pages read can be a tracker's entries.
- **Theirs:** their sources, their topics, the pace of a reading session.
- **Widget:** pages this week or the next item's title, with the week as a sparkline.

## Weather (template `weather`, live)

- **The best:** the sky is the screen; now, the next hours and the coming days; rain said plainly.
- **Medra:** the template reads Open-Meteo by itself every `app_weather_refresh_minutes`. The sky that follows the
  weather lives inside its part and never tints the screen. Rain from `app_weather_rain_percent` on is said as likely.
- **Theirs:** the place, and what they care about (rain, wind, the next hours).
- **Widget:** the sky's icon, the temperature now, the place, and the chance of rain.

## Tracker (template `tracker`)

- **The best:** a figure you log in a second, its trend, a goal when there is one.
- **Medra:** add a figure, see the latest, the average and the week; a ring against a goal only when one was named.
  The sum of the day or the last value, as the person tracks it.
- **Theirs:** what is tracked, its unit, a goal only if said.
- **Widget:** the figure and a sparkline of the week, with how many days were logged.

## Checklist (template `checklist`)

- **The best:** Bring! for a shopping list (items as tiles), any to-do list: tick in one tap, what is done stays
  struck through.
- **Medra:** a Checklist piece; done items are struck through, never removed, so the person sees what there was.
- **Theirs:** the first items, from what they said.
- **Widget:** how many are left and the next items that are not done.

## Countdown (template `countdown`)

- **The best:** the days left as the one big figure, the date beside it, nothing else.
- **Medra:** days left, the date, weeks and days in words, a ring of the time gone since it was made.
- **Theirs:** the date and the name of the event.
- **Widget:** the days left, large, the date, and a bar of the time gone.

## Anything else (template `live`)

When no sector fits and the figure is read from somewhere (a price, the news, the next exams), `live` takes the
person's words as its instruction and an agent writes the screen and the widget on each refresh. The widget leads
with one Stat: the figure that matters, its label and a short note.
