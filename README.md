<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/logo-dark.svg" />
    <img src="assets/logo.svg" alt="Medra" width="104">
  </picture>
</p>

<h1 align="center">Medra</h1>

<p align="center">
  <strong>How would an operating system work if people and AI were meant to live together?</strong>
</p>

<p align="center">
  An open question, explored by building one.
</p>

<p align="center">
  <a href="docs/VISION.md"><img src="https://img.shields.io/badge/Docs-Read-7c5cf0?style=flat-square&logo=readthedocs&logoColor=white" alt="Medra documentation"></a>
</p>

<p align="center">
  <a href="README.es.md">Español</a>
</p>

## What is Medra?

Medra explores one question: what does an operating system look like when people and AI are meant to live together? The apps you already use stay where they are. Around them, agents with their own memory help with what you are doing: they tell you it will rain at five, find an hour to start the project you left open, or have a task done when you come back. You decide how much each one does on its own, from only suggesting to acting.

It is designed from the ground up as an operating system. The first step is a launcher on Android, and the ideas do not depend on one platform.

Designed for everyone. Everything in it can be configured.

The name comes from the Galician word *medrar*, to grow. A person and their agents get better together.

## How it works

| Part | What it does |
|---|---|
| Models | A router and specific models, one for each job |
| Memory | Plain Markdown notes. Editing a note changes the answer, with no retraining |
| Interface | Generative UI built from a fixed set of parts |
| Apps | They stay. Agents work alongside them |
| Look | A default look that anyone can change with tokens |

Specific models can be small LoRA adapters over a shared base model. They cover many jobs: routing, classifying, watching signals, retrieving memory, handling messages and calendar, and writing interfaces. A small model that is always on can wake larger ones only when needed.

## Status

> **Status: idea stage.** Nothing here runs yet. What exists is the repository layout, the design notes and an interactive mockup you can open in a browser: [`docs/mockups/index.html`](docs/mockups/index.html).

## Repository layout

| Path | Purpose |
| --- | --- |
| `apps/android` | Launcher and system shell (Kotlin, Gradle). Empty for now. |
| `apps/web` | The client the launcher renders. Empty for now. |
| `packages` | Shared TypeScript packages. Empty for now. |
| `services` | Agent backend. Language still open. Empty for now. |
| `docs` | Vision, design, decisions, research notes and references. |

JavaScript and TypeScript use pnpm workspaces. The Android app builds with Gradle on its own.

## Documentation

- [Vision](docs/VISION.md): what Medra is, why it exists and what it leaves out.
- [Design language](docs/DESIGN.md): the look and the motion rules.
- [Decisions](docs/DECISIONS.md): what has been decided and what is still open.
- [Roadmap](ROADMAP.md): the steps, in order.
- [Research notes](docs/RESEARCH.md): the first thinking session.
- [References](docs/REFERENCES.md): projects and sources the idea draws on.

## Ecosystem

Medra is separate from these projects and does not depend on them yet.

- [elastic-ui](https://github.com/JoseEstevez520/elastic-ui) is the design language behind the default look.
- [lora-kernel](https://github.com/EvolvingAgentsLabs/lora-kernel) is an outside project whose approach to memory and tools Medra follows.

## License

No license yet. The repository is private.
