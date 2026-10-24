# Apps

What the best apps of each kind do well, and what a Medra app made from that kind of template does. An app is designed
for what it is: an OpenUI screen whose main experience is often a free-form part of its own (`docs/SANDBOX.md`), with
catalogue pieces for the standard bits; its data is in its own store on the server, and Medra opens inside it with the app in context. The starters live in `services/apps/`
(the screens) and `services/apps/parts/` (the parts, each with a design brief); each says which kinds of app it is a
base for (`fits`), and `canvas` is the blank start for anything else. They are starting points the builder may change or
ignore. The table below is what the best apps do, not a structure to copy (the app-maker skill's `sectors.md` and
`layouts.md` say the same to the builder).

A part can also use what the phone does with its own models, once the person has turned each on: read the text in a
photo (`cap:ocr`), listen through the system's speech dialog (`cap:listen`), read a text aloud (`cap:speak`) and
translate on the device (`cap:translate`). It declares each among its tools, and the person allows it for that app the
first time (`docs/SANDBOX.md`, "The walls"). In the web demo every one of them answers that it is unavailable.

Sources are listed under the table. Some details come from store listings and reviews that may be out of date; where
a row says "unverified", it is from general knowledge of the app and was not checked against a source.

## Reference

| Feature | App | How it works there | What Medra does |
| --- | --- | --- | --- |
| A daily goal from the body | WaterMinder, Waterllama | The goal is worked out from the person's weight, and can be set by hand [1][3] | `hydration`: the goal is the one named, or weight × 33 ml plus an extra for activity, or 2,000 ml. The figures are template `numbers`. Weight is never asked for |
| One-tap cups of the person's own sizes | WaterMinder | Preset cups (8, 14, 17 oz) and custom cups with their own size, icon and colour [1][2] | Cups are a param ("250, 750"); the glass part draws each cup to its size and a tap logs it |
| A vessel that fills | Plant Nanny, Waterllama | A plant or a character grows as the person drinks [3][4] | A glass or a bottle that fills with live water, waves and bubbles, and turns the ok hue at the goal |
| Reminders through the day | WaterMinder, Waterllama | A schedule of reminders between two times, plus custom ones [2][3] | Every N hours between two times, on by default for water, one switch on the app page, the notification opens the app |
| The day's log with undo | WaterMinder (unverified) | Each drink is listed and can be removed | Today's entries as rows, and Undo takes the latest record out |
| History and streak | Waterllama, Plant Nanny | Streaks, a calendar of intake, monthly comparisons [3][4] | Streak and best, a week of bars with the goal line and a month grid |
| A breathing guide | Calm, Breathe, Oak | A circle grows on the in-breath and shrinks on the out-breath; Oak offers pranayama paces [6][7] | `meditation`: a full-screen part with a breathing circle at the person's pace (in, hold, out, rest in seconds) |
| A plain timer with a bell | Insight Timer | Session length, ambient sound, interval bells [6] | Length chips, start, pause, reset; a bell made with WebAudio at the end as the ringer allows, and the session is logged |
| Minutes and streaks | Oak, Headspace | Minutes meditated, sessions and run streaks [7] | Today, total and streak, a week of minutes and a month grid, the latest sessions |
| Words during a session | Headspace, Calm (guided) | A voice guides the session (unverified) | Phrases the agent writes for the person appear one by one during the session |
| Tap and hold to complete | Streaks | Hold the task's icon; the circle animates with a sound and a haptic [8] | `counter`: hold the ring to mark today; it fills while held, drains if let go early, and a check draws itself |
| Days of the week | Streaks | A habit is due on chosen days, or times a week [8][9] | `days` param (1 is Monday); days off neither add to a streak nor break it, and the month grid dims them |
| Streak and best streak | Habitify, Way of Life | The chain of done days is the motivation [11] | Streak, best and the share of due days done this month |
| Five moods in two taps | Daylio | A mood from five, then activities from a list [10] | `mood`: one drawn face shaped with a slider across five stops, then the person's own activities as tags, a note and Save |
| Colour for a feeling | How We Feel | Feelings placed on energy and pleasantness, each quadrant a colour [12] | The face takes its colour on the better-or-worse scale; the month grid is coloured by each day's mood |
| A month of moods and counts | Daylio | A monthly mood chart and Year in Pixels [10] | A month grid coloured by mood and bars of how often each mood came this month |
| Last time's figures | Hevy, Strong | The previous weight and reps show next to each set and can be reused with a tap [13] | `workout`: picking an exercise fills its last weight and reps, written under them |
| A rest timer | Strong, Hevy (unverified) | A countdown starts after a set | A rest ring after each set (param `rest`), a bell at the end, a skip |
| Volume over time | Strong, Hevy | Charts of progress and lifting history [14] | Volume by day for the week, sets today, days trained |
| Reading sessions | Bookly | A timer per reading session and the page reached [15] | Not a template yet; a `tracker` for pages, or an app's own screen |
| A simple expense log | (several) | Amounts with a category | Not a template yet; a `tracker`, or an app's own screen |
| A shared shopping list with tiles | Bring! | Items as icon tiles, tapped to add or remove (unverified) | `checklist`, a catalogue screen; no tiles yet |

## Sources

1. WaterMinder on the App Store: https://apps.apple.com/us/app/-/id653031147
2. MacStories, "Track Your Water Consumption with WaterMinder": https://www.macstories.net/page/741/?Gu=z4
3. Waterllama on Similarweb: https://similarweb.com/app/apple/1454778585
4. Plant Nanny on the App Store: https://apps.apple.com/ru/app/1424178757
5. SlashGear, "The best Apple Watch apps to install if you need to drink more water": https://www.slashgear.com/1457707/best-apple-watch-apps-drink-water/
6. Insight Timer, timer and bells: https://webflow.aurahealth.io/blog/discover-the-benefits-of-using-the-insight-timer-meditation-app
7. TidBITS, "Meditate for free with the Oak app": https://tidbits.com/2022/09/23/meditate-for-free-with-the-oak-app/
8. The Sweet Setup, "The best habit tracking app for iOS": https://thesweetsetup.com/apps/best-habit-tracking-app-ios/
9. Fueled, App of the Week: Streaks: https://fueled.com/blog/habit-forming-app-streaks/
10. MobileSyrup, Daylio: https://mobilesyrup.com/2019/03/31/daylio-app-of-the-week-ios-android/
11. Habitify blog: https://habitify.me/blog/free-habit-tracker-app
12. Yale's Mood Meter, the basis of How We Feel: https://www.rulerapproach.org/wp-content/uploads/2023/03/Mood-Meter-Tip-Sheet.pdf
13. Hevy help, previous workout values: https://help.hevyapp.com/hc/en-us/articles/36011896355479
14. Setgraph, "Hevy vs Strong": https://setgraph.app/ai-blog/hevy-vs-strong
15. Book Riot, "A review of Bookly": https://bookriot.com/bookly-review/
