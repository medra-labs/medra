# The keyboard belongs to what shows a field

Status: step 1 and part of step 2 built (2026-11-05, compiled and unit tested, not walked on a phone). The pieces already on main (`keyboardRoom()`, `keyboardHeight()`, `keyboardIsUp()`, `keyboardInsets()` in `ui/home/KeyboardModifier.kt`, and the pure `keyboardStep`) are the base.

## The problem

Jose sees the home deform a little when he leaves an app with its keyboard still up. The cause is in how the home decides whose keyboard it is. `keyboardStep` knows a keyboard is foreign only when a layer is shown over the home. A keyboard that arrives with the activity coming back has no layer, so it counts as the home's own: `keyboardShapes` turns true, `homeRoom` returns null and the pages shrink for the keyboard, then stretch again when it is gone. The same guessing is behind the earlier keyboard trouble: layers that claim a keyboard one frame late, a folder that quietens the home with a delay, and 35 screens that follow the keyboard whether or not they have a field.

## The rule

Nothing reads the keyboard unless it shows a field.

1. The home never reads it. It has no text field of its own: the drawer's search and a folder's name are layers, and the rest is the ask line, which opens the chat. It is laid out against the system bars only, so a keyboard from elsewhere cannot move it.
2. A screen or layer that shows a field takes the room through `keyboardRoom()` on its own content, and only then.
3. The default is "no field". The screens with none (Agents, Scenarios, Autonomy, Phone control, Credits, Privacy, Notification sources, Offers, Features, What's new, Welcome and the home) stop depending on the keyboard at all.

This replaces guessing at run time with something each screen says about itself.

## What the checks found

- The home has no field of its own.
- Many screens show a field only sometimes: Alarms, Routines, Connections, Memory, Skills, Profile, Models, Learning and the pages with a WebView or forms. A fixed yes or no per screen does not describe them. They say it while they show the field, as `OverHomeLayer` already does for layers, so `keyboardRoom()` is also where a screen registers that it owns the keyboard.
- Dialogs, bottom sheets, popups and menus are windows of their own. Their fields do not go through the screen behind, so each takes the room itself.
- `AppActivity` has its own window and its own inset. The rule covers the home when the person comes back, not what happens inside an app.
- The documentation gives no way for a layer to ignore the keyboard other than not reading it: `WindowInsets.ime` only moves what asks for it, and `consumeWindowInsets` does not hide it from a raw read. It also says nothing about the keyboard's inset when an activity comes back.
- `InputMethodManager.isAcceptingText` is not used. Its documentation does not say which window it refers to, so it cannot tell whose keyboard it is. My earlier idea of reading it is dropped.

## Steps

1. The home stage stops reading the keyboard: `behindInsets` and `homeRoom` no longer depend on it. This alone should fix the deformation Jose sees.
2. A helper for a screen's insets, system bars and cutout without the keyboard, replaces `safeDrawingPadding` on the 35 entries; screens with a field add `keyboardRoom()`.
3. `keyboardStep` and `KeyboardClaim` go, once nothing needs them. A table test runs over every destination and layer: has a field, never, or while shown.
4. Medra's bar hides for a keyboard only when a screen that owns it is in front.
5. Sheets and dialogs take the room themselves; the walk on the emulator and on the phone is the last check.

Open: where `keyboardRoom()` registers ownership for the bar, and what a keyboard that stays up between two screens that both have fields should do.

It fits with `native-navigation.md`: if the bar goes, step 4 disappears with it.

## Built so far

- Step 1: `screenReshapedByKeyboard` keeps the home out of the keyboard's reach, with a row in `DockStateTest`.
- Step 2, first part: `Modifier.screenInsets()` (system bars and cut-out, no keyboard) replaces `safeDrawingPadding` on the ten screens checked to have no text field: Agents, Notification sources, Offers, Autonomy, Phone control, Features, What's new, Credits, Privacy and Scenarios. The 25 others keep `safeDrawingPadding` until each is looked at, because taking the keyboard from a screen with a field would cover the field.
