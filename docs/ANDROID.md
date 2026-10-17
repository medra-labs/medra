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

## Medra as the home screen

The app declares itself as a home screen. On the emulator, set it with:

```bash
adb shell cmd package set-home-activity dev.medra.app/.MainActivity
adb shell input keyevent KEYCODE_HOME
```

On a real phone the person picks it in the system settings, under default apps, so it stays their choice. Whether Medra shows the apps is a setting in `HomeSettings`.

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
