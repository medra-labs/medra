<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/logo-dark.svg" />
    <img src="assets/logo.svg" alt="Medra" width="104">
  </picture>
</p>

<h1 align="center">Medra</h1>

<p align="center">
  <strong>Medra turns your phone into a living layer where specialist agents, memory and generated interfaces work next to the apps you already use.</strong>
</p>

<p align="center">
  A personal project, built for one user first. Medra is a working name.
</p>

<p align="center">
  <a href="docs/VISION.md"><img src="https://img.shields.io/badge/Docs-Read-7c5cf0?style=flat-square&logo=readthedocs&logoColor=white" alt="Medra documentation"></a>
</p>

<p align="center">
  <a href="README.es.md">Español</a>
</p>

## What is Medra?

Most phones ask you to learn each app and open it yourself. AI assistants usually arrive as a chat window on top, and the phone stays the same. Medra starts from the other side. The apps stay where they are. Over them, a layer of small agents with memory decides what to put in front of you: a notice that it will rain at five, a block of time to start on the project you left open, the result of a task an agent finished while you were away. Chat is one way in. You choose how much each agent does on its own, from only suggesting to acting.

The name comes from the Galician word *medrar*, to grow. The idea is a person and their agents getting better together.

## How it works

| Instead of | Medra does |
|---|---|
| One large model for everything | A router and small specialist models, one for each job |
| Memory locked inside a model | Plain Markdown notes. Editing a note changes the answer, with no retraining |
| Rules written in a prompt | Fixed rules that decide what data may pass between agents |
| Apps replaced by a chat | The apps stay. Agents add a layer on top |
| One look for everyone | A default look built from elastic-ui parts, which anyone can change with tokens |

Everything is optional. You set the limits and the system enforces them. When it sees something you repeat by hand, it can suggest a skill, an agent, a mini-app or a small adapter, or create it itself if you allow that.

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
