<div align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="assets/logo-dark.svg" />
    <img src="assets/logo.svg" alt="Medra" width="96">
  </picture>

  <h1>Medra</h1>

  <p><strong>How would an operating system work if people and AI were meant to live together?</strong></p>

  <p><a href="docs/VISION.md">Docs</a> · <a href="README.es.md">Español</a></p>
</div>

<img src="assets/readme/hero.png" alt="Four screens of the web demo: conversations, rain, a deadline and connections" width="100%">

## What is Medra?

Medra is the exploration of how we should relate to technology.

AI is already part of the day, for some people more than for others, and the potential of new advances to change the world is easy to see. Given that, what would it be like to rebuild an operating system under this new paradigm?

Medra works under that question, first by building an Android launcher. It brings together AI agents, generative interfaces, personalization and custom software. All of it follows one belief: technology should make people's lives better.

The name comes from the Galician word *medrar*, to grow. A person and their agents get better together.

## Where it stands

The Android app is a launcher: a home of its own, conversations with agents, apps the agents make, routines and notifications. It pairs with a server the person runs themselves ([docs/SELF-HOSTING.md](docs/SELF-HOSTING.md)), where the agents, the memory and what Medra learns live. The web demo is a phone simulated in the browser that plays scripted scenarios, with no model behind it.

Each piece beyond the basics is optional: it has a setting, and with it off Medra works as before. `GET /features` lists them. What is built:

- **Memory.** Every line of a note keeps where it came from and since when it holds, and can be invalidated and restored. "Lo que sé de ti", on the phone, shows what Medra knows in one place: facts, places, preferences, notes and proposals. At night each finished conversation is summed up, and changes to the notes are proposed; nothing is written until the person accepts.
- **The day.** With the person's permission, the phone sends location points. The server finds visits and usual places in them (HDBSCAN), names the places through Google Places or OpenStreetMap, and asks once about a place it is unsure of. It also cuts the day into segments.
- **Deciding.** Notes are searched by their words and their meaning (BM25 and local embeddings, fused with RRF). A notification on the phone is routed to the agents it concerns, and the person can correct the route.
- **Knowing the person.** How long and how visual answers should be, and how often to interrupt, are learned from what the person does, per context. Code turns them into a fixed block of instructions for the model. On some days Medra answers without them, to compare. Once a month a sycophancy check asks the agents the same questions with and without what they read about the person.
- **The phone's own models.** Reading the text in a photo, reading aloud, listening through the system's dialog and translating on the device, each with the person's permission per app and per agent.

Some models run in shadow: they record what they would decide while the rules still decide. These are a model of when an agent should wake, sleep read as a small hidden Markov model, and an alarm clock that works out tomorrow's wake each evening.

## The look

The logo is a violet crescent holding a small light ellipse, two soft companions with no eyes. Violet is the only brand colour and it means an agent is present. These loops are drawn in code. The brand pages and the rules are in [assets/identity](assets/identity/) and [docs/DESIGN.md](docs/DESIGN.md).

<table>
<tr>
<td width="25%"><img src="assets/readme/logo-opens.gif" alt="Two pale circles that merge into the Medra logo, a violet crescent holding a small ellipse" width="100%"></td>
<td width="25%"><img src="assets/readme/person-and-robot.gif" alt="A person with a small robot beside them, waving, until both fold back into two circles" width="100%"></td>
<td width="25%"><img src="assets/readme/head-to-logo.gif" alt="A face with two eyes that empties into a plain circle and becomes the Medra logo" width="100%"></td>
<td width="25%"><img src="assets/readme/phone-builds.gif" alt="A phone screen that builds itself piece by piece: a counter, a weather card and a day card" width="100%"></td>
</tr>
</table>

## Try it

You need Node 22 and pnpm.

```bash
pnpm install
pnpm demo
```

The landing page opens first, and the demo is one click away.

## Documentation

The vision, the design, the decisions and the rest are in [docs](docs/).

## License

AGPL-3.0, for now. See [LICENSE](LICENSE).
