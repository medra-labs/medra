# Roadmap

Provisional. Each step should leave something that works on its own. Decisions and their reasons are in `docs/DECISIONS.md`; this file only says where each part stands. Last updated 2026-10-24.

## Where it stands

1. **Ideas and docs.** Vision, decisions, design language, voice. Done.
2. **Shell.** The Android app in Kotlin can be the home screen, keeps the installed apps reachable and replaces the system bar while it is in front. Done, used daily on a Samsung S21.
3. **Client.** Compose in the elastic-ui language. Done and growing:
   - A home that is a free grid like an iPhone's: apps, folders, widgets, stacks and Medra's blocks, edited in place, with a live Customize panel (light or dark, icon styles, shader wallpapers).
   - Conversations that keep every screen, app card and question, drawn again when reopened.
   - Agents with avatars that show their state, drawn from the logo: a violet head with eyes and one light bubble for what each does, the same in every screen that shows an agent.
4. **Server and first agent.** A Python harness of our own: an agent loop, tools with scoped permissions, memory as Markdown notes, a model behind an interface (DeepSeek today). Done:
   - Self-hosted by each person, paired with the phone, one connection, updates of the app from the server.
   - Turns run on the server like Claude Code; the phone watches the log, so leaving or losing the network loses nothing.
   - Tools, connectors and skills are separate, as in Claude Code; one network tool with permission per host.
   - Connectors (MCP) over stdio and HTTP, whose tools join the same registry under the same grants, with a "Conexiones" screen on the phone; Google Calendar and Home Assistant documented. Done.
   - Connectors added from the phone (a short catalog or a remote address), OAuth sign-in on the server with tokens encrypted and never on the phone, Siempre, Preguntar or Nunca per tool, a card for each call, and agents that suggest a connector. Done.
5. **Apps and widgets made by agents.** Done in a first form:
   - Apps from templates or written from scratch, combining catalogue pieces with free-form parts in a locked-down WebView, with their own task in recents.
   - Widgets on Medra's home and the phone's launcher; reminders as notifications.
   - In progress: the skill "making apps and widgets" and widget templates per sector done by hand.
   - The app maker, a sub-agent the general agent hands app work to (`make_app`, `change_app`). It writes the app on a scratch copy, checks it, renders it to pictures in light and dark at 360 dp and at each widget size, tries it with sample data through the bridge, and delivers it only once the checks pass and it has looked; its steps show nested in the conversation. Done.
   - Making an app is two roles, each on its own model: a planner that reads what Medra knows, asks only what is the person's to decide (a question card, as Claude Code's AskUserQuestion) and shows a plan to approve when it asked or guessed something big, and the builder above, which builds the approved plan and never asks. Done.
   - Apps designed first: the plan carries a design idea (feel, interaction, life, structure), the builder works from a guide of principles and layouts instead of a skeleton, templates must fit the kind of app (`canvas` is the blank start), parts get real pictures (`data-find`, `medra.image`), and an empty picture or a generic structure stops delivery. Done; showing the design idea on the plan card is open.
   - A build that fails says what failed and offers to try again; the builder is told before its steps run out.
   - Each app's data in its own store instead of a note (old notes moved in safely and reversibly). Done.
   - An agent's access to each app in three levels (nothing, read, read and change), set on every agent's card under "Acceso a apps" and when hiring; without the level the agent asks, and "Siempre en Agua" keeps the yes. Medra reads and changes every app by default. Done.
   - Question cards in the person's words ("Medra quiere apuntar 250 ml en Agua"), from one place, never the call's raw arguments. Done.
   - The builder's look catches text that a part's height or a box cuts, and text drawn over other text, before it delivers. Done.
   - Inside an app, the face opens Medra with the app in context: an ordinary conversation, kept in Conversaciones marked with the app and taken up again from it, that can log in the app and change it through `change_app`. Done; tried on Jose's apps (a weekly chart, a colour, the reminder). Talking to another agent from an app is later.
6. **Waking agents.** An agent can be woken in several ways.
   - Done: crons and server events, with a log of every wake and its reason.
   - Done: a "while you were away" block on the home that gathers routines, turns that wait or failed, delegated work, apps changed and notes kept, ordered by one rule (what needs a yes, what failed, what was done, what is worth knowing), with permissions answered in place; and work that waits for a yes is never lost or ended silently.
   - Done: a morning summary at the person's time (after the quiet hours): the weather, the calendar when one is connected, the apps' goals and reminders, and what agents did or wait on, as today's day card and one notification, switched and moved from the block and from Notificaciones.
   - Done: agents and routines send notifications (`notify`), held by the grant, a mute per agent, quiet hours and a daily cap, each logged with its reason; the phone fetches them, and with a self-hosted ntfy gets them at once through UnifiedPush.
   - Done: one place for everything that notifies the person. "Notificaciones" in Medra settings lists app reminders, routines and agents, with when, why and a switch, and every notification carries "Silenciar esto".
   - Done: signals from the phone (screen, app use, notifications, calendar, visits, location points), each turned on by the person with Android's permission and kept with when the phone was collecting it.
   - Done: one gate decides every wake and notice and logs it with what was known and what came of it. A phone notification is routed to the agents it concerns (BM25, meaning with the `search` extra, a model in between when allowed), and the person corrects a route from the wake log. A model of when an agent should wake is fitted each night in shadow: it records, the rules decide.
   - Later: the wake model deciding once there is enough data; small models that keep watching (the watcher in `VISION.md`), on the phone for what should not leave it; signals from connectors.
7. **Specialists and teams.** Hired agents with a term and autonomy exist. Done in a first form: Medra is the front door and hands a task to a hired agent (`delegate`), which works as itself in a block nested in the conversation, with its avatar and name; hired agents ask each other the same way, up to a depth that is a setting; and the person steers a running turn by writing in the bar while it works: the line waits above the bar until an agent reads it at its next step, and goes as the next message if the turn ends first. A handed task shows the short title the caller gave it. Later: teams of specialists for one area, and agents that settle things between them in the background.
8. **The system makes things.** It starts with what the person asks for in words (apps, widgets, agents), which works today. Done in a first form: the system adapts its own pieces under the person's setting. An agent can add an agent, change an agent's instructions, or write or change a skill; for each kind the person chooses in Ajustes, under Autonomía, whether only they change it, the system proposes, or the system does it and says so. A proposal shows with its diff and reason in the conversation and in "Mientras no estabas", with approve and decline; a change made by itself shows there with undo; every agent and skill keeps its history, and nothing is deleted. Later: skills the agents learn from experience and keep on the person's server, reviewed now and then (unused ones archived, never deleted; the ones the person pins left alone); and offers from what the person repeats by hand.
9. **Knowing the person.** Done in a first form: "Lo que Medra sabe de ti" shows the notes agents use by group, who read each one and its log, and the person changes any line, which wins over what an agent writes later; an agent says in one line when it kept something, with a card that opens the note there. The first layer of the user model is built: a profile the person sets on the phone (name, how to address them, language, how they like answers), which every agent, routine and app role reads through one function (`docs/USER_MODEL.md`). Done for v1, each part optional:
   - Memory: every line of a note keeps its origin and since when it holds, and can be invalidated and restored. "Lo que sé de ti" is the one view of facts, places, preferences, notes and proposals. Finished conversations are summed up at night and changes to the notes proposed; the person accepts them in their own words or rejects them.
   - The day: visits and usual places from location points (HDBSCAN), named through Google Places or OpenStreetMap, with a question once about an unsure place; the day cut into segments; sleep read as a small hidden Markov model in shadow beside the rule.
   - The learned form: length, visual and interrupt as Beta posteriors per context, turned by code into a fixed block of instructions, compared against a fixed style on alternating days, and a monthly sycophancy check.
   - Notes searched by words and meaning (BM25, local embeddings, RRF).
   - Later for the search: hybrid as the default once it is tried on real notes (today `substring` is, and hybrid is turned on in settings); a line embedded when its note is written, instead of at the next search with a budget of 64; passages with their note's title instead of single lines; a reranker over the first results; and an index that grows with the notes (BM25 kept as an inverted index instead of scored over every line, and approximate nearest neighbours once there are tens of thousands of lines).
   - Later: the form's sliders in "Lo que sé de ti", the phone sending what the person reads, and learned models that act instead of recording.
10. **The phone's own models.** Done: reading the text in a photo (ML Kit), reading aloud (the phone's voice), listening through the system's dialog and translating on the device, as resources an app or an agent is given, each turned on in the settings and allowed per app and per agent.
11. **Deeper system access.** Only if the home screen mode turns out not to be enough.

## In progress now

- v1: the five phases of the roadmap are built, each optional. Done on the server: one table of optional features (`GET /features`), one rule for jobs missed during a restart, and a release in one command. Next, the phone's side: every piece off on the phone, working offline, battery, a full audit and polish. After that Jose's own system moves into Medra; its first piece, the alarm clock, runs in shadow (`docs/plans/`).
- What's new in the app: its pictures are cut to a fixed shape and cannot be opened large. Show each at its own proportions, and open it full screen with zoom on a tap (Jose, 2026-10-21).
- Models per role chosen on the phone, and a fallback model when one fails or misbehaves: built (`docs/DECISIONS.md`).
- The person's profile, the first layer of the user model: built (`docs/USER_MODEL.md`).
- Pieces with variations the model chooses, colour from the piece: built for Table (column kinds number, bar, more and less; a highlighted row; cards; a fold) and Compare (paired bars on the better-or-worse scale, a verdict, a fold), on the phone and the web demo. Next: the same for other pieces where a variation says more.

- The skill "making apps and widgets" and widget templates per sector (small, medium, large; left-aligned, nothing cut).
- Chat: a tapped choice shows it was chosen; a notification when a question waits; cards for notes, reminders and searches; tool titles in the person's language; "what's new" inside the app for each update.
- Waking agents by crons and server events, notifications from agents and routines, and repairing tool calls that arrive broken.

## Later, without a fixed place

- Medra's apps and conversations as their own cards in Android's recents too (document tasks, each with its name and icon), not only in Medra's open-apps view.

- More connectors (mail, the school portal), and a sub-registry of MCP servers read by the server instead of the hand-kept catalog.
- Backups of the server's data; apps that work without a connection; battery and smoothness measured on a real phone; TalkBack checked.
- A first run for someone else: install the server, pair the phone, choose the model.
- Each app as its own APK, then a place to share apps, and agents shared as recipes without the person's data.
- Models in apps (`medra.model`).
- Medra packages: a bundle of agents, skills, apps, widgets and routines, installed from a git repo or a URL with its version, and the features Medra ships turned into default packages that can be removed. Later, with the landing, a site that lists packages from repos, where people add theirs by pull request (Jose, 2026-10-28, after looking at Pi).
- Seeing exactly what a model was sent on each turn (prompt, profile, tools), so nothing is hidden: "Qué sabía Medra" from holding an answer. No model call and little storage: each turn keeps references to the versions of the prompt and tools it used plus the few lines taken from memory and profile, the conversation and tool calls are already in the log, the view is rebuilt when opened, and it is kept for a number of days that is a setting.
- The web demo and the landing brought up to date with what the app does now.
- License, name and domain check before any public launch.

Open questions are in `docs/DECISIONS.md`.
