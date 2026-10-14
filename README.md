<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/logo-dark.svg" />
    <img src="assets/logo.svg" alt="Medra" width="104">
  </picture>
</p>

<h1 align="center">Medra</h1>

<p align="center">
  <strong>Medra is an agent-native operating layer for phones, where specific models, generative UI and memory work next to the apps you already use.</strong>
</p>

<p align="center">
  Designed for everyone. Everything in it can be configured.
</p>

<p align="center">
  <a href="docs/VISION.md"><img src="https://img.shields.io/badge/Docs-Read-7c5cf0?style=flat-square&logo=readthedocs&logoColor=white" alt="Medra documentation"></a>
</p>

<p align="center">
  <a href="README.es.md">Español</a>
</p>

## What is Medra?

Most phones ask you to learn each app and open it yourself. AI assistants usually arrive as a chat window on top, and the phone stays the same. Medra starts from the other side. The apps stay where they are. Over them, a layer of small agents with memory decides what to put in front of you: a notice that it will rain at five, a block of time to start on the project you left open, the result of a task an agent finished while you were away. Chat is one way in. You choose how much each agent does on its own, from only suggesting to acting.

It starts on Android. The ideas do not depend on one platform, so others can follow.

The name comes from the Galician word *medrar*, to grow. A person and their agents get better together.

## How it works

| Instead of | Medra does |
|---|---|
| One large model for everything | A router and specific models, one for each job |
| Memory locked inside a model | Plain Markdown notes. Editing a note changes the answer, with no retraining |
| Rules written in a prompt | Fixed rules that decide what data may pass between agents |
| Apps replaced by a chat | The apps stay. Agents add a layer on top |
| Screens drawn in advance | Generative UI built from a fixed set of parts |
| One look for everyone | A default look that anyone can change with tokens |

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
- [DBP](https://github.com/JoseEstevez520/DBP) is the data boundary protocol the idea draws on.
- [lora-kernel](https://github.com/EvolvingAgentsLabs/lora-kernel) is an outside project whose approach to memory and tools Medra follows.

## License

No license yet. The repository is private.
