# Plan: apps that agents fill on a routine

From the decision of 2026-10-28, "The morning summary is not a feature of its own: it is a routine that fills a live
app". The morning summary today is code written for one case. The general way already has its two halves: a routine
(an agent woken at a time or on an event) and a live app (a screen and a widget an agent writes). This plan joins them,
so "Tu día" in the morning, a summary in the evening, one before training or one for the week are each a routine and an
app, asked for in words or offered by an agent. Sizes use measured history: server-only batches 20-60 min of agent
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
something that can be read, compared and edited. A fill is one record in the app's store:

- `sections`: a list, each with a `key` the routine owns (`weather`, `calendar`, `water`), a title, and a body in one of
  a few kinds the template draws: a figure with its unit, a line, a short list, a picture, a link that opens an app or a
  conversation. The kinds are the template's, so adding a kind means changing the template and no server code.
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
important changed (the default for a morning routine is `always`, as today).

### Editing what it contains by talking

"Ponme también el calendario en Tu día" reaches the general agent, which finds the app, then the routines that fill it,
and changes the one that matters: its prompt gains the calendar and its reads gain the calendar connector. That change
goes through `decide_change` like any other, so it is applied or proposed by the grant the person set, and shows as a
change card with the lines out and in. Since the screen draws any section of the template's kinds, a new section needs
no build. Only a new way of drawing ("ponlo como una línea del tiempo") goes to the maker through `change_app`. "Quita
el tiempo" is the same path in reverse. "Hazme uno para la noche" adds a routine that fills the same app or makes a new
one (open question 1).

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

## Migration

### Jose's morning summary to "Tu día"

One server step, run once at start and kept as a migration in `apps/migrate.py`, does it when `morning.on` is true:

1. Makes an app "Tu día" from the filled-app base template, in the person's language, with its widget on.
2. Makes a routine on `morning.agent` (Medra) that fills it: the time from `morning/choice.json`, the notification from
   its `notify`, the prompt from `prompts.morning` (or the person's edited one), `reads` with the facts the summary had
   (weather here, apps today, the away block, the calendar and last night's sleep when those are on), `valid_until`
   at `morning.end` (14:00).
3. Moves every morning card kept in the day card folder into the app's store as dated fills, so the history stays.
4. Puts the widget where the day card block was on Medra's home, at the block's size.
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

## Batches

### F1. The link and the fill (server, 40-60 min)
- `Routine.fills`, `app_data` action `fill`, the fill record, `valid_until`, the filled-app base template's store shape.
- Tests: a fill written and read back through `AppBook`; two routines owning their sections; a write refused without the
  grant; deleting the app pauses its routines.

### F2. Refresh, staleness, failure, notification and limits (server, 40-60 min)
- `on_open`, refresh by hand, the `fill.*` settings, the stale states in `GET /apps/{id}`, the failure kept beside the
  last good fill, `notify` modes, `reads` with its table of sources.
- Tests: a table over every trigger kind and `opened`/`hand`, every state (current, stale, hidden, failed), every hour
  against a period; caps reached.

### F3. Editing by talking (server, 30-50 min)
- The general agent's guidance and one helper that finds the routines filling an app; changes go through
  `decide_change` as a routine change.
- Tests: "ponme también el calendario", "quita el tiempo", and a change refused without the grant, with a stand-in model.

### F4. The filled app on the phone (phone, 2-3 h)
- The base template's screen and widget in the four states, pull to refresh, the waiting line, the failure line.
- Emulator walk at Jose's density, locale and dark: morning, past the period, failed, waiting. Zoomed screenshots.

### F5. Migration (server, 40-60 min)
- The migration above on a copy of Jose's data, checked against his current card, history and notification.

### F6. Removing the morning summary and the day card (phone and server, 1.5-2.5 h)
- The files listed under "What goes", the block replaced by the widget on the home, Notificaciones without its group.
- Emulator walk of a migrated home; the full suite.

### F7. Ideas for other filled apps (server, 20-40 min)
- Routine ideas for the evening, before training (calendar or place trigger) and the week, each making a routine and an
  app; offered by agents through `routine_propose`.

Order: F1 → F2 → F3 and F4 in parallel (one Gradle build at a time) → F5 → F6 → F7. The `live` view folding into this
is after F7, with its own plan.

## Open questions for Jose

1. **One app or one per moment?** Morning and evening could fill the same "Tu día" (the screen changes with the hour) or
   be two apps, "Tu día" and "Tu noche", each with its widget.
2. **Past its time, dimmed or gone?** At 20:00 the widget can show the morning's content dimmed as "De esta mañana", or
   only the line "Mañana a las 07:30".
3. **Notify always or only when something changed?** The morning one could ping every day, or only when there is rain,
   a meeting or something waiting for you.
4. **The day card for people without a routine.** With the summary off, the home today still shows a day card made on
   open. Should it go with the rest, leaving Medra to offer "Tu día", or stay until someone adds one?
