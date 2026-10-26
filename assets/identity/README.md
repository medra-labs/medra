# Medra identity explorations

Ideas for how Medra looks and moves as a brand, tried on small pages before anything goes into the product. Nothing here changes the web app or the landing page.

## Contents

| File | What is in it |
| --- | --- |
| `direction.html` | The direction decided on 2026-10-26: the companion light, one family (Geist, solid), ASCII art as the one resource and its recipe, the image registers (violet haze, the Creation and the Wanderer, the new thing of each era, watercolour), text in images and the tone kept for video. Its images are in `direction/` |
| `brand.html` | The brand in one page: logo on each ground, the idea, colour, type, the agents' shapes, sample pieces (avatars, app icon, cover, link cards) and the rules. Light and dark |
| `export/` | The pieces of `brand.html` as files: the mark on light and dark, square and circle avatars, the app icon and favicon, GitHub and LinkedIn covers, three link cards and a square with the question. SVG in `svg/`, PNG in `png/`. Run `node export/build.mjs` to draw them again (needs a Chromium-based browser and ImageMagick) |
| `index.html` | First round: nine ideas built from the liquid logo, each one interactive. Click or hover the stages |
| ASCII treatment | A separate private repo, [medra-ascii](https://github.com/JoseEstevez520/medra-ascii): turns a chosen part of an image (clicked, cut out or drawn in ink) into violet ASCII characters, the rest left as it is. Used for the Renaissance + violet + ASCII direction |
| `exploration/` | Images from the brand explorations of 2026-10-26 that were kept |
| `video-ideas/` | Motion sketches for the launch video, with what was kept and dropped in its README |
| `field.html` | Five ways to use the field of drops as the brand texture: slow and large, dense and small, a liquid level, behind the landing hero, and one that follows what the agents are doing |

Open any of them in a browser. They need no server. All have a light/dark switch, and the tokens are the same as the web app (`--logo-a`, `--logo-b`, the warm greys, Geist).

## Where each idea stands

| Idea | Status |
| --- | --- |
| Aurora around the logo | Kept. A soft glow that appears only where an agent is |
| Aurora as presence at the edge | Kept. A light along the bottom edge of the screen while an agent is there |
| Grow into the page | Kept. A shape that becomes the next page, like a button that turns into its dialog |
| The loader | Kept. Three drops that merge and part |
| Field of drops | The direction for the brand texture. Tried behind the landing hero and taken out again, because the movement pulled attention away from the question. Better for empty states and quiet screens |
| Liquid page change, avatar with a bite, dripping edge, mark of an agent's edit | Not decided yet |
| Agent avatars (`agents.html`) | Kept, direction B (2026-10-19). Each agent is a flat violet variation of the logo's soft shape, with its own silhouette, tone and one detail, and two plain dot eyes. Motion shows its state, so there is no ring or dots beside it. Inspired by Grok Bot's avatars |

Tried and dropped:

- Agent avatars with no eyes (too far from a presence) and with expressive eyes with whites and brows (too far from the logo). Volume, gradients and a floor shadow were dropped too: the avatars are flat.
- The logo following the cursor, and the two shapes in three positions as a motif.
- The two shapes parting and coming back as a loop in the hero, and the logo with small drops budding off it. Both were distracting. The logo stays still.
- A switch with a tail, tabs with a stretching marker, a button that stretches out of a dot, a menu that pulls itself apart and a card that splits in two. They work, but they are interface components, not identity, and they belong in the component library.

## Rules the pieces follow

- Violet means an agent is present. No other brand colour.
- The mark is two companions, a large one and a small one. It is never a single ball.
- The liquid effect is the reason the logo has soft edges: shapes stretch, split and merge. It is used on purpose and not everywhere.
- Motion is slow and respects `prefers-reduced-motion`.

The brand section in `docs/DESIGN.md` has the rules these follow.
