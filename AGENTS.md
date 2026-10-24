# AGENTS.md

Working conventions for this repository.

- Everything in the repo is in English: code, comments, docs, commits, issues.
- Commits follow Conventional Commits (`feat`, `fix`, `docs`, `chore`...). No co-author or AI attribution lines.
- JavaScript and TypeScript live in pnpm workspaces (`apps/web`, `packages/*`). The Android app in `apps/android` builds with Gradle and stays outside pnpm.
- The backend in `services/` is written in Python. It is new. Nothing from earlier personal projects is reused unless a decision in `docs/DECISIONS.md` says so.
- Check whether something already exists (repo, packages, GitHub) before writing new code or adding a dependency.
- Do not hardcode anything a user could reasonably want to change: models, prompts, thresholds, limits, autonomy, texts, the look. Each one is a named setting in typed config with a default, and the default is a value, not a code path.
- Record decisions in `docs/DECISIONS.md` when they are made, with the reason.
- A rule that applies to several kinds of a thing (every kind of app, every way of opening one) lives in one function that all of them go through, with a test over the whole table of kinds. A tool that changes something checks that the change is what the person will see before it reports success.
- Write in the voice described in `docs/VOICE.md`: direct, curious, respectful, and never belittling anything.
- What the assistant proposes or chooses goes to "Open" in `docs/DECISIONS.md` as a question, starting with **Assistant's choice.** and saying what was built. Only what the person decides is recorded as made.
- Before showing interface work, check it against `docs/DESIGN.md` and elastic-ui's `DECISIONS.md` and `USAGE.md`, and look at it in zoomed screenshots.
- Android work: set up with `scripts/setup-android.sh` and follow `docs/ANDROID.md`. Use the `android` CLI, always with `--no-metrics`, and read the Android skills before writing Compose, navigation or tests.
