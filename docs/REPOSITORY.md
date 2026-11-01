# Repository

## Layout

| Path | Purpose |
| --- | --- |
| `apps/android` | The Android launcher (Kotlin, Compose, Gradle): the home, conversations, agents, apps, routines, notifications and what the person allows Medra to learn. Set up in `docs/ANDROID.md`. |
| `apps/web` | The landing page and the web demo: a phone simulated in the browser, with scripted scenarios. |
| `services` | The Python backend each person runs for themselves: the agent loop, tools, connectors, memory, apps, routines and learning. See `services/README.md`. |
| `packages/contract` | The catalogue of interface pieces and the scenarios that exercise it, with its JSON Schema. |
| `packages/library` | The pieces as an OpenUI library, derived from the contract. Generates the spec and the system prompt. |
| `packages/openui-kotlin` | An OpenUI Lang 1.0 client in plain Kotlin, tested with the specification's own fixtures. Gradle, outside pnpm. |
| `deploy` | Running the server with Docker (`docs/SELF-HOSTING.md`), and one server's deploy and release scripts in `deploy/brainserver`. |
| `scripts` | Setup and helper scripts: `setup-android.sh` installs the Android toolchain (`docs/ANDROID.md`), `phone-connect.sh` and `phone-audit.py` are for a real phone (`docs/PHONE.md`), `lucide-index.py` builds the icon index. |
| `assets` | The logo, and the brand explorations in `assets/identity`. |
| `docs` | Vision, design, decisions, research notes and references. `docs/plans` holds the build plans. |
| `docs/BUSINESS.md` | How Medra describes itself as a company: the short and long descriptions, what outside readers said, and what is still missing. |
| `docs/MARKETING.md` | Ideas for making Medra known: what to show, free and paid channels, who it is for and what to measure. Nothing starts before it is mature. |
| `docs/DISTRIBUTION.md` | How Medra reaches other people: hosted and self-hosted, GDPR, Google Play and taking the server to a person. |
| `docs/mockups` | Five interactive scenes in the elastic-ui look. Open `index.html` in a browser, no install needed. |

JavaScript and TypeScript use pnpm workspaces. The Android app builds with Gradle on its own.

## Related projects

Medra is separate from these projects and does not depend on them yet.

- [elastic-ui](https://github.com/JoseEstevez520/elastic-ui) is the design language behind the default look.
- [lora-kernel](https://github.com/EvolvingAgentsLabs/lora-kernel) is an outside project whose approach to memory and tools Medra follows.
