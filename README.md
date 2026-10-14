# Medra

Working name. Medra is an Android layer where specialist agents, memory and generated interfaces live next to the apps you already use.

The apps stay where they are. On top of them, the phone decides what to show you: a notice that it will rain at five, a block of time to start working on something, the result of a task an agent finished while you weren't looking. Chat is one way in, not the whole system.

This is a personal experiment, built for one user first. Nothing here runs yet.

## Ideas it is built on

- One small model per job: a router, a memory reader, an interface generator, message and agenda specialists. Nothing hands the whole phone to a single big model.
- Memory is plain Markdown notes. The model learns to find the right note, and editing a note changes the answer with no retraining.
- Interfaces transform in place. A button grows into its panel and shrinks back, so you can see where everything came from.
- The system can suggest or act, and you choose which for each kind of thing it creates: skills, agents, mini-apps and adapters.
- Data crosses between agents only through fixed rules, never through a model's judgment.

## Repository layout

| Path | Purpose |
| --- | --- |
| `apps/android` | Launcher and system shell (Kotlin, Gradle). Empty for now. |
| `apps/web` | The client the launcher renders. Empty for now. |
| `packages` | Shared TypeScript packages. Empty for now. |
| `services` | Agent backend. Language still open. Empty for now. |
| `docs` | Vision, decisions, research notes and references. |

JavaScript and TypeScript use pnpm workspaces. The Android app builds with Gradle on its own.

## Status

Day one. The layout exists and the design notes are in `docs/`. Start with `docs/VISION.md`.
