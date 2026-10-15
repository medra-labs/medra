<p>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/logo-dark.svg" />
    <img src="assets/logo.svg" alt="Medra" width="104">
  </picture>
</p>

<h1>Medra</h1>

<p>
  <strong>How would an operating system work if people and AI were meant to live together?</strong>
</p>

<p>
  An open question, explored by building one.
</p>

<p>
  <a href="docs/VISION.md"><img src="https://img.shields.io/badge/Docs-Read-7c5cf0?style=flat-square&logo=readthedocs&logoColor=white" alt="Medra documentation"></a>
</p>

<p>
  <a href="#run-it-locally">Run locally</a> ·
  <a href="README.es.md">Español</a>
</p>

## What is Medra?

An operating system sits between a person and everything a device can do. Today that relationship is built around apps: each one has its own screens, and the person moves between them. AI is now part of daily life, and that raises a new question about how the two should share a device.

Medra explores that question. The apps you already use stay where they are. Around them, agents with their own memory help with what you are doing: they tell you it will rain at five, find an hour to start the project you left open, or have a task done when you come back. You decide how much each one does on its own, from only suggesting to acting.

It is designed from the ground up as an operating system. The first step is a launcher on Android, and the ideas do not depend on one platform. It is designed for everyone, and everything in it can be configured.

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

When the system notices something you repeat by hand, it can suggest a skill, an agent, a mini-app or a small adapter, or create it itself if you allow that. The person sets the limits for each kind of thing, and the system keeps to them.

## What you can do today

- **Try the web demo.** A simulated phone plays scripted moments of a day: rain on the way home, a deadline nobody mentioned, hiring an agent for a busy stretch, a habit that becomes a skill, and more. The Show button plays them all in turn.
- **Explore the mockups** in a browser: five interactive scenes that show how the home, the chat, the background results, the specialist models and the memory could look and move.
- **Read the design** in `docs/`: the vision, the design language, the decisions, the research notes and the roadmap.

> **Status.** The web demo runs: a phone simulated in the browser that plays scripted scenarios. No model runs behind it. The Android app and the backend are still empty.

## See it

### The mockups

Five scenes in the look of [elastic-ui](https://github.com/JoseEstevez520/elastic-ui). A living home with a chat that grows out of its bar. The results of agents that worked in the background. A request routed across specific models. Memory that follows an edited note. And the system creating skills, agents, apps and adapters, with the choice to suggest or act for each. Everything is sample data.

## Run it locally

The web demo needs Node 22 and pnpm:

```bash
pnpm install
pnpm demo
```

The mockups need nothing installed. Open the file in any browser:

```bash
xdg-open docs/mockups/index.html
```

On macOS, use `open` instead of `xdg-open`.

## Repository layout

| Path | Purpose |
| --- | --- |
| `apps/android` | The Android app and its home screen mode (Kotlin, Compose, Gradle). Empty for now. |
| `apps/web` | The web demo: a phone simulated in the browser, with scripted scenarios. |
| `packages/contract` | The catalogue of interface pieces and the scenarios that exercise it, with its JSON Schema. |
| `services` | Agent backend (Python). Empty for now. |
| `docs` | Vision, design, decisions, research notes, references and the mockups. |

JavaScript and TypeScript use pnpm workspaces. The Android app builds with Gradle on its own.

## Documentation

- [Vision](docs/VISION.md): what Medra is, why it exists and what it leaves out.
- [Design language](docs/DESIGN.md): the look and the motion rules.
- [Voice](docs/VOICE.md): how Medra writes about itself.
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
