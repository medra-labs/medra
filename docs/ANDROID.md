# Android setup

What you need to build and run the Android app on Linux, and how an agent drives it.

## Set up

You need Linux x86_64, Java 17 or newer, `curl` and a working `/dev/kvm` for the emulator.

```bash
scripts/setup-android.sh
```

It installs Google's [Android CLI](https://developer.android.com/tools/agents) in `~/.local/bin`, the SDK packages in `~/Android/Sdk`, one emulator (`medium_phone`) and the official [Android skills](https://github.com/android/skills) for Claude Code. It needs no root and can be run again: whatever is installed is skipped. The packages it installs are listed at the top of the script.

The Android CLI sends usage data unless a command gets `--no-metrics`. The script passes it, and so should anything else that runs `android`.

## Daily use

```bash
android emulator start medium_phone     # boots the emulator
android create --list                   # project templates
android run --apks=app-debug.apk        # installs and launches a built app
android screen capture --output=a.png   # a screenshot of the device
android layout                          # the UI tree of what is on screen
android input tap <selector>            # taps the element that matches; swipe, text and key work too
android docs search "navigation 3"      # official docs, for agents and for people
android emulator stop medium_phone
```

The app builds with Gradle (`./gradlew assembleDebug` inside `apps/android`), which makes the APK for `android run`. The Gradle project is not part of pnpm.

To compare the agents' avatars with `assets/identity/agents-logo.html`, build with `-PmedraAvatarGallery` and open `dev.medra.app.gallery.AvatarGalleryActivity` (`--ez dark true`, `--ez still true`, `--ei page 1`): every agent at 112, 40, 28 and 20 dp on the page's card colours, and Medra in each state.

## The server: developing, deploying, updating

The app talks to one server, the person's own (`docs/SELF-HOSTING.md`), through one component, `data/Connection.kt`.

- **Where it is.** A real phone has no address built in: the first time, "Connect with your Medra" asks for it, by the QR
  that `python -m medra.pair` prints on the server or by typing the address and code. The address and the device token are
  kept encrypted (`ServerStore`, a key in the Android Keystore); "Your Medra" in Ajustes, Conexiones, shows them and
  disconnects. A
  debug build on the emulator starts on the development backend, `http://10.0.2.2:8000`; `-PmedraBackend=<url>` gives a
  debug build another starting address. Pairing always wins over the starting address.
- **Dev and real data never mix.** Develop on the emulator against the backend on this computer
  (`cd services && uv run uvicorn medra.server:create_app --factory --port 8000`). The phone pairs with the person's own
  server (Jose's is brainserver) and never sees the development one.
- **What the person sees.** `Connection` probes `GET /devices/me`, re-probes when the network changes
  (`registerDefaultNetworkCallback`) and, while the server cannot be reached, after 2, 4, 8 ... up to 60 seconds
  (`ConnectionSettings`). Its state is one line under the status bar on every screen: "No internet connection · Network
  settings", "Tailscale is off ... · Open Tailscale" (only for a tailnet address), "Your Medra is not answering · Retry" or
  "Your Medra no longer lets this phone in · Connect again". When the server is back the home, Agents & apps
  and an app page read again by themselves; a chat message that failed says the same reason and is sent again with Retry.
  Widgets keep their snapshot and say "Offline · updated at ...".
- **Offline.** Every call goes through `Connection.request`, which asks one rule (`offlineRule`, `data/Offline.kt`). The
  reads the screens show are kept in `noBackupFilesDir/kept` and given back while the server cannot be reached, so every
  screen shows what it last had under the line. The signals' batch and lines written while a turn works wait on the phone;
  anything else the person asks for is not done, and a toast says so. When `GET /devices/me` gives a new `data_epoch` (the
  server forgot everything), the phone deletes its conversations and kept reads and keeps its pairing (`ServerEpoch`).
- **Versions.** `versionCode` is the git commit count and `versionName` the commit's date and short hash
  (`-PmedraVersionCode` and `-PmedraVersionName` override them). Every build, debug or release, is signed with this
  computer's `~/.android/debug.keystore` (`-PmedraDebugKeystore` names another), so a newer build installs over the last one.
- **Deploying and updating the phone.** `deploy/brainserver/deploy.sh` builds the release APK (not debuggable, so it starts
  and scrolls faster; `MEDRA_APK_VARIANT=debug` hands out the debug one), copies the server, starts it,
  and puts the APK with its version file in the server's `data/app/`. The app asks `GET /app/latest` when it starts and once
  a day (`UpdateSettings`), shows "There is a new version · Update", downloads the APK, checks its SHA-256 and opens the
  system installer (`PackageInstaller` session). A download that breaks off, or comes shorter than the size the server
  announced, is picked up with a `Range` request (guarded by `If-Range` on the ETag) up to `downloadAttempts` times;
  a file that arrives whole in one go and does not match fails at once, and is never kept. The first time, Android asks to allow installs from Medra; the line says
  so and opens that setting. No cable after the first install.
- **Checking it on the emulator.** Turn the network off with `adb shell svc wifi disable; adb shell svc data disable` and
  on again with `enable`: the line comes and goes by itself. To try an update, serve a build with a higher
  `-PmedraVersionCode` from a backend's `data/app/`. The emulator's Play package verifier blocks installs from apps
  (`INSTALL_FAILED_VERIFICATION_FAILURE`); turn it off there with `adb shell settings put global package_verifier_enable 0`.

## Questions while away

A turn runs on the server, so it may ask the person something while they are on another screen, in another app or with
the phone locked. `questions/QuestionWatch.kt` turns that into a notification: "Medra is asking you" with what it asks
("Make an app") and its details, which opens the conversation at the question. It goes away while the person looks at
that conversation, and for good once the question is answered anywhere (this phone, another one) or the run ends.

- **Which runs.** A run started from this phone, or one that is still working when the person leaves its conversation, is
  kept in `medra_questions` (its conversation, its agent's name and where the run starts in the log) until its log says
  it ended.
- **No push.** While Medra runs, the run's log is followed over the connection it already has, as the conversation does.
  In the background a WorkManager pass (`QuestionWorker`, network required) reads the log, follows a working run for up to
  `followMinutes` (9) and hands over to the next pass `nextPassSeconds` (30) later. Once every run left only waits on a
  question already shown, a pass comes every `answeredCheckMinutes` (15) to see whether it was answered. All of it is in
  `QuestionSettings`. Android freezes Medra soon after it goes to the background, so a question answered on another
  device while Medra is away goes from this phone at the next pass (up to 15 minutes), or at once when Medra comes to the
  front, which reads every watched run again. The same passes fetch agents' notifications (next section); the optional
  UnifiedPush push wakes those, not questions yet.
- **Permission.** On Android 13 and later the phone asks for notifications once, with the system's dialog, the first time
  an agent asks something in a conversation. Without the permission nothing is posted, and the question stays in the
  conversation as always.
- **Checking it on the emulator.** Start a turn that asks (the stand-in model's app script), go to the home before
  answering, and the notification shows; open it, or answer from another conversation screen, and it goes.

## Notifications from agents

An agent, or a routine's run, can send the person a notification (`notify` on the server, `services/README.md`,
"Notifications"). `notifications/AgentNotices.kt` shows them.

- **Fetching.** `NoticeInbox.check` asks `GET /notifications/pending` over the one connection, posts what this phone has
  not shown, remembers the ids (`medra_notices`, the last `rememberShown`) and tells the server with
  `POST /notifications/delivered`, so a notification is shown once on each phone even when the server did not hear the
  first time. While Medra is in front it asks every `foregroundSeconds` (60). In the background the same WorkManager pass
  that follows questions (`QuestionWorker`) fetches first and then comes again every `backgroundMinutes` (15), sooner while
  a run works; `nextPassSeconds` picks the sooner of the two. All of it is in `NoticeSettings`.
- **What shows.** "Agent · title" with the line under it, Medra's icon, on the channel "From your agents" or, for a quiet
  one, "From your agents, quietly" (no sound). A tap goes through `tapOf`, one function over every kind: a conversation
  opens in the chat (the same extra a question uses), an app in its own task (`AppLaunch.intent`) and anything else the
  home (`medra://today`).
- **Permission.** Without permission to post nothing is fetched as shown: it waits on the server, for up to
  `notify_deliver_hours`, until the person allows it. The phone asks once, the first time an agent asks something in a
  conversation or the first time an agent's routines are opened.
- **Muting.** The bell on an agent's card in Agents & apps mutes it (`POST /agents/{id}/notifications`); the bell is
  struck through and the card says "Notifications muted". A muted agent's notifications are held and logged on the
  server, and a conversation shows "Not sent: you muted this agent" on the card for the call.
- **Everything that notifies, in one place.** "Notificaciones" in Ajustes (`ui/notifications/NotificationsScreen.kt`)
  lists what `GET /notifications/sources` returns, by kind, with a switch each, and shows what the server answered. The
  phone follows the app reminders listed there (`NoticeSources.follow`), and adds the reminders it keeps for apps the server
  no longer has as "Solo en este móvil". After any switch, `localStep` (one rule over every kind, with a table test)
  schedules or cancels the app's reminder on the phone; routines and agents need nothing here.
- **"Silenciar esto".** Every agent notification with a `source`, and every app reminder, carries the action. It runs
  `NoticeSources.switch` in a receiver (`notifications/Silence.kt`) and replaces the notification with the answer read back:
  "Silenciado: …" for `silencedSeconds` (8), or why it could not, until dismissed.
- **Instant, optional.** When the server has a push server (`GET /notifications/push`) and a UnifiedPush distributor such
  as ntfy is installed, Medra registers with it when it comes to the front (`notifications/Push.kt`, the
  `org.unifiedpush.android:connector` library) and gives the server its address. A push carries no words; it only makes
  the phone fetch at once (`MedraPushService`). With no push server or no distributor nothing changes.
- **Tests.** `AgentNoticesTest`: every kind of tap, each notification once, nothing taken without permission, the two
  channels and their intents, the next pass, and the server's JSON.

## Medra as the home screen

The app declares itself as a home screen. On the emulator, set it with:

```bash
adb shell cmd package set-home-activity dev.medra.app/.MainActivity
adb shell input keyevent KEYCODE_HOME
```

On a real phone the person picks it in the system settings, under default apps, so it stays their choice. Whether Medra shows the apps is a setting in `HomeSettings`.

## The home

The home is Medra's own home, the same whether Medra is the phone's launcher or opened as an app: pages of a free grid you swipe through, with dots under them. Any cell holds an app, a folder, a widget, a stack of widgets, one of Medra's widgets (`HomeItem.Piece`) or one of the two blocks Medra still draws itself (its apps, and while you were away), and empty cells stay empty. The first page starts with the greeting, Tu día (two rows), your agents, while you were away and recent conversations; the apps come after. The Ask widget is in the widget picker: Medra's field opens by holding Home. Nothing is fixed. The dock sits under the pages and folds away in a conversation as before. The code is in `ui/home`; why it looks the way it does is in `DESIGN.md`, "The home, made your own".

- **Where things are kept.** `HomeLayout` (version 3) is the pages, each a list of `Placed` items (an item with its row, column, width and height), the dock, the apps the home has already seen, the grid's columns and rows, and the look (`HomeLook`: icon style, tint, large icons, names, wallpaper, photo, dim). It is one JSON file, `files/home/layout.json`, written whole after every change by `JsonHomeStore`. A file of the first version (pages as lists of items, Today apart) is read and brought over by `migrate`: Today becomes the first page of blocks and each old page keeps its order, row by row. The old file is kept beside it as `layout.v1.json`. A file of version 2 still has Medra's old blocks: the first time `GET /widgets` answers, `movedToWidgets` turns each into the server's widget for it (`home[]`, by key: greeting, ask, day, agents, recent) in the same cell and size, drops one the server no longer has, and turns a system widget Medra now draws itself (an app's written widget, the old Ask and day widgets) into that widget; the file before it is kept as `layout.v2.json`. A new home is laid out the same way, from `firstPage`'s blocks. `HomePiecesTest` walks every kind. A file that cannot be read is ignored and the home starts over.
- **The grid.** `HomeLayout.kt` holds all of it and has no Android in it, so it is tested on the JVM (`HomeGridTest`, `HomeLayoutTest`). `place` puts an item at the first free place with room, on the first page that has one. `moveTo` puts an item at a cell; what it lands on steps aside to the nearest free place in reading order, and when there is no room nothing moves. `resize` grows an item in place (it shifts left or up to stay inside) within its range. `merge` makes a folder of two icons or a stack of two widgets. A folder or a stack left with one thing becomes that thing. `fitGrid` places again only what no longer fits when the grid gets smaller.
- **What is installed.** The home reads the installed apps when it starts, when Medra comes to the front and when the system says a package came or went. An app that is gone leaves the pages and its folder, one that is new goes to the first free place, and one you took off the home does not come back by itself (it stays in the drawer). A widget whose id the system no longer has leaves too, and its stack with it.
- **Apps agents make.** Every way one is made, changed or deleted on the phone tells `AppChanges` (`AppChange.made`, `changed`, `deleted`): an app event in a conversation's log or an offer made (`appChangeOf`), its page, its widget's button, and `AppLocal` when the server no longer has it. The home follows each one (`HomeViewModel.follow`) by reading the server's list again, and reads it too when Medra comes to the front, when the server is back and when a screen above the home closes, so what was made on the server with no phone in the loop shows as well. A new app goes on the home by itself at the first free place of the last page, or on a new page when that one is full, as a new install does on a launcher (`placeAtEnd`, `HomeSettings.placeNewMedraApps`, on by default). The layout keeps the ids it has seen (`knownMinis`): one you took off the home stays off, and the first time the list is read every app on it counts as seen, so nothing made before fills the home. An app the server no longer lists is forgotten, so one made again under its id is new. `NewMedraAppsTest` runs every way through the home.
- **Holding, as on One UI.** One rule, `holdOf` in `HoldLogic.kt`, says what holding does for every kind (app, Medra app, shortcut, folder, widget, stack, block, Medra widget, empty background) and every place (a page, the dock, the drawer), tested over the whole table in `HoldTableTest`; `heldMenuOf` builds the popup from it for every place, drawn by `AnchoredMenuLayer` with rows on top and a row of buttons (icon over name) under them. The empty background zooms the pages out. An installed app shows its own shortcuts first (`AppShortcuts`, through `LauncherApps`, which only answers the phone's launcher: while Medra is not the home screen there are none; holding one pins it on the home as a `HomeItem.Shortcut`), then Select and Remove from home on a page, Take out of the dock in the dock, Add or Remove in the drawer, and App info and Uninstall (a Medra app has neither, and no shortcuts). A widget: Remove, Widget settings when it can be set again (`widgetSettingsOf`, Android 9's reconfigurable widgets), Add to the phone's home screen when Medra is not the launcher, and its resize frame. A stack: Rotate by time of day and Take this widget out as rows, Remove, and its frame. A block: Remove and its frame. One of Medra's widgets: Change by talking (the chat over the screen, with its app in context), Remove and its frame. A Medra app with widgets that are not on the home leads its popup with them, one row each. A folder: Select and Remove folder. Moving the finger from the hold closes the popup and drags the item.
- **Uninstalling.** Medra asks the system with `ACTION_UNINSTALL_PACKAGE` and reads its answer. The manifest needs `REQUEST_DELETE_PACKAGES`: without it the system's uninstaller closes at once and nothing happens, which is what the first version did. When the app is gone the home and the drawer are read again and a toast says so; if the system could not remove it, a toast says that.
- **Moving things.** Anything held and moved is dragged; the place it would land is a plain tone and what is there steps aside. Held over another app's middle for a moment, it makes a folder; a widget held over a widget makes a stack. Hold it at the screen edge and the page turns; past the last page there is one empty page to start a new one on. Let go over the dock, an app or a folder goes in at that place. A held widget or block keeps a frame with a handle in the middle of each edge until a tap elsewhere or Back: a handle moves its edge cell by cell, the opposite edge staying (`edgeResized`, `resizeTo`). For TalkBack, every item has Move up, down, left and right, Make wider, narrower, taller and shorter when it can be resized, and Remove.
- **The zoomed-out pages.** Holding the background zooms the pages out (`overviewScale`, `overviewPivotY`, `overviewGapDp` in `HomeSettings`): each page is a card you can swipe through, with a remove button over it (a page with things on it asks first, `ConfirmButton`) and a "+" after the last that adds an empty page. A page held there is picked up and moves one place each time it is dragged `pageMoveShare` of a page's width. Under the pages: Wallpapers, Widgets and Settings. A tap on a page, Back or Home goes back to it; the dock steps aside meanwhile. `OverviewUiTest` checks it on the real `HomeScreen`.
- **Select.** From an icon's popup, as on One UI: icons take a ring at their corner, a tap chooses one, and a bar at the bottom offers Create folder (`group`, at the first one's place) and Remove from home. Back or the bar's close ends it.
- **Adding.** Everything put on the pages goes through one function, `HomeLayout.addItem`: the drawer's Add to home and a drag out of the drawer, the widget picker, an app's shortcut, Medra's own apps and a new install. An app already on the home is moved to where it is dropped, never drawn twice. `HomeEditTest` runs every kind (phone app, Medra app, shortcut, widget, block) through it. In the drawer, holding an app shows its popup and moving the finger drags it out: the drawer goes and the app follows the finger onto a page or the dock (`HomeDrags`, followed over the whole window by `followHomeDrags`).
- **The widget picker.** Widgets in the zoomed-out view opens it (`WidgetPicker.kt`): a search at the top, then a list of apps with how many widgets each has, Medra first (its widgets with no app of their own, the blocks it still draws, and the template widgets of its apps), then one group per Medra app with each of its widgets not on the home, then every other app's in the order of their names, as the system lists them (`otherWidgetGroups`). A tap opens an app to its widgets, each drawn from its own preview with its size; a tap on one puts it on the page you were on, through the system's bind dialog for other apps.
- **The dock.** It holds any app, installed or Medra's, or a folder: `dock` keeps the order by id, and `dockHeld` the items that are not installed apps. Drag an icon into it, along it to reorder, or out onto a page; holding one shows the same popup with Take out of the dock. Show dock in the home's Settings hides it (`HomeLook.dock`, on by default), and the pages take its room. How many it holds is `dockSize`.
- **Folders and stacks.** A folder opens in place over the home, with its name in a tray you can type into and two small actions under each app: take it out of the folder, or off the home. A stack swipes up and down between its widgets, with dots at its side; a swipe up on it does not pull the drawer. With rotation on, the day is split evenly between its widgets by the hour.
- **Wallpapers and the home's Settings.** A compact panel at the bottom of the home (`CustomizePanel.kt`), with no scrim, opened from the zoomed-out pages: every choice is applied to the real home at once, and the home stays in sight above it. The zoomed-out view steps back while it is open and comes back when it closes; Done, Back, Home or a tap on the home close it. Wallpapers shows the wallpaper; Settings shows Show dock, then Icons and Theme as tabs. Wallpaper: Plain, the drawn wallpapers of `WallpaperSettings` as swatches of themselves, and Photo (the system's photo picker, no permission, copied into Medra); a drawn wallpaper has Dim (`veil`) and Slow movement (`drift`, hidden with less motion), a photo has Dim and Choose another photo. A slider shows on the home while it moves and is written when it is let go. Icons: as they come, Dark, Tinted (six calm tints, neutral first, no violet) or Clear, each drawn with two of the person's own apps; Dark, Tinted and Clear draw each app's one-colour themed icon on a tile, and an app without one is drawn grey through the same colour; large icons hide the names. Theme: as the phone (the default, `ThemeSettings`), light or dark, kept by `ThemeStore` and read by every screen through `LocalTheme`. Over a photo, and over a drawn wallpaper whose preset asks for `glass`, the blocks Medra still draws, the page dots, the dock and Medra's bar sit on glass (`glassAlpha`, `glassHairlineAlpha`). The wallpaper is behind the dock and the bar too, and fades when a screen covers the home.
- **Drawn wallpapers.** `ui/home/WallpaperShader.kt` is the shader of `assets/identity/wallpapers.html` in AGSL, drawn with a `RuntimeShader` in a `ShaderBrush` on Android 13 and later and as a still gradient of the same colours before. `WallpaperSettings` holds the presets as data (id, names by language, kind, four colours for dark and four for light, a seed and `glass`), how many times a second a moving one is drawn (`fps`, 20), the share of the pixels it is worked out at (`resolution`, 0.5), its speed and its grain. Time runs on the frame clock only while Medra is resumed; still, the wallpaper is drawn once and never again.
- **Agents' avatars.** `ui/agents/AgentAvatar.kt` draws them on a Canvas from `AvatarSettings`; the variation and the state mapping are plain functions in `AvatarLogic.kt` and `ui/chat/ChatAvatar.kt`, tested on the JVM. On the home, holding an avatar shows one line (working, paused, what it last said or its role); the block's own hold menu leaves that touch alone (`HoldClaim`). With the system's animations off, nothing loops.
- **The Medra page.** Left of the first page, as Google Discover or Samsung Free (`ui/home/MedraPage.kt`). `MedraPageHost` wraps the home: what the first page's pager cannot take of a swipe right reaches it through nested scroll and pulls the page in with the finger, a swipe left on the page, Back or Home (`goHome`) puts it away, and it settles by speed or by `settleShare`. It is off while the home is zoomed out or icons are chosen, so it is never one of the home's pages. The page is a side menu: a search tray and Nueva conversación, one group of plain rows per kind (`PageRow`, which the drawer uses too), and the person's row at its foot, which opens Medra's settings; `medraPageSections` decides what each kind shows and what a search leaves, `targetOf` where a tap goes and `seeAllOf` where "Ver más" goes (Conversations; Agents & apps for agents and apps; one agent's routines when every routine is that agent's, else Agents & apps). `MedraIndex` reads the conversations, the agents, every agent's routines and the person's name when the page comes into sight and when the drawer opens. `medra.open({kind: "medra", section})` (the Ver todo of the Conversations and Agents widgets) opens it, or the section's full screen while it is off (`medraPageOpen`). The drawer's search adds conversations and agents under the apps (`drawerFinds`). Settings in `MedraPageSettings` (`HomeSettings.medraPage`); the person's switch is `HomeLook.medraPage`, null until chosen. Tests: `MedraPageLogicTest`, `MedraPageSwipeTest`, `MedraPageUiTest`.
- **Medra's places.** Medra's Ajustes opens from one function (`openSettings` in `Navigation.kt`): the person's row of the Medra page, Settings in the zoomed-out home, a link, and the bar when its button is put back (`BarSettings.buttons`).
- **Ajustes.** One screen with everything (`ui/settings/SettingsScreen.kt`), in six groups (`SettingsSection`):
  - Inicio: Mostrar dock and Página de Medra (switches, `HomeSwitch`, applied to the look at once), Iconos y tema and Fondo de pantalla (the home's two panels).
  - Tú: Personalización, Lo que sé de ti, Notificaciones.
  - Agentes: Agentes y apps, Skills, Añadir a Medra, Autonomía (a screen of its own).
  - Conexiones: Servidores MCP, Home Assistant, Tu Medra.
  - Avanzado: Modelos, Funciones opcionales, Ajustes del servidor.
  - Acerca de: Novedades, Bienvenida, Privacidad, Créditos, Ejemplos.

  A row is an icon and a name, with the value where there is one. A screen's paragraph sits behind an info icon beside its title (`TitleWithNote`). The rows and controls are the shared ones in `ui/settings/StandardControls.kt` (`DESIGN.md`, "Settings and standard controls"). The search at the top grows out of its icon and finds rows by their words (`SETTINGS_ENTRIES`, each with a summary and keywords that are searched, not shown) and every setting of the server, which opens in Avanzado.
- **Personalización** (`ui/profile/ProfileScreen.kt`). The base style in sight (Por defecto and the presets, each with a line that says what it does), then Sobre ti (name, how to address you, the language from a list of languages written in their own language, "Qué debería saber Medra de ti") and Cómo te gustan las respuestas ("Cómo quieres que responda", length, how visual), a link to what Medra knows and, word for word, what the agents read. Where each preference goes and the languages offered are `PersonalizationSettings`. A text is kept with a check and left with an x, each named for TalkBack.
- **Avanzado** (`ui/settings/AdvancedScreen.kt`). Every setting of the server from `GET /settings`, searchable. A row shows its name and value; open, it shows the description and the way to change it. `controlOf` is the one function that says how each kind is shown and changed (a switch, a choice, a tray for a number or a short text, or read only with the reason in words), tested over every kind and reason. A change goes to `POST /settings/{name}` and the row shows what the server read back, with "Cambiado desde el móvil" and a way back to the server's own value.
- **The drawer.** A sheet that comes up from the bottom, like a phone launcher's. Swipe up anywhere on a page outside a stack, and the sheet follows the finger. Let go and it settles open or closed on Medra's curve: a flick goes the way it was going, and a slow release stays where it was unless it was pulled past `openFraction` of the way. The settle starts at the speed the finger left it (`DrawerDrag`). The All apps button opens it the same way, from the bottom. However it opens (the button, a swipe, a link, the home line held inside an app), the sheet itself opens its search focused with the keyboard up as it settles open from closed (`DrawerSettings.searchOnOpen`, `DrawerSearchTest` over every way in). It closes by pulling its head down, by pulling the list down once it is at its top, with Back, with a tap on the dimmed strip above it, or with Home (Medra's or the system's). With less motion it appears and goes at once. It holds every app in alphabetical order with a search that grows out of its icon: the installed ones and the ones agents made, together, each with its own icon, and a Medra app opens through `AppLaunch` as everywhere else (`drawerApps`). Dragging from the drawer onto a page is not built; "Add to home" does the same.
- **Settings.** Columns and rows of the grid, dock size, what the first page holds (`firstPage`), the size a block is added at and the sizes it may take (`blockSize`, `blockRange`, `widgetRange`), how many recent conversations show and how many of their words, the first look (`look`), the tints offered, icon sizes (normal and large), how long a drag waits over an item before it merges, the handle's size, the room over the grid, the zoomed-out pages (scale, pivot, gap, how far a page is dragged to move it), how many shortcuts a popup shows, the glass over a photo, the drawn wallpapers (`WallpaperSettings`), whether the first run fills the pages, edge strip, dwell time and the drawer (`DrawerSettings`: how far to pull, how fast a flick is, how long it takes to open and close, the slop and the scrim) are all in `HomeSettings`, with defaults.

## Routines

An agent's card in Agents & apps has an alarm-clock button that opens its routines (`ui/agents/RoutinesScreen.kt`): each
one is a card that opens in place to change its name, prompt, schedule (every day, weekdays, every few hours, cron) and
the events that wake it, and to pause, wake now or delete it. A long list shows five, and "Ver todo" opens all of them with a search. The history button there opens the log of every wake
(`WakeLogScreen.kt`), and a wake that ran opens its conversation, which the phone draws from the server's log even when it
never had it. The home's "While you were away" block (`BlockKind.Away`) reads `GET /wakes/away` with the other blocks, every
`feedRefreshSeconds` while Medra is in front, and shows one card per routine; a home made before the block existed is given
it once, the first time a routine has done something (`offerBlock`). A routine's run that is still going is handed to
`QuestionWatch`, so its question becomes the same notification as any run's. A wake that a routed notification caused can be corrected in the log, as "not for this agent" or sent to another agent (`POST /router/corrections`), and the routines screen lists what the router learned for the agent from those corrections, each with a button to delete it. Tests: `RoutinesLogicTest`,
`RoutineEditorUiTest`, `RoutinesViewModelTest`, `AwayBlockUiTest` and `AwayBlockPlacementTest`.

**The routine card and "Ideas de rutinas"** (`ui/agents/RoutineCardLogic.kt`, `RoutineParts.kt`, `SlotPickers.kt`,
`RoutineIdeasScreen.kt`). Every routine's card goes through `cardOf`: "Cuándo", "Solo si", "Pasos" and "Al terminar" in the
server's words, its problems (they block Activar, each with a button to the Android setting where one applies) and
warnings, its status lines, a thinking agent's notes, "Probar ahora", "Probar con lo último" and a newer template version.
The lightbulb in the routines header opens the ideas; an idea fills its typed slots with one picker per type (`SlotField`)
and is saved as a paused draft. Tests: `RoutineCardLogicTest`, `SlotLogicTest`.

**Routines that run on the phone by themselves** (`routines/PhonePlanRunner.kt`, the logic in `routines/PhonePlan.kt`). A
routine whose triggers, checks and steps are all on the phone or a time runs on the phone, with no network at the moment it
runs. The phone reads `GET /routines/phone-plan` on a push, when the server is reached, with the routines' background pass,
after a restart and after an update, and keeps it. It sets one exact alarm for the next slot (`PhonePlanAlarmReceiver`,
set again after a restart, a clock or zone change, an update or exact alarms being allowed); each change `RoutineWatch`
hears goes to `PhonePlanRunner.heard` too. A run works in an expedited WorkManager job (`PhonePlanWorker`): the checks
against the day facts the plan worked out ahead and the phone's clock, then the steps through `PhoneStepRunner.act`, each
read back (`asAsked`), and "Al terminar" by the same `restorePlan` rule as the server. Each run, skipped ones too, waits on
the phone and goes to `POST /routines/phone-runs` when it can. The limits are in `PhonePlanSettings`. Tests: `PhonePlanTest`.

## Widgets

The code is in `widgets/`, with Glance 1.2 and WorkManager from the version catalog.

- **Two widgets, any launcher.** Ask Medra (a bar that opens a new conversation) and One of your apps (picked in `WidgetConfigActivity` when the widget is placed, or from the widget itself when it has none). A tap opens Medra through `medra://chat` or `medra://today`, and an app in its own task (`AppLaunch.intent`, the same one every way in builds); `medra://app/<id>` sent to Medra is handed on to that task. Try one with `adb shell am start -a android.intent.action.VIEW -d medra://app/agua dev.medra.app`.
- **What an app's widget shows on another launcher.** `WidgetFaces.kt` maps the app's `widget_program` (read with the same library as its page) to a ring, a stat, a progress bar or words, a streak as a second line and a button. The button logs its entry through the backend and redraws. Anything else shows the app's summary line. The ring is a picture, since Glance has no determinate ring; a crowded widget shrinks it so the button still fits.
- **Snapshots and refresh.** `WidgetData` keeps the faces in shared preferences, so a widget never touches the network. `WidgetRefreshWorker` reads them again every `refreshMinutes` (30, never under 15) while an app widget exists; logging an entry in the app redraws them at once. Offline, the snapshot stays and a quiet "Updated at" line shows once a try failed or the snapshot is old.
- **On Medra's home.** `MedraWidgetHost` is an `AppWidgetHost` that listens while Medra is in front. Add lists Medra's widgets (one per app) and then the other apps' widgets. The first time, the system asks to let Medra create widgets. A widget on the home moves, resizes, stacks and comes off like any item, and its host view is told its new size. An app's page has "Add widget to home", and it always goes on Medra's home (the first page with room), whether or not Medra is the launcher. Pinning to the phone's own launcher is the second way: "Add to the phone's home screen" in the menu of one of Medra's widgets, shown only when Medra is not the launcher (`requestPinAppWidget`, and `PinnedReceiver` ties the new widget to the app).
- **Drawn live on Medra's home.** An app's widget whose program was written for it (by the app maker; `widget_written` from the server) is not a snapshot on Medra's home: `AppWidgetLive` draws it with the engine of the app's page, an `AppViewModel` on the widget surface (`programOf`) and the same pieces and free-form parts, so it holds pictures, type and taps. It fills the room the grid gives it, a full part edge to edge and anything else inside `livePaddingDp`. A tap on nothing that reacts opens the app (`AppLaunch`); inside a part, the page is asked what is under the finger (`SandboxDocument.reactsAt`). Drags stay with the home, so a swipe on the widget still turns the page. Until the app is read, and for a template's own widget, the snapshot shows. Which widgets are drawn live is one rule, `widgetDrawing`, tested over every kind in `HomeWidgetDrawingTest`; `liveOnHome` turns it off. While it is read, its last picture (copied from the window once it settled) or, the first time, a soft skeleton holds its place (`widgetStandIn`, `updating` and `firstLoad`). Its sizes are `homeSizes` (offered in its menu) and, with `freeResize`, any number of cells; without it every resize goes through `widgetSpanFor`.
- **Medra's own widgets.** Every piece of the home Medra ships (the greeting, Ask, Tu día, your agents, recent
  conversations) and every widget an agent writes is a `HomeItem.Piece`: an app and one of its widgets (`app/widget`, as
  `GET /widgets` names it), drawn by the same `AppWidgetLive` with no system widget id, so an app may have several on the
  home and a widget may have no app (`standalone`). `HomeViewModel.refreshPieces` reads `GET /widgets` (kept while the
  server cannot be reached) with the home; `PieceView` draws a piece with no background when its row says so, and the
  widget's read is `GET /apps/{id}?seen=widget`, which only counts as seen and never wakes a routine (opening the app is a
  plain read, which may). A tap goes through one rule, `pieceTap` (`app`, `nothing`, `chat`, `said`), and what a part
  asks with `medra.open` through `openRequestOf`; both go to the home's opener (`LocalOpener`): the chat over the screen
  with the widget's app in context (and the words said at once, for Ask and `said`), a conversation, a new one with an
  agent, or an app. A widget the server no longer lists leaves the home. `HomePiecesTest` walks every table.
- **Apps routines fill.** Tu día and any app a routine fills draws its own states from `data.summary` (current, dimmed
  past its time, hidden or waiting); the page adds one line at its bottom (`filledLine`, `FilledAppLine`): Escribiendo…
  while "Actualizar" in its menu runs, Reintentar when the latest run failed, and the question when a refresh by hand
  comes after every routine's time (409 `outside_window`): Escribir ahora sends `?outside=true`, Esperar leaves it.
  A routine card that fills an app says where it writes, what it reads and when it notifies, with the three modes in
  one tap (`FillLines`); the routine ideas' "Dónde escribe" picks Tu día, another filled app or a new one by name.
  `FilledAppTest` walks the states, the refresh answers, each widget's program and the card.
- **Settings.** `WidgetSettings` (in `HomeSettings.widgets`): the refresh interval, when the updated line shows, the spans of Medra's widgets on its home, the ring's size and stroke, whether other apps' widgets are offered, and whether an app's widget is drawn live on Medra's home and with what padding.

## Agent-made apps

An app opens as an installed app does, in a task of its own (`ui/apps/AppActivity.kt`, a document keyed by `medra://app/<id>`), with its name and icon on its card in recents. Every way in builds the same intent, so the same app never has two tasks. It is full screen by one rule for every kind of app page (`appPageFrame` in `AppsLogic.kt`, tested over every kind in `AppPageFrameTest`; `AppsSettings.fullBleed` turns it off): no top bar and no bar of buttons, as on an iPhone (`docs/DECISIONS.md`, "Inside an app, Medra's chrome is the iPhone's"): the screen goes under the status bar and under the home line at the bottom (`ui/apps/HomeLine.kt`, `AppsSettings.homeLine`), and Medra's face floats alone in a top corner with no halo (`faceCorner` is the corner it takes). The line's ink and the status bar's icons turn dark or light with a few pixels of the window read under them (`rememberScreenTone`, `stripIsLight`); the line goes while the keyboard is up. The window watches every gesture from above (`homeLineGesture`) and takes a swipe up that starts in the strip over the bottom edge: let go, it goes to Medra's home (`medra://` home intent), and stopped and held or taken far up it opens the drawer (`medra://drawer`), by one rule tested over every way of letting go (`homeLineRelease`, `HomeLineTest`). A part that is the whole screen gets what is covered as `SandboxInsets` (`--medra-inset-top`, `--medra-inset-bottom` and the face's corner). The system's back leaves it and the card stays. The app's menu is not on its page: what can be done to it is decided by `appActionsPlan` and shown on its icon's long press wherever it is held (`holdOf`, `AppActionsTest`); refreshing, the versions and a copy open the page with that action (`AppLaunch.open(action = …)`), and pausing, forgetting what was allowed and deleting (hidden at once with Undo, `HomeViewModel.hideApp`) run from the home through `AppCommands`, which the page uses too. "Add to the phone's home screen" pins a shortcut (`AppShortcuts`), offered only when Medra is not the launcher. The page is read every time it comes to the front, and `AppLocal` drops what the phone kept of an app that the server no longer has (`docs/DECISIONS.md`, "Apps live inside Medra for now"). To open one from the terminal: `adb shell am start -a android.intent.action.VIEW -d medra://app/agua dev.medra.app`.

## What the phone does with small models

`phone/Capabilities.kt` is the phone's side of `services/src/medra/capabilities.py`: `medra.ocr` reads the text in a photo with ML Kit through Play services (`PhoneOcr.kt`, the system photo picker when no picture is given), `medra.speak` reads a text aloud with the phone's text-to-speech engine (`PhoneSpeech.kt`), `medra.listen` opens the system's own speech dialog, so Medra asks for no microphone permission and gets only the words (`PhoneListen.kt`), and `medra.translate` translates on the device with ML Kit's translator, whose language packs download the first time they are needed, on Wi-Fi only unless `capabilities.translate.wifi_only` is off (`PhoneTranslate.kt`). An app's part calls them through the bridge's `cap` call, and an agent through `phone_ocr`, `phone_speak`, `phone_listen` and `phone_translate`, which reach the phone as phone actions. One function, `capabilityAllowed`, decides for all of them from what the server decided, and a refusal carries its code (`denied`, `unavailable`, `cancelled`, `invalid`, `failed`). How long the phone waits and how large a picture it takes are `CapabilitySettings`. The translator's native library is why the APK is built for arm64-v8a and x86_64 only; `-PmedraAbis=armeabi-v7a,arm64-v8a,x86,x86_64` builds for every ABI.

## Medra's own bottom bar

While Medra is in front it hides the system navigation bar (`WindowInsetsControllerCompat`, transient bars by swipe, so a swipe from the edge still shows the system's for a moment) and draws its own (`ui/home/MedraBar.kt`): the three buttons of a Samsung S21, open apps, home and back, icons only, each with its name on a long press. Back asks the activity's back dispatcher, so predictive back and every back handler work as with the system button, and it is dimmed on the home when there is nothing to go back from; there, Back does nothing, as on any launcher. Home goes to the Today page from anywhere and closes the drawer, a menu, Open apps or the edit mode; the system's own home button (which sends Medra its home intent again) does the same. Held for `holdHomeMillis`, or slid up from by `swipeUpDp`, Home opens the chat over the screen (`TalkOverlay`, a `ChatPanel` with the conversation's thread and field, as the chat inside an app); its expand button opens the same conversation full screen, and inside an app's own task the panel opens over the app and expands through `medra://chat/<id>`. Home shows the agents (`homeButtonState`): violet with a turning dot while one works, a hop while one waits. The hold is taught once (`HoldHintStore`). Open apps (`OpenAppsView`) is Medra's own: an app cannot open the system's recents without an accessibility service. It shows Medra's agents at work, its conversations, its apps whose own task is open (`ActivityManager.appTasks`) and the phone's apps used lately (usage access, `Readers.appMoves`), as `openCards` orders them. Each card shows its last screen (`ScreenPictures`): Medra's own screens copy their window as they settle and leave (`KeepLastScreen`), and the phone's apps get the system's task snapshot through Shizuku's screen service (`TaskShots`; check it on the emulator without Shizuku with `TaskShotsProbe`, see its comment). A card swiped away, or all of them with Close all, really goes, by one rule for every kind (`removalOf`, `OpenState.dismiss`, tested over every kind in `OpenAppsDismissTest` and the swipe in `OpenAppsSwipeTest`): a Medra app's task is finished and removed, a conversation leaves the opened ones and the screens behind, an agent at work keeps working and only its card stays away until its state changes, and a phone app's task is removed from the system's recents through Shizuku (`TaskShots.remove`, `removeTask` with the shell's rights; `TaskShotsProbe remove`) or, without it, its card stays away until the app is used again. The marks are kept on the phone (`OpenAppsMemory`), so neither a refresh nor a restart brings a card back. The drawer opens with its search focused however it is opened (`DrawerSettings.searchOnOpen`). The bar hides while the keyboard is up. The first time the system bar goes, Android shows a "Viewing full screen" notice once; that notice is the system's. The buttons, the gestures and whether the bar shows at all are `BarSettings`, and Open apps is `OpenAppsSettings`. When Medra is not in front nothing changes, because the bars are only hidden while the window is up.

## Selecting text

In a conversation and in a page opened by a tap, the agent's text is `MedraSelectable` (`ui/selection`). Its selection menu is Medra's own bar, drawn by a `TextContextMenuProvider` of Compose's text menu: the system's Copy and Select all, Explain and Ask Medra, and More (`SelectionSettings.more`, then the system's other items). Explain and Ask read the selection through the system's Copy into `CapturingClipboard`, so the person's clipboard is not touched. Explain opens `GlanceHost`: the server's `POST /explain` (the `explainer` role) writes a glance, and its arrow asks for the fuller answer; both are read and drawn by `PageViewModel` and `PageContent`, the same as a page. A tap on a word (`wordTap`, through `WordsIn`) opens the same glance. Ask opens the chat over the screen (`TalkOverlay`) with the selection quoted. The glance's expand button opens a conversation that goes on from it, and with a selection the glance is anchored at the text, not at the handles under it (`selectionAnchor`).

## The shared contract on Android

The app plays the same scenarios as the web demo. `packages/contract/scenarios`, `apps/web/public/photos` and `apps/web/public/maps` are copied into the app's assets at build time, so there is one copy of each. The Kotlin models in `dev.medra.app.contract` mirror `packages/contract/src`, and parsing is strict: a field the contract adds and Kotlin lacks fails `ScenarioContractTest`, which reads every scenario file. A piece added to the contract also fails to compile until `ui/render/PageView.kt` draws it, because its `when` has no `else`.

Ajustes (from the bar, the home's menu, or Customize) has "Scenarios", which lists them all and walks through one. To open a scenario and step straight from the terminal, for checking a screen:

```bash
adb shell am start -n dev.medra.app/.MainActivity --es scenario rain --ei step 1
```

The photos need their credits shown somewhere in the app before it is shared. They are in `apps/web/public/photos/CREDITS.md`.

## Agents

An agent working on the Android app uses the `android` CLI instead of Android Studio, and reads the skills in `~/.claude/skills` before it writes Compose, navigation or tests. Skills update with `android skills update --all`.

## Using apps on the phone

An agent the person allowed can read the screen of the app in front and tap, type, swipe and go back in it
(`docs/plans/phone-control.md`). The server sends `screen_read`, `screen_tap`, `screen_type`, `screen_swipe` and
`screen_back` as `ask` events of `kind: phone`, and the phone answers each with the screen as it is once it stopped
changing: `{done: true, screen: {id, package, elements: [{i, role, text, hint, enabled, focused, bounds}]}, shot?}`, or
`{done: false, why, error}`. A tap or a typing names the `screen_id` of the last read and an element's index in it; any
other id is refused as `stale_screen`. Typing is done only when the field shows the text afterwards.

The phone does it through Shizuku: `phone/screen/ScreenHostService.kt` runs in a process Shizuku starts with the shell's
rights, reads the window through UiAutomation and writes it as a `uiautomator`-style XML that `UiDump` turns into the
element list. Two things must be on, and both show in Ajustes > Usar apps: the person's switch "Agentes en otras apps"
(off until turned on) and Shizuku ready (installed, started, and Medra allowed in it). Otherwise the answer's `why` is
`phone_control_off`, `not_installed`, `not_running` or `no_permission`. The numbers (how long to wait for the screen to
settle, how many elements, the picture's size and quality) are in `settings/ScreenDriverSettings.kt`.

On the emulator:

```bash
adb install -r shizuku.apk    # from github.com/RikkaApps/Shizuku/releases
adb shell 'p=$(pm path moe.shizuku.privileged.api | cut -d: -f2); ${p%/base.apk}/lib/x86_64/libshizuku.so'
```

A debug build walks the driver from a terminal through the same path an agent's action takes, and logs the answer under
the tag `MedraScreen`:

```bash
adb shell am broadcast -n dev.medra.app/.debug.ScreenProbe --es action status
adb shell am broadcast -n dev.medra.app/.debug.ScreenProbe --es action on --ez value true
adb shell am broadcast -n dev.medra.app/.debug.ScreenProbe --es action allow      # Shizuku's dialog
adb shell am broadcast -n dev.medra.app/.debug.ScreenProbe --es action screen_read
adb shell "am broadcast -n dev.medra.app/.debug.ScreenProbe --es action screen_tap --es params '{\"screen_id\":\"s1\",\"index\":2}'"
adb logcat -d -s MedraScreen
```

## Learning through permissions

Ajustes has "Añadir a Medra" (`GET /offers`) and "Lo que sé de ti", in `ui/learning/`. "Lo que sé de ti" shows what Medra knows by section (`GET /memory/about`: facts, places, preferences, notes and proposals), each item with the actions it offers, such as correct, invalidate, restore or forget; a proposal for a note is accepted, in the person's own words, or rejected there, and a place Medra is unsure of is asked about there. The signals and learners it lists come from `GET /signals` and `GET /learning`. The first offer also
shows at the end of the home's "Mientras no estabas". Accepting walks Android's permissions first (`PermissionFlow`) and only
then tells the server. The collectors are in `learning/`: `mayCollect` decides for every kind, `Collectors` sends one
WorkManager batch to `POST /signals`, the screen's receiver and `MedraNotificationListener` only note what they hear between
batches, and `SignalKeep` holds what waits in the app's private files. What the phone sends is in services/README.md.

- **Location points.** `points` has its own switch, apart from visits. While `mayCollect` lets it run, `PointsRequest`
  keeps one location request (Google's fused provider at balanced power, or the platform's own) every
  `LearningSettings.pointsIntervalMinutes` (5), delivered to `PointsReceiver` even with Medra closed and held by Android up
  to `pointsMaxDelayMinutes` (15). Every sync asks again, so a restart or an update keeps it; off, it is removed and the
  points waiting are dropped. Points less accurate than `pointsMaxAccuracyMeters` are not kept.
- **Coverage.** Each batch also says, per kind, when the phone was collecting it (`coverage` in `Gather.kt`, one rule
  for every kind, tested over the whole table in `GatherTest`): screen and app use the window their history covers,
  notifications and the calendar the time since the last batch, visits only when the batch got a fix, and each point up
  to `pointsGapMinutes` (30) after it or until the next. A batch with nothing new sends only coverage, so the server
  can tell "nothing happened" from "no data".

- **Checking it on the emulator.** Start a backend and the stand-in model as the smoke test does, build with
  `-PmedraBackend`, accept each offer from Añadir a Medra and grant what Android asks. A periodic job does not run again
  before its time even when forced, so turn a signal off and on in "Lo que sé de ti" to send a batch at once. The emulator
  gives no calendar events and its GPS may ignore `adb emu geo fix`: post synthetic visits and events to `/signals`, then
  `POST /learning/consolidate`, and the facts show in "Lo que sé de ti". What the phone keeps is under `files/learning/`
  (`adb shell run-as <package> ls files/learning`).

## What was checked

On Fedora 44 with Java 25: the emulator boots, the CLI takes a screenshot of it, and `apps/android` builds with `./gradlew assembleDebug`, passes `./gradlew testDebugUnitTest`, installs with `android run --apks=app/build/outputs/apk/debug/app-debug.apk` and opens on the emulator. As the home screen it shows the greeting, the ask bar and the installed apps, a tap opens an app and the home key returns to Medra. The ask bar opens the conversations screen, with sample data, and its filters work. The first conversation opens a chat with a banner and a row of posters, drawn from a small set of pieces (`Piece`) that follow the shared contract. Not checked yet: the exact selector syntax of `android input` and Compose previews.

## Tests

`./gradlew testDebugUnitTest` runs everything on the JVM, Compose UI tests included: Robolectric (`robolectric.properties`
pins SDK 35) gives them an Android with the app's own resources, so they see the real strings in each language and, with
`@GraphicsMode(NATIVE)`, measure text with real fonts.

- **Questions while away.** `QuestionWatchTest` follows a stand-in run that asks: the notification, gone while the
  conversation is on screen, gone once answered, and what a background pass leaves.
- **The chat.** `TurnStateTest` folds whole streams through the turn's reducer and checks that what runs shows in one place
  only (`progressOf`). `ChatTurnUiTest` draws a turn event by event and counts the status on screen; it also taps an app
  card and a `Shortcut`. `ChatThreadUiTest` checks the thread follows a streaming answer, stays put when scrolled up and
  offers the latest, and keeps the answer's last line in sight when the turn grows after its last change (the steps opening
  above the words once it is done). `ChatShownTest` replays Jose's own conversations from the server's log (test
  resources `chat/`) and a table of every kind of event through `progressOf`, the one function that decides where a turn's
  work shows: a passing line ("Pensando", `ChatSettings.passingLines`) is never a step once over, no list repeats a step,
  each call is shown in its own words ("Buscar «agua» en tus notas"), the call that runs is the status line and not also
  under it, a waiting question or plan is the only thing saying what runs, an allowed phone action is one card, and a
  turn's web searches are one card. `ChatRunTest` runs the view model against a stand-in of the server's runs: leaving mid-turn and
  coming back, a question asked while away, a conversation drawn again with its cards and offers, and a choice in a
  screen kept with the screen the model changed for it. `ChoicesTest` taps every kind of element that answers back.
- **The home.** `CustomizePanelUiTest` puts the panel over a stand-in home at 360 dp (Jose's phone: 1080 px at 480 dpi),
  in English and Spanish: no label is cut, the last choice of each tab is reached, and a drag on it moves nothing behind. `HoldTableTest` runs what holding does over every kind and place, `HoldPopupUiTest` draws an app's popup in Spanish at 360 dp (shortcuts first, no button name cut), `OverviewUiTest` zooms the real home out, and `HomeEditTest` covers adding every kind, the dock, pages, edge resizing and Select.
- **Texts.** `TranslationsTest` fails when a string in `values/` has no Spanish in `values-es/` (unless it is
  `translatable="false"`), or the Spanish has other placeholders.

A UI test whose screen shimmers (a status line) never goes idle on its own: it sets `mainClock.autoAdvance = false` and
moves the clock itself.

## A smoke test on the emulator

`apps/android/scripts/chat-smoke.sh [out-dir]` checks the chat end to end on an emulator with no model key. It starts a
stand-in model (`apps/android/scripts/stand_in_model.py`, which speaks the OpenAI stream format and plays a fixed script) and a backend
of its own with its data in a temporary folder, builds and installs a copy with its own package suffix (`.q`), sets Jose's
phone (density 480, Spanish, dark), and then opens a conversation from the home's ask bar, sends a message that reads the
notes, sends one that makes an app, allows it, opens the app from its card, and opens the conversation again from the
home. It takes a screenshot at each step and resets the density at the end. `SERIAL`, `SUFFIX`, `BACKEND_PORT`,
`MODEL_PORT`, `PHONE=0` and `BUILD=0` change what it does. The screenshots are for a person to look at: the script fails
only when a step cannot be done.

## Why no Docker

The emulator needs KVM and the host's graphics, and a container makes both harder. A container for building in CI may come later.

## The keyboard on a real phone

The chat's input bar must sit just above the keyboard. Two things move it, and they add up if both are on: the insets (`safeDrawingPadding()` in `Navigation.kt`, which already holds the keyboard, as the Android edge-to-edge guide asks) and the system moving the whole window. On a Galaxy S21 with Android 15 the window came up with `adjust=pan` even though the manifest said otherwise, so the bar sat far above the keyboard. `MainActivity` now sets `SOFT_INPUT_ADJUST_NOTHING` itself and the insets do the work. How it was found, in case it comes back: log `WindowInsets.ime`, `safeDrawing` and each layout's `boundsInWindow()` with the keyboard open, and read the window's mode with `adb shell dumpsys window windows` (the `sim={adjust=...}` of `MainActivity`). The emulator does not show a keyboard, so this only shows on a real device.
