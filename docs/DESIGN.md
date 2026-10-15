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

## Theming

This look is the default for Medra, designed for the product. Anyone can change it through tokens (color, type, radius, motion). Third-party apps keep whatever look they have.

## Where to see it

`docs/mockups/index.html` has five interactive scenes in this style. Open it in a browser. It is sample data only, not the product.
