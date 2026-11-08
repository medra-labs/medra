# An open home

Status: planned (2026-11-06). Steps 1 and the first half of 2 are built (2026-11-07, compiled and unit tested, not yet on a phone). It comes from Jose's wish that nothing on the home is rigid: the home is something that is built and improved, not a set of presets. The looks and the research behind it are kept outside the repository.

## The idea

The home is a composition that a person or an agent edits. Pieces go where they are put, in whatever size, with a grid that snaps only if the person wants it. The styles (material, icon treatment, type, colours taken from the wallpaper) are values kept in one place, and every piece reads them. A piece is not a fixed type in the app: it comes from a registry that the agent can add to, as it already does with apps and widgets. The craft rules that make an iPhone home feel cared for become advice that warns, never a lock.

Jose's point is freedom: everything can be customized and nothing is rigid, as on an iPhone, where people make very nice screens, each in a colour of its own. How far that reaches (the whole home, a page, a single piece) is not decided.

## What Jose added (2026-11-06)

- Groups: pieces can be grouped, not only apps in folders.
- A few more generic widgets that can be added by anyone, such as an image.
- Good UX: the depth stays half hidden. Someone who does not want to dig into customizing is not overwhelmed, and whoever wants more finds it one step further.
- The agent may arrange the home like it may do anything else on the phone, under the same permissions, but that is not the main idea. There is no agent made for it and it is not on by default.

## What exists today

Most of it, which is why nothing needs rewriting.

- A free grid of 4×6 cells with gaps, saved as `home/layout.json`, versioned and migrated (`HomeLayout.kt`, `HomeStore.kt`). Every piece is a `Placed` with row, column, width and height.
- An edit mode: drag, resize by cells, folders, stacks, pages, the dock, the wallpaper and the icon style (`HomeDrags.kt`, `CustomizePanel.kt`, `WidgetPicker.kt`).
- `HomeLook` for the style, about 40 home settings and the server's stylesheet (`medra.css`) that the free-form pieces read.
- A piece registry on the server: the catalogue of OpenUI pieces, `Sandbox`, `home.widgets`, and the agent's `app_make` for apps and widgets.
- Decisions that already point here: the home is pages and a free grid (2026-10-18, 2026-10-19), nothing on the home is fixed and every piece is a widget (2026-10-28).

## What is missing

1. The agent cannot compose the home. It makes apps and widgets and the person places them. A tool to place, move and remove pieces, validated by the server before it writes `layout.json`, closes that, under the permissions every tool has. It is a side door and not the main idea: there is no agent made for the home, and the tool is not allowed by default; the person grants it, to the agent they choose, like any other permission. Check first that `home.py` and `migrate_morning.py` do not already do part of it.
2. The style is split. The native pieces read `HomeLook` and the free-form ones read `medra.css`, so the colours taken from the wallpaper reach only the first. `HomeLook` has to be exposed as the `--medra-*` values of the stylesheet.
3. On the phone a piece is still a fixed type (`HomeItem`, `BlockKind`). A generic piece that points at any entry of the registry by its id avoids adding a type for each new kind.
4. Snapping is not optional. An offset inside a cell, with a setting, would let a piece sit between cells without replacing the grid.
5. There is no review. It would be a deterministic check of the layout, as `app_check` and `app_look` are for apps: overlaps, legibility over the wallpaper, how many things there are, the contrast. It only advises.

## Groups, generic pieces and how deep it goes

- A group is a piece that holds other pieces. Folders and stacks are two kinds of it today; the plan is to see whether one kind covers them and what else a group can hold.
- A generic widget is one that needs no app and no agent: an image from the phone's photos, a line of text, a clock, a counter. A couple of them are enough to start, with the image first.
- The depth is hidden by default. The home works with no editing; edit mode shows the basics; the rest (free placement, the style of a piece, groups) sits one step further, and the finest values live in settings for agents and for whoever looks for them, as the rest of the settings do. Nothing is asked of anyone who never opens it.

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
2. The generic piece, the groups and the first generic widgets, starting with the image.
3. Optional snapping and the review that advises.
4. The tool that lets the agent place pieces, as a side door under the usual permissions.
5. The other pieces from the list above, one batch each, each with its setting.

Each step has its settings with defaults and a test over every kind of piece. None of it needs the emulator before the last step.

## Built so far

- The home's look is offered to the free-form pieces as `--medra-*` values (`ui/home/SharedLook.kt`): the icon style, the tint when there is one, whether labels and large icons are on, and the kind of wallpaper. `SandboxDocument.wrap` adds them after the stylesheet and the app's own colour. Nothing in the stylesheet reads them yet, so no piece changes until one is written to use them. The look is still one for the whole home; reading it per page or per piece is not decided.
- The generic piece (`HomeItem.Generic`: a kind and named values, `ui/home/GenericPieces.kt`). A new kind is one entry in that registry with a view, a size, an icon and a name; the layout, the hold menu, resizing and the picker go through the one path. The image is the first kind: it is chosen with the system's photo picker (no permission), copied into the app smaller than the screen, and its file goes when no piece uses it. It sits in the picker's Medra group. The clock (the time, large, following the phone's 12 or 24 hour setting) and the text (the person's own words, asked for in a dialog) are the next two kinds; holding a text or an image offers Edit (the words again, or another picture); a text piece takes an optional `color` (`#RRGGBB`) and `align`. A group (`HomeItem.Group`) holds generic pieces and Medra's own: dropping one on another makes it, one shows at a time and a swipe changes it, the hold menu takes the shown one out, and one left alone is that piece again. It is separate from folders and stacks, so nothing already saved changes. The counter is a fourth kind: a tap adds one, Edit names it, hold offers to reset it. Still to do: whether folders and stacks become kinds of group.

## Step 4 worked out: how an agent places a piece (2026-11-08)

Checked first, as the plan asked: nothing on the server touches the home. `layout.json` lives on the phone only, and `HomeViewModel` holds the layout in memory without watching the file, so the server cannot write it and the phone cannot be changed behind the view model's back.

The path that fits is a phone action, as `phone_alarm` and the screen actions are (`tools/phone.py`, `phone/PhoneActions.kt`): a tool per verb, each with its own Siempre, Preguntar or Nunca, off until the person grants it.

- Server: `home_add` (a kind of generic piece, its words or name, optionally a page), `home_remove` (a piece by its name) and `home_move`, each a row in the table of phone actions with a question that says what will change ("Put a counter called Water on your home").
- Phone: a small bridge (`HomeCommands`) that the view model listens to, so the change goes through `HomeViewModel.change` like a person's. The answer is sent after the layout is read back: `{done, page, row, col}` or `{done: false, why}` (no room, unknown kind), so the agent is told the truth about what the person will see.
- Only generic pieces that need no file are offered (clock, text, counter); an image needs a photo the agent does not have.
- The review (step 3) runs on the result and its warnings travel back in the answer.

Order: the review first, then these actions, with a test on each side over the whole table of verbs.

## Asked for (2026-11-08): the phone organised in a good-looking way

Jose wants the phone to organise itself in a way that looks cared for, in the spirit of the Pinterest home screens, with a decorative image, apps grouped by function or by colour. It is the agent composing the home (step 4) with a goal of taste, so it comes after the actions that place pieces. What it needs, in order: the actions to place, move and group; grouping apps into folders by function or by colour (the folders exist); a decorative image piece or wallpaper chosen by the person; and the review, which already exists, to keep the result legible. The references stay outside the repository. It is optional and off by default, like the rest of the home's changes (feedback-home-changes-optional).

## Add-ons: one registry, four actions (2026-11-08)

Everything that can go on the home is an add-on, and the phone keeps one registry of them (`phone/HomeAddons.kt`, a `HomePlacer` each). An agent never learns each kind. It asks what exists, then places, moves or removes by id:

- `home_find` lists the add-ons, what each takes, the choices it has now (the widgets other apps offer) and what is on the home by a name that can be moved or taken off. Read-only.
- `home_place(addon, params)` puts one on the home at the first free place. The answer is given after the layout is read back, so it says what is really there, or why not (no match, several, no room, the person did not finish).
- `home_move(name, page?, row?, col?)` and `home_remove(name)` act on what has a name in `home_find`: what an agent put there, and another app's widget as "App: Widget" (a whole name wins, then the widget's own name, then the app's name when it has one). A picture the person chose, an app or a folder is never touched.

The add-ons today are `piece:clock`, `piece:text`, `piece:counter`, `image` (an https address the phone downloads and keeps) and `widget` (another app's widget, through the same placer the picker uses, so Android's permission and a widget's own settings still ask the person). A new add-on is a new placer in the registry: no new tool and no change on the server. Every call asks the person by default, as any tool does, and the general agent has the four.

When nothing the person asks for exists, `home_find` comes back without it, and the agent does what it does anywhere else: look in the library (`library_search`), build it (`app_make` for an app or a widget), or say it cannot. That order is the agent's, not code.

The `image` add-on takes either `url` or `source=pick`: with the second the phone opens the system's photo picker (no permission needed), the person chooses up to `agentImage.maxPicks` photos of their own, and each goes on the home as a piece. Photos are not attached to the conversation, because attachments are documents only. Still to do: a folder the person chooses (a persistent read permission for one folder), and nothing else is missing from the four verbs.
