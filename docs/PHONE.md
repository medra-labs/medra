# Running Medra on a real phone, and keeping the phone healthy

## Connecting a phone

Turn on developer options (tap the build number seven times) and USB debugging, plug the phone in, and accept the
prompt on its screen. Pick "File transfer" in the USB menu: "Modem" or tethering is not what you want.

`scripts/phone-connect.sh --install` installs the debug build and runs `adb reverse tcp:8000 tcp:8000`, which makes
`localhost:8000` on the phone reach the backend on this computer without opening anything to the network. The app picks
`localhost` on a real phone and `10.0.2.2` on the emulator (`AssistantSettings.kt`).

The reverse is lost when the phone reconnects: a cable that wiggles, a lock, a reboot. The app then shows "The
assistant did not answer" with Retry. Run the script again. Unlock the phone first: a locked phone cannot be driven.

The keyboard needs a note of its own: see "The keyboard on a real phone" in `ANDROID.md`.

## Where the storage and the memory go

`python3 scripts/phone-audit.py` is read-only. It prints how storage splits (photos, videos, system, apps), the largest
apps, the memory state and the largest processes. Reading it:

- Storage at 100 % is the usual cause of a phone that feels slow and "has no memory". Look at photos and videos first:
  on the first phone audited they were two thirds of the used space.
- Offline downloads (music, video) show up as the data of the app that made them.
- A system partition of 20 GB or more is the operating system and cannot be reduced.
- The memory figure that matters is how much is swapped: a large compressed swap (ZRAM) means the phone is short of RAM and
  works hard to keep apps alive.

## Preinstalled apps without root

Android lets the shell remove an app for the current user without root, and it is reversible:

```
adb shell pm uninstall -k --user 0 PACKAGE             # remove for this user; the system keeps the file
adb shell cmd package install-existing PACKAGE          # bring it back
adb shell pm disable-user --user 0 PACKAGE              # or just disable it
```

Take one package at a time, and check the phone still works before the next. Do not touch the system UI, the launcher, the
phone, messaging or settings apps, Google Play services, the keyboard in use or anything the camera needs. A factory reset
restores everything that was removed this way.

What it buys is small. The removable candidates on the first phone audited (assistants, stores, link-to-other-brands,
social and office clients) added up to about 1.5 GB, against 66 GB of photos and videos. Free the media first, then
decide whether the rest is worth the risk.
