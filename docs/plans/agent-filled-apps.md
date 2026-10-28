# Plan: apps that agents fill on a routine

From the decision of 2026-10-28, "The morning summary is not a feature of its own: it is a routine that fills a live
app". The morning summary today is code written for one case. The general way already has its two halves: a routine
(an agent woken at a time or on an event) and a live app (a screen and a widget an agent writes). This plan joins them,
so "Tu día" in the morning, a summary in the evening, one before training or one for the week are each a routine and an
app, asked for in words or offered by an agent. Two later decisions of the same day widen it: "Nothing on the home is
fixed: every piece is a widget" and "A widget does not need an app, and an app does not need a widget". So "Tu día" is
one widget among Medra's default ones, and the greeting, the Ask bar, your agents and recent conversations become widgets
written the same way. Sizes use measured history: server-only batches 20-60 min of agent
time, phone batches with an emulator walk 1-3 h, one Gradle build at a time.

## What exists today

| Piece | Where | What it does | In this plan |
|---|---|---|---|
| Routines | `wake/routines.py`, `wake/triggers.py`, `wake/waker.py` | An agent's routine: a prompt and/or fixed steps, started by any trigger in `TRIGGERS` (a time, a computed moment such as the alarm or sunrise, a calendar event, a place, the phone, a notification, Home Assistant, a server event), with `only_if`, quiet hours, a daily cap, catch-up and a wake log | Kept. The routine is what runs |
| The gate | `wake/gate.py` | One function decides every wake and notice and logs it with its outcome | Kept. `Kind.MORNING` goes; a fill is a routine wake |
| Live apps | `apps/live.py`, `AppBook.snapshot` | A `live` app's agent rewrites its screen and widget on open or on `app_live_schedule`, keeping the last good result and `failed_at` | The refresh rules, the last-good-result rule and the `updated_text` line are reused. Rewriting the whole screen on every run is not |
| An app's store | `apps/store.py`, `tools/app_data.py` | Typed records per app, read and written only through `AppBook`; agents use `app_data` under the app's grants | Reused: what a routine writes goes here |
| App maker | `maker/` | Planner and builder; free HTML screens and widgets from base templates, checked by `app_check` and `app_look` | Reused once per app, to build the screen that draws the filled data |
| Widgets on the home | phone, `widget_written` | A free widget drawn live from the app's own program | Reused; "Tu día" is a widget like any other |
| `notify` | `notify/book.py`, `notify/sources.py` | One tool, one rule, one list of sources with "Silenciar esto" | Reused; the routine sends it, so it lists under Rutinas |
| "Mientras no estabas" | `wake/away.py` | Every kind of background work, one order | Reused for a fill that failed |
| Change proposals | `adapt/rule.decide_change` | Apply, propose or refuse every change by who asks and the grant | Reused for editing what an app contains by talking |
| Morning summary | `morning.py`, `/morning`, `Kind.MORNING`, `prompts.morning`, `morning.*` settings, its offer | One scheduler, one fixed list of facts, one screen kept as today's day card | Goes |
| Day card | `proactive.py` (`prepare_day_card`, `/proactive/*`), `DayCard*.kt`, `MorningTray.kt`, `DayCardSettings` | A screen per date made when the home asks; with the summary on, it is the summary | Goes. `quiet_turn` and `read_only` stay, since live apps use them |

## How others do it

Read on 2026-10-28. Where a claim comes only from a secondary source it says so.

- **ChatGPT.** Pulse ran research once a night from chats and memory and showed cards in the morning; cards went away
  unless saved, and the person steered it with a "curate" control and a thumb per card
  ([fonearena](https://www.fonearena.com/blog/465459/openai-chatgpt-pulse-features.html), secondary). OpenAI retired
  it in June 2026 and moved daily updates into scheduled tasks, saying proactive features work best when they are
  "personalised, action-oriented, and steerable by the user"
  ([digit.in](https://www.digit.in/news/general/openai-is-retiring-chatgpt-pulse-and-replacing-it-with-scheduled-tasks-here-is-why.html),
  [AlternativeTo](https://alternativeto.net/news/2026/6/chatgpt-launches-new-scheduled-tasks-and-prepares-to-sunset-pulse/)).
  Scheduled tasks take an exact time or a window (morning, afternoon, evening), live on one Scheduled page with pause,
  edit and delete, are capped at 3 to 15 active by plan, run at most once an hour and can pause themselves when unused
  ([OpenAI help](https://help.openai.com/en/articles/10291617-scheduled-tasks-in-chatgpt), read from search snippets).
- **Gemini.** Scheduled actions: up to 10 active, edited either by asking Gemini in the action's chat or in a form on
  the Scheduled page, a notification on mobile per run, content prepared up to an hour before delivery (several hours
  without a paid plan) so fast data "may not be current", and auto-off when unused
  ([Google help](https://support.google.com/gemini/answer/16316416)). Google Labs' CC sends a "Your Day Ahead" email
  from Gmail, Calendar and Drive, edited by replying to it
  ([Thurrott](https://www.thurrott.com/a-i/330816/google-labs-announces-cc-a-new-ai-experiment-for-email)).
- **Perplexity Tasks.** A scheduled prompt run as a search or a research, delivered in the app, by email or text, with
  an end date per task ([TestingCatalog](https://testingcatalog.com/perplexity-adds-scheduled-tasks-feature-for-pro-and-enterprise-users),
  [guideflow](https://www.guideflow.com/tutorial/how-to-set-an-expiration-date-for-a-scheduled-task-in-perplexity)).
  Its limits are not published.
- **Apple WidgetKit.** A widget hands the system a timeline of entries and a policy (`.atEnd`, `.after(date)`,
  `.never` until the app calls `reloadTimelines`). A widget people look at often gets 40 to 70 reloads a day, one on a
  page nobody visits gets fewer, and reloads while the app is in front or after a tap on the widget are free. Relative
  date text ("hace 2 h") updates with no reload
  ([Apple](https://developer.apple.com/documentation/widgetkit/keeping-a-widget-up-to-date)). Apple paused its AI
  news summaries in January 2025 after false alerts and brought them back labelled as summaries
  ([TechCrunch](https://techcrunch.com/2025/01/16/apple-pauses-ai-notification-summaries-for-news-after-generating-false-alerts),
  [MacRumors](https://www.macrumors.com/2025/07/22/ios-26-beta-4-notification-summaries/)).
- **Android.** `updatePeriodMillis` has a 30-minute floor; anything the person chooses goes through WorkManager, and
  Glance redraws with `update` or `updateAll` when the data changes
  ([Android](https://developer.android.com/develop/ui/views/appwidgets/advanced),
  [Glance](https://developer.android.com/develop/ui/compose/glance/glance-app-widget)). At a Glance has no public API
  for other apps.
- **Notion Custom Agents.** A schedule and Notion or Slack events as triggers, edited in a Settings tab with version
  history, an Activity tab with every run's trigger, steps and errors, paid in credits that pause the costly models
  when they run out ([Notion](https://www.notion.com/help/custom-agents)).
- **Raycast AI Automations.** Once, hourly or daily; each run opens a new chat or adds to one so the model sees what it
  wrote before; missed runs collapse into one at the next launch; at most 20 per device
  ([Raycast](https://manual.raycast.com/ai/automations)).
- **Claude Cowork and Zapier.** Cowork's scheduled tasks are a session per run on a Scheduled page with run-now
  ([Anthropic](https://support.claude.com/en/articles/13854387-schedule-recurring-tasks-in-claude-cowork.md)); Zapier
  counts each scheduled trigger against a monthly allowance and stops triggering at the cap
  ([Zapier](https://help.zapier.com/hc/en-us/articles/26559132765325)).
- **Home Assistant.** Dashboards show what automations write into entities; a state over 255 characters becomes
  "unavailable", so long text goes in attributes, and a card shows relative time from a timestamp
  ([Markdown card](https://www.home-assistant.io/dashboards/markdown/),
  [forum](https://community.home-assistant.io/t/input-text-cant-handle-over-255-characters/69309)).
- **Open source.** Open WebUI's scheduled tasks are a chat per run, made by talking or on a page, with a ping when a
  run ends or fails ([Open WebUI](https://docs.openwebui.com/ecosystem/computer/automate/scheduled-tasks)).
  LangSmith's cron jobs warn that unused ones keep costing model calls
  ([LangChain](https://docs.langchain.com/langsmith/cron-jobs)). Letta has no scheduler of its own
  ([Letta](https://docs.letta.com/documentation/stateful-agents/scheduling)).

What this plan takes from them: a cap on how many filled apps run at once (products put it between 3 and 20), pausing
one nobody opens, editing both by talking and from the routine's card, one place that lists them with their next run
(the agent's routines in Agents & apps already do), and an age shown in relative words. No product publishes how many
such surfaces people keep. The one signal is OpenAI replacing a daily feed it wrote by itself with briefings the person
sets up and steers, which matches Medra's rule that this is something the person adds.

## The mechanism

### The link between a routine and an app

A routine gets one new field, `fills`: the id of an app it writes into. An app gets nothing new to declare: the apps a
routine fills are read from the routines, so there is one source for the link and it cannot disagree with itself. One
app can be filled by several routines ("Tu día" by a morning one and an evening one), and one routine fills at most one
app; a routine that should feed two apps is two routines. Deleting the app pauses the routines that filled it and says
so on their cards; deleting the routine leaves the app with its last content, marked as no longer filled.

### What the routine writes

Data into the app's store, while the screen stays as the maker built it. Two ways were possible:

- **Rewrite the screen each run**, as a `live` app does today. Every run pays for a whole screen and its repairs, the
  look drifts from one morning to the next, and the widget check runs every time.
- **Write data that a fixed screen draws.** The app maker builds the screen once, from a base template made for filled
  apps, and each run writes only what changed.

The second is the plan, because it is cheaper per run, keeps the look the person chose, and makes "what it contains"
something that can be read, compared and edited. A fill is one record, kept beside the app (`apps_dir/fills/<app>.json`,
read and written only through `AppBook`, like the store). It is not a row of the typed store, since its sections nest:

- `sections`: a list, each with a `key` the routine owns (`weather`, `calendar`, `water`), a title, and a body in one of
  a few kinds the template draws: a figure with its unit, a line, a short list, a picture, a link that opens an app or a
  conversation. The kinds are the template's (`sections` in `apps/filled.json`, each with the fields its body takes), so
  adding a kind means changing the template and no server code.
- `line`: the one sentence for the notification and the narrow widget.
- `for`: the period it is about (`2026-10-28 morning`, `week 44`), and `valid_until`, when it stops being current.
- `routine`, `made_at`, and the tools it read, for the wake log.

When two routines fill the same app, each owns the sections it writes; the screen draws the newest content per key and
groups by `for`. The routine writes through a new action of `app_data`, `fill`, so the grant, the app's reach rule and
the store's lock stay the ones every write already goes through. A person who wants a free-form screen still has it:
the maker can draw the same records any way the app asks for.

The current `live` view (an instruction and an interval, rewritten on open) becomes the same thing later: an app filled
by a routine whose trigger is "on open, when older than N". That is a later batch and is listed so the two do not grow
apart.

### When it is filled

- **At a time or on an event.** Whatever the routine's triggers say, with no new trigger kind: a time, the alarm clock
  or sunrise (`moment`), the first event of the calendar, arriving at the gym (`place`), a server event.
- **On open.** A new routine option, `on_open`: when the app is opened and its newest fill is older than
  `on_open_after_minutes`, the routine is woken, by the gate, with the reason `opened`. Off by default for a morning
  routine (its content is about the morning), on for something like "precio del oro".
- **By hand.** Pulling down on the app's screen wakes the routine now, like "Despertar ahora" on its card, limited by
  `fill.manual_min_seconds`.

A wake outside the routine's own window does not make content for that window. This is the fix for the greeting at
night (see Migration).

### Staleness

Each fill says until when it is current. The default `valid_until` is the routine's next slot, and a routine can say a
period instead (the morning until 14:00, the week until Sunday night). On the screen and the widget:

- Current: drawn as written, with the quiet "Actualizado a las 07:30" line live apps already have.
- Past `valid_until`: drawn dimmed, with when it was made in words ("De esta mañana", "De ayer"), and nothing in it that
  reads as now.
- Past `fill.stale_hide_hours`: the widget shows the app's waiting line instead ("Tu día se escribe a las 07:30"), from
  the routine's next slot.

### When a run fails

The last good fill stays, with `failed_at` and the cause, as `AppBook.snapshot` already does for live apps. The screen
says it in one quiet line ("No se pudo actualizar a las 07:30") with "Reintentar". The failed wake shows in "Mientras no
estabas" as any routine's does, and a read that failed (the weather service, the calendar) is told once, the way the
2026-10-25 decision on unknown data says for every routine. No notification for a failure unless the routine is set to
send one. A retry waits `app_live_retry_seconds`, the setting live apps already use.

### The notification

The routine sends it, under its agent's `notify` grant, the person's mute, quiet hours and the daily cap, with the
fill's `line` and a tap that opens the app. Its source is the routine, so it lists under Rutinas in Notificaciones and
"Silenciar esto" holds that routine's notifications while the app keeps being filled. A routine option,
`notify: always | changed | never`, says whether it goes out on every fill or only when a section the person marked as
important changed, or the first fill of its period when none are marked (the default is `changed`, from
`fill.notify_default`; see the choices below).

### Editing what it contains by talking

"Ponme también el calendario en Tu día" reaches the general agent, which finds the app, then the routines that fill it,
and changes the one that matters: its prompt gains the calendar and its reads gain the calendar connector. That change
goes through `decide_change` like any other, so it is applied or proposed by the grant the person set, and shows as a
change card with the lines out and in. Since the screen draws any section of the template's kinds, a new section needs
no build. Only a new way of drawing ("ponlo como una línea del tiempo") goes to the maker through `change_app`. "Quita
el tiempo" is the same path in reverse. "Hazme uno para la noche" adds a routine that fills the same app or makes a new
one (choice 1 below: it fills the same "Tu día").

What the routine reads before it runs moves from `morning.py`'s fixed facts to a general list on the routine, `reads`:
named context sources, each a function in one table (`weather_here`, `apps_today`, `away_block`, `calendar_today`,
`sleep_last_night`), with a test over the whole table. Any routine can list any of them; the morning's are only its
default list.

### Cost limits

All in typed config with a default, under `fill`:

| Setting | Default | What it limits |
|---|---|---|
| `fill.max_per_app_per_day` | 6 | Fills of one app a day, from every routine, open and hand together |
| `fill.on_open_after_minutes` | 60 | How old a fill must be before opening wakes the routine |
| `fill.manual_min_seconds` | 120 | Time between two refreshes by hand |
| `fill.max_rounds`, `fill.timeout_seconds` | 6, 90 | One run's model rounds and time |
| `fill.stale_hide_hours` | 18 | When a stale widget gives way to the waiting line |
| `fill.max_apps` | 8 | Filled apps a person can have at once; past it, Medra asks which to stop |
| `fill.pause_unopened_days` | 14 | Days with no open of the app or its widget on screen before its routines pause, with a line on the app saying why |

The agent's own `wake_max_per_day` and the gate still apply on top. The model is the routine's role in "Models per
role", so the person can give fills a cheaper model.

## Every piece of the home is a widget

The home has one kind of piece: a widget, written in free HTML from the base templates and drawn live through the same
path as an app's widget. Medra's own blocks (greeting, Ask bar, day card, your agents, recent conversations) stop being
drawn by hand. Medra ships them as default widgets, and the person changes any of them by talking ("que el saludo diga
qué toca entrenar hoy", "quítalo"); an agent may change one too, under its grants for that widget's app, by hand or from a
routine, through the same `change_app` and `app_data` paths an app already has.

- **Greeting.** A text widget with no background (`background: false`): plain words over the wallpaper. Its part writes
  the greeting from the phone's clock with words the template gives, so it changes with the hour without a call.
- **Ask bar.** A widget whose part is a field; a tap opens the chat over the screen with what was typed.
- **Tu día.** The filled app's widget (below), placed on a new home and removable like any other.
- **Your agents** and **recent conversations.** Widgets whose data the server gives through the one context every part
  reads (`data.summary`): the agents with their state, the latest conversations with their titles. A tap on an item opens
  it.

These definitions live on the server (`home.widgets`, in order and size), so the phone draws a new home from one list
and has no block of its own left. The data a default widget reads comes from a table of sources (`apps/pieces.py`:
`greeting`, `agents`, `recent`, `ask`, `none`), one function each, with a test over the whole table.

## Widgets without apps, and apps with several widgets

A widget is its HTML, its data and who writes it; an app is behind it only when there is one. Inside, a standalone
widget is an app with no full screen that does not show in the list of apps (`standalone: true`), so the maker, the
size checks, versions and the drawing stay one. An app has zero, one or several widgets (`widgets`, each with an id, a
name, its program, its size, `background` and `tap`). The app's first widget keeps today's fields (`widget`,
`widget_screen`), so nothing written before changes; the rest are listed after it.

What a tap does is the widget's `tap`: `app` (open the app; the default when there is one), `nothing`, `chat` (the chat
over the screen, to change the widget by talking), or `said` with the person's own words for it. One function,
`tap_of`, decides it for every kind of widget, with a test over the table.

## Migration

### Jose's morning summary to "Tu día"

One server step, run at start and kept as a migration in `apps/migrate_morning.py`, does it when `morning.on` is true,
recording each step as it goes so a cut start goes on and a second start does nothing:

1. Makes an app "Tu día" from the filled-app base template, in the person's language, with its widget on.
2. Makes a routine on `morning.agent` (Medra) that fills it: the time from `morning/choice.json`, the notification from
   its `notify` (on is `always`, as he has it now; off is `never`), the prompt from `prompts.morning` (or the person's edited one), `reads` with the facts the summary had
   (weather here, apps today, the away block, the calendar and last night's sleep when those are on), `valid_until`
   at `morning.until` (14:00), the end of the summary's window that also fixes the greeting at night.
3. Moves every morning card kept in the day card folder into the app's fills as dated fills, so the history stays.
4. Records "Tu día" as the home's day widget (`home_defaults.json`), so the phone puts it where the day card block was,
   at the block's size, and the default widgets do not make a second one.
5. Turns `morning.on` off and records what it made, so a second start does nothing.

Nothing is lost: the time, the notification, the prompt, the facts and the past cards each have a place. The offer
"Resumen de la mañana" becomes a routine idea in `services/routines/` ("Tu día por la mañana") that makes the same app
and routine.

### The greeting at night

`server.py`'s `prepare` makes the summary whenever the home asks after its time and none was made that day
(`morning.make({"kind": "asked"})`), at any hour, and a refresh by hand does the same. So a server that was down in the
morning, or a summary turned on in the evening, writes a morning summary at night, and the home then keeps it as
today's card until midnight. In the new way a fill belongs to its period: opening the app after `valid_until` shows the
morning's content as past, a morning routine is not woken by opening the app, and a wake by hand at night asks first
whether to write the morning's or wait for the next one. A test covers every hour of the day against the period.

### What goes

Once the migration has run on Jose's server and the walk passed: `morning.py`, `/morning`, `/debug/morning`,
`Kind.MORNING` and its rules, the morning row of `schedule.py`'s table, `prompts.morning*`, `settings.Morning` (read
once by the migration, then dropped from old settings), the morning offer, `prepare_day_card`, `/proactive/*`,
`prompts.proactive_day`, and on the phone `DayCard.kt`, `DayCardViewModel.kt`, `MorningTray.kt`, `MorningClient.kt`,
`DayCardClient.kt`, `DayCardSettings`, the morning group in Notificaciones and the day widget, with their tests.

## Choices made for the open questions

Each is recorded in "Open" in docs/DECISIONS.md as the assistant's choice, for Jose to keep or change.

1. **One app, by time slot.** Morning and evening fill the same "Tu día"; its content is the newest fill per section,
   grouped by the period it is about, so the screen changes with the hour. "Hazme uno para la noche" adds a routine that
   fills "Tu día"; a separate app is made only when the person asks for one.
2. **Past its time, dimmed.** After `valid_until` the widget keeps the content dimmed with "De esta mañana"; after
   `fill.stale_hide_hours` it gives way to the waiting line.
3. **Notify only when there is something new.** The default `notify` of a filled routine is `changed`
   (`fill.notify_default`, a setting): a fill whose sections the person marked important changed, or the first fill of
   its period when none are marked.
4. **No separate day card.** A new home starts with "Tu día" placed and removable, with a morning routine that fills it
   (`home.day`). The day card and its sheet go with the morning summary.

## Batches

Server batches first, then phone batches, so the phone is built against endpoints that exist.

### S1. The link and the fill (server, 40-60 min)
- `Routine.fills`, `reads`, `fill` options; the filled-app template; `app_data` action `fill`; the fill record and its
  file; deleting the app pauses the routines that filled it.
- Tests: a fill written and read back through `AppBook`; two routines owning their sections; a write refused without the
  grant or outside a filling routine's turn; deleting the app pauses its routines.

### S2. Refresh, staleness, failure, notification and limits (server, 40-60 min)
- `on_open`, refresh by hand, the `fill.*` settings with Spanish words, the states in `GET /apps/{id}`, the failure
  beside the last good fill, `notify` modes, `reads` with its table of sources, the window rule (the greeting at night).
- Tests: tables over every trigger kind, every state, every hour against a period, every notify mode; caps reached.

### S3. Editing by talking (server, 30-50 min)
- The general agent's guidance and one helper that finds the routines filling an app; changes go through
  `decide_change` as a routine change.
- Tests: "ponme también el calendario", "quita el tiempo", and a change refused without the grant.

### S4. Widgets without apps, several widgets, and the default home (server, 40-60 min)
- `standalone` and `widgets` on an app, `tap_of`, `GET /widgets`, the widget endpoints, the source table and the default
  widgets made once at start.
- Tests: tables over every tap and every source; a standalone widget hidden from the list and reachable by the maker; a
  second widget added, changed and removed with its read-back.

### S5. Migration (server, 40-60 min)
- The migration above, idempotent, run on a copy of real-shaped data; the morning summary and day card endpoints kept
  working but unused once the phone stops calling them.

### S6. Ideas for other filled apps (server, 20-40 min)
- Routine ideas for the evening, before training and the week, each making a routine and filling "Tu día" or a new app.

### P1. The widget path on the phone (phone, 2-3 h)
- The home draws every piece from `GET /widgets`: no `Block` left, `background` and `tap` honoured, the default home
  from `home.widgets`.
- Emulator walk at Jose's density, locale and dark; zoomed screenshots.

### P2. The filled app on the phone (phone, 2-3 h)
- The base template's screen and widget in the four states, pull to refresh, the waiting line, the failure line.

### P3. Removing the morning summary and the day card (phone and server, 1.5-2.5 h)
- The files listed under "What goes", Notificaciones without its group; then the server pieces.
- Emulator walk of a migrated home; the full suite.

Order: S1 → S2 → S3 → S4 → S5 → S6, then P1 → P2 → P3. The `live` view folding into this is after P3, with its own
plan.
