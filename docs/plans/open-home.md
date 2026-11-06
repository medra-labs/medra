# An open home

Status: planned (2026-11-06). Nothing here is built. It comes from Jose's wish that nothing on the home is rigid: the home is something that is built and improved, not a set of presets. The looks and the research behind it are kept outside the repository.

## The idea

The home is a composition that a person or an agent edits. Pieces go where they are put, in whatever size, with a grid that snaps only if the person wants it. The styles (material, icon treatment, type, colours taken from the wallpaper) are values kept in one place, and every piece reads them. They cascade: a value set for the whole home, one set for a page that replaces it there, and one set for a single piece that replaces both. That is what lets each page have a look of its own, a forest green page, a black one, one with a single accent colour, as people make on their iPhones. A named set of values, a look, can be saved and applied to a page, and the agent can write one from a sentence. A piece is not a fixed type in the app: it comes from a registry that the agent can add to, as it already does with apps and widgets. The craft rules that make an iPhone home feel cared for become advice that warns, never a lock.

## What exists today

Most of it, which is why nothing needs rewriting.

- A free grid of 4×6 cells with gaps, saved as `home/layout.json`, versioned and migrated (`HomeLayout.kt`, `HomeStore.kt`). Every piece is a `Placed` with row, column, width and height.
- An edit mode: drag, resize by cells, folders, stacks, pages, the dock, the wallpaper and the icon style (`HomeDrags.kt`, `CustomizePanel.kt`, `WidgetPicker.kt`).
- `HomeLook` for the style, about 40 home settings and the server's stylesheet (`medra.css`) that the free-form pieces read.
- A piece registry on the server: the catalogue of OpenUI pieces, `Sandbox`, `home.widgets`, and the agent's `app_make` for apps and widgets.
- Decisions that already point here: the home is pages and a free grid (2026-10-18, 2026-10-19), nothing on the home is fixed and every piece is a widget (2026-10-28).

## What is missing

1. The agent cannot compose the home. It makes apps and widgets and the person places them. A tool to place, move and remove pieces, validated by the server before it writes `layout.json`, closes that. Check first that `home.py` and `migrate_morning.py` do not already do part of it.
2. The style is split, and it only has one level. The native pieces read `HomeLook` and the free-form ones read `medra.css`, so the colours taken from the wallpaper reach only the first. `HomeLook` has to be exposed as the `--medra-*` values of the stylesheet, and it has to be read per page and per piece, not only for the whole home (today `HomeLayout` holds one `look`). The craft rule of one icon treatment then applies to a page, not to the home.
3. On the phone a piece is still a fixed type (`HomeItem`, `BlockKind`). A generic piece that points at any entry of the registry by its id avoids adding a type for each new kind.
4. Snapping is not optional. An offset inside a cell, with a setting, would let a piece sit between cells without replacing the grid.
5. There is no review. It would be a deterministic check of the layout, as `app_check` and `app_look` are for apps: overlaps, legibility over the wallpaper, how many things there are, the contrast. It only advises.

## Pieces worth offering

Taken from what people build on iPhone homes with widgets, and marked as proposals for Jose to decide. Each one reads data Medra already has.

- A greeting and today block: the weather, the next alarm, what comes next and one line from the assistant, in a single piece.
- One dot-grid piece for the year, a habit or a life: the same component with a different count.
- A row of small pieces of the same size, with a ring and one figure each: water, sleep, battery, a habit, in one accent colour.
- A single note that is removed when done, which the assistant can put there when it comes up in a conversation.
- A material for any piece chosen once: solid, glass or none.
- Colours taken from the wallpaper for the accent and the text.

Music, photos, finance and screen time have no source yet (the media session, a chosen folder, a connector, the usage permission).

## Order

1. The shared style: expose `HomeLook` as stylesheet values (small, server and phone).
2. The generic piece and the tool that lets the agent place it.
3. Optional snapping and the review that advises.
4. The first pieces from the list above, one batch each, each with its setting.

Each step has its settings with defaults and a test over every kind of piece. None of it needs the emulator before the last step.
