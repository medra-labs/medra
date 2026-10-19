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

## Color

Grey is the default. A color is there because it stands for something, and the screen says what, with a legend, a label or the words beside it. There are five kinds and no others.

- **Outcome.** Ok, warning and danger: what went well, what needs care, what went wrong. Nothing else takes these colors.
- **Accent.** What you can act on, or where you are. It may be a neutral grey.
- **Agent.** The violet. An agent is here, or changed this.
- **Place.** Local and remote, as already used for where a model runs.
- **Data.** A color that encodes a value or a category in a bar, a ring or a chart. It follows the three rules below.

Colors in data:

1. **An amount is one hue in steps.** More is stronger. Never a rainbow.
2. **A measure against a target or a limit is a scale from danger through warning to ok.** Hours slept against the goal, a price against a budget, a day's load against what fits. It is one continuous scale of four calm stops (a coral, a soft orange, a gold and a sage-emerald), mixed in a perceptual color space so no step turns neon or muddy, and never a pure lime or a pure red. The same scale serves hours slept, a rating, the better of two things and the free times of a day, and it is drawn near the chart with its end points written on it.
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
- The back arrow is at the top left, with no fill.
- A new answer opens at its first line, with the person's message just above it. The thread ends where the answer ends: there is no empty room to scroll into below it, so a short answer sits where it falls.
- A reply is text, a screen made for the request, or both. A screen sits between two stretches of text, and the text around it stays text.
- What you tap inside a screen changes that screen where it is. A film, a place or a glove opens a full page, made when you tap it.
- No button asks whether to continue. The person answers by writing.
- A message is written in the bar and sent, and it is simply there in the thread as a bubble: it does not fly up from the bar, as in elastic-ui's chat. A suggestion that is tapped becomes the message the same way. Then a line of status shows, the agent's text arrives a word at a time, and the pieces come into focus one after another.
- An offer is a card at the end of an answer, with two answers: "Make it" and "Not now". It can be a skill, a mini-app made from a template or a connection, and it says what it reads and what it unlocks. An offer that is turned down is not repeated unless the person asks.
- The bar is a text field with the microphone inside it. The suggestions under an answer ("What's next?") can be turned off.

## Free-form parts

A screen is catalogue pieces first. A `Sandbox` part is for what no piece can draw, and it follows the same rules:
Medra's tones and the one curve by default (it gets them as CSS variables), violet only for an agent, motion that
explains and stops when the person asks for less, and a `title` that says what it is for people who cannot see it. It
may go further than the pieces (an animated sky, text that appears over time, its own drawing); the brand is the
default, never a cap. See `docs/SANDBOX.md`.

## Type

Five sizes: 28, 20, 16, 14 and 12. Three weights: 400 to read, 500 to act, 600 to announce. One thing leads on each screen. Sentence case, no decorative capitals.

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

- **Shape.** The logo is two soft companions, a large one holding a small one, nearly round and with no eyes. That softness is the identity. The avatars of the agents are plain circles: each agent has a name and an icon for what it does, such as a fist for boxing, a calendar for planning or a brush for painting. An agent can also have an image. A letter is never its face.
- **Violet means an agent is here.** The violet of the logo, `#7c5cf0` and its light tint, marks where an agent is present: the logo, the ring around an agent that is working, the aurora while something runs in the background, the point that says where the project stands and the highlight on a line of memory that changed. Whatever is violet has an agent behind it. Everything else stays neutral, so the violet is never decoration.
- **No other accent.** There is no second brand colour. State colours (ok, warning, danger, local, remote) keep their own meaning and are not part of the brand.
- **Motion.** The brand moves like the rest of the interface: a shape changes in place, with one curve and no bounce. A logo that animates by itself was tried on the landing and dropped, because it read as a gimmick.
- **Explorations.** Ideas that were tried, kept or dropped live in `assets/identity/`, with the reason for each. Open `index.html` there to see them.

## Theming

This look is the default for Medra, designed for the product. Anyone can change it through tokens (color, type, radius, motion). Third-party apps keep whatever look they have.

## Where to see it

`docs/mockups/index.html` has five interactive scenes in this style. Open it in a browser. It is sample data only, not the product.
