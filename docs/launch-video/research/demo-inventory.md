# Medra web demo: inventory

Source: the 21 scenario files in `packages/contract/scenarios/*.json` (loaded in `apps/web/src/scenarios.ts`) and the demo running at `pnpm demo` (Vite, http://localhost:5173/?novt#<scenario>/<step>). Screenshots are 1020x1890, taken as 3x captures of the `.phone` element at a 900x800 viewport with `?novt`, background rgb(236,238,241), same as `assets/readme/shots/*.png`.

Important finding first: only **three named agents** appear on screen (Medra, Planner, Quizzer), plus Travel in one list row. Most scenarios have an unnamed "the agent" (deadline, rain, bedtime, away, habit, miniapp, memory, adapts). The "different agents" story is told mostly in: `conversations`, `handoff`, `hire`, `library`, `steer`, `ask`, `clarify`.

## Scenarios

"Controls" are things the person can tap or change. Menu groups are from `App.vue`.

### Conversations
- **conversations** (6 steps). A list of conversations, each with its agent and icon; then a chat with Medra that calls in Planner, who answers "as itself" with its own name and icon; last, a checklist of what Planner did. Agents: Medra (General agent, sparkles), Planner (Helper for Medra / Study time, calendar-clock), Quizzer (graduation-cap, row shows "Writing 12 questions..." as working), Travel (plane, list row only, "Three flight options"). Controls: filter chips All/Medra/Planner, search field, poster carousel, "Create it / Not now" on a Plan the week skill offer (profile card), "Planner helped with this" opens the checklist.
- **answers** (5 steps). Each ask gets a screen made for it: map with places, a sleep bar chart, a versus carousel of two laptops, a booking (styles, days, times), then "Booked". Agents: Medra; Planner speaks inside; Sleep (Mini-app, layout-grid) offered; Old Corner Barbers (Connection, plug) offered. Controls: poster/list/versus/tile carousels, map pins, day picker, time slots, "Make it / Not now". Very long (62 KB JSON); the screens scroll inside the phone.
- **tap** (13 steps). Tapping an item in an answer (a film, a glove, a place) rises a sheet made on the spot. Agent: Medra only. Controls: carousel items, sheet buttons "Remind me on Friday / Not for me", "Where to buy / Compare", "Book / Directions". Not captured (see below).
- **offers** (9 steps). In the Medra conversation the agent offers a skill (Plan the week), a mini-app (Sleep) and a connection (Old Corner Barbers). Each has accept and "Not now" paths. Agents: Medra, Planner; offered items are a Skill, a Mini-app, a Connection. Controls: "Create it / Not now", "Make it / Not now", a segmented choice "When it runs by itself: Ask first / Act and tell me", "Undo", "Show the idea again".

### Talk to it
- **ask** (4 steps). Type "Move my study to the mornings" in the bar; the answer opens as a card from Planner (Study time, calendar-clock), then "Done" with Undo. Controls: "Move it / Cancel" (profile actions), "Undo".
- **genui** (6 steps). The same bar produces a different interface for each ask: week plan with day tabs and checklist, two laptops side by side, sleep ring and bars, a booking, weekend ideas with filter, a map. No named agent. Controls: tabs Mon..Fri, checklist, "Pick Air / Pick Pro", day picker, time slots, "Book it", chips All/Outdoors/Indoors, map pins. Step 2 (sleep ring and bars) has nothing to tap.
- **clarify** (3 steps). Planner (Group meeting) asks one short question with tappable answers instead of guessing, then "Send invite?". Controls: chips Thu 16:00 / Fri 10:00 / Neither, "Send invite / Change", then chips Next week / Evenings / Cancel.
- **handoff** (3 steps). Planner and Quizzer settle a study block between them in a chat, with their own icons; the person is shown, not asked. Agents: Planner (calendar-clock), Quizzer (graduation-cap). Controls: "Let them / Step in"; stepping in shows "Friday morning instead." and the agents adjust; the end is "Thursday 17:00 blocked for joins" with "See the thread". (The chat is in the data with `agent: true` messages.)
- **steer** (3 steps). Quizzer is working through notes (progress bar); tapping a topic changes its direction in place. Controls: chips Joins / Indexes / Normalization (the selected one changes and the status line changes to "Focusing on joins"), then "Start".
- **cant** (4 steps). It says what it cannot do (read WhatsApp), and what would make it possible. Agent card: WhatsApp (Notifications, a connection, not an agent). Controls: "Connect it / Not now", a Connect card with a choice Reads: Only Marta / All chats, "Undo"; the "Not now" path offers "Yes / No".

### It helps
- **rain** (4 steps). 16:40 hero card "rain on your walk home" with a timeline. Unnamed agent. Controls: "Remind me at 17:00 / Skip", "Undo", "Show it again".
- **deadline** (5 steps). Unnamed agent reads the school portal, finds a task due tomorrow and offers a slot. Controls: "Block 17:00 / Not now", "Undo". Progress row for the background read.
- **bedtime** (3 steps). Home calms down before bedtime. Unnamed. Controls: "Wind down / Not tonight", a choice Calls from: Nobody / Favourites, "Undo", "Wind down after all".
- **away** (4 steps). Background work shown as results: three things done, one waits for approval. Draft message to "Marta" (the recipient, not an agent). A route piece shows which model ran each task, local or remote. Controls: "See how these were done", "Send / Back", "Undo send".

### It makes things
- **habit** (3 steps). Habit to skill: "Third Friday ... by hand". Unnamed. Controls: "Create the skill / Not now", choice Skills: Ask first / Act and tell me, "Undo", "Show the offer again".
- **miniapp** (4 steps). Offer to make a Gym tracker from workout notes (Make it / No), the mini-app appears in place with a bar chart, "Log today" grows a bar and writes a line in the notes file, "Undo". It is the clearest in-place change. Unnamed system agent.
- **hire** (9 steps). Quizzer is offered with terms set (Your notes, Your PC, Stays here), hired in place, day one report, term ended (Keep as skill / Let it end), then it stays as a skill. Controls: "Hire / Not now", "Change terms / Let go", "Pause / Let go", "Keep as skill", "Done" with choices Hired: Until 6 Nov / Until I stop it and On its own: Ask first / Act and tell me, "Hire again", "Show the offer".
- **library** (3 steps). "Yours": agents (Quizzer working, Planner paused), skills (Weekly summary, Weekly quiz), made for you. Tapping opens a profile in place. Controls: row taps, "Pause / Let go / Close".

### You decide
- **memory** (3 steps). Memory is a plain note you can open and edit; saved, then Planner moves the study block. Controls: "Edit", "Save / Cancel", "Accept / Change". Planner appears in the text only, no card.
- **connections** (4 steps). List of connections (Watch, WhatsApp, Calendar, Location) each with off/on level. Controls: "Connect / Close" on the Watch card, a choice Level: Off / Sleep / All, "Add something else". Connections are not agents.
- **adapts** (6 steps). Settings list with who may change each (you / suggestion / system). Unnamed. Controls: segmented Everything: Stable / Adapts, "What changed", "Undo the first / Next", "Yes, tell me after / Keep asking".

## Distinct agents across the demo
| Name | Role (as shown) | Icon | Where |
|---|---|---|---|
| Medra | General agent | sparkles | conversations, answers, tap, offers; the default conversation partner |
| Planner | Study time / Helper for Medra / Group meeting | calendar-clock | ask, clarify, handoff, conversations, library (paused), memory (text) |
| Quizzer | Study help / Study questions | graduation-cap | hire, handoff, steer, library, conversations list ("Writing 12 questions...") |
| Travel | Trip to Porto, "Three flight options" | plane | only a row in the conversation list; I did not test whether it opens |

Not agents but shown with the same profile card: skills (Plan the week, Weekly summary, Weekly quiz), mini-apps (Sleep, Gym), connections (WhatsApp, Watch, Old Corner Barbers, "Something else").

## Screenshots
All in this folder, 1020x1890. Each was viewed and checked as settled, not cut off and not blank.

- `agents-conversation-list.png` - conversations/0. Four agents in one list, each with icon, name and what it is doing; Quizzer is ringed as working. Filter chips All/Medra/Planner. Best "different agents" shot.
- `agents-library.png` - library/0. "Yours": Quizzer (working) and Planner (paused) under Agents, plus skills.
- `handoff-agents-talking.png` - handoff/0. Quizzer and Planner talking to each other with their icons; "Let them / Step in" below. Best handoff shot.
- `handoff-result.png` - handoff/2. The result as one line, "See the thread".
- `hire-quizzer.png` - hire/0. An agent offered with its terms (Your notes, Your PC, Stays here) and Hire / dismiss buttons.
- `hire-terms-controls.png` - hire/5. The hire card opens in place with two segmented controls (term, how much it does by itself). Real controls inside a response.
- `planner-speaks-in-medra-chat.png` - conversations/4 scrolled to the middle. Planner answers inside the Medra conversation with its own name and icon, a table, "Planner helped with this", and a skill offer with Create it. The offer title "Plan the week" is partly covered by the Create it button; that is how the demo draws it, not a screenshot problem.
- `offer-make-it.png` - offers/3 scrolled to the end. Offer card for a Sleep mini-app: "Make it" and dismiss, what it needs listed underneath.
- `offer-click-make-it-live.png` - same moment after really clicking "Make it" in the running demo. The mini-app now sits in the chat with Undo.
- `miniapp-offer.png` - miniapp/0. The notes the system noticed, with "Make it / No".
- `miniapp-click-log-today-live.png` - miniapp/1 after really clicking "Log today". The Fri-Sat bar grew, the count went 3 to 4 and a highlighted note line appeared. Card changes in place.
- `steer-agent-working.png` - steer/1. Quizzer working with a progress bar and Joins / Indexes / Normalization chips, one selected.

Extras in `extras/`:
- `extras/booking-days-and-times.png` - genui/3. Styles carousel, day picker coloured by free times, time slots (taken ones struck out), Book it.
- `extras/clarify-chips.png` - clarify/0. Planner asking a question with tappable answers.
- `extras/connect-whatsapp-cant.png` - cant/1. A connection opened in place with a Reads choice.
- `extras/offer-skill-autonomy-choice.png` - offers/1. "Skill created" with the Ask first / Act and tell me choice and Undo.
- `extras/offer-make-it-accepted.png` - offers/4, the state after accepting the Sleep offer.
- `extras/miniapp-made.png` - miniapp/1 before the log tap.
- `extras/hire-term-ended-keep-as-skill.png` - hire/3. Term ended report with Keep as skill.
- `extras/agents-library-open-quizzer.png` - library/1. Quizzer opened in the list with Pause / change terms / Let go.
- `extras/handoff-step-in.png` - handoff/1. The person types one line, the agents adjust.

## Not captured or not shown
- `tap` sheets (the page that rises when a film or place is tapped) were not captured.
- `answers` was only looked at in thumbnails; its map and versus screens are not in the shots.
- No scenario shows a third-party agent such as Travel acting; it is only a row.
- Several scenarios (rain, deadline, bedtime, away, habit, memory, adapts) have no named agent, so they do not help show "different agents".
- Screens reached with the URL hash (`#scenario/step`) are the final settled state of that step. Only `offer-click-make-it-live` and `miniapp-click-log-today-live` were reached by clicking.
- Typing animations and the message flight into the thread run only with view transitions on; `?novt` was used to match the README captures.
