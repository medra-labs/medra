# Repository

## Layout

| Path | Purpose |
| --- | --- |
| `apps/android` | The Android launcher (Kotlin, Compose, Gradle). A Compose project that runs in the emulator as a first home screen: a greeting, the ask bar and the apps. Set up in `docs/ANDROID.md`. |
| `apps/web` | The landing page and the web demo: a phone simulated in the browser, with scripted scenarios. |
| `packages/openui-kotlin` | An OpenUI Lang 1.0 client in plain Kotlin, tested with the specification's own fixtures. Gradle, outside pnpm. |
| `packages/contract` | The catalogue of interface pieces and the scenarios that exercise it, with its JSON Schema. |
| `services` | The Python backend. For now the agent manifest and its permission rule; the agent loop and the model providers come next. |
| `packages/library` | The pieces as an OpenUI library, derived from the contract. Generates the spec and the system prompt. |
| `services` | Agent backend (Python). Empty for now. |
| `scripts` | Setup scripts. `setup-android.sh` installs the Android toolchain, see `docs/ANDROID.md`. |
| `assets` | The logo, and the brand explorations in `assets/identity`. |
| `docs` | Vision, design, decisions, research notes and references. |
| `docs/mockups` | Five interactive scenes in the elastic-ui look. Open `index.html` in a browser, no install needed. |

JavaScript and TypeScript use pnpm workspaces. The Android app builds with Gradle on its own.

## Related projects

Medra is separate from these projects and does not depend on them yet.

- [elastic-ui](https://github.com/JoseEstevez520/elastic-ui) is the design language behind the default look.
- [lora-kernel](https://github.com/EvolvingAgentsLabs/lora-kernel) is an outside project whose approach to memory and tools Medra follows.
