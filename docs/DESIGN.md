# Design language

Medra looks and moves like [elastic-ui](https://github.com/JoseEstevez520/elastic-ui). These are the short rules, taken from its design decisions.

## Principles

- **Continuity.** Nothing appears or disappears without a transition. Everything comes from somewhere and goes somewhere, so the eye can follow it.
- **Transform, not spectacle.** Shapes change size and position with one ease. No bounce, no stretched text. Motion explains what happened.
- **Fewer boxes.** Order comes from space, type and color first. Borders and fills only where they add something.
- **Objects change in place.** A button grows into its panel, a delete asks inside its own square, a card opens into its detail.
- **Accessible by default.** Keyboard, focus, and `prefers-reduced-motion`.

## Look

- Depth comes from tones, not shadows. Floating things sit on a raised tone with a hairline.
- Fields are trays: a tone off their surroundings, no line at rest.
- The aurora is the light of the AI. It shows only while an agent is working.
- Over color, glass. Never a solid panel cut into the color.
- Color appears only where it means something. The next section says what.
- The screen keeps one visual language. Atmosphere, such as rain or night, lives inside the one piece that shows it and never tints the whole screen.
- A scroll indicator sits at the screen's edge, outside the content, never over a row: the scrolling area spans the whole width and the margin lives inside it.
- An action in a screen's header is an icon (with its name for TalkBack), not a pill of words: new conversation, add, edit, save. An editor saves with a check icon in its header, dimmed and not tappable while nothing changed; this holds for every editor in the app.
- A list of things an agent has (skills, MCP servers) shows a count when folded and, open, only what it has, each with a way to edit it and to take it away, and "Añadir" with a search for the rest. Yes/no switches over everything there is are not used.
- A list that grows with use (conversations, notes, apps) can be searched, with the search that grows out of its icon.
- In a table, figures and their header align right, text and its header left, and a header never wraps. A bar in a cell is a coloured line before its figure with nothing behind it; a scale colours the figure itself, only where there is a better and a worse.

## Color

Grey is the default. A color is there because it stands for something, and the screen says what, with a legend, a label or the words beside it. There are five kinds and no others.

- **Outcome.** Ok, warning and danger: what went well, what needs care, what went wrong. Nothing else takes these colors.
- **Accent.** What you can act on, or where you are. It may be a neutral grey.
- **Agent.** The violet. An agent is here, or changed this.
- **Place.** Local and remote, as already used for where a model runs.
- **Data.** A color that encodes a value or a category in a bar, a ring or a chart. It follows the three rules below.

Colors in data:

1. **An amount is one hue in steps.** More is stronger. Never a rainbow.
2. **A measure against a target or a limit is a scale from danger through warning to ok.** Hours slept against the goal, a price against a budget, a day's load against what fits. It is one continuous scale of four calm stops (a coral, a soft orange, a gold and a sage-emerald), mixed in a perceptual color space so no step turns neon or muddy, and never a pure lime or a pure red. The same scale serves hours slept, a rating, the better of two things and the free times of a day, and it carries no worse-to-better legend: the colour reads on its own, and the words beside it (the goal, "menos es mejor") say what is measured (Jose, 2026-10-21).
3. **A category takes a hue only when there are up to four of them,** always in the same order and with a legend. With more, they stay grey.

A color already says it, so there is no badge, pill or dot beside it that repeats the word or the number: "Rested" next to a green bar, a coloured dot under a day, a pill round a rating. A mark is there only when it says something the text and the color do not. A day's availability is the tone of its own tile, with the scale drawn once beneath.

The same value is the same color on every screen. A color is never there to tell apart what the labels already tell apart, or to decorate.

Pure black is not a color of the interface. Text is ink. A solid fill, such as the chosen day, the primary button or the winning bar, takes the fill tone: a deep slate in light and a pale grey in dark. What can be tapped and is not chosen sits on a surface tone. The strongest tone is for one thing per view, so the eye knows where to land.

## Visual first

A generated screen is something to look at before it is something to read. Text is for what a picture cannot say.

- **A number gets a shape.** An amount is a bar or a ring with its scale, and its target marked. A comparison is bars side by side with the winner marked, not a table. Sizes are drawn to scale. A step through something is a row of cards with pictures that you swipe, and a line of progress that follows the swipe.
- **A choice shows what it is.** A style is its photo, a day is a tile, a time is a slot. What is taken is dimmed and struck through, never removed, so the person sees what there was.
- **A real image stands for a thing,** such as a glove, a dish, a film or a place. Icons are for actions and for the first level of navigation, never for a thing that has a photo. A letter or an emoji never stands for a thing.
- **Chosen is a tone,** not an outline, a ring or a glow.
- **Text over a photo sits on glass.** No dark scrim.
- **Loading is a line of status with a shimmer.** No grey shapes standing in for content. When the content arrives it comes into focus.
- **A slider is a tray with a fill and one plain thumb.** No halo, no outline round the thumb.
- **One result line.** After a comparison or a chart, one sentence says what it shows.

## Conversation

- The agent's words are plain text on the screen. The person's words are bubbles.
- Who is talking is in the header, with the agent's name and icon. A helper that speaks gets a small name tag with its own icon above its text.
- Back is the bottom bar's Atrás. Only where there is no bar with Atrás is there a back arrow, at the top left, with no fill (DECISIONS, "One 'Ajustes' and one back").
- A new answer opens at its first line, with the person's message just above it. The thread ends where the answer ends: there is no empty room to scroll into below it, so a short answer sits where it falls.
- A reply is text, a screen made for the request, or both. A screen sits between two stretches of text, and the text around it stays text.
- A tap either stays on the screen or asks the agent, and it says which before it is tapped. A tick, a slider or a pick that shows its details changes the screen where it is. A tap that asks becomes the person's next message, and the agent answers below it with new words and a new screen; the screen it came from is never rewritten.
- What asks carries the send arrow of the bar: beside a button's or a chip's words, in a disc at the end of a row, at the corner of a picture. What opens carries a chevron. A picture card that can be picked carries an empty disc where its check will go. What does nothing has no press, no box and no mark.
- A tap that answers back (an option, a button, a row, a chip) shows it was chosen: it takes the chosen tone and the others of its group step back, on the opening curve, at once with less motion. The choice is kept with the conversation, so it looks the same when it opens again.
- No button asks whether to continue. The person answers by writing.
- A message is written in the bar and sent, and it is simply there in the thread as a bubble: it does not fly up from the bar, as in elastic-ui's chat. A suggestion that is tapped becomes the message the same way. Then a line of status shows, the agent's text arrives a word at a time, and the pieces come into focus one after another.
- An offer is a card at the end of an answer, with two answers: "Make it" and "Not now". It can be a skill, a mini-app made from a template or a connection, and it says what it reads and what it unlocks. An offer that is turned down is not repeated unless the person asks.
- The bar is a text field with the microphone inside it. The suggestions under an answer ("What's next?") can be turned off.

## The bottom of the home

From `docs/mockups/interactions/bottom-bar.html` (DECISIONS, "The bottom of the home is a dock and three buttons").

- **A dock and three buttons.** The dock of apps sits at the bottom of the home, as on an iPhone or a Samsung, and under it the three icon-only buttons of a Samsung S21 in its order: open apps (three upright lines), home (a circle) and back (a chevron). There is no text field. All apps opens with a swipe up on the home.
- **Home talks, over the screen.** Holding home opens a chat over whatever is open, as the chats inside apps do, because the person did not want to leave it: a compact panel that rises from the bottom and stops above the bar, on the raised tone with a hairline and no scrim, with the agent's face and name, the conversation's own field and microphone, and the answer streaming in inside it, drawn with the same pieces as any conversation. It keeps to about six tenths of the screen, so what is behind stays in sight. Its header holds new conversation, expand and close, icons only; expand grows it into the full conversation, the same one. A tap above it or Back puts it away, and opened again soon after it goes on. Home grows a little while it is held, so the hold is seen being counted. The first time, one quiet line over it says so, and never again.
- **Agents in the home button.** The circle turns violet with a dot turning round it while an agent works, and hops while one waits for the person. With less motion it stands still and the colour says it.
- **Open apps.** Cards you swipe sideways, as on the S21, over the screen in the surface's tone: Medra's agents at work, its conversations and its apps, then the phone's recent apps, each a card with its icon and name over a picture of its last screen, from its top. Without a picture (a phone app with no Shizuku) the card shows the app's icon. A tap goes straight back to it. A card pushed up follows the finger and, past a distance or flung, flies off while the others close the gap, and what it was really goes; short of that it goes back. Under the cards, "Cerrar todo" (a cross and its words, as on the S21) sends them off in turn and goes home, and with nothing open the view says "No hay apps abiertas". The three buttons stay under it.
- **An app is full screen, and inside it Medra's chrome is the iPhone's** (DECISIONS, "Every Medra app is full screen" and "Inside an app, Medra's chrome is the iPhone's"). An app's page has no header bar and no bar of buttons: its screen goes edge to edge, under the status bar and under a thin home line at the bottom centre, sized as the iPhone's home indicator (134 by 5 dp, 8 above the edge), dark over a light screen and light over a dark one, gone while the keyboard is up. A swipe up from it goes to Medra's home; a swipe up that stops and holds, or goes on far up, opens all the apps with their search ready; a flick up always goes home. The agent's face floats alone in a top corner as a 48 dp button, with no halo and no shadow, and the status bar's icons turn dark or light with what is under them. What can be done to the app (refresh, its widget, versions, a copy, pause, what was allowed, delete) is on its icon's long press, the same on a page, in the dock and in the drawer. A part that is the whole screen paints its background under all of this and keeps what is read or tapped clear of it with `--medra-inset-top`, `--medra-inset-bottom` and the face's corner, `--medra-controls-start` or `-end` and `-height`.

## Selecting text

From `docs/mockups/interactions/selection-menu.html` (DECISIONS, "Selecting text keeps the system's menu and adds Curio's two actions").

- **The bar.** Copy, Select all, Explain, Ask Medra and More, icons only, on a raised tone with a hairline, all of one weight: a stronger Explain would be pressed by mistake by someone who only wants to copy. Each has its name on a long press.
- **The glance.** Explain opens a card in place under the text (above it when there is no room), with the selection as its title and Medra's answer under it: a sentence, or one small piece when a picture says it better. Its arrow turns and grows the card into the fuller answer, and its expand button, beside the arrow, opens the explanation as a full conversation. It is drawn with the same pieces as any answer. A tap beside it puts it away.
- **A tap on a word** gives the same glance without selecting.
- **Ask Medra** opens the chat over the screen with the selection quoted above its field, a line at its start and two lines at most.
- **More** holds the actions the person chose, in their order, then the system's own.

## Free-form parts

A chat answer is catalogue pieces first. An app is designed for what it is (2026-10-19): its main experience, the one interaction that makes it that app, is often a `Sandbox` part with its own layout and motion, and catalogue pieces serve the standard bits (a figure, a list, a field).

A part follows the same rules: Medra's tones and the one curve by default (it gets them as CSS variables), violet only for an agent, motion that explains and stops when the person asks for less, and a `title` that says what it is for people who cannot see it. It may go further than the pieces (an animated sky, text that appears over time, its own drawing, a look that fits its subject); the brand is the default, never a cap. A real thing in it gets a real picture (`data-find`). See `docs/SANDBOX.md` and the app-maker skill.

## Type

Five sizes: 28, 20, 16, 14 and 12. Three weights: 400 to read, 500 to act, 600 to announce. One thing leads on each screen. Sentence case, no decorative capitals: a label over a list is a plain line in the muted colour, never small spaced capitals (the web included, 2026-11-07).

## Motion

Opening takes about 0.5 s and closing about 0.3 s. Content leaves before the shape folds back. Text never scales.

## How things move, on the web demo and in the app

The demo is where these rules are tried first, and the Android app follows the same ones.

- **One curve.** The one iOS uses for sheets and drawers, `cubic-bezier(0.32, 0.72, 0, 1)`: quick to start and a long soft landing, with no bounce.
- **Things travel.** An element that keeps its identity moves to its new place. The bar at the bottom rises and becomes the bar you typed in. It does not disappear and a new one appear.
- **Adjusting opens in place.** A tap to change something unfolds it inside the card and never takes you to another screen.
- **Soft edges.** What appears or disappears wipes in with a gradient edge, top to bottom, and not with a uniform fade. Changing scenario takes the screen to black with that wipe and brings the next one in the same way.
- **The apps step aside.** While you talk to the system the dock folds away, and a handle at the bottom brings it back, one app after another.
- **Making room.** Moving an icon, the others slide to their new places on the same curve, and a place that is free is a plain tone. Nothing bounces.
- **Less motion when asked.** With `prefers-reduced-motion` the travelling and the wipes are off.

## Brand

- **Shape.** The logo is two soft companions, a large one holding a small one, nearly round and with no eyes. That softness is the identity. Each agent's avatar is made of the logo, flat and with two dot eyes: the head is the large violet companion (`#7c5cf0`) and the agent's detail is the small light one (`#c4b5fa`), with the head leaving a gap round it as in the logo. The same two colours for every agent. The detail is something the agent wears when that reads at once (a headset for the planner, a mortarboard for study, a chef's hat), or else an icon beside the head, such as a map pin for travel (`assets/identity/agents-logo.html`). An agent with no known detail carries Medra's own bubble. The avatar is the state: it breathes at rest, squints with a dot circling it while it works, greys with line eyes when it cannot go on, and so on, with no ring or badge beside it. A letter is never its face.
- **Violet means an agent is here.** The violet of the logo, `#7c5cf0` and its light tint, marks where an agent is present: the logo, the agents' avatars, the aurora while something runs in the background, the point that says where the project stands and the highlight on a line of memory that changed. Whatever is violet has an agent behind it. Everything else stays neutral, so the violet is never decoration.
- **No other accent.** There is no second brand colour. State colours (ok, warning, danger, local, remote) keep their own meaning and are not part of the brand.
- **Motion.** The brand moves like the rest of the interface: a shape changes in place, with one curve and no bounce. A logo that animates by itself was tried on the landing and dropped, because it read as a gimmick.
- **Explorations.** Ideas that were tried, kept or dropped live in `assets/identity/`, with the reason for each. Open `index.html` there to see them.

## The home, made your own

How Apple's iPhone home screen can be changed today (Apple Support, iPhone User Guide for iOS 18, 26 and 27: "Move apps and widgets", "Add, edit, and remove widgets", "Customize apps and widgets", "Organize your apps in folders", "Change the wallpaper"):

- **Anywhere on the grid.** Apps and widgets go "anywhere on the Home Screen ... including the top, bottom, or side", so a page can have empty spaces. Each page has its own layout. Dragging to the right edge, and waiting a moment, moves an item to another page.
- **Edit mode.** Touch and hold the background until the icons jiggle. iOS 18 and 26 put Edit at the top, with Add Widget and Customize under it; tapping the background or Done ends it.
- **Widgets.** Sizes are small, medium, large and extra large, and not every app offers all of them. A held widget offers its sizes in its menu, and an app icon can turn into a widget the same way. A Smart Stack is several widgets in one place that you swipe through, with dots beside it; Smart Rotate shows the one that fits the time of day. Inside a stack you can reorder, pull a widget out, or remove it.
- **Folders.** Drag an app onto another app. A folder can be renamed, and it is deleted when its last app leaves.
- **Customize.** Large icons, which hide the names. Dark (or Auto, dark at night). Clear, translucent, with Light, Dark or Auto. Tinted, with sliders for colour and saturation or an eyedropper on the wallpaper. iOS 26.0.1 lists a bug where tinted icons can show blank.
- **Wallpaper.** A colour, a photo, or a gallery set, with Blur so the apps stand out.

What Medra takes, and how it fits its own rules:

- **A free grid with empty cells.** Taken whole. It is what lets the person frame a photo or keep a quiet page.
- **Editing the standard Android way, as One UI does it.** Not iOS's edit mode: there is no strip with Add, Customize and Done, nothing jiggles and no "−" sits at a corner (decided 2026-10-27, see `DECISIONS.md`). Holding the empty background zooms the pages out, each a smaller card you can swipe through, with a remove button over it and a "+" after the last, and under them a row of three buttons with their names: Wallpapers, Widgets and Settings. A page held there is picked up and moved along the others. A tap on a page, or Back, goes back to it. Holding an app shows the system's small popup by its icon: the app's own shortcuts first (holding one pins it on the home), then Select, Remove from home, App info and Uninstall as icons with their names under them. Holding a widget or a block shows Remove (and the widget's own settings when it has them) and a frame round it with a handle on each edge. Whatever is held is dragged as soon as the finger moves, and the popup goes. The dock takes any app or folder, by dragging it in and out or along it, and the home's Settings can hide it.
- **Sizes by handle, not by a fixed list.** A widget or a block is resized in place with the handles of its frame, cell by cell, inside its own range (an object changes in place): an edge moves and the opposite one stays. One curve for the reflow, nothing bounces.
- **Stacks.** Taken, with a vertical swipe as on iOS, small dots at the side, and rotation by the hour as a plain rule (the day split evenly), not a guess about what fits.
- **Folders.** Taken. The folder opens in place over the home with its name in a tray that can be typed into.
- **Icon styles.** Default, Dark, Tinted and Clear. Tinted offers calm tones only; violet is not one of them, because violet means an agent is here. Clear is glass over the wallpaper: a light tone with a hairline, never a shadow. Dark, Tinted and Clear draw each app's own one-colour icon (Android 13 themed icons) and fall back to the icon in grey through the same colour.
- **Wallpapers and Settings show what they do.** Wallpapers, and Icons and theme, are each a compact panel at the bottom of the home with no scrim, and every choice applies to the real home at once, which stays in sight above it. Wallpapers opens from the zoomed-out pages; Settings there opens Medra's own Ajustes, whose first group, Inicio, holds Show dock and Medra page as switches and opens the two panels (Icons and theme, Wallpaper). The gear at the top of the Medra page opens the same Ajustes, so there is one way into them. A choice shows what it is: a wallpaper is a swatch of itself, an icon style is drawn with two of the person's apps, light and dark are small homes. Chosen is a tone round the picture. Done is the one strong tone; Back, Home and a tap on the home close it too.
- **Wallpaper.** Plain (the surface tone), one of a few wallpapers drawn by a shader (curtains of light, a mesh of colour, a silk of folded noise, with a fine grain), or a photo picked with the system's photo picker. None of the drawn ones is violet: the violet aurora still means an agent is working, so a wallpaper never takes its colour. They move so slowly that they do not pull the eye, and stand still with less motion. A bright one puts the blocks, dock and bar on glass as a photo does, and any of them fades toward the surface tone with Dim instead of a dark scrim.
- **Every piece of the home is a widget** (decided 2026-10-28). The greeting, the Ask field, Tu día, your agents and recent conversations are Medra's default widgets, written in free HTML and drawn live like any app's widget, so the person changes any of them by talking. A widget may have no background: the greeting is plain words over the wallpaper. A widget with no app behind it does nothing when tapped, or opens the chat over the screen, as its `tap` says; one with an app opens it. Holding one shows Change by talking and Remove, with its handles. The widget picker lists Medra's own first (the ones with no app, then the "while you were away" and apps blocks Medra still draws), then one group per app with each of its widgets, so an app with two shows both; a Medra app's popup offers its widgets that are not on the home first, as an app's shortcuts. A home kept from before turned each block into its widget in the same cell and size.
- **The Medra page, left of the first page** (decided 2026-10-28, made minimal and horizontal the same day; `docs/mockups/interactions/medra-page.html`). A place to manage Medra, as Google Discover or Samsung Free sit on Android: a swipe right on the first page pulls it in, and a swipe left, Back or Home puts it away; the page dots start with a hollow dot that marks it. At its top only a search tray over everything on it and a round gear that opens Medra's settings. Then a row per kind that slides sideways, flat with no cards, each under its name with "Ver más" at the right of that header, which opens the full screen of that kind: Conversaciones (each a title on up to two lines and when, with a thin line between them, ending in "+ Nueva" in a quiet dashed outline, which starts a conversation), Agentes (each face over its name; the face is the state, so the working one breathes violet), Rutinas (the name and when it wakes next, or "en pausa" dimmed) and Apps de Medra (each icon over its name). Each row shows its first few, as many as the settings say. A swipe left that a row cannot take, at its end or too short to slide, puts the page away. Searching leaves only what matches in each row, with "Ver más" only where more match. The dock is not on this page: it fades as the page comes in, with the finger and on the page's curve, and is back on the home, while the page's tone fills its room; the three buttons stay. It is not a page of the home: zoomed out it is not among the cards, nothing can be put on it and it cannot be removed; "Página de Medra" in Inicio turns it off. The Conversations and Agents widgets end in "Ver todo", which opens it (or the full list while it is off), and the drawer's search also lists conversations and agents by name under the apps, as plain rows.
- **An app routines fill** (Tu día) draws its own states: current with "Actualizado a las 07:30", past its time dimmed with "De esta mañana", then the line that says when it is written next. The phone adds one quiet line at its bottom only when there is something to do: Escribiendo… while a refresh runs, Reintentar after a run failed, and, for a refresh asked after its time, "Ya pasó su hora. ¿Lo escribo ahora?" with Escribir ahora and Esperar.

## Settings and standard controls

Settings and editors use the standard control for each kind of value, drawn in Medra's tones. A control that is new to the person has to be learned, so a custom one is there only when a standard one cannot show the value. Taken from Android's settings pattern, Material 3, Apple's HIG and Nielsen Norman Group (sources at the end).

| Need | Control | Avoid |
|---|---|---|
| On or off, applied at once | A switch at the end of the row; the whole row toggles it | A switch that waits for Save; a checkbox outside a list of several |
| One of 2 to 4 short options | A single-choice segmented button, one row, equal widths | Pills that wrap onto a second line |
| One of 5 to 7, or longer words | The row shows the value; a tap opens the options as a list with the chosen one marked, in place or in a menu | A row of chips |
| One of many (languages, time zones) | A picker with search (`SearchPicker`) | A long menu to scroll |
| Several of a few | Checkboxes, or a switch per item | A segmented button |
| A rough amount in a range | A slider with its value shown | A slider for an exact number |
| An exact small number | A stepper with its bounds, or a number field | A slider |
| Free text | A tray field with its label above it | A placeholder as the only label |
| A time or a date | The row shows it; a tap opens the time or date picker, with typing allowed | Arrows that step through the day |
| An app, a contact, a place, a photo | The system picker where there is one; otherwise `SearchPicker` | A free text field |
| Something that cannot be undone | `ConfirmButton` in the danger tone, naming what goes | A dialog that asks "Are you sure?" |
| Something that can be undone | Do it, then offer Undo in a toast | A confirmation |

**The row.** An icon at the start only where it helps find the row (the first level of Ajustes). The name, short, with the key word first and no verb such as "Set" or "Change". Under it, one line with the current value or state, in grey. At the end, the control (a switch) or a chevron when it opens something. At least 48 dp tall. A description is not a paragraph under every row: when the name and the value are not enough, it shows once the row is open.

**Grouping.**
- Small groups of related rows, each under a short heading, in one tone block per group, not a box per row.
- The most used settings go first. A screen with more than about 15 rows splits into sub-screens, and the row that opens one carries the same words as its title.
- A setting that depends on another sits below it, dimmed, with a line that says why.
- Avanzado is the last row of its screen and opens a sub-screen or unfolds in place. It never splits one choice between two places.
- The search at the top of Ajustes finds every setting, including the server's, by its words.

**Where a change happens.**
- A choice of a few unfolds inside its own row (an object changes in place).
- A group of settings, or one setting with a long explanation, opens a sub-screen.
- A dialog is for a decision that has to be made now: a confirmation, or a time or date picker.
- A bottom sheet is for a tool used over what stays in sight, such as Customize on the home.
- A change applies at once and the row reads it back. An editor with several fields saves with the check in its header.

**Accessible.** Touch targets of at least 48 dp. Every icon button has a name for TalkBack, and a long press shows it as a tooltip. A choice says its state (`selected`, `Role.RadioButton`, `Role.Switch`). Chosen is a tone, and in a list of options a check marks it as well, so it does not rest on the tone alone.

**In the app.** Ajustes has six groups: Inicio (the home's switches and panels, first because the zoomed-out home's Settings opens here), Tú, Agentes, Conexiones, Avanzado and Acerca de (`SettingsSection` in `ui/settings/SettingsLogic.kt`). The rows and controls are shared, in `ui/settings/StandardControls.kt`: `SettingsGroup`, `SettingRow`, `SwitchSetting`, `ChoiceSetting`, `Segmented`, `CheckOption` and `TimeSetting`. One function, `choiceKindOf`, picks the control for a choice from the table above (a segmented button, a list that opens in its row with a check, or a picker with search). The pills, chips, hand-drawn switch and time arrows these rules replaced are gone (2026-10-25).

Sources: Android Developers, [Settings](https://developer.android.com/design/ui/mobile/guides/patterns/settings), [Segmented button](https://developer.android.com/develop/ui/compose/components/segmented-button) and [Make apps more accessible](https://developer.android.com/guide/topics/ui/accessibility/apps); [Material 3 components](https://m3.material.io/components); [Apple HIG, Pickers](https://developer.apple.com/design/human-interface-guidelines/pickers); Nielsen Norman Group, [Listboxes vs. dropdowns](https://www.nngroup.com/articles/listbox-dropdown/), [Toggle switch guidelines](https://www.nngroup.com/articles/toggle-switch-guidelines/), [Confirmation dialogs](https://www.nngroup.com/articles/confirmation-dialog/) and [Dropdowns](https://www.nngroup.com/articles/drop-down-menus/).

## Theming

This look is the default for Medra, designed for the product. Anyone can change it through tokens (color, type, radius, motion). Third-party apps keep whatever look they have.

## Where to see it

`docs/mockups/index.html` has five interactive scenes in this style. Open it in a browser. It is sample data only, not the product.
