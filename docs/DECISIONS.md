# Decisions

## Made

- The name is Medra, as a working name. It is free on npm and PyPI, but a funded AI company already uses it (see `REFERENCES.md`). Fine for a personal project. Revisit before any public launch. Fogar was the cleaner alternative.
- The logo is two soft companions, a large one holding a small one, with a nearly circular silhouette and no eyes. Violet (`#7c5cf0` and a lighter tint, `#c4b5fa`), because blue is close to Curio's. Files are in `assets/`.
- Conventional apps stay installed and reachable.
- Chat with tools and generated interface pieces stays valid.
- The project is designed for everyone and built first by and for its author.
- One specific model per job.
- The visual language is elastic-ui, not the default OpenUI look.
- Memory and tools follow the lora-kernel approach: facts live in Markdown notes, tools run outside the model with scoped permissions.
- The backend is new. Nothing from earlier personal projects is reused.
- Platform: it starts on Android. The ideas are not tied to one platform, and iOS or others may follow later.
- Monorepo: pnpm workspaces for TypeScript, Gradle on its own for Android.
- No license yet. The repo is private.

## Open

- Backend language and shape.
- Where the models run. lora-kernel documents a laptop, not a phone, so the phone is likely a client of a PC or server.
- Which device: a used Pixel (6a or 7a) has an unlockable bootloader and AOSP support.
- Whether AOSP is needed at all. Decide after the launcher works.
- The component catalog and whether OUI-1 adds anything over emitting structured JSON directly.
- Default autonomy per kind of thing the system creates. Current guess: skills act, everything else suggests.
- A renderer in Compose later, or keep the WebView. Elastic-ui morphs are web, so the WebView comes first.

## Later

- Real app blocking: no Play Store (F-Droid or Aurora), DNS filtering, device owner set over ADB.
