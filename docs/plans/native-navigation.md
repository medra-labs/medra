# Native navigation: drop the own bar, hold Home through the assistant role

Status: under study (2026-11-05). Nothing is built. Jose asked for this to be written down and researched after seeing that the bar adds only one thing, holding Home to open the chat over the screen, and that Medra's own "Open apps" view cannot be the system's.

## The idea

Medra stops hiding the system's navigation bar and stops drawing its own. Recents, Back and Home are the phone's. Holding Home opens Medra's chat over whatever is on screen because Medra is the phone's default digital assistant, the way other chat apps replace Gemini.

## What the research found

Checked against sources:

- Android lets a chat app be the default assistant. ChatGPT did it in March 2025. It opens by holding Home with three buttons, by a swipe from a bottom corner with gestures, or by holding the power button when that setting is on. The choice lives in Settings, Apps, Default apps, Digital assistant app. There is no hotword. (9to5Google, Android Authority, March 2025.)
- On One UI 7 the side key goes to Gemini by default and can be pointed at another assistant in Settings, Advanced features, Side key, Press and hold. (Samsung support.)
- The role is `RoleManager.ROLE_ASSISTANT` (API 29). It is asked for with `createRequestRoleIntent` and the person must accept; the app cannot set itself.
- Only one assistant exists, so Medra replaces Gemini. On Samsung, giving the side key to an assistant takes the power menu off that key.
- A session receives what the person is looking at: `onHandleAssist` gives `AssistStructure` and `AssistContent`, and `onHandleScreenshot` gives a bitmap. Each can arrive empty when the person, the policy or the app turned it off (`getDisabledShowContext`). That is the base for "ask Medra about this selection".

Not verified, to settle with a prototype:

- Whether holding Home or the corner swipe on Samsung reaches the chosen assistant. Nothing found covers it.
- Which components the role requires. The documentation pages found do not list them. From memory it is a `VoiceInteractionService` with a session service, bound with `BIND_VOICE_INTERACTION`; this is unconfirmed.
- How tall a session's window can be, whether it can be a partial panel over the app, and whether a text field with the keyboard works inside it.
- Android 14, 15 and 16 differences, and One UI 6 and 8.
- Play policy: nothing found that forces a hotword or a permanent service. A minimal assistant should not need a foreground microphone service, but that is an inference.

Recents: each Medra app is its own task (`FLAG_ACTIVITY_NEW_DOCUMENT`, `documentLaunchMode=intoExisting`, `autoRemoveFromRecents=false`) with its name, icon and colour from `setTaskDescription`. By the code they would show in the system's recents with their own card. Not yet looked at on a screen.

## What it would remove

By file, whole files counted:

| Group | Files | Lines | Fate |
|---|---|---|---|
| The bar | `ui/home/MedraBar.kt` (also hides the system bar), `BottomBarLogic.kt` (`homeButtonState`) | 253 + 55 | delete |
| The home line inside apps | `ui/apps/HomeLine.kt`, `HomeLineSettings`, `hidesSystemBar`, `homeLinePlan` | 232 | delete |
| Room for the bar | `barTakesRoom`, `ReservedBottom`, `barDp` in `DockState.kt`, `Navigation.kt`, `AppActivity.kt` | in 1260 + 328 | simplify to standard insets |
| Settings of the bar and the line | `HomeSettings.kt`, `WidgetSettings.kt`, `AppsSettings.kt` | 284 + 120 + 129 | simplify, ignore saved keys |
| Open apps | `OpenApps.kt`, `OpenAppsDismiss.kt`, `OpenState` | 383 + 97 | delete, or keep only agents and conversations inside Medra |
| Task snapshots | `ScreenPictures.kt`, `TaskShots.kt`, `IScreenHost.aidl`, `TaskShotsProbe.kt` | 153 + 79 + 30 + 30 | delete with Open apps (`ScreenHostService` and Shizuku stay for phone control) |
| Tests | the bar, the line, Open apps (five files), parts of `DockStateTest` | about 900 | delete or trim |
| Kept | `TalkOverlay.kt`, `ChatScreen.kt`, `HoldHintStore.kt`, the `medra://chat/<id>` link | 154 + 409 + 13 | keep; the assistant becomes the one way in |

## What the person loses

- The Home button colour that showed an agent working or waiting.
- The view of Open apps that mixed the phone's apps with Medra's conversations and agents. The system's recents show tasks only.
- The home line inside apps.
- The system bar takes its room again, so every screen that assumed it hidden has to be checked: the keyboard, the drawer, the widgets and the dock.

It also reverses choices recorded on 2026-10-27 (dock and three buttons, talking from anywhere) and 2026-11-01 (the home line). They stay in `DECISIONS.md` as history, and a new entry replaces them if this goes ahead.

## What it would gain

- The system's own recents, gestures and snapshots, with nothing to keep up.
- Fewer inset rules: part of the keyboard trouble came from hiding a bar the system brings back with the keyboard.
- A session that can read the screen, which is what asking about a selection needs.

## What the prototype showed (2026-11-05)

A first spike lives on the branch `spike/assistant`, not merged: a voice interaction service, a session service with a panel and a text field, and an activity that answers `ACTION_ASSIST`. It was built once and run on the emulator, then stopped before a second build.

- The three components declared are enough for the system to accept Medra as the holder of the assistant role (`cmd role add-role-holder android.app.role.ASSISTANT dev.medra.app` took, and `dumpsys role` listed it).
- Holding Home and the assist key did nothing. `dumpsys voiceinteraction` explained why: `NOT VALID: No recognitionService specified`. The service's XML must name a `RecognitionService`, even one that does nothing, so the next try adds an empty one (`android:recognitionService` in `res/xml/interaction_service.xml` and a stub class).
- Setting `secure assistant` by hand gets reset when the role changes, so a test has to set the role first and the two settings after it.
- Still open: that the session shows over another app, its height, the keyboard in it, what the system's recents show for two Medra apps, and the Samsung behaviour. Nothing here was checked on a Samsung.
- The empty recognition service has one cost to weigh: it is one more component the system lists.

## Steps

1. Prototype, 30 minutes on the emulator, touching nothing existing: a `VoiceInteractionService` with a session showing a text field. Check that holding Home over another app opens it, how tall it can be, and that the keyboard works. Open two Medra apps and one of the phone's and look at the system's recents.
2. The same prototype on a Samsung, with Jose's say (his phone is his): holding Home, the corner swipe, the side key.
3. If both hold, a decision with what it removes and what replaces the agent state and the list of conversations. Only then delete.

If step 2 fails on One UI, the fallback is to keep the bar as an option in settings and ship the assistant as an extra way in.
