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

## The server: developing, deploying, updating

The app talks to one server, the person's own (`docs/SELF-HOSTING.md`), through one component, `data/Connection.kt`.

- **Where it is.** A real phone has no address built in: the first time, "Connect with your Medra" asks for it, by the QR
  that `python -m medra.pair` prints on the server or by typing the address and code. The address and the device token are
  kept encrypted (`ServerStore`, a key in the Android Keystore); "Your Medra" on the home shows them and disconnects. A
  debug build on the emulator starts on the development backend, `http://10.0.2.2:8000`; `-PmedraBackend=<url>` gives a
  debug build another starting address. Pairing always wins over the starting address.
- **Dev and real data never mix.** Develop on the emulator against the backend on this computer
  (`cd services && uv run uvicorn medra.server:create_app --factory --port 8000`). The phone pairs with the person's own
  server (Jose's is brainserver) and never sees the development one.
- **What the person sees.** `Connection` probes `GET /devices/me`, re-probes when the network changes
  (`registerDefaultNetworkCallback`) and, while the server cannot be reached, after 2, 4, 8 ... up to 60 seconds
  (`ConnectionSettings`). Its state is one line under the status bar on every screen: "No internet connection · Network
  settings", "Tailscale is off ... · Open Tailscale" (only for a tailnet address), "Your Medra is not answering · Retry" or
  "Your Medra no longer lets this phone in · Connect again". When the server is back the home, the day card, Agents & apps
  and an app page read again by themselves; a chat message that failed says the same reason and is sent again with Retry.
  Widgets keep their snapshot and say "Offline · updated at ...".
- **Versions.** `versionCode` is the git commit count and `versionName` the commit's date and short hash
  (`-PmedraVersionCode` and `-PmedraVersionName` override them). Every debug build is signed with this computer's
  `~/.android/debug.keystore` (`-PmedraDebugKeystore` names another), so a newer build installs over the last one.
- **Deploying and updating the phone.** `deploy/brainserver/deploy.sh` builds the debug APK, copies the server, starts it,
  and puts the APK with its version file in the server's `data/app/`. The app asks `GET /app/latest` when it starts and once
  a day (`UpdateSettings`), shows "There is a new version · Update", downloads the APK, checks its SHA-256 and opens the
  system installer (`PackageInstaller` session). The first time, Android asks to allow installs from Medra; the line says
  so and opens that setting. No cable after the first install.
- **Checking it on the emulator.** Turn the network off with `adb shell svc wifi disable; adb shell svc data disable` and
  on again with `enable`: the line comes and goes by itself. To try an update, serve a build with a higher
  `-PmedraVersionCode` from a backend's `data/app/`. The emulator's Play package verifier blocks installs from apps
  (`INSTALL_FAILED_VERIFICATION_FAILURE`); turn it off there with `adb shell settings put global package_verifier_enable 0`.

## Medra as the home screen

The app declares itself as a home screen. On the emulator, set it with:

```bash
adb shell cmd package set-home-activity dev.medra.app/.MainActivity
adb shell input keyevent KEYCODE_HOME
```

On a real phone the person picks it in the system settings, under default apps, so it stays their choice. Whether Medra shows the apps is a setting in `HomeSettings`.

## The home

The home is a row of pages you swipe through, with dots under them. The first is Today (the greeting, the day card and the Ask tray); the ones after it hold apps in a grid, and how many there are follows what you placed. The dock sits under all of them and folds away in a conversation as before. The code is in `ui/home`.

- **Where things are kept.** `HomeLayout` is the pages, the dock and the list of apps the home has already seen. It is one JSON file, `files/home/layout.json`, written whole after every change by `JsonHomeStore`. A file that cannot be read is ignored and the home starts over. A page holds `HomeItem`s, not apps: an installed app, a Medra app or a widget. Apps take one place each; a widget takes its span, and `pack` lays a page in order, so the apps after a small widget fill the places beside it and what does not fit goes to the next page.
- **What is installed.** The home reads the installed apps when it starts, when Medra comes to the front and when the system says a package came or went. An app that is gone leaves the pages, one that is new goes after the last app of the last page with room, and one you took off the home does not come back by itself (it stays in the drawer).
- **An app's menu.** Touch and hold an icon on a page, in the dock or in the drawer and its menu opens right at it: the icon's box grows into a small panel on a raised tone with a hairline (`AnchoredMenuLayer`, the same look as the edit mode's + menu). It offers Remove from home (or Add to home in the drawer), Put in or Take out of the dock, App info, Uninstall and Edit home. A Medra app has only Remove and Edit home. Uninstall is left out for an app that came with the phone and was never updated, since the system will not remove it. Moving the finger away from the icon while it is still held closes the menu and starts moving the icon.
- **Uninstalling.** Medra asks the system with `ACTION_UNINSTALL_PACKAGE` and reads its answer. The manifest needs `REQUEST_DELETE_PACKAGES`: without it the system's uninstaller closes at once and nothing happens, which is what the first version did. When the app is gone the home and the drawer are read again and a toast says so; if the system could not remove it, a toast says that.
- **Editing.** Touch and hold empty space, or pick Edit home from an app's menu. Every icon sits on a calm tone with a small "-" at its top left that takes it off the home (it stays installed, and in the drawer). Tap an icon to open its menu. Drag an icon to reorder it; the others make room. Hold it at the screen edge and the page turns; past the last page of apps there is one empty page to start a new one on. The top of the screen says what to do, has + for Medra apps and widgets, and Done. Back and Home also end editing. For TalkBack each icon has "move earlier", "move later" and "remove" actions while editing. The tilt of the first version is still a setting (`wobbleDegrees`), off by default.
- **The drawer.** A sheet that comes up from the bottom, like a phone launcher's. Swipe up anywhere on a page of apps, or on Today below the Ask tray once Today has nothing left to scroll, and the sheet follows the finger. Let go and it settles open or closed on Medra's curve: a flick goes the way it was going, and a slow release stays where it was unless it was pulled past `openFraction` of the way. The settle starts at the speed the finger left it (`DrawerDrag`). The All apps button opens it the same way, from the bottom. It closes by pulling its head down, by pulling the list down once it is at its top, with Back, with a tap on the dimmed strip above it, or with Home (Medra's or the system's). With less motion it appears and goes at once. It holds every app in alphabetical order with a search that grows out of its icon. Dragging from the drawer onto a page is not built; "Add to home" does the same.
- **Settings.** Columns, rows per page, dock size, whether the first run fills the pages, icon size, edge strip, dwell time, tilt, the edit tone and the drawer (`DrawerSettings`: how far to pull, how fast a flick is, how long it takes to open and close, the slop and the scrim) are all in `HomeSettings`, with defaults.

## Widgets

The code is in `widgets/`, with Glance 1.2 and WorkManager from the version catalog.

- **Three widgets, any launcher.** Ask Medra (a bar that opens a new conversation), Today's card (icon, title and its first sentence; a tap opens the Today page) and One of your apps (picked in `WidgetConfigActivity` when the widget is placed, or from the widget itself when it has none). A tap opens Medra through `medra://chat`, `medra://today` or `medra://app/<id>`; try one with `adb shell am start -a android.intent.action.VIEW -d medra://app/agua dev.medra.app`.
- **What an app's widget shows.** `WidgetFaces.kt` maps the app's `widget_program` (read with the same library as its page) to a ring, a stat, a progress bar or words, a streak as a second line and a button. The button logs its entry through the backend and redraws. Anything else shows the app's summary line. The ring is a picture, since Glance has no determinate ring; a crowded widget shrinks it so the button still fits.
- **Snapshots and refresh.** `WidgetData` keeps the faces in shared preferences, so a widget never touches the network. `WidgetRefreshWorker` reads them again every `refreshMinutes` (30, never under 15) while a day or app widget exists; logging an entry in the app and a new day card redraw them at once. Offline, the snapshot stays and a quiet "Updated at" line shows once a try failed or the snapshot is old.
- **On Medra's home.** `MedraWidgetHost` is an `AppWidgetHost` that listens while Medra is in front. In the edit mode, + lists Medra's widgets (one per app) and then the other apps' widgets. The first time, the system asks to let Medra create widgets. A widget is chosen with a tap while editing; the bar takes it off or moves it earlier or later. Outside editing, touch and hold a widget to edit the home. An app's page has "Add widget to home": Medra's home when Medra is the home screen, otherwise `requestPinAppWidget`, and `PinnedReceiver` ties the new widget to the app.
- **Settings.** `WidgetSettings` (in `HomeSettings.widgets`): the refresh interval, when the updated line shows, the spans of Medra's widgets on its home, the ring's size and stroke, and whether other apps' widgets are offered.

## Medra's own bottom bar

While Medra is in front it hides the system navigation bar (`WindowInsetsControllerCompat`, transient bars by swipe, so a swipe from the edge still shows the system's for a moment) and draws its own: Back, Home and All apps, icons only, each with its name on a long press. Back asks the activity's back dispatcher, so predictive back and every back handler work as with the system button, and it is dimmed on the home when there is nothing to go back from; there, Back does nothing, as on any launcher. Home goes to the Today page from anywhere and closes the drawer, a menu or the edit mode. The system's own home button (which sends Medra its home intent again) does the same. The bar hides while the keyboard is up. There is no recents button: an app cannot open the recents screen without an accessibility service, and Medra does not ask for one. The first time the system bar goes, Android shows a "Viewing full screen" notice once; that notice is the system's. The buttons, the height and whether the bar shows at all are `BarSettings`. When Medra is not in front nothing changes, because the bars are only hidden while the window is up.

## The shared contract on Android

The app plays the same scenarios as the web demo. `packages/contract/scenarios`, `apps/web/public/photos` and `apps/web/public/maps` are copied into the app's assets at build time, so there is one copy of each. The Kotlin models in `dev.medra.app.contract` mirror `packages/contract/src`, and parsing is strict: a field the contract adds and Kotlin lacks fails `ScenarioContractTest`, which reads every scenario file. A piece added to the contract also fails to compile until `ui/render/PageView.kt` draws it, because its `when` has no `else`.

The home screen has a small "Scenarios" link that lists them all and walks through one. To open a scenario and step straight from the terminal, for checking a screen:

```bash
adb shell am start -n dev.medra.app/.MainActivity --es scenario rain --ei step 1
```

The photos need their credits shown somewhere in the app before it is shared. They are in `apps/web/public/photos/CREDITS.md`.

## Agents

An agent working on the Android app uses the `android` CLI instead of Android Studio, and reads the skills in `~/.claude/skills` before it writes Compose, navigation or tests. Skills update with `android skills update --all`.

## What was checked

On Fedora 44 with Java 25: the emulator boots, the CLI takes a screenshot of it, and `apps/android` builds with `./gradlew assembleDebug`, passes `./gradlew testDebugUnitTest`, installs with `android run --apks=app/build/outputs/apk/debug/app-debug.apk` and opens on the emulator. As the home screen it shows the greeting, the ask bar and the installed apps, a tap opens an app and the home key returns to Medra. The ask bar opens the conversations screen, with sample data, and its filters work. The first conversation opens a chat with a banner and a row of posters, drawn from a small set of pieces (`Piece`) that follow the shared contract. Not checked yet: the exact selector syntax of `android input` and Compose previews.

## Why no Docker

The emulator needs KVM and the host's graphics, and a container makes both harder. A container for building in CI may come later.

## The keyboard on a real phone

The chat's input bar must sit just above the keyboard. Two things move it, and they add up if both are on: the insets (`safeDrawingPadding()` in `Navigation.kt`, which already holds the keyboard, as the Android edge-to-edge guide asks) and the system moving the whole window. On a Galaxy S21 with Android 15 the window came up with `adjust=pan` even though the manifest said otherwise, so the bar sat far above the keyboard. `MainActivity` now sets `SOFT_INPUT_ADJUST_NOTHING` itself and the insets do the work. How it was found, in case it comes back: log `WindowInsets.ime`, `safeDrawing` and each layout's `boundsInWindow()` with the keyboard open, and read the window's mode with `adb shell dumpsys window windows` (the `sim={adjust=...}` of `MainActivity`). The emulator does not show a keyboard, so this only shows on a real device.
