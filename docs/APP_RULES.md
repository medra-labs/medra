# Rules for the apps Medra makes

The norms the app maker follows for every app, approved by Jose on 2026-10-23 from a page that showed each rule with an
example and its sources (Apple Human Interface Guidelines, Material 3, Android accessibility, NN/g, Laws of UX, WCAG
2.2). They are two layers: the visual system and the principles of use. What an app contains, which pattern it uses,
its colour, whether it uses photos or a form: the AI decides that for each app, inside these rules. Where
`docs/DESIGN.md` already decides something, DESIGN.md wins.

"Always" rules apply to every app; the others say when they apply.

## Visual system

1. **Type.** Few sizes and weights, each with its role (Medra's scale). One reading face. Always.
2. **Colour has a role or is not there.** Grey by default; a colour stands for something the screen says. Always.
3. **A hierarchy of strong tones.** Several strong tones may appear, but in order: the main action is the most
   prominent, and emphasised words may be strong but less so than the button. Always. *(Jose: not one strong tone per
   view, a hierarchy of them.)*
4. **Nothing is said with colour alone.** Also words, shape or position. Always.
5. **Enough contrast, in light and dark.** 4.5:1 for text, 3:1 for large text and what is not text; colours from
   tokens. Always.
6. **One radius scale, and nested radii fit** (inner = outer minus the padding). Always.
7. **Depth with tones, not shadows.** Floating things on a raised tone with a hairline; glass over colour. Always.
8. **Space groups things; boxes only where they help.** Always.
9. **Motion with the one curve, to explain what happened.** No bounce; what is tapped often does not animate; reduced
   motion respected. Always.
10. **One icon set, simple and named, and used generously.** Icons beside labels make a screen more visual and quicker
    to read; prefer an icon with its word over a word alone. Whenever there are icons. *(Jose: use more icons.)*
11. **Images sharp, not stretched, the same size per kind.** When the app shows photos, covers or pictures; whether it
    does is the AI's choice for the app.

## Principles of use

12. ~~One thing leads each screen~~ Dropped (Jose): hierarchy depends on the screen; a settings screen has nothing leading.
13. **What isn't needed now is out, or one step further.** Always.
14. **What can be tapped looks tappable, and what can't, doesn't.** Always.
15. **Touch targets of 48 dp, with room between them.** Always.
16. **Every gesture answers at once, where it happened.** Always.
17. **While loading, say what is happening.** When the app waits on something.
18. **An empty screen says what goes there and how to start.** When the app keeps things the person adds.
19. **Errors next to their cause, in plain words, with the way out**, keeping what was typed. Always.
20. **Undo rather than asking twice.** When the app lets something be deleted, emptied or reset.
21. **Ask little and well: choose before typing**, sensible defaults, visible labels; a form is right when the data
    calls for one. When the app collects data.
22. **Readable whole, also with large text.** Nothing important is cut; a fade instead of an ellipsis. Always.
23. **Consistency.** The same thing has the same name, place, colour and icon across the app. Always. *(Jose: colour and
    icon too.)*
24. **Ordinary charts, with a scale and one sentence that reads them.** When the app shows figures that compare or
    change over time.
25. **Plain words, a verb on every button.** Always.
26. **You always know where you are and how to go back.** When the app has more than one screen.
27. **Usable from the first tap.** A complex app may show a short guide the first time. *(Jose: unless it is complex.)*
28. **A widget is one idea read at a glance.** When the app offers a widget.
29. **Everything has a name for whoever can't see the screen** (TalkBack). Always.

## Added after the A/B of six apps (2026-10-23, Jose)

30. **What the app is for is obvious and one tap away** on the screen it opens with. Always.
31. **As many screens or sections as the content needs**; one screen is not a limit. When the app has more than one view
    of its data (today, the week, the history).
32. **No generic made-by-AI look**: titles in sentence case and the reading face, no all-caps, monospaced or
    letter-spaced headings, and glow, neon or gradients at most once, where they mean something. Always.

## Where Medra departs from the references

- Motion: no bounce, though Material 3 Expressive uses springs that overshoot.
- Overlays: glass, not a dark scrim.
- Loading: a status line, not grey placeholders (a skeleton only on a first load with nothing yet).
- Spending: a ring by category is fine (Jose's choice), though NN/g warns against donuts.
