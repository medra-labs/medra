# Running Medra on a real phone, and keeping the phone healthy

## Connecting a phone

Turn on developer options (tap the build number seven times) and USB debugging, plug the phone in, and accept the
prompt on its screen. Pick "File transfer" in the USB menu: "Modem" or tethering is not what you want.

`scripts/phone-connect.sh` installs the debug build on every real phone connected. The cable is needed once: after
that the phone pairs with the person's own server ("Connect with your Medra", `docs/SELF-HOSTING.md`) and updates
itself from it (`docs/ANDROID.md`, "The server: developing, deploying, updating"). The phone never talks to the
development backend on this computer, so development data and real data stay apart.

The build is for 64-bit ARM phones (arm64-v8a) and the emulator (x86_64). A 32-bit phone needs a build made with
`-PmedraAbis=armeabi-v7a,arm64-v8a,x86,x86_64` (`docs/ANDROID.md`, "What the phone does with small models").

The keyboard needs a note of its own: see "The keyboard on a real phone" in `ANDROID.md`.

## What Medra asks of the phone

Nothing below is on until the person turns it on, and each asks Android's permission only when it is turned on.

- **Signals.** Screen and app use need usage access, notifications need notification access, the calendar needs to read
  it, and visits and location points need location all the time (`docs/ANDROID.md`, "Learning through permissions").
  Points come every few minutes through Android's location requests, so they cost some battery.
- **The phone's own models.** Reading the text in a photo uses ML Kit through Google Play services. Reading aloud uses
  the phone's text-to-speech engine and its voices. Listening opens the system's speech dialog, so Medra itself never
  holds the microphone. Translating downloads each language pack the first time it is needed, on Wi-Fi only by default,
  and then works offline. Each one is turned on in the server's settings (`capabilities.<id>.on`). Then an app asks the
  person the first time it uses one (Siempre, Solo esta vez or Nunca), and an agent follows its autonomy until the
  person chooses Siempre or Nunca for it.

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
