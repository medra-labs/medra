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
- An app first, with a home screen mode, and not an operating system (2026-10-15). It is also what lets other people try Medra: it installs like any app, runs on most Android phones and is undone in two taps. The same app can be set as the home screen. A ROM would limit it to a few models and a flashed phone. Building AOSP needs at least 64 GB of RAM and about 400 GB of disk, and since Android 16 Google no longer publishes the Pixel device trees, so a Pixel build means maintaining them every month. With notification access, accessibility and Shizuku, the app gets close to system control. What it cannot reach is the status bar, gestures, global settings and the system agent role. Those need a custom ROM or root.
- Each platform gets its own native client (2026-10-15). Android comes first, in Kotlin with Compose. iOS or desktop follow only if they make sense on that platform, each in its own native tools, with no shared UI toolkit. What they share is the contract: the catalogue of pieces, the agent protocol and the memory format. The first use is on the author's old phone, and trying it with other people comes after.
- The Android client is native: Kotlin with Compose draws the interface. What is taken from elastic-ui is the design language, not the library, so the morphs are rebuilt in Compose. A sandboxed WebView stays only for free-form artifacts the model writes, as in Kolmi (scripts allowed, no network, no access to the host). OpenUI has no Compose renderer, so Medra writes its own for a fixed catalogue of pieces. The format lives in the backend and in the app, so shared test cases must run against both, because Kolmi already hit drift between two parsers.
- Models sit behind an interface and where they run is configuration (principle 9 in `VISION.md`). Small models can run on the phone, so the backend language matters less and can change.
- The backend is written in Python (2026-10-15). The client is native Kotlin, so sharing types with a TypeScript client no longer decides it, and the schema of the interface pieces is exported as JSON Schema from Pydantic. Training, converting and choosing small models is Python work, and the agent SDKs and MCP exist in both languages. Cost: OpenUI's server tools are JavaScript, which only matters if its language is used. The format will live in the backend and in the app, so shared test cases run against both. Revisit if the core has to run on the device itself.
- The first version is a web simulation (2026-10-15). There is no phone to run the app on yet, so a phone is simulated in the browser with scripted scenarios, to feel the idea and to show it. It uses no model and says so on the page. The elastic-ui look is reproduced with its tokens, not with the library. Each scenario is a data file checked against the schema of the pieces, so the same files become the shared test cases for the Android app and the backend. The schema is written with Zod in `packages/contract` and exported as JSON Schema, which is what Kotlin and Python generate their types from. Revisit the Zod source if the backend becomes the one that owns the contract.
- Everything is a setting (2026-10-15). Behavior is not hardcoded: each choice is a named variable in typed config with a default the user can change. That covers autonomy as much as models, prompts and limits, so "how much does it do on its own" is a set of values and not a fixed design. Settings come in two layers: a few simple profiles for most people, and an advanced mode with every value. What the system can see (location, notifications, calendar, microphone) is one of those settings, and what it looked at is written down where the person can read it.

## Open

- Backend shape: which parts run on the phone and which on a PC or server.
- Connections. The system does more the more it knows, and each person chooses what to connect: messaging apps, a watch or fitness band, calendar, location, email, a school portal. It has to work with none of them, and get richer with each one. Each connection can go up, down or off, says what it unlocks before it is turned on, and keeps a record of what it used. A connection is an adapter, so the check before turning it on applies. Open: how a connection is described (what it reads, what it unlocks, what it may do), and what is possible on Android without an official API. WhatsApp has no official way to read chats, so it would go through notifications, and Google Play restricts that. To check before building.
- Agent teams: groups of specialists per area of life (studying, developing). Only an idea so far. Open whether the user or the system forms them, and how they hand work to each other.
- How the system picks or builds a small model for a task without getting it wrong. The cheap start is to choose a pretrained model that fits. Training on the user's data comes later, and a Python service would likely handle creating and converting models.
- Where the models run. lora-kernel documents a laptop, not a phone, so the phone is likely a client of a PC or server for the big ones. Small models (the watcher, classifiers) may run on the phone. Needs a check of the Android runtimes (ONNX Runtime, LiteRT), model sizes and battery cost.
- Which phone to run it on. One already at hand first. A used Pixel (an unlockable bootloader and AOSP support) only if a custom ROM gets tested.
- Whether AOSP is needed at all. Decide after the home screen mode works, at roadmap step 8. The cheap way to try it is a ready-made ROM (GrapheneOS or LineageOS) on the test Pixel with Medra installed as a system app, before compiling anything.
- The app can start in the Android Studio emulator. A real phone is needed once it should be lived with daily.
- The component catalogue and the format the model writes. Three ways to read OpenUI Lang in Kotlin: port the OpenUI core (about 330 KB of TypeScript), run that core in an embedded JavaScript engine, or use a simpler format of our own, as Kolmi does (a grammar of about 150 lines). The second needs a one-day test. Whether OUI-1 adds anything over emitting structured JSON directly is part of this. `appless` from the OpenUI team is a useful reference: one contract of pieces generates the prompt, and a renderer per design system implements it.
- The default values for autonomy per kind of thing the system creates. Current guess: skills act and tell you, everything else asks first. Agents could be framed as hiring: the system proposes one, you hire, pause or let it go.

## Later

- Real app blocking: no Play Store (F-Droid or Aurora), DNS filtering, device owner set over ADB.
