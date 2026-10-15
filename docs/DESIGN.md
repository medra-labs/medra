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
- Color appears only where it means something (danger, local or remote).
- The screen keeps one visual language. Atmosphere, such as rain or night, lives inside the one piece that shows it and never tints the whole screen.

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
- **Less motion when asked.** With `prefers-reduced-motion` the travelling and the wipes are off.

## Brand

- **Shape.** The logo is two soft companions, a large one holding a small one, nearly round and with no eyes. That softness is the identity, and it repeats in the avatars of the agents, which each get their own soft shape.
- **Violet means an agent is here.** The violet of the logo, `#7c5cf0` and its light tint, marks where an agent is present: the logo, the ring around an agent that is working, the aurora while something runs in the background, the point that says where the project stands and the highlight on a line of memory that changed. Whatever is violet has an agent behind it. Everything else stays neutral, so the violet is never decoration.
- **No other accent.** There is no second brand colour. State colours (ok, warning, danger, local, remote) keep their own meaning and are not part of the brand.
- **Motion.** The brand moves like the rest of the interface: a shape changes in place, with one curve and no bounce. A logo that animates by itself was tried on the landing and dropped, because it read as a gimmick.
- **Explorations.** Ideas that were tried, kept or dropped live in `assets/identity/`, with the reason for each. Open `index.html` there to see them.

## Theming

This look is the default for Medra, designed for the product. Anyone can change it through tokens (color, type, radius, motion). Third-party apps keep whatever look they have.

## Where to see it

`docs/mockups/index.html` has five interactive scenes in this style. Open it in a browser. It is sample data only, not the product.
